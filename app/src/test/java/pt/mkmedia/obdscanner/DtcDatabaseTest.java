package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 3.6: описания кодов — свои по-русски, иначе из открытой базы (Wal33D/dtc-database) с учётом марки. */
public class DtcDatabaseTest {

    @Test
    public void russianWins() {
        assertTrue(DtcDatabase.hasRussian("P0420"));
        assertTrue(DtcDatabase.describe("P0420", "Toyota").startsWith("Катализатор"));
    }

    @Test
    public void standardFromBase() {
        // P0A80 — стандартный код гибридов, своего русского описания нет
        assertFalse(DtcDatabase.hasRussian("P0A80"));
        assertEquals("Replace Hybrid/EV Battery Pack", DtcDatabase.english("P0A80", ""));
        assertTrue(DtcDatabase.describe("P0A80", "").contains("Replace Hybrid/EV Battery Pack"));
        assertEquals("Lost Communication With ECM/PCM A", DtcDatabase.english("U0100", "Opel"));
    }

    @Test
    public void makeCodeOnlyForThatMake() {
        // P1130 у Toyota, Ford и Nissan — разные неисправности
        assertEquals("Air/Fuel Sensor Circuit Range Performance Bank 1 Sensor 1", DtcDatabase.english("P1130", "Toyota"));
        assertEquals("Air/Fuel Ratio Sensor Circuit Range Performance Malfunction Bank 1 Sensor 1", DtcDatabase.english("P1130", "Lexus"));
        assertEquals("Swirl Control Valve Control Solenoid Valve", DtcDatabase.english("P1130", "Nissan"));
        // марка без своего раздела — общее «GENERIC» для кода марки не показываем
        assertNull(DtcDatabase.english("P1130", "Peugeot"));
        assertNull(DtcDatabase.english("P1130", ""));
        assertTrue(DtcDatabase.describe("P1130", "Peugeot").startsWith("Ошибка, специфичная для марки"));
        // родственные марки: Skoda → раздел Volkswagen
        assertEquals(DtcDatabase.english("P1130", "Volkswagen"), DtcDatabase.english("P1130", "Skoda"));
    }

    @Test
    public void vagCodesFromJseobd() {
        // 3.9.2: коды VAG, которых не было в базе Wal33D (jseobd, MIT)
        assertEquals("Cooling system malfunction", DtcDatabase.english("P1296", "Volkswagen"));
        assertEquals("Cooling system malfunction", DtcDatabase.english("P1296", "Skoda"));
        assertNull(DtcDatabase.english("P1296", "Toyota"));
    }

    @Test
    public void standardRules() {
        assertTrue(DtcDatabase.standard("P0420"));
        assertTrue(DtcDatabase.standard("P2002"));
        assertTrue(DtcDatabase.standard("P3400"));
        assertTrue(DtcDatabase.standard("U3000"));
        assertFalse(DtcDatabase.standard("P1130"));
        assertFalse(DtcDatabase.standard("P3000"));
        assertFalse(DtcDatabase.standard("C1241"));
        assertNull(DtcDatabase.english("P3000", ""));   // «Manufacturer Controlled DTC» — не описание
    }

    @Test
    public void baseIsLarge() {
        int n = 0;
        for (String c : new String[]{"P0101", "P0171", "P0300", "P2002", "U0121", "B0001"}) if (DtcDatabase.english(c, "") != null) n++;
        assertEquals(6, n);
        assertNull(DtcDatabase.english("XYZ", ""));
        assertNull(DtcDatabase.english(null, "Toyota"));
    }
}
