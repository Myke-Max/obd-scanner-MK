package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.Before;
import org.junit.Test;

/** 3.11: показатели дизеля SAE J1979 (сажевый фильтр, выжиг, наддув, EGR, рампа) и выводы по замерам. */
public class DieselCheckTest {

    @Before
    public void setUp() {
        LiveRelay.disabled = true;
        SimObd.delayMs = 0;
        SimObd.modelFile = null;
    }

    private static ModelData.Sig sig(String id) throws Exception {
        for (ModelData.Command c : DieselCheck.model().cmds) for (ModelData.Sig s : c.sigs) if (s.id.equals(id)) return s;
        throw new AssertionError("нет показателя " + id);
    }

    private static List<Integer> bytes(int... b) {
        List<Integer> l = new ArrayList<>();
        for (int x : b) l.add(x & 0xFF);
        return l;
    }

    @Test
    public void decodeBySpec() throws Exception {
        // PID 7A: перепад 1,20 кПа (знаковый), вход 102,00, выход 101,00
        List<Integer> d7a = bytes(0x07, 0x00, 120, 10200 >> 8, 10200, 10100 >> 8, 10100);
        assertEquals(1.20, ModelData.decode(sig("DPF1_DP"), d7a).num, 1e-9);
        assertEquals(102.0, ModelData.decode(sig("DPF1_INP"), d7a).num, 1e-9);
        // отрицательный перепад (знаковое число)
        assertEquals(-0.5, ModelData.decode(sig("DPF1_DP"), bytes(0x01, 0xFF, 0xCE, 0, 0, 0, 0)).num, 1e-9);
        // бит «датчика нет» → значения нет
        assertNull(ModelData.decode(sig("DPF1_OUTP"), bytes(0x01, 0x00, 120, 0, 0, 0x27, 0x74)));
        // PID 8B: выжиг идёт, активный, 46 %, 410 мин, 420 км
        List<Integer> d8b = bytes(0x73, 0x03, 117, 410 >> 8, 410, 420 >> 8, 420);
        assertEquals(1, ModelData.decode(sig("PF_REGEN_STAT"), d8b).num, 0);
        assertEquals("активный (по команде блока)", ModelData.decode(sig("PF_REGEN_TYPE"), d8b).text);
        assertEquals(45.88, ModelData.decode(sig("PF_REGEN_PCT"), d8b).num, 0.01);
        assertEquals(420, ModelData.decode(sig("PF_REGEN_AVGD"), d8b).num, 0);
        // PID 70: команда/факт наддува /32, режим — 2 младших бита последнего байта
        List<Integer> d70 = bytes(0x07, 180 * 32 >> 8, 180 * 32, 176 * 32 >> 8, 176 * 32, 0, 0, 0, 0, 0x02);
        assertEquals(180, ModelData.decode(sig("BP_A_CMD"), d70).num, 1e-9);
        assertEquals(176, ModelData.decode(sig("BP_A_ACT"), d70).num, 1e-9);
        assertEquals("с обратной связью (норма)", ModelData.decode(sig("BP_A"), d70).text);
        // PID 69: отклонение EGR = B*100/128 − 100
        assertEquals(-4.6875, ModelData.decode(sig("EGR_A_ERR"), bytes(0x07, 77, 71, 122, 0, 0, 0)).num, 1e-9);
        // PID 6D: давление в рампе ×10 кПа
        assertEquals(30000, ModelData.decode(sig("FRP_A_CMD"), bytes(0x07, 3000 >> 8, 3000, 0, 0, 80, 0, 0, 0, 0, 0)).num, 1e-9);
    }

    @Test
    public void demoCarRead() throws Exception {
        SimObd car = new SimObd();
        Map<String, ModelData.Value> m = DieselCheck.read(car, true);
        assertTrue("прочитано " + m.keySet(), m.containsKey("DPF1_DP") && m.containsKey("PF_REGEN_PCT") && m.containsKey("RUN_TIME"));
        // заводские показатели Fiat по 29-битному адресу 18DA10F1 (OBDb FIAT-Panda)
        assertEquals(157512.3, m.get("FIAT_ODO").num, 0.01);
        assertEquals(40.0, m.get("FIAT_SOOT_PCT").num, 0.05);
        assertEquals(450, m.get("FIAT_AVG_DIST_REGENS").num, 0);
        assertEquals(-0.20, m.get("FIAT_INJ2").num, 1e-9);
        assertEquals(300, m.get("FIAT_RAIL_CMD").num, 1e-9);
        assertTrue(DieselCheck.isFiatValue(m.get("FIAT_ODO")));
        assertFalse(DieselCheck.isFiatValue(m.get("DPF1_DP")));
        List<DieselCheck.Finding> f = DieselCheck.analyze(m, 157428);
        assertFalse(f.isEmpty());
        boolean regenOk = false, hours = false;
        for (DieselCheck.Finding x : f) {
            if (x.text.startsWith("Выжиг сажи сейчас не идёт")) regenOk = true;
            if (x.text.contains("4200 ч") && x.text.contains("37 км/ч")) hours = true;
        }
        assertTrue(regenOk);
        assertTrue("часы работы и средняя скорость", hours);
        boolean odoOk = false, inj3 = false, soot = false;
        for (DieselCheck.Finding x : f) {
            if (x.state == DieselCheck.OK && x.text.startsWith("Пробег в блоке двигателя 157512 км — совпадает")) odoOk = true;
            if (x.state == DieselCheck.WARN && x.text.contains("У цилиндра 3 поправка +2.80")) inj3 = true;
            if (x.state == DieselCheck.OK && x.text.startsWith("Сажевый фильтр засорён на 40 %")) soot = true;
        }
        assertTrue("пробег блока двигателя", odoOk);
        assertTrue("форсунка 3", inj3);
        assertTrue("засорённость", soot);
        // пробег в блоке сильно расходится с приборкой
        boolean odoWarn = false;
        for (DieselCheck.Finding x : DieselCheck.analyzeFiat(m, 98000)) if (x.state == DieselCheck.WARN && x.text.contains("разница 59512 км")) odoWarn = true;
        assertTrue(odoWarn);
        // без Fiat — заводские не спрашиваем
        assertFalse(DieselCheck.read(new SimObd(), false).containsKey("FIAT_ODO"));
        assertTrue(DieselCheck.isFiat("", "ZFA26300006P08970"));
        assertTrue(DieselCheck.isFiat("FIAT", ""));
        assertFalse(DieselCheck.isFiat("Toyota", "JTDKB20U"));
        assertNotNull(DieselCheck.report(m, f));
    }

