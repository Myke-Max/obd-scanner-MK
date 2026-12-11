package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 3.11 (владелец: «детально проверить Fiat Doblò 2019: сажевый фильтр, ошибки, подсос воздуха и всё, что можно прочитать»):
 * общие показатели дизеля по стандарту SAE J1979 (режим 01, PID 66–8B) — сажевый фильтр, выжиг сажи, наддув, турбина,
 * EGR, давление в рампе, температуры выхлопа, время работы двигателя. Они не зависят от марки: их отдаёт блок двигателя
 * любой машины, если поддерживает (у машин Евро-6 — чаще всего). Определения — OBDb SAEJ1979 (CC BY-SA 4.0),
 * resources/saej1979_diesel.json. Здесь: чтение один раз, замеры на холостом / 2500 об/мин / в движении и выводы.
 * Пороги в выводах — ориентиры (их так и называем), не заводские нормы конкретной машины. Всё только чтение.
 */
final class DieselCheck {
    private DieselCheck() {}

    static final String RES = "saej1979_diesel.json";
    static final int OK = BuyerReport.OK, WARN = BuyerReport.WARN, BAD = BuyerReport.BAD, INFO = BuyerReport.NONE;

    static final class Finding {
        final int state;
        final String text;

        Finding(int state, String text) {
            this.state = state;
            this.text = text;
        }
    }

    /** 3.11: заводские показатели блока двигателя Fiat (Marelli, 1.3 MultiJet) — OBDb FIAT-Panda, 29-битные адреса. */
    static final String FIAT_RES = "fiat_marelli_diesel.json";

    static ModelData.Model model() throws IOException {
        return ModelData.loadResource(RES);
    }

    static ModelData.Model fiatModel() throws IOException {
        return ModelData.loadResource(FIAT_RES);
    }

    /** Машина группы Fiat (по марке или по VIN: ZFA/ZFB/ZFC — Fiat, ZAR — Alfa Romeo, ZLA — Lancia). */
    static boolean isFiat(String make, String vin) {
        String m = make == null ? "" : make.toLowerCase(Locale.ROOT);
        String v = vin == null ? "" : vin.toUpperCase(Locale.ROOT);
        return m.contains("fiat") || m.contains("alfa") || m.contains("lancia") || m.contains("abarth")
                || v.startsWith("ZFA") || v.startsWith("ZFB") || v.startsWith("ZFC") || v.startsWith("ZAR") || v.startsWith("ZLA");
    }

    // ---------------- чтение один раз ----------------

    /** Все показатели, которые машина отдала: id → значение (в порядке файла). fiat — ещё и заводские показатели Fiat. */
    static Map<String, ModelData.Value> read(ObdConnection obd, boolean fiat) throws IOException {
        Map<String, ModelData.Value> out = new LinkedHashMap<>();
        for (ModelData.Value v : ModelData.read(obd, model(), 0, s -> true, "Дизель")) out.put(v.sig.id, v);
        if (fiat) for (ModelData.Value v : ModelData.read(obd, fiatModel(), 0, s -> true, "Fiat: блок двигателя")) out.put(v.sig.id, v);
        return out;
    }

    /** Показатель из заводских Fiat (29-битный адрес)? */
    static boolean isFiatValue(ModelData.Value v) {
        return v.sig.cmd != null && v.sig.cmd.h.length() == 4;
    }

    static Double num(Map<String, ModelData.Value> m, String id) {
        ModelData.Value v = m.get(id);
        if (v == null || v.sig.map != null || "noyes".equals(v.sig.unit)) return null;
        return v.num;
    }

