package pt.mkmedia.obdscanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

/** Маленький график последних значений датчика (до 60 точек). */
final class SparkView extends View {
    private static final int N = 60;
    private final float[] data = new float[N];
    private int count = 0, head = 0;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path area = new Path();
    private int color = Ui.CYAN;

    SparkView(Context c) {
        super(c);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(c.getResources().getDisplayMetrics().density * 2f);
        line.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
    }

    void setColor(int c) {
        color = c;
    }

    synchronized void add(double v) {
        data[head] = (float) v;
        head = (head + 1) % N;
        if (count < N) count++;
        postInvalidate();
    }

    @Override
    protected synchronized void onDraw(Canvas c) {
        if (count < 2) return;
        float w = getWidth(), h = getHeight();
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            float v = data[(head - count + i + N) % N];
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
        }
        if (hi - lo < 1e-6f) {
            hi += 1;
            lo -= 1;
        }
        path.reset();
        area.reset();
        for (int i = 0; i < count; i++) {
            float v = data[(head - count + i + N) % N];
            float x = w * i / (N - 1);
            float y = h - 2 - (h - 4) * (v - lo) / (hi - lo);
            if (i == 0) {
                path.moveTo(x, y);
                area.moveTo(x, h);
                area.lineTo(x, y);
            } else {
                path.lineTo(x, y);
                area.lineTo(x, y);
            }
        }
        area.lineTo(w * (count - 1) / (N - 1), h);
        area.close();
        fill.setShader(new LinearGradient(0, 0, 0, h, Ui.alpha(color, 0x55), Ui.alpha(color, 0x00), Shader.TileMode.CLAMP));
        c.drawPath(area, fill);
        line.setColor(color);
        c.drawPath(path, line);
    }
}
