package pt.mkmedia.obdscanner;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 3.9: единицы и масштаб результатов самопроверок (режим 06) — «Unit and Scaling ID» (UASID) по SAE J1979.
 * Значения таблицы сверены с открытой реализацией python-OBD (obd/UnitsAndScaling.py). Байт UASID приходит в ответе
 * машины вместе с каждым тестом: 01–41 — без знака, 81–FE — со знаком.
 */
final class Mode06Units {
    private Mode06Units() {}

    static final class Uas {
        final boolean signed;
        final double scale, offset;
        final String unit;

        Uas(boolean signed, double scale, double offset, String unit) {
            this.signed = signed;
            this.scale = scale;
            this.offset = offset;
            this.unit = unit;
        }

        double apply(int raw16) {
            int v = signed ? (short) raw16 : raw16 & 0xFFFF;
            return v * scale + offset;
        }
    }

    private static final Map<Integer, Uas> T = new HashMap<>();

    private static void u(int id, double scale, String unit) {
        T.put(id, new Uas(id >= 0x80, scale, 0, unit));
    }

    static {
        u(0x01, 1, ""); u(0x02, 0.1, ""); u(0x03, 0.01, ""); u(0x04, 0.001, ""); u(0x05, 0.0000305, ""); u(0x06, 0.000305, "");
        u(0x07, 0.25, "об/мин"); u(0x08, 0.01, "км/ч"); u(0x09, 1, "км/ч"); u(0x0A, 0.122, "мВ"); u(0x0B, 0.001, "В");
        u(0x0C, 0.01, "В"); u(0x0D, 0.00390625, "мА"); u(0x0E, 0.001, "А"); u(0x0F, 0.01, "А"); u(0x10, 1, "мс");
        u(0x11, 100, "мс"); u(0x12, 1, "с"); u(0x13, 1, "мОм"); u(0x14, 1, "Ом"); u(0x15, 1, "кОм");
        T.put(0x16, new Uas(false, 0.1, -40, "°C"));
        u(0x17, 0.01, "кПа"); u(0x18, 0.0117, "кПа"); u(0x19, 0.079, "кПа"); u(0x1A, 1, "кПа"); u(0x1B, 10, "кПа");
        u(0x1C, 0.01, "°"); u(0x1D, 0.5, "°"); u(0x1E, 0.0000305, "λ"); u(0x1F, 0.05, "возд/топл"); u(0x20, 0.00390625, "");
        u(0x21, 1, "мГц"); u(0x22, 1, "Гц"); u(0x23, 1, "кГц"); u(0x24, 1, "раз"); u(0x25, 1, "км"); u(0x26, 0.1, "мВ/мс");
        u(0x27, 0.01, "г/с"); u(0x28, 1, "г/с"); u(0x29, 0.25, "Па/с"); u(0x2A, 0.001, "кг/ч"); u(0x2B, 1, "переключ.");
        u(0x2C, 0.01, "г/цил"); u(0x2D, 0.01, "мг/такт"); u(0x2E, 1, "да/нет"); u(0x2F, 0.01, "%"); u(0x30, 0.001526, "%");
        u(0x31, 0.001, "л"); u(0x32, 0.0000305, "дюйм"); u(0x33, 0.00024414, ""); u(0x34, 1, "мин"); u(0x35, 10, "мс");
        u(0x36, 0.01, "г"); u(0x37, 0.1, "г"); u(0x38, 1, "г");
        T.put(0x39, new Uas(false, 0.01, -327.68, "%"));
        u(0x3A, 0.001, "г"); u(0x3B, 0.0001, "г"); u(0x3C, 0.1, "мкс"); u(0x3D, 0.01, "мА"); u(0x3E, 0.00006103516, "мм²");
        u(0x3F, 0.01, "л"); u(0x40, 1, "ppm"); u(0x41, 0.01, "мкА");
        u(0x81, 1, ""); u(0x82, 0.1, ""); u(0x83, 0.01, ""); u(0x84, 0.001, ""); u(0x85, 0.0000305, ""); u(0x86, 0.000305, "");
        u(0x87, 1, "ppm"); u(0x8A, 0.122, "мВ"); u(0x8B, 0.001, "В"); u(0x8C, 0.01, "В"); u(0x8D, 0.00390625, "мА");
        u(0x8E, 0.001, "А"); u(0x90, 1, "мс"); u(0x96, 0.1, "°C"); u(0x99, 0.1, "кПа"); u(0x9C, 0.01, "°"); u(0x9D, 0.5, "°");
        u(0xA8, 1, "г/с"); u(0xA9, 0.25, "Па/с"); u(0xAD, 0.01, "мг/такт"); u(0xAE, 0.1, "мг/такт"); u(0xAF, 0.01, "%");
        u(0xB0, 0.003052, "%"); u(0xB1, 2, "мВ/с"); u(0xFC, 0.01, "кПа"); u(0xFD, 0.001, "кПа"); u(0xFE, 0.25, "Па");
    }

    /** Единица по UASID или null — неизвестный номер (тогда показываются «сырые» числа). */
    static Uas get(int id) {
        return T.get(id);
    }

    static String format(Uas u, double v) {
        double a = Math.abs(u.scale);
        int dec = a >= 1 ? 0 : a >= 0.1 ? 1 : a >= 0.01 ? 2 : a >= 0.001 ? 3 : 5;
        String s = String.format(Locale.ROOT, "%." + dec + "f", v);
        return u.unit.isEmpty() ? s : s + " " + u.unit;
    }
}
