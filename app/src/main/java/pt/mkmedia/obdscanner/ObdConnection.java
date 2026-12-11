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
            can = ObdParser.isCanProtocol(send("ATDPN", 1500));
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

    public synchronized String send(String cmd, int timeoutMs) throws IOException {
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

    public void close() {
        AppLog.log("Соединение закрыто");
        try {
            if (link != null) link.close();
            else if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
    }
}