    /** Выводы по одному чтению (сажевый фильтр, выжиг, время работы). km — пробег из гаража/приборки или 0. */
    static List<Finding> analyze(Map<String, ModelData.Value> m, double km) {
        List<Finding> f = new ArrayList<>();
        Double ecuOdo = num(m, "FIAT_ODO");
        f.addAll(analyzeFiat(m, km));
        if (km <= 0 && ecuOdo != null) km = ecuOdo;
        ModelData.Value regen = m.get("PF_REGEN_STAT");
        if (regen != null && regen.num != 0) {
            ModelData.Value type = m.get("PF_REGEN_TYPE");
            f.add(new Finding(WARN, "Сейчас идёт выжиг сажи" + (type != null ? " (" + type.text + ")" : "")
                    + ". Не глушите двигатель, пока не закончится: лучше 15–20 минут езды на 2500–3000 об/мин. Прерванный выжиг — главная причина забитого фильтра."));
        } else if (regen != null) {
            f.add(new Finding(OK, "Выжиг сажи сейчас не идёт — двигатель можно глушить."));
        }
        Double pct = num(m, "PF_REGEN_PCT");
        if (pct != null) {
            f.add(new Finding(pct >= 90 ? WARN : INFO, String.format(Locale.ROOT,
                    "Сажи накоплено %.0f %% от порога, при котором блок запускает выжиг.%s", pct,
                    pct >= 90 ? " Скоро выжиг — дайте машине поездку по трассе, а не короткие поездки." : "")));
        }
        Double avgD = num(m, "PF_REGEN_AVGD");
        if (avgD != null && avgD > 0) {
            f.add(new Finding(avgD < 150 ? WARN : INFO, String.format(Locale.ROOT,
                    "В среднем выжиг — каждые %.0f км.%s", avgD,
                    avgD < 150 ? " Это часто (ориентир — реже, чем раз в 150 км): много сажи. Частые причины: короткие поездки, форсунки, EGR, датчик перепада давления." : "")));
        }
        Double avgT = num(m, "PF_REGEN_AVGT");
        if (avgT != null && avgT > 0) f.add(new Finding(INFO, String.format(Locale.ROOT, "В среднем между выжигами — %.0f мин работы двигателя.", avgT)));
        Double dp = num(m, "DPF1_DP");
        if (dp != null) {
            f.add(new Finding(INFO, String.format(Locale.ROOT, "Перепад давления на сажевом фильтре сейчас: %.2f кПа (%.0f мбар). "
                    + "Сравнивайте на прогретом двигателе: на холостом и на 2500 об/мин — замер ниже («Холостой», «2500 об/мин»).", dp, dp * 10)));
        }
        Double run = num(m, "RUN_TIME");
        if (run != null && run > 0) {
            double h = run / 3600;
            String t = String.format(Locale.ROOT, "Двигатель проработал всего %.0f ч", h);
            Double idle = num(m, "IDLE_TIME");
            if (idle != null && idle > 0 && idle <= run) t += String.format(Locale.ROOT, ", из них на холостом %.0f %%", idle * 100 / run);
            int st = INFO;
            if (km > 0 && h > 50) {
                double avg = km / h;
                t += String.format(Locale.ROOT, ". При пробеге %.0f км это в среднем %.0f км/ч", km, avg);
                if (avg > 70) {
                    st = WARN;
                    t += " — слишком быстро для обычной машины: часов работы мало для такого пробега (ориентир 25–50 км/ч). Возможна замена блока двигателя — или пробег завышен.";
                } else if (avg < 12) {
                    st = WARN;
                    t += " — очень медленно (ориентир 25–50 км/ч): много работы для такого пробега. Возможна скрутка пробега — или машина много стояла на холостом (доставка, такси).";
                } else {
                    t += " — правдоподобно (ориентир 25–50 км/ч).";
                }
            } else {
                t += ".";
            }
            f.add(new Finding(st, t));
        }
        return f;
    }

