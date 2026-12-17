package pt.mkmedia.obdscanner;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 3.3: «Демо-машина» — встроенный эмулятор машины для проверки всех экранов без машины и без адаптера.
 * Отвечает как адаптер ELM327 с машиной на CAN (ISO 15765-4) по стандарту SAE J1979 и ISO 14229:
 * датчики меняются со временем (стоит 5 с → разгон до 110 за 10 с → едет → тормозит, по кругу 35 с),
 * есть ошибки (P0420, P0171, ожидающие P0300 и P1130 — код Toyota) и их стирание, готовность, стоп-кадр, режим 06, VIN, блоки
 * двигателя, ABS, подушек и приборки. В машину ничего не пишется — это просто программа.
 */
final class SimObd extends ObdConnection {
    static final String VIN = "JTDKB20U7L3123456";   // 10-й знак L — 2020 год, как у демо-модели
    static volatile int delayMs = 25;
    /** 3.5: модель из базы OBDb, по которой демо-машина отвечает на команды марки (null — только стандарт). */
    static volatile String modelFile = null;
    /** 3.7: тест двигателя в демо — машина стоит и держит эти обороты (0 — обычная поездка по кругу). */
    static volatile int holdRpm = 0;
    private java.util.Map<String, String> synth;   // пауза ответа, как у настоящего адаптера; в автотестах 0
    private final long start = System.currentTimeMillis();
    private final Random rnd = new Random();
    private String header = "7DF";
    private boolean headers = false;
    private boolean cleared = false;
    private boolean absCleared = false;

    SimObd() {
        transport = "без адаптера";
        can = true;
        carResponding = true;
    }

    private double t() {
        return ((System.currentTimeMillis() - start) / 1000.0) % 35.0;
    }

    private double elapsed() {
        return (System.currentTimeMillis() - start) / 1000.0;
    }

    private double speed() {
        if (holdRpm > 0) return 0;
        double t = t();
        if (t < 5) return 0;
        if (t < 15) return (t - 5) * 11;
        if (t < 25) return 110;
        return Math.max(0, 110 - (t - 25) * 11);
    }

    private boolean accel() {
        if (holdRpm > 0) return false;
        double t = t();
        return t >= 5 && t < 15;
    }

    private double rpm() {
        if (holdRpm > 0) return holdRpm + rnd.nextInt(40) - 20;
        double v = speed();
        double base = v == 0 ? 800 : 1200 + v * 22 + (accel() ? 900 : 0);
        return base + rnd.nextInt(40) - 20;
    }

    private static String hex(int... b) {
        StringBuilder sb = new StringBuilder();
        for (int x : b) sb.append(String.format(Locale.ROOT, "%02X", x & 0xFF));
        return sb.toString();
    }

