package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 3.13.6: машина на CAN с 29-битными адресами (Doblò 2019, протокол A7) — 11-битные адреса заменяются. */
public class Can29Test {
    @Test
    public void detects29() {
        assertTrue(ObdConnection.is29("A7"));
        assertTrue(ObdConnection.is29("9\r>"));
        assertFalse(ObdConnection.is29("A6"));
        assertFalse(ObdConnection.is29("8"));
        assertFalse(ObdConnection.is29(null));
    }

    @Test
    public void mapsAddresses() {
        assertEquals("ATSH DB33F1", ObdConnection.to29("ATSH7DF"));
        assertEquals("ATSH DB33F1", ObdConnection.to29("ATSH 7DF"));
        assertEquals("ATSH DA10F1", ObdConnection.to29("ATSH 7E0"));
        assertEquals("ATCRA 18DAF110", ObdConnection.to29("ATCRA 7E8"));
        assertEquals("ATFCSH 18DA10F1", ObdConnection.to29("ATFCSH 7E0"));
        assertEquals("ATSH DA18F1", ObdConnection.to29("ATSH 7E1"));
        // уже 29-битные и прочие команды — без изменений
        assertEquals("ATSH DA10F1", ObdConnection.to29("ATSH DA10F1"));
        assertEquals("ATCRA 18DAF110", ObdConnection.to29("ATCRA 18DAF110"));
        assertEquals("010C", ObdConnection.to29("010C"));
        assertEquals("ATCRA", ObdConnection.to29("ATCRA"));
    }

    /** 3.13.6: без VIN машина не считается VAG, если марка в гараже не VAG. */
    @Test
    public void vagOnlyWhenKnown() {
        assertFalse(EcuScanner.vagCar("", "Fiat"));
        assertFalse(EcuScanner.vagCar(null, null));
        assertFalse(EcuScanner.vagCar("", ""));
        assertTrue(EcuScanner.vagCar("", "Volkswagen"));
        assertTrue(EcuScanner.vagCar("WVWZZZ1KZ6W000000", "Fiat"));
        assertFalse(EcuScanner.vagCar("ZFA26300006P08970", "Volkswagen"));
    }

    /** 3.14: VIN из блока двигателя (22 F190), если 09 02 даёт пробелы. */
    @Test
    public void vinFromUds() {
        java.util.List<Integer> r = new java.util.ArrayList<>(java.util.Arrays.asList(0x62, 0xF1, 0x90));
        for (char ch : "ZFA26300006P08970".toCharArray()) r.add((int) ch);
        assertEquals("ZFA26300006P08970", MainActivity.vinFromUds(r));
        assertEquals("", MainActivity.vinFromUds(java.util.Arrays.asList(0x7F, 0x22, 0x31)));
        assertEquals("", MainActivity.vinFromUds(null));
    }
}
