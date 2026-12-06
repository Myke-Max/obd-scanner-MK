package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Toyota: поиск пробега в блоках. Только ЧТЕНИЕ — в машину ничего не пишется.
 *
 * Где Toyota хранит пробег на машинах до ~2019 года, в открытых источниках не описано,
 * поэтому здесь опрос: какие блоки отвечают (запрос 7xx, ответ +8) и что они отдают
 * на чтение «21 xx» (чтение данных по номеру). Каждый ответ пишется в журнал —
 * по журналу с настоящей машины потом добавляется точное чтение пробега.
 */
public final class ToyotaScanner {
    private ToyotaScanner() {}

    // Первые знаки VIN Toyota: JT… (Япония), SB1 (Англия — Auris, Avensis, Corolla),
    // NMT (Турция), VNK (Франция — Yaris), AHT (ЮАР), MR0 (Таиланд)
    private static final String[] WMI = {"JT", "SB1", "NMT", "VNK", "AHT", "MR0"};

    public static boolean isToyota(String vin) {
        if (vin == null || vin.length() < 3) return false;
        String v = vin.toUpperCase(Locale.ROOT);
        for (String w : WMI) if (v.startsWith(w)) return true;
        return false;
    }

    /** Пробег, который похож на правду: от 1 000 до 999 999 км. */
    private static final long MIN_KM = 1000, MAX_KM = 999999;

    public static String scan(ObdConnection obd) {
        StringBuilder sb = new StringBuilder("ПОИСК ПРОБЕГА В БЛОКАХ TOYOTA (только чтение)\n\n");
        List<String> responders = new ArrayList<>();
        // значение → где встретилось («7C0 21 01, байт 5»)
        Map<Long, List<String>> found = new LinkedHashMap<>();
        int answers = 0;
        boolean prevLog = obd.logTraffic;
        AppLog.log("Toyota: начинаю опрос блоков (только чтение)");
        try {
            obd.logTraffic = false; // сотни запросов — в журнал пишем только ответы блоков
            obd.send("ATH0", 1500);
            obd.send("ATCAF1", 1000);
            obd.send("ATAT 1", 1000);
            obd.send("ATST 32", 1000); // ~200 мс ожидания ответа
            obd.send("ATFCSD 30 00 00", 1000);
            obd.send("ATFCSM 1", 1000);

            // 1. Какие блоки отвечают: запросы 700–7E7 (ответ = запрос + 8)
            for (int hi = 0x70; hi <= 0x7E; hi++) {
                for (int lo = 0; lo <= 7; lo++) {
                    int req = (hi << 4) | lo;
                    select(obd, req);
                    List<Integer> r = EcuScanner.udsRequest(obd, "2101", 1000);
                    if (r != null) {
                        String id = hex3(req);
                        responders.add(id);
                        AppLog.log("Toyota: блок " + id + " отвечает, 21 01 → " + hexList(r));
                    }
                }
                AppLog.log(String.format(Locale.ROOT, "Toyota: проверены адреса до %X7", hi));
            }
            if (responders.isEmpty()) {
                sb.append("Ни один блок не ответил на чтение. Журнал сохранён — отправьте его кнопкой «Отправить журнал».\n\n");
                return sb.toString();
            }
            sb.append("Отвечают блоки: ").append(String.join(", ", responders)).append("\n\n");

            // 2. Что отдаёт каждый блок на «21 01…21 FF»
            for (String id : responders) {
                int req = Integer.parseInt(id, 16);
                select(obd, req);
                int ok = 0;
                for (int lid = 0x01; lid <= 0xFF; lid++) {
                    List<Integer> r = EcuScanner.udsRequest(obd, String.format(Locale.ROOT, "21%02X", lid), 1000);
                    if (r == null) continue;
                    // «Такого чтения нет вообще» на первом же запросе — блок этот способ не поддерживает
                    if (lid == 0x01 && r.size() >= 3 && r.get(0) == 0x7F && r.get(2) == 0x11) break;
                    if (r.size() < 3 || r.get(0) != 0x61 || r.get(1) != lid) continue;
                    ok++;
                    answers++;
                    AppLog.log(String.format(Locale.ROOT, "Toyota %s 21 %02X → %s", id, lid, hexList(r)));
                    // кандидаты: каждые 3 байта подряд как число в км
                    for (int i = 2; i + 2 < r.size(); i++) {
                        long v = ((long) r.get(i) << 16) | (r.get(i + 1) << 8) | r.get(i + 2);
                        if (v >= MIN_KM && v <= MAX_KM) {
                            found.computeIfAbsent(v, k -> new ArrayList<>())
                                    .add(String.format(Locale.ROOT, "%s 21 %02X, байт %d", id, lid, i - 1));
                        }
                    }
                }
                sb.append("Блок ").append(id).append(": данных отдал — ").append(ok).append("\n");
            }
        } catch (IOException e) {
            AppLog.logError("опрос Toyota", e);
            sb.append("Опрос прервался: ").append(e.getMessage()).append("\n");
        } finally {
            obd.logTraffic = prevLog;
            try {
                obd.send("ATFCSM 0", 500);
                obd.send("ATAR", 1500);
                obd.send("ATSH 7DF", 1500);
                obd.send("ATH0", 1500);
            } catch (IOException e) {
                AppLog.log("Toyota: не удалось вернуть адаптер в обычный режим: " + e.getMessage());
            }
        }
        AppLog.log("Toyota: опрос закончен, ответов с данными " + answers);

        // 3. Одно и то же число в разных блоках — самый вероятный пробег
        sb.append("\n");
        List<String> strong = new ArrayList<>();
        for (Map.Entry<Long, List<String>> e : found.entrySet()) {
            if (blocksOf(e.getValue()) >= 2) {
                strong.add(e.getKey() + " км — в: " + String.join("; ", e.getValue()));
            }
        }
        if (!strong.isEmpty()) {
            sb.append("ПОХОЖЕ НА ПРОБЕГ (одно число в нескольких блоках):\n");
            for (String s : strong) sb.append("  ").append(s).append("\n");
            sb.append("Это пока догадка по совпадению. Сверьте с приборкой: последняя цифра на ней видна.\n");
        } else {
            sb.append("Одинакового пробега в разных блоках не нашёл.\n");
        }
        sb.append("\nЧтобы я добавил точное чтение пробега для этой машины, нажмите «Отправить журнал» — ")
                .append("в нём все ответы блоков.\n\n");
        return sb.toString();
    }

    private static void select(ObdConnection obd, int req) throws IOException {
        String tx = hex3(req);
        obd.send("ATSH " + tx, 1000);
        obd.send("ATCRA " + hex3(req + 8), 1000);
        obd.send("ATFCSH " + tx, 1000);
    }

    /** Сколько разных блоков среди мест «7C0 21 01, байт 5». */
    private static int blocksOf(List<String> places) {
        List<String> ids = new ArrayList<>();
        for (String p : places) {
            String id = p.substring(0, 3);
            if (!ids.contains(id)) ids.add(id);
        }
        return ids.size();
    }

    private static String hex3(int v) {
        return String.format(Locale.ROOT, "%03X", v);
    }

    private static String hexList(List<Integer> r) {
        StringBuilder s = new StringBuilder();
        for (int b : r) s.append(String.format(Locale.ROOT, "%02X ", b));
        return s.toString().trim();
    }
}
