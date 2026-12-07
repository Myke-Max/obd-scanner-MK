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
        near.clear();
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
                    Progress.outer = "Этап 1 из 2: поиск блоков на шине CAN";
                    Progress.set("адрес " + hex3((hi << 4) | lo), (hi - 0x70) * 8 + lo + 1, 120);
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
            int k = 0;
            for (String id : responders) {
                int req = Integer.parseInt(id, 16);
                Progress.outer = "Этап 2 из 2: чтение найденных блоков — блок " + (++k) + " из " + responders.size() + " (адрес " + id + ")";
                select(obd, req);
                int ok = scanLids(obd, id, found, 1000);
                answers += ok;
                sb.append("Блок ").append(id).append(": данных отдал — ").append(ok).append("\n");
            }
        } catch (IOException e) {
            AppLog.logError("опрос Toyota", e);
            sb.append("Опрос прервался: ").append(e.getMessage()).append("\n");
        } finally {
            Progress.outer = null;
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
        return scanService(obd, id, found, timeout, 0x21, 0x01, 0xFF, 1);
    }

    /**
     * Чтение службой sid (только чтение: 21, 22, 1A) номеров from…to шириной width байт.
     * Положительные ответы — в журнал, числа-кандидаты (3 байта подряд) — в found.
     */
    private static int scanService(ObdConnection obd, String id, Map<Long, List<String>> found, int timeout,
                                   int sid, int from, int to, int width) throws IOException {
        int ok = 0;
        String fmt = width == 1 ? "%02X%02X" : "%02X%04X";
        for (int n = from; n <= to; n++) {
            Progress.set(String.format(Locale.ROOT, "запросы %02X", sid), n - from + 1, to - from + 1);
            List<Integer> r = EcuScanner.udsRequest(obd, String.format(Locale.ROOT, fmt, sid, n), timeout);
            if (n == from) {
                AppLog.log(String.format(Locale.ROOT, "Toyota %s: первый ответ на службу %02X — %s",
                        id, sid, r == null ? "нет ответа" : hexList(r)));
            }
            if (r == null) continue;
            // «Такой службы нет вообще» на первом же запросе — дальше не спрашиваем
            if (n == from && r.size() >= 3 && r.get(0) == 0x7F && r.get(2) == 0x11) break;
            if (r.get(0) != sid + 0x40 || r.size() < 1 + width) continue;
            int got = width == 1 ? r.get(1) : (r.get(1) << 8) | r.get(2);
            if (got != n) continue;
            ok++;
            String where = String.format(Locale.ROOT, width == 1 ? "%s %02X %02X" : "%s %02X %04X", id, sid, n);
            AppLog.log("Toyota " + where + " → " + hexList(r));
            for (int i = 1 + width; i + 2 < r.size(); i++) {
                long v = ((long) r.get(i) << 16) | (r.get(i + 1) << 8) | r.get(i + 2);
                if (v >= MIN_KM && v <= MAX_KM) {
                    found.computeIfAbsent(v, k -> new ArrayList<>()).add(where + ", байт " + (i - width));
                }
            }
            nearKm(r, 1 + width, where);
        }
        return ok;
    }

    // По документам владельца пробег Auris около 270 тыс. км. Любое число в ответе блока, которое
    // в какой-нибудь записи попадает в 150–450 тыс., выписывается отдельно — его легко сверить.
    private static final long NEAR_MIN = 150000, NEAR_MAX = 450000;
    private static final List<String> near = new ArrayList<>();

    /**
     * 3.10.3: окно байтов похоже на байты состояния, а не на счётчик: два байта из трёх-четырёх нулевые
     * («20 00 00» давало ложные 200 000 км) или все байты одинаковые («40 40 40»).
     */
    static boolean flagLike(List<Integer> r, int i, int n) {
        int zeros = 0;
        boolean same = true;
        for (int k = 0; k < n; k++) {
            if (r.get(i + k) == 0) zeros++;
            if (!r.get(i + k).equals(r.get(i))) same = false;
        }
        return zeros >= 2 || same;
    }

    /** Ищет в ответе числа 150–450 тыс. в разных записях: 3 и 4 байта прямо и обратно, BCD. */
    private static void nearKm(List<Integer> r, int start, String where) {
        for (int i = start; i < r.size(); i++) {
            int left = r.size() - i;
            if (left >= 3 && !flagLike(r, i, 3)) {
                long be = ((long) r.get(i) << 16) | (r.get(i + 1) << 8) | r.get(i + 2);
                long le = ((long) r.get(i + 2) << 16) | (r.get(i + 1) << 8) | r.get(i);
                nearAdd(be, where, i - start, "3 байта");
                nearAdd(le, where, i - start, "3 байта обратно");
                nearAdd(bcd(r, i, 3), where, i - start, "BCD 3 байта");
            }
            if (left >= 4 && !flagLike(r, i, 4)) {
                long be = ((long) r.get(i) << 24) | ((long) r.get(i + 1) << 16) | (r.get(i + 2) << 8) | r.get(i + 3);
                long le = ((long) r.get(i + 3) << 24) | ((long) r.get(i + 2) << 16) | (r.get(i + 1) << 8) | r.get(i);
                nearAdd(be, where, i - start, "4 байта");
                nearAdd(le, where, i - start, "4 байта обратно");
                nearAdd(be / 10, where, i - start, "4 байта /10");
                nearAdd(bcd(r, i, 4) / 10, where, i - start, "BCD 4 байта /10");
            }
        }
    }

    private static void nearAdd(long v, String where, int pos, String how) {
        if (v < NEAR_MIN || v > NEAR_MAX) return;
        if (v % 10000 == 0 || v % 4096 == 0) return;   // 3.10.3: круглые числа — почти всегда флаги, а не пробег
        String s = v + " км — " + where + ", байт " + pos + " (" + how + ")";
        if (near.contains(s)) return;
        near.add(s);
        AppLog.log("Toyota: ВОЗМОЖНО ПРОБЕГ " + s);
    }

    /** n байт как десятичные цифры (27 01 23 → 270123). -1, если это не BCD. */
    private static long bcd(List<Integer> r, int i, int n) {
        long v = 0;
        for (int k = 0; k < n; k++) {
            int b = r.get(i + k);
            if ((b >> 4) > 9 || (b & 0x0F) > 9) return -1;
            v = v * 100 + (b >> 4) * 10 + (b & 0x0F);
        }
        return v;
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
        if (!near.isEmpty()) {
            sb.append("\nЧИСЛА 150–450 тыс. (по документам пробег ~270 тыс.):\n");
            for (int i = 0; i < near.size() && i < 40; i++) sb.append("  ").append(near.get(i)).append("\n");
            if (near.size() > 40) sb.append("  … и ещё ").append(near.size() - 40).append(" — в журнале\n");
        }
        sb.append("\nВсе ответы блоков записаны в журнал (он сам уходит на компьютер; если нет — «Отправить журнал»).\n\n");
        return sb.toString();
    }

    // ===================== K-line (ISO 9141 / ISO 14230) =====================
    // У Toyota для Европы до ~2009 года диагностика идёт по K-line (Auris 2008 1.4D: «ISO 9141-2»).
    // Опрос в четыре прохода (только чтение):
    //  1) двигатель на своём протоколе ISO 9141: номера 01 00–FF (у Toyota в 01 80–EF свои данные,
    //     у дизеля — рампа, форсунки и т. п.) и 21 00–FF; адрес прибора F0, как у дилерской программы;
    //  2) быстрое подключение 10400 бод к адресам 01–EF с адресом прибора F1 (так ответили 10, 1F, 58);
    //  3) то же с адресом прибора F0;
    //  4) подключение 9600 бод с «пробуждением» 35/15 мс и адресом F0 — так у Toyota тех лет
    //     отвечают ABS и подушки (справочник по Corolla E11: «81 29 F0 81», «81 58 F0 81»);
    //     приборка, вероятно, так же. У адаптера OBDLink для этого команда STIFI.
    // У каждого ответившего блока — чтение 21 xx, 1A xx и 22 xxxx.

    public static String scanKline(ObdConnection obd) {
        StringBuilder sb = new StringBuilder("ПОИСК ПРОБЕГА В БЛОКАХ (шина K-line, только чтение)\n\n");
        Map<Long, List<String>> found = new LinkedHashMap<>();
        near.clear();
        int answers = 0;
        boolean prevLog = obd.logTraffic;
        String proto = "";
        AppLog.log("K-line: начинаю опрос блоков (только чтение)");
        try {
            proto = obd.send("ATDPN", 1500).replace(">", "").replaceAll("\\s", "").replace("A", "");
            AppLog.log("K-line: протокол до опроса " + proto);
            obd.logTraffic = false;
            obd.send("ATH0", 1500);

            // 1. Двигатель на своём протоколе
            if (proto.equals("3")) {
                Progress.outer = "Двигатель (ISO 9141), затем поиск по адресам: проходы 2–4";
                obd.send("ATST 32", 1000); // ~200 мс ожидания ответа
                obd.send("ATSH 68 6A F0", 1500);
                obd.send("ATWM 68 6A F0 01 00", 1500);
                int ok = scanService(obd, "ISO", found, 1500, 0x01, 0x00, 0xFF, 1);
                ok += scanService(obd, "ISO", found, 1500, 0x21, 0x00, 0xFF, 1);
                answers += ok;
                sb.append("Двигатель (ISO 9141): данных отдал — ").append(ok).append("\n");
            }

            // 2–4. Перебор адресов
            obd.send("ATSP5", 1500);   // ISO 14230
            obd.send("ATST 19", 1000); // ~100 мс ожидания ответа
            List<Integer> done = new ArrayList<>(); // уже прочитанные блоки — второй раз не читаем
            answers += klinePass(obd, sb, found, done, 2, "10400 бод, прибор F1", 0xF1, false);
            answers += klinePass(obd, sb, found, done, 3, "10400 бод, прибор F0", 0xF0, false);
            String br = obd.send("STPBR 9600", 1500);
            AppLog.log("K-line: скорость 9600 — " + br.trim() + ", адаптер показывает "
                    + obd.send("STPBRR", 1500).trim());
            if (br.contains("?")) {
                sb.append("Проход 4: адаптер не умеет менять скорость — пропущен\n");
            } else {
                answers += klinePass(obd, sb, found, done, 4, "9600 бод, пробуждение 35/15 мс", 0xF0, true);
            }
        } catch (IOException e) {
            AppLog.logError("опрос K-line", e);
            sb.append("Опрос прервался: ").append(e.getMessage()).append("\n");
        } finally {
            Progress.outer = null;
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

    /**
     * Один проход: подключение к адресам 01–EF (F0–FF — адреса приборов), у ответивших — чтение.
     * Возвращает число ответов с данными.
     */
    private static int klinePass(ObdConnection obd, StringBuilder sb, Map<Long, List<String>> found,
                                 List<Integer> done, int pass, String how, int tester, boolean toyota9600) throws IOException {
        List<Integer> responders = new ArrayList<>();
        AppLog.log("K-line: проход " + pass + " — " + how);
        for (int tt = 0x01; tt <= 0xEF; tt++) {
            Progress.outer = "Проход " + pass + " из 4: поиск блоков (" + how + ")" + (pass < 4 ? " · потом чтение найденных и ещё проходов: " + (4 - pass) : " · потом чтение найденных — и конец");
            Progress.set("адрес " + String.format(Locale.ROOT, "%02X", tt), tt, 0xEF);
            if (klineSelect(obd, tt, tester, toyota9600)) {
                responders.add(tt);
                AppLog.log(String.format(Locale.ROOT, "K-line: проход %d, блок %02X отвечает", pass, tt));
            }
            if ((tt & 0x0F) == 0x0F) {
                AppLog.log(String.format(Locale.ROOT, "K-line: проход %d, проверены адреса до %02X", pass, tt));
            }
        }
        if (responders.isEmpty()) {
            sb.append("Проход ").append(pass).append(" (").append(how).append("): никто не ответил\n");
            return 0;
        }
        List<String> ids = new ArrayList<>();
        for (int tt : responders) ids.add(String.format(Locale.ROOT, "%02X", tt));
        sb.append("Проход ").append(pass).append(" (").append(how).append("): отвечают ")
                .append(String.join(", ", ids)).append("\n");
        int answers = 0;
        int k = 0;
        for (int tt : responders) {
            Progress.outer = String.format(Locale.ROOT, "Проход %d из 4: чтение найденных блоков — блок %d из %d (адрес %02X)%s",
                    pass, ++k, responders.size(), tt, pass < 4 ? " · потом ещё проходов: " + (4 - pass) : " · последний проход");
            if (done.contains(tt)) {
                sb.append(String.format(Locale.ROOT, "  блок %02X: уже прочитан в прошлом проходе%n", tt));
                continue;
            }
            done.add(tt);
            if (!klineSelect(obd, tt, tester, toyota9600)) {
                AppLog.log(String.format(Locale.ROOT, "K-line: блок %02X второй раз не ответил", tt));
                continue;
            }
            String id = String.format(Locale.ROOT, "%d%02X", pass, tt);
            int ok = scanLids(obd, id, found, 1500);
            ok += scanService(obd, id, found, 1500, 0x1A, 0x80, 0xFF, 1);
            ok += scanService(obd, id, found, 1500, 0x22, 0x0000, 0x01FF, 2);
            ok += scanService(obd, id, found, 1500, 0x22, 0xF100, 0xF1FF, 2);
            answers += ok;
            sb.append(String.format(Locale.ROOT, "  блок %02X: данных отдал — %d%n", tt, ok));
        }
        return answers;
    }

    /**
     * Подключение к блоку tt по K-line. true — блок ответил.
     * toyota9600: своё «пробуждение» Toyota 35 мс / 15 мс (STIFI) вместо обычного 25/25 (ATFI).
     */
    private static boolean klineSelect(ObdConnection obd, int tt, int tester, boolean toyota9600)
            throws IOException {
        String h = String.format(Locale.ROOT, "81 %02X %02X", tt, tester);
        obd.send("ATSH " + h, 1000);
        obd.send("ATWM " + h + " 3E", 1000); // поддержание связи — тому же блоку
        String r;
        boolean ok;
        if (toyota9600) {
            int cs = (0x81 + tt + tester + 0x81) & 0xFF;
            String msg = String.format(Locale.ROOT, "81%02X%02X81%02X", tt, tester, cs);
            r = obd.send("STIFI 35, 15, " + msg, 4000).toUpperCase(Locale.ROOT);
            // Ответ блока на подключение начинается с C1 (заголовки выключены, пробелы тоже)
            String bytes = r.replace("BUS INIT", "").replaceAll("[^0-9A-F]", "");
            ok = bytes.startsWith("C1") && !r.contains("ERROR") && !r.contains("?") && !r.contains("NO DATA");
            if (tt == 0x01) AppLog.log("K-line: первый ответ на STIFI — «" + r.trim() + "»");
        } else {
            r = obd.send("ATFI", 4000).toUpperCase(Locale.ROOT);
            ok = r.contains("OK") && !r.contains("ERROR");
        }
        if (!ok && !r.contains("ERROR") && !r.trim().isEmpty()) {
            AppLog.log(String.format(Locale.ROOT, "K-line: %02X на подключение ответил «%s»", tt, r.trim()));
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
            String id = p.substring(1, 3); // «210 21 01»: проход 2, блок 10 — блок один, проход любой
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
