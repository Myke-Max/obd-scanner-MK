package pt.mkmedia.obdscanner;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Ход долгого опроса на экране: полоса, проценты, что сейчас делается и время последнего шага. */
public final class Progress {
    private Progress() {}

    public interface Listener {
        void on(String text);
    }

    /** Кто показывает ход (экран). null — никто. */
    public static volatile Listener listener;

    private static long lastShown = 0;

    /** 3.10.2: общий этап долгого опроса (первой строкой над полосой), null — нет. Полоса — ход текущего шага внутри этапа. */
    public static volatile String outer;

    /** stage — что делается; done из total — сколько сделано. Экран обновляется не чаще 4 раз в секунду. */
    public static void set(String stage, int done, int total) {
        Listener l = listener;
        if (l == null || total <= 0) return;
        long now = System.currentTimeMillis();
        if (done < total && now - lastShown < 250) return;
        lastShown = now;
        int pct = Math.max(0, Math.min(100, done * 100 / total));
        StringBuilder bar = new StringBuilder();
        for (int i = 0; i < 20; i++) bar.append(i < pct / 5 ? '█' : '░');
        String time = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date(now));
        String o = outer;
        l.on((o == null ? "" : o + "\n") + bar + "  " + pct + " %\n" + stage + " (" + done + " из " + total + ")\nпоследний шаг: " + time);
    }
}
