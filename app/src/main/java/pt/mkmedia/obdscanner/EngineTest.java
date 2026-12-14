package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 3.7: тест двигателя по живым данным — неисправности, которые ещё не дали ошибку. Три шага (холостой ход, 2500 об/мин,
 * холостой с нагрузкой на генератор) и пропуски зажигания по цилиндрам из самопроверок блока (режим 06).
 * Правила — общепринятые для диагностики по OBD: сумма коррекций топлива, контур лямбда-регулирования (SAE J1979, PID 03),
 * переключения лямбда-зондов, напряжение зарядки. Это подсказка, что проверить, а не окончательный диагноз.
 */
final class EngineTest {
    private EngineTest() {}

    static final int IDLE = 0, REV = 1, LOAD = 2;
    static final String[] PHASES = {"Холостой ход", "2500 об/мин", "Холостой с нагрузкой"};
    /** Датчики теста: обороты, температура, коррекции банков 1–2, лямбда б1д1 и б1д2, нагрузка, напряжение, контур. */
    static final int[] PIDS = {0x0C, 0x05, 0x06, 0x07, 0x08, 0x09, 0x14, 0x15, 0x04, 0x42, 0x03, 0x10};   // 3.8: + расход воздуха

    static final class Data {
        /** фаза → PID → замеры. PID 0x03 хранится как первый байт (состояние контура банка 1). */
        final List<Map<Integer, List<Double>>> phase = new ArrayList<>();
        /** цилиндр → пропуски (режим 06), пусто — блок не отдаёт. */
        final Map<Integer, Integer> misfires = new LinkedHashMap<>();
        /** 3.12: цилиндры, где счётчик пропусков вышел за допуск самого блока (режим 06: значение вне min/max блока). */
        final java.util.Set<Integer> misfireFail = new java.util.TreeSet<>();
        boolean mode06 = false;

        Data() {
            for (int i = 0; i < 3; i++) phase.add(new HashMap<>());
        }

        void add(int ph, int pid, double v) {
            Map<Integer, List<Double>> m = phase.get(ph);
            List<Double> l = m.get(pid);
            if (l == null) m.put(pid, l = new ArrayList<>());
            l.add(v);
        }

        List<Double> get(int ph, int pid) {
            List<Double> l = phase.get(ph).get(pid);
            return l == null ? new ArrayList<>() : l;
        }
    }

    static final class Finding {
        final int level;   // 0 — норма, 1 — внимание, 2 — неисправность
        final String title, detail;

        Finding(int level, String title, String detail) {
            this.level = level;
            this.title = title;
            this.detail = detail;
        }
    }

    // ---------------- замер ----------------

    /** Один замер всех датчиков теста, которые есть у машины: PID → значение (0x03 — первый байт, состояние контура). */
    static Map<Integer, Double> sample(ObdConnection obd, List<Integer> supported) throws IOException {
        Map<Integer, Double> out = new HashMap<>();
        for (int pid : PIDS) {
            if (supported != null && !supported.contains(pid)) continue;
            List<Integer> r = ObdParser.findData(obd.send(String.format(Locale.ROOT, "01%02X", pid), 2000), 1, pid);
            if (r == null || r.isEmpty()) continue;
            if (pid == 0x03) {
                out.put(pid, (double) r.get(0));
                continue;
            }
            Double v = Pids.get(pid).value(r);
            if (v != null) out.put(pid, v);
        }
        if (!out.containsKey(0x42)) {
            // напряжения нет среди датчиков машины — его меряет сам адаптер на разъёме
            try {
                double v = Double.parseDouble(obd.send("ATRV", 1500).replaceAll("[^0-9.,]", "").replace(',', '.'));
                if (v > 5 && v < 20) out.put(0x42, v);
            } catch (NumberFormatException ignored) {
                // адаптер не дал напряжение — проверка зарядки просто не выполнится
            }
        }
        return out;
    }

    /** Пропуски зажигания по цилиндрам из режима 06: MID A2–AD, тест 0C (за текущую поездку), иначе 0B (среднее за 10). */
    static void misfires(ObdConnection obd, Data d) throws IOException {
        Map<Integer, Integer> cur = new LinkedHashMap<>(), avg = new LinkedHashMap<>();
        for (ServiceGuide.Test t : ServiceGuide.mode06(obd)) {
            d.mode06 = true;
            if (t.mid < 0xA2 || t.mid > 0xAD) continue;
            int cyl = t.mid - 0xA1;
            if (!t.pass) d.misfireFail.add(cyl);
            if (t.tid == 0x0C) cur.put(cyl, t.value);
            else if (t.tid == 0x0B) avg.put(cyl, t.value);
        }
        d.misfires.putAll(cur.isEmpty() ? avg : cur);
    }

