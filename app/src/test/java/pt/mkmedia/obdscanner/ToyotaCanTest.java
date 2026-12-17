package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.Test;

public class ToyotaCanTest {
    @Test
    public void parsesMonitorOutput() {
        String raw = "0B4 00 00 00 00 8C 00 00 3E\r610 04 1E 3A 00 00 00 00 00\r0B4 00 00 00 00 8C 00 00 3E\rBUFFER FULL\r"
                + "18 DA F1 10 03 41 0C 10\rSEARCHING...\r";
        Map<String, List<List<Integer>>> m = ToyotaScanner.parseFrames(raw);
        assertEquals(3, m.size());
        assertEquals(2, m.get("0B4").size());
        assertEquals(0x3E, (int) m.get("0B4").get(0).get(7));
        assertTrue(m.containsKey("18DAF110"));
        assertEquals(0x03, (int) m.get("18DAF110").get(0).get(0));
    }
}
