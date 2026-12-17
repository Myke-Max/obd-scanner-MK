package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 3.15 (владелец: «найди приложение VAG DPF и сделай аналогично»): монитор сажевого фильтра Fiat Marelli — как VAG DPF
 * (Google Play com.applagapp.vagdpf: идёт ли выжиг, ждёт ли он завершения, км после последнего), только для блока Fiat.
 * Показатели — OBDb FIAT-Panda (resources/fiat_marelli_diesel.json).
 *
 * Выжиг идёт — температура на входе фильтра от {@link #REGEN_C}: по FAQ VAG DPF (applagapp.com/forum, вопрос 12) активный выжиг
 * держит 550–650 °C; у Doblò владельца 17.12 во время выжига на холостом вход 628–636 °C. Порог 500 — ниже рабочего диапазона,
 * чтобы короткие провалы температуры (сброс газа) не считались концом выжига; конец — только после {@link #END_SAMPLES} замеров подряд ниже.
 */
final class DpfMonitor {
    static final double REGEN_C = 500;
    static final int END_SAMPLES = 15;           // ~30 с при опросе раз в 2 с
    static final long PERIOD_MS = 2000;

    private static final String[] IDS = {"FIAT_1000", "FIAT_1003", "FIAT_18DE", "FIAT_3915", "FIAT_DPF_DP", "FIAT_SOOT_PCT",
            "FIAT_REGEN_PROGRESS", "FIAT_DIST_SINCE_REGEN", "FIAT_REGEN_DONE", "FIAT_REGEN_INTERRUPTED", "FIAT_FORCED_REGEN",
            "FIAT_OIL_DEGRAD", "FIAT_AVG_DIST_REGENS"};
    private static final Set<String> WANT = new HashSet<>(Arrays.asList(IDS));

    static final class Sample {
        long ms;
        double rpm = Double.NaN, cool = Double.NaN, tIn = Double.NaN, tOut = Double.NaN, dp = Double.NaN, soot = Double.NaN,
                progress = Double.NaN, kmSince = Double.NaN, done = Double.NaN, interrupted = Double.NaN, forced = Double.NaN,
                oil = Double.NaN, avgKm = Double.NaN;

        boolean empty() {
            return Double.isNaN(tIn) && Double.isNaN(soot) && Double.isNaN(kmSince) && Double.isNaN(rpm);
        }

        boolean hot() {
            return !Double.isNaN(tIn) && tIn >= REGEN_C;
        }
    }

    static Sample read(ObdConnection obd, long ms) throws IOException {
        Sample x = new Sample();
        x.ms = ms;
        for (ModelData.Value v : ModelData.read(obd, DieselCheck.fiatModel(), 0, s -> WANT.contains(s.id), "Сажевый фильтр", true)) {
            put(x, v.sig.id, v.num);
        }
        return x;
    }

    static void put(Sample x, String id, double v) {
        switch (id) {
            case "FIAT_1000": x.rpm = v; break;
            case "FIAT_1003": x.cool = v; break;
            case "FIAT_18DE": x.tIn = v; break;
            case "FIAT_3915": x.tOut = v; break;
            case "FIAT_DPF_DP": x.dp = v; break;
            case "FIAT_SOOT_PCT": x.soot = v; break;
            case "FIAT_REGEN_PROGRESS": x.progress = v; break;
            case "FIAT_DIST_SINCE_REGEN": x.kmSince = v; break;
            case "FIAT_REGEN_DONE": x.done = v; break;
            case "FIAT_REGEN_INTERRUPTED": x.interrupted = v; break;
            case "FIAT_FORCED_REGEN": x.forced = v; break;
            case "FIAT_OIL_DEGRAD": x.oil = v; break;
            case "FIAT_AVG_DIST_REGENS": x.avgKm = v; break;
            default: break;
        }
    }

    /** Событие для уведомления. */
    enum Event { NONE, STARTED, FINISHED, INTERRUPTED, STOPPED }

    /** Состояние слежения: выжиг начался / закончился — по температуре на входе и счётчикам блока. */
    static final class Tracker {
        boolean active;
        int coldRow;
        double doneAtStart = Double.NaN, intAtStart = Double.NaN, maxProgress = Double.NaN;
        long startMs;

        Event feed(Sample x) {
            if (x.empty()) return Event.NONE;
            if (!active) {
                if (x.hot()) {
                    active = true;
                    coldRow = 0;
                    startMs = x.ms;
                    doneAtStart = x.done;
                    intAtStart = x.interrupted;
                    maxProgress = x.progress;
                    return Event.STARTED;
                }
                return Event.NONE;
            }
            if (!Double.isNaN(x.progress) && (Double.isNaN(maxProgress) || x.progress > maxProgress)) maxProgress = x.progress;
            boolean doneUp = !Double.isNaN(doneAtStart) && !Double.isNaN(x.done) && x.done > doneAtStart;
            boolean intUp = !Double.isNaN(intAtStart) && !Double.isNaN(x.interrupted) && x.interrupted > intAtStart;
            if (doneUp) {
                active = false;
                return Event.FINISHED;
            }
            if (intUp) {
                active = false;
                return Event.INTERRUPTED;
            }
            coldRow = x.hot() ? 0 : coldRow + 1;
            if (coldRow >= END_SAMPLES) {
                active = false;
                return Event.STOPPED;
            }
            return Event.NONE;
        }
    }

    static String line(Sample x) {
        return String.format(Locale.ROOT, "%4d с | об %s | ОЖ %s° | вход %s° выход %s° | перепад %s кПа | засорён %s %% | выжиг %s %% | после выжига %s км | выжигов %s, прервано %s",
                x.ms / 1000, f(x.rpm, "%.0f"), f(x.cool, "%.0f"), f(x.tIn, "%.0f"), f(x.tOut, "%.0f"), f(x.dp, "%.1f"), f(x.soot, "%.0f"),
                f(x.progress, "%.0f"), f(x.kmSince, "%.1f"), f(x.done, "%.0f"), f(x.interrupted, "%.0f"));
    }

    static String f(double v, String fmt) {
        return Double.isNaN(v) ? "—" : String.format(Locale.ROOT, fmt, v);
    }
}