    /** Выводы по заводским показателям Fiat (если машина их отдала). */
    static List<Finding> analyzeFiat(Map<String, ModelData.Value> m, double km) {
        List<Finding> f = new ArrayList<>();
        Double odo = num(m, "FIAT_ODO");
        if (odo != null) {
            if (km > 0 && Math.abs(odo - km) > 1000) {
                f.add(new Finding(WARN, String.format(Locale.ROOT, "Пробег в блоке двигателя %.0f км, а в других блоках/приборке — %.0f км (разница %.0f км). "
                        + "Блок двигателя мог меняться — или пробег на приборке исправлен.", odo, km, Math.abs(odo - km))));
            } else if (km > 0) {
                f.add(new Finding(OK, String.format(Locale.ROOT, "Пробег в блоке двигателя %.0f км — совпадает с прочитанным (%.0f км).", odo, km)));
            } else {
                f.add(new Finding(INFO, String.format(Locale.ROOT, "Пробег, записанный в блоке двигателя: %.0f км. Сверьте с приборкой: большая разница — признак скрутки или замены блока.", odo)));
            }
        }
        Double soot = num(m, "FIAT_SOOT_PCT");
        if (soot != null) {
            f.add(new Finding(soot >= 80 ? WARN : OK, String.format(Locale.ROOT, "Сажевый фильтр засорён на %.0f %% (расчёт блока двигателя).%s", soot,
                    soot >= 80 ? " Выше 80 % — нужен выжиг: поездка 15–20 минут по трассе на 2500–3000 об/мин. По опыту владельцев Fiat (fiatforum), от 80 % мигает лампа свечей накала."
                            : " Ниже 80 % — в пределах обычного.")));
        }
        Double since = num(m, "FIAT_DIST_SINCE_REGEN"), avg = num(m, "FIAT_AVG_DIST_REGENS");
        if (since != null) f.add(new Finding(INFO, String.format(Locale.ROOT, "После последнего выжига проехано %.0f км.", since)));
        if (avg != null && avg > 0) {
            f.add(new Finding(avg < 200 ? WARN : OK, String.format(Locale.ROOT, "Выжиг в среднем каждые %.0f км (по 5 последним).%s Для сравнения: у Fiat 500L 1.3 MultiJet "
                    + "обычно 400–800 км (diagzone.it, неофициальные данные).", avg,
                    avg < 200 ? " Часто (ориентир — не чаще, чем раз в 200 км): много сажи — короткие поездки, форсунки, EGR, датчик перепада." : "")));
        }
        Double started = num(m, "FIAT_REGEN_STARTED"), done = num(m, "FIAT_REGEN_DONE"), intr = num(m, "FIAT_REGEN_INTERRUPTED"), consec = num(m, "FIAT_REGEN_CONSEC_INT");
        if (started != null || done != null) {
            String t = "Выжигов сажи: начато " + (started == null ? "—" : String.format(Locale.ROOT, "%.0f", started))
                    + ", завершено " + (done == null ? "—" : String.format(Locale.ROOT, "%.0f", done))
                    + (intr == null ? "" : String.format(Locale.ROOT, ", прервано %.0f", intr)) + ".";
            int st = INFO;
            if (consec != null && consec >= 2) {
                st = WARN;
                t += String.format(Locale.ROOT, " Последние %.0f выжига подряд прерваны — двигатель глушили до конца выжига. Так фильтр забивается: нужна одна длинная поездка.", consec);
            }
            f.add(new Finding(st, t));
        }
        Double oil = num(m, "FIAT_OIL_DEGRAD");
        if (oil != null) {
            f.add(new Finding(oil >= 80 ? WARN : OK, String.format(Locale.ROOT, "Износ масла по расчёту блока: %.0f %%.%s", oil,
                    oil >= 80 ? " Близко к замене (ориентир — от 80 %): блок считает разжижение масла топливом при выжигах." : "")));
        }
        Double water = num(m, "FIAT_WATER_FUEL_KM");
        if (water != null && water > 0) {
            f.add(new Finding(WARN, String.format(Locale.ROOT, "Машина проехала %.0f км с сигналом «вода в топливе» — слить отстой топливного фильтра, при сомнении заменить фильтр.", water)));
        }
        List<String> inj = new ArrayList<>();
        double worst = 0;
        int worstCyl = 0;
        for (int c = 1; c <= 4; c++) {
            Double v = num(m, "FIAT_INJ" + c);
            if (v == null) continue;
            inj.add(String.format(Locale.ROOT, "%d: %+.2f", c, v));
            if (Math.abs(v) > Math.abs(worst)) { worst = v; worstCyl = c; }
        }
        if (!inj.isEmpty()) {
            boolean bad = Math.abs(worst) >= 2.5;
            f.add(new Finding(bad ? WARN : OK, "Поправки форсунок по цилиндрам (мг/такт): " + String.join(" · ", inj) + "."
                    + (bad ? String.format(Locale.ROOT, " У цилиндра %d поправка %+.2f — больше половины шкалы ±5 мг/такт из базы (ориентир): форсунку этого цилиндра проверить (слив в обратку, распыл).", worstCyl, worst)
                    : " Все небольшие (ориентир — до половины шкалы ±5 мг/такт).")));
        }
        return f;
    }

