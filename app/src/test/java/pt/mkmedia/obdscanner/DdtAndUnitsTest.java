package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Before;
import org.junit.Test;

/** 3.9: адреса блоков Renault-Nissan-Dacia-Lada (DDT4All) и единицы самопроверок режима 06 (SAE J1979). */
public class DdtAndUnitsTest {

    @Before
    public void setUp() {
        LiveRelay.disabled = true;
        SimObd.delayMs = 0;
    }

    @Test
    public void ddtProjectsLoad() {
        assertTrue(DdtProjects.projects().size() > 150);
        List<DdtProjects.Project> clio = DdtProjects.match("Renault", "Clio");
        assertTrue("Clio: " + clio.size(), clio.size() >= 3);
        for (DdtProjects.Project p : clio) assertTrue(p.name, p.name.contains("Clio"));
        assertFalse(DdtProjects.match("Lada", "Vesta").isEmpty());
        assertFalse(DdtProjects.match("Dacia", "Duster").isEmpty());
        assertTrue(DdtProjects.match("Toyota", "Corolla").isEmpty());
        assertTrue(DdtProjects.ecusFor("Toyota", "Corolla").isEmpty());
        assertFalse(DdtProjects.ecusFor("Renault", "Неизвестная").isEmpty());      // общие адреса Renault
        // ABS у Renault: запрос 740, ответ 760 (не «+8»)
        boolean abs = false;
        for (DdtProjects.Ecu e : DdtProjects.ecusFor("Renault", "Megane")) if (e.tx == 0x740 && e.rx == 0x760) abs = true;
        assertTrue(abs);
    }

    @Test
    public void renaultModuleFoundAtDdtAddress() throws Exception {
        // блок ABS Renault отвечает только на 760 — обычный перебор (740 → 748) его не видит
        // (подделка не различает адрес ответа — проверяем, что адрес 740/760 есть в поиске и блок назван по базе)
        List<AllModules.Module> m = AllModules.scan(new FakeObd().on("740", "3E00", "7E00").on("740", "1902FF", "5902FF" + "403500" + "09"), false, "Renault", "Megane");
        AllModules.Module abs = null;
        for (AllModules.Module x : m) if (x.tx == 0x740 && x.rx == 0x760) abs = x;
        assertTrue("нет блока 740/760", abs != null);
        assertTrue(abs.title(), abs.title().contains("ABS"));
        assertEquals(1, abs.faults.size());
    }

    @Test
    public void refusalReason() throws Exception {
        assertEquals("доступ закрыт (нужен заводской доступ)", EcuScanner.nrcRu(0x33));
        assertEquals("код отказа 5A", EcuScanner.nrcRu(0x5A));
        // блок отвечает, но ошибки читать не даёт: UDS «вне диапазона», KWP «служба не поддерживается»
        List<AllModules.Module> m = AllModules.scan(new FakeObd().on("7B0", "3E00", "7E00").on("7B0", "1902FF", "7F1931")
                .on("7B0", "1800FF00", "7F1811"), false, "", "");
        AllModules.Module x = null;
        for (AllModules.Module k : m) if (k.tx == 0x7B0) x = k;
        assertTrue(x != null && x.refused);
        assertEquals("запрос вне допустимого диапазона", x.refuseWhy);
        assertTrue(AllModules.report(m, "").contains("вне допустимого диапазона"));
    }

    @Test
    public void mode06Units() throws Exception {
        Mode06Units.Uas mv = Mode06Units.get(0x0A);
        assertEquals(366.0, mv.apply(3000), 0.01);                       // 0,122 мВ на единицу
        assertEquals("366.0 мВ", Mode06Units.format(mv, mv.apply(3000)));
        Mode06Units.Uas t = Mode06Units.get(0x16);
        assertEquals(60.0, t.apply(1000), 0.001);                        // 0,1 °C, смещение −40
        Mode06Units.Uas s = Mode06Units.get(0x8C);
        assertEquals(-0.01, s.apply(0xFFFF), 1e-9);                      // со знаком
        assertNull(Mode06Units.get(0x42));
        List<ServiceGuide.Test> tests = ServiceGuide.mode06(new SimObd());
        assertTrue(tests.get(0).detail, tests.get(0).detail.contains("мВ"));
    }
}
