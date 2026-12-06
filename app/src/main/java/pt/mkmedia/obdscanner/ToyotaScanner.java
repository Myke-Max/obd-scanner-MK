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
                    Progress.set("Ищу блоки на шине CAN", (hi - 0x70) * 8 + lo, 120);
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
                int ok = scanLids(obd, id, found, 1000);
                answers += ok;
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

        sb.append(summary(found));
        return sb.toString();
    }

    /** Чтение «21 01…21 FF» у выбранного блока; ответы — в журнал, числа-кандидаты — в found. */
    private static int scanLids(ObdConnection obd, String id, Map<Long, List<String>> found, int timeout)
            throws IOException {
        int ok = 0;
        for (int lid = 0x01; lid <= 0xFF; lid++) {
            Progress.set("Читаю данные блока " + id, lid, 255);
            List<Integer> r = EcuScanner.udsRequest(obd, String.format(Locale.ROOT, "21%02X", lid), timeout);
            if (r == null) continue;
            // «Такого чтения нет вообще» на первом же запросе — блок этот способ не поддерживает
            if (lid == 0x01 && r.size() >= 3 && r.get(0) == 0x7F && r.get(2) == 0x11) break;
            if (r.size() < 3 || r.get(0) != 0x61 || r.get(1) != lid) continue;
            ok++;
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
        return ok;
    }

    /** Итог: одно и то же число в разных блоках — самый вероятный пробег. */
    private static String summary(Map<Long, List<String>> found) {
        StringBuilder sb = new StringBuilder();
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
        sb.append("\nВсе ответы блоков записаны в журнал (он сам уходит на компьютер; если нет — «Отправить журнал»).\n\n");
        return sb.toString();
    }

    // ===================== K-line (ISO 9141 / ISO 14230) =====================
    // У Toyota для Европы до ~2009 года диагностика идёт по K-line (Auris 2008 1.4D: «ISO 9141-2»).
    // Адресов блоков в открытых источниках нет, поэтому опрос: быстрое подключение (ISO 14230, ATFI)
    // к каждому адресу 01–FE, кто ответил — у того чтение «21 01…21 FF». Только чтение.

    public static String scanKline(ObdConnection obd) {
        StringBuilder sb = new StringBuilder("ПОИСК ПРОБЕГА В БЛОКАХ (шина K-line, только чтение)\n\n");
        List<Integer> responders = new ArrayList<>();
        Map<Long, List<String>> found = new LinkedHashMap<>();
        int answers = 0;
        boolean prevLog = obd.logTraffic;
        String proto = "";
        AppLog.log("K-line: начинаю опрос блоков (только чтение)");
        try {
            proto = obd.send("ATDPN", 1500).replace(">", "").replaceAll("\\s", "").replace("A", "");
            AppLog.log("K-line: протокол до опроса " + proto);
            obd.logTraffic = false;
            obd.send("ATH0", 1500);
            obd.send("ATSP5", 1500);   // ISO 14230, быстрое подключение
            obd.send("ATST 19", 1000); // ~100 мс ожидания ответа
            for (int tt = 0x01; tt <= 0xFE; tt++) {
                if (tt == 0xF1) continue; // это адрес самого адаптера
                Progress.set("Ищу блоки на шине K-line", tt, 254);
                if (klineSelect(obd, tt)) {
                    responders.add(tt);
                    AppLog.log(String.format(Locale.ROOT, "K-line: блок %02X отвечает", tt));
                }
                if ((tt & 0x0F) == 0x0F) {
                    AppLog.log(String.format(Locale.ROOT, "K-line: проверены адреса до %02X", tt));
                }
            }
            if (responders.isEmpty()) {
                sb.append("Ни один блок не ответил на быстрое подключение. Все попытки записаны в журнал.\n\n");
            } else {
                List<String> ids = new ArrayList<>();
                for (int tt : responders) ids.add(String.format(Locale.ROOT, "%02X", tt));
                sb.append("Отвечают блоки: ").append(String.join(", ", ids)).append("\n\n");
                for (int tt : responders) {
                    if (!klineSelect(obd, tt)) {
                        AppLog.log(String.format(Locale.ROOT, "K-line: блок %02X второй раз не ответил", tt));
                        continue;
                    }
                    String id = String.format(Locale.ROOT, "K%02X", tt);
                    int ok = scanLids(obd, id, found, 1500);
                    answers += ok;
                    sb.append(String.format(Locale.ROOT, "Блок %02X: данных отдал — %d%n", tt, ok));
                }
            }
            // Журнал 06.12 (Auris 2008 1.4D): по K-line ответили только 10, 1F, 58 — приборки среди них нет.
            // У части Toyota кузовные блоки на шине CAN (контакты 6/14), даже когда двигатель на K-line.
            obd.logTraffic = true;
            obd.send("ATSP6", 1500);
            String t = obd.send("0100", 8000).toUpperCase(Locale.ROOT);
            if (t.contains("CAN ERROR") || t.contains("UNABLE") || t.contains("BUS")) {
                sb.append("\nШины CAN на разъёме нет — блоки только на K-line.\n");
            } else {
                sb.append("\nНа разъёме есть шина CAN — опрашиваю и её:\n");
                sb.append(scan(obd));
            }
            // Журнал 06.12 15:27: на CAN «NO DATA», никто не ответил — приборку ищем медленным подключением K-line
            answers += slowScan(obd, responders, found, sb);
        } catch (IOException e) {
            AppLog.logError("опрос K-line", e);
            sb.append("Опрос прервался: ").append(e.getMessage()).append("\n");
        } finally {
            obd.logTraffic = prevLog;
            try {
                obd.send("ATST 32", 1000);
                obd.send("ATSH 68 6A F1", 1500);
                obd.send("ATWM 68 6A F1 01 00", 1500);
                obd.send("ATSP" + (proto.isEmpty() ? "0" : proto), 1500);
                obd.send("0100", 12000); // заново подключиться к машине обычным способом
            } catch (IOException e) {
                AppLog.log("K-line: не удалось вернуть адаптер в обычный режим: " + e.getMessage());
            }
        }
        AppLog.log("K-line: опрос закончен, ответов с данными " + answers);
        sb.append(summary(found));
        return sb.toString();
    }

    /** Быстрое подключение к блоку tt по K-line. true — блок ответил. */
    private static boolean klineSelect(ObdConnection obd, int tt) throws IOException {
        String h = String.format(Locale.ROOT, "81 %02X F1", tt);
        obd.send("ATSH " + h, 1000);
        obd.send("ATWM " + h + " 3E", 1000); // поддержание связи — тому же блоку
        String r = obd.send("ATFI", 4000).toUpperCase(Locale.ROOT);
        boolean ok = r.contains("OK") && !r.contains("ERROR");
        if (!ok && !r.contains("ERROR") && !r.trim().isEmpty()) {
            AppLog.log(String.format(Locale.ROOT, "K-line: %02X на подключение ответил «%s»", tt, r.trim()));
        }
        return ok;
    }

    /**
     * Медленное подключение (5 бод, ISO 14230) ко всем адресам, которые не ответили на быстрое:
     * часть блоков отвечает только так. Долго — около 3 секунд на адрес.
     */
    private static int slowScan(ObdConnection obd, List<Integer> skip, Map<Long, List<String>> found,
                                StringBuilder sb) throws IOException {
        AppLog.log("K-line: медленное подключение к остальным адресам");
        obd.logTraffic = false;
        obd.send("ATSP4", 1500);
        obd.send("ATST 19", 1000);
        List<Integer> slow = new ArrayList<>();
        for (int tt = 0x01; tt <= 0xFE; tt++) {
            if (tt == 0xF1 || skip.contains(tt)) continue;
            Progress.set("Ищу блоки на K-line медленным подключением", tt, 254);
            if (klineSelectSlow(obd, tt)) {
                slow.add(tt);
                AppLog.log(String.format(Locale.ROOT, "K-line: блок %02X отвечает на медленное подключение", tt));
            }
            if ((tt & 0x0F) == 0x0F) {
                AppLog.log(String.format(Locale.ROOT, "K-line (медленно): проверены адреса до %02X", tt));
            }
        }
        if (slow.isEmpty()) {
            sb.append("На медленное подключение новых блоков нет.\n");
            return 0;
        }
        int answers = 0;
        for (int tt : slow) {
            if (!klineSelectSlow(obd, tt)) continue;
            String id = String.format(Locale.ROOT, "S%02X", tt);
            int ok = scanLids(obd, id, found, 1500);
            answers += ok;
            sb.append(String.format(Locale.ROOT, "Блок %02X (медленное подключение): данных отдал — %d%n", tt, ok));
        }
        return answers;
    }

    private static boolean klineSelectSlow(ObdConnection obd, int tt) throws IOException {
        String h = String.format(Locale.ROOT, "81 %02X F1", tt);
        obd.send(String.format(Locale.ROOT, "ATIIA %02X", tt), 1000);
        obd.send("ATSH " + h, 1000);
        obd.send("ATWM " + h + " 3E", 1000);
        String r = obd.send("ATSI", 8000).toUpperCase(Locale.ROOT);
        boolean ok = r.contains("OK") && !r.contains("ERROR");
        if (!ok && !r.contains("ERROR") && !r.trim().isEmpty()) {
            AppLog.log(String.format(Locale.ROOT, "K-line: %02X на медленное подключение ответил «%s»", tt, r.trim()));
        }
        return ok;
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
