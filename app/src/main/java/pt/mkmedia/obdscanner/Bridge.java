package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 3.19.0 (владелец: «есть приложение для записи журнала Bluetooth, чтобы не возиться с меню разработчика?» — без root такого
 * нет; «делай мост»): приложение притворяется адаптером Wi‑Fi на самом телефоне (127.0.0.1, порт 35000 — обычный порт адаптеров
 * ELM327 Wi‑Fi). AlfaOBD (интерфейс «ELM327 WLAN», адрес и порт в настройках — alfaobd.com/androidhelp.html) или Car Scanner
 * подключаются к нему, а приложение передаёт их команды в настоящий адаптер по Bluetooth и ответы обратно как есть
 * (ObdConnection.bridge) и пишет всё в журнал: «Мост → команда», «Мост ← ответ». Так записывается, что делает программа
 * (сброс сервиса, выжиг и т. п.), — потом это можно повторить в приложении. Сам мост в машину ничего не пишет.
 */
final class Bridge {
    private Bridge() {}

    static final int PORT = 35000;
    static final String HOST = "127.0.0.1";

    static volatile boolean running;
    static volatile boolean clientOn;
    static volatile int commands, sessions;
    static volatile String last = "";
    static volatile String state = "";
    private static volatile ServerSocket server;
    private static volatile Socket client;
    private static volatile AtomicBoolean clientStop;

    interface Done {
        void finished(String why);
    }

    /** Запустить мост (в своём потоке). done — когда мост остановлен (кнопкой, из-за ошибки или потери адаптера). */
    static synchronized void start(ObdConnection obd, Done done) {
        if (running) return;
        running = true;
        commands = 0;
        sessions = 0;
        last = "";
        state = "Мост включён — жду программу на " + HOST + ":" + PORT;
        new Thread(() -> {
            String why = "Мост выключен.";
            try (ServerSocket ss = new ServerSocket(PORT, 1, InetAddress.getByName(HOST))) {
                server = ss;
                AppLog.log("Мост: включён, жду программу на " + HOST + ":" + PORT);
                while (running) {
                    Socket s;
                    try {
                        s = ss.accept();
                    } catch (IOException e) {
                        if (running) why = "Мост остановлен: " + e.getMessage();
                        break;
                    }
                    client = s;
                    sessions++;
                    clientOn = true;
                    state = "Программа подключилась (" + sessions + "-й раз)";
                    AppLog.log("Мост: программа подключилась (" + sessions + "-й раз)");
                    AtomicBoolean stop = new AtomicBoolean(false);
                    clientStop = stop;
                    try {
                        s.setTcpNoDelay(true);
                        obd.bridge(s.getInputStream(), s.getOutputStream(), stop, new ObdConnection.BridgeLog() {
                            @Override
                            public void command(String cmd) {
                                commands++;
                                last = cmd;
                                AppLog.log("Мост → " + cmd);
                            }

                            @Override
                            public void response(String text) {
                                String t = text.replace("\r\n", "\r").replace('\n', '\r').trim().replace("\r", " | ");
                                AppLog.log("Мост ← " + (t.isEmpty() ? "(пусто)" : t));
                            }

                            @Override
                            public void note(String text) {
                                AppLog.log("Мост: " + text);
                            }
                        });
                    } catch (IOException e) {
                        why = "Связь с адаптером потеряна: " + e.getMessage();
                        AppLog.log("Мост: " + why);
                        running = false;
                    } finally {
                        clientOn = false;
                        clientStop = null;
                        try {
                            s.close();
                        } catch (IOException ignored) {
                        }
                        client = null;
                    }
                    if (running) {
                        state = "Программа отключилась — жду снова (команд записано " + commands + ")";
                        AppLog.log("Мост: программа отключилась, команд всего " + commands);
                    }
                }
            } catch (IOException e) {
                why = String.format(Locale.ROOT, "Мост не запустился: порт %d занят или недоступен (%s).", PORT, e.getMessage());
                AppLog.log(why);
            } finally {
                server = null;
                running = false;
                clientOn = false;
                state = why;
                AppLog.log("Мост: выключен. Подключений " + sessions + ", команд " + commands);
                done.finished(why);
            }
        }, "bridge").start();
    }

    /** Остановить мост: закрыть подключение программы и сервер. */
    static void stop() {
        running = false;
        AtomicBoolean st = clientStop;
        if (st != null) st.set(true);
        Socket c = client;
        if (c != null) {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }
        ServerSocket ss = server;
        if (ss != null) {
            try {
                ss.close();
            } catch (IOException ignored) {
            }
        }
    }
}
