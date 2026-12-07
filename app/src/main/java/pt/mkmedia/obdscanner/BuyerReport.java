package pt.mkmedia.obdscanner;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 3.10: отчёт для покупки машины в PDF: итог по каждой проверке (✓ / ⚠ / ✗ / не проверялось) и ниже всё подробно.
 * Итог — только из того, что приложение реально прочитало в этом подключении.
 */
final class BuyerReport {
    private BuyerReport() {}

    static final int OK = 2, WARN = 1, BAD = 0, NONE = -1;

    static final class Line {
        final int state;
        final String title, text;

        Line(int state, String title, String text) {
            this.state = state;
            this.title = title;
            this.text = text;
        }
    }

    static final class Input {
        List<String> stored, pending, permanent;   // null — не читались
        boolean mil;
        ObdParser.Readiness readiness;
        int year;
        List<AllModules.Module> modules;
        Checks.Mileage mileage;
        String hvVerdict;            // null — не проверялась
        List<EngineTest.Finding> engine;
        int batteryState = NONE;
        String battery = "";
    }

    static List<Line> summary(Input in) {
        List<Line> out = new ArrayList<>();
        if (in.stored == null) {
            out.add(new Line(NONE, "Ошибки двигателя", "не проверялось"));
        } else {
            int n = in.stored.size() + in.pending.size() + in.permanent.size();
            List<String> all = new ArrayList<>(in.stored);
            for (String c : in.pending) if (!all.contains(c)) all.add(c);
            for (String c : in.permanent) if (!all.contains(c)) all.add(c);
            out.add(new Line(in.mil ? BAD : n > 0 ? WARN : OK, "Ошибки двигателя",
                    (n == 0 ? "ошибок нет" : "ошибок: " + n + " (" + String.join(", ", all) + ")") + (in.mil ? " · горит лампа Check Engine" : "")));
        }
        if (in.readiness == null || in.readiness.supported == 0) {
            out.add(new Line(NONE, "Готовность и техосмотр", "не проверялось"));
        } else {
            Inspection.Result r = Inspection.check(in.readiness, in.mil, in.stored, in.permanent, in.year);
            int nr = in.readiness.notReady;
            out.add(new Line(r.state == Inspection.PASS ? OK : r.state == Inspection.RISK ? WARN : BAD, "Готовность и техосмотр",
                    "самопроверок завершено " + (in.readiness.supported - nr) + " из " + in.readiness.supported
                            + (nr >= 2 ? " — так бывает после недавнего стирания ошибок, спросите продавца" : "") + " · " + r.title().substring(2)));
        }
        if (in.modules == null) {
            out.add(new Line(NONE, "Все блоки (ABS, подушки, кузов…)", "не проверялось"));
        } else {
            int f = 0;
            List<String> with = new ArrayList<>();
            for (AllModules.Module m : in.modules) {
                f += m.faults.size();
                if (!m.faults.isEmpty()) with.add(m.name.isEmpty() ? String.format("%03X", m.tx) : m.name);
            }
            out.add(new Line(f > 0 ? WARN : OK, "Все блоки (ABS, подушки, кузов…)",
                    "блоков: " + in.modules.size() + (f == 0 ? " · ошибок нет" : " · ошибок: " + f + " (" + String.join(", ", with) + ")")));
        }
        if (in.mileage == null) {
            out.add(new Line(NONE, "Пробег и скрутка", "не проверялось"));
        } else {
            boolean w = !in.mileage.warnings.isEmpty();
            out.add(new Line(w ? BAD : in.mileage.current.isEmpty() ? NONE : OK, "Пробег и скрутка",
                    in.mileage.verdict.replaceFirst("^[✓⚠?✗]\\s*", "") + (w ? " — " + String.join("; ", in.mileage.warnings) : "")));
        }
        if (in.hvVerdict != null) {
            out.add(new Line(in.hvVerdict.startsWith("⚠") ? WARN : in.hvVerdict.startsWith("✓") ? OK : NONE, "Батарея гибрида",
                    in.hvVerdict.replaceFirst("^[✓⚠?]\\s*", "")));
        }
        if (in.engine == null) {
            out.add(new Line(NONE, "Тест двигателя на ходу", "не проводился"));
        } else {
            int bad = 0, warn = 0;
            List<String> t = new ArrayList<>();
            for (EngineTest.Finding f : in.engine) {
                if (f.level == 2) bad++;
                if (f.level == 1) warn++;
                if (f.level > 0) t.add(f.title);
            }
            out.add(new Line(bad > 0 ? BAD : warn > 0 ? WARN : OK, "Тест двигателя на ходу",
                    t.isEmpty() ? "скрытых неисправностей не найдено" : String.join("; ", t)));
        }
        out.add(new Line(in.batteryState, "Аккумулятор и стартер", in.battery.isEmpty() ? "не проверялось" : in.battery));
        return out;
    }

