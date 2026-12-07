package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * 3.2.1: автотесты всех функций диагностики на поддельном адаптере (ответы — по стандарту SAE J1979 / ISO 14229,
 * и как отвечал Auris 2008 по K-line). Запускаются при каждой сборке на GitHub (gradle testDebugUnitTest).
 */
public class DiagnosticsTest {

    // ---------------- датчики (режим 01) ----------------

    @Test
    public void supportedPidsFromMasks() throws Exception {
        FakeObd obd = new FakeObd()
                .on("0100", "4100BE1FA813")      // 01,03-07,0C-11,13,15,1C,1F,20 (есть следующая маска)
                .on("0120", "412080000000");     // 21; последний бит 0 — масок дальше нет
        List<Integer> s = Pids.supported(obd);
        assertTrue(s.contains(0x0C));
        assertTrue(s.contains(0x05));
        assertTrue(s.contains(0x21));
        assertFalse(s.contains(0x0B));
        assertFalse(obd.sent.contains("0140"));
    }

    @Test
    public void pidFormulas() {
        assertEquals(1726.0, Pids.get(0x0C).value(ObdParser.findData("410C1AF8", 1, 0x0C)), 0.01);   // обороты
        assertEquals(83.0, Pids.get(0x05).value(ObdParser.findData("41057B", 1, 0x05)), 0.01);        // ОЖ
        assertEquals(12.316, Pids.get(0x42).value(ObdParser.findData("4142301C", 1, 0x42)), 0.001);   // напряжение
        assertEquals(50.0, Pids.get(0x0D).value(ObdParser.findData("410D32", 1, 0x0D)), 0.01);        // скорость
        assertEquals(270123.4, Pids.get(0xA6).value(ObdParser.findData("41A6002937B2", 1, 0xA6)), 0.05); // одометр
        assertEquals(-3.1, Pids.get(0x06).value(ObdParser.findData("41067C", 1, 0x06)), 0.05);        // коррекция
        assertEquals("1726 об/мин", Pids.get(0x0C).format(1726));
        assertNull(Pids.get(0x0C).value(ObdParser.findData("NO DATA", 1, 0x0C)));
    }

    // ---------------- готовность систем ----------------

    @Test
    public void readinessPetrol() {
        // A=81 (лампа, 1 ошибка), B=07 (постоянные есть и готовы), C=65 (катализатор, EVAP, лямбды, подогрев), D=04 (EVAP не готов)
        ObdParser.Readiness r = ObdParser.readiness(ObdParser.findData("410181076504", 1, 0x01));
        assertNotNull(r);
        assertEquals(7, r.supported);
        assertEquals(1, r.notReady);
        assertTrue(r.lines.contains("Улавливание паров топлива (EVAP): НЕ ГОТОВ"));
        assertTrue(r.lines.contains("Катализатор: готов"));
    }

    @Test
    public void readinessDiesel() {
        // B=0F: бит 3 — дизель; C=4B: NMHC, NOx, наддув, DPF; D=08: наддув не готов
        ObdParser.Readiness r = ObdParser.readiness(ObdParser.findData("4101000F4B08", 1, 0x01));
        assertNotNull(r);
        assertEquals(7, r.supported);
        assertEquals(1, r.notReady);
        assertTrue(r.lines.contains("Давление наддува: НЕ ГОТОВ"));
        assertTrue(r.lines.contains("Сажевый фильтр (DPF): готов"));
    }

    // ---------------- ошибки ----------------

    @Test
    public void dtcCanAndKline() {
        List<String> can = ObdParser.parseDtcs(ObdParser.findData("430201330420", 3, -1), true);
        assertEquals(Arrays.asList("P0133", "P0420"), can);
        List<String> kl = ObdParser.parseDtcs(ObdParser.findData("43013304200000", 3, -1), false);
        assertEquals(Arrays.asList("P0133", "P0420"), kl);
        assertEquals("C0035", ObdParser.dtcCode(0x40, 0x35));
        assertEquals("B1000", ObdParser.dtcCode(0x90, 0x00));
        assertEquals("U0100", ObdParser.dtcCode(0xC1, 0x00));
    }

    @Test
    public void dtcDescriptionsAndSeverity() {
        assertTrue(DtcDatabase.describe("P0420").toLowerCase().contains("катализатор"));
        assertEquals(2, DtcDatabase.severity("P0301"));
        assertEquals(0, DtcDatabase.severity("P0455"));
        assertTrue(DtcDatabase.describe("P1234").startsWith("Ошибка, специфичная для марки"));
    }

    @Test
    public void freezeFrameParse() {
        // 02 0C 00 → 42 0C 00 1A F8: кадр 00, обороты 1726
        List<Integer> r = ObdParser.findData("420C001AF8", 2, 0x0C);
        assertEquals(0, (int) r.get(0));
        assertEquals(1726.0, Pids.get(0x0C).value(r.subList(1, r.size())), 0.01);
    }

    // ---------------- тесты датчиков (режим 06) ----------------

    @Test
    public void mode06PassAndFail() throws Exception {
        FakeObd obd = new FakeObd()
                .on("0600", "4600C0000000")                     // MID 01 и 02
                .on("0601", "4601010A0BB803E80FA0")             // 3000 в пределах 1000…4000
                .on("0602", "4602010A0FA003E80BB8");            // 4000 больше 3000 — не пройден
        List<ServiceGuide.Test> t = ServiceGuide.mode06(obd);
        assertEquals(2, t.size());
        assertTrue(t.get(0).pass);
        assertFalse(t.get(1).pass);
        assertTrue(t.get(0).name.startsWith("Лямбда-зонд б1 д1"));
    }

