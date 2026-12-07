package pt.mkmedia.obdscanner;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * 3.9: адреса и названия блоков Renault, Dacia, Nissan, Lada, Alpine, Smart/Mercedes (Citan и др.) из открытого проекта
 * DDT4All (github.com/cedricp/ddt4all, GPL-3.0, файл projects.json): 179 моделей, у каждой — блоки с адресом запроса
 * и ответа (11 бит). У этих марок ответ блока приходит не на «запрос + 8», поэтому обычный перебор их не находит.
 * Только адреса и названия — функций блоков (кодирование и т.п.) в открытом проекте нет.
 */
final class DdtProjects {
    private DdtProjects() {}

    static final String SOURCE = "github.com/cedricp/ddt4all, GPL-3.0";

    static final class Ecu {
        final String id, shortName, longName;
        final int tx, rx;

        Ecu(String id, String shortName, String longName, int tx, int rx) {
            this.id = id;
            this.shortName = shortName;
            this.longName = longName;
            this.tx = tx;
            this.rx = rx;
        }
    }

    static final class Project {
        final String code, name;
        final List<Ecu> ecus = new ArrayList<>();

        Project(String code, String name) {
            this.code = code;
            this.name = name;
        }
    }

    private static List<Project> all;

    static synchronized List<Project> projects() {
        if (all != null) return all;
        List<Project> out = new ArrayList<>();
        try (InputStream raw = DdtProjects.class.getClassLoader().getResourceAsStream("ddt_projects.json.gz")) {
            if (raw == null) throw new IllegalStateException("нет файла ddt_projects.json.gz");
            GZIPInputStream in = new GZIPInputStream(raw);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            JSONArray ps = new JSONObject(bo.toString("UTF-8")).getJSONArray("projects");
            for (int i = 0; i < ps.length(); i++) {
                JSONObject p = ps.getJSONObject(i);
                Project pr = new Project(p.getString("code"), p.getString("name"));
                JSONArray ms = p.getJSONArray("mods");
                for (int k = 0; k < ms.length(); k++) {
                    JSONArray m = ms.getJSONArray(k);
                    pr.ecus.add(new Ecu(m.getString(0), m.getString(1), m.getString(2),
                            Integer.parseInt(m.getString(3), 16), Integer.parseInt(m.getString(4), 16)));
                }
                out.add(pr);
            }
        } catch (Exception e) {
            AppLog.log("База блоков DDT4All не загрузилась: " + e);
        }
        all = out;
        return out;
    }

    /** Марка приложения → первое слово в названиях DDT4All, или null — марка не из этой группы. */
    static String group(String make) {
        if (make == null) return null;
        switch (make.trim()) {
            case "Renault": return "Renault";
            case "Dacia": return "Dacia";
            case "Nissan": return "Nissan";
            case "Lada": return "Lada";
            case "Alpine": return "Alpine";
            case "Smart":
            case "Mercedes-Benz": return "Daimler";
            default: return null;
        }
    }

    private static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9а-я]", "");
    }

    /**
     * Модели DDT4All, подходящие к машине (все поколения: «Clio» → Clio II, III, IV…). Пусто — марка не из группы
     * или модели нет (тогда для Renault и Dacia берутся общие адреса — см. ecusFor).
     */
    static List<Project> match(String make, String model) {
        List<Project> out = new ArrayList<>();
        String g = group(make);
        String m = model == null ? "" : norm(model.split("[ (/]")[0]);
        if (g == null || m.length() < 2) return out;
        for (Project p : projects()) {
            if (!p.name.startsWith(g + " ")) continue;
            String rest = p.name.substring(g.length() + 1);
            for (String w : rest.split("[ /()\\-]+")) {
                if (norm(w).equals(m)) {
                    out.add(p);
                    break;
                }
            }
        }
        return out;
    }

    /** Блоки для поиска: из подходящих моделей (без повторов адресов); для Renault/Dacia без модели — общие адреса. */
    static List<Ecu> ecusFor(String make, String model) {
        List<Project> ps = match(make, model);
        String g = group(make);
        if (ps.isEmpty() && g != null && (g.equals("Renault") || g.equals("Dacia"))) {
            for (Project p : projects()) if (p.code.equals("ALL")) ps.add(p);
        }
        Map<String, Ecu> uniq = new LinkedHashMap<>();
        for (Project p : ps) for (Ecu e : p.ecus) uniq.putIfAbsent(e.tx + ":" + e.rx, e);
        return new ArrayList<>(uniq.values());
    }

    /** Название блока по адресам у этой машины, или "". */
    static String nameOf(List<Ecu> ecus, int tx, int rx) {
        for (Ecu e : ecus) if (e.tx == tx && e.rx == rx) return e.longName.equals(e.shortName) ? e.shortName : e.shortName + " — " + e.longName;
        return "";
    }
}
