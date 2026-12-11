package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 3.5: проверки при покупке — только чтение.
 *  • Пробег и скрутка: текущий пробег в блоках (Odometer), пробег, запомненный блоками при событиях (OBDb), пробег после
 *    отключения аккумулятора (OBDb), стандарт: пробег/прогревы/время после стирания ошибок (01 31, 01 30, 01 4E).
 *  • Состояние узлов: показатели модели по темам (сажевый фильтр, форсунки, масло, коробка, 12 В, шины, тормоза, свечи).
 *  • Батарея гибрида/электро: ячейки, здоровье, заряд.
 */
final class Checks {
    private Checks() {}

    // ---------------- пробег и скрутка ----------------

    static final class Mileage {
        List<Odometer.Reading> current = new ArrayList<>();
        List<ModelData.Value> events = new ArrayList<>();
        List<ModelData.Value> battery = new ArrayList<>();
        int kmSinceClear = -1, warmupsSinceClear = -1, minSinceClear = -1;
        final List<String> warnings = new ArrayList<>();
        String verdict = "";

        double maxCurrent() {
            double mx = 0;
            for (Odometer.Reading r : current) mx = Math.max(mx, r.km);
            return mx;
        }
    }

    private static int std2(ObdConnection obd, String cmd, int pid) throws IOException {
        List<Integer> d = ObdParser.findData(obd.send(cmd, 2000), 1, pid);
        if (d == null || d.isEmpty()) return -1;
        return d.size() >= 2 ? d.get(0) * 256 + d.get(1) : d.get(0);
    }

    static Mileage mileage(ObdConnection obd, String make, String model, ModelData.Model m, int year) throws IOException {
        Mileage r = new Mileage();
        r.current = Odometer.readAll(obd, make, model);
        obd.send("ATSH 7DF", 1000);
        r.kmSinceClear = std2(obd, "0131", 0x31);
        List<Integer> w = ObdParser.findData(obd.send("0130", 2000), 1, 0x30);
        r.warmupsSinceClear = w == null || w.isEmpty() ? -1 : w.get(0);
        r.minSinceClear = std2(obd, "014E", 0x4E);
        if (m != null) {
            List<ModelData.Value> vals = ModelData.read(obd, m, year,
                    s -> ModelData.isEventOdometer(s) || ModelData.isBatteryDisconnect(s), "Пробег при событиях");
            for (ModelData.Value v : vals) {
                if (ModelData.isEventOdometer(v.sig)) {
                    if (v.num >= 1) r.events.add(v);   // 0 — событие ещё не случалось
                } else {
                    r.battery.add(v);
                }
            }
        }
        judge(r);
        return r;
    }

    /**
     * 3.12.4: без своих порогов (было: расхождение > 100 км, аккумулятор / стирание ошибок < 300 км, < 10 прогревов — источника нет).
     * Тревога только там, где это следует из самих данных: блок запомнил событие при пробеге БОЛЬШЕ нынешнего — нынешний пробег
     * меньше, чем был. Расхождение блоков, отключение аккумулятора и стирание ошибок — показываются цифрами, без оценки.
     */
    static void judge(Mileage r) {
        r.warnings.clear();
        double mx = r.maxCurrent();
        double mn = Double.MAX_VALUE;
        for (Odometer.Reading x : r.current) mn = Math.min(mn, x.km);
        if (mx > 0) {
            for (ModelData.Value e : r.events) {
                if (e.num > mx) {
                    r.warnings.add(String.format(Locale.ROOT, "Блок %s запомнил %.0f км («%s»), а сейчас %.0f км — пробег мог быть уменьшен (или блок менялся).",
                            e.sig.cmd.h, e.num, e.sig.name, mx));
                }
            }
        }
        StringBuilder facts = new StringBuilder();
        if (r.current.size() >= 2) {
            facts.append(mx - mn < 0.5
                    ? String.format(Locale.ROOT, " Пробег одинаковый в %d блоках.", r.current.size())
                    : String.format(Locale.ROOT, " В блоках от %.0f до %.0f км (разница %.0f км; блоки обновляют счётчик не одновременно).", mn, mx, mx - mn));
        }
        if (r.kmSinceClear >= 0) facts.append(" Ошибки стирали ").append(r.kmSinceClear).append(" км назад.");
        if (!r.warnings.isEmpty()) {
            r.verdict = "⚠ Есть признаки, на которые стоит обратить внимание: " + r.warnings.size() + "." + facts;
        } else if (r.current.isEmpty()) {
            r.verdict = "Пробег из блоков прочитать не удалось — для этой машины способ неизвестен.";
        } else {
            r.verdict = String.format(Locale.ROOT, "Пробег %.0f км. Событий с пробегом больше нынешнего нет.", mx) + facts;
        }
    }

