package pt.mkmedia.obdscanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 3.16 (владелец: «везде улучши интерфейс с понятными графиками»): график записи — сетка и подписи по вертикали, время по
 * горизонтали, пороговые линии и зона нормы, заливка под одной линией; палец на графике — линия и значения в этой точке.
 * Заменяет прежний ChartView (одна голая линия без подписей).
 */
final class LineChart extends View {
    private double[][] d;
    private final int[] colors;
    private final String[] names;
    private double xSpanSec = Double.NaN;      // длительность всей записи — подписи времени снизу
    private String[] xl;                       // 3.18.0: подписи точек снизу (даты проверок) вместо времени
    private String fmt = "%.0f";
    private final List<double[]> lines = new ArrayList<>();   // {значение, цвет}
    private final List<String> lineNames = new ArrayList<>();
    private double bandLo = Double.NaN, bandHi = Double.NaN;
    private int bandColor = Ui.GREEN;
    private boolean zeroLine = true;

    private final float dp;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            grid = new Paint(Paint.ANTI_ALIAS_FLAG), axis = new Paint(Paint.ANTI_ALIAS_FLAG), thr = new Paint(Paint.ANTI_ALIAS_FLAG),
            cross = new Paint(Paint.ANTI_ALIAS_FLAG), tip = new Paint(Paint.ANTI_ALIAS_FLAG), tipText = new Paint(Paint.ANTI_ALIAS_FLAG),
            dot = new Paint(Paint.ANTI_ALIAS_FLAG), band = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private int touch = -1;
    private float lastLeft = -1, lastW = -1;   // где график по горизонтали (для пальца)

