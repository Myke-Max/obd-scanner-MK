package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;

import org.junit.Test;

/** 3.8: подробности стандартных кодов из OBDex — причины, признаки, ремонт, связанные коды. */
public class DtcInfoTest {

    @Test
    public void leanCodeHasEverything() {
        DtcInfo.Info i = DtcInfo.get("P0171");
        assertNotNull(i);
        assertEquals("System Too Lean Bank 1", i.title);
        assertTrue(i.description.length() > 200);
        assertTrue(i.causes.size() >= 3);
        assertEquals(3, i.causes.get(0).likelihood);                 // сначала частые
        for (int k = 1; k < i.causes.size(); k++) assertTrue(i.causes.get(k - 1).likelihood >= i.causes.get(k).likelihood);
        assertFalse(i.symptoms.isEmpty());
        assertTrue(i.mil);
        assertTrue(i.eurMax > i.eurMin);
        assertTrue(i.related.contains("P0174"));
        assertTrue(DtcInfo.text(i).contains("Causes:"));
    }

    @Test
    public void severalAtOnceAndAbsent() {
        DtcInfo.load(Arrays.asList("P0420", "U0100", "C0035", "P1130-00", "B0001"));
        assertNotNull(DtcInfo.cached("P0420"));
        assertNotNull(DtcInfo.cached("U0100"));
        assertNotNull(DtcInfo.cached("C0035-1F"));                    // код с уточнением блока
        assertEquals("Right Front Wheel Speed Sensor Supply", DtcInfo.cached("C0035").title);
        assertNull(DtcInfo.cached("P1130"));                          // коды марок в OBDex нет
        assertTrue(DtcInfo.known("P1130"));                           // и второй раз файл не читается
        assertNull(DtcInfo.get("X1"));
    }

    @Test
    public void standardTitleFromObdex() {
        DtcInfo.get("P2002");
        assertEquals(DtcInfo.cached("P2002").title, DtcDatabase.english("P2002", ""));
        assertEquals("простой", DtcInfo.difficultyRu("easy"));
        assertEquals("часто", DtcInfo.likelihoodRu(3));
    }
}
