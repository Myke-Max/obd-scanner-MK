package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** 3.10: техосмотр, тревоги, записи поездок, напоминания о сервисе, итог отчёта для покупки. */
public class RoadAndServiceTest {

    private static ObdParser.Readiness rd(int b, int c, int d) {
        return ObdParser.readiness(Arrays.asList(0x00, b, c, d));
    }

    @Test
    public void inspectionVerdicts() {
        // бензин: все проверки есть и завершены
        ObdParser.Readiness ok = rd(0x07, 0x65, 0x00);
        Inspection.Result r = Inspection.check(ok, false, new ArrayList<>(), new ArrayList<>(), 2015);
        assertEquals(Inspection.PASS, r.state);
        // лампа горит — не пройдёт
        assertEquals(Inspection.FAIL, Inspection.check(ok, true, Arrays.asList("P0171"), new ArrayList<>(), 2015).state);
        // постоянный код — не пройдёт
        assertEquals(Inspection.FAIL, Inspection.check(ok, false, new ArrayList<>(), Arrays.asList("P0420"), 2015).state);
        // две незавершённые (катализатор и EVAP): для 2015 г. — риск, для 1999 г. — в допуске
        ObdParser.Readiness two = rd(0x07, 0x65, 0x05);
        Inspection.Result r2 = Inspection.check(two, false, new ArrayList<>(), new ArrayList<>(), 2015);
        assertEquals(Inspection.RISK, r2.state);
        assertTrue(r2.howTo.toString(), r2.howTo.toString().contains("Катализатор"));
        assertEquals(Inspection.PASS, Inspection.check(two, false, new ArrayList<>(), new ArrayList<>(), 1999).state);
        // готовность не прочитана
        assertEquals(Inspection.RISK, Inspection.check(null, false, null, null, 2015).state);
    }

    @Test
    public void alarms() {
        Alarms.Settings s = new Alarms.Settings();
        assertTrue(Alarms.check(s, 95, 14.1, 800, false, false).isEmpty());
        assertTrue(Alarms.check(s, 112, 14.1, 800, false, false).get(0).startsWith("Перегрев"));
        assertTrue(Alarms.check(s, 90, 12.3, 800, false, false).get(0).startsWith("Слабая зарядка"));
        assertTrue("заглушен — напряжение не тревога", Alarms.check(s, 90, 12.3, 0, false, false).isEmpty());
        assertEquals(1, Alarms.check(s, 90, 14, 800, true, false).size());
        assertTrue("лампа горела с начала — не тревога", Alarms.check(s, 90, 14, 800, true, true).isEmpty());
        s.on = false;
        assertTrue(Alarms.check(s, 130, 11, 800, true, false).isEmpty());
    }

    @Test
    public void tripWriteRead() throws Exception {
        File dir = Files.createTempDirectory("trips").toFile();
        List<Integer> pids = Arrays.asList(0x0C, 0x05);
        File f;
        try (TripLog.Recorder r = new TripLog.Recorder(dir, "Toyota Corolla", pids)) {
            f = r.file;
            for (int i = 0; i < 5; i++) {
                Map<Integer, Double> v = new HashMap<>();
                v.put(0x0C, 800.0 + i * 100);
                if (i != 2) v.put(0x05, 80.0 + i);
                r.row(v);
            }
        }
        TripLog.Trip t = TripLog.read(f);
        assertEquals("Toyota Corolla", t.car);
        assertEquals(2, t.names.size());
        assertEquals(5, t.rows.size());
        double[] st = t.stats(0);
        assertEquals(800, st[0], 0.01);
        assertEquals(1200, st[2], 0.01);
        assertTrue(Double.isNaN(t.column(1)[2]));
        assertEquals(4, (int) Math.round(t.stats(1)[2] - 80));
        assertEquals(1, TripLog.list(dir).size());
    }

    @Test
    public void chainOn13Multijet() {
        Garage.Car doblo = new Garage.Car();
        doblo.make = "Fiat";
        doblo.fuel = "Дизель";
        doblo.engineL = 1.3;
        assertTrue(ServicePlan.defaults(doblo).stream().anyMatch(i -> i.key.equals("chain") && i.everyKm == 0 && i.everyMonths == 0));
        assertTrue(ServicePlan.defaults(doblo).stream().noneMatch(i -> i.key.equals("belt")));
        doblo.make = "Opel";   // Combo D / Corsa 1.3 CDTI — тот же мотор
        assertTrue(ServicePlan.defaults(doblo).stream().anyMatch(i -> i.key.equals("chain")));
        doblo.engineL = 1.6;   // 1.6 MultiJet — ремень
        assertTrue(ServicePlan.defaults(doblo).stream().anyMatch(i -> i.key.equals("belt")));
        doblo.engineL = 0;     // объём не указан — не знаем
        assertTrue(ServicePlan.defaults(doblo).stream().anyMatch(i -> i.key.equals("belt")));
        doblo.engineL = 1.3;
        doblo.make = "Volkswagen";
        assertTrue(ServicePlan.defaults(doblo).stream().anyMatch(i -> i.key.equals("belt")));
    }

    @Test
    public void fiatDobloPlan() {
        Garage.Car d = new Garage.Car();
        d.make = "Fiat"; d.model = "Doblò"; d.fuel = "Дизель"; d.year = 2019; d.engineL = 1.3;
        java.util.List<ServicePlan.Item> l = ServicePlan.defaults(d);
        assertTrue(l.stream().anyMatch(i -> i.key.equals("oil") && i.everyKm == 0 && i.everyMonths == 24));
        assertTrue(l.stream().anyMatch(i -> i.key.equals("air") && i.everyKm == 35000));
        assertTrue(l.stream().anyMatch(i -> i.key.equals("fuel") && i.everyKm == 70000));
        assertTrue(l.stream().anyMatch(i -> i.key.equals("chain")));
        assertTrue(l.stream().noneMatch(i -> i.key.equals("belt")));
        d.engineL = 1.6;
        assertTrue(ServicePlan.defaults(d).stream().anyMatch(i -> i.key.equals("belt") && i.everyKm == 140000 && i.everyMonths == 60));
        d.year = 2024;   // Doblò 2022+ — другая машина (не 263)
        assertTrue(ServicePlan.defaults(d).stream().noneMatch(i -> i.everyKm > 0));
    }

