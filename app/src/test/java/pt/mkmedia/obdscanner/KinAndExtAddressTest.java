package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Before;
import org.junit.Test;

/** 3.12: 29-битные адреса как в OBDb, данные родственных марок и близнецов, «Все блоки» на 29-битных адресах. */
public class KinAndExtAddressTest {

    @Before
    public void setUp() {
        LiveRelay.disabled = true;
        SimObd.delayMs = 0;
        SimObd.modelFile = null;
    }

    private static int idx(List<String> l, String s) {
        int i = l.indexOf(s);
        assertTrue("нет команды " + s + " в " + l, i >= 0);
        return i;
    }

    @Test
    public void addressLikeObdb() throws Exception {
        FakeObd f = new FakeObd().on("ATDPN", "A6");
        // rax из 2 знаков: ответ pri DA F1 rax
        ModelData.address(f, "DA10", "10", "", "");
        assertTrue(f.sent.contains("ATSP7"));        // 11-битный CAN → тот же CAN с 29-битными адресами
        assertTrue(f.sent.contains("ATCP18"));
        assertTrue(f.sent.contains("ATSHDA10F1"));
        assertTrue(f.sent.contains("ATCRA18DAF110"));
        assertTrue(f.sent.contains("ATFCSH18DA10F1"));
        // rax из 6 знаков, свой приоритет и тестер
        f.sent.clear();
        ModelData.address(f, "FC00", "FE007B", "17", "7B");
        assertTrue(f.sent.toString(), f.sent.contains("ATCP17") && f.sent.contains("ATSHFC007B") && f.sent.contains("ATCRA17FE007B")
                && f.sent.contains("ATFCSH17FC007B"));
        // rax из 6 знаков без приоритета — 18
        f.sent.clear();
        ModelData.address(f, "DA11", "2AF111", "", "");
        assertTrue(f.sent.toString(), f.sent.contains("ATCRA182AF111"));
        // обратно на 11-битный адрес — сначала протокол назад
        f.sent.clear();
        ModelData.address(f, "7E0", "7E8");
        assertTrue(idx(f.sent, "ATSP6") < idx(f.sent, "ATSH7E0"));
    }

    @Test
    public void kinAndTwins() {
        assertEquals("Fiat", ModelData.bestMatch("FIAT", "Doblo", 2019));          // своей модели нет — общие данные марки
        assertTrue(ModelData.originNote("FIAT", "Doblo", 2019, "Fiat").contains("общие данные марки"));
        assertEquals("FIAT-Panda", ModelData.bestMatch("Fiat", "Panda", 2016));
        assertEquals("", ModelData.originNote("Fiat", "Panda", 2016, "FIAT-Panda"));
        assertEquals("Fiat", ModelData.bestMatch("Opel", "Combo", 2015));          // Combo D = Doblò
        assertTrue(ModelData.originNote("Opel", "Combo", 2015, "Fiat").contains("Fiat Doblò"));
        assertEquals("VauxhallOpel", ModelData.bestMatch("Opel", "Combo", 2010)); // Combo C — не Doblò
        assertEquals("Fiat", ModelData.bestMatch("Lancia", "Ypsilon", 2015));      // своей марки нет — родственная
        assertTrue(ModelData.originNote("Lancia", "Ypsilon", 2015, "Fiat").contains("родственной марки"));
        assertEquals("Citroen", ModelData.bestMatch("CITROEN", "Saxo", 2001));     // «Citroën» = «CITROEN»
        assertNull(ModelData.bestMatch("Lada", "Vesta", 2018));
        assertTrue(Odometer.kinMakes("Fiat").contains("Lancia"));
        boolean doblo = false;
        for (Odometer.Cmd c : Odometer.commandsFor("FIAT", "Doblo")) if (c.h.equals("DA10") && c.d.equals("2001")) doblo = true;
        assertTrue("пробег в блоке двигателя Fiat (22 2001) пробуется и у Doblò", doblo);
    }

    @Test
    public void allModulesFinds29bit() throws Exception {
        SimObd car = new SimObd();
        List<AllModules.Module> found = AllModules.scan(car, false, "Fiat", "Doblo");
        AllModules.Module eng = null;
        for (AllModules.Module m : found) if (m.ext && m.tx == 0x10) eng = m;
        assertTrue("блок 18DA10F1 найден: " + found.size(), eng != null);
        assertEquals("18DA10F1", eng.id());
        assertTrue(eng.title(), eng.title().contains("двигатель"));
        assertTrue(AllModules.powertrain(eng));
        assertEquals("P2002-22", eng.faults.get(0).code);
        // 3.13.2: статус ошибки (ISO 14229-1): 08 — подтверждена, лампу не просит; тип неисправности 22; три байта для 19 04/19 06
        assertEquals(0x08, eng.faults.get(0).status);
        assertEquals(0x22, eng.faults.get(0).ftb);
        assertEquals("200222", AllModules.hex3(eng.faults.get(0)));
        assertTrue("доп. данные и снимок прочитаны", eng.faults.get(0).ext && eng.faults.get(0).snap);
        assertEquals("подтверждена (записана в память); лампу не просит", AllModules.statusRu(0x08));
        assertEquals("DEMO-PART-0001", eng.ids.get("номер детали"));
        assertTrue(AllModules.report(found, "Fiat").contains("номер детали DEMO-PART-0001"));
        // не Fiat и 11-битный CAN — 29-битные адреса не ищем
        for (AllModules.Module m : AllModules.scan(new SimObd(), false, "Toyota", "Corolla")) assertFalse(m.ext);
    }

    @org.junit.Test
    public void dtcStatusBits() {
        // как у P0806 владельца в Alfa OBD: Test Failed, Pending, Confirmed, Test Not Completed This Monitoring Cycle, лампа — нет
        String t = AllModules.statusRu(0x01 | 0x04 | 0x08 | 0x40);
        org.junit.Assert.assertTrue(t, t.contains("проверка не пройдена") && t.contains("ожидает подтверждения") && t.contains("подтверждена")
                && t.contains("в этом цикле проверка ещё не завершена") && t.contains("лампу не просит"));
        org.junit.Assert.assertTrue(AllModules.statusRu(0x80).contains("блок просит зажечь лампу"));
        AllModules.Fault c = new AllModules.Fault("C1234-64", "в памяти");
        c.ftb = 0x64;
        assertEquals("523464", AllModules.hex3(c));   // C=01, 1, 234 → 0101 0001 0010 = 52 34
        AllModules.Fault u = new AllModules.Fault("U0100-00", "в памяти");
        u.ftb = 0;
        assertEquals("C10000", AllModules.hex3(u));
    }
}
