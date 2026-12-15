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
            if (x.state == DieselCheck.INFO && x.text.startsWith("Пробег в блоке двигателя 157512 км, в других блоках/приборке — 157428 км (разница 84 км)")) odoOk = true;
            if (x.state == DieselCheck.WARN && x.text.contains("У цилиндра 3 поправка +2.80") && x.text.contains("от −2 до +2")) inj3 = true;
            if (x.state == DieselCheck.OK && x.text.startsWith("Сажевый фильтр засорён на 40 %")) soot = true;
        }
        assertTrue("пробег блока двигателя", odoOk);
        assertTrue("форсунка 3", inj3);
        assertTrue("засорённость", soot);
        // пробег в блоке сильно расходится с приборкой
        boolean odoWarn = false;
        for (DieselCheck.Finding x : DieselCheck.analyzeFiat(m, 98000)) if (x.text.contains("разница 59512 км")) odoWarn = true;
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

    /** 3.12: замеры — цифры и код ошибки блока, без собственных порогов. */
    @Test
    public void phaseNumbersWithoutOwnThresholds() {
        List<DieselCheck.Sample> l = Arrays.asList(s(780, 30000, 26000), s(840, 30000, 26500), s(760, 30000, 26000), s(850, 30000, 26200), s(790, 30000, 26100));
        List<DieselCheck.Finding> f = DieselCheck.analyzePhase(DieselCheck.IDLE, l);
        assertTrue(f.get(0).text, f.get(0).text.startsWith("Обороты холостого: в среднем 804, от 760 до 850"));
        assertTrue(f.get(1).text, f.get(1).text.contains("команда блока 300 бар, фактически 262 бар (-12.8 %)") && f.get(1).text.contains("P0087"));
        for (DieselCheck.Finding x : f) assertEquals(x.text, DieselCheck.INFO, x.state);
        List<DieselCheck.Sample> d = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            DieselCheck.Sample x = s(2400 + i * 10, Double.NaN, Double.NaN);
            x.speed = 50; x.boostCmd = 200; x.boostAct = 160 + i;
            x.maf = 30; x.map = 180; x.iat = 25;
            d.add(x);
        }
        String all = "";
        for (DieselCheck.Finding x : DieselCheck.analyzePhase(DieselCheck.DRIVE, d)) all += x.text + "\n";
        assertTrue(all, all.contains("наибольшая нехватка до команды блока — 40 кПа (при 2400 об/мин)") && all.contains("P0299"));
        assertTrue(all, all.contains("Расход воздуха в движении: 30.0 г/с, давление во впуске 180 кПа, воздух 25 °C") && all.contains("P0100"));
        assertTrue(DieselCheck.fits(DieselCheck.HIGH, s(2500, 0, 0)));
        assertFalse(DieselCheck.fits(DieselCheck.IDLE, s(2500, 0, 0)));
        assertTrue(DieselCheck.dpfCompare(1.2, 6.0).text.contains("холостой 12 мбар, 2500 об/мин 60 мбар"));
        assertNull(DieselCheck.dpfCompare(Double.NaN, 1));
    }

    /** 3.13.5: турбина по данным блока Fiat — команда/факт геометрии, без своих норм. */
    @Test
    public void fiatTurboNumbers() {
        List<DieselCheck.Sample> d = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            DieselCheck.Sample x = s(2000 + i * 100, Double.NaN, Double.NaN);
            x.speed = 40; x.vgtCmd = 70; x.vgtAct = 70 - i * 5; x.fiatBoost = 90; x.soot = 42;
            d.add(x);
        }
        String all = "";
        for (DieselCheck.Finding x : DieselCheck.analyzePhase(DieselCheck.DRIVE, d)) {
            all += x.text + "\n";
            assertEquals(x.text, DieselCheck.INFO, x.state);
        }
        assertTrue(all, all.contains("геометрия — команда 70 %, фактически 60 %") && all.contains("давление наддува 90 кПа"));
        assertTrue(all, all.contains("Наибольшее расхождение команды и факта — 20 % (при 2400 об/мин)") && all.contains("P0299"));
        assertTrue(DieselCheck.FIAT_TURBO.contains("FIAT_18A0"));
        assertTrue(all, all.contains("засорённость по расчёту блока 42 %"));
        assertTrue(DieselCheck.FIAT_TURBO.contains("FIAT_RAIL") && DieselCheck.FIAT_TURBO.contains("FIAT_DPF_DP"));
        assertEquals(-0.1, DieselCheck.Session.vgt(99.9), 1e-9);
        assertEquals(1.9, DieselCheck.Session.vgt(1.9), 1e-9);
    }
}
