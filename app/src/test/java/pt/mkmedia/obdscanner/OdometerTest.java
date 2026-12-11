package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Before;
import org.junit.Test;

/** 3.4: пробег из нескольких блоков — стандарт, VAG и база OBDb (ответы — как в примерах OBDb/OVMS). */
public class OdometerTest {

    @Before
    public void setUp() {
        LiveRelay.disabled = true;
        SimObd.delayMs = 0;
    }

    private static double find(List<Odometer.Reading> list, String module) {
        for (Odometer.Reading r : list) if (r.module.equals(module)) return r.km;
        return Double.NaN;
    }

    @Test
    public void databaseLoadsAndHasMakes() {
        assertFalse(Odometer.commandsFor("Ford", "Focus").isEmpty());
        assertFalse(Odometer.commandsFor("Toyota", "Corolla").isEmpty());
        assertFalse(Odometer.commandsFor("Kia", "Ceed").isEmpty());          // через близнеца Hyundai
        assertTrue(Odometer.commandsFor("Lada", "Vesta").isEmpty());
    }

    @Test
    public void fordThreeModules() throws Exception {
        // OBDb Ford: 22 DD01 — двигатель 7E0, ABS 760, приборка 726; пример ответа 00C36A = 50 026 км
        FakeObd obd = new FakeObd()
                .on("7E0", "22DD01", "62DD0100C36A")
                .on("760", "22DD01", "62DD0100C36A")
                .on("726", "22DD01", "62DD0100C3A0");
        List<Odometer.Reading> r = Odometer.readAll(obd, "Ford", "Focus");
        assertEquals(50026, find(r, "7E0"), 0.5);
        assertEquals(50026, find(r, "760"), 0.5);
        assertEquals(50080, find(r, "726"), 0.5);
        assertTrue(Odometer.verdict(r), Odometer.verdict(r).contains("разница 54 км") && !Odometer.verdict(r).startsWith("⚠"));
    }

    @Test
    public void toyotaClusterUnitMiles() throws Exception {
        // OBDb Toyota: 747 22 0103 — байт единиц (02 = мили), затем 24 бита
        FakeObd obd = new FakeObd().on("747", "220103", "62010302" + "00C36A");
        List<Odometer.Reading> r = Odometer.readAll(obd, "Toyota", "Corolla");
        assertEquals(50026 * 1.609344, find(r, "747"), 1);
        boolean note = false;
        for (Odometer.Reading x : r) if (x.module.equals("747") && x.unitNote.contains("50026 миль")) note = true;
        assertTrue(note);
    }

    @Test
    public void hyundaiCluster() throws Exception {
        // OBDb/OVMS Hyundai: 7C6 22 B002, пробег — 24 бита с 6-го байта после DID
        FakeObd obd = new FakeObd().on("7C6", "22B002", "62B002" + "000000000000" + "01E240" + "000000");
        List<Odometer.Reading> r = Odometer.readAll(obd, "Hyundai", "Kona Electric");
        assertEquals(123456, find(r, "7C6"), 0.5);
    }

    @Test
    public void standardAndMismatch() throws Exception {
        FakeObd obd = new FakeObd()
                .on("7E0", "01A6", "41A6002937B2")                // 270 123,4 км по стандарту
                .on("714", "222203", "622203" + "030D40");         // VAG приборка: 200 000 км
        List<Odometer.Reading> r = Odometer.readAll(obd, "Volkswagen", "Golf");
        assertEquals(270123.4, find(r, "7E0"), 0.05);
        assertEquals(200000, find(r, "714"), 0.5);
        assertTrue(Odometer.verdict(r), Odometer.verdict(r).contains("от 200000 до 270123"));
    }

    @Test
    public void nothingKnown() throws Exception {
        List<Odometer.Reading> r = Odometer.readAll(new FakeObd(), "", "");
        assertTrue(r.isEmpty());
        assertTrue(Odometer.verdict(r).startsWith("Ни один блок"));
    }

    @Test
    public void demoCarSeveralModulesAgree() throws Exception {
        List<Odometer.Reading> r = Odometer.readAll(new SimObd(), "Toyota", "Auris");
        assertTrue("мест: " + r.size(), r.size() >= 4);
        assertTrue(Odometer.verdict(r), !Odometer.verdict(r).startsWith("⚠"));
    }
}
