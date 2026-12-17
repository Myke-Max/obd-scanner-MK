package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 3.5: проход по всем экранам с демо-машиной в среде Android (Robolectric): каждый экран открывается, фоновая работа
 * доходит до результата, приложение не падает. Снимки экранов печатаются в журнал сборки строками «SHOT имя часть base64»
 * — их можно собрать и посмотреть, как выглядит приложение.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w400dp-h860dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class UiWalkTest {
    private MainActivity a;

    private void idle(long ms) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        do {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(40);
        } while (System.currentTimeMillis() < end);
    }

    private static void collect(View v, StringBuilder sb) {
        if (v instanceof TextView) sb.append(((TextView) v).getText()).append('\n');
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), sb);
        }
    }

    private String text() {
        StringBuilder sb = new StringBuilder();
        collect(a.findViewById(android.R.id.content), sb);
        return sb.toString();
    }

    /** Ждать, пока на экране не появится один из текстов (или пройдёт время). */
    private String waitText(long ms, String... any) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            idle(150);
            String t = text();
            for (String x : any) if (t.toLowerCase().contains(x.toLowerCase())) return t;
        }
        return text();
    }

    private Object call(String name) throws Exception {
        Method m = MainActivity.class.getDeclaredMethod(name);
        m.setAccessible(true);
        return m.invoke(a);
    }

    private void go(String screen) throws Exception {
        Method go = MainActivity.class.getDeclaredMethod("go", Runnable.class);
        go.setAccessible(true);
        Method target = MainActivity.class.getDeclaredMethod(screen);
        target.setAccessible(true);
        go.invoke(a, (Runnable) () -> {
            try {
                target.invoke(a);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        idle(200);
    }

    private void back() throws InterruptedException {
        a.onBackPressed();
        idle(200);
    }

    private static View find(View v, String text) {
        if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = find(g.getChildAt(i), text);
                if (r != null) return r;
            }
        }
        return null;
    }

    /** Снимок отдельного окна (диалога). */
    private void shotView(String name, View v) {
        try {
            int w = Math.max(1, v.getWidth()), h = Math.max(1, v.getHeight());
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            c.drawColor(0xFF808080);
            v.draw(c);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.PNG, 100, bo);
            String s = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
            int part = 0;
            for (int i = 0; i < s.length(); i += 6000) {
                System.out.println("SHOT " + name + " " + (part++) + " " + s.substring(i, Math.min(s.length(), i + 6000)));
            }
            System.out.println("SHOT " + name + " END");
        } catch (Throwable t) {
            System.out.println("SHOT " + name + " FAILED " + t);
        }
    }

    private void shotBitmap(String name, Bitmap b) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, bo);
        String s = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
        int part = 0;
        for (int i = 0; i < s.length(); i += 6000) System.out.println("SHOT " + name + " " + (part++) + " " + s.substring(i, Math.min(s.length(), i + 6000)));
        System.out.println("SHOT " + name + " END");
    }

    /** Снимок: верхняя строка и всё содержимое экрана целиком (до 3000 точек). */
    private void shot(String name) {
        try {
            ViewGroup root = (ViewGroup) ((ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
            View bar = root.getChildAt(0);
            View content = ((ViewGroup) root.getChildAt(1)).getChildAt(0);
            int w = 400;
            int ws = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY);
            int hs = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            bar.measure(ws, hs);
            content.measure(ws, hs);
            int bh = bar.getMeasuredHeight(), ch = Math.min(3000, content.getMeasuredHeight());
            bar.layout(0, 0, w, bh);
            content.layout(0, 0, w, content.getMeasuredHeight());
            Bitmap b = Bitmap.createBitmap(w, bh + ch, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            c.drawColor(Ui.BG);
            bar.draw(c);
            c.translate(0, bh);
            content.draw(c);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.PNG, 100, bo);
            String s = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
            int part = 0;
            for (int i = 0; i < s.length(); i += 6000) {
                System.out.println("SHOT " + name + " " + (part++) + " " + s.substring(i, Math.min(s.length(), i + 6000)));
            }
            System.out.println("SHOT " + name + " END");
        } catch (Throwable t) {
            System.out.println("SHOT " + name + " FAILED " + t);
        }
    }

    @Test
    public void walkAllScreensWithDemoCar() throws Exception {
        LiveRelay.disabled = true;
        SimObd.delayMs = 8;   // как адаптер: без задержки «живые данные» заваливали экран обновлениями и тест не мог дождаться паузы
        a = Robolectric.buildActivity(MainActivity.class).setup().get();
        idle(300);
        assertTrue(text().contains("OBD Scanner"));
        shot("01_home_disconnected");

        call("connectDemo");
        String t = waitText(8000, "Демо-машина подключена", "Подключено: Демо-машина");
        idle(500);
        assertTrue(t, text().contains("Подключено: Демо-машина"));
        shot("02_home_demo");

        go("fullCheckScreen");
        t = waitText(120000, "Серьёзных замечаний нет", "Замечаний:");
        shot("03_full_check");
        assertTrue(t, t.contains("Серьёзных замечаний нет") || t.contains("Замечаний:"));
        back();

        String[][] screens = {
                {"dtcScreen", "Ошибки", "Найдено ошибок", "Ошибок нет"},
                {"allModulesScreen", "Все блоки", "Блоков найдено", "Найти блоки"},
                {"mileageScreen", "Пробег", "Пробег в блоках"},
                {"conditionScreen", "Узлы", "·"},
                {"hvScreen", "Батарея", "Ячейки", "ячейки"},
                {"modelDataScreen", "Данные модели", "Разделы"},
                {"readinessScreen", "Готовность", "готов"},
                {"freezeScreen", "Стоп-кадр", "Сохранён из-за ошибки", "Стоп-кадра нет"},
                {"infoScreen", "О машине", "VIN"},
                {"liveScreen", "Живые", "Двигатель"},
                {"gaugesScreen", "Приборы", "Приборы"},
                {"serviceScreen", "Сервис", "Сброс сервиса"},
                {"alarmsScreen", "Тревоги", "Перегрев"},
                {"tripsScreen", "Записи", "Записей пока нет", "КБ"},
                {"perfScreen", "Разгон", "Таймер разгона"},
                {"batteryScreen", "Аккумулятор", "Сейчас на разъёме"},
                {"mode06Screen", "Тесты", "тестов", "Не пройдено"},
                {"coldStartScreen", "Холодный запуск", "Начать"},
                {"testsScreen", "Тесты", "Холодный запуск"},
                {"dieselPhasesScreen", "Замеры дизеля", "Холостой"},
                {"reportScreen", "Отчёт", "ОТЧЁТ OBD"},
                {"historyScreen", "История", "ошибок", "История пуста"},
                {"garageScreen", "Гараж", "Добавить машину"},
                {"modelPickScreen", "Модель в базе", "Модель"},
                {"settingsScreen", "Настройки", "Telegram"},
                {"adapterScreen", "Адаптер", "Что работает с этим адаптером"},
                {"dpfScreen", "Фильтр и регенерация", "выжиг", "Нет данных"},
                {"dieselScreen", "Дизельный мотор", "стандарту", "не отдала"},
                {"engineTestScreen", "Тест двигателя", "Начать тест"},
                {"injectorScreen", "Проверка форсунок", "Холостой"},
                {"bridgeScreen", "Мост для AlfaOBD", "настоящим адаптером"},
        };
        int n = 4;
        for (String[] sc : screens) {
            go(sc[0]);
            String[] want = java.util.Arrays.copyOfRange(sc, 2, sc.length);
            t = waitText(30000, want);
            boolean ok = false;
            for (String x : want) if (t.toLowerCase().contains(x.toLowerCase())) ok = true;
            shot(String.format("%02d_%s", n++, sc[0]));
            assertTrue(sc[0] + " — нет ожидаемого текста " + java.util.Arrays.toString(want) + "\n" + t, ok);
            back();
        }
        // 3.6: описание кода марки; 3.8: экран подробностей кода (OBDex)
        go("dtcScreen");
        t = waitText(30000, "Найдено ошибок");
        assertTrue(t, t.contains("Air/Fuel Sensor Circuit Range Performance Bank 1 Sensor 1"));
        View code = find(a.findViewById(android.R.id.content), "P0171");
        assertTrue("нет карточки P0171", code != null);
        ((View) code.getParent().getParent()).performClick();
        idle(300);
        t = waitText(30000, "Частые причины");
        shot(String.format("%02d_code_screen", n++));
        String tl = t.toLowerCase();
        assertTrue(t, tl.contains("частые причины") && t.contains("System Too Lean Bank 1") && tl.contains("признаки") && t.contains("OBDex"));
        back();
        back();
        // 3.8: что умеет для машины — без подключения
        Garage.Car info = Garage.newCar();
        info.make = "Toyota";
        info.model = "Corolla";
        info.year = 2019;
        info.fuel = "Гибрид";
        info.engineL = 1.8;
        java.lang.reflect.Field ec = MainActivity.class.getDeclaredField("editCar");
        ec.setAccessible(true);
        ec.set(a, info);
        go("capabilityScreen");
        t = waitText(60000, "Чего приложение не делает");
        shot(String.format("%02d_capability", n++));
        assertTrue(t, t.contains("Модель в базе") && t.toLowerCase().contains("пробег в блоках") && t.contains("1.8 л"));
        back();
        // 3.7: тест двигателя по живым данным (шаги укорочены)
        MainActivity.engineStepMs = 2500;
        MainActivity.enginePrepMs = 300;
        go("engineTestScreen");
        waitText(5000, "Начать тест");
        View startBtn = find(a.findViewById(android.R.id.content), "▶  Начать тест");
        assertTrue("нет кнопки «Начать тест»", startBtn != null);
        startBtn.performClick();
        idle(1500);
        shot(String.format("%02d_engine_test_running", n++));
        t = waitText(90000, "Найдено:", "Скрытых неисправностей не найдено");
        shot(String.format("%02d_engine_test_result", n++));
        assertTrue(t, t.contains("Бедная смесь на холостом") && t.contains("Катализатор работает"));
        back();
        // 3.10: техосмотр на экране готовности (коды уже прочитаны)
        go("readinessScreen");
        t = waitText(30000, "По данным OBD", "Могут не пропустить", "Не пройдёт");
        shot(String.format("%02d_readiness_inspection", n++));
        assertTrue(t, t.contains("Техосмотр") || t.contains("ТЕХОСМОТР") || t.toLowerCase().contains("техосмотр"));
        back();
        // 3.10: запись поездки в живых данных
        go("liveScreen");
        waitText(10000, "Записать поездку");
        View rec = find(a.findViewById(android.R.id.content), "⏺  Записать поездку");
        assertTrue("нет кнопки записи", rec != null);
        rec.performClick();
        t = waitText(15000, "строк 5", "строк 6", "строк 7");
        shot(String.format("%02d_live_recording", n++));
        back();   // запись закрывается при уходе с экрана
        idle(1500);
        java.util.List<java.io.File> trips = TripLog.list(TripLog.dir(a.getFilesDir()));
        assertTrue("запись не сохранилась", !trips.isEmpty());
        java.lang.reflect.Field tf = MainActivity.class.getDeclaredField("tripFile");
        tf.setAccessible(true);
        tf.set(a, trips.get(0));
        go("tripScreen");
        t = waitText(10000, "Длительность");
        shot(String.format("%02d_trip", n++));
        assertTrue(t, t.contains("Длительность") && t.contains("макс"));
        back();
        // 3.10: напоминания о сервисе для машины из гаража
        Garage.Car mine = Garage.newCar();
        mine.make = "Toyota";
        mine.model = "Corolla";
        mine.fuel = "Бензин";
        Garage.save(a, mine);
        Garage.setCurrent(a, mine.id);
        ServicePlan.Plan sp = ServicePlan.load(a, mine);
        sp.nowKm = 120000;
        sp.items.get(0).everyKm = 15000;   // 3.12.4: регламента Toyota в приложении нет — срок вписывает владелец
        sp.items.get(0).lastKm = 106000;
        sp.items.get(0).lastTime = System.currentTimeMillis() - 100 * ServicePlan.DAY;
        ServicePlan.save(a, mine, sp);
        go("serviceScreen");
        t = waitText(5000, "Что и когда менять");
        shot(String.format("%02d_service_plan", n++));
        assertTrue(t, t.contains("через 1 000 км"));
        back();
        // 3.10: отчёт для покупки — страницы рисуются картинками (PDF в среде тестов не создаётся, на телефоне — тот же рисунок в PDF)
        BuyerReport.Head head = (BuyerReport.Head) call("buyerHead");
        BuyerReport.Input bin = (BuyerReport.Input) call("buyerInput");
        java.util.List<BuyerReport.Line> bl = BuyerReport.summary(bin);
        BuyerReport.BitmapSink bs = new BuyerReport.BitmapSink();
        BuyerReport.render(bs, head, bl, (String) call("buildReportText"), "тест");
        assertTrue("нет страниц отчёта", !bs.pages.isEmpty());
        System.out.println("ИТОГ ОТЧЁТА:\n" + BuyerReport.text(bl));
        for (int i = 0; i < Math.min(3, bs.pages.size()); i++) shotBitmap(String.format("%02d_buyer_pdf_page%d", n++, i + 1), bs.pages.get(i));
        // раздел данных модели
        go("modelDataScreen");
        waitText(10000, "Разделы");
        java.lang.reflect.Field f = MainActivity.class.getDeclaredField("sectionPath");
        f.setAccessible(true);
        f.set(a, "Engine");
        go("sectionScreen");
        t = waitText(60000, "Прочитано", "Блоки не ответили");
        shot(String.format("%02d_section_engine", n++));
        assertTrue(t, t.contains("Прочитано"));
        back();
        back();
        shot(String.format("%02d_home_after", n));
        Activity act = a;
        act.finish();
    }
}