    // ---------------- замеры ----------------

    /** Один замер: обороты, MAP, воздух на впуске, расход воздуха и дизельные показатели. NaN — машина не отдала. */
    static final class Sample {
        double rpm = Double.NaN, map = Double.NaN, iat = Double.NaN, maf = Double.NaN;
        double boostCmd = Double.NaN, boostAct = Double.NaN, egrCmd = Double.NaN, egrAct = Double.NaN, egrErr = Double.NaN;
        double railCmd = Double.NaN, railAct = Double.NaN, dpfDp = Double.NaN, speed = Double.NaN;
    }

    /** Что отвечает: PID → да/нет (чтобы не спрашивать в каждом замере то, чего нет). */
    static final class Session {
        final ObdConnection obd;
        final Map<Integer, Boolean> has = new LinkedHashMap<>();
        final Map<Integer, List<ModelData.Sig>> sigs = new LinkedHashMap<>();

        Session(ObdConnection obd) throws IOException {
            this.obd = obd;
            for (ModelData.Command c : model().cmds) sigs.put(Integer.parseInt(c.d, 16), c.sigs);
            ModelData.physicalMode(obd);
            ModelData.address(obd, "7E0", "7E8");
        }

        void close() {
            ModelData.normalMode(obd, "Дизель");
        }

        /** Данные PID (без «41 pid») или null. Не ответил 2 раза — больше не спрашиваем. */
        List<Integer> pid(int pid) throws IOException {
            if (Boolean.FALSE.equals(has.get(pid))) return null;
            List<Integer> r = EcuScanner.udsRequest(obd, String.format(Locale.ROOT, "01%02X", pid), 1500);
            boolean ok = r != null && r.size() > 2 && r.get(0) == 0x41 && r.get(1) == pid;
            if (!ok) {
                if (!Boolean.TRUE.equals(has.get(pid)) && missCount.merge(pid, 1, Integer::sum) >= 2) has.put(pid, false);
                return null;
            }
            has.put(pid, true);
            return r.subList(2, r.size());
        }

        private final Map<Integer, Integer> missCount = new LinkedHashMap<>();

        private double std(int pid) throws IOException {
            List<Integer> d = pid(pid);
            Double v = d == null || Pids.get(pid) == null ? null : Pids.get(pid).value(d);
            return v == null ? Double.NaN : v;
        }

        private Map<String, Double> j1979(int pid) throws IOException {
            Map<String, Double> out = new LinkedHashMap<>();
            List<ModelData.Sig> l = sigs.get(pid);
            if (l == null) return out;
            List<Integer> d = pid(pid);
            if (d == null) return out;
            for (ModelData.Sig s : l) {
                ModelData.Value v = ModelData.decode(s, d);
                if (v != null) out.put(s.id, v.num);
            }
            return out;
        }

