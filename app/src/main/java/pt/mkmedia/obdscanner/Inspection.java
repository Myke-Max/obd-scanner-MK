package pt.mkmedia.obdscanner;

import java.util.ArrayList;
import java.util.List;

/**
 * 3.10: «Пройдёт ли техосмотр» по данным OBD: лампа Check Engine, коды, готовность самопроверок. Допуск незавершённых
 * проверок — общее правило (машины до 2000 г. — 2, с 2001 г. — 1); станции техосмотра в разных странах могут проверять
 * строже, поэтому итог — подсказка, а не решение станции.
 */
final class Inspection {
    private Inspection() {}

    static final int PASS = 2, RISK = 1, FAIL = 0;

    static final class Result {
        int state = PASS;
        final List<String> reasons = new ArrayList<>();
        final List<String> howTo = new ArrayList<>();

        String title() {
            return state == PASS ? "✓ По данным OBD техосмотр пройдёт" : state == RISK ? "? Могут не пропустить" : "✗ Не пройдёт";
        }
    }

    /** year = 0 — неизвестен (считается как новая машина). Коды: null — ещё не читались. */
    static Result check(ObdParser.Readiness rd, boolean mil, List<String> stored, List<String> permanent, int year) {
        Result r = new Result();
        if (mil) {
            r.state = FAIL;
            r.reasons.add("Горит лампа Check Engine — с ней техосмотр не проходят");
        }
        if (permanent != null && !permanent.isEmpty()) {
            r.state = FAIL;
            r.reasons.add("Постоянные коды: " + String.join(", ", permanent) + " — их нельзя стереть, они уходят сами после ремонта и поездок");
        }
        if (stored != null && !stored.isEmpty() && !mil) {
            r.state = Math.min(r.state, RISK);
            r.reasons.add("Есть сохранённые коды: " + String.join(", ", stored) + " — лампа не горит, но на станции их могут увидеть");
        }
        if (rd != null && rd.supported > 0) {
            int allowed = year > 0 && year <= 2000 ? 2 : 1;
            List<String> notReady = notReady(rd);
            if (notReady.size() > allowed) {
                r.state = Math.min(r.state, RISK);
                r.reasons.add("Не завершено самопроверок: " + notReady.size() + " (по правилу EPA 40 CFR 85.2207 допускается " + allowed + ") — "
                        + String.join(", ", notReady));
            } else if (!notReady.isEmpty()) {
                r.reasons.add("Не завершено: " + String.join(", ", notReady) + " — в пределах допуска (" + allowed + ")");
            }
            for (String n : notReady) {
                String h = howTo(n);
                if (h != null && !r.howTo.contains(h)) r.howTo.add(h);
            }
            if (!notReady.isEmpty()) r.howTo.add(0, "Не стирайте ошибки и не снимайте аккумулятор перед техосмотром — самопроверки начнутся заново.");
        } else {
            r.state = Math.min(r.state, RISK);
            r.reasons.add("Готовность самопроверок не прочитана");
        }
        if (r.reasons.isEmpty()) r.reasons.add("Лампа не горит, кодов нет, самопроверки завершены");
        return r;
    }

    static List<String> notReady(ObdParser.Readiness rd) {
        List<String> out = new ArrayList<>();
        for (String line : rd.lines) {
            int i = line.lastIndexOf(": ");
            if (i > 0 && line.substring(i + 2).equalsIgnoreCase("не готов")) out.add(line.substring(0, i));
        }
        return out;
    }

    /** Как обычно завершается самопроверка (общие условия; у каждой марки свои подробности). */
    static String howTo(String monitor) {
        String m = monitor.toLowerCase();
        if (m.contains("катализатор") || m.contains("nmhc"))
            return "Катализатор: после прогрева 10–15 минут ровной езды 60–90 км/ч, без резких разгонов.";
        if (m.contains("подогрев датчиков"))
            return "Подогрев датчиков кислорода: холодный пуск и 5–10 минут работы.";
        if (m.contains("кислорода") || m.contains("выхлопных"))
            return "Датчики кислорода / выхлопа: прогретый двигатель, ровная езда 50–90 км/ч несколько минут, затем отпустить газ накатом.";
        if (m.contains("evap") || m.contains("паров"))
            return "Улавливание паров топлива: бак заполнен на 1/4–3/4, холодный пуск после ночной стоянки, потом обычная поездка. Может занять несколько дней.";
        if (m.contains("egr") || m.contains("рециркул"))
            return "EGR: прогретый двигатель, несколько разгонов и торможений двигателем на 50–90 км/ч.";
        if (m.contains("сажев") || m.contains("dpf"))
            return "Сажевый фильтр: 20–30 минут по трассе на 80–110 км/ч.";
        if (m.contains("наддув"))
            return "Наддув: несколько плавных разгонов с нагрузкой на прогретом двигателе.";
        if (m.contains("nox") || m.contains("scr"))
            return "Нейтрализатор NOx / AdBlue: долгая поездка по трассе, AdBlue заправлен.";
        if (m.contains("вторичный"))
            return "Вторичный воздух: холодный пуск и работа на холостом 1–2 минуты.";
        return null;
    }
}
