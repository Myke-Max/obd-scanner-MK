package pt.mkmedia.obdscanner;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 3.18.0 (владелец: «какие ещё способы проверить форсунки через приложение? … делай тест»): проверка форсунок на прогретом
 * моторе в три этапа — холостой (поправки по цилиндрам, рампа, регулятор ТНВД, пробные показатели впрыска и расхода Fiat),
 * резкий газ (успевает ли давление в рампе за командой блока), выключение (как падает давление в рампе, пока блок ещё
 * отвечает), — и сравнение холодных запусков между собой. Только чтение. Своих норм нет (правило проекта): поправки — по
 * норме с источником (±2 мм³/такт на прогретом холостом, сервисная таблица Fiat по fiatforum), остальное — цифры машины и
 * сравнение с прошлыми проверками этой же машины.
 * Показатели: Fiat Marelli (fiat_marelli_diesel.json), стандарт SAE J1979 и пробные Fiat (injector_check.json), у модели из
 * базы OBDb — поправки по цилиндрам и давление в рампе (по названию показателя).
 */
final class InjectorCheck {
    private InjectorCheck() {}

    static final String RES = "injector_check.json";
    static final String IDLE = "idle", SNAP = "snap", OFF = "off";
    static final int IDLE_SEC = 60, SNAP_SEC = 45, OFF_SEC = 20, OFF_WAIT_SEC = 60;
    static final int MAX_CYL = 8;
    static final double RUNNING_RPM = ColdStart.RUNNING_RPM;
    static final double STOP_RPM = 50;
    /** Резкий газ: начало — обороты выше холостых на 500, конец — вернулись ниже холостых + 250 (только разметка замеров). */
    static final double SNAP_UP = 500, SNAP_DOWN = 250;

    static ModelData.Model model() throws IOException {
        return ModelData.loadResource(RES);
    }

    // ---------------- замер ----------------

    static final class Sample {
        long ms;
        double rpm = Double.NaN, cool = Double.NaN, railCmd = Double.NaN, rail = Double.NaN, mprop = Double.NaN,
                mainQ = Double.NaN, pilotQ = Double.NaN, injTime = Double.NaN, flow = Double.NaN, status = Double.NaN;
        final double[] inj = new double[MAX_CYL];
        /** Роль → id показателя, который её дал (для быстрых замеров — только эти). */
        final Map<String, String> roleId = new LinkedHashMap<>();
        final Map<String, Double> all = new LinkedHashMap<>();

        Sample() {
            Arrays.fill(inj, Double.NaN);
        }

        boolean empty() {
            return all.isEmpty();
        }

        int cylinders() {
            int n = 0;
            for (int i = 0; i < MAX_CYL; i++) if (!Double.isNaN(inj[i])) n = i + 1;
            return n;
        }
    }

    static final Set<String> FIAT_IDS = new HashSet<>(Arrays.asList(ColdStart.IDS));

    /** Поправка/отклонение впрыска по цилиндру в названии показателя модели OBDb (VAG, Fiat, Alfa…). */
    static final Pattern INJ_RX = Pattern.compile(
            "(?i)(injection (amount|quantity) deviation|injection adj|fuel correction|injector correction|quantity correction)\\D*?cyl(?:inder)?\\D{0,3}(\\d)");
    static final Pattern RAIL_RX = Pattern.compile("(?i)rail pressure");
    static final Pattern CMD_RX = Pattern.compile("(?i)command|desired|set.?point|specified|target|nominal");

    /** Показатель модели из базы, нужный проверке: поправки по цилиндрам и давление в рампе. */
    static boolean related(ModelData.Sig s) {
        String n = s.name == null ? "" : s.name;
        return INJ_RX.matcher(n).find() || (RAIL_RX.matcher(n).find() && !n.toLowerCase(Locale.ROOT).contains("temp") && bar(s, 1) != null);
    }

    /** Давление в бар по единице показателя (decode уже перевёл psi в бар); неизвестная единица — null. */
    static Double bar(ModelData.Sig s, double v) {
        String u = s.unit == null ? "" : s.unit;
        switch (u) {
            case "kilopascal": return v / 100;
            case "megapascal": return v * 10;
            case "bars": case "bar": case "psi": return v;
            default: return null;
        }
    }

