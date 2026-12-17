package pt.mkmedia.obdscanner;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 3.5: показатели марки и модели из базы OBDb (github.com/OBDb, лицензия CC BY-SA 4.0).
 * resources/obdb_models.zip — 3.12: 660 моделей, ~256 тысяч показателей (пересобрано 11.12.2026, с 29-битными адресами; было 316 и
 * только 11-битные адреса; без расширенной адресации eax — BMW/MINI). Здесь: загрузка модели, разбор ответа, темы
 * (пробег при событиях, сажевый фильтр, форсунки, масло, батарея гибрида…). Всё только чтение.
 */
final class ModelData {
    private ModelData() {}

    static final String ZIP = "obdb_models.zip";

    static final class Sig {
        String id, name, path, unit, metric;
        int bix, len;
        int supBix = -1;   // 3.11: бит «датчик есть» в ответе (у общих PID режима 01 — байт A); 0 — значения нет
        double mul = 1, div = 1, add = 0;
        Double min, max, nullmax, nullmin;
        boolean le, signed;
        Map<String, String> map;
        Command cmd;
    }

    static final class Command {
        String h, r, s, d;
        /** 3.12: 29-битные адреса OBDb — приоритет (pri, по умолчанию 18) и адрес тестера (tst, по умолчанию F1). */
        String pr = "", ts = "";
        Integer from, to;
        List<Integer> years;
        final List<Sig> sigs = new ArrayList<>();

        /** Подходит ли команда к году машины (фильтр OBDb: from — с года, to — до года, years — отдельные годы;
         *  «to» меньше «from» означает «до to ИЛИ с from»). Год неизвестен — подходит всё. */
        boolean fits(int year) {
            if (year <= 0) return true;
            if (years != null && years.contains(year)) return true;
            if (from != null && to != null && to < from) return year <= to || year >= from;
            if (from != null || to != null) return (from == null || year >= from) && (to == null || year <= to);
            return years == null || years.isEmpty();
        }

        String key() {
            return h + "|" + s + d;
        }
    }

    static final class Model {
        String make, model, file;
        final List<Command> cmds = new ArrayList<>();

        List<Sig> signals(int year) {
            List<Sig> out = new ArrayList<>();
            for (Command c : cmds) if (c.fits(year)) out.addAll(c.sigs);
            return out;
        }
    }

    static final class Value {
        final Sig sig;
        final double num;
        final String text;

        Value(Sig sig, double num, String text) {
            this.sig = sig;
            this.num = num;
            this.text = text;
        }
    }

    // ---------------- загрузка ----------------

    private static Map<String, List<String[]>> index;

