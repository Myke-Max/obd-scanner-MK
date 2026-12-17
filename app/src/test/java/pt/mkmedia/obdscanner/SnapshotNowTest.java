package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/** 3.17.5: разбор снимка условий ошибки (UDS 19 04) с длинами показателей из чтения 22 DID. */
public class SnapshotNowTest {
    private static List<Integer> b(int... v) {
        List<Integer> l = new ArrayList<>();
        for (int x : v) l.add(x);
        return l;
    }

    // 59 04 | P0806-09 | статус 09 | запись 01, показателей 2 | DID 100A: 05 E7 C1 (387009) | DID 200B: 9B 78 (39800)
    private static final List<Integer> SN = b(0x59, 0x04, 0x08, 0x06, 0x09, 0x09, 0x01, 0x02,
            0x10, 0x0A, 0x05, 0xE7, 0xC1, 0x20, 0x0B, 0x9B, 0x78);

    @Test
    public void walksWithLengthsFromCurrentValues() throws Exception {
        List<String[]> r = AllModules.snapshotNow(SN, did -> did == 0x100A ? b(0x05, 0xEA, 0x10) : did == 0x200B ? b(0x9B, 0x90) : null);
        assertEquals(2, r.size());
        assertEquals(Arrays.asList("01", "100A", "05 E7 C1", "05 EA 10", "387009", "387600"), Arrays.asList(r.get(0)));
        assertEquals(Arrays.asList("01", "200B", "9B 78", "9B 90", "39800", "39824"), Arrays.asList(r.get(1)));
    }

    @Test
    public void stopsWhenLengthUnknown() throws Exception {
        List<String[]> r = AllModules.snapshotNow(SN, did -> null);
        assertTrue(r.isEmpty());
        assertTrue(AllModules.snapshotNow(b(0x7F, 0x19, 0x31), did -> b(1)).isEmpty());
    }
}
