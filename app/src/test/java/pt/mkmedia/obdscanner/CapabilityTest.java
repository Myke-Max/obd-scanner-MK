package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/** 3.8: «что умеет для машины» до подключения — только по базам приложения. */
public class CapabilityTest {

    private static String text(String make, String model, int year, String fuel, double l) {
        List<Capability.Section> s = Capability.of(make, model, year, fuel, l);
        return Capability.text(make + " " + model, s);
    }

    @Test
    public void toyotaHybridInBase() {
        String t = text("Toyota", "Corolla", 2019, "Гибрид", 1.8);
        assertTrue(t, t.contains("Модель в базе: "));
        assertTrue(t, t.contains("Гибрид: двигатель на стоянке может сам глохнуть"));
        assertTrue(t, t.contains("для 1.8 л грубое правило — около 1.8–3.6 г/с"));
        assertTrue(t, t.contains("Коды марки"));
        assertTrue(t, t.contains("✗ Изменение пробега — нет"));
    }

    @Test
    public void vagDieselOdometer() {
        String t = text("Volkswagen", "Golf", 2015, "Дизель", 2.0);
        assertTrue(t, t.contains("714/713/70E/712/710 (VAG)"));
        assertTrue(t, t.contains("Дизель: коррекции топлива"));
    }

    @Test
    public void unknownModelAndOldCar() {
        String t = text("Lada", "Vesta", 2005, "Бензин", 0);
        assertTrue(t, t.contains("✗ Модели «Lada Vesta» в базе OBDb нет"));
        assertTrue(t, t.contains("Кодов марки Lada в базах нет"));
        assertTrue(t, t.contains("K-line"));
        assertTrue(t, t.contains("Укажите объём двигателя"));
    }

    @Test
    public void renaultGroupBlocks() {
        String t = text("Dacia", "Duster", 2018, "Дизель", 1.5);
        assertTrue(t, t.contains("БЛОКИ МАРКИ (БАЗА DDT4ALL)"));
        assertTrue(t, t.contains("Dacia Duster"));
        assertTrue(t, t.contains("адресов этой марки"));
    }

    @Test
    public void electric() {
        String t = text("Tesla", "Model 3", 2021, "Электро", 0);
        assertTrue(t, t.contains("✗ У электромобиля нет двигателя"));
    }
}
