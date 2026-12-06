package pt.mkmedia.obdscanner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Стандартные датчики OBD-II (режим 01, SAE J1979): название, единица, пределы для прибора и формула.
 * Какие из них есть у машины, узнаётся запросами 01 00, 01 20, 01 40… (маски поддерживаемых номеров).
 */
final class Pids {
    private Pids() {}

    interface F {
        double f(int a, int b, int c, int d);
    }

    static final class Pid {
        final int pid, bytes, decimals;
        final String name, unit, group;
        final double min, max, warn, danger;
        final F f;

        Pid(int pid, String group, String name, String unit, int bytes, double min, double max,
            double warn, double danger, int decimals, F f) {
            this.pid = pid;
            this.group = group;
            this.name = name;
            this.unit = unit;
            this.bytes = bytes;
            this.min = min;
            this.max = max;
            this.warn = warn;
            this.danger = danger;
            this.decimals = decimals;
            this.f = f;
        }

        Double value(List<Integer> d) {
            if (d == null || d.size() < bytes) return null;
            int a = d.get(0), b = d.size() > 1 ? d.get(1) : 0, c = d.size() > 2 ? d.get(2) : 0, e = d.size() > 3 ? d.get(3) : 0;
            return f.f(a, b, c, e);
        }

        String format(double v) {
            return String.format(Locale.ROOT, "%." + decimals + "f", v) + (unit.isEmpty() ? "" : " " + unit);
        }
    }

    static final Map<Integer, Pid> ALL = new LinkedHashMap<>();
    private static final double N = Double.NaN;

    private static void p(int pid, String group, String name, String unit, int bytes, double min, double max,
                          double warn, double danger, int dec, F f) {
        ALL.put(pid, new Pid(pid, group, name, unit, bytes, min, max, warn, danger, dec, f));
    }

    static final String ENGINE = "Двигатель", FUEL = "Топливо и воздух", TEMP = "Температуры",
            O2 = "Лямбда-зонды", EMIS = "Выбросы", ELEC = "Электрика", DIST = "Пробег и время";