    /** Источники: Fiat (если группа Fiat) — первым, у него обороты и рампа с одного адреса; модель из базы; стандарт. */
    static List<DpfMonitor.Source> sources(boolean fiat, ModelData.Model car) throws IOException {
        List<DpfMonitor.Source> l = new ArrayList<>();
        ModelData.Model own = model();
        if (fiat) {
            l.add(new DpfMonitor.Source(DieselCheck.fiatModel(), s -> FIAT_IDS.contains(s.id), "Форсунки: Fiat"));
            l.add(new DpfMonitor.Source(own, s -> s.cmd != null && s.cmd.h.length() == 4, "Форсунки: Fiat, пробные"));
        }
        if (car != null) l.add(new DpfMonitor.Source(car, InjectorCheck::related, "Форсунки: модель"));
        l.add(new DpfMonitor.Source(own, s -> s.cmd == null || s.cmd.h.length() != 4, "Форсунки: стандарт"));
        return l;
    }

    /** Один замер. only — только эти id (быстрые замеры), null — все. keep — держать адрес блока между замерами. */
    static Sample read(ObdConnection obd, List<DpfMonitor.Source> src, long ms, Set<String> only, boolean keep) throws IOException {
        Sample x = new Sample();
        x.ms = ms;
        for (DpfMonitor.Source s : src) {
            for (ModelData.Value v : ModelData.read(obd, s.model, 0, sig -> s.want.ok(sig) && (only == null || only.contains(sig.id)), s.stage, keep)) {
                put(x, v.sig, v.num);
            }
        }
        return x;
    }

    /** Значение по роли; роль занимает первый источник, который её дал. */
    static void put(Sample x, ModelData.Sig s, double v) {
        String id = s.id;
        x.all.put(id, v);
        switch (id) {
            case "FIAT_1000": case "STD_RPM": role(x, "rpm", id, v); return;
            case "FIAT_1003": case "STD_ECT": role(x, "cool", id, v); return;
            case "FIAT_RAIL_CMD": role(x, "railCmd", id, v); return;
            case "STD_FRP_CMD": role(x, "railCmd", id, v / 100); return;   // кПа → бар
            case "FIAT_RAIL": role(x, "rail", id, v); return;
            case "STD_FRP": role(x, "rail", id, v / 100); return;
            case "FIAT_18D0": role(x, "mprop", id, v); return;
            case "FIAT_INJ1": role(x, "inj1", id, v); return;
            case "FIAT_INJ2": role(x, "inj2", id, v); return;
            case "FIAT_INJ3": role(x, "inj3", id, v); return;
            case "FIAT_INJ4": role(x, "inj4", id, v); return;
            case "FIAT_MAIN_Q": role(x, "mainQ", id, v); return;
            case "FIAT_PILOT_Q": role(x, "pilotQ", id, v); return;
            case "FIAT_INJ_TIME": role(x, "injTime", id, v); return;
            case "FIAT_FUEL_FLOW": role(x, "flow", id, v); return;
            case "FIAT_ENGINE_STATUS": role(x, "status", id, v); return;
            default: break;
        }
        String n = s.name == null ? "" : s.name;
        Matcher m = INJ_RX.matcher(n);
        if (m.find()) {
            int cyl = Integer.parseInt(m.group(3));
            if (cyl >= 1 && cyl <= MAX_CYL) role(x, "inj" + cyl, id, v);
            return;
        }
        if (RAIL_RX.matcher(n).find()) {
            Double b = bar(s, v);
            if (b != null) role(x, CMD_RX.matcher(n).find() ? "railCmd" : "rail", id, b);
        }
    }

    private static void role(Sample x, String role, String id, double v) {
        if (x.roleId.containsKey(role) || Double.isNaN(v)) return;
        x.roleId.put(role, id);
        switch (role) {
            case "rpm": x.rpm = v; break;
            case "cool": x.cool = v; break;
            case "railCmd": x.railCmd = v; break;
            case "rail": x.rail = v; break;
            case "mprop": x.mprop = v; break;
            case "mainQ": x.mainQ = v; break;
            case "pilotQ": x.pilotQ = v; break;
            case "injTime": x.injTime = v; break;
            case "flow": x.flow = v; break;
            case "status": x.status = v; break;
            default:
                if (role.startsWith("inj")) x.inj[Integer.parseInt(role.substring(3)) - 1] = v;
                break;
        }
    }

