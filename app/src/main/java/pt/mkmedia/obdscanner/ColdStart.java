package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 3.13 (владелец, Fiat Doblò 1.3 MJ 2019: «на холодную сильно плавают обороты, прогревается — лучше, иногда сам подгазовывает»;
 * «сделай, чтобы приложение само считывало»): запись холодного запуска. Нажал «Начать» до запуска мотора — приложение по кругу
 * (раз в ~2 с) читает у блока двигателя Fiat обороты, температуры, давление в рампе (команда и факт), регулятор ТНВД и поправки
 * четырёх форсунок, пока мотор не прогреется (охлаждающая 90 °C — нижняя граница рабочей, она уже есть в приложении), 20 минут
 * или «Стоп». Каждый замер — строка в журнале (уходит на компьютер владельца).
 * Показатели — заводские Fiat Marelli (OBDb FIAT-Panda, тот же 1.3 MultiJet). Итог — цифры: первая минута после запуска против
 * последней минуты записи; оценка поправок форсунок — только на прогретом, по той же норме с источником, что на экране «Дизель»
 * (от −2 до +2 мм³/такт); своих порогов нет (правило проекта: оценки только с источником).
 */
final class ColdStart {
    private ColdStart() {}

    static final String[] IDS = {"FIAT_1000", "FIAT_1003", "FIAT_1900", "FIAT_RAIL_CMD", "FIAT_RAIL", "FIAT_18D0",
            "FIAT_INJ1", "FIAT_INJ2", "FIAT_INJ3", "FIAT_INJ4", "FIAT_1955"};
    static final double WARM_C = 90;                 // нижняя граница рабочей температуры (уже в приложении с источником)
    static final long MAX_MS = 20 * 60_000L;
    static final long PERIOD_MS = 1000;           // 3.14 (владелец: «каждую секунду»)
    static final double RUNNING_RPM = 400;           // мотор заведён (стартер крутит медленнее)
    static final long WINDOW_MS = 60_000;            // «первая минута» и «последняя минута»

    static final class Sample {
        long ms;                                     // от нажатия «Начать»
        double rpm = Double.NaN, cool = Double.NaN, fuel = Double.NaN, railCmd = Double.NaN, rail = Double.NaN,
                mprop = Double.NaN, volt = Double.NaN;
        final double[] inj = {Double.NaN, Double.NaN, Double.NaN, Double.NaN};

        boolean empty() {
            if (!Double.isNaN(rpm) || !Double.isNaN(cool) || !Double.isNaN(rail)) return false;
            for (double v : inj) if (!Double.isNaN(v)) return false;
            return true;
        }
    }

    private static final Set<String> WANT = new HashSet<>(Arrays.asList(IDS));

    /** Один замер (все показатели — одним проходом). */
    static Sample read(ObdConnection obd, long ms) throws IOException {
        Sample x = new Sample();
        x.ms = ms;
        for (ModelData.Value v : ModelData.read(obd, DieselCheck.fiatModel(), 0, s -> WANT.contains(s.id), "Холодный запуск", true)) {
            put(x, v.sig.id, v.num);
        }
        return x;
    }

    static void put(Sample x, String id, double v) {
        switch (id) {
            case "FIAT_1000": x.rpm = v; break;
            case "FIAT_1003": x.cool = v; break;
            case "FIAT_1900": x.fuel = v; break;
            case "FIAT_RAIL_CMD": x.railCmd = v; break;
            case "FIAT_RAIL": x.rail = v; break;
            case "FIAT_18D0": x.mprop = v; break;
            case "FIAT_INJ1": x.inj[0] = v; break;
            case "FIAT_INJ2": x.inj[1] = v; break;
            case "FIAT_INJ3": x.inj[2] = v; break;
            case "FIAT_INJ4": x.inj[3] = v; break;
            case "FIAT_1955": x.volt = v; break;
            default: break;
        }
    }

    static boolean warm(Sample x) {
        return !Double.isNaN(x.cool) && x.cool >= WARM_C;
    }

