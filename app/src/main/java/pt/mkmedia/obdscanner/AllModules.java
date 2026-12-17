package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 3.1: ошибки ВСЕХ блоков для любой марки на шине CAN (11 бит, ~2008+). Перебор диагностических адресов 700–7F7
 * (ответ = запрос + 8 — так у большинства марок: Ford, GM, Toyota/Lexus, Hyundai/Kia, Mazda, Honda, Nissan и др.),
 * у VAG ещё их адреса (ответ = запрос + 6A). У каждого ответившего блока — ошибки службой UDS 19 02 FF, если блок её
 * не знает — KWP2000 18 00 FF 00. Название блока — из него самого (22 F197), если отдаёт. Стирание — только по
 * нажатию (UDS 14 FF FF FF, KWP 14 FF 00). Всё остальное — только чтение.
 */
final class AllModules {
    private AllModules() {}

    static final class Fault {
        final String code, state;
        /** 3.13.2: байт статуса ошибки по ISO 14229-1 (UDS 19 02), −1 — нет (KWP2000). */
        int status = -1;
        /** 3.13.2: тип неисправности (третий байт кода, SAE J2012-DA), −1 — нет. */
        int ftb = -1;
        /** 3.13.2: блок отдал доп. данные (19 06) / снимок условий (19 04) — сырыми, в журнал (формат у производителя). */
        boolean ext, snap;

        Fault(String code, String state) {
            this.code = code;
            this.state = state;
        }
    }

    static final class Module {
        final int tx, rx;
        String name = "";
        /** 3.9: название из базы DDT4All (Renault, Dacia, Nissan…). */
        String ddtName = "";
        boolean kwp;
        boolean refused;
        /** 3.9: причина отказа (ISO 14229), "" — нет. */
        String refuseWhy = "";
        final List<Fault> faults = new ArrayList<>();
        /** 3.12: блок на 29-битном адресе 18 DA tx F1 (Fiat и др.); tx = rx = адрес блока (байт). */
        boolean ext;
        /** 3.12: паспорт блока по ISO 14229 (что блок отдал): название → значение. */
        final java.util.LinkedHashMap<String, String> ids = new java.util.LinkedHashMap<>();

        Module(int tx, int rx) {
            this.tx = tx;
            this.rx = rx;
        }

        String id() {
            return ext ? String.format(Locale.ROOT, "18DA%02XF1", tx) : String.format(Locale.ROOT, "%03X", tx);
        }

        String title() {
            String known = !ddtName.isEmpty() ? ddtName : ext ? knownName29(tx) : knownName(tx, rx);
            if (!name.isEmpty()) return name + (known.isEmpty() ? "" : " (" + known + ")");
            return known.isEmpty() ? "Блок " + id() : known;
        }
    }

    /**
     * 3.12: названия блоков на 29-битных адресах — только подтверждённые базой OBDb (FIAT-Panda/500, Fiat): 10 — двигатель
     * (обороты, температура, сажевый фильтр), 18 — коробка (передача, температура масла), 30 — ABS/ESP (скорости колёс,
     * угол руля), 40 — кузовной блок (напряжение BCM), C7 — датчики давления в шинах.
     */
    private static String knownName29(int a) {
        switch (a) {
            case 0x10: return "двигатель";
            case 0x18: return "коробка передач";
            case 0x30: return "ABS/ESP";
            case 0x40: return "кузовной блок (BCM)";
            case 0xC7: return "давление в шинах";
            default: return "";
        }
    }

    /** Названия только там, где адрес одинаков у всех: двигатель и коробка по стандарту ISO 15765-4. */
    private static String knownName(int tx, int rx) {
        if (tx == 0x7E0) return "двигатель";
        if (tx == 0x7E1) return "коробка передач";
        if (rx - tx == 0x6A) {
            switch (tx) {
                case 0x713: return "VAG: ABS";
                case 0x70E: return "VAG: центральная электроника";
                case 0x715: return "VAG: подушки";
                case 0x712: return "VAG: руль";
                case 0x714: return "VAG: приборка";
                case 0x710: return "VAG: шлюз";
                default: return "";
            }
        }
        return "";
    }

