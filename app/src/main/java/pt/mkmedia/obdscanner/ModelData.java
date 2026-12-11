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
 * resources/obdb_models.zip — 316 моделей, ~115 тысяч показателей (собрано 07.12.2026; только службы 21/22 и обычная
 * 11-битная адресация — то, что умеет адаптер ELM/STN без доработки). Здесь: загрузка модели, разбор ответа, темы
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
        for (Map.Entry<String, List<String[]>> e : index().entrySet()) {
            if (e.getKey().equalsIgnoreCase(make)) return e.getValue();
        }
        return new ArrayList<>();
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9а-я]", "");
    }

    /** Файл модели в базе по марке и модели из гаража, или null. Точное совпадение, затем «начинается с». */
    static String bestMatch(String make, String model) {
        String m = norm(model);
        if (m.isEmpty()) return null;
        List<String[]> list = modelsOf(make);
        for (String[] x : list) if (norm(x[0]).equals(m)) return x[1];
        for (String[] x : list) if (norm(x[0]).startsWith(m) || m.startsWith(norm(x[0]))) return x[1];
        return null;
    }

    static String titleOf(String file) {
        for (Map.Entry<String, List<String[]>> e : index().entrySet()) {
            for (String[] x : e.getValue()) if (x[1].equals(file)) return e.getKey() + " " + x[0];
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
                {"milligramsPerStroke", "мг/такт"}};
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
        try {
            physicalMode(obd);
            String cur = "";
            int i = 0;
            for (Map.Entry<String, Command> e : need.entrySet()) {
                Command c = e.getValue();
                Progress.set(stage, ++i, need.size());
                if (silent.getOrDefault(c.h, 0) >= 2) continue;
                if (!c.h.equals(cur)) {
                    address(obd, c.h, c.r);
                    cur = c.h;
                }
                List<Integer> r = EcuScanner.udsRequest(obd, c.s + c.d, 2000);
                if (r == null) {
                    // 3.11: в режиме 01 блок по стандарту МОЛЧИТ на показатели, которых у него нет (отказа не шлёт) —
                    // это не «блок не отвечает»; иначе после двух неподдерживаемых PID пропускались бы все следующие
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
        } finally {
            normalMode(obd, "Показатели модели");
        }
        AppLog.log("Показатели модели " + m.file + " (" + stage + "): запросов " + need.size() + ", значений " + out.size());
        return out;
    }

    /** Адаптер — на запросы к одному блоку (без заголовков, длинные ответы целиком). */
    static void physicalMode(ObdConnection obd) throws IOException {
        obd.send("ATH0", 1500);
        obd.send("ATCAF1", 1000);
        obd.send("ATST 64", 1000);
        obd.send("ATFCSD 30 00 00", 1000);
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
            obd.send("ATCP 18", 1000);
            obd.send("ATSH " + h + "F1", 1000);
            obd.send("ATCRA 18" + h.substring(0, 2) + "F1" + r, 1000);
            obd.send("ATFCSH 18" + h + "F1", 1000);
            return;
        }
        restoreProto(obd);
        obd.send("ATSH " + h, 1000);
        obd.send("ATCRA " + r, 1000);
        obd.send("ATFCSH " + h, 1000);
    }

    /** Вернуть протокол, который был до 29-битных адресов (если переключали). */
    private static void restoreProto(ObdConnection obd) throws IOException {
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
