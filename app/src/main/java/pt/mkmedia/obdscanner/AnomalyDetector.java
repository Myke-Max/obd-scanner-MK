package pt.mkmedia.obdscanner;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Следит за живыми данными и замечает признаки неисправностей.
 * Пороги — только с источником (3.12, см. update), а не диагноз: аномалия считается, только если держится несколько замеров подряд.
 */
public final class AnomalyDetector {
    private static final int NEED_IN_ROW = 3;

    private final Map<String, Integer> streak = new HashMap<>();
    private final Map<Integer, double[]> minMax = new HashMap<>();

    private void rule(String key, boolean cond, String text, List<String> out) {
        int n = cond ? (streak.containsKey(key) ? streak.get(key) : 0) + 1 : 0;
        streak.put(key, n);
        if (n >= NEED_IN_ROW) out.add(text);
    }

    /** Принимает новые значения (по номерам PID) и возвращает список текущих аномалий. */
    public List<String> update(Map<Integer, Double> v, long now) {
        for (Map.Entry<Integer, Double> e : v.entrySet()) {
            double[] mm = minMax.get(e.getKey());
            if (mm == null) {
                minMax.put(e.getKey(), new double[]{e.getValue(), e.getValue()});
            } else {
                mm[0] = Math.min(mm[0], e.getValue());
                mm[1] = Math.max(mm[1], e.getValue());
            }
        }

        Double rpm = v.get(0x0C);
        Double cool = v.get(0x05);
        Double volt = v.get(0x42);
        Double stft = v.get(0x06);
        Double ltft = v.get(0x07);

        boolean running = rpm != null && rpm > 500;
        boolean off = rpm != null && rpm < 100;
        List<String> out = new ArrayList<>();

        // 3.12 (владелец: «всё техническое — только с подтверждением»): правила только с источником
        // охлаждающая жидкость: норма около 90–105 °C, выше ~105–110 — тревожный признак (engineerfix, ALLDATA)
        rule("heat", cool != null && cool > 110,
                "Перегрев двигателя: охлаждающая жидкость выше 110 °C", out);
        rule("warm", cool != null && cool > 105 && cool <= 110,
                "Температура охлаждающей жидкости выше обычной (норма около 90–105 °C)", out);
        // напряжение: при работающем двигателе 13,5–14,8 В; 12,6 В — заряженный аккумулятор в покое; 11,8 В и ниже — разряжен
        rule("lowv", running && volt != null && volt < 12.6,
                "При работающем двигателе ниже 12,6 В — генератор не заряжает", out);
        rule("highv", running && volt != null && volt > 14.8,
                "Напряжение бортсети выше нормы 14,8 В (регулятор генератора)", out);
        rule("offv", off && volt != null && volt <= 11.8,
                "Аккумулятор разряжен (11,8 В и ниже)", out);
        // коррекции топлива: норма ±10 % (учебник ASE); ошибку смеси блок ставит обычно около ±25 % (RepairPal)
        rule("ltft", ltft != null && Math.abs(ltft) > 10,
                "Длинная коррекция топлива вне нормы ±10 % (подсос воздуха, топливо, датчики)", out);
        rule("stft", running && stft != null && Math.abs(stft) > 25,
                "Короткая коррекция топлива за ±25 % — около порога ошибки смеси", out);
        return out;
    }

    /** Сводка за сеанс: от минимума до максимума по каждому показателю. */
    public String statsText() {
        StringBuilder sb = new StringBuilder();
        for (int pid : ObdParser.LIVE_PIDS) {
            double[] mm = minMax.get(pid);
            if (mm == null) continue;
            sb.append(ObdParser.name(pid)).append(": ")
                    .append(String.format(java.util.Locale.ROOT, "%." + ObdParser.decimals(pid) + "f", mm[0]))
                    .append(" … ")
                    .append(ObdParser.formatValue(pid, mm[1])).append("\n");
        }
        return sb.toString();
    }
}
