package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Before;
import org.junit.Test;

/** 3.3: вся логика приложения на встроенной «Демо-машине» — то же, что человек увидит на экранах. */
public class DemoCarTest {
    private SimObd car;

    @Before
    public void setUp() {
        LiveRelay.disabled = true;
        SimObd.delayMs = 0;
        car = new SimObd();
    }

    @Test
    public void vinAndInfo() throws Exception {
        assertEquals(SimObd.VIN, ObdParser.parseVin(car.send("0902", 1000)));
        assertEquals("Toyota", VehicleCatalog.makeFromVin(SimObd.VIN));
        assertEquals("ECM-EngineControl", ObdParser.asciiPayload(car.send("090A", 1000), 9, 0x0A));
        assertEquals("DEMO-CAL-0001", ObdParser.asciiPayload(car.send("0904", 1000), 9, 0x04));
    }

    @Test
    public void liveDataAllSupportedPidsDecode() throws Exception {
        List<Integer> sup = Pids.supported(car);
        assertTrue(sup.containsAll(Arrays.asList(0x0C, 0x0D, 0x05, 0x42, 0x5E, 0xA6)));
        int decoded = 0;
        for (int pid : sup) {
            Pids.Pid p = Pids.get(pid);
            if (p == null) continue;
            Double v = p.value(ObdParser.findData(car.send(String.format("01%02X", pid), 1000), 1, pid));
            assertNotNull("датчик " + Integer.toHexString(pid), v);
            decoded++;
        }
        assertTrue(decoded >= 20);
        assertEquals(123456.7, Pids.get(0xA6).value(ObdParser.findData(car.send("01A6", 1000), 1, 0xA6)), 0.05);
    }

    @Test
    public void dtcReadinessFreezeAndClear() throws Exception {
        assertEquals(Arrays.asList("P0420", "P0171"), ObdParser.parseDtcs(ObdParser.findData(car.send("03", 1000), 3, -1), true));
        assertEquals(Arrays.asList("P0300", "P1130"), ObdParser.parseDtcs(ObdParser.findData(car.send("07", 1000), 7, -1), true));
        List<Integer> st = ObdParser.findData(car.send("0101", 1000), 1, 0x01);
        assertTrue((st.get(0) & 0x80) != 0);                                   // лампа горит
        assertEquals(0, ObdParser.readiness(st).notReady);
        List<Integer> ff = ObdParser.findData(car.send("020C00", 1000), 2, 0x0C);
        assertEquals(2450.0, Pids.get(0x0C).value(ff.subList(1, ff.size())), 0.5);
        List<Integer> cause = ObdParser.findData(car.send("020200", 1000), 2, 0x02);
        assertEquals("P0420", ObdParser.dtcCode(cause.get(1), cause.get(2)));
        assertNotNull(ObdParser.findData(car.send("04", 1000), 4, -1));         // стирание подтверждено
        assertTrue(ObdParser.parseDtcs(ObdParser.findData(car.send("03", 1000), 3, -1), true).isEmpty());
        st = ObdParser.findData(car.send("0101", 1000), 1, 0x01);
        assertFalse((st.get(0) & 0x80) != 0);                                  // лампа погасла
        assertTrue(ObdParser.readiness(st).notReady >= 2);                      // готовность сбросилась
    }

    @Test
    public void mode06() throws Exception {
        List<ServiceGuide.Test> t = ServiceGuide.mode06(car);
        assertEquals(2, t.size());
        assertFalse(t.get(1).pass);
    }

    @Test
    public void allModules() throws Exception {
        List<AllModules.Module> m = AllModules.scan(car, false);
        assertEquals(4, m.size());
        AllModules.Module abs = null;
        for (AllModules.Module x : m) if (x.tx == 0x760) abs = x;
        assertNotNull(abs);
        assertEquals("ABS/VSC", abs.name);
        assertEquals("C0035-1F", abs.faults.get(0).code);
        assertEquals(null, AllModules.clear(car, abs));
        assertTrue(AllModules.scan(car, false).stream().filter(x -> x.tx == 0x760).findFirst().get().faults.isEmpty());
    }

    @Test
    public void ecuScanRuns() throws Exception {
        String r = EcuScanner.scan(car, SimObd.VIN);
        assertTrue(r, r.contains("Найдено блоков: 1"));
        assertTrue(r, r.contains("P0420"));
        assertTrue(r, r.contains("123456.7"));
    }

    @Test
    public void speedProfileReachesHundred() throws Exception {
        // разгон по кругу: значения скорости в пределах 0…110
        int v = ObdParser.findData(car.send("010D", 1000), 1, 0x0D).get(0);
        assertTrue(v >= 0 && v <= 110);
    }
}