    static String mileageReport(Mileage r) {
        StringBuilder sb = new StringBuilder("ПРОБЕГ И СКРУТКА\n").append(r.verdict).append("\n");
        for (String w : r.warnings) sb.append(" ⚠ ").append(w).append("\n");
        for (Odometer.Reading x : r.current) {
            sb.append(String.format(Locale.ROOT, "  %s %s: %.0f км%s (%s)%n", x.module, x.name, x.km,
                    x.unitNote.isEmpty() ? "" : " = " + x.unitNote, x.source));
        }
        for (ModelData.Value e : r.events) sb.append("  событие: ").append(e.sig.cmd.h).append(" ").append(e.sig.name).append(" — ").append(e.text).append("\n");
        for (ModelData.Value b : r.battery) sb.append("  ").append(b.sig.name).append(": ").append(b.text).append("\n");
        if (r.kmSinceClear >= 0) sb.append("  после стирания ошибок: ").append(r.kmSinceClear).append(" км\n");
        if (r.warmupsSinceClear >= 0) sb.append("  прогревов после стирания: ").append(r.warmupsSinceClear).append("\n");
        if (r.minSinceClear >= 0) sb.append("  минут работы после стирания: ").append(r.minSinceClear).append("\n");
        return sb.toString();
    }

    // ---------------- состояние узлов ----------------

    /** тема → значения. */
    static Map<String, List<ModelData.Value>> condition(ObdConnection obd, ModelData.Model m, int year) throws IOException {
        List<ModelData.Value> all = ModelData.read(obd, m, year, s -> topicOf(s) != null, "Состояние узлов");
        Map<String, List<ModelData.Value>> out = new LinkedHashMap<>();
        for (String[] t : ModelData.TOPICS) out.put(t[0], new ArrayList<>());
        for (ModelData.Value v : all) out.get(topicOf(v.sig)).add(v);
        return out;
    }

    static String topicOf(ModelData.Sig s) {
        for (String[] t : ModelData.TOPICS) if (ModelData.inTopic(t[0], s)) return t[0];
        return null;
    }

    static boolean hasCondition(ModelData.Model m, int year) {
        return ModelData.has(m, year, s -> topicOf(s) != null);
    }

    static String conditionReport(Map<String, List<ModelData.Value>> c) {
        StringBuilder sb = new StringBuilder("СОСТОЯНИЕ УЗЛОВ\n");
        for (String[] t : ModelData.TOPICS) {
            List<ModelData.Value> l = c.get(t[0]);
            if (l == null || l.isEmpty()) continue;
            sb.append(t[2]).append(":\n");
            for (ModelData.Value v : l) sb.append("  ").append(v.sig.name).append(": ").append(v.text).append("\n");
        }
        return sb.toString();
    }

    // ---------------- батарея гибрида / электро ----------------

    static final class Hv {
        final List<ModelData.Value> cells = new ArrayList<>();
        final List<ModelData.Value> summary = new ArrayList<>();
        double min = Double.NaN, max = Double.NaN, avg = Double.NaN;

        double spread() {
            return max - min;
        }
    }

    static boolean hasHv(ModelData.Model m, int year) {
        return ModelData.has(m, year, s -> ModelData.isHvCell(s) || ModelData.isHvSummary(s));
    }

    static Hv hv(ObdConnection obd, ModelData.Model m, int year) throws IOException {
        Hv h = new Hv();
        for (ModelData.Value v : ModelData.read(obd, m, year, s -> ModelData.isHvCell(s) || ModelData.isHvSummary(s), "Батарея")) {
            if (ModelData.isHvCell(v.sig) && v.num > 0.5) h.cells.add(v);
            else if (!ModelData.isHvCell(v.sig)) h.summary.add(v);
        }
        if (!h.cells.isEmpty()) {
            double sum = 0, mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
            for (ModelData.Value v : h.cells) {
                sum += v.num;
                mn = Math.min(mn, v.num);
                mx = Math.max(mx, v.num);
            }
            h.min = mn;
            h.max = mx;
            h.avg = sum / h.cells.size();
        }
        return h;
    }

    /** Оценка разброса ячеек. У ячеек модулей (≈7–15 В) и одиночных (≈3–4 В) — разные пороги. */
    static String hvVerdict(Hv h) {
        if (h.cells.isEmpty()) return h.summary.isEmpty() ? "Батарея не ответила." : "Ячейки не прочитаны — только общие показатели.";
        double rel = h.spread() / h.avg;
        // 3.12.3: своих порогов (было 2 % / 5 %) нет — норму разброса задаёт блок батареи (у Toyota — ошибка P0A80, порог в документах
        // не опубликован), поэтому только цифры; под нагрузкой разброс всегда больше, чем в покое.
        return String.format(Locale.ROOT, "Разброс ячеек: %.2f В (%.1f %%). Оценку даёт сам блок батареи — если он считает разброс "
                + "слишком большим, ставит ошибку (у Toyota — P0A80). Сравнивайте в покое; под нагрузкой разброс больше.", h.spread(), rel * 100);
    }

    static String hvReport(Hv h) {
        StringBuilder sb = new StringBuilder("БАТАРЕЯ ГИБРИДА / ЭЛЕКТРО\n").append(hvVerdict(h)).append("\n");
        for (ModelData.Value v : h.summary) sb.append("  ").append(v.sig.name).append(": ").append(v.text).append("\n");
        if (!h.cells.isEmpty()) {
            sb.append(String.format(Locale.ROOT, "  ячеек: %d, мин %.3f В, макс %.3f В, средн %.3f В%n", h.cells.size(), h.min, h.max, h.avg));
        }
        return sb.toString();
    }
}
