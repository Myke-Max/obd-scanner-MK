package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import org.junit.Test;

/** 3.18.0: проверка форсунок — роли показателей, резкий газ, выключение, холодные запуски из журнала. */
public class InjectorCheckTest {
    private static InjectorCheck.Sample s(long ms, double rpm, double cmd, double rail) {
        InjectorCheck.Sample x = new InjectorCheck.Sample();
        x.ms = ms;
        x.rpm = rpm;
        x.railCmd = cmd;
        x.rail = rail;
        return x;
    }

    private static ModelData.Sig sig(String id, String name, String unit) {
        ModelData.Sig g = new ModelData.Sig();
        g.id = id;
        g.name = name;
        g.unit = unit;
        return g;
    }

    @Test
    public void rolesFiatFirstAndModelNames() {
        InjectorCheck.Sample x = new InjectorCheck.Sample();
        InjectorCheck.put(x, sig("FIAT_1000", "Обороты", "rpm"), 850);
        InjectorCheck.put(x, sig("STD_RPM", "Обороты", "rpm"), 860);          // роль уже занята Fiat
        InjectorCheck.put(x, sig("STD_FRP", "Давление в рампе", "kilopascal"), 27000);
        InjectorCheck.put(x, sig("FIAT_INJ4", "Поправка", "milligramsPerStroke"), 1.5);
        InjectorCheck.put(x, sig("OCT_X", "Injection quantity deviation cylinder 3", "unknown"), -0.7);
        InjectorCheck.put(x, sig("OCT_Y", "Fuel rail pressure specified value", "bars"), 300);
        assertEquals(850, x.rpm, 1e-9);
        assertEquals("FIAT_1000", x.roleId.get("rpm"));
        assertEquals(270, x.rail, 1e-9);                                       // кПа → бар
        assertEquals(300, x.railCmd, 1e-9);
        assertEquals(1.5, x.inj[3], 1e-9);
        assertEquals(-0.7, x.inj[2], 1e-9);
        assertEquals(4, x.cylinders());
        assertTrue(InjectorCheck.fastIds(x).contains("FIAT_1000") && InjectorCheck.fastIds(x).contains("STD_FRP"));
        assertTrue(InjectorCheck.related(sig("A", "Injection amount deviation cylinder 1", "unknown")));
        assertFalse(InjectorCheck.related(sig("B", "Fuel rail temperature", "celsius")));
    }

    @Test
    public void snapsFoundWithShortfall() {
        double[][] d = {{850, 270, 270}, {860, 270, 268}, {2200, 900, 700}, {3600, 1200, 1000}, {3900, 1100, 1080}, {1500, 400, 600},
                {870, 280, 300}, {850, 270, 270}, {2500, 1000, 950}, {3800, 1150, 1140}, {900, 300, 320}, {2600, 900, 850}};
        List<InjectorCheck.Sample> l = new ArrayList<>();
        for (int i = 0; i < d.length; i++) l.add(s(i * 300L, d[i][0], d[i][1], d[i][2]));
        double base = InjectorCheck.base(l);
        assertEquals(860, base, 15);
        List<InjectorCheck.Snap> sn = InjectorCheck.snaps(l, base);
        assertEquals(2, sn.size());                                            // третье нажатие не закончилось
        assertEquals(3900, sn.get(0).peakRpm, 1e-9);
        assertEquals((900 - 700) * 100.0 / 900, sn.get(0).shortPct, 1e-6);   // наибольший недобор — на подъёме
        assertEquals(0.9, sn.get(0).riseSec, 1e-9);
        assertEquals(1200, sn.get(0).cmdMax, 1e-9);
    }

    @Test
    public void decayAfterKeyOff() {
        List<InjectorCheck.Sample> l = new ArrayList<>();
        l.add(s(0, 850, 270, 270));
        l.add(s(1000, 860, 270, 280));                                         // последний замер на ходу: p0 = 280
        l.add(s(2000, 0, Double.NaN, 200));
        l.add(s(3000, 0, Double.NaN, 140));
        l.add(s(4000, 0, Double.NaN, 100));
        l.add(s(7000, 0, Double.NaN, 40));
        InjectorCheck.Decay d = InjectorCheck.decay(l);
        assertTrue(d.stopped);
        assertEquals(280, d.p0, 1e-9);
        assertEquals(200, d.p1, 1e-9);
        assertEquals(140, d.p2, 1e-9);
        assertEquals(60, d.p5, 1e-6);                                          // между 100 (3 с) и 40 (6 с)
        assertEquals(2.0, d.halfSec, 1e-9);                                    // 140 = половина 280
        assertEquals(6, d.answeredSec, 1e-9);
        assertTrue(Double.isNaN(d.p10));
        assertFalse(InjectorCheck.decay(l.subList(0, 2)).stopped);
    }

    @Test
    public void coldRunsFromPhoneLog() {
        StringBuilder log = new StringBuilder();
        log.append("17.12 12:24:58.155 Холодный запуск: запись начата\n");
        log.append("17.12 12:24:59.493 Холодный запуск:    0 с | об 0 | ОЖ 16° | топл 14° | рампа 6/6 бар | ТНВД 0% | форсунки +0.00 +0.00 +0.00 +0.00 | 12.1 В\n");
        for (int i = 3; i < 40; i++) {
            log.append(String.format(java.util.Locale.ROOT, "17.12 12:25:%02d.100 Холодный запуск: %4d с | об 890 | ОЖ %d° | топл 14° | рампа 350/346 бар | ТНВД 8%% | "
                    + "форсунки -1.50 +1.20 -0.90 +1.30 | 14.0 В\n", Math.min(59, i), i, 16 + i / 10));
        }
        log.append("17.12 12:37:15.365 Холодный запуск: конец — Остановлено. Замеров 40\n");
        log.append("17.12 12:37:15.400 ХОЛОДНЫЙ ЗАПУСК\n   12 с | об 887 | ОЖ 16° | топл 14° | рампа 396/372 бар | ТНВД 8% | форсунки -0.90 +0.23 -0.42 +1.14 | 14.0 В\n");
        log.append("18.12 07:00:00.000 Холодный запуск: запись начата\n");   // без замеров — не запуск
        Calendar now = Calendar.getInstance();
        now.set(2026, Calendar.DECEMBER, 18, 9, 0, 0);
        List<InjectorCheck.ColdRun> r = InjectorCheck.fromLog(log.toString(), now.getTimeInMillis());
        assertEquals(1, r.size());
        Calendar st = Calendar.getInstance();
        st.setTimeInMillis(r.get(0).start);
        assertEquals(2026, st.get(Calendar.YEAR));
        assertEquals(17, st.get(Calendar.DAY_OF_MONTH));
        assertEquals(12, st.get(Calendar.HOUR_OF_DAY));
        assertEquals(37, r.get(0).n);
        assertEquals(-1.5, r.get(0).first[0], 1e-9);
        assertEquals(1.3, r.get(0).first[3], 1e-9);
        assertEquals(16, r.get(0).cool0, 1e-9);
        // январь: запуск 17.12 — прошлого года
        Calendar jan = Calendar.getInstance();
        jan.set(2027, Calendar.JANUARY, 3, 9, 0, 0);
        Calendar st2 = Calendar.getInstance();
        st2.setTimeInMillis(InjectorCheck.fromLog(log.toString(), jan.getTimeInMillis()).get(0).start);
        assertEquals(2026, st2.get(Calendar.YEAR));
    }
}
