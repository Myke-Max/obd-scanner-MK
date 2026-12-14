package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 3.7: что умеет подключённый адаптер. После подключения посылаются безвредные команды (ничего не меняют в машине
 * и оставляют адаптер в обычном состоянии): кто ответил «?» — этой команды у адаптера нет. По ним видно, какие
 * функции приложения с этим адаптером работают, а какие нет.
 */
final class AdapterProbe {
    private AdapterProbe() {}

    /** Команда → что она даёт (для экрана «Адаптер»). Все — безвредные: ставят то, что и так стоит по умолчанию. */
    static final String[][] COMMANDS = {
            {"ATCRA", "ATCRA", "фильтр: слушать ответ одного блока"},
            {"ATFCSM0", "ATFCSM", "управление длинными ответами блоков"},
            {"ATFCSH7E0", "ATFCSH", "адрес для длинных ответов"},
            {"ATFCSD300000", "ATFCSD", "параметры длинных ответов"},
            {"ATCAF1", "ATCAF", "автоформат CAN"},
    };

    static final class Info {
        String transport = "";
        String version = "";      // ATI
        String device = "";       // AT@1
        String stn = "";          // STI — только у адаптеров на чипе STN (OBDLink и др.)
        String stnDevice = "";    // STDI
        final Map<String, Boolean> cmd = new LinkedHashMap<>();
        int msPerRequest = -1;

        boolean has(String c) {
            Boolean b = cmd.get(c);
            return b == null || b;
        }

        boolean isStn() {
            return stn.toUpperCase(Locale.ROOT).contains("STN");
        }

        /** Может ли адаптер обращаться к отдельным блокам по CAN (все блоки, пробег в блоках, данные модели). */
        boolean modules() {
            return has("ATCRA") && has("ATFCSM0") && has("ATFCSH7E0") && has("ATFCSD300000");
        }

        /** Заявленная версия ELM327 (2.1 → 21) или -1. */
        int elmVersion() {
            Matcher m = Pattern.compile("ELM327\\s*v?(\\d)\\.(\\d)", Pattern.CASE_INSENSITIVE).matcher(version);
            return m.find() ? Integer.parseInt(m.group(1)) * 10 + Integer.parseInt(m.group(2)) : -1;
        }

        /** Заявляет новую версию, а команд старой (1.4) нет — так отвечают дешёвые копии ELM327. */
        boolean versionMismatch() {
            return elmVersion() >= 20 && !modules();
        }

        String name() {
            if (!stnDevice.isEmpty()) return stnDevice;
            if (isStn()) return stn;
            return version.isEmpty() ? "адаптер" : version;
        }
    }

    static boolean answered(String r) {
        String t = r == null ? "" : r.replace(">", "").trim();
        return !t.isEmpty() && !t.contains("?");
    }

    private static String clean(String r) {
        return r == null ? "" : r.replace(">", "").replace("\r", " ").replace("\n", " ").trim();
    }

    static Info probe(ObdConnection obd) throws IOException {
        Info i = new Info();
        i.transport = obd.transport;
        i.version = clean(obd.send("ATI", 1500));
        String d = clean(obd.send("AT@1", 1500));
        if (answered(d)) i.device = d;
        String sti = clean(obd.send("STI", 1500));
        if (answered(sti) && sti.toUpperCase(Locale.ROOT).contains("STN")) {
            i.stn = sti;
            String sd = clean(obd.send("STDI", 1500));
            if (answered(sd)) i.stnDevice = sd;
        }
        for (String[] c : COMMANDS) i.cmd.put(c[0], answered(obd.send(c[0], 1500)));
        if (obd.can) obd.send("ATSH7DF", 1500);   // заголовок по умолчанию — как было
        if (obd.carResponding) {
            long t0 = System.currentTimeMillis();
            int ok = 0;
            for (int k = 0; k < 5; k++) if (ObdParser.findData(obd.send("0100", 3000), 1, 0x00) != null) ok++;
            if (ok > 0) i.msPerRequest = (int) ((System.currentTimeMillis() - t0) / 5);
        }
        AppLog.log("Адаптер: " + i.name() + " · " + i.transport + " · " + i.device + " · " + i.cmd
                + (i.msPerRequest > 0 ? " · " + i.msPerRequest + " мс на запрос" : ""));
        return i;
    }

    // ---------------- функции приложения ----------------

    static final String F_MODULES = "modules", F_KLINE = "kline";

    static final class Feature {
        final String name, why;
        final int state;   // 2 — работает, 1 — частично/медленно, 0 — не поддерживает

        Feature(String name, int state, String why) {
            this.name = name;
            this.state = state;
            this.why = why;
        }
    }

    /** null — функция с этим адаптером работает (или адаптер не проверялся); иначе — почему нет. */
    static String unsupported(Info i, String feature) {
        if (i == null) return null;
        if (feature.equals(F_MODULES) && !i.modules()) {
            List<String> miss = new ArrayList<>();
            for (String[] c : COMMANDS) if (!i.has(c[0])) miss.add(c[1]);
            return "Этот адаптер не поддерживает обращение к отдельным блокам: нет команд " + String.join(", ", miss)
                    + ". Работают ошибки двигателя, живые данные, готовность и стоп-кадр. Для этой функции нужен адаптер "
                    + "на чипе STN (например, OBDLink) или другой, у которого есть эти команды.";
        }
        return null;
    }

    static List<Feature> features(Info i, boolean can) {
        List<Feature> out = new ArrayList<>();
        out.add(new Feature("Ошибки двигателя, стирание, готовность, стоп-кадр, VIN", 2, "стандарт OBD — умеет любой адаптер"));
        out.add(new Feature("Живые данные и приборы", i.msPerRequest > 250 ? 1 : 2, i.msPerRequest > 0
                ? String.format(Locale.ROOT, "%d мс на запрос — %s", i.msPerRequest, i.msPerRequest > 250 ? "медленно, графики будут обновляться редко" : "нормально")
                : "скорость не измерена (машина не отвечала)"));
        out.add(new Feature("Тест двигателя (скрытые неисправности)", i.msPerRequest > 400 ? 1 : 2,
                i.msPerRequest > 400 ? "адаптер медленный — замеров будет меньше, проверка грубее" : "стандарт OBD"));
        out.add(new Feature("Самопроверки блока (режим 06)", can ? 2 : 0, can ? "стандарт OBD на CAN" : "машина не на CAN — эти тесты отдаёт только CAN"));
        boolean mod = i.modules();
        String modWhy = mod ? "есть ATCRA, ATFCSH, ATFCSD, ATFCSM" : unsupported(i, F_MODULES);
        out.add(new Feature("Все блоки (ABS, подушки, кузов…) и стирание", can && mod ? 2 : 0, can ? modWhy : "машина не на CAN"));
        out.add(new Feature("Пробег в блоках, данные модели, состояние узлов, батарея гибрида", can && mod ? 2 : 0, can ? modWhy : "машина не на CAN"));
        out.add(new Feature("Старые Toyota по K-line (глубокий поиск)", i.isStn() ? 2 : 1, i.isStn()
                ? "чип STN: свои команды STIFI и STPBR"
                : "без чипа STN — только обычным способом (ATFI), часть блоков может не ответить"));
        return out;
    }
}
