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
}