    private static String f(double v, String fmt) {
        return Double.isNaN(v) ? "—" : String.format(Locale.ROOT, fmt, v);
    }

    /** Строка замера — для журнала и экрана. */
    static String line(Sample x) {
        return String.format(Locale.ROOT, "%4d с | об %s | ОЖ %s | топл %s | рампа %s/%s бар | ТНВД %s | форсунки %s %s %s %s | %s",
                x.ms / 1000, f(x.rpm, "%.0f"), f(x.cool, "%.0f°"), f(x.fuel, "%.0f°"), f(x.railCmd, "%.0f"), f(x.rail, "%.0f"),
                f(x.mprop, "%.0f%%"), f(x.inj[0], "%+.2f"), f(x.inj[1], "%+.2f"), f(x.inj[2], "%+.2f"), f(x.inj[3], "%+.2f"), f(x.volt, "%.1f В"));
    }

    /** Замеры с заведённым мотором. */
    static List<Sample> running(List<Sample> all) {
        List<Sample> r = new ArrayList<>();
        for (Sample x : all) if (!Double.isNaN(x.rpm) && x.rpm >= RUNNING_RPM) r.add(x);
        return r;
    }

    static final class Stat {
        int n;
        double avg = Double.NaN, min = Double.NaN, max = Double.NaN, sd = Double.NaN;
    }

    interface Get {
        double of(Sample x);
    }

    static Stat stat(List<Sample> l, Get g) {
        Stat s = new Stat();
        double sum = 0, mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
        List<Double> vals = new ArrayList<>();
        for (Sample x : l) {
            double v = g.of(x);
            if (Double.isNaN(v)) continue;
            vals.add(v);
            sum += v;
            mn = Math.min(mn, v);
            mx = Math.max(mx, v);
        }
        s.n = vals.size();
        if (s.n == 0) return s;
        s.avg = sum / s.n;
        s.min = mn;
        s.max = mx;
        double sq = 0;
        for (double v : vals) sq += (v - s.avg) * (v - s.avg);
        s.sd = s.n > 1 ? Math.sqrt(sq / (s.n - 1)) : 0;
        return s;
    }

    /** Первая минута после запуска и последняя минута записи (если запись длиннее двух минут — окна не пересекаются). */
    static List<List<Sample>> windows(List<Sample> run) {
        List<Sample> first = new ArrayList<>(), last = new ArrayList<>();
        if (run.isEmpty()) return Arrays.asList(first, last);
        long t0 = run.get(0).ms, t1 = run.get(run.size() - 1).ms;
        for (Sample x : run) {
            if (x.ms - t0 <= WINDOW_MS) first.add(x);
            if (t1 - x.ms <= WINDOW_MS && x.ms - t0 > WINDOW_MS) last.add(x);
        }
        return Arrays.asList(first, last);
    }

    /** Итог записи — только цифры машины (без своих норм). */
    /**
     * 3.17.2 (журнал Doblò 17.12 12:25: 715 об/мин на 3-й секунде, на 4–5-й — 0 и 33, рампа 354 → 144 бар, с 6-й — 998;
     * итог об этом молчал): мотор заглох после того, как завёлся — обороты 0 (мотор стоит). Только факт, без оценки.
     */
    static String stalls(List<Sample> all) {
        boolean ran = false;
        int n = 0;
        long firstAt = -1, againAt = -1;
        for (int i = 0; i < all.size(); i++) {
            Sample x = all.get(i);
            if (Double.isNaN(x.rpm)) continue;
            if (x.rpm >= RUNNING_RPM) {
                if (!ran) ran = true;
                else if (firstAt >= 0 && againAt < 0) againAt = x.ms;
                continue;
            }
            if (ran && x.rpm < 50) {
                boolean before = false;
                for (int k = i - 1; k >= 0; k--) {
                    double r = all.get(k).rpm;
                    if (Double.isNaN(r)) continue;
                    before = r >= RUNNING_RPM;
                    break;
                }
                if (before) {
                    n++;
                    if (firstAt < 0) firstAt = x.ms;
                }
            }
        }
        if (n == 0) return "";
        // 3.17.5 (владелец 17.12: «это я выключил — свеча не прогрелась»): заглох мотор или его выключили ключом, по ответам блока
        // не различить (после выключения блок ещё отвечает) — пишем «остановился», без оценки
        return String.format(Locale.ROOT, "Мотор остановился после пуска: %d раз%s, первый раз на %s записи%s "
                        + "(заглох или выключен ключом — по данным блока не различить).", n, n == 1 ? "" : "а",
                clock(firstAt), againAt > 0 ? ", снова заведён на " + clock(againAt) : "");
    }

