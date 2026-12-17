package pt.mkmedia.obdscanner;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.UUID;

/**
 * Соединение с адаптером ELM327/STN. 3.7: Bluetooth (обычный), Bluetooth LE, Wi‑Fi и USB — у каждого свои потоки,
 * дальше всё одинаково (команды AT/ST, ответ до «>»).
 */
public class ObdConnection {
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private BluetoothSocket socket;
    private InputStream in;
    private OutputStream out;
    private Closeable link;
    /** Как подключён адаптер: «Bluetooth», «Bluetooth LE», «Wi‑Fi», «USB». */
    public String transport = "Bluetooth";
    /** 3.7: что умеет адаптер (проверено после подключения); null — не проверялся. */
    public volatile AdapterProbe.Info info;

    public boolean can = true;
    /**
     * 3.13.6 (журнал Doblò 15.12: протокол A7 — CAN 29/500, на «ATSH 7DF» и «7E0» машина молчит): машина сама на CAN
     * с 29-битными адресами. Тогда 11-битные адреса в командах адаптеру заменяются на 29-битные по ISO 15765-4:
     * общий 7DF → 18 DB 33 F1, двигатель 7E0/7E8 → 18 DA 10 F1 / 18 DA F1 10, коробка 7E1/7E9 → 18 DA 18 F1 / 18 DA F1 18.
     */
    public volatile boolean can29 = false;
    public boolean carResponding = false;
    /** Писать ли каждый запрос и ответ в журнал (в живых данных отключаем, чтобы не засорять). */

    /** Подключается и настраивает адаптер. */
    public void connect(BluetoothDevice device) throws IOException {
        try {
            connectInner(device);
        } catch (IOException | RuntimeException e) {
            close(); // иначе при повторной попытке адаптер часто отвечает «занято»
            throw e;
        }
    }

