package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class ColdStallTest {
    @Test
    public void stallAfterStartFromRealLog() {
        // журнал Doblò 17.12 12:24:59–12:25:06: 0, 0, 213, 715, 0, 33, 998, 899
        double[] rpm = {0, 0, 213, 715, 0, 33, 998, 899};
        List<ColdStart.Sample> l = new ArrayList<>();
        for (int i = 0; i < rpm.length; i++) {
            ColdStart.Sample x = new ColdStart.Sample();
            x.ms = i * 1000L;
            x.rpm = rpm[i];
            l.add(x);
        }
        String s = ColdStart.stalls(l);
        assertTrue(s, s.contains("1 раз") && s.contains("0:04") && s.contains("0:06"));
    }

    @Test
    public void noStallOnNormalStart() {
        double[] rpm = {0, 180, 650, 756, 663, 880, 890};
        List<ColdStart.Sample> l = new ArrayList<>();
        for (int i = 0; i < rpm.length; i++) {
            ColdStart.Sample x = new ColdStart.Sample();
            x.ms = i * 1000L;
            x.rpm = rpm[i];
            l.add(x);
        }
        assertEquals("", ColdStart.stalls(l));
    }
}
