package pt.mkmedia.obdscanner;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.hardware.usb.UsbManager;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.WindowManager;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialProber;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 3.0: новый интерфейс — главный экран с машиной и плитками, отдельные экраны (ошибки, живые данные, приборы,
 * готовность, стоп-кадр, сведения о машине, блоки и пробег, история, отчёт, настройки), «Гараж» с выбором машины.
 * Всё общение с адаптером — в одном фоновом потоке (worker), экран меняется только в потоке интерфейса.
 */
public class MainActivity extends Activity {

    private interface ObdTask {
        void run() throws Exception;
    }

    private Ui ui;
    private ObdConnection obd;
    private boolean connected = false;
    private String deviceName = "";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean liveRunning = false;

    // что уже известно о машине в этом подключении
    private String lastVin = "";
    private String protocol = "";
    private String voltage = "";
    private List<Integer> supportedPids = null;

    // результаты для отчёта
    private String lastDtcText = "";
    private String lastLiveText = "";
    /** 3.7: итог теста двигателя по живым данным (null — не проводился). */
    private List<EngineTest.Finding> engineFindings;
    private volatile boolean engineSkip, engineStop;
    private UsbSerialDriver pendingUsb;
    /** 3.8: код на экране подробностей; машина в «Что умеет для машины» (не сохраняется в гараж). */
    private String codeShown = "";
    private boolean infoMode;
    private BroadcastReceiver usbReceiver;
    private static final String USB_PERMISSION = "pt.mkmedia.obdscanner.USB_PERMISSION";
    private String lastScanText = "";
    private final Set<String> sessionAnomalies = new java.util.concurrent.CopyOnWriteArraySet<>();

    // последнее чтение ошибок
    private List<String> dtcStored = null, dtcPending = null, dtcPermanent = null;
    /** 3.17.2: коды из собственной памяти блока двигателя (UDS 19 02), которых нет в OBD 03/07/0A. */
    private List<String> dtcEcu = new ArrayList<>();
    /** 3.13.6: машина не ответила ни на один запрос ошибок (03/07/0A) — это не «ошибок нет». */
    private boolean dtcNoAnswer = false;
    /** 3.13.8 (владелец: «не понимаю, когда тест начался, закончился, когда нажимать следующий»): строка состояния замеров дизеля. */
    private String dieselStatus = "";
    private boolean milOn = false;
    private ObdParser.Readiness readiness = null;
    private String dtcExtra = "";
    private long dtcTime = 0;
    private List<AllModules.Module> modules = null;   // 3.1: ошибки всех блоков (CAN)
    // 3.5: проверки при покупке (результаты держатся до переподключения — экраны и отчёт берут их отсюда)
    private Checks.Mileage mileage = null;
    // 3.11: дизель — показатели одного чтения, выводы по этапам замеров, коротко для плитки
    private Map<String, ModelData.Value> dieselOnce = null;
    // 3.13: запись холодного запуска (ColdStart)
    private final List<ColdStart.Sample> coldSamples = new ArrayList<>();
    private volatile boolean coldRunning = false;
    // 3.15/3.16: фильтр и регенерация (монитор как VAG DPF)
    private final List<DpfMonitor.Sample> dpfSamples = new ArrayList<>();
    private volatile boolean dpfRunning = false;
    private volatile String dpfLastEvent = "";
    private String dpfNote = "";
    private final DpfMonitor.Tracker dpfTracker = new DpfMonitor.Tracker();
    private DpfMonitor.Sample dpfSnap;
    private TextView dpfStatusView, dpfStatusSub, dpfTimeView, dpfProgText;
    private RingView dpfRing;
    private LinearLayout dpfProgRow;
    private MeterView dpfProgMeter;
    private LineChart dpfChart;
    private Ui.Metric dpfTin, dpfTout, dpfSoot, dpfDp, dpfKm, dpfOil;
    private String coldNote = "";
    private TextView coldStatusView, coldNowView, coldTimeView, coldCoolView;
    private MeterView coldCoolMeter;
    private Ui.Metric coldRpm, coldRail, coldFuel, coldVolt;
    private InjectorView coldInj;
    private final Map<String, List<DieselCheck.Finding>> dieselPhases = new java.util.LinkedHashMap<>();
    private final Map<String, Double> dieselDp = new java.util.HashMap<>();
    private String dieselShort = "";
    private Map<String, List<ModelData.Value>> condition = null;
    private Checks.Hv hv = null;
    private final Map<String, List<ModelData.Value>> sectionValues = new HashMap<>();
    private String sectionPath = "";

    // экраны: стек для кнопки «Назад»; номер экрана — фоновые задачи не трогают чужой экран
    private final Deque<Runnable> stack = new ArrayDeque<>();
    private volatile int screen = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppLog.init(getFilesDir());
        AppLog.installCrashHandler();
        AppLog.log("=== Запуск приложения " + BuildConfig.VERSION_NAME + ". Android " + Build.VERSION.RELEASE + ", " + Build.MODEL + " ===");
        ui = new Ui(this);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        if (AppLog.consumeCrashFlag()) {
            toast("В прошлый раз приложение закрылось с ошибкой. Причина записана в журнал (Настройки → Отправить журнал).");
        }
        go(this::homeScreen);
    }

    // ============================== навигация ==============================

    private void go(Runnable s) {
        liveRunning = false;
        screen++;
        stack.push(s);
        s.run();
    }

    /** Перерисовать текущий экран (после фоновой задачи). */
    private void refresh() {
        Runnable top = stack.peek();
        if (top != null) top.run();
    }

    @Override
    public void onBackPressed() {
        if (stack.size() > 1) {
            liveRunning = false;
            screen++;
            stack.pop();
            refresh();
        } else {
            super.onBackPressed();
        }
    }

    /** Новая страница: верхняя строка (назад + заголовок) и прокручиваемое содержимое. */
    private LinearLayout page(String title, String action, Runnable onAction) {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);   // 3.7: включает только живые данные и тест
        LinearLayout root = ui.vbox();
        root.setBackgroundColor(Ui.BG);
        LinearLayout bar = ui.hbox();
        bar.setPadding(ui.dp(8), ui.dp(12), ui.dp(12), ui.dp(4));
        if (stack.size() > 1) {
            TextView back = ui.text("‹", 30f, Ui.TEXT, false);
            back.setPadding(ui.dp(10), 0, ui.dp(14), ui.dp(4));
            back.setOnClickListener(v -> onBackPressed());
            bar.addView(back);
        } else {
            bar.setPadding(ui.dp(20), ui.dp(16), ui.dp(12), ui.dp(4));
        }
        TextView t = ui.text(title, stack.size() > 1 ? 20f : 26f, Ui.TEXT, true);
        bar.addView(t, Ui.weight(1));
        if (action != null) {
            TextView a = ui.chip(action, Ui.PRIMARY);
            a.setOnClickListener(v -> onAction.run());
            bar.addView(a);
        }
        root.addView(bar);
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        LinearLayout content = ui.vbox();
        content.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(28));
        sc.addView(content);
        root.addView(sc, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        return content;
    }

    private void ui(Runnable r) {
        runOnUiThread(r);
    }

    /** Выполнить на экране s, только если пользователь всё ещё на нём. */
    private void onScreen(int s, Runnable r) {
        runOnUiThread(() -> {
            if (screen == s) r.run();
        });
    }

    private void toast(String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
    }

    private LinearLayout loadingCard(String text) {
        LinearLayout c = ui.card();
        LinearLayout r = ui.hbox();
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(ColorStateList.valueOf(Ui.PRIMARY));
        r.addView(pb, new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)));
        TextView t = ui.text(text, 14.5f, Ui.TEXT, false);
        t.setPadding(ui.dp(14), 0, 0, 0);
        r.addView(t, Ui.weight(1));
        c.addView(r);
        return c;
    }

    private TextView mono(String s) {
        TextView t = ui.text(s, 12.5f, Ui.TEXT, false);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        t.setLineSpacing(ui.dp(2), 1f);
        return t;
    }

    private boolean needConnection() {
        if (connected && obd != null) return true;
        new AlertDialog.Builder(this)
                .setTitle("Адаптер не подключён")
                .setMessage("Вставьте адаптер в разъём OBD, включите зажигание и подключитесь.")
                .setPositiveButton("Подключить", (d, w) -> onConnectClicked())
                .setNegativeButton("Отмена", null)
                .show();
        return false;
    }

    // ============================== главный экран ==============================

    private void homeScreen() {
        LinearLayout c = page("OBD Scanner", null, null);
        Garage.Car car = Garage.current(this);

        // машина
        LinearLayout carCard = ui.card();
        carCard.setBackground(ui.ripple(ui.rrStroke(Ui.SURFACE, Ui.STROKE, 20)));
        LinearLayout top = ui.hbox();
        top.addView(ui.badge("🚗", Ui.PRIMARY, 52));
        LinearLayout tx = ui.vbox();
        tx.setPadding(ui.dp(14), 0, 0, 0);
        tx.addView(ui.text(demoMode ? "Демо-машина" : car != null ? car.title() : "Выберите машину", 19f, Ui.TEXT, true));
        String sub = demoMode ? DEMO_MAKE + " " + DEMO_MODEL + " · " + DEMO_YEAR + " · эмулятор, не настоящая машина"
                : car != null ? car.subtitle() : "Гараж: добавьте машину вручную или по VIN";
        tx.addView(ui.text(sub.isEmpty() ? "Нажмите, чтобы указать год и топливо" : sub, 12.5f, Ui.TEXT2, false));
        top.addView(tx, Ui.weight(1));
        top.addView(ui.text("›", 24f, Ui.TEXT2, false));
        carCard.addView(top);
        if (car != null || demoMode) {
            LinearLayout chips = ui.hbox();
            chips.setPadding(0, ui.dp(10), 0, 0);
            if (car != null && !demoMode) {
                TextView sup = ui.chip("Что поддерживается ›", Ui.GREEN);
                sup.setOnClickListener(v -> showSupport(car));
                chips.addView(sup);
            }
            String file = modelFile();
            TextView mdl = ui.chip(file != null ? "📚 " + ModelData.titleOf(file) : "📚 Модель в базе ›", file != null ? Ui.CYAN : Ui.ORANGE);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2);
            mp.leftMargin = chips.getChildCount() > 0 ? ui.dp(8) : 0;
            if (!demoMode) mdl.setOnClickListener(v -> go(this::modelPickScreen));
            else mdl.setOnClickListener(null);
            chips.addView(mdl, mp);
            carCard.addView(chips);
        }
        carCard.setOnClickListener(v -> go(this::garageScreen));
        c.addView(carCard);

        // подключение
        LinearLayout conn = ui.card();
        LinearLayout cr = ui.hbox();
        TextView dot = ui.text("●", 14f, connected ? Ui.GREEN : Ui.RED, false);
        cr.addView(dot);
        TextView st = ui.text(connected ? "Подключено: " + deviceName : "Адаптер не подключён", 15f, Ui.TEXT, true);
        st.setPadding(ui.dp(8), 0, 0, 0);
        cr.addView(st, Ui.weight(1));
        conn.addView(cr);
        if (connected) {
            LinearLayout chips = ui.hbox();
            chips.setPadding(0, ui.dp(10), 0, 0);
            chips.addView(ui.chip(obd != null && obd.can ? "CAN" : "K-line", Ui.CYAN));
            if (obd != null && obd.info != null && !demoMode) {
                TextView ad = ui.chip("🔌 " + obd.transport + " ›", obd.info.modules() ? Ui.GREEN : Ui.ORANGE);
                ad.setOnClickListener(v -> go(this::adapterScreen));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
                p.leftMargin = ui.dp(8);
                chips.addView(ad, p);
            }
            if (!voltage.isEmpty()) {
                TextView v = ui.chip("🔋 " + voltage, voltageColor());
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
                p.leftMargin = ui.dp(8);
                chips.addView(v, p);
            }
            if (!lastVin.isEmpty()) {
                TextView v = ui.chip("VIN …" + lastVin.substring(Math.max(0, lastVin.length() - 6)), Ui.PURPLE);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
                p.leftMargin = ui.dp(8);
                chips.addView(v, p);
            }
            conn.addView(chips);
            if (!protocol.isEmpty()) {
                TextView pr = ui.text(protocol, 12f, Ui.TEXT2, false);
                pr.setPadding(0, ui.dp(8), 0, 0);
                conn.addView(pr);
            }
        } else {
            TextView hint = ui.text("Вставьте адаптер, включите зажигание (или заведите машину) и нажмите «Подключить».", 13f, Ui.TEXT2, false);
            hint.setPadding(0, ui.dp(6), 0, ui.dp(10));
            conn.addView(hint);
            conn.addView(ui.button("⚡  Подключить адаптер", Ui.PRIMARY, true, this::onConnectClicked));
        }
        c.addView(conn, ui.matchTop(12));

        // 3.16: сводка состояния — ошибки, напряжение, готовность, сажевый фильтр; нажатие открывает раздел
        if (connected) {
            LinearLayout sum = ui.card();
            LinearLayout sr = ui.hbox();
            int nErr = dtcStored == null ? -1 : dtcStored.size() + dtcPending.size() + dtcPermanent.size() + dtcEcu.size();
            sr.addView(homeCell(nErr < 0 ? "—" : nErr == 0 ? "✓" : String.valueOf(nErr), "ошибки",
                    nErr < 0 ? Ui.TEXT2 : nErr == 0 ? Ui.GREEN : Ui.RED, () -> { if (needConnection()) go(this::dtcScreen); }), Ui.weight(1));
            sr.addView(homeCell(voltage.isEmpty() ? "—" : voltage.replace("V", "").trim(), "вольт", voltage.isEmpty() ? Ui.TEXT2 : voltageColor(),
                    () -> { if (needConnection()) go(this::batteryScreen); }), Ui.weight(1));
            sr.addView(homeCell(readiness == null ? "—" : (readiness.supported - readiness.notReady) + "/" + readiness.supported, "готовность",
                    readiness == null ? Ui.TEXT2 : readiness.notReady == 0 ? Ui.GREEN : Ui.ORANGE, () -> { if (needConnection()) go(this::readinessScreen); }), Ui.weight(1));
            DpfMonitor.Sample ds = dpfSnap;
            if (ds != null && ds.canTell() || dpfRunning) {
                boolean act = dpfRunning ? dpfTracker.active : ds.regen();
                sr.addView(homeCell(act ? "🔥" : "✓", act ? "выжиг" : "фильтр", act ? Ui.RED : Ui.GREEN, () -> go(this::dpfScreen)), Ui.weight(1));
            }
            sum.addView(sr);
            c.addView(sum, ui.matchTop(12));
            c.addView(ui.button("🩺  Полная проверка машины", Ui.GREEN, true, () -> go(this::fullCheckScreen)), ui.matchTop(12));
            TextView fh = ui.text("Ошибки, все блоки, пробег и скрутка, состояние узлов и батареи — по шагам, с итогом и отчётом.", 12f, Ui.TEXT2, false);
            fh.setPadding(ui.dp(4), ui.dp(6), 0, 0);
            c.addView(fh);
        }

        // 3.13.1 (владелец: «всё по смыслу структурируй»): ошибки → тесты → состояние → покупка → данные в реальном времени → обслуживание → справка
        c.addView(ui.label("Ошибки"));
        c.addView(ui.pair(
                ui.tile("⚠️", "Ошибки двигателя", dtcSummaryShort(), Ui.RED, () -> { if (needConnection()) go(this::dtcScreen); }),
                ui.tile("🧩", "Ошибки всех блоков", "ABS, подушки, кузов, коробка и др. — и стирание", Ui.RED, () -> { if (needConnection()) go(this::allModulesScreen); })));
        c.addView(ui.pair(
                ui.tile("📸", "Стоп-кадр", "Данные машины в момент появления ошибки", Ui.ORANGE, () -> { if (needConnection()) go(this::freezeScreen); }),
                ui.tile("✅", "Готовность и техосмотр", readiness == null ? "Самопроверки двигателя · пройдёт ли техосмотр" : inspectionShort(), Ui.YELLOW, () -> { if (needConnection()) go(this::readinessScreen); })));

        c.addView(ui.label("Тесты"));
        c.addView(ui.tile("🧪", "Тесты", "Холодный запуск, тест двигателя, замеры дизеля, аккумулятор и стартер, разгон, самопроверки блока",
                Ui.GREEN, () -> go(this::testsScreen)));

        c.addView(ui.label("Состояние машины"));
        if (dpfRunning) {
            View dr = ui.listRow("🔥", Ui.RED, dpfTracker.active ? "Идёт выжиг сажевого фильтра" : "Слежение за сажевым фильтром",
                    dpfTracker.active ? "Не глушите мотор · открыть" : "Выжига сейчас нет · открыть", () -> go(this::dpfScreen));
            c.addView(dr);
        }
        c.addView(ui.tile("🧯", "Фильтр и регенерация", "Сажевый фильтр: состояние, идёт ли выжиг, слежение с уведомлением, история выжигов",
                Ui.RED, () -> { if (needConnection()) go(this::dpfScreen); }), ui.matchTop(0));
        c.addView(new View(this), new LinearLayout.LayoutParams(1, ui.dp(12)));
        c.addView(ui.pair(
                ui.tile("🛠", "Состояние узлов", "Сажевый фильтр, форсунки, масло, коробка, шины", Ui.ORANGE, () -> { if (needConnection()) go(this::conditionScreen); }),
                ui.tile("⛽", "Дизельный мотор", dieselShort.isEmpty() ? "Турбина, EGR, давление топлива, форсунки" : dieselShort,
                        Ui.ORANGE, () -> { if (needConnection()) go(this::dieselScreen); })));
        c.addView(ui.pair(
                ui.tile("🔋", "Батарея гибрида", "Ячейки, здоровье и заряд высоковольтной батареи", Ui.GREEN, () -> { if (needConnection()) go(this::hvScreen); }),
                ui.tile("ℹ️", "О машине", "VIN, блок, прошивка, стандарт", Ui.PURPLE, () -> { if (needConnection()) go(this::infoScreen); })));

        c.addView(ui.label("Проверка при покупке"));
        c.addView(ui.pair(
                ui.tile("📏", "Пробег и скрутка", mileage == null ? "Пробег в блоках, события, стирание ошибок" : mileage.verdict, Ui.CYAN, () -> { if (needConnection()) go(this::mileageScreen); }),
                ui.tile("🧬", "Глубокий поиск пробега", "Для старых машин (K-line) и поиск по всем адресам", Ui.PINK, () -> { if (needConnection()) go(this::scanScreen); })));
        c.addView(ui.button("📄  Отчёт для покупки (PDF)", Ui.PRIMARY, false, this::buyerPdf), ui.matchTop(4));

        c.addView(ui.label("Данные в реальном времени"));
        c.addView(ui.pair(
                ui.tile("📈", "Живые данные", "Датчики с графиками · запись поездки", Ui.GREEN, () -> { if (needConnection()) go(this::liveScreen); }),
                ui.tile("⏱", "Приборы", "Стрелочные приборы в реальном времени", Ui.CYAN, () -> { if (needConnection()) go(this::gaugesScreen); })));
        Alarms.Settings al = Alarms.load(this);
        c.addView(ui.pair(
                ui.tile("🎞", "Записи поездок", "Графики записанных поездок, файл CSV", Ui.PURPLE, () -> go(this::tripsScreen)),
                ui.tile("🚨", "Тревоги", al.on ? String.format(Locale.ROOT, "Вкл · перегрев от %.0f °C, зарядка ниже %.1f В", al.coolantMax, al.voltMin) : "Выключены", al.on ? Ui.RED : Ui.TEXT2, () -> go(this::alarmsScreen))));
        c.addView(ui.tile("📊", "Данные модели", "Всё, что знает база о вашей модели", Ui.CYAN, () -> { if (needConnection()) go(this::modelDataScreen); }), ui.matchTop(8));

        c.addView(ui.label("Обслуживание и отчёты"));
        c.addView(ui.pair(
                ui.tile("🔧", "Сервис и ТО", serviceShort(), Ui.ORANGE, () -> go(this::serviceScreen)),
                ui.tile("📋", "История", "Прошлые проверки и что изменилось", Ui.PRIMARY, () -> go(this::historyScreen))));
        c.addView(ui.pair(
                ui.tile("📤", "Отчёт", "Всё проверенное — одним текстом", Ui.GREEN, () -> go(this::reportScreen)),
                ui.tile("⚙️", "Настройки", "Telegram, заметки, журнал", Ui.TEXT2, () -> go(this::settingsScreen))));

        c.addView(ui.label("Справка"));
        c.addView(ui.pair(
                ui.tile("🔎", "Что умеет для машины", "Марка, модель, год, двигатель — ещё до подключения", Ui.PURPLE, this::capabilityStart),
                ui.tile("🔌", "Адаптер", "Что умеет ваш адаптер · Bluetooth, Wi‑Fi, USB", Ui.CYAN, () -> go(this::adapterScreen))));

        TextView ver = ui.text("Версия " + BuildConfig.VERSION_NAME + " · MK Media", 11.5f, Ui.TEXT2, false);
        ver.setGravity(Gravity.CENTER);
        ver.setPadding(0, ui.dp(10), 0, 0);
        c.addView(ver);
    }

    /** 3.16: ячейка сводки на главном экране: крупное значение, подпись, нажатие. */
    private View homeCell(String value, String caption, int color, Runnable onClick) {
        LinearLayout v = ui.vbox();
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setPadding(0, ui.dp(4), 0, ui.dp(4));
        v.setBackground(ui.ripple(ui.rr(0x00000000, 12)));
        TextView t = ui.text(value, 22f, color, true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        v.addView(t);
        TextView cp = ui.text(caption, 11.5f, Ui.TEXT2, false);
        cp.setGravity(Gravity.CENTER);
        v.addView(cp);
        v.setOnClickListener(x -> onClick.run());
        return v;
    }

    private int voltageColor() {
        try {
            double v = Double.parseDouble(voltage.replace("V", "").replace(",", ".").trim());
            if (v < 11.8) return Ui.RED;
            if (v < 12.3) return Ui.ORANGE;
            return Ui.GREEN;
        } catch (NumberFormatException e) {
            return Ui.TEXT2;
        }
    }

    private String dtcSummaryShort() {
        if (dtcStored == null) return "Прочитать и расшифровать коды, стереть";
        int n = dtcStored.size() + dtcPending.size() + dtcPermanent.size() + dtcEcu.size();
        if (n == 0 && dtcNoAnswer) return "Машина не ответила — обновить";
        return n == 0 ? "Ошибок нет ✓" : "Найдено: " + n;
    }

    // ============================== подключение ==============================

    private void onConnectClicked() {
        if (Build.VERSION.SDK_INT >= 31) {
            List<String> missing = new ArrayList<>();
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                missing.add(Manifest.permission.BLUETOOTH_CONNECT);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
                missing.add(Manifest.permission.BLUETOOTH_SCAN);
            if (!missing.isEmpty()) {
                requestPermissions(missing.toArray(new String[0]), 1);
                return;
            }
        }
        chooseDevice();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == 1) {
            boolean ok = true;
            for (int r : res) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
            if (ok) chooseDevice();
            else toast("Нужно разрешение «Устройства поблизости» — без него Bluetooth не работает.");
        } else if (code == 2) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) startBle();
            else toast("Без разрешения на местоположение Android до 12 версии не ищет устройства Bluetooth LE.");
        }
    }

    /**
     * 3.14 (владелец: «меню Bluetooth напихано всё подряд — ничего не понятно»): экран подключения. Сверху — последний адаптер
     * одной кнопкой, дальше — только адаптеры OBD из связанных устройств (наушники и прочее спрятаны), внизу — другие способы.
     */
    private void chooseDevice() {
        showAllBt = false;
        go(connectPage);
    }

    private final Runnable connectPage = this::connectScreen;

    /** После подключения — уйти с экрана подключения туда, откуда пришли. */
    private void leaveConnectPage() {
        if (stack.peek() == connectPage && stack.size() > 1) {
            stack.pop();
            screen++;
        }
    }

    private boolean showAllBt = false;

    @android.annotation.SuppressLint("MissingPermission")
    private void connectScreen() {
        LinearLayout c = page("Подключение", null, null);
        BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
        List<BluetoothDevice> obdList = new ArrayList<>(), other = new ArrayList<>();
        BluetoothDevice last = null;
        String lastAddr = prefs().getString("last_bt_addr", "");
        boolean btOn = ad != null && ad.isEnabled();
        AppLog.log("Экран подключения: Bluetooth " + (ad == null ? "нет в телефоне" : btOn ? "включён" : "выключен"));
        watchBluetooth();
        if (btOn) {
            try {
                for (BluetoothDevice d : ad.getBondedDevices()) {
                    if (d.getAddress().equals(lastAddr)) last = d;
                    else if (looksLikeObd(d)) obdList.add(d);
                    else other.add(d);
                }
            } catch (SecurityException e) {
                AppLog.log("Bluetooth: нет разрешения на список устройств: " + e.getMessage());
            }
        }
        if (!btOn) {
            LinearLayout w = ui.card();
            w.addView(ui.text("Bluetooth выключен", 16f, Ui.ORANGE, true));
            TextView wt = ui.text("Включите его — список адаптеров появится здесь сам.", 13f, Ui.TEXT2, false);
            wt.setPadding(0, ui.dp(2), 0, ui.dp(12));
            w.addView(wt);
            if (ad != null) w.addView(ui.button("Включить Bluetooth", Ui.PRIMARY, true, () -> {
                try {
                    startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 5);
                } catch (RuntimeException e) {
                    AppLog.log("Bluetooth: не открылось включение: " + e);
                    toast("Включите Bluetooth в шторке телефона.");
                }
            }));
            c.addView(w);
        }
        if (last != null) {
            final BluetoothDevice ld = last;
            c.addView(ui.label("Последний адаптер"));
            LinearLayout card = ui.card();
            card.addView(ui.text(nameOf(ld), 18f, Ui.TEXT, true));
            TextView sub = ui.text("Bluetooth · " + ld.getAddress(), 12.5f, Ui.TEXT2, false);
            sub.setPadding(0, ui.dp(2), 0, ui.dp(12));
            card.addView(sub);
            card.addView(ui.button("Подключить", Ui.PRIMARY, true, () -> connect(ld)));
            c.addView(card);
        }
        if (btOn) {
            c.addView(ui.label(last != null ? "Другие адаптеры OBD" : "Адаптеры OBD"));
            if (obdList.isEmpty()) {
                c.addView(ui.text(last != null ? "Других адаптеров OBD среди связанных нет."
                        : "Среди связанных устройств адаптера OBD не видно. Свяжите адаптер в настройках Bluetooth телефона (PIN обычно 1234 "
                        + "или 0000) или посмотрите все устройства ниже.", 13f, Ui.TEXT2, false));
            }
            for (BluetoothDevice d : obdList) {
                long okAt = prefs().getLong("bt_ok_" + d.getAddress(), 0);
                c.addView(ui.listRow("🔵", Ui.PRIMARY, nameOf(d), okAt > 0 ? "подключался " + HistoryStore.date(okAt) : "ещё не подключался",
                        () -> connect(d)));
            }
            if (!other.isEmpty()) {
                if (showAllBt) {
                    c.addView(ui.label("Остальные устройства Bluetooth"));
                    for (BluetoothDevice d : other) c.addView(ui.listRow(null, Ui.TEXT2, nameOf(d), d.getAddress(), () -> connect(d)));
                } else {
                    c.addView(ui.listRow(null, Ui.TEXT2, "Показать остальные устройства (" + other.size() + ")",
                            "Наушники, часы и прочее — если адаптер называется необычно", () -> {
                                showAllBt = true;
                                refresh();
                            }));
                }
            }
        }
        c.addView(ui.label("Другие способы"));
        c.addView(ui.listRow("📶", Ui.CYAN, "Bluetooth LE", "Адаптер не в списке связанных (например OBDLink CX)", this::startBle));
        c.addView(ui.listRow("📡", Ui.PURPLE, "Wi‑Fi", "Адаптер со своей сетью Wi‑Fi", this::askWifi));
        c.addView(ui.listRow("🔌", Ui.ORANGE, "USB-кабель", "Через переходник OTG", this::chooseUsb));
        c.addView(ui.listRow("🧪", Ui.GREEN, "Демо-машина", "Попробовать без машины", this::connectDemo));
    }

    @android.annotation.SuppressLint("MissingPermission")
    private static String nameOf(BluetoothDevice d) {
        try {
            return d.getName() != null ? d.getName() : "Без имени";
        } catch (SecurityException e) {
            return "Без имени";
        }
    }

    private void chooseClassic() {
        BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
        if (ad == null || !ad.isEnabled()) {
            toast("Bluetooth выключен — включите его в настройках телефона.");
            return;
        }
        List<BluetoothDevice> list = new ArrayList<>(ad.getBondedDevices());
        list.sort((x, y) -> Boolean.compare(looksLikeObd(y), looksLikeObd(x)));
        if (list.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Нет связанных адаптеров")
                    .setMessage("Свяжите адаптер в настройках Bluetooth телефона (PIN обычно 1234 или 0000). Если адаптер там не находится — он, скорее всего, Bluetooth LE: выберите этот способ.")
                    .setPositiveButton("Понятно", null).show();
            return;
        }
        String[] names = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            BluetoothDevice d = list.get(i);
            names[i] = (d.getName() != null ? d.getName() : "Без имени") + "\n" + d.getAddress();
        }
        new AlertDialog.Builder(this).setTitle("Выберите адаптер")
                .setItems(names, (dlg, i) -> connect(list.get(i))).show();
    }

    private void startBle() {
        if (Build.VERSION.SDK_INT < 31 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 2);
            return;
        }
        BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
        BluetoothLeScanner sc = ad != null && ad.isEnabled() ? ad.getBluetoothLeScanner() : null;
        if (sc == null) {
            toast("Bluetooth выключен — включите его в настройках телефона.");
            return;
        }
        Map<String, BluetoothDevice> found = new LinkedHashMap<>();
        ScanCallback cb = new ScanCallback() {
            @Override
            public void onScanResult(int type, ScanResult r) {
                BluetoothDevice d = r.getDevice();
                if (d.getName() != null) synchronized (found) { found.put(d.getAddress(), d); }
            }

            @Override
            public void onScanFailed(int code) {
                AppLog.log("Bluetooth LE: поиск не запустился, код " + code);
            }
        };
        AlertDialog wait = new AlertDialog.Builder(this).setTitle("Bluetooth LE")
                .setMessage("Ищу адаптеры рядом… 6 секунд. Зажигание должно быть включено.").setCancelable(false).show();
        try {
            sc.startScan(cb);
        } catch (RuntimeException e) {
            AppLog.logError("поиск Bluetooth LE", e);
            wait.dismiss();
            toast("Поиск Bluetooth LE не запустился: " + e.getMessage());
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                sc.stopScan(cb);
            } catch (RuntimeException e) {
                AppLog.log("Bluetooth LE: остановка поиска: " + e);
            }
            wait.dismiss();
            List<BluetoothDevice> list;
            synchronized (found) { list = new ArrayList<>(found.values()); }
            list.sort((x, y) -> Boolean.compare(looksLikeObd(y), looksLikeObd(x)));
            AppLog.log("Bluetooth LE: найдено устройств " + list.size());
            if (list.isEmpty()) {
                new AlertDialog.Builder(this).setTitle("Адаптеры не найдены")
                        .setMessage("Рядом нет устройств Bluetooth LE. Проверьте, что адаптер вставлен и горит, зажигание включено; адаптер не должен быть подключён к другому телефону.")
                        .setPositiveButton("Понятно", null).show();
                return;
            }
            String[] names = new String[list.size()];
            for (int i = 0; i < list.size(); i++) names[i] = list.get(i).getName() + "\n" + list.get(i).getAddress();
            new AlertDialog.Builder(this).setTitle("Выберите адаптер (Bluetooth LE)").setItems(names, (d, i) -> {
                BluetoothDevice dev = list.get(i);
                connectWith(dev.getName(), c -> BleLink.connect(this, dev, c),
                        "Адаптер должен быть рядом и не подключён к другому телефону или приложению.");
            }).show();
        }, 6000);
    }

    private void askWifi() {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(prefs().getString("wifi_addr", "192.168.0.10:35000"));
        LinearLayout box = ui.vbox();
        box.setPadding(ui.dp(20), ui.dp(4), ui.dp(20), 0);
        box.addView(e);
        new AlertDialog.Builder(this).setTitle("Wi‑Fi адаптер")
                .setMessage("Сначала подключите телефон к сети Wi‑Fi адаптера в настройках телефона. Адрес и порт — в инструкции адаптера (чаще всего 192.168.0.10:35000).")
                .setView(box)
                .setPositiveButton("Подключить", (d, w) -> {
                    String a = e.getText().toString().trim();
                    String host = a;
                    int port = 35000;
                    int k = a.lastIndexOf(':');
                    if (k > 0) {
                        host = a.substring(0, k);
                        try {
                            port = Integer.parseInt(a.substring(k + 1));
                        } catch (NumberFormatException ex) {
                            toast("Порт должен быть числом, например 35000");
                            return;
                        }
                    }
                    prefs().edit().putString("wifi_addr", a).apply();
                    final String h = host;
                    final int pt = port;
                    connectWith("Wi‑Fi " + h, c -> WifiLink.connect(this, c, h, pt),
                            "Телефон должен быть подключён к сети Wi‑Fi адаптера, адрес и порт — как в инструкции.");
                })
                .setNegativeButton("Отмена", null).show();
    }

    private void chooseUsb() {
        UsbManager m = (UsbManager) getSystemService(Context.USB_SERVICE);
        List<UsbSerialDriver> drivers = m == null ? new ArrayList<>() : UsbSerialProber.getDefaultProber().findAllDrivers(m);
        if (drivers.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("USB-адаптер не найден")
                    .setMessage("Подключите адаптер кабелем через переходник OTG. Если он уже подключён — чип адаптера не опознан: пришлите журнал (Настройки → Отправить журнал) и название адаптера.")
                    .setPositiveButton("Понятно", null).show();
            return;
        }
        if (drivers.size() == 1) {
            usbPick(drivers.get(0));
            return;
        }
        String[] names = new String[drivers.size()];
        for (int i = 0; i < drivers.size(); i++) {
            UsbSerialDriver d = drivers.get(i);
            names[i] = (d.getDevice().getProductName() != null ? d.getDevice().getProductName() : "USB-устройство")
                    + "\n" + d.getClass().getSimpleName().replace("SerialDriver", "");
        }
        new AlertDialog.Builder(this).setTitle("Выберите USB-адаптер").setItems(names, (dl, i) -> usbPick(drivers.get(i))).show();
    }

    private void usbPick(UsbSerialDriver d) {
        UsbManager m = (UsbManager) getSystemService(Context.USB_SERVICE);
        String name = d.getDevice().getProductName() != null ? d.getDevice().getProductName() : "USB-адаптер";
        if (m.hasPermission(d.getDevice())) {
            connectWith(name, c -> UsbLink.connect(this, d, c), "Кабель и переходник OTG вставлены плотно, зажигание включено.");
            return;
        }
        pendingUsb = d;
        if (usbReceiver == null) {
            usbReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent i) {
                    UsbSerialDriver p = pendingUsb;
                    pendingUsb = null;
                    if (p == null || !USB_PERMISSION.equals(i.getAction())) return;
                    if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) usbPick(p);
                    else toast("Без разрешения Android не даёт работать с USB-адаптером.");
                }
            };
            IntentFilter f = new IntentFilter(USB_PERMISSION);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(usbReceiver, f);
        }
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, new Intent(USB_PERMISSION).setPackage(getPackageName()),
                Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        m.requestPermission(d.getDevice(), pi);
    }

    private void connectDemo() {
        liveRunning = false;
        worker.submit(() -> {
            if (obd != null) obd.close();
            SimObd.modelFile = DEMO_FILE;
            obd = new SimObd();
            demoMode = true;
            connected = true;
            deviceName = "Демо-машина";
            lastVin = SimObd.VIN;
            supportedPids = null;
            dtcStored = dtcPending = dtcPermanent = null;
        dtcEcu = new ArrayList<>();
            readiness = null;
            resetChecks();
            lastDtcText = lastLiveText = lastScanText = dtcExtra = "";
            sessionAnomalies.clear();
            EcuScanner.lastClusterKm = -1;
            try {
                voltage = obd.send("ATRV", 1500);
                protocol = obd.send("ATDP", 1500).replace("AUTO,", "").trim();
                obd.info = AdapterProbe.probe(obd);
            } catch (IOException ignored) {
            }
            AppLog.log("Подключена демо-машина");
            ui(() -> {
                StringBuilder sb = new StringBuilder("Это программа-эмулятор, не настоящая машина. На ней можно проверить:\n");
                for (String x : SimObd.covers()) sb.append("• ").append(x).append("\n");
                new AlertDialog.Builder(this).setTitle("🧪 Демо-машина подключена").setMessage(sb.toString().trim())
                        .setPositiveButton("Понятно", null).show();
                leaveConnectPage();
                refresh();
            });
        });
    }

    private boolean looksLikeObd(BluetoothDevice d) {
        String n = d.getName();
        if (n == null) return false;
        n = n.toUpperCase(Locale.ROOT);
        return n.contains("OBD") || n.contains("ELM") || n.contains("VLINK") || n.contains("STN") || n.contains("VGATE");
    }

    private interface ConnectFn {
        void run(ObdConnection c) throws Exception;
    }

    private volatile String pendingBtAddr = "";

    private void connect(BluetoothDevice dev) {
        // 3.17.2 (журнал 17.12 12:23–12:24: дважды по 20 с пытался подключиться к «OBDLink MX» — его нет в машине, работает
        // «OBDLink MX+ 94014»): последний адаптер запоминается только после удачного подключения
        pendingBtAddr = dev.getAddress();
        connectWith(dev.getName() != null ? dev.getName() : dev.getAddress(), c -> c.connect(dev),
                "Адаптер связан с телефоном в настройках Bluetooth.");
    }

    /** Подключение любым способом (fn), затем общая настройка, проверка адаптера и VIN. hint — что проверить при неудаче. */
    private void connectWith(String name, ConnectFn fn, String hint) {
        liveRunning = false;
        lastVin = "";
        protocol = "";
        voltage = "";
        supportedPids = null;
        dtcStored = dtcPending = dtcPermanent = null;
        dtcEcu = new ArrayList<>();
        readiness = null;
        lastDtcText = lastLiveText = lastScanText = dtcExtra = "";
        resetChecks();
        sessionAnomalies.clear();
        EcuScanner.lastClusterKm = -1; // пробег прошлой машины не должен попасть к новой
        deviceName = name;
        AlertDialog wait = new AlertDialog.Builder(this).setTitle("Подключение")
                .setMessage("Подключаюсь к " + deviceName + "… До 15 секунд.").setCancelable(false).show();
        worker.submit(() -> {
            try {
                if (obd != null) obd.close();
                ObdConnection c = new ObdConnection();
                fn.run(c);
                try {
                    c.info = AdapterProbe.probe(c);
                } catch (IOException e) {
                    AppLog.logError("проверка адаптера", e);
                }
                obd = c;
                demoMode = false;
                connected = true;
                if (!pendingBtAddr.isEmpty()) {
                    prefs().edit().putString("last_bt_addr", pendingBtAddr)
                            .putLong("bt_ok_" + pendingBtAddr, System.currentTimeMillis()).apply();
                    pendingBtAddr = "";
                }
                voltage = obd.send("ATRV", 1500).replace(">", "").trim();
                protocol = obd.send("ATDP", 1500).replace(">", "").replace("AUTO,", "").trim();
                if (c.carResponding) {
                    String vin = readVin();
                    if (VehicleCatalog.validVin(vin)) lastVin = vin;
                    ui(this::matchCarByVin);
                }
                ui(() -> {
                    wait.dismiss();
                    leaveConnectPage();
                    if (!c.carResponding) {
                        new AlertDialog.Builder(this).setTitle("Машина не отвечает")
                                .setMessage("Адаптер подключён, но машина молчит. Включите зажигание до упора (должна загореться приборная панель) или заведите двигатель и подключитесь снова.")
                                .setPositiveButton("Понятно", null).show();
                    }
                    refresh();
                });
            } catch (Exception e) {
                AppLog.logError("подключение", e);
                connected = false;
                ui(() -> {
                    wait.dismiss();
                    new AlertDialog.Builder(this).setTitle("Не удалось подключиться")
                            .setMessage(e.getMessage() + "\n\nПроверьте: зажигание включено, адаптер вставлен плотно. " + hint)
                            .setPositiveButton("Понятно", null).show();
                    refresh();
                });
            }
        });
    }

    /**
     * 3.14 (журнал Doblò 15.12: на 09 02 машина отдаёт 17 пробелов): VIN по стандарту, а если пусто — из блока двигателя
     * (UDS 22 F190, ISO 14229-1; на CAN 29 бит — адрес 18DA10F1, иначе 7E0).
     */
    private String readVin() throws IOException {
        String vin = ObdParser.parseVin(obd.send("0902", 6000));
        if (VehicleCatalog.validVin(vin) || !obd.can) return vin;
        try {
            ModelData.physicalMode(obd);
            if (obd.can29) ModelData.address(obd, "DA10", "10");
            else ModelData.address(obd, "7E0", "7E8");
            String v = vinFromUds(EcuScanner.udsRequest(obd, "22F190", 2000));
            if (VehicleCatalog.validVin(v)) {
                AppLog.log("VIN из блока двигателя (22 F190): " + v);
                return v;
            }
            AppLog.log("VIN: ни 09 02, ни 22 F190 не дали номер");
        } finally {
            ModelData.normalMode(obd, "VIN");
        }
        return vin;
    }

    /** Ответ 62 F1 90 + 17 знаков → VIN (или "" ). */
    static String vinFromUds(List<Integer> r) {
        if (r == null || r.size() < 20 || r.get(0) != 0x62 || r.get(1) != 0xF1 || r.get(2) != 0x90) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 3; i < r.size(); i++) {
            int ch = r.get(i);
            if (ch >= 0x30 && ch <= 0x5A) sb.append((char) ch);
        }
        return sb.toString().trim();
    }

    /** По VIN найти машину в гараже; новой — предложить добавить (марка и год по VIN). */
    private void matchCarByVin() {
        if (lastVin.isEmpty()) return;
        Garage.Car known = Garage.byVin(this, lastVin);
        if (known != null) {
            Garage.setCurrent(this, known.id);
            refresh();
            return;
        }
        Garage.Car cur = Garage.current(this);
        if (cur != null && cur.vin.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Это " + cur.title() + "?")
                    .setMessage("Машина сообщила VIN " + lastVin + ". Запомнить его для выбранной машины?")
                    .setPositiveButton("Да", (d, w) -> { cur.vin = lastVin; Garage.save(this, cur); refresh(); })
                    .setNegativeButton("Нет, другая", (d, w) -> addCarFromVin())
                    .show();
            return;
        }
        addCarFromVin();
    }

    private void addCarFromVin() {
        Garage.Car car = Garage.newCar();
        car.vin = lastVin;
        car.make = VehicleCatalog.makeFromVin(lastVin);
        car.year = VehicleCatalog.yearFromVin(lastVin);
        Garage.save(this, car);
        Garage.setCurrent(this, car.id);
        toast("Машина добавлена в гараж по VIN" + (car.make.isEmpty() ? "" : ": " + car.make + (car.year > 0 ? " " + car.year : "")));
        refresh();
    }

    private void runTask(ObdTask task) {
        liveRunning = false;
        worker.submit(() -> {
            if (obd == null) {
                toast("Сначала подключите адаптер.");
                return;
            }
            try {
                task.run();
            } catch (IOException e) {
                AppLog.logError("связь", e);
                connected = false;
                toast("Связь с адаптером потеряна: " + e.getMessage() + ". Подключитесь заново.");
                ui(this::refresh);
            } catch (Exception e) {
                AppLog.logError("задача", e);
                toast("Ошибка: " + e + ". Причина в журнале.");
            }
        });
    }

    // ============================== гараж ==============================

    private void garageScreen() {
        LinearLayout c = page("Гараж", null, null);
        List<Garage.Car> cars = Garage.all(this);
        Garage.Car cur = Garage.current(this);
        if (cars.isEmpty()) {
            TextView t = ui.text("Здесь будут ваши машины. Добавьте машину — по ней приложение подскажет расшифровки и сохранит историю.", 14f, Ui.TEXT2, false);
            t.setPadding(ui.dp(4), 0, 0, ui.dp(12));
            c.addView(t);
        }
        for (Garage.Car car : cars) {
            boolean isCur = cur != null && cur.id.equals(car.id);
            View row = ui.listRow(isCur ? "✓" : "🚗", isCur ? Ui.GREEN : Ui.PRIMARY, car.title(),
                    car.subtitle().isEmpty() ? "Нажмите, чтобы выбрать" : car.subtitle(), () -> {
                        Garage.setCurrent(this, car.id);
                        onBackPressed();
                    });
            row.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this).setTitle(car.title())
                        .setItems(new String[]{"Изменить", "Удалить из гаража"}, (d, w) -> {
                            if (w == 0) {
                                editCar = car;
                                go(this::makeScreen);
                            } else {
                                Garage.remove(this, car.id);
                                refresh();
                            }
                        }).show();
                return true;
            });
            c.addView(row);
        }
        c.addView(ui.label("Добавить машину"));
        c.addView(ui.listRow("🔎", Ui.GREEN, "Определить автоматически", "Прочитать VIN из машины: марка и год определятся сами", () -> {
            if (!needConnection()) return;
            runTask(() -> {
                String vin = readVin();
                ui(() -> {
                    if (VehicleCatalog.validVin(vin)) {
                        lastVin = vin;
                        Garage.Car known = Garage.byVin(this, vin);
                        if (known != null) {
                            Garage.setCurrent(this, known.id);
                            toast("Эта машина уже в гараже — выбрана");
                            refresh();
                            return;
                        }
                        editCar = Garage.newCar(); infoMode = false;
                        editCar.vin = vin;
                        editCar.make = VehicleCatalog.makeFromVin(vin);
                        editCar.year = VehicleCatalog.yearFromVin(vin);
                        if (editCar.make.isEmpty()) go(this::makeScreen);
                        else go(this::modelScreen);
                    } else {
                        new AlertDialog.Builder(this).setTitle("VIN не получен")
                                .setMessage("Эта машина не отдаёт VIN по OBD (так бывает на машинах до ~2008 года). Выберите марку и модель вручную.")
                                .setPositiveButton("Выбрать вручную", (d, w) -> { editCar = Garage.newCar(); infoMode = false; go(this::makeScreen); })
                                .setNegativeButton("Отмена", null).show();
                    }
                });
            });
        }));
        c.addView(ui.listRow("✍️", Ui.PRIMARY, "Выбрать вручную", "Марка → модель → год → топливо", () -> {
            editCar = Garage.newCar(); infoMode = false;
            go(this::makeScreen);
        }));
        TextView hint = ui.text("Долгое нажатие на машину — изменить или удалить.", 12f, Ui.TEXT2, false);
        hint.setPadding(ui.dp(4), ui.dp(6), 0, 0);
        c.addView(hint);
    }

    private Garage.Car editCar;

    private void makeScreen() {
        LinearLayout c = page("Марка", null, null);
        EditText search = new EditText(this);
        search.setHint("🔍  Поиск марки");
        search.setHintTextColor(Ui.TEXT2);
        search.setTextColor(Ui.TEXT);
        search.setSingleLine(true);
        search.setBackground(ui.rrStroke(Ui.SURFACE, Ui.STROKE, 14));
        search.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        c.addView(search);
        LinearLayout list = ui.vbox();
        c.addView(list, ui.matchTop(12));
        Runnable fill = () -> {
            list.removeAllViews();
            String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            for (String make : VehicleCatalog.MODELS.keySet()) {
                if (!q.isEmpty() && !make.toLowerCase(Locale.ROOT).contains(q)) continue;
                list.addView(ui.listRow(null, 0, make, null, () -> {
                    editCar.make = make;
                    go(this::modelScreen);
                }));
            }
            if (!q.isEmpty()) {
                String typed = search.getText().toString().trim();
                list.addView(ui.listRow("➕", Ui.GREEN, "Другая марка: «" + typed + "»", null, () -> {
                    editCar.make = typed;
                    go(this::modelScreen);
                }));
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int d) {}
            public void onTextChanged(CharSequence s, int a, int b, int d) {}
            public void afterTextChanged(Editable s) { fill.run(); }
        });
        fill.run();
    }

    private void modelScreen() {
        LinearLayout c = page(editCar.make, null, null);
        String[] models = VehicleCatalog.MODELS.get(editCar.make);
        if (models != null) {
            for (String m : models) {
                c.addView(ui.listRow(null, 0, m, null, () -> {
                    editCar.model = m;
                    go(this::yearScreen);
                }));
            }
        }
        c.addView(ui.listRow("✍️", Ui.PRIMARY, "Другая модель", "Ввести название", () -> {
            EditText et = new EditText(this);
            et.setText(editCar.model);
            new AlertDialog.Builder(this).setTitle("Модель").setView(et)
                    .setPositiveButton("Дальше", (d, w) -> {
                        editCar.model = et.getText().toString().trim();
                        go(this::yearScreen);
                    }).setNegativeButton("Отмена", null).show();
        }));
    }

    private void yearScreen() {
        LinearLayout c = page("Год выпуска", null, null);
        if (editCar.year > 0) {
            c.addView(ui.listRow("✓", Ui.GREEN, String.valueOf(editCar.year), "Определён по VIN", () -> go(this::fuelScreen)));
        }
        int now = Calendar.getInstance().get(Calendar.YEAR);
        LinearLayout grid = null;
        int col = 0;
        for (int y = now; y >= 1990; y--) {
            if (col == 0) {
                grid = ui.hbox();
                c.addView(grid, ui.matchTop(8));
            }
            final int year = y;
            TextView b = ui.button(String.valueOf(y), Ui.PRIMARY, false, () -> {
                editCar.year = year;
                go(this::fuelScreen);
            });
            LinearLayout.LayoutParams p = Ui.weight(1);
            p.leftMargin = ui.dp(4);
            p.rightMargin = ui.dp(4);
            grid.addView(b, p);
            col = (col + 1) % 4;
        }
    }

    private void fuelScreen() {
        LinearLayout c = page("Топливо", null, null);
        String[][] fuels = {{"⛽", "Бензин"}, {"🛢", "Дизель"}, {"🔋", "Гибрид"}, {"⚡", "Электро"}, {"🔥", "Газ (LPG/CNG)"}};
        for (String[] f : fuels) {
            c.addView(ui.listRow(f[0], Ui.ORANGE, f[1], null, () -> {
                editCar.fuel = f[1];
                if (!f[1].equals("Электро")) {
                    go(this::engineScreen);   // 3.8: объём двигателя
                    return;
                }
                if (infoMode) {
                    go(this::capabilityScreen);
                    return;
                }
                finishCar();
            }));
        }
    }

    /** 3.8: объём двигателя — для нормы расхода воздуха в тесте двигателя. */
    private void engineScreen() {
        LinearLayout c = page("Объём двигателя", null, null);
        TextView h = ui.text("Нужен для проверки расхода воздуха в тесте двигателя. Указан в техпаспорте (см³) или на крышке двигателя.", 13f, Ui.TEXT2, false);
        h.setPadding(ui.dp(4), 0, 0, ui.dp(8));
        c.addView(h);
        double[] vols = {1.0, 1.2, 1.3, 1.4, 1.5, 1.6, 1.8, 2.0, 2.2, 2.4, 2.5, 3.0, 3.5, 4.0};
        LinearLayout grid = null;
        for (int i = 0; i < vols.length; i++) {
            if (i % 4 == 0) {
                grid = ui.hbox();
                c.addView(grid, ui.matchTop(8));
            }
            final double v = vols[i];
            TextView b = ui.button(String.format(Locale.ROOT, "%.1f л", v), Ui.PRIMARY, false, () -> {
                editCar.engineL = v;
                afterEngine();
            });
            LinearLayout.LayoutParams lp = Ui.weight(1);
            lp.leftMargin = ui.dp(4);
            lp.rightMargin = ui.dp(4);
            grid.addView(b, lp);
        }
        for (int k = vols.length % 4; k != 0 && k < 4; k++) grid.addView(new View(this), Ui.weight(1));
        c.addView(ui.listRow("✍️", Ui.PRIMARY, "Другой объём", "Ввести в литрах или см³", () -> {
            EditText et = new EditText(this);
            et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            new AlertDialog.Builder(this).setTitle("Объём двигателя").setView(et).setPositiveButton("Дальше", (d, w) -> {
                try {
                    double v = Double.parseDouble(et.getText().toString().replace(',', '.'));
                    if (v > 50) v = v / 1000.0;   // ввели в см³
                    if (v < 0.5 || v > 9) throw new NumberFormatException();
                    editCar.engineL = Math.round(v * 10) / 10.0;
                    afterEngine();
                } catch (NumberFormatException e) {
                    toast("Например 1.6 или 1598");
                }
            }).setNegativeButton("Отмена", null).show();
        }), ui.matchTop(12));
        c.addView(ui.listRow("⏭", Ui.TEXT2, "Не знаю — пропустить", "Тест двигателя пройдёт без проверки расхода воздуха", () -> {
            editCar.engineL = 0;
            afterEngine();
        }));
    }

    private void afterEngine() {
        if (infoMode) go(this::capabilityScreen);
        else finishCar();
    }

    private void finishCar() {
        Garage.save(this, editCar);
        Garage.setCurrent(this, editCar.id);
        toast("Сохранено: " + editCar.title());
        // вернуться на главный экран
        while (stack.size() > 1) stack.pop();
        screen++;
        refresh();
        showSupport(editCar);
    }

    // ============================== ошибки ==============================

    private void dtcScreen() {
        LinearLayout c = page("Ошибки", "Обновить", this::readDtc);
        if (dtcStored == null) {
            c.addView(loadingCard("Читаю ошибки двигателя и готовность систем…"));
            readDtc();
            return;
        }
        int total = dtcStored.size() + dtcPending.size() + dtcPermanent.size() + dtcEcu.size();
        LinearLayout sum = ui.card();
        LinearLayout r = ui.hbox();
        boolean silent = total == 0 && dtcNoAnswer;
        r.addView(ui.badge(silent ? "?" : total == 0 ? "✓" : "!", silent ? Ui.ORANGE : total == 0 ? Ui.GREEN : Ui.RED, 56));
        LinearLayout tx = ui.vbox();
        tx.setPadding(ui.dp(14), 0, 0, 0);
        tx.addView(ui.text(silent ? "Машина не ответила" : total == 0 ? "Ошибок нет" : "Найдено ошибок: " + total, 20f, Ui.TEXT, true));
        if (silent) tx.addView(ui.text("Блок не ответил на запрос ошибок — это не значит, что ошибок нет. Переподключите адаптер "
                + "(зажигание включено) и нажмите «Обновить».", 12.5f, Ui.ORANGE, false));
        tx.addView(ui.text("Лампа Check Engine " + (milOn ? "горит" : "не горит") + " · " + HistoryStore.date(dtcTime), 12.5f,
                milOn ? Ui.ORANGE : Ui.TEXT2, false));
        r.addView(tx, Ui.weight(1));
        sum.addView(r);
        if (readiness != null) {
            sum.addView(ui.divider());
            int ready = readiness.supported - readiness.notReady;
            sum.addView(ui.kv("Готовность систем", ready + " из " + readiness.supported,
                    readiness.notReady == 0 ? Ui.GREEN : readiness.notReady >= 2 ? Ui.ORANGE : Ui.YELLOW));
            sum.addView(ui.bar(readiness.supported == 0 ? 0 : ready / (float) readiness.supported,
                    readiness.notReady == 0 ? Ui.GREEN : Ui.ORANGE));
            if (readiness.notReady >= 2) {
                TextView w = ui.text("⚠ Не готовы несколько систем — так бывает, если ошибки недавно стирали или снимали аккумулятор.", 12.5f, Ui.ORANGE, false);
                w.setPadding(0, ui.dp(8), 0, 0);
                sum.addView(w);
            }
        }
        c.addView(sum);

        dtcSection(c, "Сохранённые", dtcStored, Ui.RED);
        dtcSection(c, "Ожидающие (ещё не подтверждены)", dtcPending, Ui.ORANGE);
        dtcSection(c, "Постоянные (сброс их не стирает)", dtcPermanent, Ui.PURPLE);
        if (!dtcEcu.isEmpty()) dtcSection(c, "В памяти блока двигателя (заводские, могут быть без лампы)", dtcEcu, Ui.ORANGE);

        LinearLayout btns = ui.hbox();
        btns.setPadding(0, ui.dp(16), 0, 0);
        LinearLayout.LayoutParams p1 = Ui.weight(1);
        p1.rightMargin = ui.dp(6);
        btns.addView(ui.button("📸  Стоп-кадр", Ui.ORANGE, false, () -> go(this::freezeScreen)), p1);
        LinearLayout.LayoutParams p2 = Ui.weight(1);
        p2.leftMargin = ui.dp(6);
        btns.addView(ui.button("🗑  Стереть", Ui.RED, true, this::confirmClear), p2);
        c.addView(btns);

        if (!dtcExtra.isEmpty()) {
            c.addView(ui.label("Подробности"));
            LinearLayout ex = ui.card();
            ex.addView(ui.text(dtcExtra, 13.5f, Ui.TEXT, false));   // 3.14: обычный текст, не моноширинный
            c.addView(ex);
        }
    }

    private void dtcSection(LinearLayout c, String title, List<String> codes, int color) {
        c.addView(ui.label(title + " · " + codes.size()));
        if (codes.isEmpty()) {
            TextView t = ui.text("— нет —", 13.5f, Ui.TEXT2, false);
            t.setPadding(ui.dp(4), 0, 0, 0);
            c.addView(t);
            return;
        }
        String make = carMake();
        for (String code : codes) {
            int sev = DtcDatabase.severity(code);
            int sc = sev == 2 ? Ui.RED : sev == 1 ? Ui.ORANGE : Ui.YELLOW;
            String desc = DtcDatabase.describe(code, make);
            LinearLayout card = ui.card();
            card.setBackground(ui.ripple(ui.rrStroke(Ui.SURFACE, Ui.alpha(sc, 0x66), 16)));
            LinearLayout head = ui.hbox();
            head.addView(ui.text(code, 18f, sc, true), Ui.weight(1));
            head.addView(ui.chip(sev == 2 ? "Срочно" : sev == 1 ? "Внимание" : "Не опасно", sc));
            card.addView(head);
            TextView d = ui.text(desc, 14f, Ui.TEXT, false);
            d.setPadding(0, ui.dp(6), 0, 0);
            card.addView(d);
            card.setOnClickListener(v -> openCode(code));   // 3.8: экран подробностей кода
            c.addView(card, ui.matchTop(0));
            View gap = new View(this);
            c.addView(gap, new LinearLayout.LayoutParams(1, ui.dp(8)));
        }
    }

    private void openUrl(String base, String q) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(base + URLEncoder.encode(q, "UTF-8"))));
        } catch (Exception e) {
            AppLog.log("Не открылся браузер: " + e);
            toast("Не открылся браузер");
        }
    }

    private void readDtc() {
        final int s = screen;
        if (dtcStored != null) {
            dtcStored = null;
            refresh();
            return; // dtcScreen сам запустит чтение
        }
        runTask(() -> {
            dtcWork();
            onScreen(s, this::refresh);
            if (ExtraStore.autoSend(this)) {
                String err = TelegramSender.send(ExtraStore.token(this), ExtraStore.chat(this), buildReportText());
                toast(err == null ? "Отчёт отправлен в Telegram" : "В Telegram не отправилось: " + err);
            }
        });
    }

    /** Чтение ошибок двигателя, готовности и (у VAG) остальных блоков — в фоновом потоке. 3.5: отдельно, для полной проверки. */
    private void dtcWork() throws IOException {
        StringBuilder sb = new StringBuilder();
        DtcDatabase.preload();   // описания кодов — заранее, не в главном потоке
        if (lastVin.isEmpty()) {
            String vin = readVin();
            if (VehicleCatalog.validVin(vin)) lastVin = vin;
        }
        String vin = lastVin;   // VIN в отчёте — в шапке (buildReportText)
        boolean mil = false;
        List<Integer> st = ObdParser.findData(obd.send("0101", 4000), 1, 0x01);
        if (st != null && !st.isEmpty()) {
            mil = (st.get(0) & 0x80) != 0;
            sb.append("Лампа Check Engine: ").append(mil ? "ГОРИТ" : "не горит").append("\n");
            sb.append("Ошибок по данным блока: ").append(st.get(0) & 0x7F).append("\n");
        }
        sb.append("\n");
        ObdParser.Readiness rd = ObdParser.readiness(st);
        if (rd != null) {
            sb.append("ГОТОВНОСТЬ СИСТЕМ:\n");
            for (String l : rd.lines) sb.append("  ").append(l).append("\n");
            sb.append("\n");
            AppLog.log("Готовность систем: не готово " + rd.notReady + " из " + rd.supported);
        }
        List<List<String>> found = new ArrayList<>();
        int answered = 0;
        String[][] sections = {{"03", "СОХРАНЁННЫЕ ОШИБКИ"}, {"07", "ОЖИДАЮЩИЕ"}, {"0A", "ПОСТОЯННЫЕ"}};
        for (String[] sec : sections) {
            int mode = Integer.parseInt(sec[0], 16);
            String raw = obd.send(sec[0], 6000);
            Set<String> codes = new LinkedHashSet<>();
            List<List<Integer>> got = ObdParser.findAllData(raw, mode, -1);
            if (!got.isEmpty()) answered++;
            for (List<Integer> data : got) codes.addAll(ObdParser.parseDtcs(data, obd.can));
            found.add(new ArrayList<>(codes));
            AppLog.log("Ошибки режим " + sec[0] + ": " + codes);
            sb.append(sec[1]).append(":\n");
            if (codes.isEmpty()) sb.append(!got.isEmpty() ? "  — нет —\n" : sec[0].equals("0A") ? "  — машина не поддерживает (обычно у машин не для США) —\n" : "  — машина не ответила —\n");
            for (String code : codes) sb.append("  ").append(code).append(" — ").append(DtcDatabase.describe(code, carMake())).append("\n");
            sb.append("\n");
        }
        List<String> allCodes = new ArrayList<>();
        for (List<String> l : found) allCodes.addAll(l);
        DtcInfo.load(allCodes);   // 3.8: подробности кодов — заранее, не в главном потоке
        StringBuilder extra = new StringBuilder();
        final boolean noAnswer = answered == 0;
        if (noAnswer) AppLog.log("Ошибки: машина не ответила ни на 03, ни на 07, ни на 0A — «ошибок нет» не показываю");
        if (EcuScanner.vagCar(vin, carMake())) {
            String vag = EcuScanner.readVagFaults(obd);
            sb.append("Ошибки остальных блоков VAG:\n\n").append(vag);
            extra.append("Ошибки остальных блоков VAG:\n\n").append(vag).append("\n");
        }
        // 3.17.2 (журнал Doblò 15.12: 03 → 43 00, «ошибок нет», а в блоке двигателя P0806 — Alfa OBD её видит: заводская ошибка
        // без лампы в OBD 03 не попадает): память ошибок блока двигателя по UDS (ISO 14229, служба 19 02, маска FF)
        List<String> ecuCodes = new ArrayList<>();
        if (obd.can && !EcuScanner.vagCar(vin, carMake())) {
            for (String[] e : readEngineMemory()) {
                if (allCodes.contains(e[0]) || ecuCodes.contains(e[0])) continue;
                ecuCodes.add(e[0]);
                if (ecuCodes.size() == 1) sb.append("В ПАМЯТИ БЛОКА ДВИГАТЕЛЯ (заводские, могут быть без лампы):\n");
                sb.append("  ").append(e[0]).append(" — ").append(DtcDatabase.describe(e[0], carMake())).append(" · ").append(e[1]).append("\n");
            }
            if (!ecuCodes.isEmpty()) sb.append("\n");
            DtcInfo.load(ecuCodes);
        }
        final List<String> ecuF = ecuCodes;
        ui(() -> dtcEcu = ecuF);
        HistoryStore.Entry cur = new HistoryStore.Entry(System.currentTimeMillis(), vin, mil, found.get(0), found.get(1), found.get(2));
        HistoryStore.Entry prev = HistoryStore.lastFor(HistoryStore.readAll(getFilesDir()), vin);
        String diff = prev != null ? HistoryStore.diffText(prev, cur) : "Это первая проверка этой машины в приложении.\n";
        sb.append(diff);
        extra.append(diff);
        if (!noAnswer) HistoryStore.append(getFilesDir(), cur);
        dtcNoAnswer = noAnswer;
        lastDtcText = sb.toString();
        final boolean milF = mil;
        milOn = milF;
        readiness = rd;
        dtcPending = found.get(1);
        dtcPermanent = found.get(2);
        dtcExtra = extra.toString().trim();
        dtcTime = System.currentTimeMillis();
        dtcStored = found.get(0);
    }

    /**
     * 3.17.2: память ошибок блока двигателя по UDS (19 02 FF) — адрес 7E0 (на 29-битном CAN — 18DA10F1). Только чтение.
     * Возвращает {код, состояние}. Статус ISO 14229: бит 0 — ошибка сейчас, бит 3 — подтверждена, бит 2 — ожидает.
     */
    private List<String[]> readEngineMemory() {
        List<String[]> out = new ArrayList<>();
        try {
            ModelData.physicalMode(obd);
            ModelData.address(obd, "7E0", "7E8");
            List<Integer> r = EcuScanner.udsRequest(obd, "1902FF", 3000);
            AppLog.log("Память ошибок блока двигателя (19 02 FF): " + (r == null ? "нет ответа" : r.toString()));
            List<String> dtcs = new ArrayList<>();
            if (r != null && r.size() >= 3 && r.get(0) == 0x59) {
                for (int i = 3; i + 3 < r.size(); i += 4) {
                    int a = r.get(i), b = r.get(i + 1), st = r.get(i + 3);
                    if (a == 0 && b == 0) continue;
                    if ((st & 0x0D) == 0) continue;   // только «не проверялось» — не ошибка
                    String state = (st & 0x01) != 0 ? "есть сейчас" : (st & 0x08) != 0 ? "подтверждена, сохранена" : "ожидает подтверждения";
                    out.add(new String[]{ObdParser.dtcCode(a, b), state});
                    dtcs.add(String.format(Locale.ROOT, "%02X%02X%02X", a, b, r.get(i + 2)));
                }
            }
            // 3.17.5 (владелец: «от какого числа ошибка?»): даты у блока нет — снимок условий (19 04) и доп. данные (19 06)
            // в журнал, со значениями тех же показателей сейчас (время работы мотора, пуски — насколько выросли с тех пор)
            for (int k = 0; k < dtcs.size() && k < 5; k++) {
                String code = out.get(k)[0];
                List<Integer> e = EcuScanner.udsRequest(obd, "1906" + dtcs.get(k) + "FF", 3000);
                if (e != null && e.size() > 5 && e.get(0) == 0x59) AppLog.log("Блок двигателя " + code + " доп. данные (19 06): " + AllModules.hex(e));
                List<Integer> sn = EcuScanner.udsRequest(obd, "1904" + dtcs.get(k) + "FF", 3000);
                if (sn != null && sn.size() > 6 && sn.get(0) == 0x59) {
                    AppLog.log("Блок двигателя " + code + " снимок условий (19 04): " + AllModules.hex(sn));
                    AllModules.logSnapshot(obd, "Блок двигателя", code, sn);
                }
            }
        } catch (IOException e) {
            AppLog.logError("память ошибок блока двигателя", e);
        } finally {
            ModelData.normalMode(obd, "Память ошибок блока двигателя");
        }
        return out;
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("Стереть ошибки?")
                .setMessage("Сохранённые ошибки и стоп-кадр пропадут, лампа погаснет, готовность систем сбросится.\n\n"
                        + "Стираются ошибки двигателя (стандартным способом). Перед покупкой машины сначала сохраните отчёт: "
                        + "после стирания проблемы не видны, пока не вернутся.\n\nДвигатель должен быть заглушен, зажигание включено.")
                .setPositiveButton("Стереть", (d, w) -> runTask(() -> {
                    AppLog.log("Пользователь стирает ошибки");
                    String raw = obd.send("04", 6000);
                    boolean ok = ObdParser.findData(raw, 4, -1) != null;
                    toast(ok ? "Ошибки стёрты. Если неисправность осталась — ошибка вернётся."
                            : "Машина не подтвердила стирание. Заглушите двигатель, оставьте зажигание включённым и повторите.");
                    ui(() -> {
                        dtcStored = null;
                        refresh();
                    });
                }))
                .setNegativeButton("Отмена", null)
                .show();
    }


    // ============================== 3.8: что умеет для машины (без подключения) ==============================

    private void capabilityStart() {
        editCar = Garage.newCar();
        infoMode = true;
        go(this::makeScreen);
    }

    private void capabilityScreen() {
        Garage.Car car = editCar;
        String title = (car.title() + (car.year > 0 ? " " + car.year : "")).trim();
        LinearLayout c = page("Что умеет", null, null);
        final int s = screen;
        LinearLayout head = ui.card();
        head.addView(ui.text(title, 18f, Ui.TEXT, true));
        head.addView(ui.text(car.subtitle(), 12.5f, Ui.TEXT2, false));
        c.addView(head);
        LinearLayout load = loadingCard("Смотрю в базах приложения…");
        c.addView(load, ui.matchTop(10));
        worker.submit(() -> {
            List<Capability.Section> secs;
            try {
                secs = Capability.of(car.make, car.model, car.year, car.fuel, car.engineL);
            } catch (RuntimeException e) {
                AppLog.logError("что умеет для машины", e);
                onScreen(s, () -> { c.removeView(load); c.addView(errorCard("Не получилось", e + ". Причина в журнале.", null)); });
                return;
            }
            String text = Capability.text(title, secs);
            onScreen(s, () -> {
                c.removeView(load);
                for (Capability.Section sec : secs) {
                    c.addView(ui.label(sec.title));
                    LinearLayout card = ui.card();
                    for (Capability.Line l : sec.lines) {
                        LinearLayout row = ui.hbox();
                        int col = l.state == 2 ? Ui.GREEN : l.state == 1 ? Ui.ORANGE : Ui.RED;
                        row.addView(ui.text(l.state == 2 ? "✓" : l.state == 1 ? "?" : "✗", 15f, col, true));
                        TextView t = ui.text(l.text, 13.5f, Ui.TEXT, false);
                        t.setPadding(ui.dp(10), 0, 0, ui.dp(8));
                        row.addView(t, Ui.weight(1));
                        card.addView(row);
                    }
                    c.addView(card);
                }
                TextView legend = ui.text("✓ — точно работает · ? — зависит от машины или адаптера · ✗ — нет", 11.5f, Ui.TEXT2, false);
                legend.setPadding(ui.dp(4), ui.dp(8), 0, 0);
                c.addView(legend);
                LinearLayout btns = ui.hbox();
                LinearLayout.LayoutParams p1 = Ui.weight(1);
                p1.rightMargin = ui.dp(6);
                boolean saved = false;
                for (Garage.Car g : Garage.all(this)) if (g.id.equals(car.id)) saved = true;
                if (!saved) btns.addView(ui.button("🚗  В гараж", Ui.PRIMARY, true, () -> {
                    infoMode = false;
                    Garage.save(this, car);
                    Garage.setCurrent(this, car.id);
                    toast("Сохранено в гараж: " + car.title());
                    while (stack.size() > 1) stack.pop();
                    screen++;
                    refresh();
                }), p1);
                LinearLayout.LayoutParams p2 = Ui.weight(1);
                p2.leftMargin = saved ? 0 : ui.dp(6);
                btns.addView(ui.button("📤  Поделиться", Ui.PRIMARY, false, () -> {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(i, "Отправить"));
                }), p2);
                c.addView(btns, ui.matchTop(12));
            });
        });
    }

    // ============================== 3.8: подробности кода ошибки ==============================

    private void openCode(String code) {
        if (code == null || code.length() < 5) return;
        codeShown = code.substring(0, 5).toUpperCase(Locale.ROOT);
        go(this::codeScreen);
    }

    private void codeScreen() {
        final String code = codeShown;
        final String make = carMake();
        LinearLayout c = page(code, null, null);
        final int s = screen;
        if (!DtcInfo.known(code)) {
            LinearLayout load = loadingCard("Ищу код в базах…");
            c.addView(load);
            worker.submit(() -> {
                DtcInfo.get(code);
                DtcDatabase.preload();
                onScreen(s, this::refresh);
            });
            return;
        }
        DtcInfo.Info info = DtcDatabase.standard(code) ? DtcInfo.cached(code) : null;
        int sev = DtcDatabase.severity(code);
        int sc = sev == 2 ? Ui.RED : sev == 1 ? Ui.ORANGE : Ui.YELLOW;
        LinearLayout head = ui.card();
        LinearLayout hr = ui.hbox();
        hr.addView(ui.text(code, 26f, sc, true), Ui.weight(1));
        hr.addView(ui.chip(sev == 2 ? "Срочно" : sev == 1 ? "Внимание" : "Не опасно", sc));
        head.addView(hr);
        String ru = DtcDatabase.hasRussian(code) ? DtcDatabase.describe(code) : null;
        String en = info != null ? info.title : DtcDatabase.english(code, make);
        if (ru != null) head.addView(ui.text(ru, 16f, Ui.TEXT, true));
        if (en != null) {
            TextView t = ui.text((ru != null ? "Официально: " : "") + en, ru != null ? 13f : 16f, ru != null ? Ui.TEXT2 : Ui.TEXT, ru == null);
            t.setPadding(0, ui.dp(4), 0, 0);
            head.addView(t);
        }
        if (ru == null && en == null) head.addView(ui.text(DtcDatabase.describe(code), 14f, Ui.TEXT, false));
        if (info != null) {
            LinearLayout chips = ui.hbox();
            chips.setPadding(0, ui.dp(10), 0, 0);
            String[][] fl = {{info.mil ? "1" : "", "Горит Check Engine"}, {info.limp ? "1" : "", "Возможен аварийный режим"},
                    {info.emissions ? "1" : "", "Влияет на выбросы"}, {info.driveCycle ? "1" : "", "После ремонта нужен ездовой цикл"}};
            for (String[] f : fl) {
                if (f[0].isEmpty()) continue;
                TextView ch = ui.chip(f[1], f[1].startsWith("Возможен") ? Ui.RED : Ui.CYAN);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.rightMargin = ui.dp(6);
                lp.bottomMargin = ui.dp(6);
                chips.addView(ch, lp);
            }
            if (chips.getChildCount() > 0) {
                android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
                hs.setHorizontalScrollBarEnabled(false);
                hs.addView(chips);
                head.addView(hs);
            }
        }
        c.addView(head);
        if (info != null) {
            c.addView(ui.label("Что это значит"));
            LinearLayout d = ui.card();
            d.addView(ui.text(info.description, 13.5f, Ui.TEXT, false));
            c.addView(d);
            if (!info.causes.isEmpty()) {
                c.addView(ui.label("Частые причины"));
                LinearLayout cc = ui.card();
                for (DtcInfo.Cause k : info.causes) {
                    LinearLayout row = ui.hbox();
                    row.setPadding(0, 0, 0, ui.dp(8));
                    int col = k.likelihood == 3 ? Ui.RED : k.likelihood == 2 ? Ui.ORANGE : Ui.TEXT2;
                    TextView chip = ui.chip(DtcInfo.likelihoodRu(k.likelihood), col);
                    row.addView(chip, new LinearLayout.LayoutParams(ui.dp(72), -2));
                    TextView t = ui.text(k.text, 13.5f, Ui.TEXT, false);
                    t.setPadding(ui.dp(10), 0, 0, 0);
                    row.addView(t, Ui.weight(1));
                    cc.addView(row);
                }
                c.addView(cc);
            }
            if (!info.symptoms.isEmpty()) {
                c.addView(ui.label("Признаки"));
                LinearLayout sy = ui.card();
                StringBuilder sb = new StringBuilder();
                for (String x : info.symptoms) sb.append("• ").append(x).append("\n");
                sy.addView(ui.text(sb.toString().trim(), 13.5f, Ui.TEXT, false));
                c.addView(sy);
            }
            if (!info.difficulty.isEmpty() || info.eurMax > 0) {
                c.addView(ui.label("Ремонт"));
                LinearLayout rp = ui.card();
                if (!info.difficulty.isEmpty()) rp.addView(ui.kv("Сложность", DtcInfo.difficultyRu(info.difficulty), Ui.TEXT));
                rp.addView(ui.kv("Можно самому", info.diy ? "да" : "лучше в сервисе", info.diy ? Ui.GREEN : Ui.ORANGE));
                if (info.eurMax > 0) rp.addView(ui.kv("Примерная цена", "€" + info.eurMin + "–" + info.eurMax, Ui.TEXT));
                c.addView(rp);
            }
            if (!info.related.isEmpty()) {
                c.addView(ui.label("Связанные коды"));
                LinearLayout rl = ui.hbox();
                for (String r : info.related) {
                    TextView ch = ui.chip(r + " ›", Ui.PRIMARY);
                    ch.setOnClickListener(v -> openCode(r));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                    lp.rightMargin = ui.dp(6);
                    rl.addView(ch, lp);
                }
                android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
                hs.setHorizontalScrollBarEnabled(false);
                hs.addView(rl);
                c.addView(hs);
            }
        }
        LinearLayout btns = ui.hbox();
        LinearLayout.LayoutParams p1 = Ui.weight(1);
        p1.rightMargin = ui.dp(6);
        String forTr = info != null ? DtcInfo.text(info) : en;
        if (forTr != null) {
            String q = forTr.length() > 4500 ? forTr.substring(0, 4500) : forTr;
            btns.addView(ui.button("🌐  Перевести", Ui.PRIMARY, true, () -> openUrl("https://translate.google.com/?sl=en&tl=ru&op=translate&text=", q)), p1);
        }
        LinearLayout.LayoutParams p2 = Ui.weight(1);
        p2.leftMargin = forTr != null ? ui.dp(6) : 0;
        btns.addView(ui.button("🔎  Искать", Ui.PRIMARY, false, () -> openUrl("https://www.google.com/search?q=", code + " " + make)), p2);
        c.addView(btns, ui.matchTop(14));
        TextView src = ui.text(info != null ? "Подробности — открытая база OBDex (" + DtcInfo.SOURCE + "), по-английски. Точная причина зависит от машины."
                : en != null ? "Описание — открытая база кодов (" + DtcDatabase.EN_SOURCE + ")" + (DtcDatabase.standard(code) ? "." : " для марки " + make + ".")
                : "Подробностей для этого кода в базах нет — поиск покажет, что пишут владельцы этой марки.", 11.5f, Ui.TEXT2, false);
        src.setPadding(ui.dp(4), ui.dp(10), 0, 0);
        c.addView(src);
    }

    // ============================== 3.7: адаптер ==============================

    /** Если адаптер не умеет обращаться к блокам — карточка с причиной; true — дальше экран не строить. */
    private boolean adapterBlocks(LinearLayout c) {
        if (obd == null) return false;
        String why = AdapterProbe.unsupported(obd.info, AdapterProbe.F_MODULES);
        if (why == null) return false;
        LinearLayout e = errorCard("Этот адаптер не поддерживает эту функцию", why, null);
        e.addView(ui.button("🔌  Что умеет адаптер", Ui.PRIMARY, false, () -> go(this::adapterScreen)));
        c.addView(e);
        return true;
    }

    private void vibrate() {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE));
            else v.vibrate(400);
        } catch (RuntimeException e) {
            AppLog.log("Вибрация не сработала: " + e);
        }
    }

    private void adapterScreen() {
        LinearLayout c = page("Адаптер", null, null);
        final int s = screen;
        if (!connected || obd == null) {
            c.addView(emptyCard("🔌", "Адаптер не подключён", "После подключения приложение само проверит, что умеет адаптер.", "Подключить", this::onConnectClicked));
            adapterGuide(c);
            return;
        }
        AdapterProbe.Info i = obd.info;
        if (i == null) {
            LinearLayout load = loadingCard("Проверяю, что умеет адаптер…");
            c.addView(load);
            screenTask(s, c, load, "Проверка адаптера", () -> {
                obd.info = AdapterProbe.probe(obd);
                onScreen(s, this::refresh);
            });
            return;
        }
        LinearLayout head = ui.card();
        LinearLayout r = ui.hbox();
        r.addView(ui.badge("🔌", i.modules() ? Ui.GREEN : Ui.ORANGE, 52));
        LinearLayout tx = ui.vbox();
        tx.setPadding(ui.dp(14), 0, 0, 0);
        tx.addView(ui.text(demoMode ? "Демо-адаптер" : i.name(), 18f, Ui.TEXT, true));
        tx.addView(ui.text(obd.transport + (i.isStn() ? " · чип STN" : "") + (i.msPerRequest > 0 ? " · " + i.msPerRequest + " мс на запрос" : ""), 12.5f, Ui.TEXT2, false));
        r.addView(tx, Ui.weight(1));
        head.addView(r);
        head.addView(ui.kv("Ответ на ATI", i.version.isEmpty() ? "—" : i.version, Ui.TEXT));
        if (!i.device.isEmpty()) head.addView(ui.kv("Описание (AT@1)", i.device, Ui.TEXT));
        if (i.isStn()) head.addView(ui.kv("Прошивка STN", i.stn, Ui.TEXT));
        c.addView(head);
        if (i.versionMismatch()) {
            LinearLayout w = ui.card();
            w.setBackground(ui.rrStroke(Ui.SURFACE, Ui.alpha(Ui.ORANGE, 0x80), 18));
            w.addView(ui.text("⚠ Версия не совпадает с умениями", 15f, Ui.ORANGE, true));
            w.addView(ui.text("Адаптер называет себя ELM327 " + i.version.replaceAll("(?i).*?(v\\d\\.\\d).*", "$1")
                    + ", но команд, которые есть даже у старых версий, у него нет. Так отвечают дешёвые копии. Ниже — по тому, что он умеет на самом деле.", 13f, Ui.TEXT2, false));
            c.addView(w, ui.matchTop(10));
        }
        c.addView(ui.label("Что работает с этим адаптером"));
        LinearLayout fc = ui.card();
        for (AdapterProbe.Feature f : AdapterProbe.features(i, obd.can)) {
            LinearLayout row = ui.hbox();
            int col = f.state == 2 ? Ui.GREEN : f.state == 1 ? Ui.ORANGE : Ui.RED;
            row.addView(ui.text(f.state == 2 ? "✓" : f.state == 1 ? "◐" : "✗", 16f, col, true));
            LinearLayout t = ui.vbox();
            t.setPadding(ui.dp(10), 0, 0, ui.dp(10));
            t.addView(ui.text(f.name, 14f, Ui.TEXT, true));
            t.addView(ui.text(f.state == 0 ? "Этот адаптер не поддерживает: " + f.why : f.why, 12.5f, Ui.TEXT2, false));
            row.addView(t, Ui.weight(1));
            fc.addView(row);
        }
        c.addView(fc);
        c.addView(ui.label("Команды адаптера"));
        LinearLayout cc = ui.card();
        for (String[] k : AdapterProbe.COMMANDS) cc.addView(ui.kv(k[1] + " — " + k[2], i.has(k[0]) ? "✓ есть" : "✗ нет", i.has(k[0]) ? Ui.GREEN : Ui.RED));
        TextView note = ui.text("Проверка безвредная: команды ставят то, что и так стоит по умолчанию. Некоторые копии отвечают «OK» на любую команду — тогда видно только по результату (функция не найдёт блоков).", 11.5f, Ui.TEXT2, false);
        note.setPadding(0, ui.dp(8), 0, 0);
        cc.addView(note);
        c.addView(cc);
        c.addView(ui.button("↻  Проверить заново", Ui.PRIMARY, false, () -> { obd.info = null; refresh(); }), ui.matchTop(12));
        adapterGuide(c);
    }

    private void adapterGuide(LinearLayout c) {
        c.addView(ui.label("Какие адаптеры подходят"));
        LinearLayout g = ui.card();
        g.addView(ui.text("• Любой ELM327, даже самая дешёвая копия: ошибки двигателя и стирание, живые данные, готовность, стоп-кадр, тест двигателя.\n"
                + "• Все блоки, пробег в блоках, данные модели, состояние узлов, батарея гибрида — нужен адаптер с командами ATCRA, ATFCSH, ATFCSD, ATFCSM. "
                + "Они есть у адаптеров на чипе STN (OBDLink) и у части ELM327; экран выше показывает, есть ли они у вашего.\n"
                + "• Старые Toyota по K-line — лучше всего чип STN.\n"
                + "• Подключение: Bluetooth, Bluetooth LE, Wi‑Fi и USB-кабель (через OTG).\n"
                + "• Дорогие адаптеры умеют и вторую шину CAN (MS-CAN у Ford, SW-CAN у GM) — этого в приложении нет.", 13f, Ui.TEXT2, false));
        c.addView(g);
    }

    // ============================== 3.7: тест двигателя по живым данным ==============================

    /** Длительность шагов (мс); в автотестах — короче. */
    static volatile int engineStepMs = 30000, enginePrepMs = 8000;

    private String engineSummary() {
        int bad = 0, warn = 0;
        for (EngineTest.Finding f : engineFindings) {
            if (f.level == 2) bad++;
            else if (f.level == 1) warn++;
        }
        return bad + warn == 0 ? "✓ Скрытых неисправностей не найдено" : "Неисправностей: " + bad + ", обратить внимание: " + warn;
    }

    private void engineTestScreen() {
        LinearLayout c = page("Тест двигателя", engineFindings != null ? "Заново" : null, () -> { engineFindings = null; refresh(); });
        final int s = screen;
        if (engineFindings != null) {
            int bad = 0, warn = 0;
            for (EngineTest.Finding f : engineFindings) {
                if (f.level == 2) bad++;
                else if (f.level == 1) warn++;
            }
            LinearLayout sum = ui.card();
            String head = bad + warn == 0 ? "✓ Скрытых неисправностей не найдено"
                    : "Найдено: " + (bad > 0 ? "неисправностей " + bad + (warn > 0 ? ", " : "") : "") + (warn > 0 ? "обратить внимание " + warn : "");
            sum.addView(ui.text(head,
                    17f, bad > 0 ? Ui.RED : warn > 0 ? Ui.ORANGE : Ui.GREEN, true));
            TextView n = ui.text("Это подсказка, что проверить, а не окончательный диагноз. Итог уже в отчёте.", 12.5f, Ui.TEXT2, false);
            n.setPadding(0, ui.dp(6), 0, 0);
            sum.addView(n);
            c.addView(sum);
            for (EngineTest.Finding f : engineFindings) {
                int col = f.level == 2 ? Ui.RED : f.level == 1 ? Ui.ORANGE : Ui.GREEN;
                LinearLayout card = ui.card();
                card.setBackground(ui.rrStroke(Ui.SURFACE, Ui.alpha(col, 0x55), 16));
                card.addView(ui.text((f.level == 2 ? "⛔ " : f.level == 1 ? "⚠ " : "✓ ") + f.title, 15f, col, true));
                if (!f.detail.isEmpty()) {
                    TextView d = ui.text(f.detail, 13f, Ui.TEXT2, false);
                    d.setPadding(0, ui.dp(4), 0, 0);
                    card.addView(d);
                }
                c.addView(card, ui.matchTop(8));
            }
            return;
        }
        LinearLayout intro = ui.card();
        intro.addView(ui.text("Неисправности, которые ещё не дали ошибку", 16f, Ui.TEXT, true));
        TextView it = ui.text("Подсос воздуха, топливо, лямбда-зонды, катализатор, зарядка, пропуски зажигания. Три шага по " + engineStepMs / 1000
                + " секунд. Двигатель заведён и прогрет, машина стоит: P или нейтраль, ручник. У гибрида двигатель на стоянке может глохнуть — тогда тест будет неполным.", 13f, Ui.TEXT2, false);
        it.setPadding(0, ui.dp(6), 0, 0);
        intro.addView(it);
        c.addView(intro);
        LinearLayout stepCard = ui.card();
        TextView title = ui.text("", 16f, Ui.PRIMARY, true);
        TextView instr = ui.text("", 13.5f, Ui.TEXT, false);
        instr.setPadding(0, ui.dp(6), 0, ui.dp(8));
        TextView live = ui.text("—", 15f, Ui.TEXT, true);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.PRIMARY));
        stepCard.addView(title);
        stepCard.addView(instr);
        stepCard.addView(live);
        stepCard.addView(bar, ui.matchTop(8));
        // 3.16: текущие обороты, температура и напряжение — плитками
        etRpm = ui.metric("ОБОРОТЫ", "об/мин", Ui.CYAN, true);
        etCool = ui.metric("ОХЛАЖДАЮЩАЯ", "°C", Ui.ORANGE, false);
        etVolt = ui.metric("НАПРЯЖЕНИЕ", "В", Ui.GREEN, false);
        LinearLayout etRow = ui.pair(etCool.view, etVolt.view);
        stepCard.addView(etRpm.view, ui.matchTop(12));
        stepCard.addView(etRow, ui.matchTop(10));
        TextView skip = ui.button("Пропустить шаг", Ui.TEXT2, false, () -> engineSkip = true);
        stepCard.addView(skip, ui.matchTop(10));
        stepCard.setVisibility(View.GONE);
        TextView start = ui.button("▶  Начать тест", Ui.GREEN, true, null);
        start.setOnClickListener(v -> {
            start.setVisibility(View.GONE);
            stepCard.setVisibility(View.VISIBLE);
            runEngineTest(s, c, stepCard, title, instr, live, bar);
        });
        c.addView(start, ui.matchTop(12));
        c.addView(stepCard, ui.matchTop(12));
    }

    private Ui.Metric etRpm, etCool, etVolt;

    private void runEngineTest(int s, LinearLayout c, LinearLayout stepCard, TextView title, TextView instr, TextView live, ProgressBar bar) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        engineStop = false;
        final boolean demo = demoMode;
        String[] how = {
                "Не трогайте педали. Фары, печка, кондиционер — выключены.",
                "Плавно нажмите газ и держите 2500 об/мин. Шаг идёт, пока обороты в пределах 2200–2800.",
                "Отпустите газ. Включите фары, обогрев заднего стекла и вентилятор печки на максимум — проверка генератора под нагрузкой."};
        screenTask(s, c, stepCard, "Тест двигателя", () -> {
            List<Integer> sup = supportedPids != null ? supportedPids : Pids.supported(obd);
            if (supportedPids == null) ui(() -> supportedPids = sup);
            EngineTest.Data d = new EngineTest.Data();
            try {
                for (int ph = 0; ph < 3; ph++) {
                    final int fph = ph;
                    engineSkip = false;
                    onScreen(s, () -> {
                        title.setText("Шаг " + (fph + 1) + " из 3 · " + EngineTest.PHASES[fph]);
                        instr.setText(how[fph]);
                        bar.setProgress(0);
                    });
                    if (demo) SimObd.holdRpm = ph == EngineTest.REV ? 2500 : 750;
                    if (ph > 0) {
                        long until = System.currentTimeMillis() + enginePrepMs;
                        while (System.currentTimeMillis() < until && !engineSkip && !engineStop && screen == s) {
                            long left = (until - System.currentTimeMillis() + 999) / 1000;
                            onScreen(s, () -> live.setText("Начну через " + left + " с"));
                            Thread.sleep(250);
                        }
                    }
                    long got = 0, last = System.currentTimeMillis(), giveUp = last + engineStepMs * 3L;
                    while (got < engineStepMs && !engineSkip && !engineStop && screen == s && System.currentTimeMillis() < giveUp) {
                        Map<Integer, Double> v = EngineTest.sample(obd, sup);
                        long now = System.currentTimeMillis();
                        Double rpm = v.get(0x0C);
                        boolean ok = ph != EngineTest.REV || (rpm != null && rpm >= 2200 && rpm <= 2800);
                        if (ok) {
                            for (Map.Entry<Integer, Double> e : v.entrySet()) d.add(ph, e.getKey(), e.getValue());
                            got += now - last;
                        }
                        last = now;
                        Double cool = v.get(0x05), volt = v.get(0x42);
                        String txt = (rpm != null ? String.format(Locale.ROOT, "%.0f об/мин", rpm) : "обороты —")
                                + (cool != null ? String.format(Locale.ROOT, " · %.0f °C", cool) : "")
                                + (volt != null ? String.format(Locale.ROOT, " · %.1f В", volt) : "");
                        final int prog = (int) Math.min(1000, got * 1000 / engineStepMs);
                        final boolean inRange = ok;
                        onScreen(s, () -> {
                            live.setText(inRange ? "Идёт замер" : "Держите 2200–2800 об/мин");
                            live.setTextColor(inRange ? Ui.GREEN : Ui.ORANGE);
                            bar.setProgress(prog);
                            if (etRpm != null) {
                                etRpm.set(rpm == null ? "—" : String.format(Locale.ROOT, "%.0f", rpm), inRange ? "" : "вне диапазона шага");
                                etRpm.value.setTextColor(inRange ? Ui.TEXT : Ui.ORANGE);
                                if (rpm != null) etRpm.spark.add(rpm);
                                etCool.set(cool == null ? "—" : String.format(Locale.ROOT, "%.0f", cool), null);
                                etVolt.set(volt == null ? "—" : String.format(Locale.ROOT, "%.1f", volt), null);
                            }
                        });
                    }
                    if (engineStop || screen != s) return;
                }
                onScreen(s, () -> {
                    title.setText("Самопроверки блока");
                    instr.setText("Можно отпустить газ и выключить фары и печку. Читаю счётчики пропусков зажигания…");
                    live.setText("…");
                });
                if (obd.can) EngineTest.misfires(obd, d);
            } finally {
                if (demo) SimObd.holdRpm = 0;
            }
            Garage.Car car = car();
            double engineL = demoMode ? 1.8 : car != null ? car.engineL : 0;   // демо: Corolla Hybrid 1,8 л
            List<EngineTest.Finding> res = EngineTest.analyze(d, engineL);
            // 3.8: сравнение с прошлым тестом этой же машины (по VIN, иначе по машине в гараже)
            String key = "engine_base_" + (!lastVin.isEmpty() ? lastVin : car != null ? car.id : "");
            if (!key.endsWith("_")) {
                Map<String, Double> cur = EngineTest.summary(d);
                try {
                    String old = prefs().getString(key, "");
                    if (!old.isEmpty()) {
                        org.json.JSONObject o = new org.json.JSONObject(old);
                        Map<String, Double> prev = new HashMap<>();
                        org.json.JSONObject v = o.getJSONObject("v");
                        for (java.util.Iterator<String> it = v.keys(); it.hasNext(); ) {
                            String k = it.next();
                            prev.put(k, v.getDouble(k));
                        }
                        EngineTest.Finding cmp = EngineTest.compare(prev, cur, o.optString("when"));
                        if (cmp != null) res.add(cmp);
                    }
                    org.json.JSONObject v = new org.json.JSONObject();
                    for (Map.Entry<String, Double> e : cur.entrySet()) if (!e.getValue().isNaN()) v.put(e.getKey(), e.getValue());
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("when", new SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(new Date()));
                    o.put("v", v);
                    prefs().edit().putString(key, o.toString()).apply();
                } catch (org.json.JSONException e) {
                    AppLog.log("Тест двигателя: прошлый результат не прочитался: " + e);
                }
            }
            AppLog.log("Тест двигателя: " + res.size() + " пунктов");
            onScreen(s, () -> {
                engineFindings = res;
                refresh();
            });
        });
    }

    // ============================== живые данные ==============================

    private static final int[] DEFAULT_LIVE = {0x0C, 0x0D, 0x05, 0x04, 0x11, 0x10, 0x0B, 0x0F, 0x42, 0x06, 0x07, 0x5C, 0x2F};

    private SharedPreferences prefs() {
        return getSharedPreferences("ui", MODE_PRIVATE);
    }

    private List<Integer> chosenPids() {
        List<Integer> out = new ArrayList<>();
        String saved = prefs().getString("live_pids", "");
        if (!saved.isEmpty()) {
            for (String s : saved.split(",")) {
                try {
                    out.add(Integer.parseInt(s.trim(), 16));
                } catch (NumberFormatException ignored) {
                }
            }
        } else {
            for (int p : DEFAULT_LIVE) out.add(p);
        }
        List<Integer> res = new ArrayList<>();
        for (int p : out) if (Pids.get(p) != null && (supportedPids == null || supportedPids.contains(p))) res.add(p);
        // 3.5: по группам (Двигатель, Топливо и воздух, Температуры…) — иначе заголовки групп повторялись
        List<String> groups = new ArrayList<>();
        for (Pids.Pid p : Pids.ALL.values()) if (!groups.contains(p.group)) groups.add(p.group);
        res.sort((x, y) -> groups.indexOf(Pids.get(x).group) - groups.indexOf(Pids.get(y).group));
        return res;
    }

    private void choosePids() {
        List<Integer> avail = new ArrayList<>();
        for (int p : Pids.ALL.keySet()) if (supportedPids == null || supportedPids.contains(p)) avail.add(p);
        String[] names = new String[avail.size()];
        boolean[] on = new boolean[avail.size()];
        List<Integer> cur = chosenPids();
        for (int i = 0; i < avail.size(); i++) {
            Pids.Pid p = Pids.get(avail.get(i));
            names[i] = p.name + "  (" + p.group + ")";
            on[i] = cur.contains(avail.get(i));
        }
        new AlertDialog.Builder(this).setTitle("Какие датчики показывать")
                .setMultiChoiceItems(names, on, (d, i, v) -> on[i] = v)
                .setPositiveButton("Готово", (d, w) -> {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < avail.size(); i++) {
                        if (on[i]) sb.append(sb.length() > 0 ? "," : "").append(Integer.toHexString(avail.get(i)));
                    }
                    prefs().edit().putString("live_pids", sb.toString()).apply();
                    screen++;
                    refresh();
                })
                .setNegativeButton("Отмена", null).show();
    }

    private void liveScreen() {
        LinearLayout c = page("Живые данные", "Датчики", this::choosePids);
        final int s = screen;
        if (supportedPids == null) {
            c.addView(loadingCard("Узнаю, какие датчики есть у этой машины…"));
            runTask(() -> {
                List<Integer> sup = Pids.supported(obd);
                AppLog.log("Поддерживаемые датчики: " + sup.size());
                ui(() -> {
                    supportedPids = sup;
                    if (screen == s) refresh();
                });
            });
            return;
        }
        List<Integer> pids = chosenPids();
        TextView[] alarmTv = new TextView[1];
        LinearLayout alarmCard = alarmCard(alarmTv);
        c.addView(alarmCard);
        // 3.10: запись поездки в файл
        TextView recBtn = ui.button(trip != null ? "⏹  Остановить запись" : "⏺  Записать поездку", Ui.RED, trip != null, null);
        recBtn.setOnClickListener(v -> {
            if (trip == null) {
                try {
                    trip = new TripLog.Recorder(TripLog.dir(getFilesDir()), demoMode ? "Демо-машина" : car() != null ? car().title() : "Машина", pids);
                    AppLog.log("Запись поездки начата: " + trip.file.getName());
                } catch (IOException e) {
                    AppLog.logError("запись поездки", e);
                    toast("Запись не началась: " + e.getMessage());
                }
            } else {
                stopTrip();
            }
            // без refresh(): он запустил бы второй цикл опроса на том же экране
            recBtn.setText(trip != null ? "⏹  Остановить запись" : "⏺  Записать поездку");
        });
        LinearLayout.LayoutParams rbp = Ui.match();
        rbp.bottomMargin = ui.dp(8);
        c.addView(recBtn, rbp);
        TextView anomaly = ui.text("", 13.5f, Ui.ORANGE, false);
        LinearLayout anomalyCard = ui.card();
        anomalyCard.addView(anomaly);
        anomalyCard.setVisibility(View.GONE);
        c.addView(anomalyCard);
        TextView info = ui.text("Датчиков у машины: " + supportedPids.size() + " · показано: " + pids.size()
                + ". Список меняется кнопкой «Датчики».", 12.5f, Ui.TEXT2, false);
        info.setPadding(ui.dp(4), ui.dp(4), 0, ui.dp(8));
        c.addView(info);
        if (pids.isEmpty()) {
            c.addView(ui.text("Машина не сообщила ни одного стандартного датчика или все выключены. Нажмите «Датчики».", 14f, Ui.TEXT2, false));
            return;
        }
        // 3.16 (владелец: «везде улучши интерфейс»): сетка плиток — крупное значение с единицей, шкала от мин. до макс. датчика,
        // мини-график и «мин … макс» за сеанс
        Map<Integer, Ui.Metric> tiles = new HashMap<>();
        Map<Integer, MeterView> meters = new HashMap<>();
        Map<Integer, double[]> range = new HashMap<>();
        String group = "";
        View pending = null;
        for (int pid : pids) {
            Pids.Pid p = Pids.get(pid);
            if (!p.group.equals(group)) {
                if (pending != null) { c.addView(ui.pair(pending, null)); pending = null; }
                group = p.group;
                c.addView(ui.label(group));
            }
            Ui.Metric m = ui.metric(p.name, p.unit, Ui.CYAN, true);
            m.label.setSingleLine(false);
            m.label.setMaxLines(2);
            m.label.setMinLines(2);
            m.label.setText(p.name);
            MeterView mv = new MeterView(this);
            m.view.addView(mv, 2, ui.matchTop(6));
            tiles.put(pid, m);
            meters.put(pid, mv);
            if (pending == null) pending = m.view;
            else { c.addView(ui.pair(pending, m.view)); pending = null; }
        }
        if (pending != null) c.addView(ui.pair(pending, null));
        liveRunning = true;
        sessionAnomalies.clear();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);   // 3.7: слежение — экран не гаснет
        worker.submit(() -> {
            AnomalyDetector detector = new AnomalyDetector();
            AlarmWatch alarms = new AlarmWatch();
            Set<String> seen = new HashSet<>();
            try {
                while (liveRunning && screen == s && obd != null) {
                    Map<Integer, Double> vals = new HashMap<>();
                    StringBuilder text = new StringBuilder();
                    for (int pid : pids) {
                        if (!liveRunning || screen != s) break;
                        List<Integer> d = ObdParser.findData(obd.send(String.format(Locale.ROOT, "01%02X", pid), 2000), 1, pid);
                        Pids.Pid p = Pids.get(pid);
                        Double v = p.value(d);
                        if (v == null) continue;
                        vals.put(pid, v);
                        text.append(p.name).append(": ").append(p.format(v)).append("\n");
                        final double fv = v;
                        double[] mm = range.computeIfAbsent(pid, k -> new double[]{fv, fv});
                        mm[0] = Math.min(mm[0], fv);
                        mm[1] = Math.max(mm[1], fv);
                        final String sub = "мин " + String.format(Locale.ROOT, "%." + p.decimals + "f", mm[0]) + " · макс "
                                + String.format(Locale.ROOT, "%." + p.decimals + "f", mm[1]);
                        onScreen(s, () -> {
                            Ui.Metric m = tiles.get(pid);
                            int col = !Double.isNaN(p.danger) && fv >= p.danger ? Ui.RED : !Double.isNaN(p.warn) && fv >= p.warn ? Ui.ORANGE : Ui.CYAN;
                            m.set(String.format(Locale.ROOT, "%." + p.decimals + "f", fv), sub);
                            m.value.setTextColor(col == Ui.CYAN ? Ui.TEXT : col);
                            m.spark.setColor(col);
                            m.spark.add(fv);
                            if (p.max > p.min) meters.get(pid).set((fv - p.min) / (p.max - p.min), col);
                        });
                    }
                    TripLog.Recorder tr = trip;
                    if (tr != null) {
                        try {
                            tr.row(vals);
                        } catch (IOException e) {   // ошибка файла — не связь с адаптером
                            AppLog.logError("запись поездки", e);
                            toast("Запись остановлена: " + e.getMessage());
                            ui(this::stopTrip);
                        }
                        String lbl = String.format(Locale.ROOT, "⏹  Остановить запись (%d:%02d · строк %d)", tr.seconds() / 60, tr.seconds() % 60, tr.rows);
                        onScreen(s, () -> recBtn.setText(lbl));
                    }
                    alarms.tick(s, vals, alarmCard, alarmTv[0]);
                    List<String> warns = detector.update(vals, System.currentTimeMillis());
                    sessionAnomalies.addAll(warns);
                    boolean fresh = false;
                    for (String x : warns) if (seen.add(x)) fresh = true;
                    if (fresh) vibrate();   // 3.7: новое замечание — сигнал, чтобы заметить в дороге
                    StringBuilder w = new StringBuilder();
                    for (String x : warns) w.append("⚠ ").append(x).append("\n");
                    String wt = w.toString().trim();
                    onScreen(s, () -> {
                        anomaly.setText(wt);
                        anomalyCard.setVisibility(wt.isEmpty() ? View.GONE : View.VISIBLE);
                    });
                    lastLiveText = "ЖИВЫЕ ДАННЫЕ\n\n" + (wt.isEmpty() ? "" : wt + "\n\n") + text;
                }
                String stats = detector.statsText();
                if (!stats.isEmpty()) lastLiveText = lastLiveText + "\nСВОДКА ЗА СЕАНС:\n" + stats;
            } catch (IOException e) {
                AppLog.logError("живые данные", e);
                connected = false;
                toast("Связь с адаптером потеряна. Подключитесь заново.");
            } finally {
                ui(this::stopTrip);   // ушли с экрана или пропала связь — запись закрывается и сохраняется
            }
        });
    }

    // ============================== 3.10: запись поездки и тревоги ==============================

    private volatile TripLog.Recorder trip;

    private void stopTrip() {
        TripLog.Recorder tr = trip;
        if (tr == null) return;
        trip = null;
        tr.close();
        AppLog.log("Запись поездки сохранена: " + tr.file.getName() + ", строк " + tr.rows);
        toast("Запись сохранена (" + tr.rows + " строк) — «Записи поездок»");
    }

    private LinearLayout alarmCard(TextView[] out) {
        LinearLayout card = ui.card();
        card.setBackground(ui.rrStroke(0x33E53935, Ui.RED, 16));
        TextView t = ui.text("", 14.5f, Ui.RED, true);
        card.addView(t);
        card.setVisibility(View.GONE);
        out[0] = t;
        LinearLayout.LayoutParams lp = Ui.match();
        lp.bottomMargin = ui.dp(8);
        card.setLayoutParams(lp);
        return card;
    }

    /** Тревоги на экране слежения: дочитывает то, чего нет среди показанных датчиков, не чаще раза в 5 с (лампу — раз в 30 с). */
    private final class AlarmWatch {
        final Alarms.Settings set = Alarms.load(MainActivity.this);
        Boolean milBefore;
        boolean milNow;
        long lastExtra, lastMil;
        double coolant = Double.NaN, volt = Double.NaN, rpm = Double.NaN;
        final Set<String> active = new HashSet<>();

        void tick(int s, Map<Integer, Double> vals, LinearLayout card, TextView tv) throws IOException {
            if (!set.on || obd == null) return;
            long now = System.currentTimeMillis();
            boolean extra = now - lastExtra > 5000;
            if (vals.containsKey(0x05)) coolant = vals.get(0x05);
            else if (extra) coolant = readPid(0x05);
            if (vals.containsKey(0x0C)) rpm = vals.get(0x0C);
            else if (extra) rpm = readPid(0x0C);
            if (vals.containsKey(0x42)) volt = vals.get(0x42);
            else if (extra) volt = readVolt();
            if (extra) lastExtra = now;
            if (set.mil && now - lastMil > 30000) {
                lastMil = now;
                List<Integer> st = ObdParser.findData(obd.send("0101", 3000), 1, 0x01);
                if (st != null && !st.isEmpty()) {
                    milNow = (st.get(0) & 0x80) != 0;
                    if (milBefore == null) milBefore = milNow;
                }
            }
            List<String> msgs = Alarms.check(set, coolant, volt, rpm, milNow, milBefore != null && milBefore);
            boolean fresh = false;
            for (String m : msgs) if (!active.contains(m)) fresh = true;
            active.clear();
            active.addAll(msgs);
            if (fresh) {
                vibrate();
                beep();
                AppLog.log("Тревога: " + String.join(" | ", msgs));
            }
            StringBuilder sb = new StringBuilder();
            for (String m : msgs) sb.append("🚨 ").append(m).append("\n");
            String txt = sb.toString().trim();
            onScreen(s, () -> {
                tv.setText(txt);
                card.setVisibility(txt.isEmpty() ? View.GONE : View.VISIBLE);
            });
        }

        private double readPid(int pid) throws IOException {
            if (supportedPids != null && !supportedPids.contains(pid)) return Double.NaN;
            Double v = Pids.get(pid).value(ObdParser.findData(obd.send(String.format(Locale.ROOT, "01%02X", pid), 2000), 1, pid));
            return v == null ? Double.NaN : v;
        }
    }

    private void beep() {
        try {
            android.media.ToneGenerator tg = new android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, 90);
            tg.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 700);
            new Handler(Looper.getMainLooper()).postDelayed(tg::release, 1000);
        } catch (RuntimeException e) {
            AppLog.log("Звук тревоги не сработал: " + e);
        }
    }

    private void alarmsScreen() {
        LinearLayout c = page("Тревоги", null, null);
        Alarms.Settings a = Alarms.load(this);
        TextView expl = ui.text("Пока открыты «Живые данные» или «Приборы», приложение следит за машиной и подаёт звук и вибрацию, если:", 13f, Ui.TEXT2, false);
        expl.setPadding(ui.dp(4), 0, 0, ui.dp(10));
        c.addView(expl);
        c.addView(ui.listRow(a.on ? "✓" : "○", a.on ? Ui.GREEN : Ui.TEXT2, "Тревоги " + (a.on ? "включены" : "выключены"), "Нажмите, чтобы " + (a.on ? "выключить" : "включить"), () -> {
            a.on = !a.on;
            Alarms.save(this, a);
            refresh();
        }));
        c.addView(ui.listRow("🌡", Ui.RED, "Перегрев", String.format(Locale.ROOT, "Охлаждающая жидкость от %.0f °C", a.coolantMax), () ->
                askNumber("Порог перегрева, °C (обычная рабочая температура — около 90–105)", Math.round(a.coolantMax), v -> {
                    if (v < 90 || v > 130) { toast("Введите от 90 до 130"); return; }
                    a.coolantMax = v;
                    Alarms.save(this, a);
                    refresh();
                })));
        c.addView(ui.listRow("🔋", Ui.ORANGE, "Слабая зарядка", String.format(Locale.ROOT, "Ниже %.1f В при работающем двигателе", a.voltMin), () ->
                askNumber("Порог зарядки, десятые доли вольта (126 = 12,6 В; норма при работе 13,5–14,8 В)", Math.round(a.voltMin * 10), v -> {
                    if (v < 115 || v > 136) { toast("Введите от 115 до 136"); return; }
                    a.voltMin = v / 10.0;
                    Alarms.save(this, a);
                    refresh();
                })));
        c.addView(ui.listRow(a.mil ? "✓" : "○", a.mil ? Ui.GREEN : Ui.TEXT2, "Загорелась лампа Check Engine", "Проверка раз в 30 секунд · нажмите, чтобы " + (a.mil ? "выключить" : "включить"), () -> {
            a.mil = !a.mil;
            Alarms.save(this, a);
            refresh();
        }));
        TextView n = ui.text("Когда приложение свёрнуто или экран слежения закрыт, тревоги не работают. Температура и напряжение дочитываются раз в 5 секунд, даже если их нет в списке датчиков.", 11.5f, Ui.TEXT2, false);
        n.setPadding(ui.dp(4), ui.dp(10), 0, 0);
        c.addView(n);
    }

    private void tripsScreen() {
        LinearLayout c = page("Записи поездок", null, null);
        List<java.io.File> files = TripLog.list(TripLog.dir(getFilesDir()));
        TextView expl = ui.text("Запись включается кнопкой «⏺ Записать поездку» в «Живых данных»: пишутся датчики, которые там показаны. Хранятся последние " + TripLog.KEEP + " записей.", 13f, Ui.TEXT2, false);
        expl.setPadding(ui.dp(4), 0, 0, ui.dp(10));
        c.addView(expl);
        if (files.isEmpty()) {
            c.addView(emptyCard("🎞", "Записей пока нет", "Откройте «Живые данные» и нажмите «⏺ Записать поездку».", "📈  Живые данные",
                    () -> { if (needConnection()) go(this::liveScreen); }));
            return;
        }
        for (java.io.File f : files) {
            String name = f.getName().replace(".csv", "");
            String when = name.length() >= 16 ? name.substring(8, 10) + "." + name.substring(5, 7) + "." + name.substring(0, 4) + " " + name.substring(11, 13) + ":" + name.substring(14, 16) : name;
            c.addView(ui.listRow("🎞", Ui.PURPLE, when, String.format(Locale.ROOT, "%.1f КБ", f.length() / 1024.0), () -> {
                tripFile = f;
                go(this::tripScreen);
            }));
        }
    }

    private java.io.File tripFile;

    private void tripScreen() {
        java.io.File f = tripFile;
        LinearLayout c = page("Запись поездки", "Удалить", () -> new AlertDialog.Builder(this).setTitle("Удалить запись?")
                .setMessage(f.getName())
                .setPositiveButton("Удалить", (d, w) -> {
                    if (!f.delete()) AppLog.log("Запись не удалилась: " + f);
                    onBackPressed();
                })
                .setNegativeButton("Отмена", null).show());
        TripLog.Trip t;
        try {
            t = TripLog.read(f);
        } catch (IOException e) {
            AppLog.logError("чтение записи", e);
            c.addView(ui.text("Запись не прочиталась: " + e.getMessage(), 14f, Ui.RED, false));
            return;
        }
        LinearLayout head = ui.card();
        head.addView(ui.text(t.car, 15f, Ui.TEXT, true));
        head.addView(ui.text(String.format(Locale.ROOT, "Длительность %d:%02d · замеров %d", (long) t.duration() / 60, (long) t.duration() % 60, t.rows.size()), 13f, Ui.TEXT2, false));
        head.addView(ui.button("📤  Поделиться файлом CSV", Ui.PRIMARY, false, () -> shareFile(f, "text/csv", "Запись поездки")), ui.matchTop(10));
        c.addView(head);
        for (int k = 0; k < t.names.size(); k++) {
            double[] st = t.stats(k);
            LinearLayout card = ui.card();
            card.addView(ui.text(t.names.get(k), 14.5f, Ui.TEXT, true));
            if (st == null) card.addView(ui.text("нет значений", 13f, Ui.TEXT2, false));
            else {
                String f1 = st[2] - st[0] >= 20 ? "%.0f" : "%.1f";
                LinearLayout sr = ui.hbox();
                sr.setPadding(0, ui.dp(8), 0, 0);
                sr.addView(statCell(String.format(Locale.ROOT, f1, st[0]), "мин", Ui.CYAN), Ui.weight(1));
                sr.addView(statCell(String.format(Locale.ROOT, f1, st[1]), "среднее", Ui.TEXT), Ui.weight(1));
                sr.addView(statCell(String.format(Locale.ROOT, f1, st[2]), "макс", Ui.ORANGE), Ui.weight(1));
                card.addView(sr);
            }
            if (st != null) {
                LineChart ch = new LineChart(this, t.column(k), TRIP_COLORS[k % TRIP_COLORS.length]).span(t.duration()).format(st[2] - st[0] >= 20 ? "%.0f" : "%.1f");
                LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(-1, ui.dp(150));
                chp.topMargin = ui.dp(8);
                card.addView(ch, chp);
            }
            LinearLayout.LayoutParams lp = Ui.match();
            lp.topMargin = ui.dp(8);
            c.addView(card, lp);
        }
    }

    private static final int[] TRIP_COLORS = {Ui.CYAN, Ui.ORANGE, Ui.GREEN, Ui.PURPLE, Ui.PINK, Ui.YELLOW};

    /** 3.14: карточка с графиком всей записи: заголовок, диапазон, сам график, подпись цветов. */
    private View chartCard(String title, double[][] series, int[] colors, String legend, String fmt) {
        return chartCard(title, new LineChart(this, series, colors, null).format(fmt), series, legend, fmt);
    }

    /**
     * 3.16: карточка графика — заголовок, «мин … макс», график LineChart (сетка, подписи, палец — значения), подпись цветов
     * точками нужного цвета.
     */
    private View chartCard(String title, LineChart chart, double[][] series, String legend, String fmt) {
        LinearLayout card = ui.card();
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (double[] sr : series) for (double v : sr) if (!Double.isNaN(v)) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
        LinearLayout hr = ui.hbox();
        hr.addView(ui.text(title, 14.5f, Ui.TEXT, true), Ui.weight(1));
        if (lo <= hi) hr.addView(ui.chip(String.format(Locale.ROOT, fmt + " … " + fmt, lo, hi), Ui.TEXT2));
        card.addView(hr);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(170));
        cp.topMargin = ui.dp(10);
        card.addView(chart, cp);
        if (legend != null) {
            TextView lg = ui.text(legend, 11.5f, Ui.TEXT2, false);
            lg.setPadding(0, ui.dp(6), 0, 0);
            card.addView(lg);
        }
        TextView hint = ui.text("Проведите пальцем по графику — значения в этой точке.", 10.5f, Ui.alpha(Ui.TEXT2, 0xA0), false);
        hint.setPadding(0, ui.dp(4), 0, 0);
        card.addView(hint);
        LinearLayout.LayoutParams lp = ui.matchTop(0);
        lp.bottomMargin = ui.dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    /** Отправить файл другому приложению (Telegram, почта, диск). */
    private void shareFile(java.io.File f, String mime, String subject) {
        try {
            Uri u = androidx.core.content.FileProvider.getUriForFile(this, getPackageName() + ".files", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mime);
            i.putExtra(Intent.EXTRA_STREAM, u);
            i.putExtra(Intent.EXTRA_SUBJECT, subject);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, subject));
        } catch (RuntimeException e) {
            AppLog.logError("отправка файла", e);
            toast("Файл не отправился: " + e.getMessage());
        }
    }

    // ============================== 3.10: отчёт для покупки (PDF) ==============================

    private BuyerReport.Input buyerInput() {
        BuyerReport.Input in = new BuyerReport.Input();
        in.stored = dtcStored;
        in.pending = dtcPending;
        in.permanent = dtcPermanent;
        in.mil = milOn;
        in.readiness = readiness;
        in.year = carYear();
        in.modules = modules;
        in.mileage = mileage;
        in.hvVerdict = hv != null ? Checks.hvVerdict(hv) : null;
        in.engine = engineFindings;
        in.battery = batteryText;
        in.batteryState = batteryState;
        return in;
    }

    private void buyerPdf() {
        if (dtcStored == null && modules == null && mileage == null && engineFindings == null && batteryText.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Пока нечего класть в отчёт")
                    .setMessage("Сначала проверьте машину — лучше всего «Полная проверка машины». Отчёт соберёт всё, что проверено в этом подключении.")
                    .setPositiveButton(connected ? "Полная проверка" : "Подключить", (d, w) -> { if (connected) go(this::fullCheckScreen); else onConnectClicked(); })
                    .setNegativeButton("Отмена", null).show();
            return;
        }
        java.io.File pdf = writeBuyerPdf();
        if (pdf != null) shareFile(pdf, "application/pdf", "Отчёт о проверке машины");
    }

    /** Шапка PDF-отчёта: машина, VIN, пробег, дата, номер отчёта. */
    BuyerReport.Head buyerHead() {
        Garage.Car car = car();
        BuyerReport.Head h = new BuyerReport.Head();
        Date now = new Date();
        h.car = demoMode ? "Демо-машина (" + DEMO_MAKE + " " + DEMO_MODEL + ", эмулятор)" : car != null ? car.title() : "Не указана";
        if (car != null && !demoMode) {
            StringBuilder sb = new StringBuilder();
            if (car.year > 0) sb.append(car.year).append(" г.");
            if (!car.fuel.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(car.fuel);
            if (car.engineL > 0) sb.append(sb.length() > 0 ? " · " : "").append(String.format(Locale.ROOT, "%.1f л", car.engineL));
            h.sub = sb.toString();
        }
        h.vin = !lastVin.isEmpty() ? lastVin : car != null && !demoMode ? car.vin : "";
        if (EcuScanner.lastClusterKm > 0) h.km = ServicePlan.fmt(EcuScanner.lastClusterKm) + " км (приборная панель)";
        else if (mileage != null && mileage.maxCurrent() > 0) h.km = ServicePlan.fmt(Math.round(mileage.maxCurrent())) + " км (по блокам)";
        h.date = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(now);
        h.number = "MK-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(now);
        return h;
    }

    /** Собрать PDF в папку cache/reports; null — не получилось (причина в журнале). */
    java.io.File writeBuyerPdf() {
        try {
            java.io.File dir = new java.io.File(getCacheDir(), "reports");
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("папка не создалась: " + dir);
            BuyerReport.Head head = buyerHead();
            List<BuyerReport.Line> lines = BuyerReport.summary(buyerInput());
            java.io.File f = new java.io.File(dir, head.number + ".pdf");
            BuyerReport.writePdf(f, head, lines, buildReportText(), BuildConfig.VERSION_NAME);
            AppLog.log("PDF-отчёт: " + f.getName() + ", " + f.length() + " байт");
            return f;
        } catch (Exception e) {
            AppLog.logError("PDF-отчёт", e);
            toast("PDF не собрался: " + e.getMessage() + " (подробности в журнале)");
            return null;
        }
    }

    // ============================== приборы ==============================

    private void gaugesScreen() {
        LinearLayout c = page("Приборы", null, null);
        final int s = screen;
        if (supportedPids == null) {
            c.addView(loadingCard("Узнаю, какие датчики есть у этой машины…"));
            runTask(() -> {
                List<Integer> sup = Pids.supported(obd);
                ui(() -> {
                    supportedPids = sup;
                    if (screen == s) refresh();
                });
            });
            return;
        }
        int[] wish = {0x0C, 0x0D, 0x05, 0x04, 0x11, 0x42, 0x0B, 0x10, 0x5C, 0x0F};
        List<Integer> pids = new ArrayList<>();
        for (int p : wish) if (supportedPids.contains(p) && pids.size() < 6) pids.add(p);
        if (pids.isEmpty()) {
            c.addView(ui.text("Машина не сообщила датчиков для приборов.", 14f, Ui.TEXT2, false));
            return;
        }
        TextView[] alarmTv = new TextView[1];
        LinearLayout alarmCard = alarmCard(alarmTv);
        c.addView(alarmCard);
        Map<Integer, GaugeView> gauges = new HashMap<>();
        LinearLayout row = null;
        for (int i = 0; i < pids.size(); i++) {
            Pids.Pid p = Pids.get(pids.get(i));
            GaugeView g = new GaugeView(this);
            g.setup(p.name, p.unit, p.min, p.max, p.warn, p.danger, p.decimals);
            gauges.put(p.pid, g);
            FrameLayout box = new FrameLayout(this);
            box.setBackground(ui.rrStroke(Ui.SURFACE, Ui.STROKE, 18));
            box.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
            box.addView(g);
            if (i % 2 == 0) {
                row = ui.hbox();
                LinearLayout.LayoutParams rp = Ui.match();
                rp.bottomMargin = ui.dp(12);
                c.addView(row, rp);
            }
            LinearLayout.LayoutParams bp = Ui.weight(1);
            if (i % 2 == 0) bp.rightMargin = ui.dp(6); else bp.leftMargin = ui.dp(6);
            row.addView(box, bp);
        }
        if (pids.size() % 2 == 1) row.addView(new View(this), Ui.weight(1));
        liveRunning = true;
        worker.submit(() -> {
            AlarmWatch alarms = new AlarmWatch();
            try {
                while (liveRunning && screen == s && obd != null) {
                    Map<Integer, Double> vals = new HashMap<>();
                    for (int pid : pids) {
                        if (!liveRunning || screen != s) break;
                        Double v = Pids.get(pid).value(ObdParser.findData(obd.send(String.format(Locale.ROOT, "01%02X", pid), 2000), 1, pid));
                        if (v != null) {
                            gauges.get(pid).setValue(v);
                            vals.put(pid, v);
                        }
                    }
                    alarms.tick(s, vals, alarmCard, alarmTv[0]);
                }
            } catch (IOException e) {
                AppLog.logError("приборы", e);
                connected = false;
                toast("Связь с адаптером потеряна. Подключитесь заново.");
            }
        });
    }

    // ============================== готовность ==============================

    private void readinessScreen() {
        LinearLayout c = page("Готовность и техосмотр", "Обновить", () -> { readiness = null; refresh(); });
        final int s = screen;
        if (readiness == null) {
            c.addView(loadingCard("Читаю самопроверки двигателя…"));
            runTask(() -> {
                List<Integer> st = ObdParser.findData(obd.send("0101", 4000), 1, 0x01);
                ObdParser.Readiness rd = ObdParser.readiness(st);
                boolean mil = st != null && !st.isEmpty() && (st.get(0) & 0x80) != 0;
                ui(() -> {
                    readiness = rd != null ? rd : new ObdParser.Readiness();
                    milOn = mil;
                    if (screen == s) refresh();
                });
            });
            return;
        }
        TextView expl = ui.text("Машина сама проверяет свои системы во время поездок. «Не готов» — проверка ещё не прошла: так бывает после стирания ошибок или снятия аккумулятора. Перед покупкой несколько «не готов» — повод спросить продавца.", 13f, Ui.TEXT2, false);
        expl.setPadding(ui.dp(4), 0, 0, ui.dp(12));
        c.addView(expl);
        if (readiness.lines.isEmpty()) {
            c.addView(ui.text("Машина не ответила на запрос готовности.", 14f, Ui.TEXT2, false));
            return;
        }
        // 3.16: кольцо «готово N из M» и список систем с отметками
        int ready = readiness.supported - readiness.notReady;
        LinearLayout hero = ui.card();
        LinearLayout hr = ui.hbox();
        RingView ring = new RingView(this, 96);
        int rc = readiness.notReady == 0 ? Ui.GREEN : readiness.notReady >= 2 ? Ui.ORANGE : Ui.YELLOW;
        ring.set(readiness.supported == 0 ? Double.NaN : ready / (double) readiness.supported, rc, ready + "/" + readiness.supported, "готовы");
        hr.addView(ring);
        LinearLayout ht = ui.vbox();
        ht.setPadding(ui.dp(14), 0, 0, 0);
        ht.addView(ui.text(readiness.notReady == 0 ? "Все самопроверки пройдены" : "Не готово: " + readiness.notReady, 18f, rc, true));
        ht.addView(ui.text("Лампа Check Engine " + (milOn ? "горит" : "не горит"), 13f, milOn ? Ui.ORANGE : Ui.TEXT2, false));
        hr.addView(ht, Ui.weight(1));
        hero.addView(hr);
        c.addView(hero);
        c.addView(ui.label("Системы"));
        LinearLayout card = ui.card();
        boolean first = true;
        for (String line : readiness.lines) {
            int i = line.lastIndexOf(": ");
            String name = i > 0 ? line.substring(0, i) : line;
            String st = i > 0 ? line.substring(i + 2) : "";
            boolean na = st.startsWith("не поддерж");
            boolean ok = st.equals("готов");
            if (!first) card.addView(ui.divider());
            first = false;
            LinearLayout row = ui.hbox();
            row.setPadding(0, ui.dp(6), 0, ui.dp(6));
            row.addView(ui.badge(na ? "–" : ok ? "✓" : "…", na ? Ui.TEXT2 : ok ? Ui.GREEN : Ui.ORANGE, 30));
            TextView nt = ui.text(name, 14f, na ? Ui.TEXT2 : Ui.TEXT, false);
            nt.setPadding(ui.dp(12), 0, ui.dp(8), 0);
            row.addView(nt, Ui.weight(1));
            row.addView(ui.chip(na ? "нет у машины" : ok ? "готов" : "не готов", na ? Ui.TEXT2 : ok ? Ui.GREEN : Ui.ORANGE));
            card.addView(row);
        }
        c.addView(card);
        // 3.10: пройдёт ли техосмотр
        Inspection.Result r = Inspection.check(readiness, milOn, dtcStored, dtcPermanent, carYear());
        c.addView(ui.label("Техосмотр"));
        LinearLayout ic = ui.card();
        ic.addView(ui.text(r.title(), 17f, r.state == Inspection.PASS ? Ui.GREEN : r.state == Inspection.RISK ? Ui.ORANGE : Ui.RED, true));
        for (String x : r.reasons) ic.addView(ui.text("• " + x, 13f, Ui.TEXT, false));
        if (dtcStored == null) ic.addView(ui.text("Коды ещё не читались — откройте «Ошибки двигателя», чтобы итог был полным.", 12.5f, Ui.ORANGE, false));
        c.addView(ic);
        if (!r.howTo.isEmpty()) {
            LinearLayout hc = ui.card();
            hc.addView(ui.text("Как завершить самопроверки", 14f, Ui.TEXT, true));
            for (String x : r.howTo) hc.addView(ui.text("• " + x, 12.5f, Ui.TEXT2, false));
            c.addView(hc, ui.matchTop(12));
        }
        TextView rule = ui.text("Допуск — общее правило: до 2000 г. — 2 незавершённые самопроверки, с 2001 г. — 1. Станция техосмотра может проверять строже.", 11.5f, Ui.TEXT2, false);
        rule.setPadding(ui.dp(4), ui.dp(10), 0, 0);
        c.addView(rule);
    }

    private String inspectionShort() {
        Inspection.Result r = Inspection.check(readiness, milOn, dtcStored, dtcPermanent, carYear());
        return (readiness.supported - readiness.notReady) + "/" + readiness.supported + " готовы · " + r.title().substring(2);
    }

    // ============================== стоп-кадр ==============================

    private void freezeScreen() {
        LinearLayout c = page("Стоп-кадр", null, null);
        final int s = screen;
        LinearLayout load = loadingCard("Читаю данные, сохранённые в момент ошибки…");
        c.addView(load);
        runTask(() -> {
            List<String[]> rows = new ArrayList<>();
            String cause = "";
            DtcDatabase.preload();
            List<Integer> d = ObdParser.findData(obd.send("020200", 4000), 2, 0x02);
            if (d != null && d.size() >= 3 && (d.get(1) != 0 || d.get(2) != 0)) cause = ObdParser.dtcCode(d.get(1), d.get(2));
            if (!cause.isEmpty()) DtcInfo.get(cause);
            int[] want = {0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x2F, 0x33, 0x42, 0x46, 0x5C, 0x1F};
            for (int pid : want) {
                List<Integer> r = ObdParser.findData(obd.send(String.format(Locale.ROOT, "02%02X00", pid), 2500), 2, pid);
                if (r == null || r.size() < 2) continue;
                Pids.Pid p = Pids.get(pid);
                Double v = p.value(new ArrayList<>(r.subList(1, r.size())));
                if (v != null) rows.add(new String[]{p.name, p.format(v)});
            }
            final String causeF = cause;
            onScreen(s, () -> {
                c.removeView(load);
                if (rows.isEmpty() && causeF.isEmpty()) {
                    LinearLayout e = ui.card();
                    e.addView(ui.text("Стоп-кадра нет", 17f, Ui.TEXT, true));
                    e.addView(ui.text("Машина сохраняет его, когда появляется ошибка. Нет ошибок — нет и стоп-кадра (или его стёрли вместе с ошибками).", 13.5f, Ui.TEXT2, false));
                    c.addView(e);
                    return;
                }
                if (!causeF.isEmpty()) {
                    LinearLayout h = ui.card();
                    h.addView(ui.text("Сохранён из-за ошибки " + causeF, 16f, Ui.ORANGE, true));
                    h.addView(ui.text(DtcDatabase.describe(causeF, carMake()), 13.5f, Ui.TEXT, false));
                    h.addView(ui.text("Подробнее о коде ›", 13f, Ui.PRIMARY, true));
                    h.setOnClickListener(v -> openCode(causeF));
                    c.addView(h);
                }
                c.addView(ui.label("Состояние двигателя в тот момент"));
                View pend = null;
                for (String[] r : rows) {
                    int sp = r[1].lastIndexOf(' ');
                    boolean unit = sp > 0 && !Character.isDigit(r[1].charAt(r[1].length() - 1));
                    Ui.Metric m = ui.metric(r[0], unit ? r[1].substring(sp + 1) : "", Ui.TEXT, false);
                    m.label.setSingleLine(false);
                    m.label.setMaxLines(2);
                    m.label.setMinLines(2);
                    m.set(unit ? r[1].substring(0, sp) : r[1], null);
                    m.value.setTextSize(22f);
                    if (pend == null) pend = m.view;
                    else { c.addView(ui.pair(pend, m.view)); pend = null; }
                }
                if (pend != null) c.addView(ui.pair(pend, null));
            });
        });
    }

    // ============================== о машине ==============================

    private void infoScreen() {
        LinearLayout c = page("О машине", null, null);
        final int s = screen;
        LinearLayout load = loadingCard("Читаю сведения из блока управления…");
        c.addView(load);
        runTask(() -> {
            List<String[]> rows = new ArrayList<>();
            String vin = readVin();
            if (VehicleCatalog.validVin(vin)) lastVin = vin;
            rows.add(new String[]{"VIN", vin.isEmpty() ? "не отдаёт" : vin});
            if (VehicleCatalog.validVin(vin)) {
                String make = VehicleCatalog.makeFromVin(vin);
                int year = VehicleCatalog.yearFromVin(vin);
                if (!make.isEmpty()) rows.add(new String[]{"Марка (по VIN)", make});
                if (year > 0) rows.add(new String[]{"Модельный год (по VIN)", String.valueOf(year)});
            }
            String ecu = ObdParser.asciiPayload(obd.send("090A", 4000), 9, 0x0A);
            if (!ecu.isEmpty()) rows.add(new String[]{"Блок управления", ecu});
            String cal = ObdParser.asciiPayload(obd.send("0904", 4000), 9, 0x04);
            if (!cal.isEmpty()) rows.add(new String[]{"Номер прошивки (CALID)", cal});
            List<Integer> cvn = ObdParser.findData(obd.send("0906", 4000), 9, 0x06);
            if (cvn != null && !cvn.isEmpty()) {
                StringBuilder h = new StringBuilder();
                for (int b : cvn) h.append(String.format(Locale.ROOT, "%02X", b));
                rows.add(new String[]{"Контрольная сумма (CVN)", h.toString()});
            }
            List<Integer> std = ObdParser.findData(obd.send("011C", 3000), 1, 0x1C);
            if (std != null && !std.isEmpty()) rows.add(new String[]{"Стандарт", Pids.obdStandard(std.get(0))});
            List<Integer> fuel = ObdParser.findData(obd.send("0151", 3000), 1, 0x51);
            if (fuel != null && !fuel.isEmpty()) rows.add(new String[]{"Топливо", Pids.fuelType(fuel.get(0))});
            rows.add(new String[]{"Протокол", protocol.isEmpty() ? "—" : protocol});
            voltage = obd.send("ATRV", 1500).replace(">", "").trim();
            rows.add(new String[]{"Напряжение (на разъёме)", voltage});
            rows.add(new String[]{"Адаптер", obd.send("ATI", 1500).replace(">", "").trim()});
            if (supportedPids != null) rows.add(new String[]{"Стандартных датчиков", String.valueOf(supportedPids.size())});
            onScreen(s, () -> {
                c.removeView(load);
                LinearLayout card = ui.card();
                for (String[] r : rows) card.addView(ui.kv(r[0], r[1], Ui.TEXT));
                c.addView(card);
                Garage.Car car = Garage.current(this);
                if (car != null) {
                    c.addView(ui.label("В гараже"));
                    LinearLayout g = ui.card();
                    g.addView(ui.kv("Машина", car.title(), Ui.TEXT));
                    if (car.year > 0) g.addView(ui.kv("Год", String.valueOf(car.year), Ui.TEXT));
                    if (!car.fuel.isEmpty()) g.addView(ui.kv("Топливо", car.fuel, Ui.TEXT));
                    String note = car.vin.isEmpty() ? "" : ExtraStore.note(this, car.vin);
                    if (!note.isEmpty()) g.addView(ui.kv("Заметка", note, Ui.TEXT));
                    c.addView(g);
                }
            });
        });
    }

    // ============================== блоки и пробег ==============================

    private void scanScreen() {
        LinearLayout c = page("Блоки и пробег", null, null);
        final int s = screen;
        TextView expl = ui.text("Опрос всех блоков управления: ошибки каждого блока и пробег, где он хранится. Только чтение. Двигатель не заводить, зажигание включить. На старых машинах (K-line) — до 30 минут.", 13f, Ui.TEXT2, false);
        expl.setPadding(ui.dp(4), 0, 0, ui.dp(12));
        c.addView(expl);
        LinearLayout res = ui.card();
        TextView out = mono(lastScanText.isEmpty() ? "Ещё не запускался." : kmCorrectionText() + lastScanText);
        res.addView(out);
        c.addView(ui.button("▶  Начать опрос", Ui.PINK, true, () -> {
            out.setText("Начинаю…");
            runTask(() -> {
                if (lastVin.isEmpty()) {
                    String vin = readVin();
                    if (VehicleCatalog.validVin(vin)) lastVin = vin;
                }
                Progress.listener = t -> onScreen(s, () -> out.setText("Идёт опрос. Двигатель не заводить, зажигание не выключать.\n\n" + t));
                String r;
                try {
                    r = EcuScanner.scan(obd, lastVin);
                } finally {
                    Progress.listener = null;
                }
                lastScanText = r;
                AppLog.log("Скан блоков завершён");
                String shown = kmCorrectionText() + r;
                onScreen(s, () -> out.setText(shown));
            });
        }));
        c.addView(res, ui.matchTop(12));
        c.addView(ui.button("🔧  Поправить пробег в отчёте", Ui.ORANGE, false, this::editKm), ui.matchTop(12));
    }

    // ============================== 3.5: модель в базе, проверки при покупке ==============================

    /** 3.5: подключена демо-машина — у неё своя модель (Toyota Corolla Hybrid 2020), гараж не трогаем. */
    private boolean demoMode = false;
    static final String DEMO_MAKE = "Toyota", DEMO_MODEL = "Corolla Hybrid", DEMO_FILE = "Toyota-Corolla-Hybrid";
    static final int DEMO_YEAR = 2020;

    private void resetChecks() {
        modules = null;
        mileage = null;
        condition = null;
        hv = null;
        sectionValues.clear();
        engineFindings = null;
        batteryText = "";
        batteryState = BuyerReport.NONE;
        // 3.18.0: проверка форсунок — новая проверка при новом подключении (прошлые — в истории на телефоне)
        injIdle = null;
        injSnaps = null;
        injSnapL = null;
        injDecay = null;
        injOffL = null;
        injMode06 = null;
        injRunT = 0;
        injSel = -1;
        injStatus = "";
        injCold = null;
    }

    /** 3.10: итог проверки аккумулятора и стартера (для отчёта и PDF). */
    private String batteryText = "";
    private int batteryState = BuyerReport.NONE;

    private Garage.Car car() {
        return Garage.current(this);
    }

    private String carMake() {
        if (demoMode) return DEMO_MAKE;
        Garage.Car car = car();
        return car != null && !car.make.isEmpty() ? car.make : VehicleCatalog.makeFromVin(lastVin);
    }

    private String carModel() {
        if (demoMode) return DEMO_MODEL;
        Garage.Car car = car();
        return car != null ? car.model : "";
    }

    private int carYear() {
        if (demoMode) return DEMO_YEAR;
        Garage.Car car = car();
        if (car != null && car.year > 0) return car.year;
        return VehicleCatalog.yearFromVin(lastVin);
    }

    /** Модель в базе: выбранная вручную или подобранная по марке/модели; null — нет. */
    private String modelFile() {
        if (demoMode) return DEMO_FILE;
        Garage.Car car = car();
        if (car != null && "-".equals(car.obdb)) return null;
        if (car != null && !car.obdb.isEmpty()) return car.obdb;
        return ModelData.bestMatch(carMake(), carModel(), carYear());
    }

    /** Загруженная модель или null. В фоновом потоке. */
    private ModelData.Model model() {
        String f = modelFile();
        if (f == null) return null;
        try {
            return ModelData.load(f);
        } catch (IOException e) {
            AppLog.logError("модель из базы", e);
            return null;
        }
    }

    /** Карточка ошибки с причиной и кнопкой «Повторить». */
    private LinearLayout errorCard(String title, String why, Runnable retry) {
        LinearLayout e = ui.card();
        e.setBackground(ui.rrStroke(Ui.SURFACE, Ui.alpha(Ui.RED, 0x80), 18));
        e.addView(ui.text("✗ " + title, 16f, Ui.RED, true));
        TextView w = ui.text(why, 13.5f, Ui.TEXT2, false);
        w.setPadding(0, ui.dp(6), 0, ui.dp(10));
        e.addView(w);
        if (retry != null) e.addView(ui.button("↻  Повторить", Ui.PRIMARY, false, retry));
        return e;
    }

    /** Пустое состояние: «нечего показать» с пояснением и, по желанию, действием. */
    private LinearLayout emptyCard(String icon, String title, String why, String action, Runnable onAction) {
        LinearLayout e = ui.card();
        LinearLayout r = ui.hbox();
        r.addView(ui.badge(icon, Ui.TEXT2, 44));
        LinearLayout tx = ui.vbox();
        tx.setPadding(ui.dp(12), 0, 0, 0);
        tx.addView(ui.text(title, 16f, Ui.TEXT, true));
        tx.addView(ui.text(why, 13f, Ui.TEXT2, false));
        r.addView(tx, Ui.weight(1));
        e.addView(r);
        if (action != null) {
            TextView b = ui.button(action, Ui.PRIMARY, false, onAction);
            LinearLayout.LayoutParams lp = Ui.match();
            lp.topMargin = ui.dp(12);
            e.addView(b, lp);
        }
        return e;
    }

    /** Фоновая работа экрана: ход — в карточке, ошибка — карточкой с «Повторить». */
    private void screenTask(int s, LinearLayout c, View loading, String what, ObdTask task) {
        liveRunning = false;
        worker.submit(() -> {
            if (obd == null) {
                onScreen(s, () -> { c.removeView(loading); c.addView(errorCard(what, "Адаптер не подключён.", null)); });
                return;
            }
            try {
                task.run();
            } catch (IOException e) {
                AppLog.logError(what, e);
                connected = false;
                onScreen(s, () -> { c.removeView(loading); c.addView(errorCard(what, "Связь с адаптером потеряна: " + e.getMessage()
                        + ". Проверьте зажигание и адаптер, подключитесь заново.", this::onConnectClicked)); });
            } catch (Exception e) {
                AppLog.logError(what, e);
                onScreen(s, () -> { c.removeView(loading); c.addView(errorCard(what, "Не получилось: " + e
                        + ". Причина записана в журнал.", () -> { screen++; refresh(); })); });
            } finally {
                Progress.listener = null;
            }
        });
    }

    private LinearLayout progressCard(int s, String text) {
        LinearLayout card = loadingCard(text);
        TextView pt = ui.text("", 12f, Ui.TEXT2, false);
        pt.setTypeface(Typeface.MONOSPACE);
        pt.setPadding(0, ui.dp(10), 0, 0);
        card.addView(pt);
        Progress.listener = t -> onScreen(s, () -> pt.setText(t));
        return card;
    }

    private boolean kline() {
        return obd != null && !obd.can;
    }

    private LinearLayout klineCard(String where) {
        return emptyCard("📟", "У этой машины старая шина K-line",
                where + " работает по CAN. Для старых машин — «Глубокий поиск пробега» и «Ошибки двигателя».",
                "🧬  Глубокий поиск пробега", () -> go(this::scanScreen));
    }

    private LinearLayout needModelCard(String what) {
        return emptyCard("📚", "Модель не выбрана в базе",
                what + " читается по данным конкретной модели. Выберите её — это займёт пару секунд.",
                "📚  Выбрать модель", () -> go(this::modelPickScreen));
    }

    // ---------- выбор модели в базе ----------

    private void modelPickScreen() {
        LinearLayout c = page("Модель в базе", null, null);
        if (demoMode) {
            c.addView(emptyCard("🧪", "Демо-машина: " + ModelData.titleOf(DEMO_FILE),
                    "У демо-машины модель в базе своя, её не меняют. Для своей машины выберите её в гараже и подключите адаптер.", null, null));
            return;
        }
        Garage.Car car = car();
        if (car == null) {
            c.addView(emptyCard("🚗", "Сначала выберите машину", "Модель в базе привязывается к машине в гараже.",
                    "🚗  Открыть гараж", () -> go(this::garageScreen)));
            return;
        }
        String make = carMake();
        TextView expl = ui.text("Данные модели (пробег в блоках, состояние узлов, батарея) берутся из открытой базы OBDb. "
                + "Выберите модель, ближайшую к вашей. База собрана в основном по машинам из США — часть команд у европейских версий может не ответить.", 13f, Ui.TEXT2, false);
        expl.setPadding(ui.dp(4), 0, 0, ui.dp(12));
        c.addView(expl);
        String cur = modelFile();
        List<String[]> list = new ArrayList<>(ModelData.modelsOf(make));
        if (list.isEmpty()) {
            c.addView(emptyCard("🔍", "Для марки «" + (make.isEmpty() ? "?" : make) + "» в базе моделей нет",
                    "Работают стандартные функции: ошибки, все блоки, живые данные, готовность, пробег по стандарту.", null, null));
        }
        for (String[] m : list) {
            boolean on = m[1].equals(cur);
            c.addView(ui.listRow(on ? "✓" : null, Ui.GREEN, make + " " + m[0], on ? "Выбрана" : null, () -> {
                car.obdb = m[1];
                Garage.save(this, car);
                resetChecks();
                toast("Модель в базе: " + make + " " + m[0]);
                onBackPressed();
            }));
        }
        c.addView(ui.listRow("✗", Ui.TEXT2, "Моей модели нет", "Будут только стандартные функции", () -> {
            car.obdb = "-";
            Garage.save(this, car);
            resetChecks();
            onBackPressed();
        }));
        if (!car.obdb.isEmpty()) {
            c.addView(ui.listRow("↺", Ui.PRIMARY, "Подбирать автоматически", "По марке и модели из гаража", () -> {
                car.obdb = "";
                Garage.save(this, car);
                resetChecks();
                onBackPressed();
            }));
        }
    }

    // ---------- пробег и скрутка ----------

    private void mileageScreen() {
        LinearLayout c = page("Пробег и скрутка", mileage != null ? "Обновить" : null, () -> { mileage = null; refresh(); });
        final int s = screen;
        if (kline()) {
            c.addView(klineCard("Проверка пробега по блокам"));
            return;
        }
        if (mileage == null) {
            TextView expl = ui.text("Что проверяется: пробег во всех блоках, где он хранится (стандарт OBD, VAG, база OBDb), "
                    + "пробег, который блоки запомнили при событиях (он не может быть больше текущего), "
                    + "как давно стирали ошибки и отключали аккумулятор. Только чтение, около минуты.", 13.5f, Ui.TEXT2, false);
            expl.setPadding(ui.dp(4), 0, 0, ui.dp(12));
            c.addView(expl);
            LinearLayout prog = progressCard(s, "Читаю пробег из блоков…");
            c.addView(prog);
            screenTask(s, c, prog, "Пробег не прочитан", () -> {
                Checks.Mileage r = Checks.mileage(obd, carMake(), carModel(), model(), carYear());
                mileage = r;
                onScreen(s, this::refresh);
            });
            return;
        }
        Checks.Mileage r = mileage;
        LinearLayout sum = ui.card();
        boolean warn = !r.warnings.isEmpty();
        LinearLayout row = ui.hbox();
        row.addView(ui.badge(warn ? "!" : r.current.isEmpty() ? "?" : "✓", warn ? Ui.ORANGE : r.current.isEmpty() ? Ui.TEXT2 : Ui.GREEN, 52));
        TextView vt = ui.text(r.verdict, 15f, Ui.TEXT, true);
        vt.setPadding(ui.dp(14), 0, 0, 0);
        row.addView(vt, Ui.weight(1));
        sum.addView(row);
        for (String w : r.warnings) {
            TextView t = ui.text("⚠ " + w, 13.5f, Ui.ORANGE, false);
            t.setPadding(0, ui.dp(8), 0, 0);
            sum.addView(t);
        }
        c.addView(sum);
        c.addView(ui.label("Пробег в блоках"));
        if (r.current.isEmpty()) {
            c.addView(emptyCard("📏", "Ни один блок не отдал пробег", modelFile() == null
                    ? "Для этой машины способ неизвестен. Выберите модель в базе — способов станет больше."
                    : "Известные способы для этой модели не ответили.", modelFile() == null ? "📚  Выбрать модель" : null,
                    () -> go(this::modelPickScreen)));
        } else {
            LinearLayout card = ui.card();
            for (Odometer.Reading x : r.current) {
                card.addView(ui.kv(x.name + " · " + x.module, String.format(Locale.ROOT, "%,.0f км", x.km).replace(',', ' '), Ui.TEXT));
                TextView src = ui.text(x.source + (x.unitNote.isEmpty() ? "" : " · на приборке " + x.unitNote), 11.5f, Ui.TEXT2, false);
                src.setPadding(0, 0, 0, ui.dp(6));
                card.addView(src);
            }
            c.addView(card);
        }
        c.addView(ui.label("Пробег при событиях"));
        if (r.events.isEmpty()) {
            c.addView(ui.text(modelFile() == null ? "Нужна модель в базе." : "Блоки этой модели не сообщили пробег при событиях.", 13f, Ui.TEXT2, false));
        } else {
            LinearLayout card = ui.card();
            double mx = r.maxCurrent();
            for (ModelData.Value e : r.events) {
                boolean bad = mx > 0 && e.num > mx + 100;
                card.addView(ui.kv(e.sig.name + " · " + e.sig.cmd.h, e.text, bad ? Ui.RED : Ui.TEXT));
            }
            c.addView(card);
        }
        c.addView(ui.label("Следы «подготовки»"));
        LinearLayout prep = ui.card();
        prep.addView(ui.kv("После стирания ошибок", r.kmSinceClear >= 0 ? r.kmSinceClear + " км" : "—",
                Ui.TEXT));
        prep.addView(ui.kv("Прогревов после стирания", r.warmupsSinceClear >= 0 ? String.valueOf(r.warmupsSinceClear) : "—", Ui.TEXT));
        prep.addView(ui.kv("Работы после стирания", r.minSinceClear >= 0 ? r.minSinceClear + " мин" : "—", Ui.TEXT));
        for (ModelData.Value b : r.battery) prep.addView(ui.kv(b.sig.name, b.text, Ui.TEXT));
        c.addView(prep);
        TextView lic = ui.text("Способы чтения — стандарт OBD, VAG и база OBDb (github.com/OBDb, CC BY-SA 4.0). В машину ничего не записывается.", 11.5f, Ui.TEXT2, false);
        lic.setPadding(ui.dp(4), ui.dp(12), 0, 0);
        c.addView(lic);
    }

    // ---------- состояние узлов ----------

    private void conditionScreen() {
        LinearLayout c = page("Состояние узлов", condition != null ? "Обновить" : null, () -> { condition = null; refresh(); });
        final int s = screen;
        if (kline()) {
            c.addView(klineCard("Состояние узлов"));
            return;
        }
        if (adapterBlocks(c)) return;
        if (modelFile() == null) {
            c.addView(needModelCard("Состояние узлов"));
            return;
        }
        if (condition == null) {
            LinearLayout prog = progressCard(s, "Читаю сажевый фильтр, форсунки, масло, коробку, шины…");
            c.addView(prog);
            screenTask(s, c, prog, "Состояние узлов не прочитано", () -> {
                ModelData.Model m = model();
                if (m == null) throw new IllegalStateException("модель из базы не загрузилась");
                condition = Checks.condition(obd, m, carYear());
                onScreen(s, this::refresh);
            });
            return;
        }
        String origin = ModelData.originNote(carMake(), carModel(), carYear(), modelFile());
        if (!origin.isEmpty()) {
            TextView on = ui.text("ℹ️ " + origin, 12.5f, Ui.TEXT2, false);
            on.setPadding(ui.dp(4), 0, 0, ui.dp(10));
            c.addView(on);
        }
        boolean any = false;
        for (String[] t : ModelData.TOPICS) {
            List<ModelData.Value> l = condition.get(t[0]);
            if (l == null || l.isEmpty()) continue;
            any = true;
            TextView lbl = ui.label(t[1] + "  " + t[2]);
            c.addView(lbl);
            LinearLayout card = ui.card();
            // 3.17.3 (снимок экрана из сборки: «Transmission fluid temperature, variant 10/11/14/21/9/12» — шесть одинаковых строк):
            // варианты одного показателя с тем же значением — одной строкой
            Map<String, String> seen = new LinkedHashMap<>();
            int shown = 0, hidden = 0;
            for (ModelData.Value v : l) {
                String base = v.sig.name.replaceAll("(?i),?\\s*variant\\s*\\d+\\s*$", "").trim();
                if (v.text.equals(seen.get(base))) continue;
                seen.put(base, v.text);
                if (shown++ >= 40) { hidden++; continue; }
                card.addView(ui.kv(base, v.text, Ui.TEXT));
            }
            if (hidden > 0) card.addView(ui.text("… и ещё " + hidden + " — полностью в «Данные модели»", 12f, Ui.TEXT2, false));
            lbl.setText((t[1] + "  " + t[2] + " · " + seen.size()).toUpperCase());
            c.addView(card);
        }
        if (!any) {
            c.addView(emptyCard("🛠", "Узлы не ответили", "Команды из базы для этой модели не ответили — возможно, европейская версия отличается. "
                    + "Попробуйте другую модель в базе или «Данные модели».", "📚  Выбрать модель", () -> go(this::modelPickScreen)));
        }
        TextView note = ui.text("Названия показателей — как в базе OBDb (по-английски). Значения — с машины.", 11.5f, Ui.TEXT2, false);
        note.setPadding(ui.dp(4), ui.dp(12), 0, 0);
        c.addView(note);
    }

    // ---------- батарея гибрида ----------

    private void hvScreen() {
        LinearLayout c = page("Батарея гибрида", hv != null ? "Обновить" : null, () -> { hv = null; refresh(); });
        final int s = screen;
        if (kline()) {
            c.addView(klineCard("Проверка батареи"));
            return;
        }
        if (adapterBlocks(c)) return;
        String file = modelFile();
        if (file == null) {
            c.addView(needModelCard("Батарея гибрида"));
            return;
        }
        if (hv == null) {
            LinearLayout prog = progressCard(s, "Читаю ячейки и здоровье батареи…");
            c.addView(prog);
            screenTask(s, c, prog, "Батарея не прочитана", () -> {
                ModelData.Model m = model();
                if (m == null) throw new IllegalStateException("модель из базы не загрузилась");
                if (!Checks.hasHv(m, carYear())) {
                    onScreen(s, () -> {
                        c.removeView(prog);
                        c.addView(emptyCard("🔋", "У этой модели в базе нет высоковольтной батареи",
                                "Если машина — гибрид или электромобиль, выберите в базе её гибридную версию (например, «Corolla Hybrid»).",
                                "📚  Выбрать модель", () -> go(this::modelPickScreen)));
                    });
                    return;
                }
                hv = Checks.hv(obd, m, carYear());
                onScreen(s, this::refresh);
            });
            return;
        }
        Checks.Hv h = hv;
        String verdict = Checks.hvVerdict(h);
        LinearLayout sum = ui.card();
        sum.addView(ui.text(verdict, 15f, verdict.startsWith("⚠") ? Ui.ORANGE : verdict.startsWith("✓") ? Ui.GREEN : Ui.TEXT, true));
        if (!h.cells.isEmpty()) {
            sum.addView(ui.divider());
            sum.addView(ui.kv("Ячеек / модулей", String.valueOf(h.cells.size()), Ui.TEXT));
            sum.addView(ui.kv("Минимум", String.format(Locale.ROOT, "%.3f В", h.min), Ui.TEXT));
            sum.addView(ui.kv("Максимум", String.format(Locale.ROOT, "%.3f В", h.max), Ui.TEXT));
            sum.addView(ui.kv("Среднее", String.format(Locale.ROOT, "%.3f В", h.avg), Ui.TEXT));
        }
        c.addView(sum);
        if (!h.summary.isEmpty()) {
            c.addView(ui.label("Батарея"));
            LinearLayout card = ui.card();
            for (ModelData.Value v : h.summary) card.addView(ui.kv(v.sig.name, v.text, Ui.TEXT));
            c.addView(card);
        }
        if (!h.cells.isEmpty()) {
            c.addView(ui.label("Ячейки · полоса — отклонение от средней"));
            LinearLayout card = ui.card();
            for (ModelData.Value v : h.cells) {
                double dev = Math.abs(v.num - h.avg) / (h.avg <= 0 ? 1 : h.avg);
                int col = dev > 0.05 ? Ui.RED : dev > 0.02 ? Ui.ORANGE : Ui.GREEN;
                card.addView(ui.kv(v.sig.name, v.text, col));
                card.addView(ui.bar((float) Math.min(1, dev / 0.06), col));
            }
            c.addView(card);
        }
        if (h.cells.isEmpty() && h.summary.isEmpty()) {
            c.addView(emptyCard("🔋", "Батарея не ответила", "Зажигание должно быть включено (режим READY у гибрида). Попробуйте «Обновить».", null, null));
        }
    }

    // ---------- данные модели ----------

    private void modelDataScreen() {
        LinearLayout c = page("Данные модели", null, null);
        if (kline()) {
            c.addView(klineCard("Данные модели"));
            return;
        }
        if (adapterBlocks(c)) return;
        String file = modelFile();
        if (file == null) {
            c.addView(needModelCard("Данные модели"));
            return;
        }
        final int s = screen;
        LinearLayout load = loadingCard("Открываю базу модели…");
        c.addView(load);
        screenTask(s, c, load, "База модели не открылась", () -> {
            ModelData.Model m = ModelData.load(file);
            Map<String, Integer> secs = ModelData.sections(m, carYear());
            onScreen(s, () -> {
                c.removeView(load);
                LinearLayout head = ui.card();
                head.addView(ui.text("📚 " + ModelData.titleOf(file), 16f, Ui.TEXT, true));
                int total = 0;
                for (int n : secs.values()) total += n;
                head.addView(ui.text("Показателей в базе: " + total + (carYear() > 0 ? " (для " + carYear() + " г.)" : "")
                        + ". Откройте раздел — приложение прочитает его с машины.", 12.5f, Ui.TEXT2, false));
                String origin = ModelData.originNote(carMake(), carModel(), carYear(), file);
                if (!origin.isEmpty()) head.addView(ui.text("ℹ️ " + origin, 12.5f, Ui.ORANGE, false));
                TextView ch = ui.chip("Сменить модель ›", Ui.PRIMARY);
                ch.setOnClickListener(v -> go(this::modelPickScreen));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.topMargin = ui.dp(10);
                head.addView(ch, lp);
                c.addView(head);
                c.addView(ui.label("Разделы"));
                for (Map.Entry<String, Integer> e : secs.entrySet()) {
                    String path = e.getKey();
                    List<ModelData.Value> got = sectionValues.get(path);
                    String sub = ModelData.plural(e.getValue(), "показатель", "показателя", "показателей") + (got != null ? " · прочитано " + got.size() : "");
                    c.addView(ui.listRow(null, 0, ModelData.pathRu(path), sub, () -> {
                        sectionPath = path;
                        go(this::sectionScreen);
                    }));
                }
            });
        });
    }

    private void sectionScreen() {
        final String path = sectionPath;
        LinearLayout c = page(ModelData.pathRu(path), sectionValues.containsKey(path) ? "Обновить" : null,
                () -> { sectionValues.remove(path); refresh(); });
        final int s = screen;
        if (adapterBlocks(c)) return;
        List<ModelData.Value> vals = sectionValues.get(path);
        if (vals == null) {
            LinearLayout prog = progressCard(s, "Читаю раздел с машины…");
            c.addView(prog);
            screenTask(s, c, prog, "Раздел не прочитан", () -> {
                ModelData.Model m = model();
                if (m == null) throw new IllegalStateException("модель из базы не загрузилась");
                List<ModelData.Value> r = ModelData.read(obd, m, carYear(), sg -> path.equals(sg.path), ModelData.pathRu(path));
                sectionValues.put(path, r);
                onScreen(s, this::refresh);
            });
            return;
        }
        if (vals.isEmpty()) {
            c.addView(emptyCard("📭", "Блоки не ответили", "Команды этого раздела не ответили на вашей машине — европейская версия может отличаться.", null, null));
            return;
        }
        EditText search = new EditText(this);
        search.setHint("🔍  Поиск показателя");
        search.setHintTextColor(Ui.TEXT2);
        search.setTextColor(Ui.TEXT);
        search.setSingleLine(true);
        search.setBackground(ui.rrStroke(Ui.SURFACE, Ui.STROKE, 14));
        search.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        c.addView(search);
        LinearLayout card = ui.card();
        c.addView(card, ui.matchTop(12));
        Runnable fill = () -> {
            card.removeAllViews();
            String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            int n = 0;
            for (ModelData.Value v : vals) {
                if (!q.isEmpty() && !v.sig.name.toLowerCase(Locale.ROOT).contains(q)) continue;
                card.addView(ui.kv(v.sig.name, v.text, Ui.TEXT));
                n++;
            }
            if (n == 0) card.addView(ui.text("Ничего не найдено", 13f, Ui.TEXT2, false));
        };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence x, int a, int b, int d) {}
            public void onTextChanged(CharSequence x, int a, int b, int d) {}
            public void afterTextChanged(Editable x) { fill.run(); }
        });
        fill.run();
        TextView note = ui.text("Прочитано " + vals.size() + " показателей. Названия — как в базе OBDb (github.com/OBDb, CC BY-SA 4.0).", 11.5f, Ui.TEXT2, false);
        note.setPadding(ui.dp(4), ui.dp(10), 0, 0);
        c.addView(note);
    }

    // ---------- полная проверка ----------

    private static final String[][] STEPS = {
            {"dtc", "⚠️", "Ошибки двигателя и готовность"}, {"mod", "🧩", "Ошибки всех блоков"},
            {"odo", "📏", "Пробег и скрутка"}, {"cond", "🛠", "Состояние узлов"}, {"hv", "🔋", "Батарея гибрида"},
    };

    private void fullCheckScreen() {
        LinearLayout c = page("Полная проверка", null, null);
        final int s = screen;
        TextView expl = ui.text("Приложение по очереди проверит машину. Только чтение — ничего не стирается и не записывается. "
                + "Двигатель лучше не заводить, зажигание включено. Обычно 2–5 минут.", 13f, Ui.TEXT2, false);
        expl.setPadding(ui.dp(4), 0, 0, ui.dp(12));
        c.addView(expl);
        Map<String, TextView> icons = new HashMap<>(), subs = new HashMap<>();
        Map<String, View> rows = new HashMap<>();
        LinearLayout list = ui.vbox();
        for (String[] st : STEPS) {
            LinearLayout r = ui.hbox();
            r.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
            r.setBackground(ui.ripple(ui.rrStroke(Ui.SURFACE, Ui.STROKE, 16)));
            TextView ic = ui.text("○", 20f, Ui.TEXT2, true);
            ic.setGravity(Gravity.CENTER);
            r.addView(ic, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
            LinearLayout tx = ui.vbox();
            tx.setPadding(ui.dp(10), 0, 0, 0);
            tx.addView(ui.text(st[1] + "  " + st[2], 15f, Ui.TEXT, true));
            TextView sub = ui.text("ждёт", 12.5f, Ui.TEXT2, false);
            tx.addView(sub);
            r.addView(tx, Ui.weight(1));
            LinearLayout.LayoutParams lp = Ui.match();
            lp.bottomMargin = ui.dp(8);
            list.addView(r, lp);
            icons.put(st[0], ic);
            subs.put(st[0], sub);
            rows.put(st[0], r);
        }
        c.addView(list);
        TextView prog = ui.text("", 12f, Ui.TEXT2, false);
        prog.setTypeface(Typeface.MONOSPACE);
        c.addView(prog);
        LinearLayout done = ui.vbox();
        c.addView(done, ui.matchTop(8));

        java.util.function.BiConsumer<String, String[]> set = (id, v) -> onScreen(s, () -> {
            // v = {иконка, цвет-код, подпись}
            TextView ic = icons.get(id);
            ic.setText(v[0]);
            ic.setTextColor(v[1].equals("ok") ? Ui.GREEN : v[1].equals("warn") ? Ui.ORANGE : v[1].equals("err") ? Ui.RED
                    : v[1].equals("run") ? Ui.PRIMARY : Ui.TEXT2);
            subs.get(id).setText(v[2]);
        });
        rows.get("dtc").setOnClickListener(v -> go(this::dtcScreen));
        rows.get("mod").setOnClickListener(v -> go(this::allModulesScreen));
        rows.get("odo").setOnClickListener(v -> go(this::mileageScreen));
        rows.get("cond").setOnClickListener(v -> go(this::conditionScreen));
        rows.get("hv").setOnClickListener(v -> go(this::hvScreen));
        Progress.listener = t -> onScreen(s, () -> prog.setText(t));
        worker.submit(() -> {
            int warns = 0, errs = 0;
            try {
                // 1. ошибки двигателя
                set.accept("dtc", new String[]{"◐", "run", "читаю…"});
                try {
                    dtcWork();
                    int n = dtcStored.size() + dtcPending.size() + dtcPermanent.size();
                    boolean notReady = readiness != null && readiness.notReady >= 2;
                    if (n > 0 || notReady) warns++;
                    set.accept("dtc", new String[]{n > 0 || notReady ? "!" : "✓", n > 0 || notReady ? "warn" : "ok",
                            (n == 0 ? "ошибок нет" : "ошибок: " + n) + (milOn ? " · лампа горит" : "")
                                    + (readiness != null ? " · готовность " + (readiness.supported - readiness.notReady) + "/" + readiness.supported : "")});
                } catch (IOException e) {
                    throw e;
                } catch (Exception e) {
                    errs++;
                    AppLog.logError("полная проверка: ошибки", e);
                    set.accept("dtc", new String[]{"✗", "err", "не получилось: " + e.getMessage()});
                }
                if (screen != s) return;
                // 2. все блоки
                if (!obd.can) {
                    set.accept("mod", new String[]{"—", "skip", "у K-line — пропущено"});
                } else {
                    set.accept("mod", new String[]{"◐", "run", "ищу блоки…"});
                    boolean vag = EcuScanner.vagCar(lastVin, carMake());
                    modules = AllModules.scan(obd, vag, carMake(), carModel());
                    int f = 0;
                    for (AllModules.Module m : modules) f += m.faults.size();
                    if (f > 0) warns++;
                    set.accept("mod", new String[]{f > 0 ? "!" : "✓", f > 0 ? "warn" : "ok", "блоков: " + modules.size() + (f == 0 ? " · ошибок нет" : " · ошибок: " + f)});
                }
                if (screen != s) return;
                ModelData.Model m = model();
                // 3. пробег
                if (!obd.can) {
                    set.accept("odo", new String[]{"—", "skip", "у K-line — «Глубокий поиск пробега»"});
                } else {
                    set.accept("odo", new String[]{"◐", "run", "читаю пробег…"});
                    mileage = Checks.mileage(obd, carMake(), carModel(), m, carYear());
                    boolean w = !mileage.warnings.isEmpty();
                    if (w) warns++;
                    set.accept("odo", new String[]{w ? "!" : mileage.current.isEmpty() ? "?" : "✓", w ? "warn" : mileage.current.isEmpty() ? "skip" : "ok", mileage.verdict});
                }
                if (screen != s) return;
                // 4. узлы
                if (!obd.can || m == null) {
                    set.accept("cond", new String[]{"—", "skip", m == null ? "нужна модель в базе — нажмите, чтобы выбрать" : "у K-line — пропущено"});
                    if (m == null) onScreen(s, () -> rows.get("cond").setOnClickListener(v -> go(this::modelPickScreen)));
                } else {
                    set.accept("cond", new String[]{"◐", "run", "читаю узлы…"});
                    condition = Checks.condition(obd, m, carYear());
                    int n = 0;
                    for (List<ModelData.Value> l : condition.values()) n += l.size();
                    set.accept("cond", new String[]{n > 0 ? "✓" : "?", n > 0 ? "ok" : "skip", n > 0 ? "прочитано показателей: " + n : "узлы не ответили"});
                }
                if (screen != s) return;
                // 5. батарея
                if (!obd.can || m == null || !Checks.hasHv(m, carYear())) {
                    set.accept("hv", new String[]{"—", "skip", m == null ? "нужна модель в базе" : "не гибрид / нет данных в базе"});
                } else {
                    set.accept("hv", new String[]{"◐", "run", "читаю батарею…"});
                    hv = Checks.hv(obd, m, carYear());
                    String v = Checks.hvVerdict(hv);
                    if (v.startsWith("⚠")) warns++;
                    set.accept("hv", new String[]{v.startsWith("⚠") ? "!" : v.startsWith("✓") ? "✓" : "?", v.startsWith("⚠") ? "warn" : v.startsWith("✓") ? "ok" : "skip", v});
                }
            } catch (IOException e) {
                AppLog.logError("полная проверка", e);
                connected = false;
                errs++;
                onScreen(s, () -> done.addView(errorCard("Проверка прервана", "Связь с адаптером потеряна: " + e.getMessage(), this::onConnectClicked)));
                return;
            } catch (Exception e) {
                AppLog.logError("полная проверка", e);
                errs++;
            } finally {
                Progress.listener = null;
            }
            final int w = warns, er = errs;
            onScreen(s, () -> {
                prog.setText("");
                LinearLayout sum = ui.card();
                sum.addView(ui.text(w == 0 && er == 0 ? "✓ Серьёзных замечаний нет" : "Замечаний: " + w + (er > 0 ? " · не получилось: " + er : ""),
                        18f, w == 0 && er == 0 ? Ui.GREEN : Ui.ORANGE, true));
                sum.addView(ui.text("Нажмите на шаг, чтобы открыть подробности. Всё попало в отчёт.", 12.5f, Ui.TEXT2, false));
                done.addView(sum);
                LinearLayout btns = ui.hbox();
                btns.setPadding(0, ui.dp(12), 0, 0);
                LinearLayout.LayoutParams p1 = Ui.weight(1);
                p1.rightMargin = ui.dp(6);
                btns.addView(ui.button("📤  Отчёт", Ui.PRIMARY, true, () -> go(this::reportScreen)), p1);
                LinearLayout.LayoutParams p2 = Ui.weight(1);
                p2.leftMargin = ui.dp(6);
                btns.addView(ui.button("Готово", Ui.TEXT2, false, this::onBackPressed), p2);
                done.addView(btns);
            });
        });
    }

    // ============================== что поддерживается ==============================

    /** 3.8: полный разбор «что умеет» вместо короткого окна. */
    private void showSupport(Garage.Car car) {
        editCar = car;
        infoMode = false;
        go(this::capabilityScreen);
    }

    // ============================== все блоки (CAN) ==============================

    private void allModulesScreen() {
        LinearLayout c = page("Все блоки", modules != null ? "Обновить" : null, () -> { modules = null; refresh(); });
        final int s = screen;
        if (adapterBlocks(c)) return;
        if (obd != null && !obd.can) {
            LinearLayout e = ui.card();
            e.addView(ui.text("У этой машины старая шина K-line", 16f, Ui.TEXT, true));
            e.addView(ui.text("Опрос всех блоков по CAN ей не подходит. Ошибки двигателя — в «Ошибки двигателя», остальные блоки и пробег — в «Глубокий поиск пробега».", 13.5f, Ui.TEXT2, false));
            c.addView(e);
            return;
        }
        if (modules == null) {
            TextView expl = ui.text("Приложение найдёт все блоки управления на шине CAN и прочитает ошибки каждого: ABS, подушки, кузов, климат, приборка и т.д. Работает на большинстве машин примерно с 2008 года. Только чтение. Займёт 1–3 минуты; зажигание включено.", 13.5f, Ui.TEXT2, false);
            expl.setPadding(ui.dp(4), 0, 0, ui.dp(12));
            c.addView(expl);
            LinearLayout prog = ui.card();
            TextView pt = mono("");
            prog.addView(pt);
            prog.setVisibility(View.GONE);
            TextView start = ui.button("▶  Найти блоки и прочитать ошибки", Ui.RED, true, () -> {});
            start.setOnClickListener(v -> {
                start.setVisibility(View.GONE);
                prog.setVisibility(View.VISIBLE);
                pt.setText("Начинаю…");
                runTask(() -> {
                    if (lastVin.isEmpty()) {
                        String vin = readVin();
                        if (VehicleCatalog.validVin(vin)) lastVin = vin;
                    }
                    Garage.Car car = Garage.current(this);
                    boolean vag = EcuScanner.vagCar(lastVin, car != null ? car.make : carMake());
                    Progress.listener = t -> onScreen(s, () -> pt.setText(t));
                    List<AllModules.Module> res;
                    try {
                        res = AllModules.scan(obd, vag, carMake(), carModel());
                    } finally {
                        Progress.listener = null;
                    }
                    ui(() -> {
                        modules = res;
                        if (screen == s) refresh();
                    });
                });
            });
            c.addView(start);
            c.addView(prog, ui.matchTop(12));
            return;
        }
        int total = 0;
        for (AllModules.Module m : modules) total += m.faults.size();
        LinearLayout sum = ui.card();
        LinearLayout r = ui.hbox();
        r.addView(ui.badge(total == 0 ? "✓" : "!", total == 0 ? Ui.GREEN : Ui.RED, 52));
        LinearLayout tx = ui.vbox();
        tx.setPadding(ui.dp(14), 0, 0, 0);
        tx.addView(ui.text(modules.isEmpty() ? "Блоки не ответили" : total == 0 ? "Ошибок нет" : "Ошибок: " + total, 19f, Ui.TEXT, true));
        tx.addView(ui.text("Блоков найдено: " + modules.size(), 12.5f, Ui.TEXT2, false));
        r.addView(tx, Ui.weight(1));
        sum.addView(r);
        if (modules.isEmpty()) {
            TextView w = ui.text("На шине CAN не ответил ни один блок. Возможно, у машины нет CAN или доступ к блокам закрыт шлюзом. Журнал сохранён.", 13f, Ui.TEXT2, false);
            w.setPadding(0, ui.dp(8), 0, 0);
            sum.addView(w);
        }
        c.addView(sum);
        if (total > 0) {
            c.addView(ui.button("🗑  Стереть ошибки во всех блоках", Ui.RED, true, () -> confirmClearModules(new ArrayList<>(modules))), ui.matchTop(12));
        }
        for (AllModules.Module m : modules) {
            c.addView(ui.label(m.title() + " · " + m.id()));
            LinearLayout card = ui.card();
            if (!m.ids.isEmpty()) {   // 3.12: паспорт блока (номер детали, программа…)
                StringBuilder id = new StringBuilder();
                for (Map.Entry<String, String> e : m.ids.entrySet()) id.append(id.length() > 0 ? "\n" : "").append(e.getKey()).append(": ").append(e.getValue());
                TextView it = ui.text(id.toString(), 11.5f, Ui.TEXT2, false);
                it.setPadding(0, 0, 0, ui.dp(6));
                card.addView(it);
            }
            if (m.faults.isEmpty()) {
                card.addView(ui.text(m.refused ? "Блок не дал прочитать ошибки" + (m.refuseWhy.isEmpty() ? "" : ": " + m.refuseWhy) : "✓ Ошибок нет", 14f, m.refused ? Ui.TEXT2 : Ui.GREEN, false));
            } else {
                for (AllModules.Fault f : m.faults) {
                    LinearLayout fr = ui.hbox();
                    fr.addView(ui.text(f.code, 15f, Ui.ORANGE, true), Ui.weight(1));
                    fr.addView(ui.chip(f.state, f.state.equals("активна") ? Ui.RED : Ui.ORANGE));
                    card.addView(fr);
                    boolean ok = AllModules.applies(m, f.code);
                    TextView d = ui.text(AllModules.faultText(m, f.code, carMake()) + (ok ? "  ›" : ""), 13f, Ui.TEXT2, false);
                    d.setPadding(0, ui.dp(2), 0, ui.dp(8));
                    card.addView(d);
                    if (f.status >= 0) {   // 3.13.2: статус ошибки по ISO 14229-1
                        String more = "Статус: " + AllModules.statusRu(f.status) + "."
                                + (f.ftb > 0 ? String.format(Locale.ROOT, " Тип неисправности %02X (последние цифры кода; расшифровка — в платном стандарте SAE J2012-DA и у производителя).", f.ftb) : "")
                                + (f.ext || f.snap ? " Блок отдал " + (f.ext && f.snap ? "доп. данные и снимок условий" : f.ext ? "доп. данные" : "снимок условий")
                                + " — записаны в журнал (что в них, описывает производитель; у Fiat описания закрыты)." : "");
                        TextView st = ui.text(more, 12f, Ui.TEXT2, false);
                        st.setPadding(0, 0, 0, ui.dp(8));
                        card.addView(st);
                    }
                    if (ok) {   // подробности кода (причины, признаки) — только если общее описание к блоку подходит
                        fr.setOnClickListener(v -> openCode(f.code));
                        d.setOnClickListener(v -> openCode(f.code));
                    }
                }
                List<AllModules.Module> one = new ArrayList<>();
                one.add(m);
                card.addView(ui.button("Стереть ошибки этого блока", Ui.RED, false, () -> confirmClearModules(one)));
            }
            c.addView(card);
        }
    }

    private void confirmClearModules(List<AllModules.Module> list) {
        new AlertDialog.Builder(this).setTitle("Стереть ошибки?")
                .setMessage("Будут стёрты ошибки " + (list.size() == 1 ? "блока «" + list.get(0).title() + "»" : "всех блоков (" + list.size() + ")")
                        + ". Перед покупкой машины сначала сохраните отчёт. Если неисправность осталась — ошибка вернётся.\n\nДвигатель заглушен, зажигание включено.")
                .setPositiveButton("Стереть", (d, w) -> runTask(() -> {
                    StringBuilder res = new StringBuilder();
                    int ok = 0;
                    for (AllModules.Module m : list) {
                        if (m.faults.isEmpty()) continue;
                        String why = AllModules.clear(obd, m);
                        if (why == null) ok++;
                        else res.append(m.title()).append(": ").append(why).append("\n");
                    }
                    final String fail = res.toString().trim();
                    final int okF = ok;
                    ui(() -> {
                        new AlertDialog.Builder(this).setTitle(fail.isEmpty() ? "Готово" : "Стёрто не везде")
                                .setMessage("Стёрто блоков: " + okF + (fail.isEmpty() ? "" : "\n\nНе стёрлось:\n" + fail)
                                        + "\n\nНажмите «Обновить», чтобы проверить заново.")
                                .setPositiveButton("Понятно", null).show();
                    });
                }))
                .setNegativeButton("Отмена", null).show();
    }

    // ============================== сервис (3.2) ==============================

    private void serviceScreen() {
        // 3.10: напоминания о сервисе по пробегу и дате + порядок сброса ТО; аккумулятор, тесты и разгон — в своих разделах главного экрана
        LinearLayout c = page("Сервис и ТО", null, null);
        String make = carMake();
        Garage.Car car = car();
        if (car == null) {
            c.addView(ui.text("Добавьте машину в гараж — напоминания ведутся для каждой машины отдельно.", 14f, Ui.TEXT2, false));
            c.addView(ui.button("🚗  Гараж", Ui.PRIMARY, true, () -> go(this::garageScreen)), ui.matchTop(12));
        } else {
            ServicePlan.Plan plan = ServicePlan.load(this, car);
            long known = knownKm();
            LinearLayout kc = ui.card();
            kc.addView(ui.text(car.title(), 13f, Ui.TEXT2, false));
            kc.addView(ui.text(plan.nowKm >= 0 ? "Пробег: " + ServicePlan.fmt(plan.nowKm) + " км" : "Пробег не указан", 22f, Ui.TEXT, true));
            if (known > 0 && known != plan.nowKm) {
                TextView use = ui.chip("Прочитан из машины: " + ServicePlan.fmt(known) + " км — взять ›", Ui.CYAN);
                use.setOnClickListener(v -> { plan.nowKm = known; ServicePlan.save(this, car, plan); refresh(); });
                LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(-2, -2);
                up.topMargin = ui.dp(8);
                kc.addView(use, up);
            }
            kc.addView(ui.button("Указать пробег", Ui.PRIMARY, false, () -> askNumber("Текущий пробег, км", plan.nowKm, v -> {
                plan.nowKm = v;
                ServicePlan.save(this, car, plan);
                refresh();
            })), ui.matchTop(10));
            c.addView(kc);
            c.addView(ui.label("Что и когда менять"));
            long now = System.currentTimeMillis();
            // 3.16: у каждой позиции — полоса «сколько срока прошло» (по пробегу или времени, что ближе)
            for (ServicePlan.Item it : plan.items) {
                int st = it.state(plan.nowKm, now);
                int col = st == 0 ? Ui.RED : st == 1 ? Ui.ORANGE : st == 2 ? Ui.GREEN : Ui.TEXT2;
                LinearLayout card = ui.card();
                card.setBackground(ui.ripple(ui.rrStroke(Ui.SURFACE, st == 0 ? Ui.alpha(Ui.RED, 0x80) : Ui.STROKE, 16)));
                LinearLayout top = ui.hbox();
                top.addView(ui.badge(st == 0 ? "!" : st == 1 ? "◔" : st == 2 ? "✓" : "○", col, 34));
                LinearLayout tx = ui.vbox();
                tx.setPadding(ui.dp(12), 0, ui.dp(6), 0);
                tx.addView(ui.text(it.name, 14.5f, Ui.TEXT, true));
                String ev = every(it);
                tx.addView(ui.text(ev.equals("срок не задан") ? "срок не задан — нажмите, чтобы вписать" : "каждые " + ev, 11.5f, Ui.TEXT2, false));
                top.addView(tx, Ui.weight(1));
                top.addView(ui.chip(st == 0 ? "просрочено" : st == 1 ? "скоро" : st == 2 ? "в порядке" : "нет данных", col));
                card.addView(top);
                double u = it.used(plan.nowKm, now);
                if (!Double.isNaN(u)) {
                    MeterView mv = new MeterView(this);
                    mv.set(Math.min(1, u), col);
                    card.addView(mv, ui.matchTop(10));
                }
                TextView stt = ui.text(it.status(plan.nowKm, now), 12.5f, st == 0 ? Ui.RED : Ui.TEXT2, false);
                stt.setPadding(0, ui.dp(6), 0, 0);
                card.addView(stt);
                card.setOnClickListener(v -> editServiceItem(car, plan, it));
                LinearLayout.LayoutParams lp = Ui.match();
                lp.bottomMargin = ui.dp(8);
                c.addView(card, lp);
            }
            TextView note = ui.text((ServicePlan.hasMakerPlan(car)
                    ? "Сроки — по регламенту Fiat для Doblò (инструкция Fiat, план обслуживания). При тяжёлых условиях (город, пыль, прицеп) Fiat велит проверять чаще. "
                    : "Регламента этой марки в приложении нет — сроки не заданы. Впишите их из сервисной книжки (нажмите на строку). ")
                    + "Напоминания видны здесь и на главном экране; уведомлений, когда приложение закрыто, нет.", 11.5f, Ui.TEXT2, false);
            note.setPadding(ui.dp(4), ui.dp(8), 0, 0);
            c.addView(note);
        }
        c.addView(ui.label("Сброс индикатора ТО"));
        c.addView(ui.listRow("🛢", Ui.ORANGE, "Сброс сервиса (масло / ТО)", make.isEmpty() ? "Выберите машину в гараже — покажу порядок для марки" : "Порядок для " + make,
                () -> showText("Сброс сервиса" + (make.isEmpty() ? "" : " — " + make), (make.equals("Fiat") ? "" : ServiceGuide.NOTE) + ServiceGuide.serviceReset(make)
                        + "\n\nПочему не через разъём: команды электронного сброса у каждой марки свои и не публикуются. "
                        + "Записывать в приборку команды наугад нельзя — это может её испортить. Кнопками на приборке сброс безопасен.")));
    }

    private static String every(ServicePlan.Item it) {
        List<String> p = new ArrayList<>();
        if (it.everyKm > 0) p.add(ServicePlan.fmt(it.everyKm) + " км");
        if (it.everyMonths > 0) p.add(it.everyMonths + " мес.");
        return p.isEmpty() ? "срок не задан" : String.join(" / ", p);
    }

    /** Пробег, прочитанный в этом подключении (стандартный, из блоков или приборки), 0 — нет. */
    private long knownKm() {
        if (mileage != null && mileage.maxCurrent() > 0) return Math.round(mileage.maxCurrent());
        return Math.max(0, EcuScanner.lastClusterKm);
    }

    private String serviceShort() {
        Garage.Car car = car();
        if (car == null) return "Напоминания о замене масла, фильтров, ремня";
        ServicePlan.Plan p = ServicePlan.load(this, car);
        ServicePlan.Item it = p.nearest(System.currentTimeMillis());
        if (it == null) return "Напоминания: укажите, когда что меняли";
        return (it.state(p.nowKm, System.currentTimeMillis()) == 0 ? "⚠ " : "") + it.name + ": " + it.status(p.nowKm, System.currentTimeMillis());
    }

    private interface LongSink {
        void put(long v);
    }

    private void askNumber(String title, long current, LongSink sink) {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        if (current >= 0) et.setText(String.valueOf(current));
        new AlertDialog.Builder(this).setTitle(title).setView(et)
                .setPositiveButton("Сохранить", (d, w) -> {
                    try {
                        sink.put(Long.parseLong(et.getText().toString().trim()));
                    } catch (NumberFormatException e) {
                        toast("Введите число");
                    }
                })
                .setNegativeButton("Отмена", null).show();
    }

    private void editServiceItem(Garage.Car car, ServicePlan.Plan plan, ServicePlan.Item it) {
        LinearLayout box = ui.vbox();
        box.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
        EditText lastKm = new EditText(this);
        lastKm.setInputType(InputType.TYPE_CLASS_NUMBER);
        lastKm.setHint("Пробег при замене, км");
        if (it.lastKm >= 0) lastKm.setText(String.valueOf(it.lastKm));
        EditText lastDate = new EditText(this);
        lastDate.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_DATE);
        lastDate.setHint("Дата замены, ДД.ММ.ГГГГ");
        SimpleDateFormat df = new SimpleDateFormat("dd.MM.yyyy", Locale.ROOT);
        if (it.lastTime > 0) lastDate.setText(df.format(new Date(it.lastTime)));
        EditText km = new EditText(this);
        km.setInputType(InputType.TYPE_CLASS_NUMBER);
        km.setHint("Менять каждые, км (0 — не по пробегу)");
        km.setText(String.valueOf(it.everyKm));
        EditText mo = new EditText(this);
        mo.setInputType(InputType.TYPE_CLASS_NUMBER);
        mo.setHint("Менять каждые, месяцев (0 — не по времени)");
        mo.setText(String.valueOf(it.everyMonths));
        box.addView(ui.text("Когда меняли", 12.5f, Ui.TEXT2, false));
        box.addView(lastKm);
        box.addView(lastDate);
        box.addView(ui.text("Как часто менять", 12.5f, Ui.TEXT2, false));
        box.addView(km);
        box.addView(mo);
        new AlertDialog.Builder(this).setTitle(it.name).setView(box)
                .setPositiveButton("Сохранить", (d, w) -> {
                    try {
                        String lk = lastKm.getText().toString().trim(), ld = lastDate.getText().toString().trim();
                        it.lastKm = lk.isEmpty() ? -1 : Long.parseLong(lk);
                        if (ld.isEmpty()) it.lastTime = 0;
                        else {
                            df.setLenient(false);
                            it.lastTime = df.parse(ld).getTime();
                        }
                        it.everyKm = Integer.parseInt(km.getText().toString().trim().isEmpty() ? "0" : km.getText().toString().trim());
                        it.everyMonths = Integer.parseInt(mo.getText().toString().trim().isEmpty() ? "0" : mo.getText().toString().trim());
                        if (it.lastKm >= 0 && plan.nowKm < it.lastKm) plan.nowKm = it.lastKm;
                        ServicePlan.save(this, car, plan);
                        refresh();
                    } catch (NumberFormatException | java.text.ParseException e) {
                        toast("Не сохранилось: проверьте числа и дату (например 15.03.2026)");
                    }
                })
                .setNeutralButton("Заменено сегодня", (d, w) -> {
                    it.lastTime = System.currentTimeMillis();
                    if (plan.nowKm >= 0) it.lastKm = plan.nowKm;
                    ServicePlan.save(this, car, plan);
                    refresh();
                })
                .setNegativeButton("Отмена", null).show();
    }

    private double readVolt() throws IOException {
        String v = obd.send("ATRV", 1500).replace(">", "").replace("V", "").replace(",", ".").trim();
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private void batteryScreen() {
        LinearLayout c = page("Аккумулятор и стартер", null, null);
        final int s = screen;
        // 3.16: кольцо напряжения и плитки проверки пуска вместо строк текста
        LinearLayout now = ui.card();
        LinearLayout nr = ui.hbox();
        RingView ring = new RingView(this, 104);
        nr.addView(ring);
        LinearLayout nt = ui.vbox();
        nt.setPadding(ui.dp(14), 0, 0, 0);
        nt.addView(ui.text("Сейчас на разъёме", 12.5f, Ui.TEXT2, false));
        TextView big = ui.text("—", 15f, Ui.TEXT, true);
        nt.addView(big);
        TextView verdict = ui.text("", 13f, Ui.TEXT2, false);
        verdict.setPadding(0, ui.dp(4), 0, 0);
        nt.addView(verdict);
        nr.addView(nt, Ui.weight(1));
        now.addView(nr);
        c.addView(now);
        c.addView(ui.label("Проверка пуска"));
        Ui.Metric mRest = ui.metric("ДО ПУСКА", "В", Ui.TEXT, false), mMin = ui.metric("МИНИМУМ ПРИ ПУСКЕ", "В", Ui.ORANGE, false);
        Ui.Metric mRun = ui.metric("ПОСЛЕ ПУСКА", "В", Ui.GREEN, false), mCrank = ui.metric("ПРОКРУТКА", "с", Ui.CYAN, false);
        LinearLayout crankTiles = ui.vbox();
        crankTiles.addView(ui.pair(mRest.view, mMin.view));
        crankTiles.addView(ui.pair(mRun.view, mCrank.view));
        crankTiles.setVisibility(View.GONE);
        c.addView(crankTiles);
        LinearLayout res = ui.card();
        TextView rt = ui.text("Заглушите двигатель, нажмите «Проверить пуск» и в течение 10 секунд заведите машину.", 13.5f, Ui.TEXT2, false);
        res.addView(rt);
        c.addView(res);
        final boolean[] crank = {false};
        c.addView(ui.button("▶  Проверить пуск", Ui.GREEN, true, () -> crank[0] = true), ui.matchTop(12));
        TextView norms = ui.text("Нормы: двигатель заглушен — 12,6–12,8 В полный заряд, около 12,4 В — примерно 75 %, 12,2 В и ниже — разряжен "
                + "(Kwik Fit, Renogy); при пуске — не ниже 9,6 В (нагрузочный тест BCI при +21 °C, на морозе ниже); двигатель работает — 13,5–14,8 В. "
                + "Время прокрутки показывается без оценки: от просадки до начала зарядки, точность зависит от скорости адаптера.", 12f, Ui.TEXT2, false);
        norms.setPadding(ui.dp(4), ui.dp(12), 0, 0);
        c.addView(norms);
        liveRunning = true;
        worker.submit(() -> {
            try {
                while (liveRunning && screen == s && obd != null) {
                    double v = readVolt();
                    String txt = Double.isNaN(v) ? "—" : String.format(Locale.ROOT, "%.2f В", v);
                    // 3.12: нормы с источниками — работает 13,5–14,8 В; в покое 12,6–12,8 В полный заряд, около 12,4 В ≈ 75 %,
                    // 12,2 В и ниже — разряжен, 11,8 В и ниже — сильно разряжен (Kwik Fit, Renogy, Rick's Auto Repair)
                    String ver = Double.isNaN(v) ? "" : v >= 13.5 ? (v > 14.8 ? "⚠ Выше нормы 14,8 В — перезаряд (регулятор генератора)" : "Двигатель работает, генератор заряжает ✓ (норма 13,5–14,8 В)")
                            : v >= 12.6 ? "Заглушен: аккумулятор заряжен ✓" : v >= 12.4 ? "Заглушен: заряжен примерно на 75 % — стоит подзарядить"
                            : v > 12.2 ? "Заглушен: аккумулятор подсел" : v > 11.8 ? "Заглушен: аккумулятор разряжен — нужна зарядка" : "Заглушен: сильно разряжен (11,8 В и ниже)";
                    int vc = Double.isNaN(v) ? Ui.TEXT2 : v > 14.8 ? Ui.RED : v >= 13.5 ? Ui.GREEN : v >= 12.6 ? Ui.GREEN : v >= 12.4 ? Ui.YELLOW : v > 11.8 ? Ui.ORANGE : Ui.RED;
                    onScreen(s, () -> {
                        ring.set(Double.isNaN(v) ? Double.NaN : (v - 11.5) / (15.0 - 11.5), vc, Double.isNaN(v) ? "—" : String.format(Locale.ROOT, "%.1f", v), "вольт");
                        big.setText(Double.isNaN(v) ? "—" : v >= 13.5 ? "Двигатель работает" : "Двигатель заглушен");
                        verdict.setText(ver);
                        verdict.setTextColor(vc == Ui.GREEN ? Ui.TEXT2 : vc);
                    });
                    if (crank[0]) {
                        crank[0] = false;
                        double rest = v, min = v;
                        long end = System.currentTimeMillis() + 10000;
                        long dipAt = 0, upAt = 0;   // 3.10: начало прокрутки (просадка) и пуск (пошла зарядка)
                        onScreen(s, () -> rt.setText("Заводите двигатель… (10 секунд)"));
                        while (System.currentTimeMillis() < end && liveRunning && screen == s) {
                            double x = readVolt();
                            long tNow = System.currentTimeMillis();
                            if (Double.isNaN(x)) continue;
                            if (x < min) min = x;
                            if (dipAt == 0 && x < rest - 1.0) dipAt = tNow;
                            if (dipAt > 0 && upAt == 0 && x >= Math.max(13.0, rest + 0.3)) upAt = tNow;
                        }
                        Thread.sleep(3000);
                        double run = readVolt();
                        final double mn = min, rs = rest, rn = run;
                        final double crankS = dipAt > 0 && upAt > 0 ? (upAt - dipAt) / 1000.0 : Double.NaN;
                        // 3.12: пуск — порог 9,6 В нагрузочного теста (BCI, при +21 °C); время прокрутки — без оценки (источника нормы нет)
                        String verdictCrank = mn >= 9.6 ? "не ниже 9,6 В — аккумулятор держит пуск ✓" : "⚠ ниже 9,6 В — аккумулятор слабый (или плохой контакт; на морозе порог ниже)";
                        String verdictTime = Double.isNaN(crankS) ? (dipAt == 0 ? "прокрутки не видно — двигатель не заводили?" : "пуск не замечен") : "по напряжению";
                        String verdictRun = rn >= 13.5 && rn <= 14.8 ? "генератор заряжает ✓" : rn > 14.8 ? "⚠ выше 14,8 В — перезаряд"
                                : rn > 12.6 ? "⚠ ниже 13,5 В — заряд слабый, проверьте генератор и ремень" : "двигатель не завёлся или генератор не заряжает (не выше 12,6 В)";
                        int st = mn < 9.6 || rn > 14.8 || (rn > 12.6 && rn < 13.5) ? BuyerReport.BAD
                                : rn >= 13.5 ? BuyerReport.OK : BuyerReport.NONE;
                        String sum = String.format(Locale.ROOT, "покой %.1f В · пуск мин. %.1f В%s · зарядка %.1f В", rs, mn,
                                Double.isNaN(crankS) ? "" : String.format(Locale.ROOT, " · прокрутка %.1f с", crankS), rn);
                        ui(() -> { batteryText = sum; batteryState = st; });
                        onScreen(s, () -> {
                            crankTiles.setVisibility(View.VISIBLE);
                            mRest.set(String.format(Locale.ROOT, "%.2f", rs), "в покое");
                            mMin.set(String.format(Locale.ROOT, "%.2f", mn), mn >= 9.6 ? "норма — от 9,6" : "ниже 9,6 — слабый");
                            mMin.value.setTextColor(mn >= 9.6 ? Ui.GREEN : Ui.RED);
                            mRun.set(String.format(Locale.ROOT, "%.2f", rn), rn >= 13.5 && rn <= 14.8 ? "зарядка в норме" : "вне 13,5–14,8");
                            mRun.value.setTextColor(rn >= 13.5 && rn <= 14.8 ? Ui.GREEN : Ui.ORANGE);
                            mCrank.set(Double.isNaN(crankS) ? "—" : String.format(Locale.ROOT, "%.1f", crankS), verdictTime);
                            rt.setText("Пуск: " + verdictCrank + "\nЗарядка: " + verdictRun);
                            rt.setTextColor(st == BuyerReport.BAD ? Ui.ORANGE : Ui.TEXT);
                        });
                        AppLog.log(String.format(Locale.ROOT, "Проверка АКБ: покой %.2f, пуск мин %.2f, прокрутка %s, работа %.2f", rs, mn,
                                Double.isNaN(crankS) ? "—" : String.format(Locale.ROOT, "%.1f с", crankS), rn));
                    }
                    Thread.sleep(400);
                }
            } catch (IOException e) {
                AppLog.logError("аккумулятор", e);
                connected = false;
                toast("Связь с адаптером потеряна.");
            } catch (InterruptedException ignored) {
            }
        });
    }

    /** 3.11: пробег для сравнения с часами работы двигателя — наибольший из прочитанных блоками, иначе 0. */
    private double dieselKm() {
        double km = 0;
        if (mileage != null) for (Odometer.Reading r : mileage.current) km = Math.max(km, r.km);
        return km;
    }

    private void dieselFindings(LinearLayout card, List<DieselCheck.Finding> fs) {
        card.removeAllViews();
        for (DieselCheck.Finding f : fs) {
            int col = f.state == DieselCheck.WARN || f.state == DieselCheck.BAD ? Ui.ORANGE : f.state == DieselCheck.OK ? Ui.GREEN : Ui.TEXT;
            String mark = f.state == DieselCheck.WARN || f.state == DieselCheck.BAD ? "⚠ " : f.state == DieselCheck.OK ? "✓ " : "• ";
            TextView t = ui.text(mark + f.text, 13.5f, col, false);
            t.setPadding(0, ui.dp(4), 0, ui.dp(4));
            card.addView(t);
        }
    }

    /** 3.16: плитки главных показателей дизеля и поправки форсунок (что машина отдала). */
    private void dieselTiles(LinearLayout c, Map<String, ModelData.Value> m) {
        String[][] want = {
                {"FIAT_RAIL", "FRP_A", "ДАВЛЕНИЕ В РАМПЕ", "rail"}, {"FIAT_195A", "BP_A_ACT", "НАДДУВ", "boost"},
                {"FIAT_18A0", "VGT_A_ACT", "ГЕОМЕТРИЯ ТУРБИНЫ", "vgt"}, {"EGR_A_ACT", "", "КЛАПАН EGR", "egr"},
                {"FIAT_1003", "", "ОХЛАЖДАЮЩАЯ", "cool"}, {"FIAT_1900", "FRT_A", "ТОПЛИВО", "fuel"},
                {"FIAT_OIL_DEGRAD", "", "РЕСУРС МАСЛА", "oil"}, {"FIAT_1955", "", "НАПРЯЖЕНИЕ", "volt"}};
        List<View> tiles = new ArrayList<>();
        for (String[] w : want) {
            ModelData.Value v = m.get(w[0]);
            if (v == null && !w[1].isEmpty()) v = m.get(w[1]);
            if (v == null || v.sig.map != null) continue;
            String txt = v.text;
            int sp = txt.lastIndexOf(' ');
            boolean hasUnit = sp > 0 && !Character.isDigit(txt.charAt(txt.length() - 1));
            Ui.Metric mt = ui.metric(w[2], hasUnit ? txt.substring(sp + 1) : "", Ui.CYAN, false);
            String sub = "";
            if (w[3].equals("rail")) { ModelData.Value cmd = m.get(m.containsKey("FIAT_RAIL_CMD") ? "FIAT_RAIL_CMD" : "FRP_A_CMD"); if (cmd != null) sub = "задано " + cmd.text; }
            if (w[3].equals("vgt")) { ModelData.Value cmd = m.get(m.containsKey("FIAT_189F") ? "FIAT_189F" : "VGT_A_CMD"); if (cmd != null) sub = "задано " + cmd.text; }
            if (w[3].equals("egr")) { ModelData.Value cmd = m.get("EGR_A_CMD"); if (cmd != null) sub = "задано " + cmd.text; }
            if (w[3].equals("oil")) sub = v.num >= 80 ? "пора менять масло" : "по расчёту блока";
            mt.set(hasUnit ? txt.substring(0, sp) : txt, sub);
            if (w[3].equals("oil") && v.num >= 80) mt.value.setTextColor(Ui.ORANGE);
            tiles.add(mt.view);
        }
        if (!tiles.isEmpty()) c.addView(ui.label("Главное"));
        for (int i = 0; i < tiles.size(); i += 2) c.addView(ui.pair(tiles.get(i), i + 1 < tiles.size() ? tiles.get(i + 1) : null));
        ModelData.Value i1 = m.get("FIAT_INJ1");
        if (i1 != null) {
            double[] inj = new double[4];
            String[] ids = {"FIAT_INJ1", "FIAT_INJ2", "FIAT_INJ3", "FIAT_INJ4"};
            for (int k = 0; k < 4; k++) { ModelData.Value v = m.get(ids[k]); inj[k] = v == null ? Double.NaN : v.num; }
            ModelData.Value cool = m.get("FIAT_1003");
            boolean warm = cool != null && cool.num >= ColdStart.WARM_C - 10;
            LinearLayout ic = ui.card();
            ic.addView(ui.text("Поправки форсунок, мм³/такт", 15f, Ui.TEXT, true));
            TextView ih = ui.text(warm ? "Зелёная зона ±2 — норма на прогретом холостом (сервисная таблица Fiat, по fiatforum)."
                    : "Мотор не прогрет — оценивать поправки лучше на прогретом холостом; сейчас — только сравнение цилиндров.", 12f, Ui.TEXT2, false);
            ih.setPadding(0, ui.dp(2), 0, ui.dp(10));
            ic.addView(ih);
            InjectorView iv = new InjectorView(this);
            iv.set(inj, warm);
            ic.addView(iv);
            c.addView(ic, ui.matchTop(0));
        }
    }

    /** 3.11 (владелец, Fiat Doblò 1.3 MJ 2019): сажевый фильтр, выжиг, наддув, EGR, рампа, подсос воздуха, обороты холостого. */
    private void dieselScreen() {
        LinearLayout c = page("Дизельный мотор", dieselOnce != null ? "Обновить" : null, () -> { dieselOnce = null; refresh(); });
        final int s = screen;
        if (adapterBlocks(c)) return;
        if (kline()) {
            c.addView(klineCard("Проверка дизеля"));
            return;
        }
        TextView what = ui.text("Сажевый фильтр (DPF) — фильтр в выхлопной трубе дизеля: ловит сажу и время от времени сам её выжигает "
                + "(«выжиг», «регенерация»). Здесь — насколько он забит и как часто выжигается, а также турбина (наддув), клапан EGR "
                + "(возврат части выхлопа во впуск) и давление топлива в рампе. Проверки с замерами (холодный запуск, холостой, "
                + "2500 об/мин, разгон) — в разделе «🧪 Тесты».", 13f, Ui.TEXT, false);
        what.setPadding(ui.dp(4), 0, 0, ui.dp(8));
        c.addView(what);
        TextView intro = ui.text("Общие показатели дизеля по стандарту OBD — их отдаёт блок двигателя любой марки, если поддерживает (машины Евро-6 — чаще всего). "
                + "У Fiat, Alfa Romeo и Lancia — ещё заводские показатели блока двигателя Marelli (засорённость фильтра, выжиги, пробег в блоке, поправки форсунок, ресурс масла). "
                + "Чего машина не отдаёт, того здесь нет. Двигатель лучше прогреть (вентилятор хоть раз включился).", 12.5f, Ui.TEXT2, false);
        intro.setPadding(ui.dp(4), 0, 0, ui.dp(10));
        c.addView(intro);
        c.addView(ui.button("🔥  Фильтр и регенерация — идёт ли выжиг, слежение", Ui.RED, false, () -> go(this::dpfScreen)), ui.matchTop(0));
        if (dieselOnce == null) {
            LinearLayout prog = progressCard(s, "Читаю показатели дизеля…");
            c.addView(prog);
            screenTask(s, c, prog, "Показатели дизеля не прочитаны", () -> {
                Map<String, ModelData.Value> r = DieselCheck.read(obd, DieselCheck.isFiat(carMake(), lastVin));
                ui(() -> {
                    dieselOnce = r;
                    dieselShort = r.isEmpty() ? "Машина не отдаёт показатели дизеля по стандарту" : "Прочитано показателей: " + r.size();
                    if (screen == s) refresh();
                });
            });
            return;
        }
        if (dieselOnce.isEmpty()) {
            c.addView(emptyCard("📭", "Машина не отдала показатели дизеля", "Блок двигателя не отвечает на стандартные запросы сажевого фильтра, наддува и EGR "
                    + "(бывает у машин до Евро-6 и у некоторых марок). Ошибки, пробег и живые данные — в своих разделах.", null, null));
        } else {
            c.addView(ui.label("Итог"));
            LinearLayout sum = ui.card();
            dieselFindings(sum, DieselCheck.analyze(dieselOnce, dieselKm()));
            if (sum.getChildCount() == 0) sum.addView(ui.text("Выводов по одному чтению нет — смотрите показатели ниже.", 13f, Ui.TEXT2, false));
            c.addView(sum);
            // 3.16: главное — плитками, поправки форсунок — полосами по цилиндрам; полный список — ниже
            dieselTiles(c, dieselOnce);
            LinearLayout std = ui.card(), fiat = ui.card();
            for (ModelData.Value v : dieselOnce.values()) (DieselCheck.isFiatValue(v) ? fiat : std).addView(ui.kv(v.sig.name, v.text, Ui.TEXT));
            if (fiat.getChildCount() > 0) {
                c.addView(ui.label("Fiat: заводские показатели блока двигателя"));
                c.addView(fiat);
            }
            if (std.getChildCount() > 0) {
                c.addView(ui.label("Показатели по стандарту OBD"));
                c.addView(std);
            }
        }
        c.addView(ui.button("🧪  Замеры дизеля (холостой, 2500, разгон) — в «Тестах»", Ui.PRIMARY, false, () -> go(this::dieselPhasesScreen)), ui.matchTop(12));
        c.addView(ui.button("💉  Проверка форсунок — по цилиндрам, рампа, сравнение запусков", Ui.PINK, false, () -> go(this::injectorScreen)), ui.matchTop(8));
        TextView src0 = ui.text("Определения показателей — OBDb: SAEJ1979 и FIAT-Panda (github.com/OBDb, CC BY-SA 4.0). Оценки ⚠/✓ — только там, где есть источник (он назван); остальное — цифры машины и код ошибки, который ставит сам блок.", 11f, Ui.TEXT2, false);
        src0.setPadding(ui.dp(4), ui.dp(12), 0, 0);
        c.addView(src0);
    }

    /** 3.13.1 (владелец: «тесты — отдельно, а не в дизеле»): замеры дизеля на холостом / 2500 об/мин / в движении — бывшая часть экрана «Дизель». */
    /** 3.14 (владелец: «не понимаю, когда начался, закончился, когда нажимать следующий»; «просто текст — сделай современно»). */
    private int dieselSel = -1;
    private volatile boolean dieselBusy = false;

    private void dieselPhasesScreen() {
        LinearLayout c = page("Замеры дизеля", null, null);
        final int s = screen;
        if (adapterBlocks(c)) return;
        if (kline()) {
            c.addView(klineCard("Замеры дизеля"));
            return;
        }
        final String[][] ph = {
                {DieselCheck.IDLE, "Холостой", "20", "Мотор прогрет, нейтраль, машина стоит. Ничего не нажимайте."},
                {DieselCheck.HIGH, "2500 об/мин", "15", "На нейтрали держите педалью около 2500 об/мин."},
                {DieselCheck.DRIVE, "В движении", "60", "2–3 разгона на 2-й или 3-й передаче. Телефон — на держателе, на экран за рулём не смотрите."}};
        boolean[] done = new boolean[ph.length];
        String[] names = new String[ph.length];
        for (int i = 0; i < ph.length; i++) {
            done[i] = dieselPhases.containsKey(ph[i][0]);
            names[i] = ph[i][1];
        }
        if (dieselSel < 0 || dieselSel >= ph.length) {
            dieselSel = 0;
            for (int i = 0; i < ph.length; i++) if (!done[i]) { dieselSel = i; break; }
        }
        final int sel = dieselSel;
        TextView intro = ui.text("Давление во впуске, расход воздуха, турбина и топливо — на холостом, на 2500 об/мин и в разгоне. "
                + "Приложение само ждёт нужных оборотов.", 12.5f, Ui.TEXT2, false);
        intro.setPadding(ui.dp(4), 0, 0, ui.dp(10));
        c.addView(intro);
        c.addView(ui.stepper(names, sel, done, k -> {
            if (dieselBusy) {
                toast("Идёт замер — дождитесь его конца.");
                return;
            }
            dieselSel = k;
            refresh();
        }));
        LinearLayout step = ui.card();
        step.addView(ui.text("Этап " + (sel + 1) + " из " + ph.length + " · " + ph[sel][1] + " · " + ph[sel][2] + " с", 16f, Ui.TEXT, true));
        TextView ins = ui.text(ph[sel][3], 13.5f, Ui.TEXT2, false);
        ins.setPadding(0, ui.dp(4), 0, ui.dp(10));
        step.addView(ins);
        TextView status = ui.text(dieselBusy ? "Идёт замер…" : dieselStatus.isEmpty() ? "Нажмите «Начать этап»." : dieselStatus, 14f, Ui.PRIMARY, true);
        step.addView(status);
        MeterView prog = new MeterView(this);
        step.addView(prog, ui.matchTop(8));
        final TextView[] btn = new TextView[1];
        btn[0] = ui.button(dieselBusy ? "Идёт замер…" : done[sel] ? "↻  Повторить этап" : "▶  Начать этап", Ui.GREEN, true, () -> {
            if (dieselBusy) {
                toast("Идёт замер — дождитесь его конца.");
                return;
            }
            dieselBusy = true;
            btn[0].setText("Идёт замер…");
            status.setText("Этап «" + ph[sel][1] + "» начат — жду нужных оборотов…");
            prog.set(0, Ui.PRIMARY);
            runDieselPhase(s, ph, sel, status, prog);
        });
        step.addView(btn[0], ui.matchTop(12));
        c.addView(step, ui.matchTop(10));
        dRpm = ui.metric("ОБОРОТЫ", "об/мин", Ui.CYAN, true);
        dMap = ui.metric("ДАВЛЕНИЕ ВО ВПУСКЕ", "кПа", Ui.PURPLE, false);
        c.addView(ui.pair(dRpm.view, dMap.view), ui.matchTop(10));
        dMaf = ui.metric("РАСХОД ВОЗДУХА", "г/с", Ui.GREEN, false);
        dVgt = ui.metric("ТУРБИНА: ФАКТ", "%", Ui.ORANGE, false);
        c.addView(ui.pair(dMaf.view, dVgt.view));
        dRail = ui.metric("ДАВЛЕНИЕ В РАМПЕ", "бар", Ui.PINK, false);
        dDpf = ui.metric("САЖЕВЫЙ ФИЛЬТР", "мбар", Ui.YELLOW, false);
        c.addView(ui.pair(dRail.view, dDpf.view));
        for (int i = 0; i < ph.length; i++) {
            List<DieselCheck.Finding> fs = dieselPhases.get(ph[i][0]);
            if (fs == null) continue;
            c.addView(ui.label("✓ " + ph[i][1]));
            LinearLayout rc = ui.card();
            dieselFindings(rc, fs);
            c.addView(rc);
        }
        DieselCheck.Finding cmp = DieselCheck.dpfCompare(dieselDp.getOrDefault(DieselCheck.IDLE, Double.NaN), dieselDp.getOrDefault(DieselCheck.HIGH, Double.NaN));
        if (cmp != null) {
            c.addView(ui.label("Сажевый фильтр"));
            LinearLayout rc = ui.card();
            dieselFindings(rc, java.util.Collections.singletonList(cmp));
            c.addView(rc);
        }
        TextView src = ui.text("Определения показателей — OBDb: SAEJ1979 и FIAT-Panda (github.com/OBDb, CC BY-SA 4.0). Оценки ⚠/✓ — только там, "
                + "где есть источник (он назван); остальное — цифры машины и код ошибки, который ставит сам блок.", 11.5f, Ui.TEXT2, false);
        src.setPadding(ui.dp(4), ui.dp(12), 0, 0);
        c.addView(src);
    }

    private Ui.Metric dRpm, dMap, dMaf, dVgt, dRail, dDpf;

    /** Замер одного этапа в фоне: ждёт нужных оборотов, потом secs секунд пишет замеры, обновляя панель. */
    private void runDieselPhase(int s, String[][] ph, int sel, TextView status, MeterView prog) {
        final String phase = ph[sel][0], name = ph[sel][1];
        final int secs = Integer.parseInt(ph[sel][2]);
        final String next = sel + 1 < ph.length ? ph[sel + 1][1] : "";
        liveRunning = false;
        worker.submit(() -> {
            DieselCheck.Session ses = null;
            String msg = "";
            List<DieselCheck.Sample> got = new ArrayList<>();
            try {
                ses = new DieselCheck.Session(obd);
                long waitEnd = System.currentTimeMillis() + 90000;   // ждать нужных оборотов — до 1,5 минуты
                long end = 0;
                int noRpm = 0;
                boolean silent = false;
                while (screen == s && System.currentTimeMillis() < waitEnd) {
                    DieselCheck.Sample quick = ses.sample(false);
                    noRpm = Double.isNaN(quick.rpm) ? noRpm + 1 : 0;
                    if (noRpm >= 15) {
                        silent = true;
                        AppLog.log("Дизель, этап " + phase + ": машина не отдаёт обороты — этап остановлен");
                        break;
                    }
                    final double rpm = quick.rpm;
                    boolean fit = DieselCheck.fits(phase, quick);
                    if (fit && end == 0) end = System.currentTimeMillis() + secs * 1000L;
                    if (end > 0 && System.currentTimeMillis() > end) break;
                    final String rpmTxt = num(rpm, "%.0f");
                    if (fit) {
                        DieselCheck.Sample x = ses.sample(true);
                        got.add(x);
                        long left = Math.max(0, (end - System.currentTimeMillis()) / 1000);
                        final double frac = 1 - left / (double) secs;
                        final String st = String.format(Locale.ROOT, "Замер идёт · осталось %d с · замеров %d", left, got.size());
                        onScreen(s, () -> {
                            status.setText(st);
                            prog.set(frac, Ui.GREEN);
                            dieselShow(x);
                        });
                    } else {
                        String need = DieselCheck.IDLE.equals(phase) ? "холостой 500–1000 об/мин, машина стоит"
                                : DieselCheck.HIGH.equals(phase) ? "держите 2200–2800 об/мин на нейтрали" : "заведите двигатель";
                        final String st = "Жду: " + need + " · сейчас " + rpmTxt + " об/мин";
                        onScreen(s, () -> {
                            status.setText(st);
                            if (dRpm != null) {
                                dRpm.set(rpmTxt, null);
                                if (!Double.isNaN(rpm)) dRpm.spark.add(rpm);
                            }
                        });
                        Thread.sleep(300);
                    }
                }
                msg = silent ? "Этап «" + name + "» не сделан: машина не отдаёт обороты. Пришлите журнал."
                        : got.isEmpty() ? "Этап «" + name + "» не сделан: нужных оборотов не было 1,5 минуты. Нажмите ещё раз."
                        : "✓ Этап «" + name + "» готов: замеров " + got.size() + ". Результат — ниже."
                                + (next.isEmpty() ? " Все этапы пройдены." : " Следующий — «" + next + "».");
            } catch (IOException e) {
                AppLog.logError("дизель: замеры", e);
                connected = false;
                msg = "Связь с адаптером потеряна — этап не закончен.";
            } catch (InterruptedException ignored) {
            } finally {
                if (ses != null) ses.close();
            }
            List<DieselCheck.Finding> fs = DieselCheck.analyzePhase(phase, got);
            double dp = 0;
            int n = 0;
            for (DieselCheck.Sample x : got) if (!Double.isNaN(x.dpfDp)) { dp += x.dpfDp; n++; }
            final double dpAvg = n == 0 ? Double.NaN : dp / n;
            final boolean any = !got.isEmpty();
            final String m = msg;
            AppLog.log("Дизель, этап " + phase + ": замеров " + got.size() + ", выводов " + fs.size());
            ui(() -> {
                dieselBusy = false;
                dieselStatus = m;
                if (any) {
                    dieselPhases.put(phase, fs);
                    if (!next.isEmpty()) dieselSel = sel + 1;
                }
                if (!Double.isNaN(dpAvg)) dieselDp.put(phase, dpAvg);
                if (screen == s) refresh();
            });
        });
    }

    private void dieselShow(DieselCheck.Sample x) {
        if (dRpm == null) return;
        dRpm.set(num(x.rpm, "%.0f"), Double.isNaN(x.speed) ? "" : num(x.speed, "%.0f") + " км/ч");
        if (!Double.isNaN(x.rpm)) dRpm.spark.add(x.rpm);
        double map = !Double.isNaN(x.map) ? x.map : x.fiatBoost;
        dMap.set(num(map, "%.0f"), Double.isNaN(map) ? "" : String.format(Locale.ROOT, "наддув %+.2f бар", (map - 101.3) / 100));
        dMaf.set(num(x.maf, "%.1f"), Double.isNaN(x.iat) ? "" : "воздух " + num(x.iat, "%.0f") + " °C");
        dVgt.set(num(x.vgtAct, "%.1f"), Double.isNaN(x.vgtCmd) ? "" : "задано " + num(x.vgtCmd, "%.1f") + " %");
        dRail.set(num(x.railAct / 100, "%.0f"), Double.isNaN(x.railCmd) ? "" : "задано " + num(x.railCmd / 100, "%.0f"));
        dDpf.set(num(x.dpfDp * 10, "%.0f"), Double.isNaN(x.soot) ? "перепад давления" : "засорён " + num(x.soot, "%.0f") + " %");
    }

    // ============================== 3.18.0: проверка форсунок ==============================

    private volatile boolean injBusy = false;
    private int injSel = -1;
    private String injStatus = "";
    private long injRunT = 0;                                   // начало проверки — ключ записи в истории
    private InjectorCheck.Idle injIdle;
    private List<InjectorCheck.Sample> injSnapL, injOffL;
    private List<InjectorCheck.Snap> injSnaps;
    private InjectorCheck.Decay injDecay;
    private List<ServiceGuide.Test> injMode06;
    private volatile List<InjectorCheck.ColdRun> injCold;       // сравнение холодных запусков (грузится в фоне)
    private Ui.Metric iRpm, iRail;
    private InjectorView iInj;

    private String injKey() {
        return DpfHistory.key(car(), demoMode);
    }

    /**
     * 3.18.0 (владелец: «какие ещё способы проверить форсунки через приложение? … делай тест»): три этапа на прогретом моторе —
     * холостой, резкий газ, выключение — и сравнение холодных запусков и прошлых проверок. Логика и источники — InjectorCheck.
     */
    private void injectorScreen() {
        LinearLayout c = page("Проверка форсунок", null, null);
        final int s = screen;
        if (adapterBlocks(c)) return;
        if (kline()) {
            c.addView(klineCard("Проверка форсунок"));
            return;
        }
        final String[][] ph = {
                {InjectorCheck.IDLE, "Холостой", "1 мин", "Мотор прогрет (лучше сразу после поездки), нейтраль, машина стоит. Свет, печку и кондиционер выключите. "
                        + "Ничего не нажимайте."},
                {InjectorCheck.SNAP, "Резкий газ", "до 45 с", "На нейтрали, машина стоит: 3 раза резко нажмите газ в пол и сразу отпустите, между нажатиями — "
                        + "5 секунд. Приложение само найдёт нажатия."},
                {InjectorCheck.OFF, "Выключение", "до 1,5 мин", "Мотор на холостом. Нажмите «Начать этап», потом выключите зажигание ключом и 20 секунд "
                        + "ничего не трогайте: приложение пишет, как падает давление в рампе, пока блок ещё отвечает."}};
        boolean[] done = {injIdle != null, injSnaps != null, injDecay != null};
        String[] names = {ph[0][1], ph[1][1], ph[2][1]};
        if (injSel < 0 || injSel >= ph.length) {
            injSel = 0;
            for (int i = 0; i < ph.length; i++) if (!done[i]) { injSel = i; break; }
        }
        final int sel = injSel;
        TextView intro = ui.text("Поправки форсунок по цилиндрам, давление в рампе при резком газе и после выключения. Только чтение — в блок "
                + "ничего не пишется. Своих норм нет: оценка поправок — по норме с источником, остальное — сравнение с прошлыми проверками этой машины.",
                12.5f, Ui.TEXT2, false);
        intro.setPadding(ui.dp(4), 0, 0, ui.dp(10));
        c.addView(intro);
        c.addView(ui.stepper(names, sel, done, k -> {
            if (injBusy) {
                toast("Идёт замер — дождитесь его конца.");
                return;
            }
            injSel = k;
            refresh();
        }));
        LinearLayout step = ui.card();
        step.addView(ui.text("Этап " + (sel + 1) + " из " + ph.length + " · " + ph[sel][1] + " · " + ph[sel][2], 16f, Ui.TEXT, true));
        TextView ins = ui.text(ph[sel][3], 13.5f, Ui.TEXT2, false);
        ins.setPadding(0, ui.dp(4), 0, ui.dp(10));
        step.addView(ins);
        TextView status = ui.text(injBusy ? "Идёт замер…" : injStatus.isEmpty() ? "Нажмите «Начать этап»." : injStatus, 14f, Ui.PRIMARY, true);
        step.addView(status);
        MeterView prog = new MeterView(this);
        step.addView(prog, ui.matchTop(8));
        final TextView[] btn = new TextView[1];
        btn[0] = ui.button(injBusy ? "Идёт замер…" : done[sel] ? "↻  Повторить этап" : "▶  Начать этап", Ui.GREEN, true, () -> {
            if (injBusy) {
                toast("Идёт замер — дождитесь его конца.");
                return;
            }
            injBusy = true;
            btn[0].setText("Идёт замер…");
            status.setText("Этап «" + ph[sel][1] + "» начат…");
            prog.set(0, Ui.PRIMARY);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            runInjStage(s, ph[sel][0], ph[sel][1], status, prog);
        });
        step.addView(btn[0], ui.matchTop(12));
        c.addView(step, ui.matchTop(10));

        iRpm = ui.metric("ОБОРОТЫ", "об/мин", Ui.CYAN, true);
        iRail = ui.metric("ДАВЛЕНИЕ В РАМПЕ", "бар", Ui.PURPLE, true);
        c.addView(ui.pair(iRpm.view, iRail.view), ui.matchTop(10));
        LinearLayout live = ui.card();
        live.addView(ui.text("Поправки форсунок сейчас, мм³/такт", 15f, Ui.TEXT, true));
        iInj = new InjectorView(this);
        live.addView(iInj, ui.matchTop(8));
        c.addView(live);
        iRpm.set("—", "");
        iRail.set("—", "");

        // ---- итоги этапов ----
        if (injIdle != null) injIdleCard(c);
        if (injSnaps != null) injSnapCard(c);
        if (injDecay != null) injOffCard(c);
        if (injMode06 != null) injMode06Card(c);

        // ---- прошлые проверки ----
        List<org.json.JSONObject> past = InjectorCheck.checks(this, injKey());
        if (!past.isEmpty()) {
            c.addView(ui.label("Проверки этой машины"));
            LinearLayout pc = ui.card();
            for (int i = past.size() - 1; i >= 0 && i >= past.size() - 10; i--) pc.addView(injPastRow(past.get(i)));
            TextView pn = ui.text("Поправки — средние на холостом, ц1…; «газ» — наибольший недобор давления в рампе против команды; «выкл.» — давление "
                    + "в момент выключения → через 2 с.", 11.5f, Ui.TEXT2, false);
            pn.setPadding(0, ui.dp(8), 0, 0);
            pc.addView(pn);
            c.addView(pc);
        }

        // ---- холодные запуски ----
        injColdCard(c, s);

        // ---- без приложения ----
        c.addView(ui.label("Точнее — без приложения"));
        LinearLayout hand = ui.card();
        hand.addView(ui.steps(
                "Свечи накала — мультиметром, не выкручивая: сопротивление всех четырёх, сравнить между собой.",
                "Переставить свечи накала местами (например, 1 ↔ 4) и сделать «Холодный запуск»: картина поправок ушла за свечой — дело в свече; "
                        + "осталась на месте — форсунка или компрессия. Запуски сравниваются сами: блок «Холодные запуски — сравнение» здесь и на экране "
                        + "«Холодный запуск».",
                "Обратный слив: на обратку каждой форсунки — трубка с ёмкостью, несколько минут на холостом. Форсунка, которая сливает заметно "
                        + "больше остальных, течёт внутри.",
                "Компрессия по цилиндрам — манометром через отверстия свечей накала."));
        c.addView(hand);
        TextView src = ui.text("Норма поправок от −2 до +2 мм³/такт на прогретом (90 °C и выше) холостом — сервисная таблица Fiat (по fiatforum), так же на "
                + "форуме MultiECUScan. Для рампы, резкого газа и выключения норм в источниках нет — только цифры и сравнение с прошлыми проверками. "
                + "Показатели — OBDb: FIAT-Panda, Alfa-Romeo-MiTo, FIAT-500, SAEJ1979 (github.com/OBDb, CC BY-SA 4.0); количество впрыска и расход — "
                + "пробные, единицы в OBDb не подтверждены.", 11.5f, Ui.TEXT2, false);
        src.setPadding(ui.dp(4), ui.dp(12), 0, 0);
        c.addView(src);
    }

    private View injPastRow(org.json.JSONObject o) {
        StringBuilder sb = new StringBuilder(new SimpleDateFormat("dd.MM HH:mm", Locale.ROOT).format(new Date(o.optLong("t"))));
        double cool = o.optDouble("cool", Double.NaN);
        if (!Double.isNaN(cool)) sb.append(" · ОЖ ").append(num(cool, "%.0f°"));
        org.json.JSONArray inj = o.optJSONArray("inj");
        if (inj != null) {
            sb.append(" · ц:");
            for (int i = 0; i < inj.length(); i++) sb.append(' ').append(inj.isNull(i) ? "—" : num(inj.optDouble(i), "%+.2f"));
        }
        double sh = o.optDouble("snapShort", Double.NaN);
        if (!Double.isNaN(sh)) sb.append(" · газ ").append(num(-sh, "%+.0f %%"));
        double p0 = o.optDouble("offP0", Double.NaN), p2 = o.optDouble("offP2", Double.NaN);
        if (!Double.isNaN(p0)) sb.append(" · выкл. ").append(num(p0, "%.0f")).append(" → ").append(num(p2, "%.0f")).append(" бар");
        TextView t = ui.text(sb.toString(), 12.5f, Ui.TEXT, false);
        t.setPadding(0, ui.dp(3), 0, ui.dp(3));
        return t;
    }

    private void injIdleCard(LinearLayout c) {
        InjectorCheck.Idle r = injIdle;
        c.addView(ui.label("✓ Холостой"));
        LinearLayout k = ui.card();
        LinearLayout row = ui.hbox();
        row.addView(statCell(num(r.rpm, "%.0f"), "об/мин (±" + num(r.rpmSd, "%.0f") + ")", Ui.CYAN), Ui.weight(1));
        row.addView(statCell(num(r.cool, "%.0f °C"), "охлаждающая", Ui.ORANGE), Ui.weight(1));
        row.addView(statCell(num(r.railCmd, "%.0f"), "рампа, бар (" + num(r.railDev, "%+.1f %%") + ")", Ui.PURPLE), Ui.weight(1));
        k.addView(row);
        boolean warm = !Double.isNaN(r.cool) && r.cool >= ColdStart.WARM_C;
        if (r.cyl > 0) {
            InjectorView iv = new InjectorView(this);
            iv.set(Arrays.copyOf(r.inj, 4), warm);
            k.addView(iv, ui.matchTop(12));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < r.cyl; i++) {
                sb.append(String.format(Locale.ROOT, "Цил. %d: %s (от %s до %s)", i + 1, num(r.inj[i], "%+.2f"), num(r.injMin[i], "%+.2f"), num(r.injMax[i], "%+.2f")));
                if (i + 1 < r.cyl) sb.append('\n');
            }
            TextView t = ui.text(sb.toString(), 12.5f, Ui.TEXT2, false);
            t.setPadding(0, ui.dp(6), 0, 0);
            k.addView(t);
        } else {
            k.addView(ui.text("Поправки форсунок по цилиндрам эта машина не отдала (они есть у Fiat и у моделей из базы, где они описаны).", 12.5f, Ui.TEXT2, false));
        }
        addKv(k, "Регулятор ТНВД (M-Prop)", r.mprop, "%.1f", " %");
        addKv(k, "Основной впрыск (пробный показатель)", r.mainQ, "%.2f", "");
        addKv(k, "Предварительный впрыск (пробный)", r.pilotQ, "%.2f", "");
        addKv(k, "Время впрыска (пробный)", r.injTime, "%.3f", " мс");
        addKv(k, "Расход топлива (пробный)", r.flow, "%.2f", "");
        List<DieselCheck.Finding> fs = new ArrayList<>();
        if (r.cyl > 0) {
            int worst = -1;
            for (int i = 0; i < r.cyl; i++) if (!Double.isNaN(r.inj[i]) && (worst < 0 || Math.abs(r.inj[i]) > Math.abs(r.inj[worst]))) worst = i;
            if (warm && worst >= 0) {
                boolean bad = Math.abs(r.inj[worst]) > InjectorView.NORM;
                fs.add(new DieselCheck.Finding(bad ? DieselCheck.WARN : DieselCheck.OK, String.format(Locale.ROOT,
                        "Наибольшая поправка — цилиндр %d: %+.2f мм³/такт. Норма от −2 до +2 на прогретом холостом (сервисная таблица Fiat, по fiatforum).%s",
                        worst + 1, r.inj[worst], bad ? " За пределами нормы — форсунку этого цилиндра проверить." : " Все в норме.")));
            } else if (worst >= 0) {
                fs.add(new DieselCheck.Finding(DieselCheck.INFO, "Охлаждающая ниже 90 °C — норму ±2 не применяю (она для прогретого мотора), только "
                        + "сравнение цилиндров и проверок. Для оценки — повторите сразу после поездки."));
            }
        }
        if (!fs.isEmpty()) {
            LinearLayout fc = ui.vbox();
            dieselFindings(fc, fs);
            k.addView(fc, ui.matchTop(8));
        }
        c.addView(k);
    }

    private void injSnapCard(LinearLayout c) {
        c.addView(ui.label("✓ Резкий газ"));
        LinearLayout k = ui.card();
        List<InjectorCheck.Snap> l = injSnaps;
        if (l.isEmpty()) {
            k.addView(ui.text("Нажатий газа в записи не нашлось (обороты не поднимались на 500 выше холостых и не возвращались). Повторите этап.", 13f, Ui.TEXT2, false));
            c.addView(k);
            return;
        }
        double sh = Double.NaN, pk = Double.NaN, rise = 0;
        for (InjectorCheck.Snap x : l) {
            if (!Double.isNaN(x.shortPct) && (Double.isNaN(sh) || x.shortPct > sh)) sh = x.shortPct;
            if (!Double.isNaN(x.peakRpm) && (Double.isNaN(pk) || x.peakRpm > pk)) pk = x.peakRpm;
            rise += x.riseSec;
        }
        LinearLayout row = ui.hbox();
        row.addView(statCell(String.valueOf(l.size()), "нажатий", Ui.TEXT), Ui.weight(1));
        row.addView(statCell(num(pk, "%.0f"), "пик, об/мин", Ui.CYAN), Ui.weight(1));
        row.addView(statCell(num(sh, "%.0f %%"), "недобор рампы", Ui.PURPLE), Ui.weight(1));
        k.addView(row);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            InjectorCheck.Snap x = l.get(i);
            sb.append(String.format(Locale.ROOT, "%d: до %s об/мин за %.1f с · рампа: команда до %s, факт до %s бар · наибольший недобор %s",
                    i + 1, num(x.peakRpm, "%.0f"), x.riseSec, num(x.cmdMax, "%.0f"), num(x.railMax, "%.0f"), num(x.shortPct, "%.0f %%")));
            if (i + 1 < l.size()) sb.append('\n');
        }
        TextView t = ui.text(sb.toString(), 12.5f, Ui.TEXT2, false);
        t.setPadding(0, ui.dp(8), 0, 0);
        k.addView(t);
        TextView ex = ui.text("Если факт каждый раз заметно отстаёт от команды — давление где-то уходит: насос или утечки через форсунки (по всем вместе, "
                + "не по цилиндрам). Нормы в источниках нет — сравните с прошлыми проверками.", 11.5f, Ui.TEXT2, false);
        ex.setPadding(0, ui.dp(8), 0, 0);
        k.addView(ex);
        c.addView(k);
        List<InjectorCheck.Sample> sl = injSnapL;
        if (sl != null && sl.size() >= 2) {
            int n = sl.size();
            double[] cmd = new double[n], act = new double[n], rpm = new double[n];
            for (int i = 0; i < n; i++) {
                cmd[i] = sl.get(i).railCmd;
                act[i] = sl.get(i).rail;
                rpm[i] = sl.get(i).rpm;
            }
            double sec = (sl.get(n - 1).ms - sl.get(0).ms) / 1000.0;
            double[][] rail = {cmd, act};
            c.addView(chartCard("Рампа: команда и факт, бар", new LineChart(this, rail, new int[]{Ui.TEXT2, Ui.PURPLE}, new String[]{"команда", "факт"})
                    .span(sec).format("%.0f"), rail, "● серый — команда блока · ● фиолетовый — фактическое давление", "%.0f"));
            c.addView(chartCard("Обороты, об/мин", new LineChart(this, rpm, Ui.CYAN).span(sec).format("%.0f"), new double[][]{rpm}, null, "%.0f"));
        }
    }

    private void injOffCard(LinearLayout c) {
        c.addView(ui.label("✓ Выключение"));
        LinearLayout k = ui.card();
        InjectorCheck.Decay d = injDecay;
        if (!d.stopped) {
            k.addView(ui.text("Остановки мотора в записи нет — повторите этап: нажмите «Начать», потом выключите зажигание.", 13f, Ui.TEXT2, false));
            c.addView(k);
            return;
        }
        if (Double.isNaN(d.p0) || Double.isNaN(d.answeredSec) || d.answeredSec < 0.5) {
            k.addView(ui.text("После выключения блок не отдал давление в рампе — у этой машины так не измерить.", 13f, Ui.TEXT2, false));
            c.addView(k);
            return;
        }
        LinearLayout row = ui.hbox();
        row.addView(statCell(num(d.p0, "%.0f"), "при выкл., бар", Ui.PURPLE), Ui.weight(1));
        row.addView(statCell(num(d.p2, "%.0f"), "через 2 с", Ui.PURPLE), Ui.weight(1));
        row.addView(statCell(num(d.p5, "%.0f"), "через 5 с", Ui.PURPLE), Ui.weight(1));
        row.addView(statCell(Double.isNaN(d.halfSec) ? "—" : num(d.halfSec, "%.1f с"), "упало вдвое", Ui.ORANGE), Ui.weight(1));
        k.addView(row);
        TextView ex = ui.text(String.format(Locale.ROOT, "Блок отвечал %.0f с после выключения. Давление уходит через утечки форсунок (обратку), насос и клапаны — "
                + "по всем вместе. Нормы в источниках нет; если в следующих проверках падает быстрее — утечка растёт.", d.answeredSec), 11.5f, Ui.TEXT2, false);
        ex.setPadding(0, ui.dp(8), 0, 0);
        k.addView(ex);
        c.addView(k);
        List<InjectorCheck.Sample> ol = injOffL;
        if (ol != null) {
            List<Double> v = new ArrayList<>();
            long from = d.t0 - 3000, to = 0;
            for (InjectorCheck.Sample x : ol) if (x.ms >= from && !Double.isNaN(x.rail)) { v.add(x.rail); to = x.ms; }
            if (v.size() >= 2) {
                double[] a = new double[v.size()];
                for (int i = 0; i < a.length; i++) a[i] = v.get(i);
                c.addView(chartCard("Давление в рампе после выключения, бар", new LineChart(this, a, Ui.PURPLE).span((to - Math.max(from, ol.get(0).ms)) / 1000.0)
                        .format("%.0f"), new double[][]{a}, null, "%.0f"));
            }
        }
    }

    private void injMode06Card(LinearLayout c) {
        c.addView(ui.label("Самопроверки блока (режим 06)"));
        LinearLayout k = ui.card();
        List<ServiceGuide.Test> l = injMode06;
        if (l.isEmpty()) {
            k.addView(ui.text("Блок двигателя самопроверок по стандарту (режим 06) не отдаёт.", 13f, Ui.TEXT2, false));
        } else {
            int fail = 0;
            for (ServiceGuide.Test t : l) if (!t.pass) fail++;
            k.addView(ui.text("Самопроверок: " + l.size() + (fail > 0 ? ", не пройдено: " + fail : ", все пройдены") + ".", 13.5f, fail > 0 ? Ui.ORANGE : Ui.TEXT, true));
            for (ServiceGuide.Test t : l) {
                if (t.mid < 0xA2 || t.mid > 0xAD) continue;   // пропуски по цилиндрам (SAE J1979: MID A2 — цилиндр 1 …)
                k.addView(ui.kv("Цилиндр " + (t.mid - 0xA1) + ", тест " + String.format(Locale.ROOT, "%02X", t.tid), t.detail, t.pass ? Ui.TEXT : Ui.ORANGE));
            }
            TextView m = ui.text("Все самопроверки — на экране «Самопроверки блока» в «Тестах».", 11.5f, Ui.TEXT2, false);
            m.setPadding(0, ui.dp(6), 0, 0);
            k.addView(m);
        }
        c.addView(k);
    }

    /** Сравнение холодных запусков (история на телефоне; запуски до 3.18.0 — из журнала телефона, один раз). */
    private void injColdCard(LinearLayout c, int s) {
        List<InjectorCheck.ColdRun> runs = injCold;
        if (runs == null) {
            final String key = injKey();
            final boolean fiat = DieselCheck.isFiat(carMake(), lastVin) && !demoMode;
            new Thread(() -> {
                if (fiat && !InjectorCheck.coldImported(this, key)) {
                    List<InjectorCheck.ColdRun> got = InjectorCheck.fromLog(AppLog.read(Integer.MAX_VALUE), System.currentTimeMillis());
                    AppLog.log("Сравнение холодных запусков: из журнала телефона — " + got.size());
                    InjectorCheck.addColdRuns(this, key, got);
                    InjectorCheck.markColdImported(this, key);
                }
                injCold = InjectorCheck.coldRuns(this, key);
                if (!injCold.isEmpty()) onScreen(s, this::refresh);
            }).start();
            return;
        }
        if (runs.isEmpty()) return;
        c.addView(ui.label("Холодные запуски — сравнение"));
        LinearLayout k = ui.card();
        SimpleDateFormat df = new SimpleDateFormat("dd.MM HH:mm", Locale.ROOT);
        int n = runs.size();
        if (n >= 2) {
            double[][] d = new double[4][n];
            String[] xl = new String[n];
            for (int i = 0; i < n; i++) {
                for (int cyl = 0; cyl < 4; cyl++) d[cyl][i] = runs.get(i).first[cyl];
                xl[i] = new SimpleDateFormat("dd.MM", Locale.ROOT).format(new Date(runs.get(i).start));
            }
            int[] ic4 = {Ui.CYAN, Ui.PINK, Ui.YELLOW, Ui.GREEN};
            c.addView(chartCard("Поправки в первую минуту после пуска, мм³/такт", new LineChart(this, d, ic4, new String[]{"ц1", "ц2", "ц3", "ц4"})
                    .xLabels(xl).format("%+.1f"), d, "● голубой — цил. 1 · ● розовый — цил. 2 · ● жёлтый — цил. 3 · ● зелёный — цил. 4; по точке на запуск", "%+.1f"));
        }
        for (int i = n - 1; i >= 0 && i >= n - 12; i--) {
            InjectorCheck.ColdRun r = runs.get(i);
            StringBuilder sb = new StringBuilder(df.format(new Date(r.start)));
            sb.append(" · ОЖ ").append(num(r.cool0, "%.0f")).append("→").append(num(r.coolEnd, "%.0f°"));
            sb.append(" · 1-я мин:");
            for (double v : r.first) sb.append(' ').append(num(v, "%+.1f"));
            boolean anyLast = false;
            for (double v : r.last) anyLast |= !Double.isNaN(v);
            if (anyLast) {
                sb.append(" · конец:");
                for (double v : r.last) sb.append(' ').append(num(v, "%+.1f"));
            }
            TextView t = ui.text(sb.toString(), 12.5f, Ui.TEXT, false);
            t.setPadding(0, ui.dp(3), 0, ui.dp(3));
            k.addView(t);
        }
        TextView note = ui.text("Одна и та же картина из раза в раз — причина постоянная; растёт — износ. Для опыта с перестановкой свечей накала: "
                + "сделайте «Холодный запуск» до и после.", 11.5f, Ui.TEXT2, false);
        note.setPadding(0, ui.dp(8), 0, 0);
        k.addView(note);
        c.addView(k);
    }

    /** Запись в истории проверок: этап дописывается в проверку с началом runT. */
    private void injSave(String key, long runT, String stage) {
        try {
            org.json.JSONObject o = null;
            for (org.json.JSONObject x : InjectorCheck.checks(this, key)) if (x.optLong("t") == runT) o = x;
            if (o == null) o = new org.json.JSONObject().put("t", runT);
            if (InjectorCheck.IDLE.equals(stage) && injIdle != null) InjectorCheck.putIdle(o, injIdle);
            if (InjectorCheck.SNAP.equals(stage) && injSnaps != null) InjectorCheck.putSnaps(o, injSnaps);
            if (InjectorCheck.OFF.equals(stage) && injDecay != null && injDecay.stopped) InjectorCheck.putDecay(o, injDecay);
            InjectorCheck.saveCheck(this, key, o);
        } catch (org.json.JSONException e) {
            AppLog.log("Проверка форсунок: история не записалась: " + e);
        }
    }

    private void injShow(InjectorCheck.Sample x) {
        if (iRpm == null) return;
        iRpm.set(num(x.rpm, "%.0f"), Double.isNaN(x.cool) ? "" : "ОЖ " + num(x.cool, "%.0f °C"));
        if (!Double.isNaN(x.rpm) && iRpm.spark != null) iRpm.spark.add(x.rpm);
        iRail.set(num(x.rail, "%.0f"), Double.isNaN(x.railCmd) ? "" : "задано " + num(x.railCmd, "%.0f"));
        if (!Double.isNaN(x.rail) && iRail.spark != null) iRail.spark.add(x.rail);
        if (x.cylinders() > 0) iInj.set(Arrays.copyOf(x.inj, 4), !Double.isNaN(x.cool) && x.cool >= ColdStart.WARM_C);
    }

    /** Этап проверки в фоне. */
    private void runInjStage(int s, String stage, String name, TextView status, MeterView prog) {
        liveRunning = false;
        final boolean fiat = DieselCheck.isFiat(carMake(), lastVin);
        final String key = injKey();
        if (injRunT == 0) injRunT = System.currentTimeMillis();
        final long runT = injRunT;
        worker.submit(() -> {
            String msg;
            try {
                List<DpfMonitor.Source> src = InjectorCheck.sources(fiat, model());
                if (injMode06 == null && InjectorCheck.IDLE.equals(stage)) {
                    onScreen(s, () -> status.setText("Читаю самопроверки блока (режим 06)…"));
                    List<ServiceGuide.Test> m6 = ServiceGuide.mode06(obd);
                    AppLog.log("Проверка форсунок: самопроверок блока (режим 06) — " + m6.size());
                    for (ServiceGuide.Test t : m6) AppLog.log("  " + t.name + ": " + (t.pass ? "пройден" : "НЕ ПРОЙДЕН") + ", " + t.detail);
                    injMode06 = m6;
                }
                onScreen(s, () -> status.setText("Проверяю, какие показатели отдаёт машина…"));
                InjectorCheck.Sample full = InjectorCheck.read(obd, src, 0, null, true);
                AppLog.log("Проверка форсунок, этап «" + name + "»: машина отдаёт " + full.all.keySet() + "; роли " + full.roleId);
                if (Double.isNaN(full.rpm)) {
                    msg = "Машина не отдала обороты — этап не сделать. Заведите мотор и повторите; не выйдет — пришлите журнал.";
                } else if (InjectorCheck.IDLE.equals(stage)) {
                    // только показатели, занявшие роль: повтор (обороты и по стандарту, и у Fiat) не спрашиваем — иначе адаптер
                    // каждую секунду переключается между адресами
                    msg = injIdleLoop(s, src, new HashSet<>(full.roleId.values()), status, prog, key, runT);
                } else if (InjectorCheck.SNAP.equals(stage)) {
                    msg = injSnapLoop(s, src, InjectorCheck.fastIds(full), status, prog, key, runT);
                } else {
                    msg = injOffLoop(s, src, InjectorCheck.fastIds(full), full.rpm, status, prog, key, runT);
                }
            } catch (IOException e) {
                AppLog.logError("проверка форсунок", e);
                connected = false;
                msg = "Связь с адаптером потеряна — этап не закончен.";
            } catch (InterruptedException e) {
                msg = "Этап прерван.";
            } finally {
                ModelData.release(obd, "Проверка форсунок");
            }
            final String m = msg;
            AppLog.log("Проверка форсунок, этап «" + name + "»: " + m);
            ui(() -> {
                injBusy = false;
                injStatus = m;
                // 3.19.1 (владелец: «не понял последовательность»): этап прошёл — экран сам переходит к следующему, как «Замеры дизеля»
                if (m.startsWith("✓")) {
                    if (InjectorCheck.IDLE.equals(stage)) injSel = 1;
                    else if (InjectorCheck.SNAP.equals(stage)) injSel = 2;
                }
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (screen == s) refresh();
            });
        });
    }

    private String injIdleLoop(int s, List<DpfMonitor.Source> src, Set<String> ids, TextView status, MeterView prog, String key, long runT)
            throws IOException, InterruptedException {
        Set<String> only = new HashSet<>(ids);
        List<InjectorCheck.Sample> got = new ArrayList<>();
        long t0 = System.currentTimeMillis(), waitEnd = t0 + 90_000, end = 0;
        while (screen == s) {
            long tick = System.currentTimeMillis();
            if (end == 0 && tick > waitEnd) break;
            if (end > 0 && tick > end) break;
            InjectorCheck.Sample x = InjectorCheck.read(obd, src, tick - t0, only, true);
            boolean fit = InjectorCheck.idleFits(x);
            if (fit) {
                if (end == 0) end = tick + InjectorCheck.IDLE_SEC * 1000L;
                got.add(x);
                AppLog.log("Проверка форсунок, холостой: " + InjectorCheck.line(x));
            }
            final long e = end;
            final int n = got.size();
            onScreen(s, () -> {
                injShow(x);
                if (fit) {
                    long left = Math.max(0, (e - System.currentTimeMillis()) / 1000);
                    status.setText("Замер идёт · осталось " + left + " с · замеров " + n);
                    prog.set(1 - left / (double) InjectorCheck.IDLE_SEC, Ui.GREEN);
                } else {
                    status.setText("Жду холостой 500–1000 об/мин, машина стоит · сейчас " + num(x.rpm, "%.0f") + " об/мин");
                }
            });
            long sl = 1000 - (System.currentTimeMillis() - tick);
            if (sl > 0) Thread.sleep(sl);
        }
        if (screen != s) return "Этап остановлен: вы ушли с экрана.";
        if (got.size() < 10) return "Этап не сделан: холостых оборотов (500–1000) не было 1,5 минуты. Нажмите ещё раз.";
        injIdle = InjectorCheck.idle(got);
        injSave(key, runT, InjectorCheck.IDLE);
        return "✓ Холостой записан: замеров " + got.size() + ". Следующий — «Резкий газ».";
    }

    private String injSnapLoop(int s, List<DpfMonitor.Source> src, Set<String> ids, TextView status, MeterView prog, String key, long runT)
            throws IOException {
        List<InjectorCheck.Sample> got = new ArrayList<>();
        long t0 = System.currentTimeMillis(), end = t0 + InjectorCheck.SNAP_SEC * 1000L, doneAt = 0;
        double base = injIdle != null ? injIdle.rpm : Double.NaN;
        List<InjectorCheck.Snap> found = new ArrayList<>();
        while (screen == s && System.currentTimeMillis() < end) {
            long tick = System.currentTimeMillis();
            InjectorCheck.Sample x = InjectorCheck.read(obd, src, tick - t0, ids, true);
            got.add(x);
            AppLog.log("Проверка форсунок, газ: " + InjectorCheck.line(x));
            double b = Double.isNaN(base) ? InjectorCheck.base(got) : base;
            found = InjectorCheck.snaps(got, b);
            if (found.size() >= 3 && doneAt == 0) doneAt = tick + 1500;
            if (doneAt > 0 && tick > doneAt) break;
            final int n = found.size();
            final long left = Math.max(0, (end - tick) / 1000);
            onScreen(s, () -> {
                injShow(x);
                status.setText("Нажатий найдено: " + n + " из 3 · осталось " + left + " с");
                prog.set(Math.min(1, n / 3.0), Ui.GREEN);
            });
        }
        if (screen != s) return "Этап остановлен: вы ушли с экрана.";
        injSnapL = got;
        injSnaps = found;
        injSave(key, runT, InjectorCheck.SNAP);
        return found.isEmpty() ? "Нажатий газа не нашлось — повторите: 3 раза резко в пол и отпустить."
                : "✓ Резкий газ записан: нажатий " + found.size() + ". Следующий — «Выключение».";
    }

    private String injOffLoop(int s, List<DpfMonitor.Source> src, Set<String> ids, double rpmNow, TextView status, MeterView prog, String key, long runT)
            throws IOException {
        if (rpmNow < InjectorCheck.RUNNING_RPM) return "Мотор не заведён. Заведите, дайте поработать на холостом и нажмите «Начать этап» ещё раз.";
        List<InjectorCheck.Sample> got = new ArrayList<>();
        long t0 = System.currentTimeMillis(), waitEnd = t0 + InjectorCheck.OFF_WAIT_SEC * 1000L, stopAt = 0;
        int empty = 0;
        while (screen == s) {
            long tick = System.currentTimeMillis();
            if (stopAt == 0 && tick > waitEnd) break;
            if (stopAt > 0 && tick > stopAt + InjectorCheck.OFF_SEC * 1000L) break;
            InjectorCheck.Sample x = InjectorCheck.read(obd, src, tick - t0, ids, true);
            got.add(x);
            AppLog.log("Проверка форсунок, выключение: " + InjectorCheck.line(x));
            if (x.empty()) {
                if (stopAt > 0 && ++empty >= 3) break;   // блок замолчал
            } else {
                empty = 0;
            }
            if (stopAt == 0 && InjectorCheck.decay(got).stopped) stopAt = tick;
            final long st = stopAt;
            onScreen(s, () -> {
                injShow(x);
                if (st == 0) {
                    status.setText("Выключите зажигание ключом · сейчас " + num(x.rpm, "%.0f") + " об/мин");
                } else {
                    long left = Math.max(0, InjectorCheck.OFF_SEC - (System.currentTimeMillis() - st) / 1000);
                    status.setText("Мотор остановлен — пишу давление · осталось " + left + " с");
                    prog.set(1 - left / (double) InjectorCheck.OFF_SEC, Ui.GREEN);
                }
            });
        }
        if (screen != s) return "Этап остановлен: вы ушли с экрана.";
        injOffL = got;
        injDecay = InjectorCheck.decay(got);
        injSave(key, runT, InjectorCheck.OFF);
        if (!injDecay.stopped) return "Мотор не выключили за минуту — повторите этап.";
        return "✓ Выключение записано: блок отвечал " + num(injDecay.answeredSec, "%.0f") + " с. Можно заводить.";
    }

    // ============================== 3.19.0: мост для другой программы ==============================

    /**
     * 3.19.0 (владелец: «приложение для записи журнала Bluetooth без меню разработчика»; «делай»): мост — AlfaOBD или Car Scanner
     * подключаются к приложению как к адаптеру Wi‑Fi (127.0.0.1:35000), приложение передаёт их команды в настоящий адаптер и пишет
     * всё в журнал (Bridge, ObdConnection.bridge). Журнал уходит на компьютер сам.
     */
    private void bridgeScreen() {
        LinearLayout c = page("Мост для AlfaOBD", null, null);
        final int s = screen;
        if (demoMode) {
            c.addView(emptyCard("🧪", "Только с настоящим адаптером", "Мост передаёт команды другой программы в адаптер машины. "
                    + "С демо-машиной он не работает — подключите адаптер.", null, null));
            return;
        }
        if (!connected || obd == null) {
            c.addView(emptyCard("🔌", "Адаптер не подключён", "Сначала подключите приложение к адаптеру, как обычно: мост работает через это соединение.",
                    "Подключить", this::onConnectClicked));
            return;
        }
        LinearLayout hero = ui.card();
        TextView st = ui.text("", 18f, Ui.TEXT, true);
        hero.addView(st);
        TextView sub = ui.text("", 13f, Ui.TEXT2, false);
        sub.setPadding(0, ui.dp(4), 0, 0);
        hero.addView(sub);
        TextView cnt = ui.text("", 13f, Ui.TEXT, false);
        cnt.setPadding(0, ui.dp(8), 0, 0);
        hero.addView(cnt);
        hero.addView(ui.button(Bridge.running ? "■  Выключить мост" : "▶  Включить мост", Bridge.running ? Ui.ORANGE : Ui.GREEN, true, () -> {
            if (Bridge.running) {
                Bridge.stop();
                AppLog.log("Мост: выключен кнопкой");
            } else {
                bridgeStart();
            }
            refresh();
        }), ui.matchTop(12));
        c.addView(hero);
        Runnable upd = () -> {
            boolean on = Bridge.running;
            st.setText(!on ? "Мост выключен" : Bridge.clientOn ? "● Программа подключена" : "● Мост включён — жду программу");
            st.setTextColor(!on ? Ui.TEXT : Bridge.clientOn ? Ui.GREEN : Ui.PRIMARY);
            sub.setText(on ? "Адрес " + Bridge.HOST + ", порт " + Bridge.PORT + ". " + Bridge.state : Bridge.state);
            cnt.setText(Bridge.commands == 0 ? "" : "Команд записано: " + Bridge.commands + (Bridge.last.isEmpty() ? "" : " · последняя: " + Bridge.last));
        };
        upd.run();
        final Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (screen != s) return;
                upd.run();
                h.postDelayed(this, 1000);
            }
        }, 1000);

        c.addView(ui.label("Как записать операцию AlfaOBD"));
        LinearLayout how = ui.card();
        how.addView(ui.steps(
                "Здесь нажмите «Включить мост». Приложение остаётся подключённым к адаптеру.",
                "Откройте AlfaOBD → меню → Preferences (настройки) → интерфейс по Wi‑Fi (ELM327 WLAN): адрес 127.0.0.1, порт 35000.",
                "В AlfaOBD подключитесь к машине и сделайте одну операцию — например, «Oil change» — сброс счётчика масла после замены. Напишите мне, что и во сколько делали.",
                "Вернитесь сюда и нажмите «Выключить мост». В AlfaOBD потом верните в настройках свой адаптер по Bluetooth."));
        c.addView(how);
        LinearLayout notes = ui.card();
        notes.addView(ui.text("Car Scanner: настройки → адаптер → Wi‑Fi, адрес 127.0.0.1, порт 35000.", 12.5f, Ui.TEXT2, false));
        TextView n2 = ui.text("Если программа пишет, что нет Wi‑Fi, — включите Wi‑Fi на телефоне (подойдёт любая сеть) и подключитесь снова.", 12.5f, Ui.TEXT2, false);
        n2.setPadding(0, ui.dp(6), 0, 0);
        notes.addView(n2);
        TextView n3 = ui.text("Мост сам в машину ничего не посылает — только передаёт то, что делает программа, и записывает. Всё, что программа "
                + "пошлёт, уходит в машину как есть: делайте в ней только то, что собирались.", 12.5f, Ui.TEXT2, false);
        n3.setPadding(0, ui.dp(6), 0, 0);
        notes.addView(n3);
        TextView n4 = ui.text("Пока мост включён, остальное в приложении ждёт; после выключения адаптер настраивается заново.", 12.5f, Ui.TEXT2, false);
        n4.setPadding(0, ui.dp(6), 0, 0);
        notes.addView(n4);
        c.addView(notes, ui.matchTop(8));
        TextView src = ui.text("Порт 35000 — обычный порт адаптеров ELM327 Wi‑Fi; в AlfaOBD адрес и порт адаптера Wi‑Fi задаются в Preferences "
                + "(alfaobd.com/androidhelp.html). Примет ли AlfaOBD адрес самого телефона — проверяется первой попыткой.", 11f, Ui.TEXT2, false);
        src.setPadding(ui.dp(4), ui.dp(12), 0, 0);
        c.addView(src);
    }

    private void bridgeStart() {
        if (dpfRunning || coldRunning || injBusy) {
            toast("Сначала остановите слежение, запись или проверку — мост занимает адаптер целиком.");
            return;
        }
        liveRunning = false;
        final ObdConnection o = obd;
        // служба переднего плана: иначе Android 14+ усыпит приложение, пока на экране AlfaOBD (startService — приложение на экране)
        try {
            startService(new Intent(this, BridgeService.class));
        } catch (RuntimeException e) {
            AppLog.log("Мост: служба не запустилась: " + e);
        }
        Bridge.start(o, why -> {
            try {
                stopService(new Intent(this, BridgeService.class));
            } catch (RuntimeException ignored) {
            }
            worker.submit(() -> {
                ModelData.forget(o);
                try {
                    o.reinit();
                    AppLog.log("Мост: адаптер настроен заново");
                } catch (IOException e) {
                    AppLog.logError("мост: настройка адаптера после моста", e);
                    connected = false;
                }
                ui(this::refresh);
            });
        });
    }

    /** 3.13.1 (владелец: «такого рода тесты — отдельная кнопка „Тесты“, всё по смыслу»): все проверки с замерами в одном месте. */
    private void testsScreen() {
        LinearLayout c = page("Тесты", null, null);
        TextView intro = ui.text("Проверки, во время которых машина работает, а приложение само делает замеры: что сделать — написано "
                + "на экране каждого теста. Адаптер подключён, зажигание включено.", 13f, Ui.TEXT2, false);
        intro.setPadding(ui.dp(4), 0, 0, ui.dp(10));
        c.addView(intro);
        c.addView(ui.label("Двигатель"));
        c.addView(ui.pair(
                ui.tile("❄️", "Холодный запуск", "От запуска до прогрева: обороты, давление топлива, форсунки (дизель Fiat)", Ui.CYAN, () -> { if (needConnection()) go(this::coldStartScreen); }),
                ui.tile("🔬", "Тест двигателя", engineFindings == null ? "Скрытые неисправности, когда ошибок нет" : engineSummary(), Ui.GREEN, () -> { if (needConnection()) go(this::engineTestScreen); })));
        c.addView(ui.pair(
                ui.tile("💨", "Замеры дизеля", "Холостой, 2500 об/мин, разгон: топливо, турбина, EGR, сажевый фильтр", Ui.ORANGE, () -> { if (needConnection()) go(this::dieselPhasesScreen); }),
                ui.tile("🏁", "Разгон и расход", "Таймер 0–60 и 0–100 км/ч, расход топлива сейчас", Ui.CYAN, () -> { if (needConnection()) go(this::perfScreen); })));
        c.addView(ui.tile("💉", "Проверка форсунок", "Поправки по цилиндрам, рампа при резком газе и после выключения, сравнение холодных запусков",
                Ui.PINK, () -> { if (needConnection()) go(this::injectorScreen); }));
        c.addView(ui.label("Сажевый фильтр"));
        c.addView(ui.tile("🔥", "Фильтр и регенерация", dpfRunning ? "● Идёт слежение за выжигом" : "Идёт ли выжиг, сажа, км после прошлого — слежение с уведомлением",
                Ui.RED, () -> { if (needConnection()) go(this::dpfScreen); }));
        c.addView(ui.label("Электрика"));
        c.addView(ui.tile("🔋", "Аккумулятор и стартер", batteryText.isEmpty() ? "Напряжение, просадка и время прокрутки при пуске, зарядка" : batteryText,
                Ui.GREEN, () -> { if (needConnection()) go(this::batteryScreen); }));
        c.addView(ui.label("Проверки, которые машина делает сама"));
        c.addView(ui.tile("🧪", "Самопроверки блока", "Результаты проверок датчиков в поездках: лямбда, катализатор, пропуски зажигания", Ui.YELLOW,
                () -> { if (needConnection()) go(this::mode06Screen); }));
        c.addView(ui.label("Запись другой программы"));
        c.addView(ui.tile("📼", "Мост для AlfaOBD", Bridge.running ? "● Мост включён · команд " + Bridge.commands
                        : "Записать, что делает AlfaOBD или Car Scanner (сброс, выжиг), — без меню разработчика", Ui.PURPLE,
                () -> go(this::bridgeScreen)));
    }

    /** 3.13 (владелец, Doblò 1.3 MJ: «на холодную плавают обороты»): запись холодного запуска до прогрева — ColdStart. */
    private void coldStartScreen() {
        LinearLayout c = page("Холодный запуск", null, null);
        final int s = screen;
        if (adapterBlocks(c)) return;
        if (kline()) {
            c.addView(klineCard("Холодный запуск"));
            return;
        }
        List<ColdStart.Sample> have;
        synchronized (coldSamples) {
            have = new ArrayList<>(coldSamples);
        }
        ColdStart.Sample lastS = have.isEmpty() ? null : have.get(have.size() - 1);
        // 3.14 (владелец: «в тестах просто текст — сделай современное приложение»): панель вместо строки цифр
        if (!coldRunning && have.isEmpty()) {
            LinearLayout how = ui.card();
            how.addView(ui.text("Как делать", 15f, Ui.TEXT, true));
            TextView hs = ui.text("Дизель Fiat 1.3 MultiJet. Мотор холодный — лучше после ночи.", 12.5f, Ui.TEXT2, false);
            hs.setPadding(0, ui.dp(2), 0, ui.dp(8));
            how.addView(hs);
            how.addView(ui.steps("Нажмите «Начать», пока мотор не заведён.",
                    "Заведите мотор. Педали, печку и свет не трогайте.",
                    "Приложение само записывает каждую секунду — до 90 °C, 20 минут или «Стоп». С экрана не уходите."));
            c.addView(how);
        }
        LinearLayout head = ui.card();
        LinearLayout hr = ui.hbox();
        hr.setGravity(android.view.Gravity.CENTER_VERTICAL);
        coldStatusView = ui.text(coldRunning ? "● Идёт запись" : have.isEmpty() ? "Запись не начата" : "Запись закончена", 15f,
                coldRunning ? Ui.RED : Ui.TEXT, true);
        hr.addView(coldStatusView, Ui.weight(1));
        coldTimeView = ui.text(lastS == null ? "0:00" : clock(lastS.ms), 24f, Ui.TEXT, true);
        hr.addView(coldTimeView);
        head.addView(hr);
        coldNowView = ui.text(coldRunning ? "замеров " + have.size() : coldNote, 12.5f, Ui.TEXT2, false);
        coldNowView.setPadding(0, ui.dp(2), 0, ui.dp(10));
        head.addView(coldNowView);
        LinearLayout cr = ui.hbox();
        cr.addView(ui.text("Охлаждающая", 13f, Ui.TEXT2, false), Ui.weight(1));
        coldCoolView = ui.text("—", 13f, Ui.TEXT, true);
        cr.addView(coldCoolView);
        head.addView(cr);
        coldCoolMeter = new MeterView(this);
        LinearLayout.LayoutParams mp = ui.matchTop(6);
        head.addView(coldCoolMeter, mp);
        TextView goal = ui.text("цель — 90 °C, рабочая температура", 11.5f, Ui.TEXT2, false);
        goal.setPadding(0, ui.dp(4), 0, 0);
        head.addView(goal);
        c.addView(head, ui.matchTop(8));
        coldRpm = ui.metric("ОБОРОТЫ", "об/мин", Ui.CYAN, true);
        coldRail = ui.metric("ДАВЛЕНИЕ В РАМПЕ", "бар", Ui.PURPLE, false);
        LinearLayout row1 = ui.pair(coldRpm.view, coldRail.view);
        c.addView(row1, ui.matchTop(10));
        coldFuel = ui.metric("ТОПЛИВО", "°C", Ui.ORANGE, false);
        coldVolt = ui.metric("НАПРЯЖЕНИЕ", "В", Ui.GREEN, false);
        c.addView(ui.pair(coldFuel.view, coldVolt.view));
        LinearLayout ic = ui.card();
        ic.addView(ui.text("Поправки форсунок, мм³/такт", 15f, Ui.TEXT, true));
        TextView ih = ui.text("Как блок выравнивает цилиндры. Зелёная зона ±2 — норма на прогретом холостом; на холодном — только "
                + "сравнение цилиндров между собой.", 12f, Ui.TEXT2, false);
        ih.setPadding(0, ui.dp(2), 0, ui.dp(10));
        ic.addView(ih);
        coldInj = new InjectorView(this);
        ic.addView(coldInj);
        c.addView(ic);
        for (ColdStart.Sample x : have) if (!Double.isNaN(x.rpm)) coldRpm.spark.add(x.rpm);
        if (lastS != null) coldShow(lastS, have.size());
        String btn = coldRunning ? "■  Стоп" : coldSamples.isEmpty() ? "▶  Начать" : "▶  Начать заново";
        c.addView(ui.button(btn, coldRunning ? Ui.ORANGE : Ui.GREEN, true, () -> {
            if (coldRunning) {
                coldRunning = false;
                return;
            }
            synchronized (coldSamples) {
                coldSamples.clear();
            }
            coldNote = "";
            coldRunning = true;
            liveRunning = false;
            refresh();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            final int s2 = screen;
            worker.submit(() -> coldLoop(s2));
        }), ui.matchTop(10));
        if (coldRunning) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        List<ColdStart.Sample> copy;
        synchronized (coldSamples) {
            copy = new ArrayList<>(coldSamples);
        }
        if (!coldRunning && !copy.isEmpty()) {
            c.addView(ui.label("Итог"));
            LinearLayout sum = ui.card();
            dieselFindings(sum, ColdStart.summary(copy));
            c.addView(sum);
            c.addView(ui.label("Графики всей записи"));
            int n = copy.size();
            double[] rpm = new double[n], cool = new double[n];
            double[][] inj = new double[4][n];
            for (int i = 0; i < n; i++) {
                ColdStart.Sample x = copy.get(i);
                rpm[i] = x.rpm;
                cool[i] = x.cool;
                for (int k = 0; k < 4; k++) inj[k][i] = x.inj[k];
            }
            double sec = copy.get(n - 1).ms / 1000.0;
            c.addView(chartCard("Обороты, об/мин", new LineChart(this, rpm, Ui.CYAN).span(sec).format("%.0f"), new double[][]{rpm}, null, "%.0f"));
            c.addView(chartCard("Охлаждающая, °C", new LineChart(this, cool, Ui.ORANGE).span(sec).format("%.0f")
                    .threshold(ColdStart.WARM_C, Ui.GREEN, "90 °C — прогрет"), new double[][]{cool}, null, "%.0f"));
            int[] ic4 = {Ui.CYAN, Ui.PINK, Ui.YELLOW, Ui.GREEN};
            c.addView(chartCard("Поправки форсунок, мм³/такт", new LineChart(this, inj, ic4, new String[]{"ц1", "ц2", "ц3", "ц4"})
                    .span(sec).format("%+.1f").band(-InjectorView.NORM, InjectorView.NORM, Ui.GREEN), inj,
                    "● голубой — цил. 1 · ● розовый — цил. 2 · ● жёлтый — цил. 3 · ● зелёный — цил. 4 · зелёная полоса — норма ±2 на прогретом", "%+.1f"));
        }
        if (!coldRunning) injColdCard(c, screen);
        c.addView(ui.button("💉  Проверка форсунок на прогретом", Ui.PRIMARY, false, () -> go(this::injectorScreen)), ui.matchTop(12));
        TextView src = ui.text("Показатели — заводские Fiat Marelli (OBDb FIAT-Panda, CC BY-SA 4.0; тот же 1.3 MultiJet). 90 °C — нижняя граница "
                + "рабочей температуры охлаждающей (уже используется в приложении). Поправки форсунок оцениваются только на прогретом: норма "
                + "от −2 до +2 мм³/такт на прогретом холостом (сервисная таблица Fiat, по fiatforum). На холодном — только сравнение цилиндров.", 11.5f, Ui.TEXT2, false);
        src.setPadding(ui.dp(4), ui.dp(12), 0, 0);
        c.addView(src);
    }

    private static String clock(long ms) {
        long sec = ms / 1000;
        return String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60);
    }

    private static String num(double v, String fmt) {
        return Double.isNaN(v) ? "—" : String.format(Locale.ROOT, fmt, v);
    }

    /** 3.14: показать замер на панели (главный поток). */
    private void coldShow(ColdStart.Sample x, int n) {
        if (coldTimeView == null) return;
        coldTimeView.setText(clock(x.ms));
        if (coldRunning) coldNowView.setText("замеров " + n + (!Double.isNaN(x.rpm) && x.rpm >= ColdStart.RUNNING_RPM ? " · мотор работает" : " · заведите мотор"));
        coldCoolView.setText(Double.isNaN(x.cool) ? "—" : String.format(Locale.ROOT, "%.0f °C", x.cool));
        coldCoolMeter.set(Double.isNaN(x.cool) ? 0 : (x.cool + 10) / (ColdStart.WARM_C + 10), ColdStart.warm(x) ? Ui.GREEN : Ui.CYAN);
        coldRpm.set(num(x.rpm, "%.0f"), null);
        coldRail.set(num(x.rail, "%.0f"), Double.isNaN(x.railCmd) ? "" : "задано " + num(x.railCmd, "%.0f") + " · ТНВД " + num(x.mprop, "%.0f") + " %");
        coldFuel.set(num(x.fuel, "%.0f"), null);
        coldVolt.set(num(x.volt, "%.1f"), null);
        coldInj.set(x.inj, ColdStart.warm(x));
    }

    /** Цикл записи холодного запуска (в фоне). */
    private void coldLoop(int s) {
        long t0 = System.currentTimeMillis();
        int emptyRow = 0;
        boolean ran = false;
        String why = "Остановлено.";
        AppLog.log("Холодный запуск: запись начата");
        try {
            while (coldRunning && screen == s) {
                long tick = System.currentTimeMillis();
                ColdStart.Sample x = ColdStart.read(obd, tick - t0);
                if (x.empty()) {
                    if (++emptyRow >= 3) {
                        why = "Блок двигателя не отдал заводские показатели Fiat (3 раза подряд). Запись остановлена.";
                        break;
                    }
                } else {
                    emptyRow = 0;
                    synchronized (coldSamples) {
                        coldSamples.add(x);
                    }
                    final String ln = ColdStart.line(x);
                    AppLog.log("Холодный запуск: " + ln);
                    boolean on = !Double.isNaN(x.rpm) && x.rpm >= ColdStart.RUNNING_RPM;
                    ran |= on;
                    final int cnt = coldSamples.size();
                    ui(() -> {
                        if (screen != s) return;
                        if (coldRpm != null && coldRpm.spark != null && !Double.isNaN(x.rpm)) coldRpm.spark.add(x.rpm);
                        coldShow(x, cnt);
                    });
                    if (ColdStart.warm(x)) {
                        why = ran ? "Мотор прогрелся до 90 °C — запись закончена." : "Мотор уже тёплый (90 °C и больше) — для этой проверки нужен холодный.";
                        break;
                    }
                }
                if (tick - t0 > ColdStart.MAX_MS) {
                    why = "Прошло 20 минут — запись закончена.";
                    break;
                }
                long sl = ColdStart.PERIOD_MS - (System.currentTimeMillis() - tick);
                if (sl > 0) Thread.sleep(sl);
            }
            if (screen != s) why = "Запись остановлена: вы ушли с экрана.";
        } catch (IOException e) {
            AppLog.logError("холодный запуск", e);
            connected = false;
            why = "Связь с адаптером потеряна — запись остановлена.";
        } catch (InterruptedException ignored) {
        } finally {
            ModelData.release(obd, "Холодный запуск");   // 3.14.4: адрес блока держался всю запись — вернуть адаптер в обычный режим
            coldRunning = false;
            List<ColdStart.Sample> copy;
            synchronized (coldSamples) {
                copy = new ArrayList<>(coldSamples);
            }
            AppLog.log("Холодный запуск: конец — " + why + " Замеров " + copy.size());
            if (!copy.isEmpty()) AppLog.log(ColdStart.report(copy));
            // 3.18.0: итог запуска — в сравнение холодных запусков (на телефоне, по машине)
            InjectorCheck.ColdRun cr = InjectorCheck.coldRun(t0, copy);
            if (cr != null) {
                InjectorCheck.addColdRuns(this, injKey(), java.util.Collections.singletonList(cr));
                injCold = null;
            }
            final String w = why;
            ui(() -> {
                coldNote = w;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (screen == s) refresh();
            });
        }
    }

    /**
     * 3.16 (владелец: «отдельный раздел — фильтр и регенерация, всё, что с этим связано, и на других машинах»): состояние
     * фильтра, идёт ли выжиг, слежение с уведомлением (3.15, как VAG DPF), график, история выжигов, счётчики блока, ошибки
     * фильтра, все показатели и пояснения. Показатели — DpfMonitor (стандарт OBD, Fiat, база модели).
     */
    private void dpfScreen() {
        LinearLayout c = page("Фильтр и регенерация", dpfRunning ? null : "Обновить", () -> { dpfSnap = null; screen++; refresh(); });
        final int s = screen;
        if (adapterBlocks(c)) return;
        if (kline()) {
            c.addView(klineCard("Сажевый фильтр"));
            return;
        }
        List<DpfMonitor.Sample> have;
        synchronized (dpfSamples) {
            have = new ArrayList<>(dpfSamples);
        }
        DpfMonitor.Sample last = dpfRunning && !have.isEmpty() ? have.get(have.size() - 1) : dpfSnap;
        if (last == null && !dpfRunning) {
            LinearLayout prog = progressCard(s, "Читаю сажевый фильтр…");
            c.addView(prog);
            boolean fiat = DieselCheck.isFiat(carMake(), lastVin);
            screenTask(s, c, prog, "Сажевый фильтр не прочитан", () -> {
                DpfMonitor.Sample x;
                try {
                    x = DpfMonitor.read(obd, DpfMonitor.sources(fiat, model()), 0, null);
                } finally {
                    ModelData.release(obd, "Сажевый фильтр");
                }
                AppLog.log("Сажевый фильтр (разово): " + DpfMonitor.line(x));
                ui(() -> {
                    dpfSnap = x;
                    if (screen == s) refresh();
                });
            });
            return;
        }
        if (last != null && last.empty() && !dpfRunning) {
            c.addView(emptyCard("📭", "Машина не отдаёт показатели сажевого фильтра",
                    "Ни стандартные PID фильтра (SAE J1979), ни заводские показатели из базы для этой машины не ответили. Бывает у бензиновых "
                            + "машин и у дизелей без сажевого фильтра или со старым протоколом. Проверьте модель в базе (главный экран › «📚 Модель»).",
                    "📚  Выбрать модель в базе", () -> go(this::modelPickScreen)));
            return;
        }

        // ---- главное: кольцо и состояние ----
        LinearLayout hero = ui.card();
        LinearLayout hr = ui.hbox();
        dpfRing = new RingView(this, 108);
        hr.addView(dpfRing);
        LinearLayout ht = ui.vbox();
        ht.setPadding(ui.dp(14), 0, 0, 0);
        dpfStatusView = ui.text("—", 19f, Ui.TEXT, true);
        ht.addView(dpfStatusView);
        dpfStatusSub = ui.text("", 12.5f, Ui.TEXT2, false);
        dpfStatusSub.setPadding(0, ui.dp(4), 0, 0);
        ht.addView(dpfStatusSub);
        dpfTimeView = ui.chip("", Ui.TEXT2);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.topMargin = ui.dp(8);
        ht.addView(dpfTimeView, tp);
        hr.addView(ht, Ui.weight(1));
        hero.addView(hr);
        dpfProgRow = ui.vbox();
        LinearLayout pr = ui.hbox();
        pr.addView(ui.text("Выжиг выполнен", 12.5f, Ui.TEXT2, false), Ui.weight(1));
        dpfProgText = ui.text("—", 12.5f, Ui.TEXT, true);
        pr.addView(dpfProgText);
        dpfProgRow.addView(pr);
        dpfProgMeter = new MeterView(this);
        dpfProgRow.addView(dpfProgMeter, ui.matchTop(6));
        hero.addView(dpfProgRow, ui.matchTop(12));
        c.addView(hero);

        // ---- плитки ----
        dpfTin = ui.metric("ВХОД ФИЛЬТРА", "°C", Ui.RED, true);
        dpfTout = ui.metric("ВЫХОД ФИЛЬТРА", "°C", Ui.ORANGE, false);
        dpfSoot = ui.metric("САЖА", last != null && !Double.isNaN(last.sootG) ? "г" : "%", Ui.YELLOW, true);
        dpfDp = ui.metric("ПЕРЕПАД ДАВЛЕНИЯ", "кПа", Ui.PURPLE, false);
        dpfKm = ui.metric("ПОСЛЕ ВЫЖИГА", "км", Ui.CYAN, false);
        dpfOil = ui.metric(last != null && Double.isNaN(last.oil) && !Double.isNaN(last.ash) ? "ЗОЛА В ФИЛЬТРЕ" : last != null && last.oilLeft ? "РЕСУРС МАСЛА" : "ИЗНОС МАСЛА",
                last != null && Double.isNaN(last.oil) && !Double.isNaN(last.ash) ? "" : "%", Ui.GREEN, false);
        // 3.17.3 (снимок из сборки: у машины без этих показателей — пустые плитки «—»): показываются только те, что машина отдаёт
        List<View> dTiles = new ArrayList<>();
        if (last == null || !Double.isNaN(last.hotT())) dTiles.add(dpfTin.view);
        if (last == null || !Double.isNaN(last.tOut)) dTiles.add(dpfTout.view);
        if (last == null || !Double.isNaN(last.soot) || !Double.isNaN(last.sootG)) dTiles.add(dpfSoot.view);
        if (last == null || !Double.isNaN(last.dp)) dTiles.add(dpfDp.view);
        if (last == null || !Double.isNaN(last.kmSince)) dTiles.add(dpfKm.view);
        if (last == null || !Double.isNaN(last.oil) || !Double.isNaN(last.ash)) dTiles.add(dpfOil.view);
        for (int i = 0; i < dTiles.size(); i += 2) {
            LinearLayout row = ui.pair(dTiles.get(i), i + 1 < dTiles.size() ? dTiles.get(i + 1) : null);
            if (i == 0) ((LinearLayout.LayoutParams) row.getLayoutParams()).topMargin = ui.dp(12);
            c.addView(row);
        }
        for (DpfMonitor.Sample x : have) {
            if (!Double.isNaN(x.hotT())) dpfTin.spark.add(x.hotT());
            double so = !Double.isNaN(x.sootG) ? x.sootG : x.soot;
            if (!Double.isNaN(so)) dpfSoot.spark.add(so);
        }
        dpfShow(last);

        // ---- слежение ----
        c.addView(ui.button(dpfRunning ? "■  Остановить слежение" : "🔔  Следить за выжигом", dpfRunning ? Ui.ORANGE : Ui.GREEN, true, () -> {
            if (dpfRunning) {
                dpfRunning = false;
                return;
            }
            askNotifications();
            synchronized (dpfSamples) {
                dpfSamples.clear();
            }
            dpfNote = "";
            dpfRunning = true;
            liveRunning = false;
            coldRunning = false;
            refresh();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            final int s2 = screen;
            final boolean fiat = DieselCheck.isFiat(carMake(), lastVin);
            final String hk = DpfHistory.key(car(), demoMode);
            worker.submit(() -> dpfLoop(s2, fiat, hk));
        }), ui.matchTop(4));
        TextView mh = ui.text(dpfRunning ? "Опрос раз в 2 с. Начало и конец выжига — уведомлением со звуком. Экран не гаснет."
                : "Как в VAG DPF: приложение опрашивает фильтр и сообщает, когда выжиг начался и когда закончился — можно ехать с навигатором.",
                11.5f, Ui.TEXT2, false);
        mh.setPadding(ui.dp(4), ui.dp(6), 0, 0);
        c.addView(mh);
        if (dpfRunning) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // ---- график слежения ----
        if (have.size() >= 2) {
            c.addView(ui.label("График слежения"));
            dpfChart = new LineChart(this, dpfSeries(have), new int[]{Ui.RED, Ui.ORANGE}, new String[]{"вход", "выход"})
                    .span(have.get(have.size() - 1).ms / 1000.0).format("%.0f").threshold(DpfMonitor.REGEN_C, Ui.YELLOW, "500 °C — выжиг");
            double[][] tser = dpfSeries(have);
            c.addView(chartCard("Температура фильтра, °C", dpfChart, tser, "● красный — вход · ● оранжевый — выход · пунктир — порог выжига", "%.0f"));
        } else {
            dpfChart = null;
        }

        // ---- итог по показателям ----
        if (last != null && !last.empty()) {
            List<DieselCheck.Finding> fs = DieselCheck.analyze(last.all, dieselKm());
            if (!fs.isEmpty()) {
                c.addView(ui.label("Выводы"));
                LinearLayout sum = ui.card();
                dieselFindings(sum, fs);
                if (last.canTell() && last.regen()) {
                    TextView w = ui.text("Сейчас идёт выжиг: засорённость падает на глазах — оценивать её лучше после выжига.", 12f, Ui.TEXT2, false);
                    w.setPadding(0, ui.dp(6), 0, 0);
                    sum.addView(w);
                }
                c.addView(sum);
            }
        }

        // ---- история выжигов ----
        c.addView(ui.label("История выжигов"));
        List<DpfHistory.Event> hist = DpfHistory.load(this, DpfHistory.key(car(), demoMode));
        LinearLayout hc = ui.card();
        if (hist.isEmpty()) {
            hc.addView(ui.text("Пока пусто. Включите «Следить за выжигом» в поездке — приложение запишет каждый выжиг: когда начался, "
                    + "сколько шёл, закончился или прервался.", 13f, Ui.TEXT2, false));
        } else {
            int fin = 0, cut = 0;
            long dur = 0;
            for (DpfHistory.Event e : hist) {
                if ("FINISHED".equals(e.end)) fin++;
                if ("INTERRUPTED".equals(e.end) || "CUT".equals(e.end)) cut++;
                dur += e.durMs;
            }
            LinearLayout st = ui.hbox();
            st.addView(statCell(String.valueOf(hist.size()), "записано", Ui.TEXT), Ui.weight(1));
            st.addView(statCell(String.valueOf(fin), "завершено", Ui.GREEN), Ui.weight(1));
            st.addView(statCell(String.valueOf(cut), "прервано", cut > 0 ? Ui.ORANGE : Ui.TEXT2), Ui.weight(1));
            st.addView(statCell(LineChart.clock(dur / 1000.0 / hist.size()), "в среднем", Ui.CYAN), Ui.weight(1));
            hc.addView(st);
            hc.addView(ui.divider());
            java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("dd.MM HH:mm", Locale.ROOT);
            for (int i = hist.size() - 1; i >= Math.max(0, hist.size() - 12); i--) {
                DpfHistory.Event e = hist.get(i);
                int col = "FINISHED".equals(e.end) ? Ui.GREEN : "STOPPED".equals(e.end) ? Ui.YELLOW : Ui.ORANGE;
                String what = "FINISHED".equals(e.end) ? "завершён" : "INTERRUPTED".equals(e.end) ? "прерван" : "STOPPED".equals(e.end) ? "остыл" : "слежение остановлено";
                StringBuilder sub = new StringBuilder(LineChart.clock(e.durMs / 1000.0) + " · " + what);
                if (!Double.isNaN(e.maxT)) sub.append(" · до ").append(DpfMonitor.f(e.maxT, "%.0f")).append(" °C");
                if (!Double.isNaN(e.kmBefore)) sub.append(" · через ").append(DpfMonitor.f(e.kmBefore, "%.0f")).append(" км");
                LinearLayout row = ui.hbox();
                row.setPadding(0, ui.dp(6), 0, ui.dp(6));
                row.addView(ui.text("●", 12f, col, false));
                LinearLayout rt = ui.vbox();
                rt.setPadding(ui.dp(10), 0, 0, 0);
                rt.addView(ui.text(df.format(new java.util.Date(e.start)), 14f, Ui.TEXT, true));
                rt.addView(ui.text(sub.toString(), 12f, Ui.TEXT2, false));
                row.addView(rt, Ui.weight(1));
                hc.addView(row);
            }
        }
        c.addView(hc);

        // ---- счётчики блока ----
        if (last != null && !last.empty()) {
            LinearLayout k = ui.card();
            addKv(k, "Выжигов завершено, всего", last.done, "%.0f", "");
            addKv(k, "Выжигов прервано", last.interrupted, "%.0f", "");
            addKv(k, "Пробег между выжигами (среднее последних)", last.avgKm, "%.0f", " км");
            ModelData.Value odo = last.all.get("FIAT_ODO");
            if (odo != null && !Double.isNaN(last.done) && last.done > 0) {
                addKv(k, "За всю жизнь — выжиг в среднем каждые", odo.num / last.done, "%.0f", " км");
                addKv(k, "Пробег в блоке двигателя", odo.num, "%.0f", " км");
            }
            ModelData.Value avgT = last.all.get("PF_REGEN_AVGT");
            if (avgT != null) k.addView(ui.kv("Время между выжигами (среднее)", avgT.text, Ui.TEXT));
            addKv(k, "Охлаждающая", last.cool, "%.0f", " °C");
            if (k.getChildCount() > 0) {
                c.addView(ui.label("Счётчики блока двигателя"));
                c.addView(k);
            }
        }

        // ---- ошибки фильтра ----
        c.addView(ui.label("Ошибки сажевого фильтра"));
        LinearLayout ec = ui.card();
        if (dtcStored == null) {
            ec.addView(ui.text("Ошибки ещё не читались.", 13f, Ui.TEXT2, false));
            ec.addView(ui.button("⚠️  Прочитать ошибки", Ui.PRIMARY, false, () -> go(this::dtcScreen)), ui.matchTop(10));
        } else {
            List<String> all = new ArrayList<>(dtcStored);
            all.addAll(dtcPending);
            all.addAll(dtcPermanent);
            all.addAll(dtcEcu);
            int n = 0;
            for (String code : all) {
                if (!DpfMonitor.dpfCode(code)) continue;
                n++;
                ec.addView(ui.kv(code, DtcDatabase.describe(code, carMake()), Ui.ORANGE));
            }
            if (n == 0) ec.addView(ui.text("✓ Среди прочитанных ошибок (" + HistoryStore.date(dtcTime) + ") — ни одной про сажевый фильтр и температуру выхлопа.", 13f, Ui.GREEN, false));
        }
        c.addView(ec);

        // ---- все показатели ----
        if (last != null && !last.empty()) {
            c.addView(ui.label("Все показатели фильтра · " + last.all.size()));
            LinearLayout al = ui.card();
            for (ModelData.Value v : last.all.values()) al.addView(ui.kv(v.sig.name, v.text, Ui.TEXT));
            c.addView(al);
        }

        // ---- пояснения ----
        c.addView(ui.label("Что важно знать"));
        LinearLayout ex = ui.card();
        ex.addView(ui.steps(
                "Сажевый фильтр ловит сажу из выхлопа. Когда набирается много — блок сам «выжигает» её: поднимает температуру до 550–650 °C.",
                "Для выжига блок добавляет топливо (поздний впрыск). Так и должно быть — это не признак, что форсунка льёт.",
                "Часть этого топлива попадает в масло, поэтому у дизелей с фильтром масло темнеет и его уровень может немного расти.",
                "Выжиг идёт 10–20 минут. Не глушите мотор, лучше ехать ровно, 2000+ об/мин. Заглушили — выжиг прерван и начнётся снова.",
                "Тревожно: выжиги стали заметно чаще, чем обычно у этой машины, много прерванных подряд, ошибки фильтра, горит лампа фильтра."));
        c.addView(ex);
        TextView src = ui.text("Показатели: общие PID дизеля SAE J1979 (8B — выжиг идёт, 7C — температуры, 7A — перепад), заводские Fiat Marelli "
                + "(OBDb FIAT-Panda) и показатели модели из базы OBDb (CC BY-SA 4.0). «Выжиг идёт» без PID 8B — по температуре на входе фильтра от "
                + "500 °C: активный выжиг держит 550–650 °C (FAQ приложения VAG DPF, applagapp.com); у Doblò 17.12 на холостом — 628–636 °C.",
                11f, Ui.TEXT2, false);
        src.setPadding(ui.dp(4), ui.dp(12), 0, 0);
        c.addView(src);
    }

    private void addKv(LinearLayout card, String k, double v, String fmt, String unit) {
        if (!Double.isNaN(v)) card.addView(ui.kv(k, String.format(Locale.ROOT, fmt, v) + unit, Ui.TEXT));
    }

    /** Цифра и подпись под ней (строка сводки). */
    private View statCell(String value, String caption, int color) {
        LinearLayout v = ui.vbox();
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView t = ui.text(value, 20f, color, true);
        t.setGravity(Gravity.CENTER);
        v.addView(t);
        TextView cp = ui.text(caption, 11f, Ui.TEXT2, false);
        cp.setGravity(Gravity.CENTER);
        v.addView(cp);
        return v;
    }

    /** Ряды графика слежения: температура на входе (или выхлоп) и на выходе. */
    private static double[][] dpfSeries(List<DpfMonitor.Sample> l) {
        int n = l.size(), from = Math.max(0, n - 1800);
        double[] a = new double[n - from], b = new double[n - from];
        for (int i = from; i < n; i++) {
            a[i - from] = l.get(i).hotT();
            b[i - from] = l.get(i).tOut;
        }
        return new double[][]{a, b};
    }

    /** 3.16: показать замер (главный поток). */
    private void dpfShow(DpfMonitor.Sample x) {
        if (dpfStatusView == null) return;
        boolean active = dpfRunning ? dpfTracker.active : x != null && x.canTell() && x.regen();
        String status, sub;
        int col;
        if (x == null) {
            status = dpfRunning ? "Подключаюсь к блоку…" : "Нет данных";
            sub = dpfNote;
            col = Ui.TEXT;
        } else if (!x.canTell()) {
            status = "Не видно, идёт ли выжиг";
            sub = "Машина не отдаёт ни признак выжига, ни температуру фильтра. Остальное — ниже.";
            col = Ui.TEXT2;
        } else if (active) {
            status = "🔥 Идёт выжиг";
            sub = "Не глушите мотор" + (dpfRunning ? " · идёт " + LineChart.clock((x.ms - dpfTracker.startMs) / 1000.0) : "")
                    + (x.hasFlag() ? " · так сообщает блок" : " · фильтр " + DpfMonitor.f(x.hotT(), "%.0f") + " °C");
            col = Ui.RED;
        } else {
            status = "✓ Выжиг не идёт";
            sub = !Double.isNaN(x.kmSince) ? "Последний выжиг " + DpfMonitor.f(x.kmSince, "%.0f") + " км назад"
                    + (!Double.isNaN(x.avgKm) ? " · обычно каждые " + DpfMonitor.f(x.avgKm, "%.0f") + " км" : "")
                    : "Фильтр " + DpfMonitor.f(x.hotT(), "%.0f") + " °C";
            col = Ui.GREEN;
        }
        if (!dpfLastEvent.isEmpty()) sub = sub + "\n" + dpfLastEvent;
        if (!dpfRunning && !dpfNote.isEmpty() && x != null) sub = sub + "\n" + dpfNote;
        dpfStatusView.setText(status);
        dpfStatusView.setTextColor(col);
        dpfStatusSub.setText(sub);
        dpfTimeView.setText(dpfRunning ? "● слежение · " + (x == null ? "0:00" : LineChart.clock(x.ms / 1000.0)) : "разовое чтение");
        dpfTimeView.setTextColor(dpfRunning ? Ui.RED : Ui.TEXT2);
        if (x == null) return;
        // кольцо: сажа в % (Fiat, стандарт) или км после выжига из обычного
        if (!Double.isNaN(x.soot)) {
            dpfRing.set(x.soot / 100, x.soot >= 80 ? Ui.ORANGE : Ui.YELLOW, DpfMonitor.f(x.soot, "%.0f") + "%", "сажа");
        } else if (!Double.isNaN(x.sootG)) {
            dpfRing.set(Double.NaN, Ui.YELLOW, DpfMonitor.f(x.sootG, "%.1f"), "г сажи");
        } else if (!Double.isNaN(x.kmSince) && !Double.isNaN(x.avgKm) && x.avgKm > 0) {
            dpfRing.set(x.kmSince / x.avgKm, Ui.CYAN, DpfMonitor.f(x.kmSince, "%.0f"), "км из ~" + DpfMonitor.f(x.avgKm, "%.0f"));
        } else {
            dpfRing.set(Double.NaN, Ui.TEXT2, active ? "🔥" : "—", active ? "выжиг" : "");
        }
        boolean hasProg = !Double.isNaN(x.progress);
        dpfProgRow.setVisibility(hasProg ? View.VISIBLE : View.GONE);
        if (hasProg) {
            dpfProgText.setText(DpfMonitor.f(x.progress, "%.0f") + " %");
            dpfProgMeter.set(x.progress / 100, active ? Ui.RED : Ui.TEXT2);
        }
        dpfTin.set(DpfMonitor.f(x.hotT(), "%.0f"), Double.isNaN(x.tIn) && !Double.isNaN(x.egt) ? "выхлоп перед фильтром" : x.hot() ? "выше 500 — выжиг" : "выжиг — от 500");
        dpfTout.set(DpfMonitor.f(x.tOut, "%.0f"), null);
        if (!Double.isNaN(x.sootG)) dpfSoot.set(DpfMonitor.f(x.sootG, "%.1f"), "масса сажи");
        else dpfSoot.set(DpfMonitor.f(x.soot, "%.0f"), Double.isNaN(x.soot) ? "" : x.sootUnit.equals("%") ? "засорённость (оценка блока)" : "до порога выжига");
        dpfDp.set(DpfMonitor.f(x.dp, "%.1f"), null);
        dpfKm.set(DpfMonitor.f(x.kmSince, "%.0f"), Double.isNaN(x.avgKm) ? "" : "обычно " + DpfMonitor.f(x.avgKm, "%.0f") + " км");
        if (!Double.isNaN(x.oil)) dpfOil.set(DpfMonitor.f(x.oil, "%.0f"), x.oilLeft ? "осталось, по расчёту блока" : "по расчёту блока");   // 3.19.3: порог «скоро менять» был без источника
        else dpfOil.set(DpfMonitor.f(x.ash, "%.1f"), Double.isNaN(x.ash) ? "" : "зола (не выжигается)");
        if (dpfChart != null && dpfRunning) {
            List<DpfMonitor.Sample> copy;
            synchronized (dpfSamples) {
                copy = new ArrayList<>(dpfSamples);
            }
            if (copy.size() >= 2) dpfChart.span(copy.get(copy.size() - 1).ms / 1000.0).setData(dpfSeries(copy));
        }
    }

    /** 3.16: цикл слежения за сажевым фильтром (в фоне). */
    private void dpfLoop(int s, boolean fiat, String histKey) {
        long t0 = System.currentTimeMillis();
        int emptyRow = 0;
        String why = "Остановлено.";
        synchronized (dpfTracker) {
            dpfTracker.reset();
        }
        dpfLastEvent = "";
        AppLog.log("Сажевый фильтр: слежение начато");
        Set<String> only = null;
        try {
            List<DpfMonitor.Source> src = DpfMonitor.sources(fiat, model());
            while (dpfRunning && screen == s) {
                long tick = System.currentTimeMillis();
                DpfMonitor.Sample x = DpfMonitor.read(obd, src, tick - t0, only);
                if (x.empty()) {
                    if (++emptyRow >= 3) {
                        why = "Блок двигателя не отдал показатели сажевого фильтра (3 раза подряд). Слежение остановлено.";
                        break;
                    }
                } else {
                    emptyRow = 0;
                    if (only == null) {
                        only = new HashSet<>(x.all.keySet());   // дальше спрашиваем только то, что машина отдаёт — опрос быстрее
                        AppLog.log("Сажевый фильтр: машина отдаёт " + only.size() + " показателей");
                    }
                    synchronized (dpfSamples) {
                        dpfSamples.add(x);
                        if (dpfSamples.size() > 20000) dpfSamples.remove(0);
                    }
                    AppLog.log("Сажевый фильтр: " + DpfMonitor.line(x));
                    DpfMonitor.Event ev;
                    DpfHistory.Event he = null;
                    synchronized (dpfTracker) {
                        ev = dpfTracker.feed(x);
                        if (ev != DpfMonitor.Event.NONE && ev != DpfMonitor.Event.STARTED) he = histEvent(x, ev.name());
                    }
                    if (he != null) DpfHistory.add(this, histKey, he);
                    String msg = null, title = null;
                    switch (ev) {
                        case STARTED: title = "🔥 Начался выжиг сажевого фильтра"; msg = "Не глушите мотор, по возможности езжайте 15–20 минут без остановок."; break;
                        case FINISHED: title = "✅ Выжиг сажевого фильтра завершён"; msg = "Выжиг закончился. Мотор можно глушить."; break;
                        case INTERRUPTED: title = "⚠️ Выжиг прерван"; msg = "Блок записал прерванный выжиг — он начнётся снова в следующей поездке."; break;
                        case STOPPED: title = "Выжиг остановился"; msg = "Температура фильтра 30 с ниже 500 °C. Блок не сообщил, что выжиг завершён — он может продолжиться."; break;
                        default: break;
                    }
                    if (title != null) {
                        AppLog.log("Сажевый фильтр: " + title + " (" + DpfMonitor.line(x) + ")");
                        final String t = title, m = msg;
                        dpfLastEvent = title + " · " + new java.text.SimpleDateFormat("HH:mm", Locale.ROOT).format(new java.util.Date());
                        ui(() -> {
                            notifyDpf(t, m);
                            vibrate();
                        });
                    }
                    ui(() -> {
                        if (screen != s) return;
                        if (dpfTin != null && !Double.isNaN(x.hotT())) dpfTin.spark.add(x.hotT());
                        double so = !Double.isNaN(x.sootG) ? x.sootG : x.soot;
                        if (dpfSoot != null && !Double.isNaN(so)) dpfSoot.spark.add(so);
                        if (dpfChart == null && dpfSamples.size() == 2) refresh();   // появился график
                        else dpfShow(x);
                    });
                }
                long sl = DpfMonitor.PERIOD_MS - (System.currentTimeMillis() - tick);
                if (sl > 0) Thread.sleep(sl);
            }
            if (screen != s) why = "Слежение остановлено: вы ушли с экрана.";
        } catch (IOException e) {
            AppLog.logError("сажевый фильтр", e);
            connected = false;
            why = "Связь с адаптером потеряна — слежение остановлено.";
        } catch (InterruptedException ignored) {
        } finally {
            ModelData.release(obd, "Сажевый фильтр");
            boolean wasActive;
            DpfHistory.Event he = null;
            synchronized (dpfTracker) {
                wasActive = dpfTracker.active;
                if (wasActive) {
                    List<DpfMonitor.Sample> copy;
                    synchronized (dpfSamples) {
                        copy = new ArrayList<>(dpfSamples);
                    }
                    if (!copy.isEmpty()) he = histEvent(copy.get(copy.size() - 1), "CUT");
                }
                dpfTracker.reset();
            }
            if (he != null) DpfHistory.add(this, histKey, he);
            dpfRunning = false;
            synchronized (dpfSamples) {
                if (!dpfSamples.isEmpty()) dpfSnap = dpfSamples.get(dpfSamples.size() - 1);
            }
            AppLog.log("Сажевый фильтр: конец — " + why);
            final String w = why + (wasActive ? " В этот момент шёл выжиг." : "");
            ui(() -> {
                dpfNote = w;
                if (wasActive) notifyDpf("Слежение за выжигом остановлено", w);
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (screen == s) refresh();
            });
        }
    }

    /** Запись в историю по концу выжига (под замком dpfTracker). */
    private DpfHistory.Event histEvent(DpfMonitor.Sample x, String end) {
        DpfHistory.Event e = new DpfHistory.Event();
        e.start = System.currentTimeMillis() - (x.ms - dpfTracker.startMs);
        e.durMs = x.ms - dpfTracker.startMs;
        e.end = end;
        e.kmBefore = dpfTracker.kmAtStart;
        e.maxT = dpfTracker.maxT;
        e.sootStart = dpfTracker.sootAtStart;
        e.sootEnd = !Double.isNaN(x.sootG) ? x.sootG : x.soot;
        e.sootUnit = !Double.isNaN(x.sootG) ? "г" : "%";
        return e;
    }

    /** 3.15: разрешение на уведомления (Android 13+) — для сообщений о выжиге. */
    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    private void notifyDpf(String title, String text) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                toast(title);
                return;
            }
            android.app.Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel("dpf", "Сажевый фильтр", android.app.NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("Начало и конец выжига сажевого фильтра");
                nm.createNotificationChannel(ch);
                b = new android.app.Notification.Builder(this, "dpf");
            } else {
                b = new android.app.Notification.Builder(this).setPriority(android.app.Notification.PRIORITY_HIGH)
                        .setDefaults(android.app.Notification.DEFAULT_SOUND);
            }
            android.content.Intent open = new android.content.Intent(this, MainActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this, 0, open, android.app.PendingIntent.FLAG_IMMUTABLE);
            b.setSmallIcon(android.R.drawable.stat_sys_warning).setContentTitle(title).setContentText(text)
                    .setStyle(new android.app.Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(pi);
            nm.notify(7001, b.build());
        } catch (RuntimeException e) {
            AppLog.log("Уведомление не показано: " + e);
            toast(title);
        }
    }

    private void mode06Screen() {
        LinearLayout c = page("Самопроверки блока", null, null);
        final int s = screen;
        if (obd != null && !obd.can) {
            c.addView(ui.text("Самопроверки блока (режим 06) приложение читает только у машин с шиной CAN. У этой машины старая шина K-line.", 14f, Ui.TEXT2, false));
            return;
        }
        LinearLayout load = loadingCard("Читаю результаты самопроверок…");
        c.addView(load);
        runTask(() -> {
            List<ServiceGuide.Test> tests = ServiceGuide.mode06(obd);
            onScreen(s, () -> {
                c.removeView(load);
                TextView expl = ui.text("Машина сама проверяет датчики и катализатор во время поездок и хранит последний результат с допуском. «Не пройден» — повод присмотреться, даже если ошибки ещё нет.", 13f, Ui.TEXT2, false);
                expl.setPadding(ui.dp(4), 0, 0, ui.dp(12));
                c.addView(expl);
                if (tests.isEmpty()) {
                    c.addView(ui.text("Машина не отдаёт результаты тестов (или их стёрли вместе с ошибками).", 14f, Ui.TEXT2, false));
                    return;
                }
                int bad = 0;
                for (ServiceGuide.Test t : tests) if (!t.pass) bad++;
                c.addView(ui.chip(bad == 0 ? "Все " + tests.size() + " тестов пройдены" : "Не пройдено: " + bad + " из " + tests.size(), bad == 0 ? Ui.GREEN : Ui.ORANGE));
                LinearLayout card = ui.card();
                for (ServiceGuide.Test t : tests) {
                    card.addView(ui.kv(t.name, t.pass ? "✓" : "✗", t.pass ? Ui.GREEN : Ui.ORANGE));
                    TextView d = ui.text(t.detail, 11.5f, Ui.TEXT2, false);
                    card.addView(d);
                }
                c.addView(card, ui.matchTop(12));
            });
        });
    }

    private void perfScreen() {
        LinearLayout c = page("Разгон и расход", null, null);
        final int s = screen;
        if (supportedPids == null) {
            c.addView(loadingCard("Узнаю, какие датчики есть у этой машины…"));
            runTask(() -> {
                List<Integer> sup = Pids.supported(obd);
                ui(() -> { supportedPids = sup; if (screen == s) refresh(); });
            });
            return;
        }
        Garage.Car car = Garage.current(this);
        boolean diesel = car != null && car.fuel.startsWith("Дизель");
        boolean fuelRate = supportedPids.contains(0x5E);
        boolean maf = supportedPids.contains(0x10) && !diesel;
        LinearLayout sp = ui.card();
        sp.addView(ui.text("Скорость", 13f, Ui.TEXT2, false));
        TextView speed = ui.text("—", 40f, Ui.TEXT, true);
        sp.addView(speed);
        TextView cons = ui.text(fuelRate || maf ? "Расход: —" : "Расход: машина не сообщает нужных датчиков", 15f, Ui.CYAN, true);
        sp.addView(cons);
        c.addView(sp);
        LinearLayout tm = ui.card();
        tm.addView(ui.text("Таймер разгона", 13f, Ui.TEXT2, false));
        TextView timer = ui.text("Остановитесь — таймер запустится, как только машина тронется.", 15f, Ui.TEXT, true);
        tm.addView(timer);
        TextView results = ui.text("", 14f, Ui.GREEN, true);
        tm.addView(results);
        c.addView(tm, ui.matchTop(12));
        TextView note = ui.text("Точность таймера ±0,2 с (машина отвечает 5–10 раз в секунду). Расход — оценка по датчикам" + (maf && !fuelRate ? " (по расходу воздуха, для бензина)" : "") + ". Замеры — только на закрытой площадке.", 12f, Ui.TEXT2, false);
        note.setPadding(ui.dp(4), ui.dp(12), 0, 0);
        c.addView(note);
        liveRunning = true;
        worker.submit(() -> {
            try {
                boolean armed = false, running = false;
                long t0 = 0;
                double t60 = 0;
                int n = 0;
                while (liveRunning && screen == s && obd != null) {
                    List<Integer> d = ObdParser.findData(obd.send("010D", 1500), 1, 0x0D);
                    long now = System.currentTimeMillis();
                    if (d == null || d.isEmpty()) continue;
                    int v = d.get(0);
                    onScreen(s, () -> speed.setText(v + " км/ч"));
                    if (v == 0) {
                        if (!armed || running) onScreen(s, () -> timer.setText("Готово: трогайтесь"));
                        armed = true;
                        running = false;
                    } else if (armed && !running) {
                        running = true;
                        t0 = now;
                        t60 = 0;
                    }
                    if (running) {
                        double el = (now - t0) / 1000.0;
                        if (v >= 60 && t60 == 0) t60 = el;
                        final double elF = el;
                        onScreen(s, () -> timer.setText(String.format(Locale.ROOT, "%.1f с", elF)));
                        if (v >= 100) {
                            running = false;
                            armed = false;
                            final double a60 = t60;
                            onScreen(s, () -> results.setText(String.format(Locale.ROOT, "0–60: %.1f с   ·   0–100: %.1f с", a60, elF)));
                            AppLog.log(String.format(Locale.ROOT, "Разгон: 0-60 %.1f с, 0-100 %.1f с", a60, elF));
                        }
                    }
                    if (!running && (fuelRate || maf) && (n++ % 3 == 0)) {
                        double lph = Double.NaN;
                        if (fuelRate) {
                            List<Integer> f = ObdParser.findData(obd.send("015E", 1500), 1, 0x5E);
                            if (f != null && f.size() >= 2) lph = (f.get(0) * 256 + f.get(1)) / 20.0;
                        } else {
                            List<Integer> f = ObdParser.findData(obd.send("0110", 1500), 1, 0x10);
                            if (f != null && f.size() >= 2) lph = (f.get(0) * 256 + f.get(1)) / 100.0 * 3600 / (14.7 * 745);
                        }
                        if (!Double.isNaN(lph)) {
                            String t = v > 3 ? String.format(Locale.ROOT, "Расход: %.1f л/100 км", lph * 100 / v) : String.format(Locale.ROOT, "Расход: %.2f л/ч (стоим)", lph);
                            onScreen(s, () -> cons.setText(t));
                        }
                    }
                }
            } catch (IOException e) {
                AppLog.logError("разгон", e);
                connected = false;
                toast("Связь с адаптером потеряна.");
            }
        });
    }

    // ============================== история ==============================

    private void historyScreen() {
        LinearLayout c = page("История", null, null);
        List<HistoryStore.Entry> all = HistoryStore.readAll(getFilesDir());
        if (all.isEmpty()) {
            c.addView(emptyCard("📋", "История пуста", "Она появится после первой проверки ошибок.", null, null));
            return;
        }
        if (all.size() >= 2) {
            int from = Math.max(0, all.size() - 60);
            double[] cnt = new double[all.size() - from];
            for (int i = from; i < all.size(); i++) cnt[i - from] = all.get(i).all().size();
            c.addView(chartCard("Ошибок при проверках", new LineChart(this, cnt, Ui.RED).format("%.0f"), new double[][]{cnt},
                    "слева — старые проверки, справа — последние", "%.0f"));
            c.addView(ui.label("Проверки"));
        }
        int shown = 0;
        for (int i = all.size() - 1; i >= 0 && shown < 50; i--, shown++) {
            HistoryStore.Entry e = all.get(i);
            int n = e.all().size();
            Garage.Car car = Garage.byVin(this, e.vin);
            String title = (car != null ? car.title() : e.vin.isEmpty() ? "Машина без VIN" : e.vin);
            String sub = HistoryStore.date(e.time) + " · " + (n == 0 ? "ошибок нет" : "ошибок: " + n) + (e.mil ? " · лампа горела" : "");
            String text = HistoryStore.describe(e);
            c.addView(ui.listRow(n == 0 ? "✓" : "!", n == 0 ? Ui.GREEN : Ui.RED, title, sub, () -> showText("Проверка " + HistoryStore.date(e.time), text)));
        }
    }

    private String textTitle = "", textBody = "";

    private void showText(String title, String body) {
        textTitle = title;
        textBody = body;
        go(this::textScreen);
    }

    private void textScreen() {
        LinearLayout c = page(textTitle, null, null);
        LinearLayout card = ui.card();
        card.addView(mono(textBody));
        c.addView(card);
    }

    // ============================== отчёт ==============================

    private String buildReportText() {
        StringBuilder sb = new StringBuilder();
        sb.append("ОТЧЁТ OBD\n");
        sb.append(new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(new Date())).append("\n");
        Garage.Car car = Garage.current(this);
        if (car != null) sb.append("Машина: ").append(car.title()).append(car.subtitle().isEmpty() ? "" : " (" + car.subtitle() + ")").append("\n");
        if (!lastVin.isEmpty()) {
            sb.append("VIN: ").append(lastVin).append("\n");
            String note = ExtraStore.note(this, lastVin);
            if (!note.isEmpty()) sb.append("Заметка: ").append(note).append("\n");
        }
        sb.append("\n").append(kmCorrectionText());
        sb.append(lastDtcText.isEmpty() ? "Ошибки: ещё не читались\n\n" : lastDtcText + "\n");
        if (!sessionAnomalies.isEmpty()) {
            sb.append("ЗАМЕЧЕННЫЕ АНОМАЛИИ (признаки, а не диагноз):\n");
            for (String w : sessionAnomalies) sb.append(" • ").append(w).append("\n");
            sb.append("\n");
        }
        if (!lastLiveText.isEmpty()) sb.append(lastLiveText).append("\n");
        if (!lastScanText.isEmpty()) sb.append(lastScanText);
        if (modules != null) sb.append("\n").append(AllModules.report(modules, carMake()));
        if (mileage != null) sb.append("\n").append(Checks.mileageReport(mileage));
        if (condition != null) sb.append("\n").append(Checks.conditionReport(condition));
        if (hv != null) sb.append("\n").append(Checks.hvReport(hv));
        if (engineFindings != null) sb.append("\n").append(EngineTest.report(engineFindings));
        if (dieselOnce != null) {
            List<DieselCheck.Finding> all = new ArrayList<>(DieselCheck.analyze(dieselOnce, dieselKm()));
            for (List<DieselCheck.Finding> l : dieselPhases.values()) all.addAll(l);
            sb.append("\n").append(DieselCheck.report(dieselOnce, all));
        }
        if (!batteryText.isEmpty()) sb.append("\nАККУМУЛЯТОР И СТАРТЕР: ").append(BuyerReport.mark(batteryState)).append(" ").append(batteryText).append("\n");
        if (obd != null && obd.info != null && !demoMode) sb.append("\nАдаптер: ").append(obd.info.name()).append(" (").append(obd.transport).append(")\n");
        return sb.toString();
    }

    private void reportScreen() {
        LinearLayout c = page("Отчёт", null, null);
        String report = buildReportText();
        LinearLayout btns = ui.hbox();
        LinearLayout.LayoutParams p1 = Ui.weight(1);
        p1.rightMargin = ui.dp(6);
        btns.addView(ui.button("📤  Поделиться", Ui.PRIMARY, true, () -> {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, "Отчёт OBD");
            i.putExtra(Intent.EXTRA_TEXT, report);
            startActivity(Intent.createChooser(i, "Отправить отчёт"));
        }), p1);
        LinearLayout.LayoutParams p2 = Ui.weight(1);
        p2.leftMargin = ui.dp(6);
        btns.addView(ui.button("✈️  В Telegram", Ui.CYAN, false, () -> {
            if (ExtraStore.token(this).isEmpty()) {
                telegramDialog();
                return;
            }
            worker.submit(() -> {
                String err = TelegramSender.send(ExtraStore.token(this), ExtraStore.chat(this), report);
                toast(err == null ? "Отчёт отправлен в Telegram" : "В Telegram не отправилось: " + err);
            });
        }), p2);
        c.addView(btns);
        c.addView(ui.button("📄  Отчёт для покупки (PDF)", Ui.GREEN, false, this::buyerPdf), ui.matchTop(10));
        LinearLayout card = ui.card();
        card.addView(mono(report));
        c.addView(card, ui.matchTop(12));
    }

    // ============================== настройки ==============================

    private void settingsScreen() {
        LinearLayout c = page("Настройки", null, null);
        c.addView(ui.listRow("✈️", Ui.CYAN, "Telegram", ExtraStore.token(this).isEmpty() ? "Не настроен" : "Настроен"
                + (ExtraStore.autoSend(this) ? " · отправка после каждой проверки" : ""), this::telegramDialog));
        c.addView(ui.listRow("✏️", Ui.ORANGE, "Заметка к машине", lastVin.isEmpty() ? "Нужен VIN — подключитесь к машине" : lastVin, this::editNote));
        c.addView(ui.listRow("🔧", Ui.ORANGE, "Поправить пробег в отчёте", "После «Глубокий поиск пробега»", this::editKm));
        c.addView(ui.listRow("📁", Ui.TEXT2, "Отправить журнал", "Если что-то не работает — пришлите его", this::shareLog));
        c.addView(ui.listRow("🚗", Ui.PRIMARY, "Гараж", "Машины и выбор текущей", () -> go(this::garageScreen)));
        if (connected) {
            c.addView(ui.listRow("⏏", Ui.RED, "Отключить адаптер", deviceName, () -> {
                liveRunning = false;
                worker.submit(() -> {
                    if (obd != null) obd.close();
                    obd = null;
                    connected = false;
                    ui(this::refresh);
                });
            }));
        }
        TextView ver = ui.text("OBD Scanner " + BuildConfig.VERSION_NAME + "\nВсё только для чтения, кроме «Стереть ошибки». В машину ничего не записывается.", 12f, Ui.TEXT2, false);
        ver.setPadding(ui.dp(4), ui.dp(16), 0, 0);
        c.addView(ver);
    }

    private void telegramDialog() {
        LinearLayout box = ui.vbox();
        box.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0);
        EditText tok = new EditText(this);
        tok.setHint("Токен бота (из @BotFather)");
        tok.setText(ExtraStore.token(this));
        EditText chat = new EditText(this);
        chat.setHint("Номер чата (chat_id)");
        chat.setText(ExtraStore.chat(this));
        android.widget.CheckBox auto = new android.widget.CheckBox(this);
        auto.setText("Отправлять после каждой проверки ошибок");
        auto.setChecked(ExtraStore.autoSend(this));
        box.addView(tok);
        box.addView(chat);
        box.addView(auto);
        new AlertDialog.Builder(this).setTitle("Telegram").setView(box)
                .setPositiveButton("Сохранить", (d, w) -> {
                    ExtraStore.saveTelegram(this, tok.getText().toString().trim(), chat.getText().toString().trim(), auto.isChecked());
                    refresh();
                })
                .setNegativeButton("Отмена", null).show();
    }

    // ============================== пробег, заметки, журнал ==============================

    private String kmCorrectionText() {
        if (lastVin.isEmpty() || EcuScanner.lastClusterKm <= 0) return "";
        long off = ExtraStore.kmOffset(this, lastVin);
        if (off == 0) return "";
        return "ПРОБЕГ С ПОПРАВКОЙ (введён вручную): " + (EcuScanner.lastClusterKm + off)
                + " км (приборка показывает " + EcuScanner.lastClusterKm + " км)\n\n";
    }

    private void editKm() {
        if (lastVin.isEmpty()) {
            toast("Сначала подключитесь к машине — нужен её VIN.");
            return;
        }
        final long raw = EcuScanner.lastClusterKm;
        if (raw <= 0) {
            toast("Сначала запустите «Глубокий поиск пробега» — нужно прочитать пробег с приборки.");
            return;
        }
        long off = ExtraStore.kmOffset(this, lastVin);
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        et.setText(String.valueOf(raw + off));
        new AlertDialog.Builder(this).setTitle("Поправить пробег в отчёте")
                .setMessage("Приборка показывает: " + raw + " км.\nВведите настоящий пробег — он попадёт только в отчёт этого приложения, в машину ничего не записывается.")
                .setView(et)
                .setPositiveButton("Сохранить", (d, w) -> {
                    try {
                        long real = Long.parseLong(et.getText().toString().trim());
                        ExtraStore.setKmOffset(this, lastVin, real - raw);
                        toast("Сохранено: " + real + " км");
                        refresh();
                    } catch (NumberFormatException e) {
                        toast("Введите число, например 259516");
                    }
                })
                .setNeutralButton("Сбросить", (d, w) -> {
                    ExtraStore.setKmOffset(this, lastVin, 0L);
                    refresh();
                })
                .setNegativeButton("Отмена", null).show();
    }

    private void editNote() {
        if (lastVin.isEmpty()) {
            toast("Сначала подключитесь к машине — заметка привязывается к VIN.");
            return;
        }
        EditText et = new EditText(this);
        et.setText(ExtraStore.note(this, lastVin));
        et.setHint("Например: царапина на двери, новый аккумулятор, сервис 12.11");
        et.setMinLines(3);
        new AlertDialog.Builder(this).setTitle("Заметка к машине").setView(et)
                .setPositiveButton("Сохранить", (d, w) -> {
                    ExtraStore.saveNote(this, lastVin, et.getText().toString().trim());
                    toast("Заметка сохранена. Она попадёт в отчёт.");
                })
                .setNegativeButton("Отмена", null).show();
    }

    /** 3.11: весь журнал — файлом (раньше — последние 60 000 символов текстом, остальное терялось). */
    private void shareLog() {
        try {
            shareFile(AppLog.copyForShare(getCacheDir()), "text/plain", "Журнал OBD Сканер");
        } catch (IOException e) {
            AppLog.logError("журнал файлом", e);
            toast("Журнал не сохранился в файл: " + e.getMessage());
        }
    }

    /**
     * 3.14.3 (владелец, скрин 14:58: экран подключения писал «Bluetooth выключен», хотя его уже включили): экран подключения
     * обновляется сам, когда Bluetooth включили, и при возврате в приложение.
     */
    private android.content.BroadcastReceiver btReceiver;

    private void watchBluetooth() {
        if (btReceiver != null) return;
        btReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent i) {
                int st = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1);
                AppLog.log("Bluetooth: состояние " + st);
                if ((st == BluetoothAdapter.STATE_ON || st == BluetoothAdapter.STATE_OFF) && stack.peek() == connectPage) refresh();
            }
        };
        android.content.IntentFilter f = new android.content.IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(btReceiver, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(btReceiver, f);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (stack.peek() == connectPage) refresh();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == 5 && stack.peek() == connectPage) refresh();
    }

    @Override
    protected void onDestroy() {
        if (btReceiver != null) {
            try {
                unregisterReceiver(btReceiver);
            } catch (RuntimeException e) {
                AppLog.log("Bluetooth: приёмник уже снят: " + e);
            }
        }
        liveRunning = false;
        engineStop = true;
        if (usbReceiver != null) {
            try {
                unregisterReceiver(usbReceiver);
            } catch (RuntimeException e) {
                AppLog.log("USB: приёмник уже снят: " + e);
            }
        }
        if (obd != null) obd.close();
        worker.shutdownNow();
        super.onDestroy();
    }
}