    /** id для быстрых замеров (резкий газ, выключение): обороты и рампа — те, что ответили в полном замере. */
    static Set<String> fastIds(Sample full) {
        Set<String> s = new LinkedHashSet<>();
        for (String r : new String[]{"rpm", "railCmd", "rail"}) {
            String id = full.roleId.get(r);
            if (id != null) s.add(id);
        }
        return s;
    }

    // ---------------- холостой ----------------

    static final class Idle {
        int n, cyl;
        double rpm = Double.NaN, rpmSd = Double.NaN, cool = Double.NaN, railCmd = Double.NaN, railDev = Double.NaN, mprop = Double.NaN,
                mainQ = Double.NaN, pilotQ = Double.NaN, injTime = Double.NaN, flow = Double.NaN;
        final double[] inj = new double[MAX_CYL], injMin = new double[MAX_CYL], injMax = new double[MAX_CYL];

        Idle() {
            Arrays.fill(inj, Double.NaN);
            Arrays.fill(injMin, Double.NaN);
            Arrays.fill(injMax, Double.NaN);
        }
    }

    interface Get {
        double of(Sample x);
    }

    static double[] stat(List<Sample> l, Get g) {
        double sum = 0, mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE, sq = 0;
        int n = 0;
        for (Sample x : l) {
            double v = g.of(x);
            if (Double.isNaN(v)) continue;
            n++;
            sum += v;
            mn = Math.min(mn, v);
            mx = Math.max(mx, v);
        }
        if (n == 0) return new double[]{Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0};
        double avg = sum / n;
        for (Sample x : l) {
            double v = g.of(x);
            if (!Double.isNaN(v)) sq += (v - avg) * (v - avg);
        }
        return new double[]{avg, mn, mx, n > 1 ? Math.sqrt(sq / (n - 1)) : 0, n};
    }

    static Idle idle(List<Sample> l) {
        Idle r = new Idle();
        r.n = l.size();
        double[] rpm = stat(l, x -> x.rpm);
        r.rpm = rpm[0];
        r.rpmSd = rpm[3];
        r.cool = stat(l, x -> x.cool)[0];
        r.railCmd = stat(l, x -> x.railCmd)[0];
        r.railDev = stat(l, x -> Double.isNaN(x.railCmd) || Double.isNaN(x.rail) || x.railCmd <= 0 ? Double.NaN : (x.rail - x.railCmd) * 100 / x.railCmd)[0];
        r.mprop = stat(l, x -> x.mprop)[0];
        r.mainQ = stat(l, x -> x.mainQ)[0];
        r.pilotQ = stat(l, x -> x.pilotQ)[0];
        r.injTime = stat(l, x -> x.injTime)[0];
        r.flow = stat(l, x -> x.flow)[0];
        for (int c = 0; c < MAX_CYL; c++) {
            final int cc = c;
            double[] s = stat(l, x -> x.inj[cc]);
            r.inj[c] = s[0];
            r.injMin[c] = s[1];
            r.injMax[c] = s[2];
            if (!Double.isNaN(s[0])) r.cyl = c + 1;
        }
        return r;
    }

    /** Подходит ли замер к холостому: обороты 500–1000 (как «Замеры дизеля»). */
    static boolean idleFits(Sample x) {
        return !Double.isNaN(x.rpm) && x.rpm > 500 && x.rpm < 1000;
    }

    // ---------------- резкий газ ----------------

    static final class Snap {
        long startMs, peakMs;
        double base, peakRpm = Double.NaN, riseSec = Double.NaN, shortPct = Double.NaN, cmdMax = Double.NaN, railMax = Double.NaN;
    }

