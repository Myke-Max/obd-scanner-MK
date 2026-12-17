package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DpfMonitorTest {
    private static DpfMonitor.Sample s(long ms, double tIn, double done, double interrupted) {
        DpfMonitor.Sample x = new DpfMonitor.Sample();
        x.ms = ms;
        x.tIn = tIn;
        x.done = done;
        x.interrupted = interrupted;
        return x;
    }

    @Test
    public void startAndFinishByCounter() {
        DpfMonitor.Tracker t = new DpfMonitor.Tracker();
        assertEquals(DpfMonitor.Event.NONE, t.feed(s(0, 250, 811, 5)));
        assertEquals(DpfMonitor.Event.STARTED, t.feed(s(2000, 636, 811, 5)));   // журнал Doblò 17.12: вход 636 °C при выжиге
        assertEquals(DpfMonitor.Event.NONE, t.feed(s(4000, 420, 811, 5)));      // короткий провал — ещё не конец
        assertEquals(DpfMonitor.Event.FINISHED, t.feed(s(6000, 600, 812, 5)));
    }

    @Test
    public void interruptedAndCooled() {
        DpfMonitor.Tracker t = new DpfMonitor.Tracker();
        t.feed(s(0, 600, 811, 5));
        assertEquals(DpfMonitor.Event.INTERRUPTED, t.feed(s(2000, 580, 811, 6)));
        t.feed(s(4000, 610, 811, 6));
        DpfMonitor.Event last = DpfMonitor.Event.NONE;
        for (int i = 1; i <= DpfMonitor.END_SAMPLES; i++) last = t.feed(s(4000 + i * 2000L, 300, 811, 6));
        assertEquals(DpfMonitor.Event.STOPPED, last);
    }

    private static ModelData.Value v(String id, String name, String unit, double num) {
        ModelData.Sig s = new ModelData.Sig();
        s.id = id;
        s.name = name;
        s.unit = unit;
        s.path = "Engine";
        s.metric = "";
        return new ModelData.Value(s, num, String.valueOf(num));
    }

    @Test
    public void vagNamesByRole() {
        // названия показателей VAG из OBDb (Volkswagen.json / Volkswagen-Passat.json)
        DpfMonitor.Sample x = new DpfMonitor.Sample();
        DpfMonitor.put(x, v("PASSAT_PQ35_DPF_IN_T", "Diesel particulate filter inlet temperature", "celsius", 612));
        DpfMonitor.put(x, v("PASSAT_PQ35_DPF_OUT_T", "Diesel particulate filter outlet temperature", "celsius", 540));
        DpfMonitor.put(x, v("PASSAT_MQB_DPF_SOOT_MASS_MEASURED", "Diesel particulate filter soot mass measured", "grams", 18.5));
        DpfMonitor.put(x, v("PASSAT_PQ35_DIST_LAST_REGEN", "Distance since last regeneration", "kilometers", 312));
        DpfMonitor.put(x, v("PASSAT_MQB_DPF_OIL_ASH_MASS", "Diesel particulate filter oil ash mass", "grams", 21));
        assertEquals(612, x.tIn, 0);
        assertEquals(540, x.tOut, 0);
        assertEquals(18.5, x.sootG, 0);
        assertEquals(312, x.kmSince, 0);
        assertEquals(21, x.ash, 0);
        assertEquals(true, x.hot());
    }

    @Test
    public void standardRegenFlag() {
        DpfMonitor.Sample x = new DpfMonitor.Sample();
        DpfMonitor.put(x, v("PF_REGEN_STAT", "Выжиг сажи идёт сейчас", "noyes", 1));
        DpfMonitor.Tracker t = new DpfMonitor.Tracker();
        assertEquals(DpfMonitor.Event.STARTED, t.feed(x));
        DpfMonitor.Sample y = new DpfMonitor.Sample();
        DpfMonitor.put(y, v("PF_REGEN_STAT", "Выжиг сажи идёт сейчас", "noyes", 0));
        assertEquals(DpfMonitor.Event.NONE, t.feed(y));
        assertEquals(DpfMonitor.Event.FINISHED, t.feed(y));
    }

    @Test
    public void dpfCodes() {
        assertEquals(true, DpfMonitor.dpfCode("P2002"));
        assertEquals(true, DpfMonitor.dpfCode("P2463"));
        assertEquals(true, DpfMonitor.dpfCode("P2458"));
        assertEquals(false, DpfMonitor.dpfCode("P0806"));
        assertEquals(false, DpfMonitor.dpfCode("P0420"));
    }
}
