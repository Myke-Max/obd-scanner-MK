package pt.mkmedia.obdscanner;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Журнал на компьютер владельца в реальном времени: каждые 2 секунды накопленные строки журнала
 * уходят POST-запросом на LIVE_LOG_URL с ключом LIVE_LOG_TOKEN (оба — в app/build.gradle).
 * Пустой адрес или ключ — отправка выключена, приложение работает как раньше.
 * Нет интернета — строки ждут (не больше 3000), журнал на телефоне пишется как обычно.
 */
public final class LiveRelay {
    private LiveRelay() {}

    private static final int MAX_QUEUE = 30000;   // 3.14.4: было 3000 — за 4,5 мин без сети в поездке строки терялись (журнал 15.12)
    private static final List<String> queue = new ArrayList<>();
    private static Thread thread;
    private static volatile String lastError = "";

    /** 3.2.1: в автотестах (поддельный адаптер) журнал на компьютер не отправляется. */
    static volatile boolean disabled = false;

    public static boolean enabled() {
        return !disabled && !BuildConfig.LIVE_LOG_URL.isEmpty() && !BuildConfig.LIVE_LOG_TOKEN.isEmpty();
    }

    /** Добавить строку журнала в очередь отправки. */
    public static void add(String line) {
        if (!enabled()) return;
        synchronized (queue) {
            if (queue.size() >= MAX_QUEUE) queue.remove(0);
            queue.add(line);
        }
        start();
    }

    private static synchronized void start() {
        if (thread != null) return;
        thread = new Thread(LiveRelay::loop, "live-log");
        thread.setDaemon(true);
        thread.start();
    }

    private static void loop() {
        while (true) {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                return;
            }
            List<String> batch;
            synchronized (queue) {
                if (queue.isEmpty()) continue;
                batch = new ArrayList<>(queue.subList(0, Math.min(queue.size(), 150))); // компьютер берёт до 64 КБ за раз
            }
            String err = post(String.join("\n", batch) + "\n");
            if (err == null) {
                synchronized (queue) {
                    queue.subList(0, Math.min(queue.size(), batch.size())).clear();
                }
                lastError = "";
            } else if (!err.equals(lastError)) {
                lastError = err;
                // прямо в файл, мимо add(): иначе сообщение об ошибке отправки тоже встанет в очередь
                AppLog.logLocal("Журнал на компьютер не ушёл: " + err);
            }
        }
    }

    private static String post(String text) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(BuildConfig.LIVE_LOG_URL).openConnection();
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("Content-Type", "text/plain; charset=UTF-8");
            c.setRequestProperty("X-Obd-Token", BuildConfig.LIVE_LOG_TOKEN);
            OutputStream o = c.getOutputStream();
            o.write(text.getBytes("UTF-8"));
            o.close();
            int code = c.getResponseCode();
            return code == 200 ? null : "компьютер ответил " + code;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
