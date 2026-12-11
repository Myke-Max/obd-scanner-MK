package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/** 3.7: тест двигателя по живым данным — типичные скрытые неисправности на подставленных замерах. */
public class EngineTestTest {

    /** Замеры: обороты холостого и 2500, температура, коррекции банка 1 (короткая, длинная), напряжение. */
    private static EngineTest.Data data(double idleSt, double idleLt, double revSt, double revLt, double vIdle, double vLoad) {
        EngineTest.Data d = new EngineTest.Data();
        for (int k = 0; k < 20; k++) {
            d.add(EngineTest.IDLE, 0x0C, 750 + (k % 3) * 10);
            d.add(EngineTest.IDLE, 0x05, 90);
            d.add(EngineTest.IDLE, 0x06, idleSt);
            d.add(EngineTest.IDLE, 0x07, idleLt);
            d.add(EngineTest.IDLE, 0x42, vIdle);
            d.add(EngineTest.IDLE, 0x03, 2);
            d.add(EngineTest.REV, 0x0C, 2500);
            d.add(EngineTest.REV, 0x05, 90);
            d.add(EngineTest.REV, 0x06, revSt);
            d.add(EngineTest.REV, 0x07, revLt);
            d.add(EngineTest.REV, 0x03, 2);
            d.add(EngineTest.LOAD, 0x0C, 760);
            d.add(EngineTest.LOAD, 0x42, vLoad);
        }
        return d;
    }

    private static EngineTest.Finding find(List<EngineTest.Finding> f, String start) {
        for (EngineTest.Finding x : f) if (x.title.startsWith(start)) return x;
        throw new AssertionError("нет пункта «" + start + "» в " + EngineTest.report(f));
    }

    private static int worst(List<EngineTest.Finding> f) {
        int w = 0;
        for (EngineTest.Finding x : f) w = Math.max(w, x.level);
        return w;
    }

    @Test
    public void healthyEngine() {
        List<EngineTest.Finding> f = EngineTest.analyze(data(1, 2, -1, 1, 14.1, 13.9));
        assertEquals(EngineTest.report(f), 0, worst(f));
        find(f, "Смесь в норме");
        find(f, "Обороты холостого хода");
        find(f, "Зарядка в норме");
    }

    @Test
    public void vacuumLeak() {
        // бедно на холостом (+14 %), на 2500 выравнивается (+3 %)
        List<EngineTest.Finding> f = EngineTest.analyze(data(3, 11, 1, 2, 14.1, 13.9));
        EngineTest.Finding x = find(f, "Бедная смесь на холостом");
        assertEquals(1, x.level);
        assertTrue(x.detail.contains("подсосе воздуха"));
    }

    @Test
    public void fuelDeliveryLean() {
        List<EngineTest.Finding> f = EngineTest.analyze(data(8, 15, 7, 16, 14.1, 13.9));
        EngineTest.Finding x = find(f, "Бедная смесь (банк 1)");
        assertEquals(1, x.level);   // 3.12: +23 % — вне нормы ±10 %, но ниже обычного порога ошибки ±25 %
        assertTrue(x.detail.contains("давление топлива"));
    }

    @Test
    public void richMixture() {
        List<EngineTest.Finding> f = EngineTest.analyze(data(-8, -14, -7, -14, 14.1, 13.9));
        assertEquals(1, find(f, "Богатая смесь").level);   // 3.12: −22 % — ниже порога ошибки ±25 %
        assertEquals(2, find(EngineTest.analyze(data(-12, -16, -7, -14, 14.1, 13.9)), "Богатая смесь").level);   // −28 %
    }

    @Test
    public void chargingWeakUnderLoad() {
        List<EngineTest.Finding> f = EngineTest.analyze(data(0, 1, 0, 1, 13.8, 12.7));
        assertEquals(1, find(f, "Под нагрузкой напряжение проседает").level);
    }

    @Test
    public void smartChargingIsNormal() {
        List<EngineTest.Finding> f = EngineTest.analyze(data(0, 1, 0, 1, 12.7, 14.2));
        assertEquals(0, find(f, "Зарядка в норме («умная»").level);
    }

    @Test
    public void notCharging() {
        List<EngineTest.Finding> f = EngineTest.analyze(data(0, 1, 0, 1, 12.3, 12.1));
        assertEquals(2, find(f, "Напряжение зарядки низкое").level);
    }

    @Test
    public void wornCatalystMirrorsUpstream() {
        EngineTest.Data d = data(0, 1, 0, 1, 14.1, 13.9);
        for (int k = 0; k < 20; k++) {
            double v = k % 2 == 0 ? 0.1 : 0.8;                // передний переключается каждый замер
            d.add(EngineTest.REV, 0x14, v);
            d.add(EngineTest.REV, 0x15, k % 2 == 0 ? 0.15 : 0.75);   // задний повторяет
        }
        List<EngineTest.Finding> f = EngineTest.analyze(d);
        assertEquals(1, find(f, "Задний лямбда-зонд повторяет передний").level);
        find(f, "Передний лямбда-зонд переключается");
    }

    @Test
    public void goodCatalystAndStuckSensor() {
        EngineTest.Data d = data(0, 1, 0, 1, 14.1, 13.9);
        for (int k = 0; k < 20; k++) {
            d.add(EngineTest.REV, 0x14, 0.05);                // передний всё время «бедно»
            d.add(EngineTest.REV, 0x15, 0.7);
        }
        List<EngineTest.Finding> f = EngineTest.analyze(d);
        assertEquals(1, find(f, "Передний лямбда-зонд всё время показывает «бедно»").level);
    }