    private static String ascii(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) sb.append(String.format(Locale.ROOT, "%02X", (int) c));
        return sb.toString();
    }

    /** Данные PID режима 01 (без «41 pid»), или null — такого датчика нет. snap — значения стоп-кадра. */
    private String pidData(int pid, boolean snap) {
        double v = snap ? 72 : speed();
        double r = snap ? 2450 : rpm();
        double cool = snap ? 92 : holdRpm > 0 ? 90 : Math.min(90, 40 + elapsed() / 3);
        boolean idleHold = holdRpm > 0 && holdRpm < 1500;
        switch (pid) {
            case 0x00: return "BE3FA813";   // 3.7: + 13 (где лямбда-зонды) и 15 (задний зонд б1д2)
            case 0x20: return "8002A011";
            case 0x40: return "440C8015";
            case 0x60: return "00000001";
            case 0x80: return "00000001";
            case 0xA0: return "04000000";
            case 0x01: return cleared ? hex(0x00, 0x07, 0x65, 0x65) : hex(0x82, 0x07, 0x65, 0x00);
            case 0x03: return hex(0x02, 0x00);
            case 0x04: return hex((int) ((snap ? 65 : accel() ? 70 : v > 0 ? 30 : 20) * 255 / 100));
            case 0x05: return hex((int) cool + 40);
            // 3.7: подсос воздуха (вяжется с ошибкой P0171): на холостом длинная коррекция +14 %, на 2500 об/мин выравнивается
            case 0x06: return hex(128 + (snap ? 15 : rnd.nextInt(6) - 3));
            case 0x07: return hex(128 + (snap ? 12 : idleHold ? 18 : holdRpm > 0 ? 3 : 6));
            case 0x13: return hex(0x03);
            case 0x15: return hex((int) ((0.68 + (rnd.nextInt(7) - 3) / 100.0) * 200), 0xFF);   // катализатор цел: задний зонд ровный
            case 0x0B: return hex(accel() ? 95 : v > 0 ? 45 : 32);
            case 0x0C: { int x = (int) (r * 4); return hex(x >> 8, x); }
            case 0x0D: return hex((int) v);
            case 0x0E: return hex((int) ((12 + 64) * 2));
            case 0x0F: return hex(25 + 40);
            case 0x10: { int x = (int) (r / 1000 * 4 * 100 * (accel() ? 2 : 1)); return hex(x >> 8, x); }
            case 0x11: return hex((int) ((accel() ? 62 : v > 0 ? 18 : 12) * 255 / 100));
            case 0x1C: return hex(0x06);
            case 0x1F: { int x = (int) elapsed(); return hex(x >> 8, x); }
            case 0x21: return hex(0, cleared ? 0 : 37);
            case 0x2F: return hex((int) (62 * 255 / 100));
            case 0x31: return cleared ? hex(0, 0) : hex(0x04, 0xD2);
            case 0x33: return hex(101);
            case 0x3C: { int x = (450 + 40) * 10; return hex(x >> 8, x); }
            case 0x42: { int x = 14120 + rnd.nextInt(80); return hex(x >> 8, x); }
            case 0x46: return hex(18 + 40);
            case 0x4D: return hex(0, cleared ? 0 : 95);
            case 0x4E: return hex(0x01, 0x2C);
            case 0x51: return hex(0x01);
            case 0x5C: return hex((int) cool + 5 + 40);
            case 0x5E: { int x = (int) ((accel() ? 9.5 : v > 0 ? 5.2 : 0.7) * 20); return hex(x >> 8, x); }
            case 0xA6: { long x = 1234567; return hex((int) (x >> 24), (int) (x >> 16), (int) (x >> 8), (int) x); }
            // 3.11: показатели дизеля (SAE J1979) — чтобы экран «Дизель и сажевый фильтр» работал на демо-машине
            case 0x66: { int x = (int) ((r / 1000 * 6 + 2) * 32); return hex(0x01, x >> 8, x, 0, 0); }
            case 0x69: return hex(0x07, 77, 71, 122, 0, 0, 0);
            case 0x6D: { int cmd = (int) (300 + r / 20), act = cmd - 5; return hex(0x07, cmd >> 8, cmd, act >> 8, act, 80, 0, 0, 0, 0, 0); }
            case 0x70: { int cmd = (int) ((accel() ? 180 : 101) * 32), act = (int) ((accel() ? 176 : 101) * 32); return hex(0x07, cmd >> 8, cmd, act >> 8, act, 0, 0, 0, 0, 0x02); }
            case 0x7A: { int dp = (int) ((0.8 + r / 1000) * 100); return hex(0x07, dp >> 8, dp, 10200 >> 8, 10200, 10100 >> 8, 10100); }
            case 0x7C: return hex(0x03, 2900 >> 8, 2900, 2700 >> 8, 2700, 0, 0, 0, 0);
            case 0x7F: { long run = 4200L * 3600, idle = 900L * 3600;
                return hex(0x03, (int) (run >> 24), (int) (run >> 16), (int) (run >> 8), (int) run, (int) (idle >> 24), (int) (idle >> 16), (int) (idle >> 8), (int) idle, 0, 0, 0, 0); }
            case 0x8B: return hex(0x73, 0x00, 117, 410 >> 8, 410, 420 >> 8, 420);
            default: return null;
        }
    }

    private String dtcs(int mode) {
        if (mode == 0x03) return cleared ? "4300" : "430204200171";
        if (mode == 0x07) return cleared ? "4700" : "470203001130";   // 3.6: P1130 — код Toyota
        return "4A00";
    }

    /** 3.11: блок двигателя Fiat (Marelli) по 29-битному адресу 18DA10F1 — для экрана «Дизель» на демо-машине. */
    private static String fiat(String c) {
        switch (c) {
            case "222001": return "622001" + hex(0x18, 0x08, 0xD3);         // 157 512,3 км
            case "2218E4": return "6218E4" + hex(2621 >> 8, 2621);          // засорённость ~40 %
            case "223807": return "623807" + hex(0, 1205 >> 8, 1205);      // 120,5 км после выжига
            case "223809": return "623809" + hex(1, 194);                   // 450 км между выжигами
            case "2218A4": return "6218A4" + hex(0, 120);
            case "223912": return "623912" + hex(0, 115);
            case "2218A5": return "6218A5" + hex(5);
            case "2218AE": return "6218AE" + hex(0);
            case "223813": return "623813" + hex(22937 >> 8, 22937);        // ресурс масла ~35 %
            case "221009": return "621009" + hex(0, 0);
            case "223800": return "623800" + hex(0, 30);                    // +0,30 мм³/такт
            case "223801": return "623801" + hex(0xFF, 0xEC);               // −0,20
            case "223802": return "623802" + hex(0x01, 0x18);               // +2,80 — форсунка 3 «под подозрением»
            case "223803": return "623803" + hex(0, 10);
            case "221000": return "621000" + hex(3400 >> 8, 3400);          // 3.13: 850 об/мин (×4)
            case "221003": return "621003" + hex(2400 >> 8, 2400);          // 3.13.4: охлаждающая 8 °C ((x/50)−40, как у Doblò владельца)
            case "22189F": return "62189F" + hex(0x80, 0x00);                // 3.13.5: геометрия турбины, команда 50 %
            case "2218A0": return "6218A0" + hex(0x73, 0x33);                // 3.13.5: геометрия турбины, факт 45 %
            case "22195A": return "62195A" + hex(1000 >> 8, 1000);           // 3.13.9: наддув 100 кПа абсолютное (x/10, как у Doblò владельца)
            case "221900": return "621900" + hex(2400 >> 8, 2400);          // 3.13: топливо 8 °C ((x/50)−40)
            case "2218D0": return "6218D0" + hex(3500 >> 8, 3500);          // 3.13: регулятор ТНВД 35 %
            case "221955": return "621955" + hex(28000 >> 8, 28000);        // 3.13: 14,0 В
            case "221946": return "621946" + hex(6000 >> 8, 6000);          // 300 бар
            case "221947": return "621947" + hex(5900 >> 8, 5900);
            default: return "7F" + c.substring(0, 2) + "31";                // блок не знает этот показатель
        }
    }

    private String module(String c) {
        String h = header;
        if (h.equals("DA10F1") && c.equals("3E00")) return "7E00";                          // 3.12: «Все блоки» — 29-битный адрес
        if (h.equals("DA10F1") && c.equals("1902FF")) return "5902FF" + "20022208";       // P2002-22 в памяти
        if (h.equals("DA10F1") && c.equals("1906200222FF")) return "5906200222" + "08" + "0128";          // 3.13.2: доп. данные (демо)
        if (h.equals("DA10F1") && c.equals("1904200222FF")) return "5904200222" + "08" + "0101" + "10000DDC";   // 3.13.2: снимок (демо)
        if (h.equals("DA10F1") && c.equals("22F197")) return "62F197" + ascii("MJD ENGINE");
        if (h.equals("DA10F1") && c.equals("22F187")) return "62F187" + ascii("DEMO-PART-0001");   // паспорт блока (демо)
        if (h.equals("DA10F1") && c.startsWith("22")) return fiat(c);
        // 3.4: пробег в нескольких блоках (123 456 км): стандарт UDS, Toyota 0103 (приборка/шлюз, единицы км), Toyota 21 28
        if (c.equals("22F4A6") && h.equals("7E0")) return "62F4A6" + "0012D687";
        if (c.equals("220103") && (h.equals("747") || h.equals("700"))) return "620103" + "01" + "01E240";
        if (c.equals("2128") && h.equals("7E0")) return "6128" + "01E240";
        boolean known = h.equals("7E0") || h.equals("760") || h.equals("770") || h.equals("7C0");
        if (!known) return null;
        if (c.equals("3E00")) return "7E00";
        if (c.equals("22F197")) {
            String n = h.equals("7E0") ? "ENGINE" : h.equals("760") ? "ABS/VSC" : h.equals("770") ? "AIRBAG" : "METER";
            return "62F197" + ascii(n);
        }
        if (c.equals("1902FF")) {
            if (h.equals("7E0")) return cleared ? "5902FF" : "5902FF" + "04200008" + "01710008";
            if (h.equals("760")) return absCleared ? "5902FF" : "5902FF" + "40351F09";
            return "5902FF";
        }
        if (c.equals("14FFFFFF")) {
            if (h.equals("7E0")) cleared = true;
            if (h.equals("760")) absCleared = true;
            return "54";
        }
        if (h.equals("7C0") && c.equals("22F18C")) return "62F18C" + ascii("DEMO-CLUSTER");
        return null;
    }

    @Override
    public synchronized String monitor(String cmd, int durationMs) {
        return "";
    }

    @Override
    public synchronized String send(String cmd, int timeoutMs) {
        if (delayMs > 0) {
            try {
                Thread.sleep(delayMs);   // как настоящий адаптер — иначе живые данные крутились бы без пауз
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        String c = cmd.replace(" ", "").toUpperCase(Locale.ROOT);
        if (c.startsWith("AT") || c.startsWith("ST")) {
            if (c.startsWith("ATSH")) {
                header = c.substring(4);
                return "OK";
            }
            if (c.equals("ATH1")) { headers = true; return "OK"; }
            if (c.equals("ATH0")) { headers = false; return "OK"; }
            if (c.equals("ATRV")) return String.format(Locale.ROOT, "%.1fV", 14.0 + rnd.nextInt(3) / 10.0);
            if (c.equals("ATDP")) return "AUTO, ISO 15765-4 (CAN 11/500) — демо-машина";
            if (c.equals("ATDPN")) return "A6";
            if (c.equals("ATI") || c.equals("ATZ")) return "ELM327 v1.5 (демо-машина)";
            if (c.equals("AT@1")) return "OBDII to RS232 Interpreter";
            if (c.startsWith("ST")) return "?";   // демо — обычный ELM327, без чипа STN
            return "OK";
        }
        String m = module(c);
        if (m != null) return m;
        String sy = synthetic(c);
        if (sy != null) return sy;
        if (headers && c.equals("0100")) return "7E806" + "4100" + pidData(0x00, false);   // «Глубокий поиск пробега»: кто ответил
        if (c.length() == 4 && c.startsWith("01") && !header.equals("7DF") && !header.equals("7E0")) return "NO DATA";  // по стандарту отвечает двигатель
        if (c.length() == 4 && c.startsWith("01")) {
            int pid = Integer.parseInt(c.substring(2), 16);
            String d = pidData(pid, false);
            return d == null ? "NO DATA" : "41" + c.substring(2) + d;
        }
        if (c.length() == 6 && c.startsWith("02") && c.endsWith("00")) {
            int pid = Integer.parseInt(c.substring(2, 4), 16);
            if (cleared) return "NO DATA";
            if (pid == 0x02) return "42020004" + "20";
            String d = pidData(pid, true);
            return d == null ? "NO DATA" : "42" + c.substring(2, 4) + "00" + d;
        }
        switch (c) {
            case "03": return dtcs(0x03);
            case "07": return dtcs(0x07);
            case "0A": return dtcs(0x0A);
            case "04": cleared = true; return "44";
            case "0902": return "014\r0:4902014A5444\r1:4B42323055374C\r2:33313233343536";
            case "0904": return "4904" + "01" + ascii("DEMO-CAL-0001");
            case "0906": return "4906" + "01" + "A1B2C3D4";
            case "090A": return "490A" + "01" + ascii("ECM-EngineControl");
            case "0600": return "4600C0000000";
            case "0601": return "4601010A0BB803E80FA0";
            case "0602": return cleared ? "4602010A0BB803E80FA0" : "4602010A0FA003E80BB8";
            default: return "NO DATA";
        }
    }

    /**
     * Ответ на команду модели из базы: каждый показатель — правдоподобное значение (текущий пробег 123 456 км,
     * пробег при событиях меньше текущего, ячейки батареи почти одинаковые и т. п.), записанное в нужные биты.
     */
    private String synthetic(String c) {
        if (modelFile == null || !(c.startsWith("22") || c.startsWith("21"))) return null;
        if (synth == null) {
            synth = new java.util.HashMap<>();
            try {
                ModelData.Model mdl = ModelData.load(modelFile);
                for (ModelData.Command cmd : mdl.cmds) {
                    String key = cmd.h + "|" + cmd.s + cmd.d;
                    if (synth.containsKey(key)) continue;
                    synth.put(key, build(cmd, mdl));
                }
            } catch (Exception e) {
                AppLog.log("Демо-машина: модель " + modelFile + " не загрузилась: " + e);
            }
        }
        return synth.get(header + "|" + c);
    }

    static String build(ModelData.Command cmd, ModelData.Model mdl) {
        int bits = 8;
        java.util.List<ModelData.Sig> all = new java.util.ArrayList<>();
        for (ModelData.Command x : mdl.cmds) {
            if (x.h.equals(cmd.h) && x.s.equals(cmd.s) && x.d.equals(cmd.d)) all.addAll(x.sigs);
        }
        for (ModelData.Sig s : all) bits = Math.max(bits, s.bix + s.len);
        int[] buf = new int[(bits + 7) / 8];
        int cell = 0;
        for (ModelData.Sig s : all) {
            long raw;
            if (s.map != null && !s.map.isEmpty()) {
                raw = s.map.containsKey("1") ? 1 : Long.parseLong(s.map.keySet().iterator().next());
            } else {
                double target = target(s, cell);
                if (ModelData.isHvCell(s)) cell++;
                raw = Math.round((target - s.add) * s.div / s.mul);
            }
            long lim = s.len >= 63 ? Long.MAX_VALUE : (1L << s.len) - 2;
            if (raw < 0) raw = 0;
            if (raw > lim) raw = lim;
            put(buf, s, raw);
        }
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "%02X", Integer.parseInt(cmd.s, 16) + 0x40)).append(cmd.d);
        for (int b : buf) sb.append(String.format(Locale.ROOT, "%02X", b));
        return sb.toString();
    }

    private static double target(ModelData.Sig s, int cell) {
        String n = s.name.toLowerCase(Locale.ROOT);
        double km = 123456;
        if (ModelData.isEventOdometer(s)) km = 120000;
        else if (ModelData.isBatteryDisconnect(s)) km = 5200;
        boolean distance = s.unit.equals("kilometers") || s.unit.equals("miles") || s.unit.equals("scalar") && n.contains("odometer");
        if (distance) return s.unit.equals("miles") ? km / 1.609344 : km;
        if (ModelData.isHvCell(s)) {
            double mid = s.min != null && s.max != null ? (s.min + s.max) / 2 : 3.7;
            return mid * (1 + ((cell * 7) % 5 - 2) * 0.002);    // разброс ±0,4 %
        }
        if (s.unit.equals("volts") && (n.contains("hv") || n.contains("traction") || n.contains("high voltage"))) return 210;
        if (n.contains("torque") || n.contains("current") || n.contains("request")) return s.min != null ? Math.max(s.min, 0) : 0;
        switch (s.unit) {
            case "percent": return 82;
            case "celsius": return 45;
            case "fahrenheit": return 113;
            case "volts": return s.max != null && s.max < 20 ? 13.9 : s.min != null && s.max != null ? (s.min + s.max) / 2 : 12.6;
            case "kilopascal": return 240;
            case "psi": return 35;
            case "bars": return 2.4;
            case "rpm": return 820;
            default:
                if (s.min != null && s.max != null) return (s.min + s.max) / 2;
                if (s.max != null) return s.max / 2;
                return 1;
        }
    }

    private static void put(int[] buf, ModelData.Sig s, long raw) {
        if (s.le && s.bix % 8 == 0 && s.len % 8 == 0) {
            for (int i = 0; i < s.len / 8; i++) buf[s.bix / 8 + i] = (int) ((raw >> (8 * i)) & 0xFF);
            return;
        }
        for (int i = 0; i < s.len; i++) {
            int bit = s.bix + i;
            int v = (int) ((raw >> (s.len - 1 - i)) & 1);
            int idx = bit / 8, sh = 7 - bit % 8;
            buf[idx] = (buf[idx] & ~(1 << sh)) | (v << sh);
        }
    }

    @Override
    public void close() {
        AppLog.log("Демо-машина: отключена");
    }

    /** Какие экраны демо-машина покрывает — для подсказки. */
    static List<String> covers() {
        List<String> out = new ArrayList<>();
        out.add("ошибки (P0420, P0171, ожидающие P0300 и код Toyota P1130) и их стирание");
        out.add("живые данные и приборы — обороты и скорость меняются, разгон до 110 за 10 с по кругу");
        out.add("готовность систем, стоп-кадр, тесты датчиков, сведения о машине");
        out.add("все блоки: двигатель, ABS (ошибка C0035), подушки, приборка — и стирание");
        return out;
    }
}
