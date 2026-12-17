package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 3.15 (владелец: «найди приложение VAG DPF и сделай аналогично»): монитор сажевого фильтра — как VAG DPF (Google Play
 * com.applagapp.vagdpf: идёт ли выжиг, ждёт ли он завершения, км после последнего).
 * 3.16 (владелец: «отдельный раздел „фильтр и регенерация“, всё, что с этим связано, и чтобы на других машинах тоже работало»):
 * показатели из трёх мест — общие PID дизеля по стандарту SAE J1979 (7A перепад, 7C температуры, 8B выжиг, 78 выхлоп;
 * resources/saej1979_diesel.json), заводские Fiat Marelli (OBDb FIAT-Panda) и всё о фильтре из базы OBDb для модели машины
 * (VAG: масса сажи, км после выжига, зола и т. д.). Роль показателя (температура на входе, сажа…) — по id или по названию.
 *
 * Выжиг идёт: по стандарту — PID 8B «выжиг идёт» (SAE J1979-DA); иначе — температура на входе фильтра от {@link #REGEN_C}:
 * по FAQ VAG DPF (applagapp.com/forum, вопрос 12) активный выжиг держит 550–650 °C; у Doblò владельца 17.12 во время выжига
 * на холостом вход 628–636 °C. Порог 500 — ниже рабочего диапазона, чтобы сброс газа не считался концом выжига; конец — после
 * {@link #END_SAMPLES} замеров подряд ниже или когда блок прибавил счётчик завершённых/прерванных выжигов.
 */
final class DpfMonitor {
    static final double REGEN_C = 500;
    static final int END_SAMPLES = 15;           // ~30 с при опросе раз в 2 с
    static final long PERIOD_MS = 2000;

    // ---------------- откуда читать ----------------

    /** Общие PID: перепад, давление, температуры фильтра, состояние выжига, температуры выхлопа. */
    static final Set<String> STD = new HashSet<>(Arrays.asList("DPF1_DP", "DPF1_INP", "DPF1_OUTP", "DPF1_INT", "DPF1_OUTT",
            "PF_REGEN_STAT", "PF_REGEN_TYPE", "PF_REGEN_PCT", "PF_REGEN_AVGT", "PF_REGEN_AVGD", "EGT11", "EGT12", "EGT13", "EGT14"));

    /** Fiat Marelli: всё про фильтр, выжиг и масло + обороты и охлаждающая. */
    static final Set<String> FIAT = new HashSet<>(Arrays.asList("FIAT_1000", "FIAT_1003", "FIAT_18DE", "FIAT_3915", "FIAT_3914",
            "FIAT_DPF_DP", "FIAT_SOOT_PCT", "FIAT_REGEN_PROGRESS", "FIAT_DIST_SINCE_REGEN", "FIAT_REGEN_DONE", "FIAT_REGEN_STARTED",
            "FIAT_REGEN_INTERRUPTED", "FIAT_REGEN_CONSEC_INT", "FIAT_FORCED_REGEN", "FIAT_OIL_DEGRAD", "FIAT_AVG_DIST_REGENS",
            "FIAT_18ED", "FIAT_ODO"));

    /** Из базы модели — сажевый фильтр (тема «dpf»), температуры выхлопа, износ/зола/разжижение масла, AdBlue. */
    private static final Pattern RELATED = Pattern.compile("(?i)exhaust gas temp|\\begt\\b|oil (thermal )?wear|oil degrad|oil ash|"
            + "oil dilution|fuel in oil|adblue|\\bdef\\b|urea|reductant|\\bscr\\b");

    static boolean related(ModelData.Sig s) {
        return ModelData.inTopic("dpf", s) || RELATED.matcher(s.name).find();
    }

    static final class Source {
        final ModelData.Model model;
        final ModelData.Want want;
        final String stage;

        Source(ModelData.Model model, ModelData.Want want, String stage) {
            this.model = model;
            this.want = want;
            this.stage = stage;
        }
    }

    /** Источники для машины: стандарт всегда; Fiat — если машина группы Fiat; модель из базы — если подобрана. */
    static List<Source> sources(boolean fiat, ModelData.Model carModel) throws IOException {
        List<Source> l = new ArrayList<>();
        l.add(new Source(DieselCheck.model(), s -> STD.contains(s.id), "Сажевый фильтр: стандарт"));
        if (fiat) l.add(new Source(DieselCheck.fiatModel(), s -> FIAT.contains(s.id), "Сажевый фильтр: Fiat"));
        if (carModel != null) l.add(new Source(carModel, DpfMonitor::related, "Сажевый фильтр: модель"));
        return l;
    }

    // ---------------- замер ----------------

    static final class Sample {
        long ms;
        /** Всё прочитанное: id → значение (порядок чтения). */
        final Map<String, ModelData.Value> all = new LinkedHashMap<>();
        double rpm = Double.NaN, cool = Double.NaN, tIn = Double.NaN, tOut = Double.NaN, dp = Double.NaN, soot = Double.NaN,
                sootG = Double.NaN, progress = Double.NaN, kmSince = Double.NaN, done = Double.NaN, interrupted = Double.NaN,
                oil = Double.NaN, ash = Double.NaN, avgKm = Double.NaN, regenFlag = Double.NaN, egt = Double.NaN;
        /** 3.19.3: oil — ресурс масла, который ОСТАЛСЯ (Fiat 22 3813), а не износ. */
        boolean oilLeft;
        String sootUnit = "%";

        boolean empty() {
            return all.isEmpty() && Double.isNaN(tIn) && Double.isNaN(egt) && Double.isNaN(regenFlag) && Double.isNaN(soot)
                    && Double.isNaN(sootG) && Double.isNaN(kmSince);
        }

        /** Температура, по которой судим о выжиге: вход фильтра, иначе выхлоп перед ним. */
        double hotT() {
            return !Double.isNaN(tIn) ? tIn : egt;
        }

        boolean hot() {
            double t = hotT();
            return !Double.isNaN(t) && t >= REGEN_C;
        }

        /** Машина сама сообщает, идёт ли выжиг (PID 8B)? */
        boolean hasFlag() {
            return !Double.isNaN(regenFlag);
        }

        /** Можно ли вообще понять, идёт ли выжиг. */
        boolean canTell() {
            return hasFlag() || !Double.isNaN(hotT());
        }

        boolean regen() {
            return hasFlag() ? regenFlag >= 0.5 : hot();
        }
    }

    private static final Pattern PF = Pattern.compile("(?i)particulate|particle filter|\\bdpf\\b|\\bgpf\\b|soot filter");
    private static final Pattern IN = Pattern.compile("(?i)inlet|input|upstream|before|\\bin\\b");
    private static final Pattern OUT = Pattern.compile("(?i)outlet|output|downstream|after|\\bout\\b");
    private static final Pattern SOOT = Pattern.compile("(?i)soot|loading|load\\b|blockage|clogging");
    private static final Pattern ASH = Pattern.compile("(?i)\\bash\\b");
    private static final Pattern DIST = Pattern.compile("(?i)distance since (the )?last regen|since last regeneration.*distance|km since");
    private static final Pattern DIFF = Pattern.compile("(?i)differential pressure|pressure difference|diff(\\.)? press");
    private static final Pattern NOT_DIFF = Pattern.compile("(?i)offset|raw|variant|sensor raw");
    private static final Pattern OILW = Pattern.compile("(?i)oil (thermal )?wear|oil degrad");
    private static final Pattern EGT = Pattern.compile("(?i)exhaust gas temp.*(1|before)|\\begt\\b.*1|EGT11");

    static Sample read(ObdConnection obd, List<Source> src, long ms, Set<String> only) throws IOException {
        Sample x = new Sample();
        x.ms = ms;
        for (Source s : src) {
            ModelData.Want w = only == null ? s.want : sig -> s.want.ok(sig) && only.contains(sig.id);
            for (ModelData.Value v : ModelData.read(obd, s.model, 0, w, s.stage, true)) {
                if (!x.all.containsKey(v.sig.id)) x.all.put(v.sig.id, v);
            }
        }
        classify(x);
        return x;
    }

    /** Разложить прочитанное по ролям (первое подходящее). */
    static void classify(Sample x) {
        for (ModelData.Value v : x.all.values()) put(x, v);
    }

    static void put(Sample x, ModelData.Value v) {
        ModelData.Sig s = v.sig;
        if (s.map != null && !"PF_REGEN_STAT".equals(s.id)) return;
        double n = v.num;
        String id = s.id, nm = s.name == null ? "" : s.name, u = s.unit == null ? "" : s.unit;
        switch (id) {
            case "FIAT_1000": x.rpm = n; return;
            case "FIAT_1003": x.cool = n; return;
            case "FIAT_18DE": case "DPF1_INT": if (Double.isNaN(x.tIn)) x.tIn = n; return;
            case "FIAT_3915": case "DPF1_OUTT": if (Double.isNaN(x.tOut)) x.tOut = n; return;
            case "FIAT_DPF_DP": case "DPF1_DP": if (Double.isNaN(x.dp)) x.dp = n; return;
            case "FIAT_SOOT_PCT": if (Double.isNaN(x.soot)) { x.soot = n; x.sootUnit = "%"; } return;
            case "FIAT_REGEN_PROGRESS": x.progress = n; return;
            case "FIAT_DIST_SINCE_REGEN": if (Double.isNaN(x.kmSince)) x.kmSince = n; return;
            case "FIAT_REGEN_DONE": x.done = n; return;
            case "FIAT_REGEN_INTERRUPTED": x.interrupted = n; return;
            case "FIAT_OIL_DEGRAD": if (Double.isNaN(x.oil)) { x.oil = n; x.oilLeft = true; } return;   // 3.19.3: у Fiat — сколько ресурса осталось (AlfaOBD)
            case "FIAT_AVG_DIST_REGENS": case "PF_REGEN_AVGD": if (Double.isNaN(x.avgKm)) x.avgKm = n; return;
            case "PF_REGEN_STAT": x.regenFlag = n; return;
            case "PF_REGEN_PCT": if (Double.isNaN(x.soot)) { x.soot = n; x.sootUnit = "% до порога"; } return;
            case "EGT11": if (Double.isNaN(x.egt)) x.egt = n; return;
            default: break;
        }
        if (id.startsWith("FIAT_") || STD.contains(id)) return;
        boolean pf = PF.matcher(nm).find();
        if (u.equals("celsius") && pf && IN.matcher(nm).find() && !OUT.matcher(nm).find()) { if (Double.isNaN(x.tIn)) x.tIn = n; return; }
        if (u.equals("celsius") && pf && OUT.matcher(nm).find()) { if (Double.isNaN(x.tOut)) x.tOut = n; return; }
        if (u.equals("celsius") && EGT.matcher(nm).find()) { if (Double.isNaN(x.egt)) x.egt = n; return; }
        if (DIST.matcher(nm).find() && (u.equals("kilometers") || u.equals("miles"))) { if (Double.isNaN(x.kmSince)) x.kmSince = n; return; }
        if (ASH.matcher(nm).find() && pf || ASH.matcher(nm).find() && nm.toLowerCase(Locale.ROOT).contains("oil ash")) { if (Double.isNaN(x.ash)) x.ash = n; return; }
        if (SOOT.matcher(nm).find() && (u.equals("grams") || u.equals("percent")) && !ASH.matcher(nm).find()) {
            // масса сажи (г) — главное у VAG; «measured» раньше «calculated»
            if (u.equals("grams")) { if (Double.isNaN(x.sootG) || nm.toLowerCase(Locale.ROOT).contains("measured")) x.sootG = n; }
            else if (Double.isNaN(x.soot)) { x.soot = n; x.sootUnit = "%"; }
            return;
        }
        if (pf && DIFF.matcher(nm).find() && !NOT_DIFF.matcher(nm).find() && (u.equals("kilopascal") || u.equals("hectopascal") || u.equals("millibar"))) {
            if (Double.isNaN(x.dp)) x.dp = u.equals("kilopascal") ? n : n / 10;
            return;
        }
        if (OILW.matcher(nm).find() && u.equals("percent") && Double.isNaN(x.oil)) x.oil = n;
    }

    // ---------------- начало и конец выжига ----------------

    enum Event { NONE, STARTED, FINISHED, INTERRUPTED, STOPPED }

    static final class Tracker {
        boolean active;
        int coldRow;
        double doneAtStart = Double.NaN, intAtStart = Double.NaN, maxProgress = Double.NaN, maxT = Double.NaN,
                kmAtStart = Double.NaN, sootAtStart = Double.NaN;
        long startMs;

        void reset() {
            active = false;
            coldRow = 0;
        }

        Event feed(Sample x) {
            if (x.empty() || !x.canTell()) return Event.NONE;
            double t = x.hotT();
            if (!active) {
                if (x.regen()) {
                    active = true;
                    coldRow = 0;
                    startMs = x.ms;
                    doneAtStart = x.done;
                    intAtStart = x.interrupted;
                    maxProgress = x.progress;
                    maxT = t;
                    kmAtStart = x.kmSince;
                    sootAtStart = !Double.isNaN(x.sootG) ? x.sootG : x.soot;
                    return Event.STARTED;
                }
                return Event.NONE;
            }
            if (!Double.isNaN(x.progress) && (Double.isNaN(maxProgress) || x.progress > maxProgress)) maxProgress = x.progress;
            if (!Double.isNaN(t) && (Double.isNaN(maxT) || t > maxT)) maxT = t;
            boolean doneUp = !Double.isNaN(doneAtStart) && !Double.isNaN(x.done) && x.done > doneAtStart;
            boolean intUp = !Double.isNaN(intAtStart) && !Double.isNaN(x.interrupted) && x.interrupted > intAtStart;
            // км после выжига сбросились почти в ноль — блок записал новый выжиг (VAG, Fiat)
            boolean kmReset = !Double.isNaN(kmAtStart) && !Double.isNaN(x.kmSince) && kmAtStart > 20 && x.kmSince < 5;
            if (doneUp || kmReset && !intUp) {
                active = false;
                return Event.FINISHED;
            }
            if (intUp) {
                active = false;
                return Event.INTERRUPTED;
            }
            int need = x.hasFlag() ? 2 : END_SAMPLES;
            coldRow = x.regen() ? 0 : coldRow + 1;
            if (coldRow >= need) {
                active = false;
                return x.hasFlag() ? Event.FINISHED : Event.STOPPED;
            }
            return Event.NONE;
        }
    }

    // ---------------- журнал и подписи ----------------

    static String line(Sample x) {
        return String.format(Locale.ROOT, "%4d с | об %s | ОЖ %s° | вход %s° выход %s° выхлоп %s° | перепад %s кПа | сажа %s%s | выжиг %s %s%% | после выжига %s км | выжигов %s, прервано %s | масло %s %% | зола %s",
                x.ms / 1000, f(x.rpm, "%.0f"), f(x.cool, "%.0f"), f(x.tIn, "%.0f"), f(x.tOut, "%.0f"), f(x.egt, "%.0f"), f(x.dp, "%.1f"),
                !Double.isNaN(x.sootG) ? f(x.sootG, "%.1f") : f(x.soot, "%.0f"), !Double.isNaN(x.sootG) ? " г" : " %",
                x.hasFlag() ? (x.regenFlag >= 0.5 ? "да" : "нет") : "—", f(x.progress, "%.0f"), f(x.kmSince, "%.1f"),
                f(x.done, "%.0f"), f(x.interrupted, "%.0f"), f(x.oil, "%.0f"), f(x.ash, "%.1f"));
    }

    static String f(double v, String fmt) {
        return Double.isNaN(v) ? "—" : String.format(Locale.ROOT, fmt, v);
    }

    // ---------------- ошибки, связанные с фильтром ----------------

    /**
     * Коды SAE J2012 про сажевый фильтр и температуру выхлопа: P2002/P2003 (эффективность фильтра), P242F (зола), P244A/P244B
     * (перепад), P2452–P2459 (датчик перепада, частота и длительность выжига), P2463 (сажа), P2031–P2035 и P0544–P0549
     * (датчики температуры выхлопа), P2080–P2084 (температура выхлопа), P246C–P246F. Расшифровка — из базы кодов приложения.
     */
    static boolean dpfCode(String code) {
        if (code == null || code.length() < 5) return false;
        String c = code.toUpperCase(Locale.ROOT).substring(0, 5);
        if (c.equals("P2002") || c.equals("P2003") || c.equals("P242F") || c.equals("P244A") || c.equals("P244B") || c.equals("P2463")) return true;
        return inRange(c, "P2452", "P2459") || inRange(c, "P2031", "P2035") || inRange(c, "P0544", "P0549")
                || inRange(c, "P2080", "P2084") || inRange(c, "P246C", "P246F");
    }

    private static boolean inRange(String c, String lo, String hi) {
        return c.compareTo(lo) >= 0 && c.compareTo(hi) <= 0;
    }
}