    static {
        p(0x0C, ENGINE, "Обороты", "об/мин", 2, 0, 8000, 5500, 6500, 0, (a, b, c, d) -> (a * 256 + b) / 4.0);
        p(0x0D, ENGINE, "Скорость", "км/ч", 1, 0, 240, N, N, 0, (a, b, c, d) -> a);
        p(0x04, ENGINE, "Нагрузка двигателя", "%", 1, 0, 100, 85, 95, 0, (a, b, c, d) -> a * 100.0 / 255);
        p(0x43, ENGINE, "Абсолютная нагрузка", "%", 2, 0, 200, N, N, 0, (a, b, c, d) -> (a * 256 + b) * 100.0 / 255);
        p(0x11, ENGINE, "Положение дросселя", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);
        p(0x45, ENGINE, "Дроссель (относительно)", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);
        p(0x47, ENGINE, "Дроссель B", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);
        p(0x4C, ENGINE, "Дроссель (команда)", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);
        p(0x49, ENGINE, "Педаль газа D", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);
        p(0x4A, ENGINE, "Педаль газа E", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);
        p(0x5A, ENGINE, "Педаль газа (относительно)", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);
        p(0x0E, ENGINE, "Угол опережения зажигания", "°", 1, -20, 60, N, N, 1, (a, b, c, d) -> a / 2.0 - 64);
        p(0x5D, ENGINE, "Момент впрыска", "°", 2, -210, 302, N, N, 1, (a, b, c, d) -> (a * 256 + b) / 128.0 - 210);
        p(0x61, ENGINE, "Запрошенный момент", "%", 1, -125, 130, N, N, 0, (a, b, c, d) -> a - 125);
        p(0x62, ENGINE, "Фактический момент", "%", 1, -125, 130, N, N, 0, (a, b, c, d) -> a - 125);
        p(0x63, ENGINE, "Номинальный момент", "Н·м", 2, 0, 1000, N, N, 0, (a, b, c, d) -> a * 256 + b);
        p(0x1F, ENGINE, "Время работы с запуска", "с", 2, 0, 7200, N, N, 0, (a, b, c, d) -> a * 256 + b);

        p(0x0B, FUEL, "Давление во впуске (MAP)", "кПа", 1, 0, 255, N, N, 0, (a, b, c, d) -> a);
        p(0x33, FUEL, "Атмосферное давление", "кПа", 1, 60, 110, N, N, 0, (a, b, c, d) -> a);
        p(0x10, FUEL, "Расход воздуха (MAF)", "г/с", 2, 0, 300, N, N, 1, (a, b, c, d) -> (a * 256 + b) / 100.0);
        p(0x06, FUEL, "Коррекция топлива кратк. (банк 1)", "%", 1, -25, 25, 15, 22, 1, (a, b, c, d) -> (a - 128) * 100.0 / 128);
        p(0x07, FUEL, "Коррекция топлива длит. (банк 1)", "%", 1, -25, 25, 12, 20, 1, (a, b, c, d) -> (a - 128) * 100.0 / 128);
        p(0x08, FUEL, "Коррекция топлива кратк. (банк 2)", "%", 1, -25, 25, 15, 22, 1, (a, b, c, d) -> (a - 128) * 100.0 / 128);
        p(0x09, FUEL, "Коррекция топлива длит. (банк 2)", "%", 1, -25, 25, 12, 20, 1, (a, b, c, d) -> (a - 128) * 100.0 / 128);
        p(0x0A, FUEL, "Давление топлива", "кПа", 1, 0, 765, N, N, 0, (a, b, c, d) -> a * 3.0);
        p(0x22, FUEL, "Давление в рампе (отн.)", "кПа", 2, 0, 5000, N, N, 0, (a, b, c, d) -> (a * 256 + b) * 0.079);
        p(0x23, FUEL, "Давление в рампе", "бар", 2, 0, 2500, N, N, 0, (a, b, c, d) -> (a * 256 + b) * 10 / 100.0);
        p(0x59, FUEL, "Давление в рампе (абс.)", "бар", 2, 0, 2500, N, N, 0, (a, b, c, d) -> (a * 256 + b) * 10 / 100.0);
        p(0x2F, FUEL, "Уровень топлива", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);
        p(0x5E, FUEL, "Расход топлива", "л/ч", 2, 0, 50, N, N, 1, (a, b, c, d) -> (a * 256 + b) / 20.0);
        p(0x44, FUEL, "Состав смеси (команда λ)", "λ", 2, 0.5, 1.5, N, N, 2, (a, b, c, d) -> (a * 256 + b) * 2.0 / 65536);
        p(0x52, FUEL, "Доля этанола", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);

        p(0x05, TEMP, "Охлаждающая жидкость", "°C", 1, -40, 130, 105, 115, 0, (a, b, c, d) -> a - 40);
        p(0x5C, TEMP, "Масло", "°C", 1, -40, 160, 125, 140, 0, (a, b, c, d) -> a - 40);
        p(0x0F, TEMP, "Воздух на впуске", "°C", 1, -40, 100, 60, 75, 0, (a, b, c, d) -> a - 40);
        p(0x46, TEMP, "Воздух снаружи", "°C", 1, -40, 60, N, N, 0, (a, b, c, d) -> a - 40);
        p(0x3C, TEMP, "Катализатор (банк 1, датчик 1)", "°C", 2, 0, 1000, 850, 950, 0, (a, b, c, d) -> (a * 256 + b) / 10.0 - 40);
        p(0x3D, TEMP, "Катализатор (банк 2, датчик 1)", "°C", 2, 0, 1000, 850, 950, 0, (a, b, c, d) -> (a * 256 + b) / 10.0 - 40);
        p(0x3E, TEMP, "Катализатор (банк 1, датчик 2)", "°C", 2, 0, 1000, 850, 950, 0, (a, b, c, d) -> (a * 256 + b) / 10.0 - 40);
        p(0x3F, TEMP, "Катализатор (банк 2, датчик 2)", "°C", 2, 0, 1000, 850, 950, 0, (a, b, c, d) -> (a * 256 + b) / 10.0 - 40);

        for (int i = 0; i < 8; i++) {
            int bank = i < 4 ? 1 : 2, sensor = i % 4 + 1;
            p(0x14 + i, O2, "Лямбда-зонд б" + bank + " д" + sensor, "В", 1, 0, 1.275, N, N, 3, (a, b, c, d) -> a / 200.0);
        }

        p(0x2C, EMIS, "Клапан EGR (команда)", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);
        p(0x2D, EMIS, "Ошибка EGR", "%", 1, -100, 100, N, N, 0, (a, b, c, d) -> (a - 128) * 100.0 / 128);
        p(0x2E, EMIS, "Продувка адсорбера", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);

        p(0x42, ELEC, "Напряжение бортсети", "В", 2, 10, 16, N, N, 1, (a, b, c, d) -> (a * 256 + b) / 1000.0);
        p(0x5B, ELEC, "Заряд гибридной батареи", "%", 1, 0, 100, N, N, 0, (a, b, c, d) -> a * 100.0 / 255);

        p(0xA6, DIST, "Общий пробег (одометр)", "км", 4, 0, 1e6, N, N, 1,
                (a, b, c, d) -> (((long) a << 24) | ((long) b << 16) | ((long) c << 8) | d) / 10.0);
        p(0x31, DIST, "Пробег после стирания ошибок", "км", 2, 0, 65535, N, N, 0, (a, b, c, d) -> a * 256 + b);
        p(0x21, DIST, "Пробег с горящей лампой", "км", 2, 0, 65535, N, N, 0, (a, b, c, d) -> a * 256 + b);
        p(0x4D, DIST, "Время с горящей лампой", "мин", 2, 0, 65535, N, N, 0, (a, b, c, d) -> a * 256 + b);
        p(0x4E, DIST, "Время после стирания ошибок", "мин", 2, 0, 65535, N, N, 0, (a, b, c, d) -> a * 256 + b);
        p(0x30, DIST, "Прогревов после стирания", "", 1, 0, 255, N, N, 0, (a, b, c, d) -> a);
    }