    private static String clock(long ms) {
        long s = ms / 1000;
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    static List<DieselCheck.Finding> summary(List<Sample> all) {
        List<DieselCheck.Finding> out = new ArrayList<>();
        List<Sample> run = running(all);
        if (run.size() < 3) {
            out.add(new DieselCheck.Finding(DieselCheck.INFO, all.isEmpty() ? "Замеров нет."
                    : "Мотор работал меньше трёх замеров — итога нет. Запустите запись заново и заведите мотор."));
            return out;
        }
        Sample a = run.get(0), b = run.get(run.size() - 1);
        out.add(new DieselCheck.Finding(DieselCheck.INFO, String.format(Locale.ROOT,
                "Записано %.1f мин работы мотора, замеров %d. Охлаждающая: %s → %s, топливо: %s → %s.",
                (b.ms - a.ms) / 60000.0, run.size(), f(a.cool, "%.0f °C"), f(b.cool, "%.0f °C"), f(a.fuel, "%.0f °C"), f(b.fuel, "%.0f °C"))));
        String stall = stalls(all);
        if (!stall.isEmpty()) out.add(new DieselCheck.Finding(DieselCheck.INFO, stall));
        List<List<Sample>> w = windows(run);
        List<Sample> first = w.get(0), last = w.get(1);
        String[] names = {"первая минута после запуска", "последняя минута записи"};
        List<List<Sample>> ws = last.size() >= 3 ? Arrays.asList(first, last) : Arrays.asList(first);
        for (int k = 0; k < ws.size(); k++) {
            List<Sample> l = ws.get(k);
            Stat rpm = stat(l, x -> x.rpm), cool = stat(l, x -> x.cool);
            StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "%s (ОЖ %s): обороты в среднем %s, от %s до %s (разброс ±%s).",
                    cap(names[k]), f(cool.avg, "%.0f °C"), f(rpm.avg, "%.0f"), f(rpm.min, "%.0f"), f(rpm.max, "%.0f"), f(rpm.sd, "%.0f")));
            Stat rc = stat(l, x -> x.railCmd);
            Stat dev = stat(l, x -> Double.isNaN(x.railCmd) || Double.isNaN(x.rail) || x.railCmd <= 0 ? Double.NaN : (x.rail - x.railCmd) * 100 / x.railCmd);
            if (rc.n > 0 && dev.n > 0) {
                sb.append(String.format(Locale.ROOT, " Рампа: команда около %.0f бар, факт отличается в среднем на %+.1f %%, наибольшее отклонение от %+.1f до %+.1f %%.",
                        rc.avg, dev.avg, dev.min, dev.max));
            }
            Stat mp = stat(l, x -> x.mprop);
            if (mp.n > 0) sb.append(String.format(Locale.ROOT, " Регулятор ТНВД: %.0f %% (от %.0f до %.0f).", mp.avg, mp.min, mp.max));
            StringBuilder inj = new StringBuilder();
            for (int c = 0; c < 4; c++) {
                final int cc = c;
                Stat s = stat(l, x -> x.inj[cc]);
                if (s.n == 0) continue;
                inj.append(String.format(Locale.ROOT, " ц%d %+.2f (%+.2f…%+.2f);", c + 1, s.avg, s.min, s.max));
            }
            if (inj.length() > 0) sb.append(" Поправки форсунок, мм³/такт:").append(inj, 0, inj.length() - 1).append(".");
            out.add(new DieselCheck.Finding(DieselCheck.INFO, sb.toString()));
        }
        // какая форсунка сильнее всех отличается от остальных и сильнее всех меняется от холодного к тёплому — только сравнение
        int far = -1, moved = -1;
        double farV = 0, movedV = 0;
        for (int c = 0; c < 4; c++) {
            final int cc = c;
            Stat all4 = stat(run, x -> x.inj[cc]);
            if (all4.n == 0) continue;
            double others = 0;
            int n = 0;
            for (int o = 0; o < 4; o++) {
                if (o == c) continue;
                final int oo = o;
                Stat so = stat(run, x -> x.inj[oo]);
                if (so.n > 0) { others += so.avg; n++; }
            }
            if (n > 0 && Math.abs(all4.avg - others / n) > farV) { farV = Math.abs(all4.avg - others / n); far = c; }
            if (last.size() >= 3) {
                Stat s1 = stat(first, x -> x.inj[cc]), s2 = stat(last, x -> x.inj[cc]);
                if (s1.n > 0 && s2.n > 0 && Math.abs(s1.avg - s2.avg) > movedV) { movedV = Math.abs(s1.avg - s2.avg); moved = c; }
            }
        }
        if (far >= 0) {
            String t = String.format(Locale.ROOT, "Сравнение форсунок между собой: сильнее остальных отличается цилиндр %d (на %.2f мм³/такт от среднего остальных)", far + 1, farV);
            if (moved >= 0) t += String.format(Locale.ROOT, "; сильнее всех меняется от холодного к тёплому — цилиндр %d (на %.2f мм³/такт)", moved + 1, movedV);
            out.add(new DieselCheck.Finding(DieselCheck.INFO, t + "."));
        }
        // норма — та же, что на экране «Дизель»: от −2 до +2 мм³/такт на прогретом холостом (сервисная таблица Fiat, по fiatforum;
        // так же на форуме MultiECUScan). На холодном моторе норму не применяю — источник говорит только о прогретом.
        List<Sample> hot = new ArrayList<>();
        for (Sample x : last.size() >= 3 ? last : run) if (warm(x)) hot.add(x);
        if (hot.size() >= 3) {
            int worstCyl = -1;
            double worst = 0;
            for (int c = 0; c < 4; c++) {
                final int cc = c;
                Stat st = stat(hot, x -> x.inj[cc]);
                if (st.n > 0 && Math.abs(st.avg) > Math.abs(worst)) { worst = st.avg; worstCyl = c; }
            }
            if (worstCyl >= 0) {
                boolean bad = Math.abs(worst) > 2;
                out.add(new DieselCheck.Finding(bad ? DieselCheck.WARN : DieselCheck.OK, String.format(Locale.ROOT,
                        "На прогретом (90 °C и выше) наибольшая поправка — цилиндр %d: %+.2f мм³/такт. Норма — от −2 до +2 на прогретом двигателе "
                        + "на холостом (сервисная таблица Fiat, по fiatforum; так же на форуме MultiECUScan).%s", worstCyl + 1, worst,
                        bad ? " За пределами нормы — форсунку этого цилиндра проверить." : " Все в норме.")));
            }
        } else {
            out.add(new DieselCheck.Finding(DieselCheck.INFO, "Норма поправок форсунок (от −2 до +2 мм³/такт, сервисная таблица Fiat по fiatforum) "
                    + "относится к прогретому мотору на холостом, а до 90 °C запись не дошла — оценки по норме нет, только сравнение цилиндров."));
        }
        return out;
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Таблица для экрана и отчёта: замер примерно раз в 10 с. */
    static String table(List<Sample> all) {
        StringBuilder sb = new StringBuilder();
        long next = -1;
        for (Sample x : all) {
            if (x.ms >= next) {
                sb.append(line(x)).append('\n');
                next = x.ms + 10_000;
            }
        }
        return sb.toString();
    }

    static String report(List<Sample> all) {
        StringBuilder sb = new StringBuilder("ХОЛОДНЫЙ ЗАПУСК\n");
        for (DieselCheck.Finding f : summary(all)) sb.append("  ").append(f.text).append('\n');
        sb.append(table(all));
        return sb.toString();
    }
}
