package pt.mkmedia.obdscanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.Locale;

/** Круглый прибор: дуга 240°, цвет по зонам (норма / внимание / опасно), значение и подпись в центре. */
final class GaugeView extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valueP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();

    private String title = "", unit = "";
    private double min = 0, max = 100, value = Double.NaN, warn = Double.NaN, danger = Double.NaN;
    private int decimals = 0;

    GaugeView(Context c) {
        super(c);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeCap(Paint.Cap.ROUND);
        track.setColor(Ui.SURFACE2);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        tick.setColor(Ui.STROKE);
        valueP.setColor(Ui.TEXT);
        valueP.setTextAlign(Paint.Align.CENTER);
        valueP.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        unitP.setColor(Ui.TEXT2);
        unitP.setTextAlign(Paint.Align.CENTER);
    }

    void setup(String title, String unit, double min, double max, double warn, double danger, int decimals) {
        this.title = title;
        this.unit = unit;
        this.min = min;
        this.max = max > min ? max : min + 1;
        this.warn = warn;
        this.danger = danger;
        this.decimals = decimals;
        invalidate();
    }

    void setValue(double v) {
        value = v;
        postInvalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        setMeasuredDimension(width, (int) (width * 0.9f));
    }

    private int colorFor(double v) {
        if (!Double.isNaN(danger) && v >= danger) return Ui.RED;
        if (!Double.isNaN(warn) && v >= warn) return Ui.ORANGE;
        return Ui.CYAN;
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float stroke = w * 0.075f;
        float r = Math.min(w, h * 1.1f) / 2f - stroke;
        float cx = w / 2f, cy = h * 0.52f;
        box.set(cx - r, cy - r, cx + r, cy + r);
        track.setStrokeWidth(stroke);
        arc.setStrokeWidth(stroke);
        c.drawArc(box, 150, 240, false, track);
        if (!Double.isNaN(value)) {
            double f = Math.max(0, Math.min(1, (value - min) / (max - min)));
            arc.setColor(colorFor(value));
            c.drawArc(box, 150, (float) (240 * f), false, arc);
        }
        valueP.setTextSize(w * 0.17f);
        String v = Double.isNaN(value) ? "—" : String.format(Locale.ROOT, "%." + decimals + "f", value);
        c.drawText(v, cx, cy + w * 0.05f, valueP);
        unitP.setTextSize(w * 0.075f);
        c.drawText(unit, cx, cy + w * 0.15f, unitP);
        unitP.setTextSize(w * 0.07f);
        c.drawText(title, cx, h - w * 0.02f, unitP);
    }
}
