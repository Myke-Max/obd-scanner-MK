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
 * 3.12: оценки — только с источником (назван в тексте вывода), иначе цифры и код ошибки, который ставит сам блок. Всё только чтение.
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

    /** Машина группы Fiat (по марке или по VIN: ZFA/ZFB/ZFC — Fiat, ZAR — Alfa Romeo, ZLA — Lancia; коды — Wikibooks «World
     *  Manufacturer Identifier», у Doblò владельца VIN начинается с ZFA). */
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

    /**
     * Выводы по одному чтению. 3.12 (владелец: «всё техническое — только с подтверждением»): оценка «⚠/✓» — только там, где
     * есть источник (он назван в тексте); где источника нет — цифры без оценки и ошибка, которую в таком случае ставит сам блок.
     * km — пробег из других блоков/приборки или 0.
     */
    static List<Finding> analyze(Map<String, ModelData.Value> m, double km) {
        List<Finding> f = new ArrayList<>();
        Double ecuOdo = num(m, "FIAT_ODO");
        f.addAll(analyzeFiat(m, km));
        if (km <= 0 && ecuOdo != null) km = ecuOdo;
        ModelData.Value regen = m.get("PF_REGEN_STAT");
        if (regen != null && regen.num != 0) {
            ModelData.Value type = m.get("PF_REGEN_TYPE");
            f.add(new Finding(WARN, "Сейчас идёт выжиг сажи" + (type != null ? " (" + type.text + ")" : "")
                    + ". Не глушите двигатель, пока он не закончится: прерванный выжиг сажу не сжигает. Активный выжиг у 1.3 MultiJet длится "
                    + "16–22 минуты (diagzone.it, неофициальные данные)."));
        } else if (regen != null) {
            f.add(new Finding(OK, "Выжиг сажи сейчас не идёт — двигатель можно глушить."));
        }
        Double pct = num(m, "PF_REGEN_PCT");
        if (pct != null) f.add(new Finding(INFO, String.format(Locale.ROOT, "Сажи накоплено %.0f %% от порога, при котором блок запускает выжиг (SAE J1979, PID 8B).", pct)));
        Double avgD = num(m, "PF_REGEN_AVGD");
        if (avgD != null && avgD > 0) {
            f.add(new Finding(INFO, String.format(Locale.ROOT, "В среднем выжиг — каждые %.0f км. Для сравнения: у Fiat 500L 1.3 MultiJet обычно 400–800 км "
                    + "(diagzone.it, неофициальные данные).", avgD)));
        }
        Double avgT = num(m, "PF_REGEN_AVGT");
        if (avgT != null && avgT > 0) f.add(new Finding(INFO, String.format(Locale.ROOT, "В среднем между выжигами — %.0f мин работы двигателя.", avgT)));
        Double dp = num(m, "DPF1_DP");
        if (dp != null) {
            f.add(new Finding(INFO, String.format(Locale.ROOT, "Перепад давления на сажевом фильтре сейчас: %.2f кПа (%.0f мбар). Для сравнения на прогретом "
                    + "двигателе: холостой 5–25 мбар, 2500 об/мин — до 100 мбар (Fiat 500L 1.3 MultiJet, diagzone.it, неофициальные данные). "
                    + "Засорение блок отмечает ошибками P2002 / P2463.", dp, dp * 10)));
        }
        Double run = num(m, "RUN_TIME");
        if (run != null && run > 0) {
            double h = run / 3600;
            String t = String.format(Locale.ROOT, "Двигатель проработал всего %.0f ч", h);
            Double idle = num(m, "IDLE_TIME");
            if (idle != null && idle > 0 && idle <= run) t += String.format(Locale.ROOT, ", из них на холостом %.0f %%", idle * 100 / run);
            if (km > 0 && h > 50) {
                t += String.format(Locale.ROOT, ". При пробеге %.0f км это в среднем %.0f км/ч. Оценка грубая: средняя скорость сильно зависит "
                        + "от езды (калькуляторы моточасов берут от 8 до 96 км/ч), доказательством скрутки это не является.", km, km / h);
            } else {
                t += ".";
            }
            f.add(new Finding(INFO, t));
        }
        return f;
    }

    /** Выводы по заводским показателям Fiat (если машина их отдала). */
    static List<Finding> analyzeFiat(Map<String, ModelData.Value> m, double km) {
        List<Finding> f = new ArrayList<>();
        Double odo = num(m, "FIAT_ODO");
        if (odo != null) {
            f.add(new Finding(INFO, km > 0
                    ? String.format(Locale.ROOT, "Пробег в блоке двигателя %.0f км, в других блоках/приборке — %.0f км (разница %.0f км).", odo, km, Math.abs(odo - km))
                    : String.format(Locale.ROOT, "Пробег, записанный в блоке двигателя: %.0f км. Сверьте с приборкой.", odo)));
        }
        Double soot = num(m, "FIAT_SOOT_PCT");
        if (soot != null) {
            f.add(new Finding(soot > 80 ? WARN : OK, String.format(Locale.ROOT, "Сажевый фильтр засорён на %.0f %% (расчёт блока двигателя).%s", soot,
                    soot > 80 ? " Выше 80 % — по опыту владельцев Fiat (fiatforum) мигает лампа свечей накала и нужен выжиг."
                            : " Не выше 80 % — порога, при котором, по опыту владельцев Fiat (fiatforum), мигает лампа свечей накала.")));
        }
        Double since = num(m, "FIAT_DIST_SINCE_REGEN"), avg = num(m, "FIAT_AVG_DIST_REGENS");
        if (since != null) f.add(new Finding(INFO, String.format(Locale.ROOT, "После последнего выжига проехано %.0f км.", since)));
        if (avg != null && avg > 0) {
            f.add(new Finding(INFO, String.format(Locale.ROOT, "Выжиг в среднем каждые %.0f км (по 5 последним). Для сравнения: у Fiat 500L 1.3 MultiJet "
                    + "обычно 400–800 км (diagzone.it, неофициальные данные).", avg)));
        }
        Double started = num(m, "FIAT_REGEN_STARTED"), done = num(m, "FIAT_REGEN_DONE"), intr = num(m, "FIAT_REGEN_INTERRUPTED"), consec = num(m, "FIAT_REGEN_CONSEC_INT");
        if (started != null || done != null) {
            String t = "Выжигов сажи: начато " + (started == null ? "—" : String.format(Locale.ROOT, "%.0f", started))
                    + ", завершено " + (done == null ? "—" : String.format(Locale.ROOT, "%.0f", done))
                    + (intr == null ? "" : String.format(Locale.ROOT, ", прервано %.0f", intr)) + ".";
            if (consec != null && consec > 0) t += String.format(Locale.ROOT, " Подряд прервано последних: %.0f (двигатель заглушили до конца выжига).", consec);
            f.add(new Finding(INFO, t));
        }
        Double oil = num(m, "FIAT_OIL_DEGRAD");
        if (oil != null) f.add(new Finding(INFO, String.format(Locale.ROOT, "Ресурс масла по расчёту блока: осталось %.0f %% (так это называет и AlfaOBD: «Remaining percentage of not exhausted engine oil»).", oil)));
        Double water = num(m, "FIAT_WATER_FUEL_KM");
        if (water != null && water > 0) {
            f.add(new Finding(WARN, String.format(Locale.ROOT, "Блок записал %.0f км с сигналом «вода в топливе».", water)));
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
            boolean bad = Math.abs(worst) > 2;
            f.add(new Finding(bad ? WARN : OK, "Поправки форсунок по цилиндрам: " + String.join(" · ", inj) + ". Норма — от −2 до +2 на прогретом двигателе "
                    + "на холостом (сервисная таблица Fiat, по fiatforum; так же на форуме MultiECUScan)."
                    + (bad ? String.format(Locale.ROOT, " У цилиндра %d поправка %+.2f — за пределами нормы: форсунку этого цилиндра проверить. "
                    + "Если замер был не на прогретом холостом — повторите на прогретом.", worstCyl, worst) : " Все в норме.")));
        }
        return f;
    }

    // ---------------- замеры ----------------

    /** Один замер: обороты, MAP, воздух на впуске, расход воздуха и дизельные показатели. NaN — машина не отдала. */
    static final class Sample {
        double rpm = Double.NaN, map = Double.NaN, iat = Double.NaN, maf = Double.NaN;
        double boostCmd = Double.NaN, boostAct = Double.NaN, egrCmd = Double.NaN, egrAct = Double.NaN, egrErr = Double.NaN;
        double railCmd = Double.NaN, railAct = Double.NaN, dpfDp = Double.NaN, speed = Double.NaN;
        /** 3.13.5: турбина по данным блока Fiat (OBDb FIAT-Panda) — если стандартный PID 70 машина не отдаёт. */
        double vgtCmd = Double.NaN, vgtAct = Double.NaN, fiatBoost = Double.NaN;
        /** 3.14.2 (владелец: «Alfa OBD это читает»): засорённость сажевого фильтра по блоку Fiat, %. */
        double soot = Double.NaN;
    }

    static final java.util.Set<String> FIAT_TURBO = new java.util.HashSet<>(java.util.Arrays.asList("FIAT_189F", "FIAT_18A0", "FIAT_195A",
            "FIAT_RAIL_CMD", "FIAT_RAIL", "FIAT_DPF_DP", "FIAT_SOOT_PCT"));

    /** Что отвечает: PID → да/нет (чтобы не спрашивать в каждом замере то, чего нет). */
    static final class Session {
        final ObdConnection obd;
        final Map<Integer, Boolean> has = new LinkedHashMap<>();
        final Map<Integer, List<ModelData.Sig>> sigs = new LinkedHashMap<>();

        Session(ObdConnection obd) throws IOException {
            this.obd = obd;
            for (ModelData.Command c : model().cmds) sigs.put(Integer.parseInt(c.d, 16), c.sigs);
            ModelData.physicalMode(obd);
            stdAddress();
        }

        /**
         * 3.13.7 (журнал Doblò 15.12): на CAN 29 бит блок двигателя на прямой адрес (18DA10F1) отвечает на режим 01
         * «служба не поддерживается» (7F 01 11), а на общий (18DB33F1) — данными. Поэтому там — общий адрес, ответы от любого блока.
         */
        private void stdAddress() throws IOException {
            if (obd.can29) {
                obd.send("ATSH 7DF", 1000);
                obd.send("ATAR", 1000);
            } else {
                ModelData.address(obd, "7E0", "7E8");
            }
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
            if ((Double.isNaN(x.boostAct) || Double.isNaN(x.railAct) || Double.isNaN(x.dpfDp)) && !Boolean.FALSE.equals(fiat)) fiatTurbo(x);
            return x;
        }

        /** null — ещё не пробовали, false — блок Fiat не ответил (не Fiat), дальше не спрашиваем. */
        Boolean fiat;

        /**
         * 3.13.9 (журнал Doblò 15.12): около нуля значение «перескакивает» на 100 % (команда 100 при факте 0.1 и наоборот) —
         * это маленькое отрицательное число в беззнаковой записи; 99.9–100 % считаю как 0.
         */
        static double vgt(double v) {
            return v >= 99.9 ? v - 100 : v;
        }

        private void fiatTurbo(Sample x) throws IOException {
            boolean any = false;
            for (ModelData.Value v : ModelData.read(obd, fiatModel(), 0, s -> FIAT_TURBO.contains(s.id), "Замеры дизеля: турбина")) {
                any = true;
                switch (v.sig.id) {
                    case "FIAT_189F": x.vgtCmd = vgt(v.num); break;
                    case "FIAT_18A0": x.vgtAct = vgt(v.num); break;
                    case "FIAT_195A": x.fiatBoost = v.num; break;
                    // 3.14.2: стандартных PID 6D/7A у Doblò нет — рампа (бар → кПа, как у стандарта) и сажевый фильтр из блока Fiat
                    case "FIAT_RAIL_CMD": if (Double.isNaN(x.railCmd)) x.railCmd = v.num * 100; break;
                    case "FIAT_RAIL": if (Double.isNaN(x.railAct)) x.railAct = v.num * 100; break;
                    case "FIAT_DPF_DP": if (Double.isNaN(x.dpfDp)) x.dpfDp = v.num; break;
                    case "FIAT_SOOT_PCT": x.soot = v.num; break;
                    default: break;
                }
            }
            if (fiat == null) fiat = any;
            ModelData.physicalMode(obd);
            stdAddress();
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
     * Цифры по замерам одного этапа. 3.12: без собственных порогов — показываю, что машина отдала (команда блока и факт), и какую
     * ошибку ставит сам блок двигателя, если расхождение выходит за его заводской допуск (коды SAE J2012).
     */
    static List<Finding> analyzePhase(String phase, List<Sample> l) {
        List<Finding> f = new ArrayList<>();
        if (l.size() < 3) {
            f.add(new Finding(INFO, "Мало замеров — повторите этап."));
            return f;
        }
        String where = IDLE.equals(phase) ? "на холостом" : HIGH.equals(phase) ? "на 2500 об/мин" : "в движении";
        double rpm = avg(l, x -> x.rpm);
        if (IDLE.equals(phase)) {
            double sq = 0, mn = Double.MAX_VALUE, mx = 0;
            int n = 0;
            for (Sample x : l) {
                if (Double.isNaN(x.rpm)) continue;
                sq += (x.rpm - rpm) * (x.rpm - rpm);
                n++;
                mn = Math.min(mn, x.rpm);
                mx = Math.max(mx, x.rpm);
            }
            double sd = n > 1 ? Math.sqrt(sq / (n - 1)) : 0;
            f.add(new Finding(INFO, String.format(Locale.ROOT, "Обороты холостого: в среднем %.0f, от %.0f до %.0f (разброс ±%.0f), замеров %d.", rpm, mn, mx, sd, n)));
        }
        double rc = avg(l, x -> x.railCmd), ra = avg(l, x -> x.railAct);
        if (!Double.isNaN(rc) && !Double.isNaN(ra) && rc > 0) {
            f.add(new Finding(INFO, String.format(Locale.ROOT, "Давление топлива в рампе %s: команда блока %.0f бар, фактически %.0f бар (%+.1f %%). "
                    + "Если расхождение выходит за допуск, блок сам ставит ошибку P0087 (давление низкое) или P0088 (высокое).", where, rc / 100, ra / 100, (ra - rc) * 100 / rc)));
        }
        double ec = avg(l, x -> x.egrCmd), ea = avg(l, x -> x.egrAct), ee = avg(l, x -> x.egrErr);
        if (!Double.isNaN(ec) || !Double.isNaN(ea) || !Double.isNaN(ee)) {
            f.add(new Finding(INFO, String.format(Locale.ROOT, "Клапан EGR %s: команда %s, фактически %s, отклонение %s (SAE J1979, PID 69). Неисправность EGR блок отмечает ошибками P0400–P0409.",
                    where, pct(ec), pct(ea), pct(ee))));
        }
        double bc = avg(l, x -> x.boostCmd), ba = avg(l, x -> x.boostAct);
        if (DRIVE.equals(phase)) {
            double worst = 0, atRpm = 0;
            for (Sample x : l) {
                if (Double.isNaN(x.boostCmd) || Double.isNaN(x.boostAct)) continue;
                double gap = x.boostCmd - x.boostAct;
                if (gap > worst) { worst = gap; atRpm = x.rpm; }
            }
            if (!Double.isNaN(bc)) {
                f.add(new Finding(INFO, String.format(Locale.ROOT, "Наддув в движении: наибольшая нехватка до команды блока — %.0f кПа (при %.0f об/мин). "
                        + "Недодув блок отмечает ошибкой P0299; утечку во впуске (патрубки, интеркулер) видно именно в разгоне под нагрузкой.", worst, atRpm)));
            }
        } else if (!Double.isNaN(bc) && !Double.isNaN(ba)) {
            f.add(new Finding(INFO, String.format(Locale.ROOT, "Наддув %s: команда %.0f кПа, фактически %.0f кПа (абсолютное давление).", where, bc, ba)));
        }
        double vc = avg(l, x -> x.vgtCmd), va = avg(l, x -> x.vgtAct), fb = avg(l, x -> x.fiatBoost);
        if (!Double.isNaN(vc) || !Double.isNaN(va) || !Double.isNaN(fb)) {
            String t = String.format(Locale.ROOT, "Турбина %s (данные блока Fiat, OBDb FIAT-Panda): геометрия — команда %s, фактически %s",
                    where, pct(vc), pct(va));
            if (!Double.isNaN(fb)) t += String.format(Locale.ROOT, "; давление наддува %.0f кПа (абсолютное)", fb);
            double worst = 0, atRpm = 0;
            for (Sample x : l) {
                if (Double.isNaN(x.vgtCmd) || Double.isNaN(x.vgtAct)) continue;
                double gap = Math.abs(x.vgtCmd - x.vgtAct);
                if (gap > worst) { worst = gap; atRpm = x.rpm; }
            }
            if (worst > 0) t += String.format(Locale.ROOT, ". Наибольшее расхождение команды и факта — %.0f %% (при %.0f об/мин)", worst, atRpm);
            t += ". Если факт заметно и подолгу не догоняет команду — геометрия турбины подклинивает (нагар) или неисправен её привод; "
                    + "недодув блок отмечает ошибкой P0299, перенаддув — P0234. Допуск Fiat в открытых источниках не найден — здесь только цифры.";
            f.add(new Finding(INFO, t));
        }
        double soot = avg(l, x -> x.soot);
        if (!Double.isNaN(soot)) {
            f.add(new Finding(INFO, String.format(Locale.ROOT, "Сажевый фильтр: засорённость по расчёту блока %.0f %% (данные блока Fiat, OBDb FIAT-Panda). "
                    + "При заполнении блок сам запускает выжиг; если выжиг не проходит — ставит ошибку и лампу.", soot)));
        }
        double maf = avg(l, x -> x.maf), map = avg(l, x -> x.map), iat = avg(l, x -> x.iat);
        if (!Double.isNaN(maf)) {
            f.add(new Finding(INFO, String.format(Locale.ROOT, "Расход воздуха %s: %.1f г/с%s%s. Неисправность датчика расхода блок отмечает ошибками P0100–P0104.", where, maf,
                    Double.isNaN(map) ? "" : String.format(Locale.ROOT, ", давление во впуске %.0f кПа", map),
                    Double.isNaN(iat) ? "" : String.format(Locale.ROOT, ", воздух %.0f °C", iat))));
        }
        double dp = avg(l, x -> x.dpfDp);
        if (!Double.isNaN(dp)) f.add(new Finding(INFO, String.format(Locale.ROOT, "Сажевый фильтр %s: перепад давления %.2f кПа (%.0f мбар).", where, dp, dp * 10)));
        return f;
    }

    private static String pct(double v) {
        return Double.isNaN(v) ? "—" : String.format(Locale.ROOT, "%.0f %%", v);
    }

    /** Перепад сажевого фильтра на холостом и на 2500 об/мин (кПа) против неофициальных цифр для 500L 1.3 MultiJet. */
    static Finding dpfCompare(double idle, double high) {
        if (Double.isNaN(idle) || Double.isNaN(high)) return null;
        return new Finding(INFO, String.format(Locale.ROOT, "Перепад на сажевом фильтре: холостой %.0f мбар, 2500 об/мин %.0f мбар. Для сравнения: холостой 5–25 мбар, "
                + "2500 об/мин — до 100 мбар (Fiat 500L 1.3 MultiJet, diagzone.it, неофициальные данные).", idle * 10, high * 10));
    }

    static String report(Map<String, ModelData.Value> once, List<Finding> fs) {
        StringBuilder sb = new StringBuilder("ДИЗЕЛЬ И САЖЕВЫЙ ФИЛЬТР\n");
        for (Finding f : fs) sb.append(f.state == WARN || f.state == BAD ? " ⚠ " : "  ").append(f.text).append("\n");
        for (ModelData.Value v : once.values()) sb.append("  ").append(v.sig.name).append(": ").append(v.text).append("\n");
        return sb.toString();
    }
}
