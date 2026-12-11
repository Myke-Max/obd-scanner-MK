package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Before;
import org.junit.Test;

/** 3.5: база моделей OBDb, разбор ответов, проверки «скрутки», узлов и батареи. */
public class ModelDataTest {

    @Before
    public void setUp() {
        LiveRelay.disabled = true;
        SimObd.delayMs = 0;
    }

    @Test
    public void indexAndMatch() {
        assertTrue(ModelData.index().size() >= 40);
        assertEquals("Toyota-Corolla", ModelData.bestMatch("Toyota", "Corolla"));
        assertEquals("Toyota-Corolla-Hybrid", ModelData.bestMatch("Toyota", "Corolla Hybrid"));
        assertEquals("Toyota-C-HR", ModelData.bestMatch("Toyota", "C-HR"));
        assertNull(ModelData.bestMatch("Lada", "Vesta"));
        assertEquals("Toyota Corolla Hybrid", ModelData.titleOf("Toyota-Corolla-Hybrid"));
    }

    @Test
    public void yearFilter() {
        ModelData.Command c = new ModelData.Command();
        c.from = 2018; c.to = 2007;                 // «до 2007 или с 2018»
        assertTrue(c.fits(2005));
        assertFalse(c.fits(2012));
        assertTrue(c.fits(2020));
        c = new ModelData.Command();
        c.from = 2010; c.to = 2015;
        assertTrue(c.fits(2012));
        assertFalse(c.fits(2016));
        c = new ModelData.Command();
        c.years = Arrays.asList(2019, 2021);
        assertTrue(c.fits(2021));
        assertFalse(c.fits(2020));
        assertTrue(c.fits(0));
    }

    private static ModelData.Sig sig(int bix, int len, String unit) {
        ModelData.Sig s = new ModelData.Sig();
        s.bix = bix; s.len = len; s.unit = unit; s.name = "x"; s.path = ""; s.metric = ""; s.id = "x";
        return s;
    }

    @Test
    public void decodeKinds() {
        List<Integer> d = Arrays.asList(0x01, 0xE2, 0x40, 0xFF, 0x80);
        ModelData.Sig s = sig(0, 24, "kilometers");
        assertEquals(123456, ModelData.decode(s, d).num, 0.001);
        assertEquals("123456 км", ModelData.decode(s, d).text);
        ModelData.Sig mi = sig(0, 24, "miles");
        assertEquals(123456 * 1.609344, ModelData.decode(mi, d).num, 0.01);
        ModelData.Sig f = sig(32, 8, "fahrenheit");
        f.add = -40;
        assertEquals((128 - 40 - 32) * 5 / 9.0, ModelData.decode(f, d).num, 0.01);
        ModelData.Sig neg = sig(32, 8, "celsius");
        neg.signed = true;
        assertEquals(-128, ModelData.decode(neg, d).num, 0.001);
        ModelData.Sig le = sig(8, 16, "rpm");
        le.le = true;
        assertEquals(0x40E2, ModelData.decode(le, d).num, 0.001);
        ModelData.Sig ff = sig(24, 8, "percent");
        assertNull(ModelData.decode(ff, d));                    // FF — «нет значения»
        ModelData.Sig on = sig(7, 1, "offon");
        assertEquals("вкл", ModelData.decode(on, d).text);
        ModelData.Sig mp = sig(0, 8, "scalar");
        mp.map = new HashMap<>();
        mp.map.put("1", "Kilometers");
        assertEquals("Kilometers", ModelData.decode(mp, d).text);
        ModelData.Sig big = sig(0, 24, "kilometers");
        big.max = 100000.0;
        assertNull(ModelData.decode(big, d));                   // больше максимума базы
        assertNull(ModelData.decode(sig(32, 16, "volts"), d)); // не хватает байтов
    }

    /** Каждый показатель каждой модели базы разбирается без ошибок на правдоподобном ответе. */
    @Test
    public void everySignalOfEveryModelDecodes() throws Exception {
        int models = 0, sigs = 0, decoded = 0;
        List<String> bad = new ArrayList<>();
        for (Map.Entry<String, List<String[]>> e : ModelData.index().entrySet()) {
            for (String[] m : e.getValue()) {
                ModelData.Model mdl = ModelData.load(m[1]);
                models++;
                for (ModelData.Command c : mdl.cmds) {
                    String resp = SimObd.build(c, mdl);
                    List<Integer> bytes = new ArrayList<>();
                    for (int i = 0; i + 1 < resp.length(); i += 2) bytes.add(Integer.parseInt(resp.substring(i, i + 2), 16));
                    int skip = 1 + c.d.length() / 2;
                    List<Integer> payload = bytes.subList(skip, bytes.size());
                    for (ModelData.Sig s : c.sigs) {
                        sigs++;
                        try {
                            if (ModelData.decode(s, payload) != null) decoded++;
                        } catch (Exception ex) {
                            if (bad.size() < 10) bad.add(m[1] + " " + s.id + ": " + ex);
                        }
                    }
                }
            }
        }
        assertTrue("ошибки разбора: " + bad, bad.isEmpty());
        assertTrue("моделей " + models, models >= 300);
        assertTrue("показателей " + sigs, sigs >= 100000);
        assertTrue("разобрано " + decoded + " из " + sigs, decoded > sigs * 0.95);
    }

