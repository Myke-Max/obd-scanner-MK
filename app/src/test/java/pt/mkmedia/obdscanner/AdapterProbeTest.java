package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

/** 3.7: проверка адаптера — что он умеет и какие функции с ним работают. */
public class AdapterProbeTest {

    @Before
    public void setUp() {
        LiveRelay.disabled = true;
        SimObd.delayMs = 0;
    }

    private static AdapterProbe.Feature feature(AdapterProbe.Info i, String start) {
        for (AdapterProbe.Feature f : AdapterProbe.features(i, true)) if (f.name.startsWith(start)) return f;
        throw new AssertionError("нет функции " + start);
    }

    @Test
    public void stnAdapterCanEverything() throws Exception {
        FakeObd obd = new FakeObd().on("ATI", "ELM327 v1.4b").on("STI", "STN1110 v4.0.1").on("STDI", "OBDLink LX r1.7")
                .on("AT@1", "OBDLink LX");
        obd.carResponding = true;
        AdapterProbe.Info i = AdapterProbe.probe(obd);
        assertTrue(i.isStn());
        assertEquals("OBDLink LX r1.7", i.name());
        assertTrue(i.modules());
        assertNull(AdapterProbe.unsupported(i, AdapterProbe.F_MODULES));
        assertEquals(2, feature(i, "Все блоки").state);
        assertEquals(2, feature(i, "Старые Toyota").state);
        assertTrue(obd.sent.contains("ATSH7DF"));          // заголовок вернули как было
    }

    @Test
    public void cheapCloneWithoutCommands() throws Exception {
        // копия называет себя v2.1, а команд фильтра и длинных ответов нет
        FakeObd obd = new FakeObd().on("ATI", "ELM327 v2.1").on("STI", "?").on("AT@1", "?")
                .on("ATCRA", "?").on("ATFCSH7E0", "?").on("ATFCSD300000", "?").on("ATFCSM0", "?");
        AdapterProbe.Info i = AdapterProbe.probe(obd);
        assertFalse(i.isStn());
        assertEquals("", i.device);
        assertEquals(21, i.elmVersion());
        assertTrue(i.versionMismatch());
        assertFalse(i.modules());
        String why = AdapterProbe.unsupported(i, AdapterProbe.F_MODULES);
        assertNotNull(why);
        assertTrue(why, why.startsWith("Этот адаптер не поддерживает") && why.contains("ATCRA") && why.contains("ATFCSH"));
        assertEquals(0, feature(i, "Все блоки").state);
        assertEquals(0, feature(i, "Пробег в блоках").state);
        assertEquals(2, feature(i, "Ошибки двигателя").state);
        assertEquals(1, feature(i, "Старые Toyota").state);
    }

    @Test
    public void notProbedMeansAllowed() {
        assertNull(AdapterProbe.unsupported(null, AdapterProbe.F_MODULES));
    }

    @Test
    public void demoAdapter() throws Exception {
        AdapterProbe.Info i = AdapterProbe.probe(new SimObd());
        assertEquals("ELM327 v1.5 (демо-машина)", i.version);
        assertFalse(i.isStn());
        assertTrue(i.modules());
        assertTrue(i.msPerRequest >= 0);
    }

    @Test
    public void streamBuffer() throws Exception {
        StreamBuffer b = new StreamBuffer();
        assertEquals(0, b.available());
        b.push("41 00 BE\r>".getBytes("US-ASCII"), 10);
        assertEquals(10, b.available());
        StringBuilder sb = new StringBuilder();
        while (b.available() > 0) sb.append((char) b.read());
        assertEquals("41 00 BE\r>", sb.toString());
        byte[] big = new byte[10000];
        b.push(big, big.length);                           // буфер растёт сам
        assertEquals(10000, b.available());
        b.closeBuffer();
        for (int k = 0; k < 10000; k++) b.read();
        assertEquals(-1, b.read());
    }
}