    private void connectInner(BluetoothDevice device) throws IOException {
        AppLog.log("Подключение к " + device.getName() + " " + device.getAddress());
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter != null) adapter.cancelDiscovery();
        socket = openSocket(device);
        AppLog.log("Bluetooth-соединение установлено");
        in = socket.getInputStream();
        out = socket.getOutputStream();
        link = socket;
        transport = "Bluetooth";
        init();
    }

    /** 3.7: подключение по готовым потокам (Bluetooth LE, Wi‑Fi, USB). */
    public void connectStreams(String transport, InputStream in, OutputStream out, Closeable link) throws IOException {
        this.transport = transport;
        this.in = in;
        this.out = out;
        this.link = link;
        AppLog.log("Подключение: " + transport);
        try {
            init();
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    /** Настройка адаптера и первый запрос к машине. */
    private void init() throws IOException {
        send("ATZ", 4000);
        send("ATE0", 1500);
        send("ATL0", 1500);
        send("ATS0", 1500);
        send("ATH0", 1500);
        send("ATSP0", 1500);

        // Первый запрос — адаптер ищет, на каком языке говорит машина (до ~10 секунд).
        String raw = send("0100", 12000);
        List<Integer> d = ObdParser.findData(raw, 1, 0x00);
        carResponding = d != null;
        if (carResponding) {
            String dpn = send("ATDPN", 1500);
            can = ObdParser.isCanProtocol(dpn);
            can29 = is29(dpn);
            if (can29) AppLog.log("Машина на CAN с 29-битными адресами: 7DF/7E0 будут заменяться на 18DB33F1/18DA10F1");
        }
        AppLog.log("Машина отвечает: " + carResponding + ", CAN: " + can);
    }

    /**
     * Bluetooth-соединение тремя способами по очереди: обычный, без шифрования, напрямую канал 1.
     * На части телефонов и адаптеров (журнал 06.12: OBDLink MX+, «read failed, socket might closed»)
     * первый способ отклоняется, а следующий проходит. Каждая неудача — в журнал.
     */
    private BluetoothSocket openSocket(BluetoothDevice device) throws IOException {
        IOException last = null;
        for (int way = 1; way <= 3; way++) {
            BluetoothSocket s = null;
            try {
                if (way == 1) s = device.createRfcommSocketToServiceRecord(SPP);
                else if (way == 2) s = device.createInsecureRfcommSocketToServiceRecord(SPP);
                else s = (BluetoothSocket) device.getClass()
                            .getMethod("createRfcommSocket", int.class).invoke(device, 1);
                s.connect();
                if (way > 1) AppLog.log("Bluetooth: подключился способом " + way);
                return s;
            } catch (IOException e) {
                last = e;
                AppLog.log("Bluetooth: способ " + way + " не прошёл: " + e.getMessage());
            } catch (ReflectiveOperationException | RuntimeException e) {
                last = new IOException(e.toString(), e);
                AppLog.log("Bluetooth: способ " + way + " недоступен: " + e);
            }
            if (s != null) {
                try {
                    s.close();
                } catch (IOException ignored) {
                }
            }
        }
        throw last;
    }

    /** Ответ на ATDPN — CAN с 29-битными адресами (протокол 7 или 9)? */
    static boolean is29(String dpn) {
        String d = dpn == null ? "" : dpn.replace(">", "").replaceAll("\\s", "").replace("A", "");
        return d.equals("7") || d.equals("9");
    }

    /** 3.13.6: 11-битный адрес в команде адаптеру → 29-битный (ISO 15765-4). Остальное — как есть. */
    static String to29(String cmd) {
        String c = cmd.replaceAll("\\s", "").toUpperCase(java.util.Locale.ROOT);
        switch (c) {
            case "ATSH7DF": return "ATSH DB33F1";
            case "ATSH7E0": return "ATSH DA10F1";
            case "ATSH7E1": return "ATSH DA18F1";
            case "ATCRA7E8": return "ATCRA 18DAF110";
            case "ATCRA7E9": return "ATCRA 18DAF118";
            case "ATFCSH7E0": return "ATFCSH 18DA10F1";
            case "ATFCSH7E1": return "ATFCSH 18DA18F1";
            default: return cmd;
        }
    }

    public synchronized String send(String cmd, int timeoutMs) throws IOException {
        if (can29) cmd = to29(cmd);
        while (in.available() > 0) in.read();
        AppLog.log("→ " + cmd);   // 3.11 (владелец: «всё, что приложение получило, — в журнал»): каждый запрос и ответ, всегда
        out.write((cmd + "\r").getBytes("US-ASCII"));
        out.flush();
        StringBuilder sb = new StringBuilder();
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (in.available() > 0) {
                int c = in.read();
                if (c < 0) throw new IOException("Соединение закрыто");
                if (c == '>') break;
                sb.append((char) c);
            } else {
                try {
                    Thread.sleep(15);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Прервано");
                }
            }
        }
        String resp = sb.toString().trim().replace("\r", " | ").replace("\n", " | ");
        AppLog.log("← " + (resp.isEmpty() ? "(нет ответа за " + timeoutMs + " мс)" : resp));
        return sb.toString();
    }

    /**
     * 3.17.2: прослушка шины (ATMA / STMA): команда, durationMs чтения всего, что адаптер выводит, потом любой символ — адаптер
     * останавливается (документация ELM327: «monitoring continues until any character is received») — и ждём «>».
     * Только чтение: адаптер в этом режиме сам ничего не посылает в машину.
     */
    /** 3.19.0: настроить адаптер заново (после моста другая программа могла поменять протокол, заголовки, эхо). */
    public synchronized void reinit() throws IOException {
        if (in == null || out == null) return;
        init();
    }

    /**
     * 3.19.0 (владелец: «чтобы не возиться с меню разработчика»): мост — байты другой программы (AlfaOBD, Car Scanner), которая
     * подключилась к приложению как к адаптеру Wi‑Fi, идут в адаптер как есть, ответы адаптера — обратно как есть. Каждая команда
     * и ответ (до «>») — в журнал через log. Пока мост работает, соединение занято только им (метод держит блокировку соединения).
     * Кончается, когда программа отключилась, stop поднят или связь с адаптером пропала.
     */
    public synchronized void bridge(InputStream cin, OutputStream cout, java.util.concurrent.atomic.AtomicBoolean stop, BridgeLog log) throws IOException {
        if (in == null || out == null) throw new IOException("адаптер не подключён");
        while (in.available() > 0) in.read();
        final OutputStream aout = out;
        Thread up = new Thread(() -> {
            byte[] buf = new byte[512];
            StringBuilder cmd = new StringBuilder();
            try {
                int n;
                while (!stop.get() && (n = cin.read(buf)) > 0) {
                    aout.write(buf, 0, n);
                    aout.flush();
                    for (int i = 0; i < n; i++) {
                        char ch = (char) (buf[i] & 0xFF);
                        if (ch == '\r' || ch == '\n') {
                            if (cmd.length() > 0) log.command(cmd.toString().trim());
                            cmd.setLength(0);
                        } else if (cmd.length() < 300) {
                            cmd.append(ch);
                        }
                    }
                }
            } catch (IOException e) {
                if (!stop.get()) log.note("программа: " + e.getMessage());
            } finally {
                stop.set(true);
            }
        }, "bridge-up");
        up.start();
        StringBuilder resp = new StringBuilder();
        byte[] b = new byte[1024];
        try {
            while (!stop.get()) {
                int avail = in.available();
                if (avail <= 0) {
                    Thread.sleep(3);
                    continue;
                }
                int n = in.read(b, 0, Math.min(avail, b.length));
                if (n < 0) throw new IOException("Соединение с адаптером закрыто");
                try {
                    cout.write(b, 0, n);
                    cout.flush();
                } catch (IOException e) {
                    break;   // программа отключилась
                }
                for (int i = 0; i < n; i++) {
                    char ch = (char) (b[i] & 0xFF);
                    if (ch == '>') {
                        log.response(resp.toString());
                        resp.setLength(0);
                    } else if (resp.length() < 4000) {
                        resp.append(ch);
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            stop.set(true);
            if (resp.length() > 0) log.response(resp.toString());
            try {
                cin.close();
            } catch (IOException ignored) {
            }
            try {
                up.join(1500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** 3.19.0: куда мост пишет команды и ответы. */
    public interface BridgeLog {
        void command(String cmd);

        void response(String text);

        void note(String text);
    }

    public synchronized String monitor(String cmd, int durationMs) throws IOException {
        while (in.available() > 0) in.read();
        AppLog.log("→ " + cmd + " (слушаю " + durationMs + " мс)");
        out.write((cmd + "\r").getBytes("US-ASCII"));
        out.flush();
        StringBuilder sb = new StringBuilder();
        long end = System.currentTimeMillis() + durationMs;
        try {
            while (System.currentTimeMillis() < end && sb.length() < 600000) {
                if (in.available() > 0) {
                    int c = in.read();
                    if (c < 0) throw new IOException("Соединение закрыто");
                    sb.append((char) c);
                } else {
                    Thread.sleep(10);
                }
            }
            out.write("\r".getBytes("US-ASCII"));
            out.flush();
            long stop = System.currentTimeMillis() + 3000;
            while (System.currentTimeMillis() < stop) {
                if (in.available() > 0) {
                    int c = in.read();
                    if (c < 0 || c == '>') break;
                    sb.append((char) c);
                } else {
                    Thread.sleep(10);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Прервано");
        }
        AppLog.log("← прослушка: " + sb.length() + " знаков");
        return sb.toString();
    }

    public void close() {
        AppLog.log("Соединение закрыто");
        try {
            if (link != null) link.close();
            else if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
    }
}
