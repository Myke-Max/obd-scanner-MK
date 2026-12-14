package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Before;
import org.junit.Test;

/** 3.13: запись холодного запуска (Fiat 1.3 MultiJet) — чтение по кругу и итог без своих норм. */
public class ColdStartTest {

    @Before
    public void setUp() {
        LiveRelay.disabled = true;
        SimObd.delayMs = 0;
        SimObd.modelFile = null;
    }

    @Test
    public void demoCarSample() throws Exception {
        ColdStart.Sample x = ColdStart.read(new SimObd(), 4000);
        assertFalse(x.empty());
        assertEquals(850, x.rpm, 0.01);
        assertEquals(8, x.cool, 0.01);
        assertEquals(8, x.fuel, 0.01);
        assertEquals(300, x.railCmd, 0.01);
        assertEquals(295, x.rail, 0.01);
        assertEquals(35, x.mprop, 0.01);
        assertEquals(14.0, x.volt, 0.01);
        assertEquals(0.30, x.inj[0], 1e-9);
        assertEquals(-0.20, x.inj[1], 1e-9);
        assertEquals(2.80, x.inj[2], 1e-9);
        assertEquals(0.10, x.inj[3], 1e-9);
        assertFalse(ColdStart.warm(x));
        String ln = ColdStart.line(x);
        assertTrue(ln, ln.contains("об 850") && ln.contains("ОЖ 8°") && ln.contains("рампа 300/295") && ln.contains("+2.80"));
    }

    private static ColdStart.Sample s(long sec, double rpm, double cool, double c3) {
        ColdStart.Sample x = new ColdStart.Sample();
        x.ms = sec * 1000;
        x.rpm = rpm;
        x.cool = cool;
        x.railCmd = 300;
        x.rail = 290;
        x.inj[0] = 0.1;
        x.inj[1] = -0.1;
        x.inj[2] = c3;
        x.inj[3] = 0.0;
        return x;
    }

    @Test
    public void summaryColdVsWarm() {
        List<ColdStart.Sample> l = new ArrayList<>();
        l.add(s(0, 0, 10, Double.NaN));                     // мотор ещё не заведён — в итог не идёт
        for (int t = 2; t <= 60; t += 2) l.add(s(t, t % 4 == 0 ? 1300 : 900, 12, 1.5));   // плавают на холодную
        for (int t = 64; t <= 400; t += 2) l.add(s(t, 820, 30 + (t - 64) * 0.2, 0.5));     // ровно на тёплом, до ~97 °C
        List<DieselCheck.Finding> f = ColdStart.summary(l);
        String all = "";
        for (DieselCheck.Finding x : f) all += x.text + "\n";
        assertTrue(all, all.contains("Первая минута после запуска") && all.contains("от 900 до 1300"));
        assertTrue(all, all.contains("Последняя минута записи") && all.contains("от 820 до 820"));
        assertTrue(all, all.contains("сильнее остальных отличается цилиндр 3") && all.contains("сильнее всех меняется от холодного к тёплому — цилиндр 3"));
        assertTrue(all, all.contains("-3.3 %") || all.contains("−3.3") || all.contains("-3,3"));   // рампа 290 против 300
        // на прогретом — норма с источником (как на экране «Дизель»): цилиндр 3 +0.50 — в норме
        boolean warmOk = false;
        for (DieselCheck.Finding x : f) if (x.state == DieselCheck.OK && x.text.contains("цилиндр 3: +0.50") && x.text.contains("от −2 до +2")) warmOk = true;
        assertTrue(all, warmOk);
    }

    @Test
    public void notWarmNoNorm() {
        List<ColdStart.Sample> l = new ArrayList<>();
        for (int t = 0; t <= 100; t += 2) l.add(s(t, 900, 20, 3.0));
        String all = "";
        for (DieselCheck.Finding x : ColdStart.summary(l)) {
            all += x.text + "\n";
            assertFalse("на холодном без оценки по норме: " + x.text, x.state == DieselCheck.WARN);
        }
        assertTrue(all, all.contains("до 90 °C запись не дошла"));
    }

    @Test
    public void tooFewSamples() {
        List<ColdStart.Sample> l = new ArrayList<>();
        l.add(s(0, 0, 10, 0));
        assertTrue(ColdStart.summary(l).get(0).text.startsWith("Мотор работал меньше трёх замеров"));
        assertTrue(ColdStart.table(l).contains("об 0"));
    }
}