    // ---------------- разбор ----------------

    private static double mean(List<Double> l) {
        if (l.isEmpty()) return Double.NaN;
        double s = 0;
        for (double v : l) s += v;
        return s / l.size();
    }

    /** Сумма коррекций (короткая + длинная) банка в фазе, NaN — нет данных. */
    static double trim(Data d, int ph, int bank) {
        double st = mean(d.get(ph, bank == 1 ? 0x06 : 0x08)), lt = mean(d.get(ph, bank == 1 ? 0x07 : 0x09));
        if (Double.isNaN(st) && Double.isNaN(lt)) return Double.NaN;
        return (Double.isNaN(st) ? 0 : st) + (Double.isNaN(lt) ? 0 : lt);
    }

    /** Сколько раз напряжение лямбда-зонда пересекло 0,45 В. */
    static int crossings(List<Double> l) {
        int n = 0;
        for (int i = 1; i < l.size(); i++) if ((l.get(i - 1) - 0.45) * (l.get(i) - 0.45) < 0) n++;
        return n;
    }

    private static String f1(double v) {
        return String.format(Locale.ROOT, "%+.1f %%", v);
    }

    static List<Finding> analyze(Data d) {
        return analyze(d, 0);
    }

    /** engineL — объём двигателя в литрах (0 — неизвестен): для нормы расхода воздуха на холостом. */
    static List<Finding> analyze(Data d, double engineL) {
        List<Finding> out = new ArrayList<>();
        List<Double> idleRpm = d.get(IDLE, 0x0C);
        if (idleRpm.isEmpty() || mean(idleRpm) < 400) {
            out.add(new Finding(1, "Двигатель не работал", "Проверка по живым данным делается на заведённом двигателе. У гибрида двигатель на стоянке может сам глохнуть."));
            return out;
        }
        int stops = 0;
        for (Map<Integer, List<Double>> m : d.phase) {
            List<Double> r = m.get(0x0C);
            if (r != null) for (double v : r) if (v < 300) stops++;
        }
        if (stops > 0) {
            out.add(new Finding(1, "Двигатель останавливался во время теста", "Замеры без работы двигателя не учитываются. У гибрида это нормально; у обычной машины — проверить, почему глохнет."));
        }

        if (d.get(REV, 0x0C).isEmpty()) {
            out.add(new Finding(1, "Шаг «2500 об/мин» не выполнен", "Обороты не удерживались в пределах 2200–2800 или шаг пропущен — смесь и лямбда-зонды проверены только на холостом."));
        }

        // температура
        List<Double> cool = new ArrayList<>(d.get(IDLE, 0x05));
        cool.addAll(d.get(REV, 0x05));
        double maxCool = -999;
        for (double v : cool) maxCool = Math.max(maxCool, v);
        boolean warm = maxCool >= 70;
        if (!cool.isEmpty() && !warm) {
            out.add(new Finding(1, "Двигатель не прогрет (" + Math.round(maxCool) + " °C)", "Коррекции топлива и лямбда-зонды на холодном двигателе работают иначе — для точной проверки прогрейте до 80–90 °C и повторите."));
        } else if (maxCool > 105) {
            out.add(new Finding(2, "Высокая температура двигателя: " + Math.round(maxCool) + " °C", "Обычная рабочая температура — около 90–105 °C, выше — повод проверить "
                    + "систему охлаждения (engineerfix, ALLDATA; точный предел — в инструкции машины): уровень антифриза, вентилятор радиатора, термостат, помпу."));
        }

        // холостой ход
        List<Double> run = new ArrayList<>();
        for (int i = Math.min(3, idleRpm.size() - 1); i < idleRpm.size(); i++) if (idleRpm.get(i) >= 300) run.add(idleRpm.get(i));
        if (run.size() >= 5) {
            double mn = Double.MAX_VALUE, mx = 0;
            for (double v : run) {
                mn = Math.min(mn, v);
                mx = Math.max(mx, v);
            }
            // 3.12: без своего порога — только цифры; неисправность холостого хода блок отмечает ошибками P0505–P0507
            out.add(new Finding(0, String.format(Locale.ROOT, "Обороты холостого хода: %.0f–%.0f об/мин", mn, mx),
                    "Разброс " + Math.round(mx - mn) + " об/мин. Если холостой ход неисправен, блок сам ставит ошибку P0505–P0507."));
        }

        // смесь: сумма коррекций
        boolean anyTrim = false;
        for (int bank = 1; bank <= 2; bank++) {
            double ti = trim(d, IDLE, bank), tr = trim(d, REV, bank);
            if (Double.isNaN(ti)) continue;
            anyTrim = true;
            String b = "банк " + bank;
            String nums = "холостой " + f1(ti) + (Double.isNaN(tr) ? "" : ", 2500 об/мин " + f1(tr));
            double worst = Double.isNaN(tr) ? ti : (Math.abs(ti) > Math.abs(tr) ? ti : tr);
            // 3.12: норма ±10 % (учебник ASE L1, «Fuel Trim and Oxygen Sensors»); ошибку бедной/богатой смеси (P0171/P0172) блоки
            // ставят обычно около ±25 % (RepairPal, ASE; у каждой марки свой предел)
            int lvl = Math.abs(worst) > 25 ? 2 : Math.abs(worst) > 10 ? 1 : 0;
            if (lvl == 0) {
                out.add(new Finding(0, "Смесь в норме (" + b + ")", "Сумма коррекций топлива: " + nums + ". Норма — в пределах ±10 % (учебник ASE)."));
            } else if (worst > 0) {
                if (!Double.isNaN(tr) && ti > 10 && tr < ti - 8) {
                    out.add(new Finding(lvl, "Бедная смесь на холостом ходу (" + b + ")", "Сумма коррекций: " + nums
                            + ". На 2500 об/мин выравнивается — так бывает при подсосе воздуха: трещины патрубков и вакуумных шлангов, "
                            + "прокладка впускного коллектора, клапан вентиляции картера, щуп масла."));
                } else {
                    out.add(new Finding(lvl, "Бедная смесь (" + b + ")", "Сумма коррекций: " + nums
                            + ". Бедно и на холостом, и на оборотах — проверить давление топлива (насос, фильтр, регулятор), форсунки, "
                            + "датчик расхода воздуха (может занижать), подсос воздуха после датчика."));
                }
            } else {
                out.add(new Finding(lvl, "Богатая смесь (" + b + ")", "Сумма коррекций: " + nums
                        + ". Блок убирает топливо — проверить: подтекающие форсунки, давление топлива, клапан продувки адсорбера, "
                        + "воздушный фильтр, датчик расхода воздуха (может завышать), масло в топливе."));
            }
        }
        if (!anyTrim) out.add(new Finding(1, "Коррекции топлива машина не отдаёт", "Проверка смеси не выполнена."));

        // контур лямбда-регулирования (PID 03, первый байт)
        if (warm) {
            int fault = 0, sensorFault = 0, cold = 0, n = 0;
            for (int ph = IDLE; ph <= REV; ph++) {
                for (double v : d.get(ph, 0x03)) {
                    int x = (int) v;
                    n++;
                    if (x == 8) fault++;
                    else if (x == 16) sensorFault++;
                    else if (x == 1) cold++;
                }
            }
            if (n > 0) {
                if (fault * 2 > n) out.add(new Finding(2, "Блок не регулирует смесь из-за неисправности",
                        "Блок управления сообщает: разомкнутый контур из-за неисправности системы (обычно лямбда-зонд или его подогрев). Смотрите ошибки и тесты датчиков."));
                else if (sensorFault * 2 > n) out.add(new Finding(1, "Регулировка смеси идёт с неисправностью датчика",
                        "Блок сообщает: замкнутый контур, но один лямбда-зонд неисправен — работает по запасной схеме."));
                else if (cold * 2 > n) out.add(new Finding(1, "Блок считает прогретый двигатель холодным",
                        "Двигатель прогрет, а смесь не регулируется по лямбда-зонду (условия не выполнены): проверить датчик температуры и лямбда-зонд."));
            }
        }

        // лямбда-зонды и катализатор (б1д1 — PID 14, б1д2 — PID 15; узкополосные, 0–1 В)
        List<Double> up = d.get(REV, 0x14), down = d.get(REV, 0x15);
        if (warm && up.size() >= 8) {
            int cu = crossings(up);
            double mx = 0, mn = 9;
            for (double v : up) {
                mx = Math.max(mx, v);
                mn = Math.min(mn, v);
            }
            if (cu == 0 && mn > 0.6) out.add(new Finding(1, "Передний лямбда-зонд всё время показывает «богато»", String.format(Locale.ROOT, "%.2f–%.2f В, переключений нет. Богатая смесь или неисправен зонд.", mn, mx)));
            else if (cu == 0 && mx < 0.3) out.add(new Finding(1, "Передний лямбда-зонд всё время показывает «бедно»", String.format(Locale.ROOT, "%.2f–%.2f В, переключений нет. Подсос воздуха, мало топлива или неисправен зонд.", mn, mx)));
            else if (cu == 0) out.add(new Finding(1, "Передний лямбда-зонд не переключается", String.format(Locale.ROOT, "%.2f–%.2f В. Зонд «ленивый» или его подогрев не работает.", mn, mx)));
            else out.add(new Finding(0, "Передний лямбда-зонд переключается", "Переключений за шаг: " + cu + "."));
            if (down.size() >= 8) {
                int cd = crossings(down);
                if (cu >= 3 && cd * 10 >= cu * 7) {
                    out.add(new Finding(1, "Задний лямбда-зонд повторяет передний", "Переключений: передний " + cu + ", задний " + cd
                            + ". Катализатор почти не сглаживает — вероятно, изношен (позже появится P0420)."));
                } else {
                    out.add(new Finding(0, "Катализатор работает", "Задний зонд ровнее переднего (переключений " + cd + " против " + cu + ")."));
                }
            }
        } else if (warm && down.size() >= 8) {
            // передний зонд широкополосный (не 0–1 В) — по заднему: у рабочего катализатора он почти не переключается
            int cd = crossings(down);
            double m = mean(down);
            if (cd >= 4) out.add(new Finding(1, "Задний лямбда-зонд часто переключается", "Переключений за шаг: " + cd + ". Катализатор может быть изношен."));
            else out.add(new Finding(0, "Катализатор работает", String.format(Locale.ROOT, "Задний зонд ровный: около %.2f В.", m)));
        }

        // 3.12: расход воздуха на холостом — без оценки: правило «1–2 г/с на литр» сами источники называют грубой прикидкой
        double maf = mean(d.get(IDLE, 0x10));
        if (warm && engineL > 0 && !Double.isNaN(maf)) {
            out.add(new Finding(0, String.format(Locale.ROOT, "Расход воздуха на холостом: %.1f г/с (%.1f г/с на литр)", maf, maf / engineL),
                    "Для сравнения: грубое правило — около 1–2 г/с на литр на прогретом холостом без нагрузки (engineerfix); Tire Review и GEARS "
                    + "считают его только ориентиром — точнее смотреть коррекции топлива выше. Неисправность датчика блок отмечает ошибками P0100–P0104."));
        }

        // зарядка
        double vi = mean(d.get(IDLE, 0x42)), vl = mean(d.get(LOAD, 0x42));
        if (!Double.isNaN(vi)) {
            String nums = String.format(Locale.ROOT, "холостой %.1f В", vi) + (Double.isNaN(vl) ? "" : String.format(Locale.ROOT, ", с нагрузкой %.1f В", vl));
            // 3.12: при работающем двигателе норма 13,5–14,8 В (Kwik Fit, Renogy, Rick's Auto Repair и др.); 12,6 В — заряженный
            // аккумулятор в покое: ниже — генератор не заряжает совсем
            if (vi > 14.8) {
                out.add(new Finding(2, "Напряжение зарядки слишком высокое", nums + ". Норма при работающем двигателе 13,5–14,8 В. Регулятор напряжения генератора — перезаряд вредит аккумулятору и электронике."));
            } else if (vi < 13.5 && !Double.isNaN(vl) && vl >= 13.5) {
                out.add(new Finding(0, "Зарядка в норме («умная» зарядка)", nums + ". Без нагрузки ниже 13,5 В, под нагрузкой в норме — генератор управляется блоком и поднимает напряжение по потребности."));
            } else if (vi < 13.5) {
                out.add(new Finding(vi < 12.6 ? 2 : 1, "Напряжение зарядки низкое", nums + ". Норма при работающем двигателе 13,5–14,8 В"
                        + (vi < 12.6 ? ", а ниже 12,6 В (заряженный аккумулятор в покое) генератор не заряжает совсем" : "")
                        + ". Проверить генератор (щётки, диодный мост), ремень, клеммы и массу."));
            } else if (!Double.isNaN(vl) && vl < 13.5) {
                out.add(new Finding(1, "Под нагрузкой напряжение проседает", nums + ". С нагрузкой ниже нормы 13,5 В — генератор не справляется: щётки, диодный мост, ремень."));
            } else {
                out.add(new Finding(0, "Зарядка в норме", nums + " (норма 13,5–14,8 В)."));
            }
        }

        // пропуски зажигания (режим 06)
        if (!d.misfires.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            int worstCyl = 0, worst = 0, total = 0;
            for (Map.Entry<Integer, Integer> e : d.misfires.entrySet()) {
                sb.append(sb.length() > 0 ? ", " : "").append("ц").append(e.getKey()).append(" — ").append(e.getValue());
                total += e.getValue();
                if (e.getValue() > worst) {
                    worst = e.getValue();
                    worstCyl = e.getKey();
                }
            }
            // 3.12: оценка — по допуску самого блока (режим 06: значение против его min/max), без своего порога
            if (!d.misfireFail.isEmpty()) {
                out.add(new Finding(1, "Пропуски зажигания вне допуска блока: цилиндр " + d.misfireFail.toString().replaceAll("[\\[\\]]", ""),
                        "Блок насчитал: " + sb + ". Проверить в этом цилиндре катушку, свечу, форсунку; если не они — компрессию. Пропуски блок отмечает ошибками P0300–P0312."));
            } else {
                out.add(new Finding(0, total == 0 ? "Пропусков зажигания нет" : "Пропуски зажигания в допуске блока", "По цилиндрам: " + sb
                        + (worstCyl > 0 && worst > 0 ? " (больше всего — цилиндр " + worstCyl + ")" : "") + "."));
            }
        } else if (d.mode06) {
            out.add(new Finding(0, "Счётчики пропусков по цилиндрам машина не отдаёт", "Остальные тесты режима 06 — в «Тесты → Самопроверки блока»."));
        }
        return out;
    }