    private static void select(ObdConnection obd, int tx, int rx) throws IOException {
        ModelData.address(obd, String.format(Locale.ROOT, "%03X", tx), String.format(Locale.ROOT, "%03X", rx));
    }

    /** 3.12: блок — по его виду адреса. */
    private static void select(ObdConnection obd, Module m) throws IOException {
        if (m.ext) ModelData.address(obd, String.format(Locale.ROOT, "DA%02X", m.tx), String.format(Locale.ROOT, "%02X", m.tx));
        else select(obd, m.tx, m.rx);
    }

    private static void prepare(ObdConnection obd) throws IOException {
        obd.send("ATH0", 1500);
        obd.send("ATCAF1", 1000);
        obd.send("ATAT 1", 1000);   // управление потоком (FC SH → FC SD → FC SM 1) — при выборе блока, ModelData.address
    }

    private static void restore(ObdConnection obd) {
        try {
            obd.send("ATFCSM 0", 500);
            obd.send("ATST 32", 500);
            ModelData.restoreProto(obd);
            obd.send("ATAR", 1500);
            obd.send("ATSH 7DF", 1500);
            obd.send("ATH0", 1500);
        } catch (IOException e) {
            AppLog.log("Все блоки: не удалось вернуть адаптер в обычный режим: " + e.getMessage());
        }
    }

    /** Найти блоки и прочитать их ошибки. Только чтение. */
    static List<Module> scan(ObdConnection obd, boolean vag) throws IOException {
        return scan(obd, vag, "", "");
    }

    /** 3.9: make/model — для адресов блоков Renault-Nissan-Dacia-Lada из DDT4All. */
    static List<Module> scan(ObdConnection obd, boolean vag, String make, String model) throws IOException {
        DtcDatabase.preload();   // описания кодов — заранее, не в главном потоке
        List<int[]> pairs = new ArrayList<>();
        for (int tx = 0x700; tx <= 0x7F7; tx++) {
            if (tx == 0x7DF || (tx >= 0x7E8 && tx <= 0x7EF)) continue; // общий запрос и ответы двигателя/коробки
            pairs.add(new int[]{tx, tx + 8});
        }
        if (vag) {
            for (int tx : new int[]{0x713, 0x70E, 0x715, 0x712, 0x714, 0x710}) pairs.add(new int[]{tx, tx + 0x6A});
        }
        List<DdtProjects.Ecu> ddt = DdtProjects.ecusFor(make, model);
        java.util.Set<String> have = new java.util.HashSet<>();
        for (int[] p : pairs) have.add(p[0] + ":" + p[1]);
        for (DdtProjects.Ecu e : ddt) if (have.add(e.tx + ":" + e.rx)) pairs.add(new int[]{e.tx, e.rx});
        if (!ddt.isEmpty()) AppLog.log("Все блоки: + адреса DDT4All для " + make + " " + model + ": " + ddt.size());
        List<Module> found = new ArrayList<>();
        AppLog.log("Все блоки: начинаю поиск, адресов " + pairs.size());
        try {
            prepare(obd);
            obd.send("ATST 19", 1000); // ~100 мс — для поиска
            for (int i = 0; i < pairs.size(); i++) {
                int[] p = pairs.get(i);
                Progress.set("Ищу блоки управления", i + 1, pairs.size());
                select(obd, p[0], p[1]);
                List<Integer> r = EcuScanner.udsRequest(obd, "3E00", 600);
                if (r == null) continue;
                Module m = new Module(p[0], p[1]);
                m.ddtName = DdtProjects.nameOf(ddt, p[0], p[1]);
                found.add(m);
                AppLog.log(String.format(Locale.ROOT, "Все блоки: %03X отвечает (%s)", p[0], hex(r)));
            }
            // 3.12: блоки на 29-битных адресах 18 DA xx F1 (у Fiat так стоят ABS, подушки, кузов, приборка) — раньше не искались
            String dpn = obd.send("ATDPN", 1000).replace(">", "").replaceAll("\\s", "").replace("A", "");
            boolean ext = dpn.equals("7") || dpn.equals("9") || fiatGroup(make);
            AppLog.log("Все блоки: протокол " + dpn + ", поиск 29-битных адресов " + (ext ? "да" : "нет (не Fiat-группа и не 29-битный CAN)"));
            if (ext) {
                for (int a = 0; a <= 0xFF; a++) {
                    if (a == 0xF1) continue;   // адрес самого тестера
                    Progress.set("Ищу блоки управления (29-битные адреса)", a + 1, 256);
                    Module m = new Module(a, a);
                    m.ext = true;
                    select(obd, m);
                    List<Integer> r = EcuScanner.udsRequest(obd, "3E00", 600);
                    if (r == null) continue;
                    found.add(m);
                    AppLog.log(String.format(Locale.ROOT, "Все блоки: %s отвечает (%s)", m.id(), hex(r)));
                }
            }
            obd.send("ATST 96", 1000); // ~600 мс — для чтения ошибок (длинные ответы)
            for (int i = 0; i < found.size(); i++) {
                Module m = found.get(i);
                Progress.set("Читаю ошибки блоков", i + 1, found.size());
                select(obd, m);
                List<Integer> nm = EcuScanner.udsRequest(obd, "22F197", 3000);
                if (nm != null && nm.size() > 3 && nm.get(0) == 0x62) m.name = ascii(nm, 3);
                readIds(obd, m);
                readFaults(obd, m);
                AppLog.log("Все блоки: " + m.id() + " «" + m.title() + "» ошибок " + m.faults.size() + (m.kwp ? " (KWP)" : ""));
            }
        } finally {
            restore(obd);
        }
        List<String> codes = new ArrayList<>();
        for (Module m : found) for (Fault f : m.faults) codes.add(f.code);
        DtcInfo.load(codes);   // 3.8: подробности кодов — заранее
        return found;
    }