        Sample sample(boolean full) throws IOException {
            Sample x = new Sample();
            x.rpm = std(0x0C);
            x.speed = std(0x0D);
            if (!full) return x;
            x.map = std(0x0B);
            x.iat = std(0x0F);
            Map<String, Double> m66 = j1979(0x66);
            x.maf = m66.containsKey("MAFA") ? m66.get("MAFA") : std(0x10);
            Map<String, Double> b = j1979(0x70);
            x.boostCmd = b.getOrDefault("BP_A_CMD", Double.NaN);
            x.boostAct = b.getOrDefault("BP_A_ACT", Double.NaN);
            Map<String, Double> e = j1979(0x69);
            x.egrCmd = e.getOrDefault("EGR_A_CMD", Double.NaN);
            x.egrAct = e.getOrDefault("EGR_A_ACT", Double.NaN);
            x.egrErr = e.getOrDefault("EGR_A_ERR", Double.NaN);
            Map<String, Double> f = j1979(0x6D);
            x.railCmd = f.getOrDefault("FRP_A_CMD", Double.NaN);
            x.railAct = f.getOrDefault("FRP_A", Double.NaN);
            x.dpfDp = j1979(0x7A).getOrDefault("DPF1_DP", Double.NaN);
            return x;
        }
    }

    static final String IDLE = "idle", HIGH = "2500", DRIVE = "drive";

    /** Подходит ли замер к этапу: холостой — до 1000 об/мин без движения; 2500 — 2200–2800 без движения; езда — всё. */
    static boolean fits(String phase, Sample x) {
        if (Double.isNaN(x.rpm)) return false;
        boolean still = Double.isNaN(x.speed) || x.speed < 3;
        switch (phase) {
            case IDLE: return still && x.rpm > 500 && x.rpm < 1000;
            case HIGH: return still && x.rpm >= 2200 && x.rpm <= 2800;
            default: return x.rpm > 500;
        }
    }

    private static double avg(List<Sample> l, java.util.function.ToDoubleFunction<Sample> f) {
        double s = 0;
        int n = 0;
        for (Sample x : l) {
            double v = f.applyAsDouble(x);
            if (!Double.isNaN(v)) { s += v; n++; }
        }
        return n == 0 ? Double.NaN : s / n;
    }

