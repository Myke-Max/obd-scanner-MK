package pt.mkmedia.obdscanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import java.util.Locale;

/**
 * 3.14: поправки форсунок по цилиндрам — полосы от нуля влево (минус) и вправо (плюс), шкала ±5 мм³/такт,
 * светлая зона ±2 — норма Fiat на прогретом холостом (сервисная таблица, по fiatforum; уже в приложении).
 */
final class InjectorView extends View {
    static final double RANGE = 5, NORM = 2;
    private final double[] v = {Double.NaN, Double.NaN, Double.NaN, Double.NaN};
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), zone = new Paint(Paint.ANTI_ALIAS_FLAG),
            bar = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), mid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float d;
    private boolean warm;

    InjectorView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        track.setColor(Ui.SURFACE2);
        zone.setColor(Ui.alpha(Ui.GREEN, 0x22));
        mid.setColor(Ui.STROKE);
        mid.setStrokeWidth(d);
        txt.setTextSize(13 * d);
        txt.setColor(Ui.TEXT);
    }

    /** warm — мотор прогрет: тогда выход за ±2 красится оранжевым; на холодном — только сравнение, цвет нейтральный. */
    void set(double[] vals, boolean warm) {
        for (int i = 0; i < 4; i++) v[i] = vals[i];
        this.warm = warm;
        postInvalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), (int) (4 * 30 * d));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), row = 30 * d, label = 64 * d, valW = 58 * d;
        float x0 = label, x1 = w - valW, cx = (x0 + x1) / 2, half = (x1 - x0) / 2;
        for (int i = 0; i < 4; i++) {
            float y = i * row, by = y + row / 2 - 5 * d, bh = 10 * d;
            txt.setColor(Ui.TEXT2);
            txt.setTextAlign(Paint.Align.LEFT);
            c.drawText("Цил. " + (i + 1), 0, y + row / 2 + 5 * d, txt);
            r.set(x0, by, x1, by + bh);
            c.drawRoundRect(r, bh / 2, bh / 2, track);
            float z = (float) (half * NORM / RANGE);
            r.set(cx - z, by, cx + z, by + bh);
            c.drawRect(r, zone);
            c.drawLine(cx, by - 3 * d, cx, by + bh + 3 * d, mid);
            double val = v[i];
            String s = "—";
            if (!Double.isNaN(val)) {
                double cl = Math.max(-RANGE, Math.min(RANGE, val));
                float len = (float) (half * cl / RANGE);
                boolean out = Math.abs(val) > NORM;
                bar.setColor(!out ? Ui.GREEN : warm ? Ui.ORANGE : Ui.YELLOW);
                if (len >= 0) r.set(cx, by, cx + Math.max(len, 2 * d), by + bh);
                else r.set(cx + len, by, cx, by + bh);
                c.drawRoundRect(r, bh / 2, bh / 2, bar);
                s = String.format(Locale.ROOT, "%+.2f", val);
                txt.setColor(out ? bar.getColor() : Ui.TEXT);
            }
            txt.setTextAlign(Paint.Align.RIGHT);
            c.drawText(s, w, y + row / 2 + 5 * d, txt);
        }
    }
}