    static Pid get(int pid) {
        return ALL.get(pid);
    }

    /** Номера, которые машина поддерживает, по ответам на маски 01 00 / 01 20 / … */
    static List<Integer> supported(ObdConnection obd) throws java.io.IOException {
        List<Integer> out = new ArrayList<>();
        for (int base = 0x00; base <= 0xC0; base += 0x20) {
            String raw = obd.send(String.format(Locale.ROOT, "01%02X", base), base == 0 ? 6000 : 3000);
            List<Integer> d = ObdParser.findData(raw, 1, base);
            if (d == null || d.size() < 4) break;
            long mask = ((long) d.get(0) << 24) | ((long) d.get(1) << 16) | ((long) d.get(2) << 8) | d.get(3);
            for (int i = 0; i < 32; i++) {
                if (((mask >> (31 - i)) & 1) == 1) out.add(base + 1 + i);
            }
            if ((mask & 1) == 0) break; // дальше масок нет
        }
        return out;
    }

    /** Описание топлива по ответу на 01 51. */
    static String fuelType(int v) {
        String[] t = {"—", "Бензин", "Метанол", "Этанол", "Дизель", "Пропан (LPG)", "Метан (CNG)", "Пропан",
                "Электро", "Бензин/этанол", "Бензин/метанол", "Бензин/этанол", "Бензин/LPG", "Бензин/CNG",
                "Бензин/пропан", "Бензин/электро", "Гибрид бензин", "Гибрид этанол", "Гибрид дизель", "Гибрид электро",
                "Гибрид смешанный", "Гибрид регенерация", "Дизель/CNG"};
        return v >= 0 && v < t.length ? t[v] : "код " + v;
    }

    /** Стандарт OBD по ответу на 01 1C. */
    static String obdStandard(int v) {
        switch (v) {
            case 1: return "OBD-II (CARB, США)";
            case 2: return "OBD (EPA, США)";
            case 3: return "OBD и OBD-II";
            case 4: return "OBD-I";
            case 6: return "EOBD (Европа)";
            case 7: return "EOBD и OBD-II";
            case 9: return "EOBD, OBD и OBD-II";
            case 10: return "JOBD (Япония)";
            case 13: return "JOBD, EOBD и OBD-II";
            case 17: return "EMD";
            case 33: return "EOBD (Европа, Euro 6)";
            default: return "код " + v;
        }
    }
}