    /**
     * Выводы по замерам одного этапа. engineL — объём двигателя (л) или 0 — тогда расход воздуха с расчётным не сравниваем.
     */
    static List<Finding> analyzePhase(String phase, List<Sample> l, double engineL) {
        List<Finding> f = new ArrayList<>();
        if (l.size() < 3) {
            f.add(new Finding(INFO, "Мало замеров — повторите этап."));
            return f;
        }
        String where = IDLE.equals(phase) ? "на холостом" : HIGH.equals(phase) ? "на 2500 об/мин" : "в движении";
        double rpm = avg(l, x -> x.rpm);
        // обороты плавают (жалоба владельца на Doblò) — только на холостом
        if (IDLE.equals(phase)) {
            double sq = 0;
            int n = 0;
            for (Sample x : l) if (!Double.isNaN(x.rpm)) { sq += (x.rpm - rpm) * (x.rpm - rpm); n++; }
            double sd = n > 1 ? Math.sqrt(sq / (n - 1)) : 0;
            double mn = Double.MAX_VALUE, mx = 0;
            for (Sample x : l) if (!Double.isNaN(x.rpm)) { mn = Math.min(mn, x.rpm); mx = Math.max(mx, x.rpm); }
            f.add(new Finding(sd > 20 ? WARN : OK, String.format(Locale.ROOT,
                    "Обороты холостого: в среднем %.0f, от %.0f до %.0f (разброс ±%.0f).%s", rpm, mn, mx, sd,
                    sd > 20 ? " Плавают (ориентир — не больше ±20 об/мин на прогретом). У дизеля частые причины: форсунки (большой слив в обратку), подсос воздуха в топливной системе, EGR, датчик расхода воздуха."
                            : " Ровные ✓")));
        }
        double rc = avg(l, x -> x.railCmd), ra = avg(l, x -> x.railAct);
        if (!Double.isNaN(rc) && !Double.isNaN(ra) && rc > 0) {
            double dev = (ra - rc) * 100 / rc;
            f.add(new Finding(Math.abs(dev) > 10 ? WARN : OK, String.format(Locale.ROOT,
                    "Давление топлива в рампе %s: команда %.0f бар, фактически %.0f бар (%+.0f %%).%s", where, rc / 100, ra / 100, dev,
                    Math.abs(dev) > 10 ? " Расходится больше чем на 10 % (ориентир): проверить ТНВД, регулятор давления, слив форсунок в обратку, топливный фильтр и подсос воздуха в топливной линии."
                            : " Держится ✓")));
        }
        double ee = avg(l, x -> Double.isNaN(x.egrErr) ? Double.NaN : Math.abs(x.egrErr));
        double ec = avg(l, x -> x.egrCmd), ea = avg(l, x -> x.egrAct);
        if (!Double.isNaN(ee)) {
            f.add(new Finding(ee > 10 ? WARN : OK, String.format(Locale.ROOT, "Клапан EGR %s: команда %s, фактически %s, отклонение в среднем %.0f %%.%s", where,
                    Double.isNaN(ec) ? "—" : String.format(Locale.ROOT, "%.0f %%", ec), Double.isNaN(ea) ? "—" : String.format(Locale.ROOT, "%.0f %%", ea), ee,
                    ee > 10 ? " Не успевает за командой (ориентир — до 10 %): клапан загрязнён или заедает." : " Слушается ✓")));
        }
        // наддув: недодув под нагрузкой — утечка во впуске под давлением (патрубки, интеркулер), турбина, геометрия
        if (DRIVE.equals(phase)) {
            int under = 0, loaded = 0;
            double worst = 0;
            for (Sample x : l) {
                if (Double.isNaN(x.boostCmd) || Double.isNaN(x.boostAct) || x.rpm < 1800 || x.boostCmd < 130) continue;
                loaded++;
                double gap = x.boostCmd - x.boostAct;
                if (gap > 20) under++;
                worst = Math.max(worst, gap);
            }
            if (loaded == 0) {
                f.add(new Finding(INFO, "Наддув: не было разгона с нагрузкой (нужны 1800+ об/мин и заметный наддув) — разгонитесь на 2-3 передаче."));
            } else {
                boolean bad = under >= 3;
                f.add(new Finding(bad ? WARN : OK, String.format(Locale.ROOT,
                        "Наддув под нагрузкой: замеров %d, недодув больше 20 кПа — %d раз, худший — на %.0f кПа меньше команды.%s", loaded, under, worst,
                        bad ? " Турбина не дотягивает до команды: частые причины — утечка во впуске (лопнувший патрубок, хомут, интеркулер), геометрия турбины, вакуумная линия."
                                : " Турбина дотягивает до команды ✓")));
            }
        } else {
            double bc = avg(l, x -> x.boostCmd), ba = avg(l, x -> x.boostAct);
            if (!Double.isNaN(bc) && !Double.isNaN(ba)) {
                f.add(new Finding(INFO, String.format(Locale.ROOT, "Наддув %s: команда %.0f кПа, фактически %.0f кПа (абсолютное давление, без нагрузки наддува почти нет — "
                        + "утечку во впуске видно только в разгоне: этап «В движении»).", where, bc, ba)));
            }
        }
        // подсос воздуха после датчика расхода: воздуха через датчик меньше, чем засасывает двигатель (только при закрытом EGR)
        double maf = avg(l, x -> x.maf), map = avg(l, x -> x.map), iat = avg(l, x -> x.iat);
        if (!DRIVE.equals(phase) && !Double.isNaN(maf) && !Double.isNaN(map) && !Double.isNaN(iat) && !Double.isNaN(rpm)) {
            if (engineL <= 0) {
                f.add(new Finding(INFO, String.format(Locale.ROOT, "Расход воздуха %s: %.1f г/с. Укажите объём двигателя в гараже — тогда приложение сравнит его с расчётным (подсос воздуха).", where, maf)));
            } else if (!Double.isNaN(ec) && ec > 5) {
                f.add(new Finding(INFO, String.format(Locale.ROOT, "Расход воздуха %s: %.1f г/с. С расчётным не сравниваю: открыт клапан EGR (%.0f %%) — часть воздуха заменяют выхлопные газы. "
                        + "Сравнение — на этапе, где EGR закрыт (часто на 2500 об/мин).", where, maf, ec)));
            } else {
                double exp = expectedMaf(rpm, engineL, map, iat);
                double ratio = maf / exp;
                int st = ratio < 0.7 ? WARN : ratio > 1.3 ? WARN : OK;
                String egr = Double.isNaN(ec) ? " Положение EGR машина не отдаёт — если EGR открыт, расход и должен быть ниже." : "";
                f.add(new Finding(st, String.format(Locale.ROOT, "Расход воздуха %s: %.1f г/с, расчётный %.1f г/с (%.0f %%).%s%s", where, maf, exp, ratio * 100,
                        ratio < 0.7 ? " Через датчик проходит заметно меньше воздуха, чем засасывает двигатель (ориентир 70–130 %): подсос воздуха после датчика (патрубки, интеркулер, прокладки), открытый EGR или датчик занижает."
                                : ratio > 1.3 ? " Датчик показывает больше расчётного (ориентир 70–130 %): датчик расхода или датчик давления во впуске врут."
                                : " Совпадает с расчётным ✓", egr)));
            }
        }
        double dp = avg(l, x -> x.dpfDp);
        if (!Double.isNaN(dp)) {
            f.add(new Finding(INFO, String.format(Locale.ROOT, "Сажевый фильтр %s: перепад давления %.2f кПа (%.0f мбар).", where, dp, dp * 10)));
        }
        return f;
    }