    @Test
    public void sessionSamples() throws Exception {
        SimObd car = new SimObd();
        DieselCheck.Session ses = new DieselCheck.Session(car);
        DieselCheck.Sample x = ses.sample(true);
        ses.close();
        assertFalse(Double.isNaN(x.rpm));
        assertFalse(Double.isNaN(x.boostCmd));
        assertFalse(Double.isNaN(x.egrErr));
        assertFalse(Double.isNaN(x.railAct));
        assertFalse(Double.isNaN(x.dpfDp));
    }

    private static DieselCheck.Sample s(double rpm, double railCmd, double railAct) {
        DieselCheck.Sample x = new DieselCheck.Sample();
        x.rpm = rpm;
        x.speed = 0;
        x.railCmd = railCmd;
        x.railAct = railAct;
        return x;
    }

    @Test
    public void idleHuntingAndRail() {
        List<DieselCheck.Sample> l = Arrays.asList(s(780, 30000, 26000), s(840, 30000, 26500), s(760, 30000, 26000), s(850, 30000, 26200), s(790, 30000, 26100));
        List<DieselCheck.Finding> f = DieselCheck.analyzePhase(DieselCheck.IDLE, l, 1.25);
        assertEquals(DieselCheck.WARN, f.get(0).state);              // обороты плавают
        assertTrue(f.get(0).text.contains("Плавают"));
        assertEquals(DieselCheck.WARN, f.get(1).state);              // рампа −13 %
        List<DieselCheck.Sample> ok = Arrays.asList(s(800, 30000, 29800), s(805, 30000, 30100), s(798, 30000, 29900), s(802, 30000, 30000));
        List<DieselCheck.Finding> g = DieselCheck.analyzePhase(DieselCheck.IDLE, ok, 1.25);
        assertEquals(DieselCheck.OK, g.get(0).state);
        assertEquals(DieselCheck.OK, g.get(1).state);
    }

    @Test
    public void airLeakByMaf() {
        // 1,25 л, 2500 об/мин, MAP 100 кПа, 20 °C: расчётный ≈ 1,19 г/л × 1,25 × 20,8 × 0,85 ≈ 26 г/с
        double exp = DieselCheck.expectedMaf(2500, 1.25, 100, 20);
        assertEquals(26.3, exp, 0.5);
        List<DieselCheck.Sample> l = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            DieselCheck.Sample x = s(2500, Double.NaN, Double.NaN);
            x.map = 100; x.iat = 20; x.maf = 15; x.egrCmd = 0;
            l.add(x);
        }
        boolean leak = false;
        for (DieselCheck.Finding f : DieselCheck.analyzePhase(DieselCheck.HIGH, l, 1.25))
            if (f.state == DieselCheck.WARN && f.text.contains("подсос воздуха")) leak = true;
        assertTrue(leak);
        for (DieselCheck.Sample x : l) x.egrCmd = 40;               // EGR открыт — не сравниваем
        for (DieselCheck.Finding f : DieselCheck.analyzePhase(DieselCheck.HIGH, l, 1.25)) assertFalse(f.text.contains("подсос воздуха после"));
    }

    @Test
    public void underBoostWhileDriving() {
        List<DieselCheck.Sample> l = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            DieselCheck.Sample x = s(2400, Double.NaN, Double.NaN);
            x.speed = 50; x.boostCmd = 200; x.boostAct = 160;
            l.add(x);
        }
        boolean warn = false;
        for (DieselCheck.Finding f : DieselCheck.analyzePhase(DieselCheck.DRIVE, l, 1.25))
            if (f.state == DieselCheck.WARN && f.text.contains("утечка во впуске")) warn = true;
        assertTrue(warn);
        assertTrue(DieselCheck.fits(DieselCheck.HIGH, s(2500, 0, 0)));
        assertFalse(DieselCheck.fits(DieselCheck.IDLE, s(2500, 0, 0)));
        assertEquals(DieselCheck.WARN, DieselCheck.dpfCompare(3.0, 2.0).state);
        assertEquals(DieselCheck.INFO, DieselCheck.dpfCompare(1.0, 4.0).state);
    }
}