    // ---------------- ответы из нескольких строк ----------------

    @Test
    public void udsMultiFrame() throws Exception {
        FakeObd obd = new FakeObd().on("22F190", "014\r0:62F1904A5444\r1:4B423230553739\r2:33313233343536");
        List<Integer> r = EcuScanner.udsRequest(obd, "22F190", 1000);
        assertEquals(20, r.size());
        assertEquals(0x62, (int) r.get(0));
        assertEquals(0xF1, (int) r.get(1));
    }

    // ---------------- все блоки (CAN) ----------------

    @Test
    public void allModulesReadAndClear() throws Exception {
        FakeObd obd = new FakeObd()
                .on("7E0", "3E00", "7E00").on("760", "3E00", "7E00")
                .on("760", "22F197", "62F197414253")                 // «ABS»
                .on("760", "1902FF", "5902FF40351F09")                // C0035-1F, активна
                .on("7E0", "1902FF", "7F1911")                        // UDS не знает —
                .on("7E0", "1800FF00", "5801013320")                  // — KWP: P0133
                .on("760", "14FFFFFF", "54").on("7E0", "14FF00", "54");
        List<AllModules.Module> m = AllModules.scan(obd, false);
        assertEquals(2, m.size());
        AllModules.Module abs = m.get(0).tx == 0x760 ? m.get(0) : m.get(1);
        AllModules.Module eng = m.get(0).tx == 0x7E0 ? m.get(0) : m.get(1);
        assertEquals("ABS", abs.name);
        assertEquals("C0035-1F", abs.faults.get(0).code);
        assertEquals("активна", abs.faults.get(0).state);
        assertTrue(eng.kwp);
        assertEquals("P0133", eng.faults.get(0).code);
        assertNull(AllModules.clear(obd, abs));
        assertNull(AllModules.clear(obd, eng));
        assertTrue(AllModules.report(m, "").contains("ошибок: 2"));
    }

    @Test
    public void allModulesClearRefused() throws Exception {
        FakeObd obd = new FakeObd().on("760", "14FFFFFF", "7F1422");   // условия не те, и в расширенном сеансе тоже
        AllModules.Module mod = new AllModules.Module(0x760, 0x768);
        String why = AllModules.clear(obd, mod);
        assertNotNull(why);
        assertTrue(obd.sent.contains("1003"));                           // пробовал расширенный сеанс
    }

    // ---------------- K-line, поиск пробега Toyota ----------------

    @Test
    public void klineScanFindsMileage() {
        FakeObd obd = new FakeObd()
                .on("ATDPN", "A3")
                .on("686AF0", "0100", "4100BE1FA813")
                .on("8110F1", "ATFI", "BUS INIT: ...OK")                         // двигатель (проход 2)
                .on("8160F0", "STIFI35,15,8160F08152", "C1EF8F")              // приборка на 9600 (проход 4)
                .on("8110F1", "2101", "610100041F2B00")                       // 270123 км = 04 1F 2B
                .on("8160F0", "2101", "610100041F2B00");
        String r = ToyotaScanner.scanKline(obd);
        assertTrue(r, r.contains("отвечают 10"));
        assertTrue(r, r.contains("отвечают 60"));
        assertTrue(r, r.contains("ПОХОЖЕ НА ПРОБЕГ"));
        assertTrue(r, r.contains("270123 км"));
        assertTrue(obd.sent.contains("STPBR9600"));
    }

    // ---------------- машины ----------------

    @Test
    public void vinDecode() {
        assertEquals("Volkswagen", VehicleCatalog.makeFromVin("WVWZZZ1KZ6W000001"));
        assertEquals(2006, VehicleCatalog.yearFromVin("WVWZZZ1KZ6W000001"));
        assertEquals("Toyota", VehicleCatalog.makeFromVin("JTDKB20U793123456"));
        assertEquals(2009, VehicleCatalog.yearFromVin("JTDKB20U793123456"));
        assertEquals("Lexus", VehicleCatalog.makeFromVin("JTHBA30G165123456"));
        assertFalse(VehicleCatalog.validVin("00000000000000000"));
        assertFalse(VehicleCatalog.validVin("WVWZZZ1KZ6W00000O"));
        assertTrue(VehicleCatalog.validVin("WVWZZZ1KZ6W000001"));
    }

    @Test
    public void supportInfo() {
        List<String> t = VehicleCatalog.support("Toyota", 2008, "Дизель");
        assertTrue(t.get(0).startsWith("✓ Ошибки двигателя"));
        assertTrue(String.join("\n", t).contains("Поиск ошибок во всех блоках"));
        assertTrue(VehicleCatalog.support("Ford", 1994, "Бензин").get(0).startsWith("?"));
        assertTrue(VehicleCatalog.support("Tesla", 2020, "Электро").get(0).startsWith("?"));
    }

    @Test
    public void serviceGuideForEveryMake() {
        for (String make : VehicleCatalog.MODELS.keySet()) {
            String g = ServiceGuide.serviceReset(make);
            assertTrue(make, g != null && g.length() > 40);
        }
    }
}