    /** Холостые обороты для разметки: медиана замеров ниже 1200 об/мин; нет таких — NaN. */
    static double base(List<Sample> l) {
        List<Double> v = new ArrayList<>();
        for (Sample x : l) if (!Double.isNaN(x.rpm) && x.rpm >= RUNNING_RPM && x.rpm < 1200) v.add(x.rpm);
        if (v.isEmpty()) return Double.NaN;
        java.util.Collections.sort(v);
        return v.get(v.size() / 2);
    }

    /**
     * Нажатия газа в записи: начало — обороты выше base+500, конец — ниже base+250. По каждому: пик оборотов, время от последнего
     * замера на холостых до пика, наибольший недобор давления в рампе против команды блока, %, наибольшие команда и факт.
     * Незаконченное (обороты не вернулись) — не считается.
     */
    static List<Snap> snaps(List<Sample> l, double base) {
        List<Snap> out = new ArrayList<>();
        if (Double.isNaN(base)) return out;
        int i = 0;
        while (i < l.size()) {
            Sample x = l.get(i);
            if (Double.isNaN(x.rpm) || x.rpm < base + SNAP_UP) { i++; continue; }
            int from = i;
            while (from > 0 && (Double.isNaN(l.get(from - 1).rpm) || l.get(from - 1).rpm >= base + SNAP_DOWN)) from--;
            if (from > 0) from--;
            int to = i;
            while (to < l.size() && (Double.isNaN(l.get(to).rpm) || l.get(to).rpm > base + SNAP_DOWN)) to++;
            if (to >= l.size()) break;   // обороты не вернулись — нажатие не закончено
            Snap s = new Snap();
            s.base = base;
            s.startMs = l.get(from).ms;
            double shortMax = Double.NaN, cmdMax = Double.NaN, railMax = Double.NaN;
            for (int k = from; k <= to; k++) {
                Sample y = l.get(k);
                if (!Double.isNaN(y.rpm) && (Double.isNaN(s.peakRpm) || y.rpm > s.peakRpm)) {
                    s.peakRpm = y.rpm;
                    s.peakMs = y.ms;
                }
                if (!Double.isNaN(y.railCmd) && (Double.isNaN(cmdMax) || y.railCmd > cmdMax)) cmdMax = y.railCmd;
                if (!Double.isNaN(y.rail) && (Double.isNaN(railMax) || y.rail > railMax)) railMax = y.rail;
                if (!Double.isNaN(y.railCmd) && !Double.isNaN(y.rail) && y.railCmd > 0) {
                    double sh = (y.railCmd - y.rail) * 100 / y.railCmd;
                    if (Double.isNaN(shortMax) || sh > shortMax) shortMax = sh;
                }
            }
            s.riseSec = (s.peakMs - s.startMs) / 1000.0;
            s.shortPct = shortMax;
            s.cmdMax = cmdMax;
            s.railMax = railMax;
            out.add(s);
            i = to + 1;
        }
        return out;
    }

    // ---------------- выключение ----------------

    static final class Decay {
        boolean stopped;
        long t0;
        double p0 = Double.NaN, p1 = Double.NaN, p2 = Double.NaN, p5 = Double.NaN, p10 = Double.NaN, halfSec = Double.NaN, answeredSec = Double.NaN;
    }

    /**
     * Падение давления после выключения: отсчёт — последний замер, когда мотор ещё работал (обороты ≥ 400), p0 — давление в нём.
     * Дальше — давление через 1, 2, 5, 10 с (между замерами — по прямой), за сколько упало вдвое, сколько секунд блок отвечал.
     */
    static Decay decay(List<Sample> l) {
        Decay d = new Decay();
        int last = -1;
        for (int i = 0; i < l.size(); i++) {
            double r = l.get(i).rpm;
            if (!Double.isNaN(r) && r >= RUNNING_RPM) last = i;
            else if (last >= 0 && !Double.isNaN(r) && r < STOP_RPM) { d.stopped = true; break; }
        }
        if (!d.stopped || last < 0) return d;
        d.t0 = l.get(last).ms;
        d.p0 = l.get(last).rail;
        List<double[]> pts = new ArrayList<>();   // {секунды от t0, давление}
        for (int i = last; i < l.size(); i++) if (!Double.isNaN(l.get(i).rail)) pts.add(new double[]{(l.get(i).ms - d.t0) / 1000.0, l.get(i).rail});
        if (pts.isEmpty() || Double.isNaN(d.p0)) return d;
        d.answeredSec = pts.get(pts.size() - 1)[0];
        d.p1 = at(pts, 1);
        d.p2 = at(pts, 2);
        d.p5 = at(pts, 5);
        d.p10 = at(pts, 10);
        for (int i = 1; i < pts.size(); i++) {
            double[] a = pts.get(i - 1), b = pts.get(i);
            if (b[1] <= d.p0 / 2) {
                d.halfSec = b[1] == a[1] ? b[0] : a[0] + (b[0] - a[0]) * (a[1] - d.p0 / 2) / (a[1] - b[1]);
                break;
            }
        }
        return d;
    }

