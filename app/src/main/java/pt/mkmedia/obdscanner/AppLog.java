package pt.mkmedia.obdscanner;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Журнал работы приложения: что происходило, какие были сбои. Хранится в файле на телефоне. */
public final class AppLog {
    private AppLog() {}

    private static final Charset UTF8 = Charset.forName("UTF-8");
    // 3.11 (владелец: «всё, что приложение получило, — в журнал»): каждый запрос и ответ адаптера — это много; держим до 8 МБ,
    // при запуске обрезаем до последних 4 МБ (примерно час работы с живыми данными)
    private static final long MAX_BYTES = 8L * 1024 * 1024;
    private static final long KEEP_BYTES = 4L * 1024 * 1024;

    private static File logFile;
    private static File crashFlag;

    public static synchronized void init(File dir) {
        logFile = new File(dir, "app.log");
        crashFlag = new File(dir, "crash.flag");
        try {
            if (logFile.exists() && logFile.length() > MAX_BYTES) {
                byte[] all = readBytes(logFile);
                int from = (int) Math.max(0, all.length - KEEP_BYTES);
                FileOutputStream o = new FileOutputStream(logFile, false);
                try {
                    o.write(all, from, all.length - from);
                } finally {
                    o.close();
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static byte[] readBytes(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } finally {
            in.close();
        }
    }

    /** Строка в журнал на телефоне и (если включено) на компьютер в реальном времени. */
    public static void log(String msg) {
        String line = stamp() + " " + msg;
        writeLine(line);
        LiveRelay.add(line);
    }

    /** Только в журнал на телефоне (для сообщений самой отправки на компьютер). */
    public static void logLocal(String msg) {
        writeLine(stamp() + " " + msg);
    }

    private static String stamp() {
        return new SimpleDateFormat("dd.MM HH:mm:ss.SSS", Locale.ROOT).format(new Date());
    }

    private static synchronized void writeLine(String line) {
        if (logFile == null) return;
        try {
            OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(logFile, true), UTF8);
            try {
                w.write(line + "\n");
            } finally {
                w.close();
            }
        } catch (IOException ignored) {
        }
    }

    public static void logError(String where, Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        log("ОШИБКА (" + where + "): " + sw);
    }

    /** 3.11: копия всего журнала файлом для отправки (Telegram, почта) — в папке, которую отдаёт FileProvider. */
    public static synchronized File copyForShare(File cacheDir) throws IOException {
        File dir = new File(cacheDir, "reports");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("не создалась папка " + dir);
        File out = new File(dir, "obd_journal_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.ROOT).format(new Date()) + ".txt");
        FileOutputStream o = new FileOutputStream(out, false);
        try {
            o.write(("ЖУРНАЛ OBD СКАНЕРА\n\n").getBytes(UTF8));
            if (logFile != null && logFile.exists()) o.write(readBytes(logFile));
        } finally {
            o.close();
        }
        return out;
    }

    /** Последние maxChars символов журнала. */
    public static synchronized String read(int maxChars) {
        if (logFile == null || !logFile.exists()) return "Журнал пока пуст.";
        try {
            String s = new String(readBytes(logFile), UTF8);
            if (s.length() > maxChars) s = "…\n" + s.substring(s.length() - maxChars);
            return s;
        } catch (IOException e) {
            return "Не удалось прочитать журнал: " + e.getMessage();
        }
    }

    /** Если в прошлый раз приложение вылетело — вернёт true (один раз) и сбросит отметку. */
    public static synchronized boolean consumeCrashFlag() {
        if (crashFlag != null && crashFlag.exists()) {
            //noinspection ResultOfMethodCallIgnored
            crashFlag.delete();
            return true;
        }
        return false;
    }

    /** Записывает причину вылета в журнал перед тем, как приложение закроется. */
    public static void installCrashHandler() {
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    logError("ВЫЛЕТ в потоке " + t.getName(), e);
                    if (crashFlag != null) {
                        new FileOutputStream(crashFlag).close();
                    }
                } catch (Throwable ignored) {
                }
                if (previous != null) previous.uncaughtException(t, e);
            }
        });
    }
}
