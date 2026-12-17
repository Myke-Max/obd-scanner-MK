package pt.mkmedia.obdscanner;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 3.16: история выжигов, которые застал монитор сажевого фильтра (на телефоне, по машине): когда начался, сколько шёл,
 * чем кончился, сколько км было после прошлого, наибольшая температура, сажа в начале и в конце.
 */
final class DpfHistory {
    private DpfHistory() {}

    static final int MAX = 60;

    static final class Event {
        long start, durMs;
        String end = "";          // FINISHED / INTERRUPTED / STOPPED / CUT (слежение остановлено во время выжига)
        double kmBefore = Double.NaN, maxT = Double.NaN, sootStart = Double.NaN, sootEnd = Double.NaN;
        String sootUnit = "";

        JSONObject json() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("start", start).put("dur", durMs).put("end", end).put("unit", sootUnit);
            put(o, "km", kmBefore);
            put(o, "maxT", maxT);
            put(o, "s0", sootStart);
            put(o, "s1", sootEnd);
            return o;
        }

        private static void put(JSONObject o, String k, double v) throws JSONException {
            if (!Double.isNaN(v)) o.put(k, v);
        }

        static Event of(JSONObject o) {
            Event e = new Event();
            e.start = o.optLong("start");
            e.durMs = o.optLong("dur");
            e.end = o.optString("end");
            e.sootUnit = o.optString("unit");
            e.kmBefore = o.optDouble("km", Double.NaN);
            e.maxT = o.optDouble("maxT", Double.NaN);
            e.sootStart = o.optDouble("s0", Double.NaN);
            e.sootEnd = o.optDouble("s1", Double.NaN);
            return e;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("dpf_history", Context.MODE_PRIVATE);
    }

    /** Ключ машины: id из гаража, иначе «demo»/«car». */
    static String key(Garage.Car car, boolean demo) {
        return demo ? "demo" : car != null && car.id != null ? car.id : "car";
    }

    static List<Event> load(Context c, String key) {
        List<Event> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) l.add(Event.of(a.getJSONObject(i)));
        } catch (JSONException e) {
            AppLog.log("История выжигов не прочиталась: " + e);
        }
        return l;
    }

    static void add(Context c, String key, Event e) {
        List<Event> l = load(c, key);
        l.add(e);
        while (l.size() > MAX) l.remove(0);
        JSONArray a = new JSONArray();
        try {
            for (Event x : l) a.put(x.json());
            prefs(c).edit().putString(key, a.toString()).apply();
        } catch (JSONException ex) {
            AppLog.log("История выжигов не записалась: " + ex);
        }
    }
}