    /** Общий итог по строкам. */
    static String verdict(List<Line> lines) {
        int bad = 0, warn = 0, none = 0;
        for (Line l : lines) {
            if (l.state == BAD) bad++;
            else if (l.state == WARN) warn++;
            else if (l.state == NONE) none++;
        }
        if (bad > 0) return "✗ Серьёзные замечания: " + bad + (warn > 0 ? ", ещё на что смотреть: " + warn : "") + " — подробности ниже";
        if (warn > 0) return "⚠ Есть на что посмотреть: " + warn + " — подробности ниже";
        return "✓ Серьёзных замечаний нет" + (none > 0 ? " (не проверялось: " + none + ")" : "");
    }

    static String mark(int state) {
        return state == OK ? "✓" : state == WARN ? "⚠" : state == BAD ? "✗" : "—";
    }

    static String text(List<Line> lines) {
        StringBuilder sb = new StringBuilder("ИТОГ: ").append(verdict(lines)).append("\n");
        for (Line l : lines) sb.append(" ").append(mark(l.state)).append(" ").append(l.title).append(": ").append(l.text).append("\n");
        return sb.toString();
    }

    // ---------------- PDF ----------------

    private static final int W = 595, H = 842, M = 40;   // A4 в пунктах

    /** Куда рисуются страницы: PDF на телефоне, картинки — в автотесте (PDF в среде тестов не создаётся). */
    interface PageSink {
        Canvas begin(int n);

        void end();
    }

    static final class PdfSink implements PageSink {
        final PdfDocument doc = new PdfDocument();
        private PdfDocument.Page page;

        @Override
        public Canvas begin(int n) {
            page = doc.startPage(new PdfDocument.PageInfo.Builder(W, H, n).create());
            return page.getCanvas();
        }

        @Override
        public void end() {
            doc.finishPage(page);
            page = null;
        }
    }

    /** Страницы картинками (для автотеста). */
    static final class BitmapSink implements PageSink {
        final List<android.graphics.Bitmap> pages = new ArrayList<>();

        @Override
        public Canvas begin(int n) {
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(W, H, android.graphics.Bitmap.Config.ARGB_8888);
            pages.add(b);
            Canvas c = new Canvas(b);
            c.drawColor(Color.WHITE);
            return c;
        }

        @Override
        public void end() {
        }
    }

    /** 3.10.1: фирма владельца на бланке отчёта (по его просьбе). */
    static final String COMPANY = "Mykola Kolesnyk Unipessoal Lda";
    static final int NAVY = 0xFF14254A, ACCENT = 0xFF2F6FED, LIGHT = 0xFFF2F5FA, RULE = 0xFFD5DCE8;

    /** Шапка: машина и номер отчёта. */
    static final class Head {
        String car = "", sub = "", vin = "", km = "", date = "", number = "";
    }