    LineChart(Context c, double[][] d, int[] colors, String[] names) {
        super(c);
        this.d = d;
        this.colors = colors;
        this.names = names;
        dp = c.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2f * dp);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
        grid.setColor(Ui.alpha(Ui.STROKE, 0xB0));
        grid.setStrokeWidth(dp);
        axis.setColor(Ui.TEXT2);
        axis.setTextSize(10.5f * dp);
        thr.setStyle(Paint.Style.STROKE);
        thr.setStrokeWidth(1.2f * dp);
        thr.setPathEffect(new DashPathEffect(new float[]{6 * dp, 4 * dp}, 0));
        cross.setColor(Ui.alpha(Ui.TEXT, 0x90));
        cross.setStrokeWidth(dp);
        tip.setColor(0xF01D2330);
        tipText.setColor(Ui.TEXT);
        tipText.setTextSize(11.5f * dp);
        band.setStyle(Paint.Style.FILL);
    }

    LineChart(Context c, double[] d, int color) {
        this(c, new double[][]{d}, new int[]{color}, null);
    }

    /** Длительность записи, с: внизу — время «0:00 … 12:15». */
    LineChart span(double seconds) {
        xSpanSec = seconds;
        return this;
    }

    /** 3.18.0: подпись каждой точки (например, дата проверки): снизу — первая, средняя и последняя, у пальца — своя. */
    LineChart xLabels(String[] labels) {
        xl = labels;
        return this;
    }

    /** Формат значений (подписи и подсказка). */
    LineChart format(String f) {
        fmt = f;
        return this;
    }

    /** Пороговая линия (пунктир) с подписью. */
    LineChart threshold(double v, int color, String name) {
        lines.add(new double[]{v, color});
        lineNames.add(name);
        return this;
    }

    /** Зона нормы (светлая полоса). */
    LineChart band(double lo, double hi, int color) {
        bandLo = lo;
        bandHi = hi;
        bandColor = color;
        return this;
    }

    /** Новые данные (живой график). */
    void setData(double[][] nd) {
        d = nd;
        postInvalidate();
    }

    LineChart noZero() {
        zeroLine = false;
        return this;
    }

    private int len() {
        int n = 0;
        for (double[] s : d) n = Math.max(n, s.length);
        return n;
    }

    @Override
    protected void onDraw(Canvas c) {
        int n = len();
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (double[] s : d) for (double v : s) if (!Double.isNaN(v)) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
        if (lo > hi || n < 2) {
            axis.setTextAlign(Paint.Align.CENTER);
            c.drawText("нет данных для графика", getWidth() / 2f, getHeight() / 2f, axis);
            return;
        }
        for (double[] t : lines) { lo = Math.min(lo, t[0]); hi = Math.max(hi, t[0]); }
        if (!Double.isNaN(bandLo)) { lo = Math.min(lo, bandLo); hi = Math.max(hi, bandHi); }
        if (hi - lo < 1e-9) { hi += 1; lo -= 1; }
        double step = niceStep((hi - lo) / 4);
        lo = Math.floor(lo / step) * step;
        hi = Math.ceil(hi / step) * step;

        float labelW = 0;
        for (double v = lo; v <= hi + step / 2; v += step) labelW = Math.max(labelW, axis.measureText(String.format(Locale.ROOT, fmt, v)));
        float left = labelW + 8 * dp, right = getWidth() - 4 * dp, top = 6 * dp;
        float bottom = getHeight() - (Double.isNaN(xSpanSec) && xl == null ? 6 * dp : 20 * dp);
        float h = bottom - top, w = right - left;
        lastLeft = left;
        lastW = w;

        // зона нормы
        if (!Double.isNaN(bandLo)) {
            band.setColor(Ui.alpha(bandColor, 0x22));
            c.drawRect(left, y(bandHi, lo, hi, top, h), right, y(bandLo, lo, hi, top, h), band);
        }
        // сетка и подписи
        axis.setTextAlign(Paint.Align.RIGHT);
        for (double v = lo; v <= hi + step / 2; v += step) {
            float yy = y(v, lo, hi, top, h);
            grid.setColor(Math.abs(v) < step / 1000 && zeroLine && lo < 0 ? Ui.TEXT2 : Ui.alpha(Ui.STROKE, 0xB0));
            c.drawLine(left, yy, right, yy, grid);
            c.drawText(String.format(Locale.ROOT, fmt, v), left - 6 * dp, yy + 3.5f * dp, axis);
        }
        if (!Double.isNaN(xSpanSec)) {
            axis.setTextAlign(Paint.Align.LEFT);
            c.drawText("0:00", left, getHeight() - 4 * dp, axis);
            axis.setTextAlign(Paint.Align.CENTER);
            c.drawText(clock(xSpanSec / 2), left + w / 2, getHeight() - 4 * dp, axis);
            axis.setTextAlign(Paint.Align.RIGHT);
            c.drawText(clock(xSpanSec), right, getHeight() - 4 * dp, axis);
        } else if (xl != null && xl.length > 0) {
            int last = Math.min(n, xl.length) - 1;
            axis.setTextAlign(Paint.Align.LEFT);
            c.drawText(xl[0], left, getHeight() - 4 * dp, axis);
            if (last >= 2) {
                axis.setTextAlign(Paint.Align.CENTER);
                c.drawText(xl[last / 2], left + w * (last / 2) / (n - 1), getHeight() - 4 * dp, axis);
            }
            if (last >= 1) {
                axis.setTextAlign(Paint.Align.RIGHT);
                c.drawText(xl[last], left + w * last / (n - 1), getHeight() - 4 * dp, axis);
            }
        }
        // пороги
        for (int i = 0; i < lines.size(); i++) {
            double[] t = lines.get(i);
            float yy = y(t[0], lo, hi, top, h);
            thr.setColor((int) t[1]);
            Path p = new Path();
            p.moveTo(left, yy);
            p.lineTo(right, yy);
            c.drawPath(p, thr);
            String nm = lineNames.get(i);
            if (nm != null && !nm.isEmpty()) {
                axis.setTextAlign(Paint.Align.RIGHT);
                int old = axis.getColor();
                axis.setColor((int) t[1]);
                c.drawText(nm, right - 2 * dp, yy - 4 * dp, axis);
                axis.setColor(old);
            }
        }
        // линии
        for (int k = 0; k < d.length; k++) {
            int col = colors[k % colors.length];
            Path path = new Path(), area = new Path();
            boolean pen = false;
            float firstX = 0, lastX = 0;
            for (int i = 0; i < d[k].length; i++) {
                if (Double.isNaN(d[k][i])) { pen = false; continue; }
                float x = left + w * i / (n - 1), yy = y(d[k][i], lo, hi, top, h);
                if (pen) { path.lineTo(x, yy); area.lineTo(x, yy); }
                else {
                    path.moveTo(x, yy);
                    if (area.isEmpty()) { area.moveTo(x, bottom); firstX = x; }
                    area.lineTo(x, yy);
                }
                lastX = x;
                pen = true;
            }
            if (d.length == 1 && !area.isEmpty()) {
                area.lineTo(lastX, bottom);
                area.lineTo(firstX, bottom);
                area.close();
                fill.setShader(new LinearGradient(0, top, 0, bottom, Ui.alpha(col, 0x50), Ui.alpha(col, 0x00), Shader.TileMode.CLAMP));
                c.drawPath(area, fill);
            }
            line.setColor(col);
            c.drawPath(path, line);
        }
        // палец
        if (touch >= 0 && touch < n) {
            float x = left + w * touch / (n - 1);
            c.drawLine(x, top, x, bottom, cross);
            List<String> rows = new ArrayList<>();
            List<Integer> rc = new ArrayList<>();
            if (!Double.isNaN(xSpanSec)) { rows.add(clock(xSpanSec * touch / (n - 1))); rc.add(Ui.TEXT2); }
            else if (xl != null && touch < xl.length) { rows.add(xl[touch]); rc.add(Ui.TEXT2); }
            for (int k = 0; k < d.length; k++) {
                if (touch >= d[k].length || Double.isNaN(d[k][touch])) continue;
                int col = colors[k % colors.length];
                dot.setColor(col);
                c.drawCircle(x, y(d[k][touch], lo, hi, top, h), 3.5f * dp, dot);
                String nm = names != null && k < names.length && names[k] != null ? names[k] + " " : "";
                rows.add(nm + String.format(Locale.ROOT, fmt, d[k][touch]));
                rc.add(col);
            }
            float tw = 0;
            for (String s : rows) tw = Math.max(tw, tipText.measureText(s));
            float th = rows.size() * 15 * dp + 8 * dp;
            float tx = x + 8 * dp + tw + 16 * dp > right ? x - 8 * dp - tw - 16 * dp : x + 8 * dp;
            r.set(tx, top, tx + tw + 16 * dp, top + th);
            c.drawRoundRect(r, 8 * dp, 8 * dp, tip);
            for (int i = 0; i < rows.size(); i++) {
                tipText.setColor(rc.get(i) == Ui.TEXT2 ? Ui.TEXT2 : Ui.TEXT);
                if (rc.get(i) != Ui.TEXT2) {
                    dot.setColor(rc.get(i));
                    c.drawCircle(tx + 9 * dp, top + 4 * dp + (i + 0.5f) * 15 * dp + 2 * dp, 3 * dp, dot);
                }
                c.drawText(rows.get(i), tx + (rc.get(i) == Ui.TEXT2 ? 8 : 16) * dp, top + 4 * dp + (i + 1) * 15 * dp - 2 * dp, tipText);
            }
        }
    }

    private static float y(double v, double lo, double hi, float top, float h) {
        return (float) (top + h - h * (v - lo) / (hi - lo));
    }

    /** «Красивый» шаг сетки: 1, 2, 2.5, 5 × 10^n. */
    static double niceStep(double raw) {
        if (raw <= 0 || Double.isNaN(raw)) return 1;
        double e = Math.pow(10, Math.floor(Math.log10(raw)));
        double f = raw / e;
        double nice = f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10;
        return nice * e;
    }

    static String clock(double sec) {
        long s = Math.round(sec);
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int n = len();
        if (n < 2) return false;
        float left = lastLeft >= 0 ? lastLeft : 40 * dp, w = lastW > 0 ? lastW : getWidth() - left - 4 * dp;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                getParent().requestDisallowInterceptTouchEvent(true);
                touch = Math.max(0, Math.min(n - 1, Math.round((e.getX() - left) / w * (n - 1))));
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                touch = -1;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }
}