    /** Блок двигателя или коробки (стандартные адреса 7E0–7E7; 3.12: на 29-битных — 10 двигатель, 18 коробка). */
    static boolean powertrain(Module m) {
        if (m.ext) return m.tx == 0x10 || m.tx == 0x18;
        return m.tx >= 0x7E0 && m.tx <= 0x7E7;
    }

    /** 3.12: Fiat-группа (у неё блоки на 29-битных адресах). */
    static boolean fiatGroup(String make) {
        String m = ModelData.fold(make);
        return m.equals("fiat") || m.equals("abarth") || m.equals("lancia") || m.equals("alfaromeo");
    }

    /**
     * 3.10.3: описание кода блока. Стандартное значение кода P — про двигатель; у других блоков (центральная
     * электроника и т. п.) такой код значит своё, и общее описание («распредвал» и т. п.) вводило в заблуждение.
     */
    static String faultText(Module m, String code, String make) {
        if (!applies(m, code))
            return "Код блока «" + m.title() + "». Общее значение " + code.substring(0, 5) + " относится к двигателю, к этому блоку оно не подходит; "
                    + "расшифровки производителя для этого блока в открытых базах нет.";
        return DtcDatabase.describe(code.substring(0, 5), make);
    }

    /** Подходит ли общее описание кода к этому блоку. */
    static boolean applies(Module m, String code) {
        return !code.startsWith("P") || powertrain(m);
    }

    /**
     * 3.12 (владелец: «найди всё по этому блоку Marelli»): паспорт блока — стандартные идентификаторы ISO 14229 (только чтение):
     * номер детали, поставщик, серийный номер, номер железа, номер и версия программы. Что блок не отдал — пропускается.
     */
    static final String[][] ID_DIDS = {{"F187", "номер детали"}, {"F18A", "поставщик"}, {"F18C", "серийный номер"},
            {"F191", "номер железа"}, {"F194", "номер программы"}, {"F195", "версия программы"}};

    private static void readIds(ObdConnection obd, Module m) throws IOException {
        for (String[] d : ID_DIDS) {
            List<Integer> r = EcuScanner.udsRequest(obd, "22" + d[0], 2000);
            if (r == null || r.size() <= 3 || r.get(0) != 0x62) continue;
            String a = ascii(r, 3);
            String v = a.length() >= 2 ? a : hex(r.subList(3, r.size())).trim();
            if (!v.isEmpty()) m.ids.put(d[1], v);
        }
        if (!m.ids.isEmpty()) AppLog.log("Все блоки: паспорт " + m.id() + " " + m.ids);
    }

