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

    // 3.10.3: для оценки «сколько ещё»: начало текущего шага
    private static String curStage = "";
    private static int lastDone = Integer.MAX_VALUE;
    private static long t0;
    private static int d0;

    /** Сколько примерно осталось: «ещё ≈ 3 мин» / «ещё ≈ 40 с»; "" — пока нельзя оценить. */
    static String eta(long elapsedMs, int doneSinceStart, int left) {
        if (doneSinceStart < 3 || left <= 0) return "";
        long ms = elapsedMs * left / doneSinceStart;
        return ms >= 90000 ? "ещё ≈ " + Math.round(ms / 60000.0) + " мин" : "ещё ≈ " + Math.max(5, Math.round(ms / 5000.0) * 5) + " с";
    }

    /** stage — что делается; done из total — сколько сделано. Экран обновляется не чаще 4 раз в секунду. */
    public static void set(String stage, int done, int total) {
        Listener l = listener;
        if (l == null || total <= 0) return;
        long now = System.currentTimeMillis();
        synchronized (Progress.class) {
            if (!stage.equals(curStage) || done < lastDone) {   // новый шаг — оценка заново
                curStage = stage;
                t0 = now;
                d0 = done;
            }
            lastDone = done;
        }
        String left = eta(now - t0, done - d0, total - done);
        if (done < total && now - lastShown < 250) return;
        lastShown = now;
        int pct = Math.max(0, Math.min(100, done * 100 / total));
        StringBuilder bar = new StringBuilder();
        for (int i = 0; i < 20; i++) bar.append(i < pct / 5 ? '█' : '░');
        String time = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date(now));
        String o = outer;
        l.on((o == null ? "" : o + "\n") + bar + "  " + pct + " %\n" + stage + " (" + done + " из " + total + ")" + (left.isEmpty() ? "" : " · " + left) + "\nпоследний шаг: " + time);
    }
}
