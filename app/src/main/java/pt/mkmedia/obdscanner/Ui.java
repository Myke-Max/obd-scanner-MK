package pt.mkmedia.obdscanner;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Оформление 3.0: тёмная тема, карточки, плитки, чипы, кнопки. Всё создаётся кодом (без XML). */
final class Ui {
    static final int BG = 0xFF0B0E14;
    static final int SURFACE = 0xFF151A23;
    static final int SURFACE2 = 0xFF1D2330;
    static final int STROKE = 0xFF283041;
    static final int TEXT = 0xFFE9EDF5;
    static final int TEXT2 = 0xFF8D95A8;
    static final int PRIMARY = 0xFF3D8BFF;
    static final int GREEN = 0xFF2ECC8F;
    static final int RED = 0xFFFF5A5F;
    static final int ORANGE = 0xFFFFA62B;
    static final int YELLOW = 0xFFFFD43B;
    static final int PURPLE = 0xFF9B7BFF;
    static final int CYAN = 0xFF22C3E6;
    static final int PINK = 0xFFFF6FB1;

    final Activity a;
    private final float density;

    Ui(Activity a) {
        this.a = a;
        this.density = a.getResources().getDisplayMetrics().density;
    }

    int dp(float v) {
        return (int) (v * density + 0.5f);
    }