    // ---------------- 3.8: сравнение с прошлым тестом этой же машины ----------------

    /** Главные числа теста: коррекции, обороты, напряжение, расход воздуха (NaN — нет данных). */
    static Map<String, Double> summary(Data d) {
        Map<String, Double> m = new LinkedHashMap<>();
        m.put("trimIdle", trim(d, IDLE, 1));
        m.put("trimRev", trim(d, REV, 1));
        m.put("rpm", mean(d.get(IDLE, 0x0C)));
        m.put("volt", mean(d.get(IDLE, 0x42)));
        m.put("maf", mean(d.get(IDLE, 0x10)));
        return m;
    }

    /** Что изменилось с прошлого теста (prev — его числа, when — дата). null — сравнить нечего. */
    static Finding compare(Map<String, Double> prev, Map<String, Double> cur, String when) {
        if (prev == null || prev.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        int level = 0;
        String[][] k = {{"trimIdle", "смесь на холостом", "%+.1f %%"}, {"trimRev", "смесь на 2500", "%+.1f %%"},
                {"rpm", "холостой ход", "%.0f об/мин"}, {"volt", "зарядка", "%.1f В"}, {"maf", "расход воздуха", "%.1f г/с"}};
        for (String[] x : k) {
            Double a = prev.get(x[0]), b = cur.get(x[0]);
            if (a == null || b == null || a.isNaN() || b.isNaN()) continue;
            sb.append(x[1]).append(": ").append(String.format(Locale.ROOT, x[2], a)).append(" → ").append(String.format(Locale.ROOT, x[2], b)).append("\n");
        }
        if (sb.length() == 0) return null;
        // 3.12: без своего порога «заметно изменились» — только цифры «было → стало»
        return new Finding(level, "С прошлого теста (" + when + ")", sb.toString().trim());
    }

    static String report(List<Finding> f) {
        StringBuilder sb = new StringBuilder("ТЕСТ ДВИГАТЕЛЯ ПО ЖИВЫМ ДАННЫМ\n");
        for (Finding x : f) {
            sb.append(x.level == 2 ? " ⛔ " : x.level == 1 ? " ⚠ " : " ✓ ").append(x.title).append("\n");
            if (!x.detail.isEmpty()) sb.append("    ").append(x.detail).append("\n");
        }
        return sb.toString();
    }
}