    /** Логотип «MK»: тёмно-синий скруглённый квадрат, белые буквы, синяя полоска снизу. */
    static void logo(Canvas c, float x, float y, float size) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(NAVY);
        c.drawRoundRect(new android.graphics.RectF(x, y, x + size, y + size), size * 0.18f, size * 0.18f, p);
        p.setColor(ACCENT);
        c.drawRect(x + size * 0.2f, y + size * 0.78f, x + size * 0.8f, y + size * 0.84f, p);
        p.setColor(Color.WHITE);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setTextSize(size * 0.46f);
        p.setTextAlign(Paint.Align.CENTER);
        p.setLetterSpacing(-0.02f);
        c.drawText("MK", x + size / 2, y + size * 0.64f, p);
    }

    private static final class Pager {
        final PageSink sink;
        Canvas c;
        float y;
        int n;
        boolean open;
        final String number, version;

        Pager(PageSink sink, String number, String version) {
            this.sink = sink;
            this.number = number;
            this.version = version;
            next();
        }

        void next() {
            if (open) finish();
            c = sink.begin(++n);
            open = true;
            y = M;
            if (n > 1) {   // на следующих страницах — короткая шапка
                logo(c, M, 22, 20);
                c.drawText(COMPANY, M + 28, 36, paint(9, NAVY, true));
                TextPaint r = paint(8.5f, Color.GRAY, false);
                r.setTextAlign(Paint.Align.RIGHT);
                c.drawText("Отчёт № " + number, W - M, 36, r);
                rule(c, 50, RULE, 0.8f);
                y = 66;
            }
        }

        void finish() {
            rule(c, H - 34, RULE, 0.8f);
            TextPaint f = paint(7.5f, Color.GRAY, false);
            c.drawText(COMPANY + " · Отчёт № " + number, M, H - 22, f);
            f.setTextAlign(Paint.Align.RIGHT);
            c.drawText("Стр. " + n + " · OBD Сканер " + version, W - M, H - 22, f);
            sink.end();
            open = false;
        }

        void need(float h) {
            if (y + h > H - M - 10) next();
        }

        /** Абзац в колонке x…x+width; переносит на новую страницу по строкам. */
        void para(String s, TextPaint tp, float gapAfter) {
            para(s, tp, M, W - 2 * M, gapAfter);
        }

        void para(String s, TextPaint tp, float x, float width, float gapAfter) {
            StaticLayout l = new StaticLayout(s, tp, (int) width, Layout.Alignment.ALIGN_NORMAL, 1.15f, 0, false);
            for (int i = 0; i < l.getLineCount(); i++) {
                float lh = l.getLineBottom(i) - l.getLineTop(i);
                need(lh);
                c.drawText(s, l.getLineStart(i), l.getLineEnd(i), x, y - l.getLineTop(i) + l.getLineBaseline(i), tp);
                y += lh;
            }
            y += gapAfter;
        }

        float height(String s, TextPaint tp, float width) {
            return new StaticLayout(s, tp, (int) width, Layout.Alignment.ALIGN_NORMAL, 1.15f, 0, false).getHeight();
        }

        void section(String title) {
            need(40);
            y += 10;
            c.drawText(title.toUpperCase(java.util.Locale.ROOT), M, y + 10, paint(9.5f, ACCENT, true));
            y += 16;
            rule(c, y, ACCENT, 1.2f);
            y += 8;
        }
    }

    private static void rule(Canvas c, float y, int color, float w) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStrokeWidth(w);
        c.drawLine(M, y, W - M, y, p);
    }

    private static TextPaint paint(float size, int color, boolean bold) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setColor(color);
        if (bold) p.setTypeface(Typeface.DEFAULT_BOLD);
        return p;
    }

    static int color(int state) {
        return state == OK ? 0xFF1B8A3A : state == WARN ? 0xFFD07A00 : state == BAD ? 0xFFC62828 : 0xFF777777;
    }

    static String stateWord(int state) {
        return state == OK ? "В НОРМЕ" : state == WARN ? "ВНИМАНИЕ" : state == BAD ? "НЕИСПРАВНОСТЬ" : "НЕ ПРОВЕРЯЛОСЬ";
    }

    static void render(PageSink sink, Head h, List<Line> lines, String details, String version) {
        Pager pg = new Pager(sink, h.number, version);
        Canvas c = pg.c;
        // шапка бланка
        logo(c, M, M, 54);
        c.drawText(COMPANY, M + 66, M + 22, paint(15, NAVY, true));
        c.drawText("Отчёт о компьютерной диагностике автомобиля", M + 66, M + 40, paint(10, Color.DKGRAY, false));
        TextPaint rb = paint(10, NAVY, true);
        rb.setTextAlign(Paint.Align.RIGHT);
        TextPaint rs = paint(8.5f, Color.GRAY, false);
        rs.setTextAlign(Paint.Align.RIGHT);
        c.drawText("№ " + h.number, W - M, M + 14, rb);
        c.drawText(h.date, W - M, M + 28, rs);
        pg.y = M + 66;
        rule(c, pg.y, NAVY, 2f);
        pg.y += 14;

        // автомобиль — таблица
        pg.section("Автомобиль");
        String[][] car = {{"Марка и модель", h.car}, {"Данные", h.sub}, {"VIN", h.vin}, {"Пробег", h.km}, {"Дата проверки", h.date}};
        TextPaint k = paint(9.5f, Color.GRAY, false), v = paint(10, Color.BLACK, true);
        for (String[] r : car) {
            if (r[1] == null || r[1].isEmpty()) continue;
            float rh = Math.max(16, pg.height(r[1], v, W - 2 * M - 130) + 6);
            pg.need(rh);
            c = pg.c;
            c.drawText(r[0], M + 6, pg.y + 12, k);
            float y0 = pg.y;
            pg.y += 1;
            pg.para(r[1], v, M + 130, W - 2 * M - 130, 0);
            pg.y = Math.max(pg.y, y0 + rh);
            rule(pg.c, pg.y, RULE, 0.5f);
        }

        // итог — рамка с цветной полосой
        pg.section("Заключение");
        String verdict = verdict(lines);
        int vc = verdict.startsWith("✓") ? color(OK) : verdict.startsWith("⚠") ? color(WARN) : color(BAD);
        TextPaint vp = paint(12.5f, vc, true);
        float vh = pg.height(verdict, vp, W - 2 * M - 28) + 18;
        pg.need(vh);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(LIGHT);
        pg.c.drawRect(M, pg.y, W - M, pg.y + vh, bg);
        bg.setColor(vc);
        pg.c.drawRect(M, pg.y, M + 5, pg.y + vh, bg);
        float yv = pg.y;
        pg.y += 9;
        pg.para(verdict, vp, M + 18, W - 2 * M - 28, 0);
        pg.y = yv + vh + 4;

        // результаты по проверкам — таблица
        pg.section("Результаты проверок");
        float colState = W - M - 92;
        for (Line l : lines) {
            TextPaint t = paint(10.5f, Color.BLACK, true), d = paint(9.5f, Color.DKGRAY, false);
            float rh = pg.height(l.title, t, colState - M - 16) + pg.height(l.text, d, colState - M - 16) + 12;
            pg.need(rh);
            float y0 = pg.y;
            Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
            dot.setColor(color(l.state));
            pg.c.drawCircle(M + 5, y0 + 10, 3.5f, dot);
            TextPaint st = paint(8, color(l.state), true);
            st.setTextAlign(Paint.Align.RIGHT);
            pg.c.drawText(stateWord(l.state), W - M - 4, y0 + 13, st);
            pg.y += 3;
            pg.para(l.title, t, M + 16, colState - M - 16, 1);
            pg.para(l.text, d, M + 16, colState - M - 16, 0);
            pg.y = Math.max(pg.y, y0 + rh);
            rule(pg.c, pg.y - 3, RULE, 0.5f);
        }

        // подробные данные
        pg.section("Подробные данные");
        TextPaint mono = paint(8, 0xFF222222, false);
        mono.setTypeface(Typeface.MONOSPACE);
        for (String part : details.split("\n")) pg.para(part.isEmpty() ? " " : part, mono, 0);

        // подписи
        pg.need(90);
        pg.y += 30;
        TextPaint sg = paint(9, Color.DKGRAY, false);
        Paint ln = new Paint(Paint.ANTI_ALIAS_FLAG);
        ln.setColor(Color.GRAY);
        ln.setStrokeWidth(0.7f);
        float half = (W - 2 * M) / 2f;
        pg.c.drawLine(M, pg.y, M + half - 20, pg.y, ln);
        pg.c.drawLine(M + half + 20, pg.y, W - M, pg.y, ln);
        pg.c.drawText("Диагност (имя, подпись)", M, pg.y + 12, sg);
        pg.c.drawText("Клиент (имя, подпись)", M + half + 20, pg.y + 12, sg);
        pg.y += 30;
        pg.para("Отчёт составлен по данным электронных блоков автомобиля, прочитанным через разъём OBD; в автомобиль ничего не записывалось. "
                + "Заключение отражает состояние на момент проверки и не заменяет осмотр механиком.", paint(7.5f, Color.GRAY, false), 0);
        pg.finish();
    }

    static void writePdf(File out, Head h, List<Line> lines, String details, String version) throws IOException {
        PdfSink sink = new PdfSink();
        try {
            render(sink, h, lines, details, version);
            try (FileOutputStream fo = new FileOutputStream(out)) {
                sink.doc.writeTo(fo);
            }
        } finally {
            sink.doc.close();
        }
    }
}
