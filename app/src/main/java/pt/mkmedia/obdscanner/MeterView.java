package pt.mkmedia.obdscanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 3.14 (владелец: «в тестах просто текст — сделай современное приложение»): полоса прогресса, меняется на лету. */
final class MeterView extends View {
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private float fraction = 0;
    private final float dens;

    MeterView(Context c) {
        super(c);
        dens = c.getResources().getDisplayMetrics().density;
        bg.setColor(Ui.SURFACE2);
        fg.setColor(Ui.PRIMARY);
    }

    void set(double f, int color) {
        fraction = (float) (Double.isNaN(f) ? 0 : Math.max(0, Math.min(1, f)));
        fg.setColor(color);
        postInvalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), (int) (10 * dens));
    }

    @Override
    protected void onDraw(Canvas c) {
        float h = getHeight(), rad = h / 2;
        r.set(0, 0, getWidth(), h);
        c.drawRoundRect(r, rad, rad, bg);
        if (fraction > 0) {
            r.set(0, 0, Math.max(h, getWidth() * fraction), h);
            c.drawRoundRect(r, rad, rad, fg);
        }
    }
}