    private static void readFaults(ObdConnection obd, Module m) throws IOException {
        List<Integer> r = EcuScanner.udsRequest(obd, "1902FF", 4000);
        if (r != null && r.size() >= 3 && r.get(0) == 0x59) {
            for (int i = 3; i + 3 < r.size(); i += 4) {
                int a = r.get(i), b = r.get(i + 1), c = r.get(i + 2), st = r.get(i + 3);
                if ((a == 0 && b == 0 && c == 0) || (st & 0x0D) == 0) continue; // «не проверялось» — не ошибка
                String state = (st & 0x01) != 0 ? "активна" : (st & 0x08) != 0 ? "в памяти" : "ожидает";
                Fault f = new Fault(ObdParser.dtcCode(a, b) + String.format(Locale.ROOT, "-%02X", c), state);
                f.status = st;
                f.ftb = c;
                m.faults.add(f);
                AppLog.log(String.format(Locale.ROOT, "Все блоки: %s %s статус %02X: %s", m.id(), f.code, st, statusRu(st)));
            }
            // 3.13.2: доп. данные ошибки (19 06 … FF) и снимок условий (19 04 … FF) — по ISO 14229-1; что в них, определяет
            // производитель (у Fiat описания закрыты), поэтому — только в журнал сырыми байтами, без догадок
            int n = 0;
            for (Fault f : m.faults) {
                if (++n > 10) break;
                String dtc = hex3(f);
                if (dtc == null) continue;
                List<Integer> e = EcuScanner.udsRequest(obd, "1906" + dtc + "FF", 3000);
                if (e != null && e.size() > 5 && e.get(0) == 0x59) {
                    f.ext = true;
                    AppLog.log("Все блоки: " + m.id() + " " + f.code + " доп. данные (19 06): " + hex(e));
                }
                List<Integer> sn = EcuScanner.udsRequest(obd, "1904" + dtc + "FF", 3000);
                if (sn != null && sn.size() > 5 && sn.get(0) == 0x59) {
                    f.snap = true;
                    AppLog.log("Все блоки: " + m.id() + " " + f.code + " снимок условий (19 04): " + hex(sn));
                    if (n <= 3) logSnapshot(obd, "Все блоки: " + m.id(), f.code, sn);
                }
            }
            return;
        }
        // KWP2000: 18 00 FF 00 → 58 <число> (2 байта кода + статус)…
        List<Integer> k = EcuScanner.udsRequest(obd, "1800FF00", 4000);
        if (k != null && k.size() >= 2 && k.get(0) == 0x58) {
            m.kwp = true;
            for (int i = 2; i + 2 < k.size(); i += 3) {   // запись: 2 байта кода + статус
                int a = k.get(i), b = k.get(i + 1);
                if (a == 0 && b == 0) continue;
                m.faults.add(new Fault(ObdParser.dtcCode(a, b), "в памяти"));
            }
            return;
        }
        if (r != null && r.size() >= 3 && r.get(0) == 0x7F) {
            m.refused = true;
            m.refuseWhy = EcuScanner.nrcRu(r.get(2));
        }
    }

