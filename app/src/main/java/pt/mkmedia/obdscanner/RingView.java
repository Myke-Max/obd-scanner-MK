package pt.mkmedia.obdscanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * 3.16: кольцо-индикатор (доля 0…1) с крупным значением и подписью в центре — для сводок: заполнение сажевого фильтра,
 * готовность, заряд, «сколько осталось до ТО».
 */
final class RingView extends View {
    private float fraction = 0;
    private int color = Ui.PRIMARY;
    private String value = "—", caption = "";
    private final float dp;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG),
            big = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final int sizeDp;

    RingView(Context c, int sizeDp) {
        super(c);
        this.sizeDp = sizeDp;
        dp = c.getResources().getDisplayMetrics().density;
        track.setStyle(Paint.Style.STROKE);
        track.setColor(Ui.SURFACE2);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        big.setColor(Ui.TEXT);
        big.setTextAlign(Paint.Align.CENTER);
        big.setFakeBoldText(true);
        small.setColor(Ui.TEXT2);
        small.setTextAlign(Paint.Align.CENTER);
    }

    /** f — доля (NaN — пусто), v — текст в центре, cap — подпись под ним. */
    void set(double f, int color, String v, String cap) {
        fraction = (float) (Double.isNaN(f) ? 0 : Math.max(0, Math.min(1, f)));
        this.color = color;
        value = v == null ? "—" : v;
        caption = cap == null ? "" : cap;
        postInvalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int s = (int) (sizeDp * dp);
        setMeasuredDimension(s, s);
    }

    @Override
    protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight()), sw = s * 0.09f;
        track.setStrokeWidth(sw);
        arc.setStrokeWidth(sw);
        arc.setColor(color);
        r.set(sw / 2 + dp, sw / 2 + dp, s - sw / 2 - dp, s - sw / 2 - dp);
        c.drawArc(r, 135, 270, false, track);
        if (fraction > 0) c.drawArc(r, 135, 270 * fraction, false, arc);
        big.setTextSize(s * (value.length() > 4 ? 0.2f : 0.25f));
        small.setTextSize(s * 0.095f);
        float cy = s / 2f + (caption.isEmpty() ? big.getTextSize() / 3 : big.getTextSize() / 6);
        c.drawText(value, s / 2f, cy, big);
        if (!caption.isEmpty()) c.drawText(caption, s / 2f, cy + small.getTextSize() * 1.5f, small);
    }
}
