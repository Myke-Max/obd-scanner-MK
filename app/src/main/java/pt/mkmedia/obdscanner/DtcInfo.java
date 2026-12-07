package pt.mkmedia.obdscanner;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;

/**
 * 3.8: подробности стандартных кодов из открытой базы OBDex (github.com/foerbsnavi/OBDex, CC0): что проверяет блок,
 * частые причины с вероятностью, признаки, сложность и примерная цена ремонта, связанные коды. 9 533 кода SAE J2012,
 * каждый проверен по источникам. По-английски. Файл большой (≈3 МБ), поэтому читается потоком только для нужных кодов
 * и только в фоновом потоке; найденное запоминается.
 */
final class DtcInfo {
    private DtcInfo() {}

    static final String SOURCE = "github.com/foerbsnavi/OBDex, CC0";

    static final class Cause {
        final int likelihood;   // 3 — часто, 2 — бывает, 1 — редко
        final String text;

        Cause(int likelihood, String text) {
            this.likelihood = likelihood;
            this.text = text;
        }
    }

    static final class Info {
        String code = "", title = "", description = "", difficulty = "";
        boolean diy, mil, emissions, driveCycle, limp;
        int eurMin = -1, eurMax = -1;
        final List<Cause> causes = new ArrayList<>();
        final List<String> symptoms = new ArrayList<>();
        final List<String> related = new ArrayList<>();
    }

    // без общей блокировки: главный поток читает запомненное, не дожидаясь фоновой загрузки
    private static final Map<String, Info> cache = new java.util.concurrent.ConcurrentHashMap<>();
    /** Коды, которых в базе нет (чтобы не читать файл заново). */
    private static final java.util.Set<String> absent = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Подробности кода из запомненного (null — нет или ещё не загружено). Можно из главного потока. */
    static Info cached(String code) {
        return code == null || code.length() < 5 ? null : cache.get(code.substring(0, 5).toUpperCase());
    }

    static boolean known(String code) {
        String c = code.toUpperCase();
        return cache.containsKey(c) || absent.contains(c);
    }

    /** Подробности одного кода; читает файл, если нужно. Только из фонового потока. */
    static Info get(String code) {
        if (code == null || code.length() < 5) return null;
        List<String> one = new ArrayList<>();
        one.add(code.substring(0, 5));
        load(one);
        return cached(code.substring(0, 5));
    }

    /** Загрузить подробности сразу для нескольких кодов одним проходом по файлу. Только из фонового потока. */
    static synchronized void load(Collection<String> codes) {
        TreeSet<String> need = new TreeSet<>();
        for (String c : codes) {
            if (c == null || c.length() < 5) continue;
            String k = c.substring(0, 5).toUpperCase();
            if (!cache.containsKey(k) && !absent.contains(k)) need.add(k);
        }
        if (need.isEmpty()) return;
        TreeSet<String> left = new TreeSet<>(need);
        try (InputStream raw = DtcInfo.class.getClassLoader().getResourceAsStream("obdex_generic.tsv.gz")) {
            if (raw == null) throw new IllegalStateException("нет файла obdex_generic.tsv.gz");
            BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(raw), StandardCharsets.UTF_8), 1 << 16);
            String line;
            String last = left.last();
            while ((line = r.readLine()) != null && !left.isEmpty()) {
                if (line.startsWith("#") || line.length() < 6) continue;
                String code = line.substring(0, 5);
                if (code.compareTo(last) > 0) break;   // файл отсортирован — дальше нужных нет
                if (!left.remove(code)) continue;
                cache.put(code, parse(code, line.substring(6)));
            }
        } catch (Exception e) {
            AppLog.log("База OBDex не прочиталась: " + e);
            return;   // не помечаем «нет в базе» — в следующий раз попробуем снова
        }
        absent.addAll(left);
    }

    static Info parse(String code, String json) throws org.json.JSONException {
        JSONObject o = new JSONObject(json);
        Info i = new Info();
        i.code = code;
        i.title = o.optString("t");
        i.description = o.optString("d");
        i.difficulty = o.optString("rd");
        i.diy = o.optBoolean("diy");
        JSONArray eur = o.optJSONArray("eur");
        if (eur != null && eur.length() == 2) {
            i.eurMin = eur.getInt(0);
            i.eurMax = eur.getInt(1);
        }
        String f = o.optString("f");
        i.mil = f.contains("m");
        i.emissions = f.contains("e");
        i.driveCycle = f.contains("y");
        i.limp = f.contains("l");
        JSONArray c = o.optJSONArray("c");
        if (c != null) for (int k = 0; k < c.length(); k++) i.causes.add(new Cause(c.getJSONArray(k).getInt(0), c.getJSONArray(k).getString(1)));
        i.causes.sort((a, b) -> b.likelihood - a.likelihood);
        JSONArray s = o.optJSONArray("s");
        if (s != null) for (int k = 0; k < s.length(); k++) i.symptoms.add(s.getString(k));
        JSONArray rel = o.optJSONArray("k");
        if (rel != null) for (int k = 0; k < rel.length(); k++) i.related.add(rel.getString(k));
        return i;
    }

    static String difficultyRu(String d) {
        switch (d) {
            case "easy": return "простой";
            case "medium": return "средний";
            case "hard": return "сложный";
            default: return d;
        }
    }

    static String likelihoodRu(int l) {
        return l == 3 ? "часто" : l == 2 ? "бывает" : l == 1 ? "редко" : "";
    }

    /** Текст для отчёта и «Перевести»: причины и признаки. */
    static String text(Info i) {
        StringBuilder sb = new StringBuilder(i.title).append("\n\n").append(i.description);
        if (!i.causes.isEmpty()) {
            sb.append("\n\nCauses:");
            for (Cause c : i.causes) sb.append("\n- ").append(c.text);
        }
        if (!i.symptoms.isEmpty()) {
            sb.append("\n\nSymptoms:");
            for (String s : i.symptoms) sb.append("\n- ").append(s);
        }
        return sb.toString();
    }
}
