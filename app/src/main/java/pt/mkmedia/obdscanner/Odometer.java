package pt.mkmedia.obdscanner;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 3.4: пробег из нескольких блоков — только чтение. Где взяты способы:
 *  • стандарт OBD-II: 01 A6 у каждого блока, отвечающего по стандарту (машины ~2019+), и то же по UDS — 22 F4A6;
 *  • VAG: 22 2203 в приборке, ABS, руле, шлюзе (OVMS vweup; проверено на Octavia 2014);
 *  • остальные марки — база OBDb (github.com/OBDb, лицензия CC BY-SA 4.0): адрес блока, команда, где в ответе пробег,
 *    множитель и единицы, отдельно по моделям. Файл resources/odometer_obdb.json собран 07.12.2026 из 383 моделей,
 *    оставлен только текущий пробег (не «пробег при событии»). 3.12: пересобран 11.12.2026 из 660 моделей, с 29-битными адресами.
 * Пробег в машину не пишется.
 */
final class Odometer {
    private Odometer() {}

    static final class Reading {
        final String module, name, source;
        final double km;
        final String unitNote;

        Reading(String module, String name, String source, double km, String unitNote) {
            this.module = module;
            this.name = name;
            this.source = source;
            this.km = km;
            this.unitNote = unitNote;
        }
    }

    static final class Cmd {
        String h, r, s, d, u, n;
        String pr = "", ts = "";   // 3.12: 29-битные адреса OBDb
        int b, l;
        double m = 1, v = 1, a = 0;
        boolean le;
        final List<String> models = new ArrayList<>();
    }

    private static JSONObject data;