    /** Три байта кода ошибки (для запросов 19 04 / 19 06) из записи «P2002-22». */
    static String hex3(Fault f) {
        if (f.ftb < 0 || f.code.length() < 5) return null;
        char t = f.code.charAt(0);
        int top = t == 'P' ? 0 : t == 'C' ? 1 : t == 'B' ? 2 : t == 'U' ? 3 : -1;
        if (top < 0) return null;
        try {
            int d1 = Character.digit(f.code.charAt(1), 16), rest = Integer.parseInt(f.code.substring(2, 5), 16);
            if (d1 < 0 || d1 > 3) return null;
            int a = (top << 6) | (d1 << 4) | (rest >> 8), b = rest & 0xFF;
            return String.format(Locale.ROOT, "%02X%02X%02X", a, b, f.ftb);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 3.13.2 (владелец: «добавь подробности ошибок, как у Alfa OBD»): байт статуса ошибки — ISO 14229-1, DTCStatusMask
     * (названия битов — как в открытой библиотеке python-udsoncan, Dtc.Status).
     */
    static final String[] STATUS_BITS = {
            "проверка не пройдена при последнем запуске проверки",            // 0 testFailed
            "не пройдена в этом цикле работы",                                 // 1 testFailedThisOperationCycle
            "ожидает подтверждения",                                            // 2 pendingDTC
            "подтверждена (записана в память)",                                 // 3 confirmedDTC
            "после последнего стирания проверка ещё не завершалась",           // 4 testNotCompletedSinceLastClear
            "после последнего стирания хотя бы раз не прошла",                 // 5 testFailedSinceLastClear
            "в этом цикле проверка ещё не завершена",                           // 6 testNotCompletedThisOperationCycle
            "блок просит зажечь лампу неисправности"};                          // 7 warningIndicatorRequested

    static String statusRu(int st) {
        if (st < 0) return "";
        List<String> l = new ArrayList<>();
        for (int i = 0; i < 8; i++) if ((st & (1 << i)) != 0) l.add(STATUS_BITS[i]);
        if ((st & 0x80) == 0) l.add("лампу не просит");
        return String.join("; ", l);
    }

    /** Стереть ошибки блока. Возвращает null при успехе или причину. */
    static String clear(ObdConnection obd, Module m) throws IOException {
        try {
            prepare(obd);
            obd.send("ATST 96", 1000);
            select(obd, m);
            AppLog.log("Все блоки: стираю ошибки блока " + m.id());
            List<Integer> r = EcuScanner.udsRequest(obd, m.kwp ? "14FF00" : "14FFFFFF", 6000);
            if (r != null && !r.isEmpty() && r.get(0) == 0x54) return null;
            if (r != null && r.size() >= 3 && r.get(0) == 0x7F && (r.get(2) == 0x7F || r.get(2) == 0x22 || r.get(2) == 0x7E)) {
                // блок хочет расширенный сеанс — просим его и пробуем ещё раз
                EcuScanner.udsRequest(obd, m.kwp ? "1081" : "1003", 3000);
                r = EcuScanner.udsRequest(obd, m.kwp ? "14FF00" : "14FFFFFF", 6000);
                EcuScanner.udsRequest(obd, m.kwp ? "1081" : "1001", 3000);
                if (r != null && !r.isEmpty() && r.get(0) == 0x54) return null;
            }
            String why = r == null ? "блок не ответил"
                    : r.size() >= 3 && r.get(0) == 0x7F ? String.format(Locale.ROOT, "блок отказал (код %02X)", r.get(2)) : "непонятный ответ " + hex(r);
            AppLog.log("Все блоки: " + m.id() + " не стёр: " + why);
            return why;
        } finally {
            restore(obd);
        }
    }

    private static String ascii(List<Integer> r, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < r.size(); i++) {
            int b = r.get(i);
            if (b >= 0x20 && b < 0x7F) sb.append((char) b);
        }
        return sb.toString().trim();
    }

    static String hex(List<Integer> r) {
        StringBuilder s = new StringBuilder();
        for (int b : r) s.append(String.format(Locale.ROOT, "%02X ", b));
        return s.toString().trim();
    }

    /** Чтение показателя блока сейчас (22 DID): байты данных или null, если блок не отдал. */
    interface DidReader {
        List<Integer> read(int did) throws IOException;
    }

    /**
     * 3.17.5 (владелец: «от какого числа ошибка P0806?»): календаря у блока нет. Снимок условий (19 04, ISO 14229-1: 59 04,
     * код 3 байта, статус, затем записи: номер записи, число показателей, у каждого DID 2 байта и данные) хранит показатели
     * на момент записи ошибки (у Doblò Alfa OBD показывает в нём время работы мотора и число пусков). Длину данных стандарт
     * в ответе не даёт — её узнаём, читая тот же DID сейчас: заодно видно, на сколько он вырос с тех пор. Только чтение.
     * Возвращает строки {запись, DID, тогда (hex), сейчас (hex), тогда (число), сейчас (число)}; где длина неизвестна — стоп.
     */
    static List<String[]> snapshotNow(List<Integer> sn, DidReader reader) throws IOException {
        List<String[]> out = new ArrayList<>();
        if (sn == null || sn.size() < 8 || sn.get(0) != 0x59 || sn.get(1) != 0x04) return out;
        java.util.Map<Integer, List<Integer>> cache = new java.util.HashMap<>();
        int p = 6;
        while (p + 1 < sn.size()) {
            int rec = sn.get(p), cnt = sn.get(p + 1);
            p += 2;
            for (int k = 0; k < cnt; k++) {
                if (p + 1 >= sn.size()) return out;
                int did = (sn.get(p) << 8) | sn.get(p + 1);
                p += 2;
                if (!cache.containsKey(did)) cache.put(did, reader.read(did));
                List<Integer> now = cache.get(did);
                if (now == null || now.isEmpty() || p + now.size() > sn.size()) {
                    AppLog.log(String.format(Locale.ROOT, "Снимок условий: DID %04X сейчас не читается — длину не узнать, разбор остановлен", did));
                    return out;
                }
                List<Integer> then = sn.subList(p, p + now.size());
                p += now.size();
                out.add(new String[]{String.format(Locale.ROOT, "%02X", rec), String.format(Locale.ROOT, "%04X", did), hex(then), hex(now),
                        uint(then), uint(now)});
            }
        }
        return out;
    }

    /** Беззнаковое число из 1–4 байт (старший первым), иначе "". */
    private static String uint(List<Integer> b) {
        if (b.isEmpty() || b.size() > 4) return "";
        long v = 0;
        for (int x : b) v = (v << 8) | x;
        return Long.toString(v);
    }

    /** Снимок условий (ответ 19 04) и текущие значения тех же показателей — в журнал. Блок уже выбран. */
    static void logSnapshot(ObdConnection obd, String who, String code, List<Integer> sn) throws IOException {
        for (String[] x : snapshotNow(sn, did -> {
            List<Integer> r = EcuScanner.udsRequest(obd, String.format(Locale.ROOT, "22%04X", did), 2000);
            return r != null && r.size() > 3 && r.get(0) == 0x62 && r.get(1) == (did >> 8) && r.get(2) == (did & 0xFF)
                    ? new ArrayList<>(r.subList(3, r.size())) : null;
        })) {
            AppLog.log(String.format(Locale.ROOT, "%s %s снимок, запись %s, DID %s: тогда %s (%s), сейчас %s (%s)",
                    who, code, x[0], x[1], x[2], x[4], x[3], x[5]));
        }
    }

    /** Текст для отчёта. */
    static String report(List<Module> mods, String make) {
        StringBuilder sb = new StringBuilder("ОШИБКИ ВСЕХ БЛОКОВ\n\n");
        int total = 0;
        for (Module m : mods) {
            sb.append(m.title()).append(" [").append(m.id()).append("]: ");
            if (!m.ids.isEmpty()) {
                StringBuilder id = new StringBuilder();
                for (java.util.Map.Entry<String, String> e : m.ids.entrySet()) id.append(id.length() > 0 ? ", " : "").append(e.getKey()).append(" ").append(e.getValue());
                sb.append("(").append(id).append(") ");
            }
            if (m.faults.isEmpty()) sb.append(m.refused ? "чтение ошибок не дал" + (m.refuseWhy.isEmpty() ? "" : " (" + m.refuseWhy + ")") + "\n" : "ошибок нет\n");
            else {
                sb.append("ошибок ").append(m.faults.size()).append("\n");
                for (Fault f : m.faults) {
                    sb.append("  ").append(f.code).append(" (").append(f.state).append(") — ")
                            .append(faultText(m, f.code, make)).append("\n");
                    if (f.status >= 0) sb.append("     статус: ").append(statusRu(f.status)).append("\n");
                }
                total += m.faults.size();
            }
        }
        sb.append("\nВсего блоков: ").append(mods.size()).append(", ошибок: ").append(total).append("\n");
        return sb.toString();
    }
}
