package pt.mkmedia.obdscanner;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 3.10: тревоги на ходу — перегрев, слабая зарядка при работающем двигателе, загоревшаяся лампа Check Engine.
 * Проверяются, пока открыты «Живые данные» (там же идёт запись поездки) или «Приборы» (приложение на экране).
 */
final class Alarms {
    private Alarms() {}

    static final class Settings {
        boolean on = true, mil = true;
        // 3.12: по умолчанию — 110 °C (норма около 90–105 °C, выше 105–110 — тревожно: engineerfix, ALLDATA) и 12,6 В
        // (ниже заряженного аккумулятора в покое — генератор не заряжает); оба порога владелец меняет сам
        double coolantMax = 110, voltMin = 12.6;
    }

    static Settings load(Context c) {
        SharedPreferences p = c.getSharedPreferences("obd_prefs", Context.MODE_PRIVATE);
        Settings s = new Settings();
        s.on = p.getBoolean("alarm_on", true);
        s.mil = p.getBoolean("alarm_mil", true);
        s.coolantMax = p.getFloat("alarm_coolant", 110f);
        s.voltMin = p.getFloat("alarm_volt", 12.6f);
        return s;
    }

    static void save(Context c, Settings s) {
        c.getSharedPreferences("obd_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("alarm_on", s.on).putBoolean("alarm_mil", s.mil)
                .putFloat("alarm_coolant", (float) s.coolantMax).putFloat("alarm_volt", (float) s.voltMin).apply();
    }

    /**
     * Что сейчас тревожно. coolant, volt, rpm — NaN, если неизвестно. milBefore — горела ли лампа при входе на экран:
     * тревога только если загорелась во время слежения.
     */
    static List<String> check(Settings s, double coolant, double volt, double rpm, boolean milNow, boolean milBefore) {
        List<String> out = new ArrayList<>();
        if (!s.on) return out;
        if (!Double.isNaN(coolant) && coolant >= s.coolantMax)
            out.add(String.format(Locale.ROOT, "Перегрев: охлаждающая жидкость %.0f °C (порог %.0f °C) — остановитесь и заглушите двигатель", coolant, s.coolantMax));
        if (!Double.isNaN(volt) && !Double.isNaN(rpm) && rpm > 500 && volt < s.voltMin)
            out.add(String.format(Locale.ROOT, "Слабая зарядка: %.1f В при работающем двигателе (порог %.1f В) — проверьте генератор и ремень", volt, s.voltMin));
        if (s.mil && milNow && !milBefore)
            out.add("Загорелась лампа Check Engine — появилась ошибка двигателя");
        return out;
    }
}