    private static synchronized JSONObject data() {
        if (data != null) return data;
        try (InputStream in = Odometer.class.getClassLoader().getResourceAsStream("odometer_obdb.json")) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            data = new JSONObject(bo.toString("UTF-8"));
        } catch (Exception e) {
            AppLog.log("Пробег: база способов не прочиталась: " + e);
            data = new JSONObject();
        }
        return data;
    }

    /** Группы марок с общими блоками: у близнецов те же адреса и команды. */
    private static final String[][] GROUPS = {
            {"Volkswagen", "Audi", "Skoda", "Seat", "Cupra", "Bentley", "Porsche"},
            {"Toyota", "Lexus", "Scion"}, {"Hyundai", "Kia", "Genesis"}, {"Nissan", "Infiniti"},
            {"Renault", "Dacia"}, {"Peugeot", "Citroën", "DS", "Opel"}, {"Chrysler", "Dodge", "Jeep", "RAM"},
            {"Ford", "Lincoln"}, {"Jaguar", "Land Rover"}, {"Volvo", "Polestar"},
            // 3.12 (владелец: «база подходит к другим моделям — применяй»): основание — Abarth 500 = Fiat 500, Lancia Ypsilon (846)
            // на платформе Fiat 500 (Википедия); у Alfa Romeo MiTo в OBDb те же запросы блока двигателя Fiat (DA10 22 2001, 22 18E4)
            {"Fiat", "Abarth", "Lancia", "Alfa Romeo"},
    };

    /** 3.12: родственные марки (та же группа, общие блоки) — без самой марки. */
    static List<String> kinMakes(String make) {
        List<String> out = new ArrayList<>();
        if (make == null || make.isEmpty()) return out;
        String m = ModelData.fold(make);
        for (String[] g : GROUPS) {
            boolean in = false;
            for (String x : g) if (ModelData.fold(x).equals(m)) in = true;
            if (in) for (String x : g) if (!ModelData.fold(x).equals(m)) out.add(x);
        }
        return out;
    }

    static boolean isVag(String make) {
        return make != null && make.matches("Volkswagen|Audi|Skoda|Seat|Cupra");
    }

    /** Способы для марки (и её близнецов): сначала те, где в списке есть модель машины. */
    static List<Cmd> commandsFor(String make, String model) {
        List<String> makes = new ArrayList<>();
        if (make != null && !make.isEmpty()) {
            makes.add(make);
            makes.addAll(kinMakes(make));
        }
        List<Cmd> mine = new ArrayList<>(), rest = new ArrayList<>();
        JSONObject all = data().optJSONObject("makes");
        if (all == null) return mine;
        String mdl = model == null ? "" : model.toLowerCase(Locale.ROOT).replace("-", " ").trim();
        for (String mk : makes) {
            JSONArray arr = null;
            for (java.util.Iterator<String> it = all.keys(); it.hasNext(); ) {
                String k = it.next();
                if (ModelData.fold(k).equals(ModelData.fold(mk))) arr = all.optJSONArray(k);
            }
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Cmd c = new Cmd();
                c.h = o.optString("h");
                c.r = o.optString("r");
                c.s = o.optString("s");
                c.d = o.optString("d");
                c.pr = o.optString("pr", "");
                c.ts = o.optString("ts", "");
                c.u = o.optString("u");
                c.n = o.optString("n");
                c.b = o.optInt("b", 0);
                c.l = o.optInt("l", 24);
                c.m = o.optDouble("m", 1);
                c.v = o.optDouble("v", 1);
                c.a = o.optDouble("a", 0);
                c.le = o.optInt("le", 0) == 1;
                JSONArray ms = o.optJSONArray("models");
                boolean match = false;
                if (ms != null) {
                    for (int j = 0; j < ms.length(); j++) {
                        String x = ms.optString(j);
                        c.models.add(x);
                        String xl = x.toLowerCase(Locale.ROOT);
                        int p = xl.indexOf(" (");
                        if (p > 0) xl = xl.substring(0, p);
                        if (!mdl.isEmpty() && (xl.equals(mdl) || xl.startsWith(mdl + " "))) match = true;
                    }
                }
                (match && ModelData.fold(mk).equals(ModelData.fold(make)) ? mine : rest).add(c);
            }
        }
        // одинаковый запрос к одному блоку — один раз (первый вариант: своей модели или самый распространённый)
        List<Cmd> out = new ArrayList<>();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        rest.sort((x, y) -> y.models.size() - x.models.size());
        for (List<Cmd> part : java.util.Arrays.asList(mine, rest)) {
            for (Cmd c : part) {
                String key = c.h + "|" + c.s + c.d + "|" + c.b;
                if (seen.containsKey(key)) continue;
                seen.put(key, true);
                out.add(c);
            }
        }
        return out;
    }

    /** Значение из данных ответа (после «62 DID» или «61 LID»), в км; NaN — нет/мусор. unitNote — «мили» и т.п. */
    static double decode(Cmd c, List<Integer> data, StringBuilder unitNote) {
        int needBits = c.b + c.l;
        if (data.size() * 8 < needBits) return Double.NaN;
        long raw = 0;
        if (c.le) {
            int startByte = c.b / 8, nBytes = c.l / 8;
            for (int i = nBytes - 1; i >= 0; i--) raw = (raw << 8) | data.get(startByte + i);
        } else {
            for (int bit = c.b; bit < needBits; bit++) {
                int by = data.get(bit / 8);
                raw = (raw << 1) | ((by >> (7 - bit % 8)) & 1);
            }
        }
        if (raw == (1L << c.l) - 1) return Double.NaN;      // «нет значения» (все единицы)
        double v = raw * c.m / c.v + c.a;
        String unit = c.u;
        if ("cl".equals(unit)) {                              // единицы как на приборке: байт перед числом 1 — км, 2 — мили
            int code = data.get(0);
            unit = code == 2 ? "mi" : "km";
        }
        if ("mi".equals(unit)) {
            unitNote.append(String.format(Locale.ROOT, "%.0f миль", v));
            v *= 1.609344;
        } else if ("m".equals(unit)) {
            v /= 1000.0;
        }
        return v;
    }

    /** Русские названия пробега из базы (там — по-английски). */
    static String nameRu(String n) {
        String l = n.toLowerCase(Locale.ROOT);
        if (l.contains("cluster's unit")) return "Пробег (единицы приборки)";
        if (l.contains("instrument") || l.contains("cluster") || l.contains("ipc")) return "Пробег, приборная панель";
        if (l.contains("transmission") || l.contains("gearbox")) return "Пробег, коробка передач";
        if (l.contains("brake") || l.contains("abs")) return "Пробег, блок ABS";
        if (l.contains("engine") || l.contains("pcm") || l.contains("ecm")) return "Пробег, блок двигателя";
        if (l.contains("body") || l.contains("bcm")) return "Пробег, кузовной блок";
        if (l.contains("gateway")) return "Пробег, шлюз";
        if (l.contains("vehicle")) return "Пробег автомобиля";
        if (l.equals("odometer") || l.equals("odometers") || l.startsWith("odometer,")) return "Пробег";
        return n;
    }

    private static void select(ObdConnection obd, String tx, String rx) throws IOException {
        ModelData.address(obd, tx, rx);   // 3.12: там же — возврат протокола после 29-битных адресов
    }

    private static boolean plausible(double km) {
        return !Double.isNaN(km) && km >= 1 && km < 2_000_000;
    }

    /** Прочитать пробег из всех блоков, где способ известен. Только CAN. */
    static List<Reading> readAll(ObdConnection obd, String make, String model) throws IOException {
        List<Reading> out = new ArrayList<>();
        try {
            obd.send("ATH0", 1500);
            obd.send("ATCAF1", 1000);
            obd.send("ATST 64", 1000);   // управление потоком — при выборе блока (ModelData.address)
            // 1) стандарт: 01 A6 и UDS 22 F4A6 у блоков 7E0–7E7
            for (int i = 0; i < 8; i++) {
                String tx = String.format(Locale.ROOT, "7E%X", i), rx = String.format(Locale.ROOT, "7E%X", 8 + i);
                Progress.set("Пробег: стандартные блоки", i + 1, 8);
                select(obd, tx, rx);
                List<Integer> d = ObdParser.findData(obd.send("01A6", 1500), 1, 0xA6);
                Double v = d == null ? null : Pids.get(0xA6).value(d);
                if (v != null && plausible(v)) out.add(new Reading(tx, "Общий пробег (стандарт OBD)", "стандарт 01 A6", v, ""));
                List<Integer> u = EcuScanner.udsRequest(obd, "22F4A6", 1500);
                if (u != null && u.size() >= 7 && u.get(0) == 0x62 && u.get(1) == 0xF4 && u.get(2) == 0xA6) {
                    long raw = ((long) u.get(3) << 24) | ((long) u.get(4) << 16) | (u.get(5) << 8) | u.get(6);
                    double km = raw / 10.0;
                    if (plausible(km)) out.add(new Reading(tx, "Общий пробег (стандарт UDS)", "стандарт 22 F4A6", km, ""));
                }
            }
            // 2) VAG: 22 2203
            if (isVag(make)) {
                String[][] vag = {{"714", "77E", "Приборная панель"}, {"713", "77D", "ABS"}, {"70E", "778", "Центральная электроника"},
                        {"712", "77C", "Усилитель руля"}, {"710", "77A", "Шлюз"}};
                for (int i = 0; i < vag.length; i++) {
                    Progress.set("Пробег: блоки VAG", i + 1, vag.length);
                    select(obd, vag[i][0], vag[i][1]);
                    List<Integer> r = EcuScanner.udsRequest(obd, "222203", 2000);
                    if (r != null && r.size() >= 6 && r.get(0) == 0x62 && r.get(1) == 0x22 && r.get(2) == 0x03) {
                        double km = ((long) r.get(3) << 16) | (r.get(4) << 8) | r.get(5);
                        if (plausible(km)) out.add(new Reading(vag[i][0], vag[i][2], "VAG 22 2203", km, ""));
                    }
                }
            }
            // 3) база OBDb по марке
            List<Cmd> cmds = commandsFor(make, model);
            Map<String, List<Integer>> cache = new LinkedHashMap<>();
            for (int i = 0; i < cmds.size(); i++) {
                Cmd c = cmds.get(i);
                Progress.set("Пробег: блоки " + (make == null ? "" : make), i + 1, cmds.size());
                String req = c.s + c.d;
                String key = c.h + "|" + c.r + "|" + c.pr + "|" + c.ts + "|" + req;
                List<Integer> r;
                if (cache.containsKey(key)) {
                    r = cache.get(key);
                } else {
                    if (c.h.length() == 4) ModelData.address(obd, c.h, c.r, c.pr, c.ts);   // 3.12: 29-битный адрес
                    else select(obd, c.h, c.r);
                    r = EcuScanner.udsRequest(obd, req, 2000);
                    cache.put(key, r);
                }
                int pos = Integer.parseInt(c.s, 16) + 0x40;
                int skip = 1 + c.d.length() / 2;
                if (r == null || r.size() <= skip || r.get(0) != pos) continue;
                List<Integer> payload = r.subList(skip, r.size());
                StringBuilder note = new StringBuilder();
                double km = decode(c, payload, note);
                if (!plausible(km)) continue;
                out.add(new Reading(c.h.length() == 4 ? (c.pr.isEmpty() ? "18" : c.pr) + c.h + (c.ts.isEmpty() ? "F1" : c.ts) : c.h, nameRu(c.n), "база OBDb", km, note.toString()));
            }
        } finally {
            ModelData.normalMode(obd, "Пробег");   // 3.12: и протокол, если переключался на 29-битные адреса
        }
        for (Reading r : out) {
            AppLog.log(String.format(Locale.ROOT, "Пробег: %s «%s» = %.1f км (%s)", r.module, r.name, r.km, r.source));
        }
        return out;
    }

    /** Итог по пробегу в блоках. 3.12.4: без своего порога «норма до 100 км» — только цифры. */
    static String verdict(List<Reading> list) {
        if (list.isEmpty()) return "Ни один блок не отдал пробег известным способом.";
        double mn = Double.MAX_VALUE, mx = 0;
        for (Reading r : list) {
            mn = Math.min(mn, r.km);
            mx = Math.max(mx, r.km);
        }
        if (list.size() == 1) return String.format(Locale.ROOT, "Пробег есть только в одном блоке: %.0f км — сравнить не с чем.", mx);
        if (mx - mn < 0.5) return String.format(Locale.ROOT, "✓ Пробег одинаковый в %d местах: %.0f км.", list.size(), mx);
        return String.format(Locale.ROOT, "Пробег в %d местах: от %.0f до %.0f км (разница %.0f км). Блоки обновляют счётчик не одновременно; "
                + "если разница большая — возможна замена блока или скрутка, сравните с документами и сервисной книжкой.", list.size(), mn, mx, mx - mn);
    }
}