    @Test
    public void mileageJudge() {
        Checks.Mileage r = new Checks.Mileage();
        r.current.add(new Odometer.Reading("7E0", "Odometer", "test", 150000, ""));
        r.current.add(new Odometer.Reading("7C0", "Odometer", "test", 150040, ""));
        ModelData.Sig ev = sig(0, 24, "kilometers");
        ev.name = "Odometer reading at last adaptation";
        ev.cmd = new ModelData.Command();
        ev.cmd.h = "713";
        r.events.add(new ModelData.Value(ev, 120000, "120000 км"));
        r.kmSinceClear = 5000;
        Checks.judge(r);
        assertTrue(r.verdict, r.verdict.startsWith("Пробег 150040 км") && r.verdict.contains("разница 40 км") && r.warnings.isEmpty());
        r.events.add(new ModelData.Value(ev, 210000, "210000 км"));   // событие «из будущего» — скрутка
        r.kmSinceClear = 40;                                         // и ошибки только что стёрты
        Checks.judge(r);
        assertTrue(r.verdict, r.verdict.startsWith("⚠"));
        assertEquals(1, r.warnings.size());   // 3.12.4: стирание ошибок — цифрой, без своего порога
        assertTrue(r.verdict, r.verdict.contains("стирали 40 км назад"));
        assertTrue(r.warnings.get(0).contains("713"));
    }

    @Test
    public void demoCarFullChecks() throws Exception {
        SimObd.modelFile = "Toyota-Corolla-Hybrid";
        SimObd car = new SimObd();
        ModelData.Model m = ModelData.load("Toyota-Corolla-Hybrid");
        Checks.Mileage mil = Checks.mileage(car, "Toyota", "Corolla Hybrid", m, 2020);
        assertTrue("пробег в блоках: " + mil.current.size(), mil.current.size() >= 3);
        assertTrue(mil.verdict, mil.verdict.startsWith("Пробег "));
        assertTrue(Checks.hasCondition(m, 2020));
        Map<String, List<ModelData.Value>> cond = Checks.condition(car, m, 2020);
        int n = 0;
        for (List<ModelData.Value> l : cond.values()) n += l.size();
        assertTrue("узлов: " + n, n > 0);
        assertTrue(Checks.hasHv(m, 2020));
        Checks.Hv hv = Checks.hv(car, m, 2020);
        assertFalse(hv.cells.isEmpty());
        assertTrue(Checks.hvVerdict(hv), Checks.hvVerdict(hv).startsWith("Разброс ячеек: ") && !Checks.hvVerdict(hv).contains("✓"));
        Map<String, Integer> secs = ModelData.sections(m, 2020);
        assertFalse(secs.isEmpty());
        String first = secs.keySet().iterator().next();
        List<ModelData.Value> vals = ModelData.read(car, m, 2020, s -> first.equals(s.path), "test");
        assertFalse(vals.isEmpty());
        assertNotNull(Checks.mileageReport(mil));
        SimObd.modelFile = null;
    }

    /** Регрессия по снимкам 07.12: в темы не попадает чужое (рекуперация, контактор, ячейка №12). */
    @Test
    public void topicsDoNotCatchWrongSignals() throws Exception {
        int checked = 0;
        for (Map.Entry<String, List<String[]>> e : ModelData.index().entrySet()) {
            for (String[] m : e.getValue()) {
                for (ModelData.Sig s : ModelData.load(m[1]).signals(0)) {
                    String n = s.name.toLowerCase();
                    if (ModelData.inTopic("dpf", s)) {
                        assertFalse(m[1] + ": " + s.name, n.contains("regenerative") || n.contains("brak"));
                    }
                    if (ModelData.inTopic("bat12", s)) {
                        assertFalse(m[1] + ": " + s.name, n.contains("cell") || n.contains("inverter") || ModelData.isHvCell(s));
                    }
                    if (ModelData.inTopic("oil", s)) {
                        assertFalse(m[1] + ": " + s.name, n.contains("contactor") || n.equals("inspection mode"));
                    }
                    checked++;
                }
            }
        }
        assertTrue(checked > 100000);
        assertEquals("1 показатель", ModelData.plural(1, "показатель", "показателя", "показателей"));
        assertEquals("3 показателя", ModelData.plural(3, "показатель", "показателя", "показателей"));
        assertEquals("11 показателей", ModelData.plural(11, "показатель", "показателя", "показателей"));
        assertEquals("Пробег (единицы приборки)", Odometer.nameRu("Odometer, in the cluster's unit"));
    }
}
