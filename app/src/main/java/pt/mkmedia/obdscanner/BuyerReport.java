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
                    in.mileage.verdict + (w ? " — " + String.join("; ", in.mileage.warnings) : "")));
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

    private static final class Pager {
        final PdfDocument doc = new PdfDocument();
        PdfDocument.Page page;
        Canvas c;
        float y;
        int n;
        final String footer;

        Pager(String footer) {
            this.footer = footer;
            try {
                next();
            } catch (RuntimeException e) {
                doc.close();
                throw e;
            }
        }

        void next() {
            if (page != null) finish();
            page = doc.startPage(new PdfDocument.PageInfo.Builder(W, H, ++n).create());
            c = page.getCanvas();
            y = M;
        }

        void finish() {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTextSize(8);
            p.setColor(Color.GRAY);
            c.drawText(footer + " · стр. " + n, M, H - 20, p);
            doc.finishPage(page);
            page = null;
        }

        /** Абзац; переносит на новую страницу по строкам. */
        void para(String s, TextPaint tp, float gapAfter) {
            StaticLayout l = new StaticLayout(s, tp, W - 2 * M, Layout.Alignment.ALIGN_NORMAL, 1.1f, 0, false);
            for (int i = 0; i < l.getLineCount(); i++) {
                float lh = l.getLineBottom(i) - l.getLineTop(i);
                if (y + lh > H - M) next();
                c.drawText(s, l.getLineStart(i), l.getLineEnd(i), M, y - l.getLineTop(i) + l.getLineBaseline(i), tp);
                y += lh;
            }
            y += gapAfter;
        }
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

    static void writePdf(File out, String car, String meta, List<Line> lines, String details, String footer) throws IOException {
        Pager pg = new Pager(footer);   // если создать страницу не вышло — документ закрывается в самом Pager
        try {
            pg.para("Отчёт о проверке машины", paint(20, Color.BLACK, true), 4);
            pg.para(car, paint(14, Color.BLACK, true), 2);
            pg.para(meta, paint(10, Color.DKGRAY, false), 12);
            String v = verdict(lines);
            pg.para(v, paint(14, v.startsWith("✓") ? color(OK) : v.startsWith("⚠") ? color(WARN) : color(BAD), true), 10);
            for (Line l : lines) {
                pg.para(mark(l.state) + "  " + l.title, paint(11.5f, color(l.state), true), 1);
                pg.para(l.text, paint(10, Color.DKGRAY, false), 6);
            }
            pg.y += 8;
            pg.para("Подробно", paint(14, Color.BLACK, true), 6);
            TextPaint mono = paint(8.5f, Color.BLACK, false);
            mono.setTypeface(Typeface.MONOSPACE);
            for (String part : details.split("\n")) pg.para(part.isEmpty() ? " " : part, mono, 0);
            pg.y += 10;
            pg.para("Приложение только читает данные машины. Итог — по данным OBD; осмотр мастером он не заменяет.",
                    paint(8.5f, Color.GRAY, false), 0);
            pg.finish();
            try (FileOutputStream fo = new FileOutputStream(out)) {
                pg.doc.writeTo(fo);
            }
        } finally {
            pg.doc.close();
        }
    }
}