    @Test
    public void wideBandFrontGoodCatalyst() {
        EngineTest.Data d = data(0, 1, 0, 1, 14.1, 13.9);
        for (int k = 0; k < 20; k++) d.add(EngineTest.REV, 0x15, 0.68 + (k % 3) * 0.01);
        find(EngineTest.analyze(d), "Катализатор работает");
    }

    @Test
    public void unstableIdleAndOpenLoopFault() {
        EngineTest.Data d = data(0, 1, 0, 1, 14.1, 13.9);
        d.phase.get(EngineTest.IDLE).get(0x0C).clear();
        d.phase.get(EngineTest.IDLE).get(0x03).clear();
        for (int k = 0; k < 20; k++) {
            d.add(EngineTest.IDLE, 0x0C, k % 2 == 0 ? 600 : 900);
            d.add(EngineTest.IDLE, 0x03, 8);
        }
        d.phase.get(EngineTest.REV).get(0x03).clear();
        List<EngineTest.Finding> f = EngineTest.analyze(d);
        EngineTest.Finding idle = find(f, "Обороты холостого хода: 600–900");   // 3.12: без своего порога — цифры и коды P0505–P0507
        assertEquals(0, idle.level);
        assertTrue(idle.detail.contains("P0505"));
        assertEquals(2, find(f, "Блок не регулирует смесь").level);
    }

    @Test
    public void misfireCylinder() {
        EngineTest.Data d = data(0, 1, 0, 1, 14.1, 13.9);
        d.misfires.put(1, 0);
        d.misfires.put(2, 37);
        d.misfires.put(3, 1);
        d.misfires.put(4, 0);
        // 3.12: оценка — по допуску самого блока (режим 06)
        EngineTest.Finding ok = find(EngineTest.analyze(d), "Пропуски зажигания в допуске блока");
        assertEquals(0, ok.level);
        assertTrue(ok.detail.contains("больше всего — цилиндр 2"));
        d.misfireFail.add(2);
        EngineTest.Finding x = find(EngineTest.analyze(d), "Пропуски зажигания вне допуска блока: цилиндр 2");
        assertEquals(1, x.level);
    }

    @Test
    public void engineNotRunningAndColdAndSkippedRev() {
        EngineTest.Data off = new EngineTest.Data();
        for (int k = 0; k < 5; k++) off.add(EngineTest.IDLE, 0x0C, 0);
        assertEquals("Двигатель не работал", EngineTest.analyze(off).get(0).title);

        EngineTest.Data cold = new EngineTest.Data();
        for (int k = 0; k < 10; k++) {
            cold.add(EngineTest.IDLE, 0x0C, 1100);
            cold.add(EngineTest.IDLE, 0x05, 35);
        }
        List<EngineTest.Finding> f = EngineTest.analyze(cold);
        find(f, "Двигатель не прогрет");
        find(f, "Шаг «2500 об/мин» не выполнен");
    }

    @Test
    public void airFlowNorm() {
        EngineTest.Data d = data(0, 1, 0, 1, 14.1, 13.9);
        for (int k = 0; k < 10; k++) d.add(EngineTest.IDLE, 0x10, 0.8);   // 0,8 г/с на 2,0 л — мало
        // 3.12: без оценки — правило «1–2 г/с на литр» источники называют грубой прикидкой
        EngineTest.Finding m = find(EngineTest.analyze(d, 2.0), "Расход воздуха на холостом: 0.8 г/с (0.4 г/с на литр)");
        assertEquals(0, m.level);
        assertTrue(m.detail.contains("ориентиром"));
        for (EngineTest.Finding x : EngineTest.analyze(d, 0)) assertTrue(!x.title.startsWith("Расход воздуха"));   // объём не указан
    }

    @Test
    public void compareWithPrevious() {
        java.util.Map<String, Double> prev = EngineTest.summary(data(1, 2, 0, 1, 14.1, 13.9));
        java.util.Map<String, Double> same = EngineTest.summary(data(1, 3, 0, 1, 14.0, 13.9));
        assertEquals(0, EngineTest.compare(prev, same, "01.12.2026").level);
        java.util.Map<String, Double> drift = EngineTest.summary(data(4, 8, 1, 2, 13.4, 13.0));
        EngineTest.Finding f = EngineTest.compare(prev, drift, "01.12.2026");
        assertEquals(0, f.level);   // 3.12: только «было → стало», без своего порога
        assertEquals("С прошлого теста (01.12.2026)", f.title);
        assertTrue(f.detail, f.detail.contains("смесь на холостом: +3.0 % → +12.0 %"));
        assertTrue(EngineTest.compare(null, drift, "") == null);
    }

    @Test
    public void demoCarShowsVacuumLeak() throws Exception {
        LiveRelay.disabled = true;
        SimObd.delayMs = 0;
        SimObd car = new SimObd();
        List<Integer> sup = Pids.supported(car);
        EngineTest.Data d = new EngineTest.Data();
        try {
            for (int ph = 0; ph < 3; ph++) {
                SimObd.holdRpm = ph == EngineTest.REV ? 2500 : 750;
                for (int k = 0; k < 15; k++) for (java.util.Map.Entry<Integer, Double> e : EngineTest.sample(car, sup).entrySet()) d.add(ph, e.getKey(), e.getValue());
            }
        } finally {
            SimObd.holdRpm = 0;
        }
        List<EngineTest.Finding> f = EngineTest.analyze(d);
        find(f, "Бедная смесь на холостом");
        find(f, "Катализатор работает");
        find(f, "Зарядка в норме");
        find(f, "Обороты холостого хода");
    }
}