    /** Давление в момент t по точкам (между соседними — по прямой); за пределами записи — NaN. */
    static double at(List<double[]> pts, double t) {
        for (int i = 1; i < pts.size(); i++) {
            double[] a = pts.get(i - 1), b = pts.get(i);
            if (t >= a[0] && t <= b[0]) return b[0] == a[0] ? b[1] : a[1] + (b[1] - a[1]) * (t - a[0]) / (b[0] - a[0]);
        }
        return Double.NaN;
    }

    // ---------------- холодные запуски: сравнение ----------------

    /** Итог одного холодного запуска для сравнения: первая минута после пуска и последняя минута записи, по цилиндрам. */
    static final class ColdRun {
        long start;
        int n;
        double cool0 = Double.NaN, coolEnd = Double.NaN, fuel0 = Double.NaN;
        final double[] first = {Double.NaN, Double.NaN, Double.NaN, Double.NaN}, last = {Double.NaN, Double.NaN, Double.NaN, Double.NaN};

        JSONObject json() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("t", start).put("n", n);
            putD(o, "c0", cool0);
            putD(o, "c1", coolEnd);
            putD(o, "f0", fuel0);
            o.put("a", arr(first)).put("b", arr(last));
            return o;
        }

        static ColdRun of(JSONObject o) {
            ColdRun r = new ColdRun();
            r.start = o.optLong("t");
            r.n = o.optInt("n");
            r.cool0 = o.optDouble("c0", Double.NaN);
            r.coolEnd = o.optDouble("c1", Double.NaN);
            r.fuel0 = o.optDouble("f0", Double.NaN);
            read(o.optJSONArray("a"), r.first);
            read(o.optJSONArray("b"), r.last);
            return r;
        }
    }

    static void putD(JSONObject o, String k, double v) throws JSONException {
        if (!Double.isNaN(v) && !Double.isInfinite(v)) o.put(k, v);
    }

    static JSONArray arr(double[] v) throws JSONException {
        JSONArray a = new JSONArray();
        for (double x : v) a.put(Double.isNaN(x) ? JSONObject.NULL : (Object) x);
        return a;
    }

    static void read(JSONArray a, double[] into) {
        if (a == null) return;
        for (int i = 0; i < into.length && i < a.length(); i++) into[i] = a.isNull(i) ? Double.NaN : a.optDouble(i, Double.NaN);
    }

    /** Итог записи холодного запуска; меньше трёх замеров с заведённым мотором — null. */
    static ColdRun coldRun(long start, List<ColdStart.Sample> all) {
        List<ColdStart.Sample> run = ColdStart.running(all);
        if (run.size() < 3) return null;
        ColdRun r = new ColdRun();
        r.start = start;
        r.n = run.size();
        r.cool0 = run.get(0).cool;
        r.coolEnd = run.get(run.size() - 1).cool;
        r.fuel0 = run.get(0).fuel;
        List<List<ColdStart.Sample>> w = ColdStart.windows(run);
        for (int c = 0; c < 4; c++) {
            final int cc = c;
            r.first[c] = ColdStart.stat(w.get(0), x -> x.inj[cc]).avg;
            if (w.get(1).size() >= 3) r.last[c] = ColdStart.stat(w.get(1), x -> x.inj[cc]).avg;
        }
        return r;
    }

    private static final Pattern LOG_START = Pattern.compile("^(\\d\\d)\\.(\\d\\d) (\\d\\d):(\\d\\d):(\\d\\d)\\.\\d+ Холодный запуск: запись начата");
    private static final Pattern LOG_SAMPLE = Pattern.compile("^\\S+ \\S+ Холодный запуск: +(\\d+) с \\| об (\\S+) \\| ОЖ (\\S+) \\| топл (\\S+) \\| "
            + "рампа (\\S+)/(\\S+) бар \\| ТНВД (\\S+) \\| форсунки (\\S+) (\\S+) (\\S+) (\\S+) \\| (\\S+)");

    /**
     * Холодные запуски из журнала телефона (строки «Холодный запуск: N с | …», которые пишет запись с 3.13) — чтобы сравнение
     * было и по запускам до 3.18.0. Год в журнале не пишется: текущий, а если дата получается в будущем — прошлый.
     */
    static List<ColdRun> fromLog(String log, long now) {
        List<ColdRun> out = new ArrayList<>();
        long start = -1;
        List<ColdStart.Sample> cur = new ArrayList<>();
        for (String line : log.split("\n")) {
            Matcher m = LOG_START.matcher(line);
            if (m.find()) {
                ColdRun r = start > 0 ? coldRun(start, cur) : null;
                if (r != null) out.add(r);
                cur = new ArrayList<>();
                start = when(m, now);
                continue;
            }
            if (start < 0 || !line.contains("Холодный запуск:")) continue;
            Matcher s = LOG_SAMPLE.matcher(line);
            if (!s.find()) continue;
            ColdStart.Sample x = new ColdStart.Sample();
            x.ms = Long.parseLong(s.group(1)) * 1000;
            x.rpm = num(s.group(2));
            x.cool = num(s.group(3));
            x.fuel = num(s.group(4));
            x.railCmd = num(s.group(5));
            x.rail = num(s.group(6));
            x.mprop = num(s.group(7));
            for (int c = 0; c < 4; c++) x.inj[c] = num(s.group(8 + c));
            x.volt = num(s.group(12));
            cur.add(x);
        }
        ColdRun r = start > 0 ? coldRun(start, cur) : null;
        if (r != null) out.add(r);
        return out;
    }

    private static long when(Matcher m, long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        int year = c.get(Calendar.YEAR);
        c.clear();
        c.set(year, Integer.parseInt(m.group(2)) - 1, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(3)),
                Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)));
        if (c.getTimeInMillis() > now + 86_400_000L) c.add(Calendar.YEAR, -1);
        return c.getTimeInMillis();
    }

    private static double num(String s) {
        String t = s.replace("°", "").replace("%", "").replace("+", "").replace(",", ".").trim();
        if (t.isEmpty() || t.equals("—")) return Double.NaN;
        try {
            return Double.parseDouble(t);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    // ---------------- хранение (на телефоне, по машине) ----------------

    static final int MAX_RUNS = 40;

    private static SharedPreferences prefs(Context c, String name) {
        return c.getSharedPreferences(name, Context.MODE_PRIVATE);
    }

    static List<ColdRun> coldRuns(Context c, String key) {
        List<ColdRun> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c, "cold_history").getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) l.add(ColdRun.of(a.getJSONObject(i)));
        } catch (JSONException e) {
            AppLog.log("История холодных запусков не прочиталась: " + e);
        }
        return l;
    }

    /** Добавить запуски (повтор — тот же запуск в пределах минуты — не добавляется), по времени, не больше MAX_RUNS. */
    static void addColdRuns(Context c, String key, List<ColdRun> add) {
        List<ColdRun> l = coldRuns(c, key);
        for (ColdRun r : add) {
            boolean dup = false;
            for (ColdRun o : l) if (Math.abs(o.start - r.start) < 60_000) { dup = true; break; }
            if (!dup) l.add(r);
        }
        l.sort((a, b) -> Long.compare(a.start, b.start));
        while (l.size() > MAX_RUNS) l.remove(0);
        try {
            JSONArray a = new JSONArray();
            for (ColdRun r : l) a.put(r.json());
            prefs(c, "cold_history").edit().putString(key, a.toString()).apply();
        } catch (JSONException e) {
            AppLog.log("История холодных запусков не записалась: " + e);
        }
    }

    static boolean coldImported(Context c, String key) {
        return prefs(c, "cold_history").getBoolean("imported_" + key, false);
    }

    static void markColdImported(Context c, String key) {
        prefs(c, "cold_history").edit().putBoolean("imported_" + key, true).apply();
    }

    /** Проверки форсунок: одна запись на проверку (t — начало), этапы дописываются в неё по мере прохождения. */
    static List<JSONObject> checks(Context c, String key) {
        List<JSONObject> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c, "inj_history").getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) l.add(a.getJSONObject(i));
        } catch (JSONException e) {
            AppLog.log("История проверок форсунок не прочиталась: " + e);
        }
        return l;
    }

    static void saveCheck(Context c, String key, JSONObject o) {
        List<JSONObject> l = checks(c, key);
        long t = o.optLong("t");
        boolean put = false;
        for (int i = 0; i < l.size(); i++) if (l.get(i).optLong("t") == t) { l.set(i, o); put = true; }
        if (!put) l.add(o);
        while (l.size() > MAX_RUNS) l.remove(0);
        JSONArray a = new JSONArray();
        for (JSONObject x : l) a.put(x);
        prefs(c, "inj_history").edit().putString(key, a.toString()).apply();
    }

    /** Итог этапа — в запись проверки. */
    static void putIdle(JSONObject o, Idle r) throws JSONException {
        putD(o, "cool", r.cool);
        putD(o, "rpm", r.rpm);
        putD(o, "railDev", r.railDev);
        putD(o, "mprop", r.mprop);
        putD(o, "flow", r.flow);
        putD(o, "mainQ", r.mainQ);
        if (r.cyl > 0) o.put("inj", arr(Arrays.copyOf(r.inj, r.cyl)));
    }

    static void putSnaps(JSONObject o, List<Snap> l) throws JSONException {
        o.put("snapN", l.size());
        double sh = Double.NaN, pk = Double.NaN, rise = 0;
        for (Snap s : l) {
            if (!Double.isNaN(s.shortPct) && (Double.isNaN(sh) || s.shortPct > sh)) sh = s.shortPct;
            if (!Double.isNaN(s.peakRpm) && (Double.isNaN(pk) || s.peakRpm > pk)) pk = s.peakRpm;
            rise += s.riseSec;
        }
        putD(o, "snapShort", sh);
        putD(o, "snapPeak", pk);
        if (!l.isEmpty()) putD(o, "snapRise", rise / l.size());
    }

    static void putDecay(JSONObject o, Decay d) throws JSONException {
        putD(o, "offP0", d.p0);
        putD(o, "offP2", d.p2);
        putD(o, "offP5", d.p5);
        putD(o, "offHalf", d.halfSec);
        putD(o, "offSec", d.answeredSec);
    }

    // ---------------- текст ----------------

    static String f(double v, String fmt) {
        return Double.isNaN(v) ? "—" : String.format(Locale.ROOT, fmt, v);
    }

    /** Строка замера — в журнал. */
    static String line(Sample x) {
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "%5.1f с | об %s | ОЖ %s | рампа %s/%s бар | ТНВД %s",
                x.ms / 1000.0, f(x.rpm, "%.0f"), f(x.cool, "%.0f°"), f(x.railCmd, "%.0f"), f(x.rail, "%.0f"), f(x.mprop, "%.0f%%")));
        int n = x.cylinders();
        if (n > 0) {
            sb.append(" | форсунки");
            for (int i = 0; i < n; i++) sb.append(' ').append(f(x.inj[i], "%+.2f"));
        }
        if (!Double.isNaN(x.mainQ) || !Double.isNaN(x.pilotQ)) sb.append(" | впрыск ").append(f(x.mainQ, "%.2f")).append('/').append(f(x.pilotQ, "%.2f"));
        if (!Double.isNaN(x.injTime)) sb.append(" | время ").append(f(x.injTime, "%.3f"));
        if (!Double.isNaN(x.flow)) sb.append(" | расход ").append(f(x.flow, "%.2f"));
        if (!Double.isNaN(x.status)) sb.append(" | сост ").append(f(x.status, "%.0f"));
        return sb.toString();
    }
}