    private static byte[] readEntry(String name) throws IOException {
        InputStream raw = ModelData.class.getClassLoader().getResourceAsStream(ZIP);
        if (raw == null) throw new IOException("нет файла базы " + ZIP);
        try (ZipInputStream z = new ZipInputStream(raw)) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (!e.getName().equals(name)) continue;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = z.read(buf)) > 0) bo.write(buf, 0, n);
                return bo.toByteArray();
            }
        }
        throw new IOException("в базе нет " + name);
    }

    /** марка → [модель, файл]. */
    static synchronized Map<String, List<String[]>> index() {
        if (index != null) return index;
        index = new LinkedHashMap<>();
        try {
            JSONObject makes = new JSONObject(new String(readEntry("index.json"), "UTF-8")).getJSONObject("makes");
            for (Iterator<String> it = makes.keys(); it.hasNext(); ) {
                String mk = it.next();
                JSONArray arr = makes.getJSONArray(mk);
                List<String[]> list = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    list.add(new String[]{o.getString("model"), o.getString("file")});
                }
                index.put(mk, list);
            }
        } catch (Exception e) {
            AppLog.log("База моделей не прочиталась: " + e);
        }
        return index;
    }

    static List<String[]> modelsOf(String make) {
        if (make == null) return new ArrayList<>();
        String m = fold(make);
        for (Map.Entry<String, List<String[]>> e : index().entrySet()) {
            if (fold(e.getKey()).equals(m)) return e.getValue();
        }
        return new ArrayList<>();
    }

    /** 3.12: марка без регистра, пробелов, дефисов и надстрочных знаков («Citroën» = «CITROEN», «Alfa-Romeo» = «Alfa Romeo»). */
    static String fold(String s) {
        String n = java.text.Normalizer.normalize(s == null ? "" : s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9а-я]", "");
    }

    /** Файл модели в базе по марке и модели из гаража, или null. Точное совпадение, затем «начинается с». */
    static String bestMatch(String make, String model) {
        return bestMatch(make, model, 0);
    }

    /**
     * 3.12 (владелец: «если база подходит к другим моделям — применяй»): точная модель; иначе машина-близнец (TWINS);
     * иначе общий файл марки из OBDb (OBDb держит его для всей марки); иначе общий файл марки той же группы (Odometer.GROUPS).
     * Откуда взяты данные — originNote.
     */
    static String bestMatch(String make, String model, int year) {
        String m = norm(model);
        if (m.isEmpty()) return null;
        List<String[]> list = modelsOf(make);
        for (String[] x : list) if (!x[0].isEmpty() && norm(x[0]).equals(m)) return x[1];
        // общий файл марки (модель «») — не «начинается с» (пустая строка совпала бы с любой моделью раньше близнеца)
        for (String[] x : list) if (!x[0].isEmpty() && (norm(x[0]).startsWith(m) || m.startsWith(norm(x[0])))) return x[1];
        String[] twin = twinOf(make, model, year);
        if (twin != null) {
            String f = makeFile(twin[0]);
            if (f != null) return f;
        }
        String f = makeFile(make);
        if (f != null) return f;
        for (String kin : Odometer.kinMakes(make)) {
            f = makeFile(kin);
            if (f != null) return f;
        }
        return null;
    }

    /**
     * 3.12: машины-близнецы (одна машина под разными марками): {марка, модель, год с, год по (0 — любой), марка-источник, основание}.
     * Источники (Википедия): Opel Combo — «based on the Fiat Doblò», третье поколение — Tofaş, январь 2012 – декабрь 2018 (и Vauxhall
     * Combo); Ram ProMaster City — «a rebadged version of the Fiat Doblò produced between 2015 and 2022» (тип 636). Год обязателен:
     * Combo C (до 2011) и Combo E (с 2018) — другие машины.
     */
    static final String[][] TWINS = {
            {"Opel", "Combo", "2012", "2018", "Fiat", "Opel Combo D (2012–2018) — это Fiat Doblò (263), выпуск Fiat в Турции"},
            {"Vauxhall", "Combo", "2012", "2018", "Fiat", "Vauxhall Combo D (2012–2018) — это Fiat Doblò (263)"},
            {"RAM", "ProMaster City", "2015", "2022", "Fiat", "Ram ProMaster City (2015–2022) — американская версия Fiat Doblò (тип 636)"},
    };

    static String[] twinOf(String make, String model, int year) {
        for (String[] t : TWINS) {
            if (!norm(t[0]).equals(norm(make)) || !norm(model).startsWith(norm(t[1]))) continue;
            int from = Integer.parseInt(t[2]), to = Integer.parseInt(t[3]);
            if (from > 0 && (year <= 0 || year < from || year > to)) continue;
            return new String[]{t[4], t[5]};
        }
        return null;
    }

    /** Общий файл марки (модель «») или null. */
    static String makeFile(String make) {
        for (String[] x : modelsOf(make)) if (x[0].isEmpty()) return x[1];
        return null;
    }

    /** 3.12: откуда данные для этой машины — «» (своя модель) или пояснение для экрана. */
    static String originNote(String make, String model, int year, String file) {
        if (file == null) return "";
        for (String[] x : modelsOf(make)) if (x[1].equals(file) && !x[0].isEmpty()) return "";
        String[] twin = twinOf(make, model, year);
        if (twin != null && file.equals(makeFile(twin[0]))) return "Своей модели в базе нет — данные марки " + twin[0] + ": " + twin[1] + ".";
        if (file.equals(makeFile(make))) return "Своей модели в базе нет — общие данные марки из OBDb (для всех моделей марки; часть команд может не ответить).";
        return "Своей марки в базе нет — общие данные родственной марки: " + titleOf(file) + " (одна группа, общие блоки; часть команд может не ответить).";
    }

    static String titleOf(String file) {
        for (Map.Entry<String, List<String[]>> e : index().entrySet()) {
            for (String[] x : e.getValue()) if (x[1].equals(file)) return x[0].isEmpty() ? e.getKey() + " (общие данные марки)" : e.getKey() + " " + x[0];
        }
        return file;
    }

    private static final Map<String, Model> cache = new HashMap<>();

    static synchronized Model load(String file) throws IOException {
        Model cached = cache.get(file);
        if (cached != null) return cached;
        Model m = parse(file, readEntry(file + ".json"));
        cache.put(file, m);
        return m;
    }

    /** 3.11: модель из отдельного файла ресурсов (не из obdb_models.zip), например общие показатели дизеля. */
    static synchronized Model loadResource(String name) throws IOException {
        Model cached = cache.get("res:" + name);
        if (cached != null) return cached;
        InputStream in = ModelData.class.getClassLoader().getResourceAsStream(name);
        if (in == null) throw new IOException("нет файла " + name);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (InputStream raw = in) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = raw.read(buf)) > 0) bo.write(buf, 0, n);
        }
        Model m = parse(name, bo.toByteArray());
        cache.put("res:" + name, m);
        return m;
    }

    private static Model parse(String file, byte[] json) throws IOException {
        try {
            JSONObject o = new JSONObject(new String(json, "UTF-8"));
            Model m = new Model();
            m.make = o.optString("make");
            m.model = o.optString("model");
            m.file = file;
            JSONArray cs = o.getJSONArray("c");
            for (int i = 0; i < cs.length(); i++) {
                JSONObject c = cs.getJSONObject(i);
                Command cmd = new Command();
                cmd.h = c.getString("h");
                cmd.r = c.getString("r");
                cmd.s = c.getString("s");
                cmd.d = c.getString("d");
                cmd.pr = c.optString("pr", "");
                cmd.ts = c.optString("ts", "");
                JSONObject f = c.optJSONObject("f");
                if (f != null) {
                    if (f.has("from")) cmd.from = f.getInt("from");
                    if (f.has("to")) cmd.to = f.getInt("to");
                    JSONArray ys = f.optJSONArray("years");
                    if (ys != null) {
                        cmd.years = new ArrayList<>();
                        for (int j = 0; j < ys.length(); j++) cmd.years.add(ys.getInt(j));
                    }
                }
                JSONArray g = c.getJSONArray("g");
                for (int j = 0; j < g.length(); j++) {
                    JSONObject so = g.getJSONObject(j);
                    Sig s = new Sig();
                    s.id = so.optString("i");
                    s.name = so.optString("n");
                    s.path = so.optString("p");
                    s.unit = so.optString("u", "");
                    s.metric = so.optString("sm", "");
                    s.len = so.getInt("l");
                    s.bix = so.optInt("b", 0);
                    s.mul = so.optDouble("m", 1);
                    s.div = so.optDouble("v", 1);
                    s.add = so.optDouble("a", 0);
                    if (so.has("mn")) s.min = so.getDouble("mn");
                    if (so.has("mx")) s.max = so.getDouble("mx");
                    if (so.has("nx")) s.nullmax = so.getDouble("nx");
                    if (so.has("nn")) s.nullmin = so.getDouble("nn");
                    s.le = so.optInt("le", 0) == 1;
                    s.signed = so.optInt("sg", 0) == 1;
                    s.supBix = so.optInt("sb", -1);
                    JSONObject mp = so.optJSONObject("map");
                    if (mp != null) {
                        s.map = new HashMap<>();
                        for (Iterator<String> it = mp.keys(); it.hasNext(); ) {
                            String k = it.next();
                            s.map.put(k, mp.optString(k));
                        }
                    }
                    // в базе встречаются ошибочные смещения (сотни миллионов бит); ответ блока не длиннее 4095 байт
                    if (s.len <= 0 || s.len > 63 || s.bix < 0 || s.bix + s.len > 4095 * 8) continue;
                    s.cmd = cmd;
                    cmd.sigs.add(s);
                }
                m.cmds.add(cmd);
            }
            return m;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("модель " + file + " не разобралась: " + e, e);
        }
    }

    // ---------------- разбор ответа ----------------

    private static final Map<String, String> UNITS = new HashMap<>();

    static {
        String[][] u = {{"volts", "В"}, {"celsius", "°C"}, {"percent", "%"}, {"degrees", "°"}, {"rpm", "об/мин"},
                {"milliseconds", "мс"}, {"kilometersPerHour", "км/ч"}, {"kilometers", "км"}, {"newtonMeters", "Н·м"},
                {"kilopascal", "кПа"}, {"amps", "А"}, {"bars", "бар"}, {"milliamps", "мА"}, {"millimeters", "мм"},
                {"seconds", "с"}, {"liters", "л"}, {"ampereHours", "А·ч"}, {"metersPerSecondSquared", "м/с²"},
                {"millivolts", "мВ"}, {"kilowattHours", "кВт·ч"}, {"minutes", "мин"}, {"hours", "ч"}, {"kilowatts", "кВт"},
                {"gramsPerSecond", "г/с"}, {"gravity", "g"}, {"watts", "Вт"}, {"ohms", "Ом"}, {"milliohms", "мОм"},
                {"centimeters", "см"}, {"meters", "м"}, {"megaohms", "МОм"}, {"days", "дн"}, {"liters per hour", "л/ч"},
                {"litersPerHour", "л/ч"}, {"pascal", "Па"}, {"grams", "г"}, {"kilograms", "кг"}, {"hertz", "Гц"},
                {"milligramsPerStroke", "мг/такт"}, {"cubicMillimetersPerStroke", "мм³/такт"}};
        for (String[] x : u) UNITS.put(x[0], x[1]);
    }

    static String unitRu(String u) {
        if (u == null) return "";
        if (u.equals("fahrenheit")) return "°C";
        if (u.equals("psi")) return "бар";
        if (u.equals("miles")) return "км";
        if (u.equals("milesPerHour")) return "км/ч";
        String r = UNITS.get(u);
        return r == null ? "" : r;
    }

    /** Значение показателя из данных ответа (после «62 DID» / «61 LID»), или null — нет/мусор. */
    static Value decode(Sig s, List<Integer> data) {
        int need = s.bix + s.len;
        if (s.len <= 0 || s.len > 63 || data.size() * 8 < need) return null;
        if (s.supBix >= 0 && (data.size() * 8 <= s.supBix || ((data.get(s.supBix / 8) >> (7 - s.supBix % 8)) & 1) == 0)) return null;
        long raw = 0;
        if (s.le && s.bix % 8 == 0 && s.len % 8 == 0) {
            for (int i = s.len / 8 - 1; i >= 0; i--) raw = (raw << 8) | data.get(s.bix / 8 + i);
        } else {
            for (int bit = s.bix; bit < need; bit++) raw = (raw << 1) | ((data.get(bit / 8) >> (7 - bit % 8)) & 1);
        }
        if (s.map != null) {
            String t = s.map.get(String.valueOf(raw));
            return t == null ? null : new Value(s, raw, t);
        }
        if (s.unit.equals("offon")) return new Value(s, raw, raw == 0 ? "выкл" : "вкл");
        if (s.unit.equals("noyes")) return new Value(s, raw, raw == 0 ? "нет" : "да");
        if (s.unit.equals("hex")) return new Value(s, raw, String.format(Locale.ROOT, "0x%X", raw));
        if (s.signed && s.len < 64 && ((raw >> (s.len - 1)) & 1) == 1) raw -= (1L << s.len);
        if (s.len >= 8 && raw == (1L << s.len) - 1 && !s.signed) return null;          // все единицы — «нет значения»
        double v = raw * s.mul / s.div + s.add;
        if (s.nullmax != null && v >= s.nullmax) return null;
        if (s.nullmin != null && v <= s.nullmin) return null;
        if (s.max != null && v > s.max * 1.0001 + 1e-9) return null;
        if (s.min != null && v < s.min - Math.abs(s.min) * 0.0001 - 1e-9) return null;
        String u = s.unit;
        if (u.equals("fahrenheit")) v = (v - 32) * 5 / 9;
        else if (u.equals("psi")) v = v * 0.0689476;
        else if (u.equals("miles")) v = v * 1.609344;
        else if (u.equals("milesPerHour")) v = v * 1.609344;
        String unit = unitRu(u);
        double abs = Math.abs(v);
        int dec = abs >= 100 || v == Math.rint(v) ? 0 : abs >= 10 ? 1 : abs >= 1 ? 2 : 3;
        String text = String.format(Locale.ROOT, "%." + dec + "f", v) + (unit.isEmpty() ? "" : " " + unit);
        return new Value(s, v, text);
    }

    // ---------------- чтение ----------------

    interface Want {
        boolean ok(Sig s);
    }

    /** Прочитать нужные показатели модели: каждый запрос — один раз; блоки, которые не отвечают, — пропускаются быстро. */
    static List<Value> read(ObdConnection obd, Model m, int year, Want want, String stage) throws IOException {
        return read(obd, m, year, want, stage, false);
    }

    /**
     * 3.14.4 (журнал Doblò 15.12: замер холодного запуска шёл 1,3–2 с вместо 1 с — каждый раз ~15 команд настройки адаптера
     * до и после 11 запросов): keep = адрес блока оставить настроенным между вызовами (для частых замеров одного экрана);
     * вернуть адаптер в обычный режим — release().
     */
    private static final Map<ObdConnection, String> held = new java.util.WeakHashMap<>();

    static void release(ObdConnection obd, String who) {
        boolean was;
        synchronized (held) {
            was = held.remove(obd) != null;
        }
        if (was) normalMode(obd, who);
    }

    static List<Value> read(ObdConnection obd, Model m, int year, Want want, String stage, boolean keep) throws IOException {
        Map<String, Command> need = new LinkedHashMap<>();
        Map<String, List<Sig>> sigsBy = new LinkedHashMap<>();
        for (Command c : m.cmds) {
            if (!c.fits(year)) continue;
            for (Sig s : c.sigs) {
                if (!want.ok(s)) continue;
                need.putIfAbsent(c.key(), c);
                sigsBy.computeIfAbsent(c.key(), k -> new ArrayList<>()).add(s);
            }
        }
        List<Value> out = new ArrayList<>();
        if (need.isEmpty()) return out;
        Map<String, Integer> silent = new HashMap<>();   // блок не ответил 2 раза подряд — дальше его не спрашиваем
        Map<String, Integer> skipped = new LinkedHashMap<>();   // 3.12: сколько запросов пропущено у молчащего блока — в журнал
        String heldKey;
        synchronized (held) {
            heldKey = keep ? held.get(obd) : null;
            held.remove(obd);
        }
        boolean ok = false;
        String cur = heldKey == null ? "" : heldKey;
        try {
            if (heldKey == null) physicalMode(obd);
            int i = 0;
            for (Map.Entry<String, Command> e : need.entrySet()) {
                Command c = e.getValue();
                Progress.set(stage, ++i, need.size());
                if (silent.getOrDefault(c.h, 0) >= 2) {
                    skipped.merge(c.h, 1, Integer::sum);
                    continue;
                }
                String key = c.h + "|" + c.r + "|" + c.pr + "|" + c.ts;
                if (!key.equals(cur)) {
                    address(obd, c);
                    cur = key;
                }
                List<Integer> r = EcuScanner.udsRequest(obd, c.s + c.d, 2000);
                if (r == null) {
                    // 3.11: в режиме 01 на показатель, которого у блока нет, адаптер пишет NO DATA (документация ELM327: «no
                    // messages found»), а не все машины поддерживают все PID (OBD-II PIDs). Это не «блок не отвечает»: иначе после
                    // двух неподдерживаемых PID пропускались бы все следующие (так терялись показатели сажевого фильтра)
                    if (!c.s.equals("01")) silent.merge(c.h, 1, Integer::sum);
                    continue;
                }
                silent.put(c.h, 0);
                int pos = Integer.parseInt(c.s, 16) + 0x40;
                int skip = 1 + c.d.length() / 2;
                if (r.size() <= skip || r.get(0) != pos) continue;
                List<Integer> payload = r.subList(skip, r.size());
                for (Sig s : sigsBy.get(e.getKey())) {
                    Value v = decode(s, payload);
                    if (v != null) out.add(v);
                }
            }
            ok = true;
        } finally {
            if (keep && ok && !cur.isEmpty()) {
                synchronized (held) {
                    held.put(obd, cur);
                }
            } else {
                normalMode(obd, "Показатели модели");
            }
        }
        for (Map.Entry<String, Integer> e : skipped.entrySet()) {
            AppLog.log("Показатели модели: блок " + e.getKey() + " не ответил 2 раза подряд — его остальные запросы (" + e.getValue() + ") пропущены");
        }
        AppLog.log("Показатели модели " + m.file + " (" + stage + "): запросов " + need.size() + ", значений " + out.size());
        return out;
    }

    /** Адаптер — на запросы к одному блоку (без заголовков, длинные ответы целиком). */
    static void physicalMode(ObdConnection obd) throws IOException {
        obd.send("ATH0", 1500);
        obd.send("ATCAF1", 1000);
        obd.send("ATST 64", 1000);
    }

    /** 3.12: по документации ELM327 (раздел «CAN Flow Control»): режим 1 включается только ПОСЛЕ FC SH и FC SD, иначе «?». */
    static void flowControl(ObdConnection obd, String header) throws IOException {
        obd.send("ATFCSH " + header, 1000);
        obd.send("ATFCSD 30 00 00", 1000);   // ISO 15765-2: 30 — «можно передавать», размер блока 0, пауза 0
        obd.send("ATFCSM 1", 1000);
    }


    /** 3.11: протокол до перехода на 29-битные адреса (чтобы вернуть его после чтения). */
    private static final Map<ObdConnection, String> protoBefore = new java.util.WeakHashMap<>();

    /**
     * Запросы — блоку с адресом h, ответы — от r. 3.11: 29-битные адреса (Fiat и др.) в записи OBDb — h из 4 знаков
     * («DA10» = 18 DA 10 F1), r — адрес блока («10» = ответ от 18 DA F1 10). Если машина на 11-битном CAN — на время чтения
     * адаптер переключается на тот же CAN с 29-битными адресами (протокол 6 → 7, 8 → 9), потом возвращается.
     */
    static void address(ObdConnection obd, String h, String r) throws IOException {
        address(obd, h, r, "", "");
    }

    static void address(ObdConnection obd, Command c) throws IOException {
        // 3.14.5 (журнал Doblò 17.12): на 29-битном CAN блок двигателя Fiat на режим 01 по своему адресу отвечает 7F 01 11 —
        // стандартные PID (режим 01) спрашиваем общим адресом, ответ — от любого блока (как в «Замерах дизеля»)
        if (obd.can29 && "01".equals(c.s) && c.h.length() != 4) {
            restoreProto(obd);
            obd.send("ATSH 7DF", 1000);
            obd.send("ATAR", 1000);
            return;
        }
        address(obd, c.h, c.r, c.pr, c.ts);
    }

    /**
     * 3.12: 29-битный адрес как в OBDb (github.com/OBDb/.schemas, can/signals.py): запрос — pri(18) · h · tst(F1);
     * ответ: rax из 2 знаков — pri DA F1 rax, из 6 знаков — pri · rax, из 8 — целиком.
     */
    static void address(ObdConnection obd, String h, String r, String pri, String tst) throws IOException {
        if (h.length() == 4) {
            String dpn = obd.send("ATDPN", 1000).replace(">", "").replaceAll("\\s", "").replace("A", "");
            if (dpn.equals("6") || dpn.equals("8")) {
                synchronized (protoBefore) {
                    protoBefore.put(obd, dpn);
                }
                String to = dpn.equals("6") ? "7" : "9";
                obd.send("ATSP" + to, 1000);
                AppLog.log("29-битные адреса: протокол " + dpn + " → " + to + " на время чтения");
            }
            String p = pri == null || pri.isEmpty() ? "18" : pri;
            String t = tst == null || tst.isEmpty() ? "F1" : tst;
            String rx = r.length() <= 2 ? p + "DAF1" + (r.length() == 1 ? "0" + r : r) : r.length() <= 6 ? p + r : r;
            obd.send("ATCP " + p, 1000);
            obd.send("ATSH " + h + t, 1000);
            obd.send("ATCRA " + rx, 1000);
            flowControl(obd, p + h + t);
            return;
        }
        restoreProto(obd);
        obd.send("ATSH " + h, 1000);
        obd.send("ATCRA " + r, 1000);
        flowControl(obd, h);
    }

    /** 3.19.0: забыть, что адаптер был настроен (после моста адаптер настраивается заново — reinit), ничего ему не посылая. */
    static void forget(ObdConnection obd) {
        synchronized (held) {
            held.remove(obd);
        }
        synchronized (protoBefore) {
            protoBefore.remove(obd);
        }
    }

    /** Вернуть протокол, который был до 29-битных адресов (если переключали). */
    static void restoreProto(ObdConnection obd) throws IOException {
        String p;
        synchronized (protoBefore) {
            p = protoBefore.remove(obd);
        }
        if (p != null) {
            obd.send("ATSP" + p, 1000);
            AppLog.log("29-битные адреса: протокол снова " + p);
        }
    }

    /** Вернуть адаптер в обычный режим (общий адрес 7DF). Не вышло — только в журнал. */
    static void normalMode(ObdConnection obd, String who) {
        try {
            obd.send("ATFCSM 0", 500);
            obd.send("ATST 32", 500);
            restoreProto(obd);
            obd.send("ATAR", 1500);
            obd.send("ATSH 7DF", 1500);
        } catch (IOException e) {
            AppLog.log(who + ": не удалось вернуть адаптер в обычный режим: " + e.getMessage());
        }
    }

    // ---------------- темы ----------------

    private static Pattern p(String rx) {
        return Pattern.compile(rx, Pattern.CASE_INSENSITIVE);
    }

    static final Pattern ODO = p("odometer|odo\\b|_odo");
    static final Pattern EVENT = p("event|last|ago|adaptation|warning|activation|reading|at |when|occurr|record");
    static final Pattern BATTERY_DISCONNECT = p("battery (cable )?disconnect|since (last )?battery|battery clear");
    // 3.5: «regenerat» без уточнения ловил рекуперативное торможение гибридов — только фильтр/сажа
    static final Pattern DPF = p("soot|particulate|\\bdpf\\b|\\bfap\\b|(filter|dpf|pm) regenerat|regeneration (count|distance|status|request|interval|time)");
    static final Pattern NOT_DPF = p("brak|motor|torque|regenerative");
    static final Pattern INJECTOR = p("injector|injection (quantity|correction|volume)|injection amount");
    static final Pattern OIL = p("oil life|oil change|oil quality|oil level|oil deterior|oil dilution|engine oil temp|oil temperature");
    static final Pattern SERVICE = p("service (interval|due|reminder|distance|days|remaining)|next service|until service|maintenance (interval|due|remaining|reminder)|oil service|inspection (interval|due|remaining)");
    static final Pattern TRANSMISSION = p("transmission fluid|trans(mission)? (oil|fluid) temp|atf|clutch temp|gearbox temp");
    static final Pattern BRAKES = p("brake pad|pad wear|pad thickness|brake fluid");
    static final Pattern GLOW = p("glow plug");
    static final Pattern TPMS = p("tire|tyre");

    static boolean isEventOdometer(Sig s) {
        String n = s.name + " " + s.id;
        return ODO.matcher(n).find() && EVENT.matcher(s.name).find() && !s.name.toLowerCase(Locale.ROOT).contains("trip")
                && (s.unit.equals("kilometers") || s.unit.equals("miles"));
    }

    static boolean isBatteryDisconnect(Sig s) {
        return BATTERY_DISCONNECT.matcher(s.name).find() && (s.unit.equals("kilometers") || s.unit.equals("miles")
                || s.unit.equals("minutes") || s.unit.equals("hours") || s.unit.equals("days") || s.unit.equals("seconds"));
    }

    static boolean isHvCell(Sig s) {
        return s.path.startsWith("Battery.Cells") && s.unit.equals("volts");
    }

    static boolean isHvSummary(Sig s) {
        String m = s.metric;
        return m.equals("stateOfHealth") || m.equals("stateOfCharge") || m.equals("tractionBatteryVoltage")
                || m.equals("tractionBatteryCurrent") || (s.path.startsWith("Battery") && p("state of health|\\bsoh\\b|capacity").matcher(s.name).find());
    }

    /** Темы «Состояния узлов»: название и условие. */
    static final String[][] TOPICS = {
            {"dpf", "🧯", "Сажевый фильтр (DPF)"}, {"inj", "💉", "Форсунки и впрыск"}, {"oil", "🛢", "Масло и сервис"},
            {"trans", "⚙️", "Коробка передач"}, {"bat12", "🔋", "Аккумулятор 12 В и зарядка"}, {"tires", "🛞", "Шины"},
            {"brakes", "🛑", "Тормоза"}, {"glow", "🔥", "Свечи накала"},
    };

    static boolean inTopic(String topic, Sig s) {
        String n = s.name;
        switch (topic) {
            case "dpf": return s.path.startsWith("Engine.DPF") || (DPF.matcher(n).find() && !NOT_DPF.matcher(n).find());
            case "inj": return INJECTOR.matcher(n).find();
            case "oil": return OIL.matcher(n).find() || (SERVICE.matcher(n).find() && !ODO.matcher(n).find())
                    || s.metric.equals("engineOilTemperature");
            case "trans": return s.metric.equals("transmissionFluidTemperature") || s.metric.equals("gear")
                    || s.metric.equals("gearSelector") || TRANSMISSION.matcher(n).find();
            case "bat12": return !isHvCell(s) && !p("\\bhv\\b|traction|high.voltage|cell|inverter|motor|temperature").matcher(n).find()
                    && (s.metric.equals("starterBatteryVoltage") || (s.path.equals("Electrical") && s.unit.equals("volts"))
                    || p("(?<!#)\\b12 ?v\\b|alternator|generator|charging (voltage|current)|auxiliary battery|\\bb\\+ battery").matcher(n).find());
            case "tires": return s.path.startsWith("Tires") || (TPMS.matcher(n).find() && (s.unit.equals("kilopascal")
                    || s.unit.equals("psi") || s.unit.equals("bars")));
            case "brakes": return BRAKES.matcher(n).find();
            case "glow": return GLOW.matcher(n).find();
            default: return false;
        }
    }

    private static final Map<String, String> PATHS = new HashMap<>();

    static {
        String[][] x = {{"Engine", "Двигатель"}, {"Battery", "Батарея и электропитание"}, {"Battery.Cells", "Ячейки батареи"},
                {"Battery.Modules", "Модули батареи"}, {"Battery.Charging", "Зарядка"}, {"Transmission", "Коробка передач"},
                {"Movement", "Движение и скорости"}, {"Tires", "Шины"}, {"Fuel", "Топливо"}, {"Trips", "Пробег и поездки"},
                {"Control", "Управление и сигнализаторы"}, {"Climate", "Климат"}, {"ECU", "Блоки управления"},
                {"Engine.Misfires", "Пропуски зажигания"}, {"Engine.DPF", "Сажевый фильтр"}, {"DTCs", "Самопроверки"},
                {"Doors", "Двери"}, {"Lights", "Свет"}, {"Orientation", "Датчики положения"}, {"Drivetrain", "Привод"},
                {"Seatbelts", "Ремни безопасности"}, {"Electrical", "Электрика"}, {"Stats", "Статистика"},
                {"Cruise control", "Круиз-контроль"}, {"Fluids", "Жидкости"}, {"Clocks", "Часы"}, {"ADAS", "Помощники водителя"},
                {"Audio", "Аудио"}, {"Brakes", "Тормоза"}, {"Steering", "Рулевое управление"}, {"Details", "Подробности"},
                {"Safety", "Безопасность"}, {"Body", "Кузов"}, {"Infotainment", "Мультимедиа"}, {"Powertrain", "Силовая установка"}};
        for (String[] a : x) PATHS.put(a[0], a[1]);
    }

    static String pathRu(String path) {
        if (path == null || path.isEmpty()) return "Прочее";
        String r = PATHS.get(path);
        if (r != null) return r;
        int dot = path.indexOf('.');
        if (dot > 0) {
            String top = PATHS.get(path.substring(0, dot));
            if (top != null) return top + " · " + path.substring(dot + 1);
        }
        return path;
    }

    /** «1 показатель», «3 показателя», «5 показателей». */
    static String plural(int n, String one, String few, String many) {
        int m10 = n % 10, m100 = n % 100;
        String w = m10 == 1 && m100 != 11 ? one : m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14) ? few : many;
        return n + " " + w;
    }

    /** Разделы модели (путь → число показателей) для экрана «Данные модели». */
    static Map<String, Integer> sections(Model m, int year) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Sig s : m.signals(year)) out.merge(s.path == null || s.path.isEmpty() ? "?" : s.path, 1, Integer::sum);
        List<Map.Entry<String, Integer>> l = new ArrayList<>(out.entrySet());
        l.sort((a, b) -> b.getValue() - a.getValue());
        Map<String, Integer> sorted = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : l) sorted.put(e.getKey(), e.getValue());
        return sorted;
    }

    /** Показатель есть в модели (для показа/скрытия разделов). */
    static boolean has(Model m, int year, Want w) {
        for (Sig s : m.signals(year)) if (w.ok(s)) return true;
        return false;
    }
}