    /** Сколько воздуха (г/с) засасывает 4-тактный двигатель объёмом engineL при оборотах rpm, давлении map (кПа) и t (°C),
     *  при наполнении 85 % (ориентир для дизеля с турбиной на малой нагрузке). */
    static double expectedMaf(double rpm, double engineL, double mapKpa, double iatC) {
        double density = mapKpa / (0.287058 * (iatC + 273.15));   // г/л
        return rpm / 120.0 * engineL * density * 0.85;
    }

    /** Сравнение перепада давления сажевого фильтра: холостой и 2500 об/мин (кПа), NaN — нет. */
    static Finding dpfCompare(double idle, double high) {
        if (Double.isNaN(idle) || Double.isNaN(high)) return null;
        if (high < idle) {
            return new Finding(WARN, String.format(Locale.ROOT, "Перепад на сажевом фильтре на 2500 об/мин (%.2f кПа) не больше, чем на холостом (%.2f кПа) — так не бывает у исправного датчика: "
                    + "проверить датчик перепада давления и его трубки (перепутаны, лопнули, забиты).", high, idle));
        }
        return new Finding(INFO, String.format(Locale.ROOT, "Перепад на сажевом фильтре: холостой %.2f кПа → 2500 об/мин %.2f кПа (в %.1f раза больше). "
                + "Растёт с оборотами, как и должен. Насколько он забит, блок двигателя считает сам — смотрите «Сажи до порога выжига» и ошибки P2002/P2463.", idle, high, idle > 0 ? high / idle : 0));
    }

    static String report(Map<String, ModelData.Value> once, List<Finding> fs) {
        StringBuilder sb = new StringBuilder("ДИЗЕЛЬ И САЖЕВЫЙ ФИЛЬТР\n");
        for (Finding f : fs) sb.append(f.state == WARN || f.state == BAD ? " ⚠ " : "  ").append(f.text).append("\n");
        for (ModelData.Value v : once.values()) sb.append("  ").append(v.sig.name).append(": ").append(v.text).append("\n");
        return sb.toString();
    }
}