    @Test
    public void serviceItems() {
        long now = System.currentTimeMillis();
        ServicePlan.Item oil = new ServicePlan.Item("oil", "Масло", 15000, 12);
        assertEquals(-1, oil.state(100000, now));
        oil.lastKm = 90000;
        oil.lastTime = now - 30 * ServicePlan.DAY;
        assertEquals(2, oil.state(100000, now));
        assertTrue(oil.status(100000, now), oil.status(100000, now).contains("через 5 000 км"));
        assertEquals(1, oil.state(104500, now));
        assertEquals(0, oil.state(106000, now));
        assertTrue(oil.status(106000, now).contains("просрочено на 1 000 км"));
        oil.lastTime = now - 400 * ServicePlan.DAY;   // по времени просрочено
        assertEquals(0, oil.state(95000, now));
        assertTrue(ServicePlan.defaults("Дизель").stream().noneMatch(i -> i.key.equals("plugs")));
        assertTrue(ServicePlan.defaults("Электро").stream().noneMatch(i -> i.key.equals("oil")));
        assertTrue(ServicePlan.defaults("Бензин").stream().allMatch(i -> i.everyKm == 0 && i.everyMonths == 0));   // 3.12.4: своих сроков нет
        Garage.Car fiat = new Garage.Car();
        fiat.make = "Fiat"; fiat.model = "Doblò"; fiat.fuel = "Бензин"; fiat.year = 2015;
        ServicePlan.Plan p = new ServicePlan.Plan();
        p.nowKm = 100000;
        p.items.addAll(ServicePlan.defaults(fiat));
        assertNull(p.nearest(now));
        p.items.get(1).lastKm = 45000;   // воздушный фильтр (Fiat: 60 000 км): осталось 5000 км
        p.items.get(0).lastKm = 71000;   // масло (Fiat: 30 000 км): осталось 1000 км
        assertEquals("oil", p.nearest(now).key);
    }

    @Test
    public void buyerSummary() {
        BuyerReport.Input in = new BuyerReport.Input();
        List<BuyerReport.Line> l = BuyerReport.summary(in);
        for (BuyerReport.Line x : l) assertEquals(x.title, BuyerReport.NONE, x.state);
        assertTrue(BuyerReport.verdict(l).startsWith("✓"));
        in.stored = Arrays.asList("P0171");
        in.pending = new ArrayList<>();
        in.permanent = new ArrayList<>();
        in.readiness = rd(0x07, 0x65, 0x00);
        in.year = 2015;
        in.battery = "покой 12.6 В";
        in.batteryState = BuyerReport.OK;
        l = BuyerReport.summary(in);
        assertEquals(BuyerReport.WARN, l.get(0).state);
        assertTrue(l.get(0).text.contains("P0171"));
        assertTrue(BuyerReport.verdict(l).startsWith("⚠"));
        in.mil = true;
        l = BuyerReport.summary(in);
        assertEquals(BuyerReport.BAD, l.get(0).state);
        assertTrue(BuyerReport.verdict(l).startsWith("✗"));
        assertNotNull(BuyerReport.text(l));
    }

    @Test
    public void progressShowsOverallStage() {
        String[] got = new String[1];
        Progress.listener = t -> got[0] = t;
        try {
            Progress.outer = "Проход 4 из 4: чтение найденных блоков — блок 2 из 3 (адрес C1)";
            Progress.set("запросы 22", 512, 512);
            assertTrue(got[0], got[0].startsWith("Проход 4 из 4: чтение найденных блоков — блок 2 из 3") && got[0].contains("запросы 22 (512 из 512)"));
            Progress.outer = null;
            Progress.set("x", 1, 1);
            assertTrue(got[0], got[0].startsWith("█"));
        } finally {
            Progress.listener = null;
            Progress.outer = null;
        }
    }

    @Test
    public void etaAndFlagBytes() {
        assertEquals("", Progress.eta(1000, 2, 100));
        assertEquals("ещё ≈ 3 мин", Progress.eta(60000, 100, 300));
        assertEquals("ещё ≈ 30 с", Progress.eta(10000, 10, 30));
        assertTrue(ToyotaScanner.flagLike(Arrays.asList(0x20, 0x00, 0x00), 0, 3));
        assertTrue(ToyotaScanner.flagLike(Arrays.asList(0x40, 0x40, 0x40), 0, 3));
        assertTrue(!ToyotaScanner.flagLike(Arrays.asList(0x03, 0xF7, 0xA7), 0, 3));   // 259 999 км — похоже на счётчик
    }

    @Test
    public void nonEngineModuleCodes() {
        AllModules.Module bcm = new AllModules.Module(0x70E, 0x778);
        bcm.name = "Центральная электроника";
        AllModules.Module eng = new AllModules.Module(0x7E0, 0x7E8);
        assertTrue(!AllModules.applies(bcm, "P001A-07"));
        assertTrue(AllModules.faultText(bcm, "P001A-07", "Skoda").contains("не подходит"));
        assertTrue(AllModules.applies(eng, "P0014-5C"));
        assertTrue(AllModules.applies(bcm, "B1095-F0"));
    }
}
