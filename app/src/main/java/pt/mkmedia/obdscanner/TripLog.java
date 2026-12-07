package pt.mkmedia.obdscanner;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 3.10: запись поездки — живые данные в файл CSV (папка trips): первая строка — названия с единицами, дальше
 * секунды от начала и значения. Хранятся последние {@link #KEEP} записей.
 */
final class TripLog {
    private TripLog() {}

    static final int KEEP = 30;

    static File dir(File filesDir) {
        File d = new File(filesDir, "trips");
        if (!d.exists() && !d.mkdirs()) AppLog.log("Папка записей не создалась: " + d);
        return d;
    }

    static final class Recorder implements AutoCloseable {
        final File file;
        private final Writer w;
        private final List<Integer> pids;
        private final long t0 = System.currentTimeMillis();
        int rows;

        Recorder(File dir, String carTitle, List<Integer> pids) throws IOException {
            this.pids = new ArrayList<>(pids);
            file = new File(dir, new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(new Date()) + ".csv");
            w = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8);
            w.write("# " + carTitle.replace("\n", " ") + "\n");
            StringBuilder h = new StringBuilder("Время, с");
            for (int p : pids) {
                Pids.Pid d = Pids.get(p);
                h.append(';').append(d.name.replace(";", ",")).append(d.unit.isEmpty() ? "" : ", " + d.unit);
            }
            w.write(h.append('\n').toString());
            prune(dir);
        }

        long seconds() {
            return (System.currentTimeMillis() - t0) / 1000;
        }

        synchronized void row(java.util.Map<Integer, Double> vals) throws IOException {
            StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "%.1f", (System.currentTimeMillis() - t0) / 1000.0));
            for (int p : pids) {
                Double v = vals.get(p);
                sb.append(';');
                if (v != null) sb.append(String.format(Locale.ROOT, "%.2f", v));
            }
            w.write(sb.append('\n').toString());
            rows++;
            if (rows % 20 == 0) w.flush();
        }

        @Override
        public synchronized void close() {
            try {
                w.close();
            } catch (IOException e) {
                AppLog.log("Запись поездки не закрылась: " + e);
            }
        }
    }

    static void prune(File dir) {
        List<File> all = list(dir);
        for (int i = KEEP; i < all.size(); i++) {
            if (!all.get(i).delete()) AppLog.log("Старая запись не удалилась: " + all.get(i));
        }
    }

    /** Записи, новые первыми. */
    static List<File> list(File dir) {
        File[] fs = dir.listFiles((d, n) -> n.endsWith(".csv"));
        List<File> out = new ArrayList<>();
        if (fs != null) out.addAll(Arrays.asList(fs));
        out.sort((a, b) -> b.getName().compareTo(a.getName()));
        return out;
    }

    static final class Trip {
        String car = "";
        final List<String> names = new ArrayList<>();
        final List<Double> time = new ArrayList<>();
        final List<double[]> rows = new ArrayList<>();

        double duration() {
            return time.isEmpty() ? 0 : time.get(time.size() - 1);
        }

        /** Значения одного столбца (NaN — не прочиталось). */
        double[] column(int k) {
            double[] out = new double[rows.size()];
            for (int i = 0; i < rows.size(); i++) out[i] = rows.get(i)[k];
            return out;
        }

        /** {мин, среднее, макс} или null, если значений нет. */
        double[] stats(int k) {
            double mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE, sum = 0;
            int n = 0;
            for (double[] r : rows) {
                if (Double.isNaN(r[k])) continue;
                mn = Math.min(mn, r[k]);
                mx = Math.max(mx, r[k]);
                sum += r[k];
                n++;
            }
            return n == 0 ? null : new double[]{mn, sum / n, mx};
        }
    }

    static Trip read(File f) throws IOException {
        Trip t = new Trip();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            boolean header = false;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("# ")) {
                    t.car = line.substring(2);
                    continue;
                }
                String[] p = line.split(";", -1);
                if (!header) {
                    t.names.addAll(Arrays.asList(p).subList(1, p.length));
                    header = true;
                    continue;
                }
                if (p.length != t.names.size() + 1) continue;   // строка оборвалась (запись прервали)
                try {
                    double tm = Double.parseDouble(p[0]);
                    double[] row = new double[t.names.size()];
                    for (int k = 0; k < row.length; k++) row[k] = p[k + 1].isEmpty() ? Double.NaN : Double.parseDouble(p[k + 1]);
                    t.time.add(tm);
                    t.rows.add(row);
                } catch (NumberFormatException e) {
                    AppLog.log("Запись " + f.getName() + ": строка пропущена: " + e.getMessage());
                }
            }
        }
        return t;
    }
}