    static int alpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    GradientDrawable rr(int fill, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(radiusDp));
        d.setColor(fill);
        return d;
    }

    GradientDrawable rrStroke(int fill, int stroke, float radiusDp) {
        GradientDrawable d = rr(fill, radiusDp);
        d.setStroke(dp(1), stroke);
        return d;
    }

    Drawable ripple(Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, null);
    }

    TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    TextView label(String s) {
        TextView t = text(s.toUpperCase(), 11.5f, TEXT2, true);
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(4), dp(18), 0, dp(8));
        return t;
    }

    LinearLayout vbox() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout hbox() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout card() {
        LinearLayout c = vbox();
        c.setBackground(rrStroke(SURFACE, STROKE, 18));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        return c;
    }

    static LinearLayout.LayoutParams match() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    LinearLayout.LayoutParams matchTop(float topDp) {
        LinearLayout.LayoutParams p = match();
        p.topMargin = dp(topDp);
        return p;
    }

    static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    /** Круглый значок с эмодзи на цветной подложке. */
    TextView badge(String icon, int color, float sizeDp) {
        TextView t = text(icon, sizeDp * 0.42f, TEXT, false);
        t.setGravity(Gravity.CENTER);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(alpha(color, 0x2E));
        t.setBackground(d);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return t;
    }

    TextView chip(String s, int color) {
        TextView t = text(s, 12f, color, true);
        t.setBackground(rr(alpha(color, 0x26), 20));
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        t.setSingleLine(true);
        return t;
    }

    /** Плитка на главном экране: значок, название, подпись. */
    View tile(String icon, String title, String sub, int color, Runnable onClick) {
        LinearLayout c = vbox();
        c.setBackground(ripple(rrStroke(SURFACE, STROKE, 18)));
        c.setPadding(dp(14), dp(14), dp(14), dp(14));
        c.setMinimumHeight(dp(112));
        c.addView(badge(icon, color, 40));
        TextView t = text(title, 15f, TEXT, true);
        t.setPadding(0, dp(10), 0, 0);
        c.addView(t);
        TextView s = text(sub, 12f, TEXT2, false);
        s.setMaxLines(2);
        s.setEllipsize(TextUtils.TruncateAt.END);
        s.setPadding(0, dp(2), 0, 0);
        c.addView(s);
        c.setOnClickListener(v -> onClick.run());
        return c;
    }

    /** Строка из двух плиток одинаковой ширины. */
    LinearLayout pair(View left, View right) {
        LinearLayout r = hbox();
        r.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams pl = weight(1);
        pl.rightMargin = dp(6);
        LinearLayout.LayoutParams pr = weight(1);
        pr.leftMargin = dp(6);
        r.addView(left, pl);
        if (right != null) r.addView(right, pr);
        else r.addView(new View(a), pr);
        LinearLayout.LayoutParams p = match();
        p.bottomMargin = dp(12);
        r.setLayoutParams(p);
        return r;
    }

    TextView button(String s, int color, boolean filled, Runnable onClick) {
        TextView b = text(s, 15f, filled ? 0xFFFFFFFF : color, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        b.setBackground(ripple(filled ? rr(color, 16) : rrStroke(alpha(color, 0x14), alpha(color, 0x80), 16)));
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    /** Строка «название … значение» в карточке. */
    LinearLayout kv(String k, String v, int vColor) {
        LinearLayout r = hbox();
        r.setPadding(0, dp(7), 0, dp(7));
        TextView kt = text(k, 14f, TEXT2, false);
        r.addView(kt, weight(1));
        TextView vt = text(v, 14f, vColor, true);
        vt.setGravity(Gravity.END);
        vt.setTextIsSelectable(true);
        r.addView(vt, weight(1.3f));
        return r;
    }

    View divider() {
        View v = new View(a);
        v.setBackgroundColor(STROKE);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        p.topMargin = dp(4);
        p.bottomMargin = dp(4);
        v.setLayoutParams(p);
        return v;
    }

    /** Строка списка: значок, заголовок, подпись, стрелка; нажимается. */
    View listRow(String icon, int color, String title, String sub, Runnable onClick) {
        LinearLayout r = hbox();
        r.setPadding(dp(14), dp(12), dp(14), dp(12));
        r.setBackground(ripple(rrStroke(SURFACE, STROKE, 16)));
        if (icon != null) {
            TextView b = badge(icon, color, 38);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(38), dp(38));
            bp.rightMargin = dp(12);
            r.addView(b, bp);
        }
        LinearLayout tx = vbox();
        tx.addView(text(title, 15f, TEXT, true));
        if (sub != null && !sub.isEmpty()) {
            TextView s = text(sub, 12.5f, TEXT2, false);
            s.setPadding(0, dp(2), 0, 0);
            tx.addView(s);
        }
        r.addView(tx, weight(1));
        if (onClick != null) {
            r.addView(text("›", 22f, TEXT2, false));
            r.setOnClickListener(v -> onClick.run());
        }
        LinearLayout.LayoutParams p = match();
        p.bottomMargin = dp(8);
        r.setLayoutParams(p);
        return r;
    }

    /** Полоса заполнения (например, оценка состояния). */
    View bar(float fraction, int color) {
        FrameLayout f = new FrameLayout(a);
        f.setBackground(rr(SURFACE2, 6));
        View fill = new View(a);
        fill.setBackground(rr(color, 6));
        f.addView(fill, new FrameLayout.LayoutParams(0, dp(8)));
        f.post(() -> {
            ViewGroup.LayoutParams lp = fill.getLayoutParams();
            lp.width = (int) (f.getWidth() * Math.max(0f, Math.min(1f, fraction)));
            fill.setLayoutParams(lp);
        });
        f.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
        return f;
    }

    // ---------------- 3.14: панели тестов (владелец: «просто текст — сделай современное приложение») ----------------

    /** Плитка показателя: подпись, крупное значение с единицей, строка пояснения, по желанию — график. */
    static final class Metric {
        LinearLayout view;
        TextView label, value, unit, sub;
        SparkView spark;

        void set(String v, String s) {
            value.setText(v);
            if (s != null) sub.setText(s);
        }
    }

    Metric metric(String label, String unit, int color, boolean withSpark) {
        Metric m = new Metric();
        LinearLayout c = vbox();
        c.setBackground(rrStroke(SURFACE, STROKE, 18));
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView l = text(label, 12f, TEXT2, true);
        l.setSingleLine(true);
        l.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(l);
        m.label = l;
        LinearLayout r = hbox();
        r.setGravity(Gravity.BOTTOM);
        m.value = text("—", 28f, color, true);
        m.value.setSingleLine(true);
        r.addView(m.value);
        m.unit = text(unit == null ? "" : " " + unit, 13f, TEXT2, false);
        m.unit.setPadding(0, 0, 0, dp(5));
        r.addView(m.unit);
        c.addView(r);
        m.sub = text("", 12f, TEXT2, false);
        m.sub.setSingleLine(true);
        m.sub.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(m.sub);
        if (withSpark) {
            m.spark = new SparkView(a);
            m.spark.setColor(color);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
            sp.topMargin = dp(6);
            c.addView(m.spark, sp);
        }
        m.view = c;
        return m;
    }

    /** Шаги теста: ✓ пройден, номер — текущий/впереди. Нажатие на шаг — выбрать его. */
    LinearLayout stepper(String[] names, int current, boolean[] done, java.util.function.IntConsumer onPick) {
        LinearLayout row = hbox();
        for (int i = 0; i < names.length; i++) {
            final int k = i;
            boolean cur = i == current;
            int col = done[i] ? GREEN : cur ? PRIMARY : TEXT2;
            LinearLayout st = vbox();
            st.setGravity(Gravity.CENTER_HORIZONTAL);
            st.setPadding(dp(4), dp(10), dp(4), dp(10));
            st.setBackground(ripple(cur ? rrStroke(alpha(PRIMARY, 0x1A), alpha(PRIMARY, 0x99), 16) : rrStroke(SURFACE, STROKE, 16)));
            TextView b = badge(done[i] ? "✓" : String.valueOf(i + 1), col, 32);
            b.setTextColor(col);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            st.addView(b);
            TextView t = text(names[i], 12.5f, cur ? TEXT : TEXT2, cur);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(6), 0, 0);
            st.addView(t);
            st.setOnClickListener(v -> onPick.accept(k));
            LinearLayout.LayoutParams p = weight(1);
            if (i > 0) p.leftMargin = dp(8);
            row.addView(st, p);
        }
        return row;
    }

    /** Шаги инструкции «1 · 2 · 3» — коротко, каждый с новой строки. */
    LinearLayout steps(String... lines) {
        LinearLayout c = vbox();
        for (int i = 0; i < lines.length; i++) {
            LinearLayout r = hbox();
            r.setGravity(Gravity.TOP);
            r.setPadding(0, dp(4), 0, dp(4));
            TextView n = badge(String.valueOf(i + 1), PRIMARY, 22);
            n.setTextColor(PRIMARY);
            n.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(dp(22), dp(22));
            np.rightMargin = dp(10);
            r.addView(n, np);
            r.addView(text(lines[i], 13.5f, TEXT, false), weight(1));
            c.addView(r);
        }
        return c;
    }
}
