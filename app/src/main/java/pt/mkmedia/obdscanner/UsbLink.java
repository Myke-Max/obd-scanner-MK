package pt.mkmedia.obdscanner;

import android.content.Context;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;

/**
 * 3.7: адаптер по USB-кабелю (через переходник OTG): ELM327 USB на чипах CH340, FTDI, CP210x, PL2303, OBDLink SX/EX.
 * Скорость порта у моделей разная — пробуются по очереди, пока адаптер не ответит на ATI.
 */
final class UsbLink implements Closeable {
    static final int[] BAUDS = {38400, 115200, 9600, 230400, 500000};

    private final UsbSerialPort port;
    private final StreamBuffer in = new StreamBuffer();
    private volatile boolean running = true;
    private Thread reader;

    private UsbLink(UsbSerialPort port) {
        this.port = port;
    }

    private void startReader() {
        reader = new Thread(() -> {
            byte[] b = new byte[512];
            while (running) {
                try {
                    int n = port.read(b, 200);
                    if (n > 0) in.push(b, n);
                } catch (IOException e) {
                    if (running) AppLog.log("USB: чтение прервано: " + e.getMessage());
                    in.closeBuffer();
                    return;
                }
            }
        }, "usb-read");
        reader.setDaemon(true);
        reader.start();
    }

    private final OutputStream out = new OutputStream() {
        private final java.io.ByteArrayOutputStream pending = new java.io.ByteArrayOutputStream();

        @Override
        public void write(int b) {
            pending.write(b);
        }

        @Override
        public void flush() throws IOException {
            byte[] all = pending.toByteArray();
            pending.reset();
            port.write(all, 1000);
        }
    };

    /** Отвечает ли адаптер на этой скорости (ждёт «>» после ATI). */
    private boolean answers() throws IOException {
        while (in.available() > 0) in.read();
        port.write("\rATI\r".getBytes("US-ASCII"), 500);
        long end = System.currentTimeMillis() + 1200;
        StringBuilder sb = new StringBuilder();
        while (System.currentTimeMillis() < end) {
            if (in.available() > 0) {
                int c = in.read();
                sb.append((char) c);
                if (c == '>') return sb.toString().replaceAll("[^A-Za-z0-9]", "").length() > 2;
            } else {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    static void connect(Context ctx, UsbSerialDriver driver, ObdConnection obd) throws IOException {
        UsbManager m = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        UsbDeviceConnection conn = m.openDevice(driver.getDevice());
        if (conn == null) throw new IOException("USB: нет разрешения на устройство");
        UsbSerialPort port = driver.getPorts().get(0);
        port.open(conn);
        UsbLink l = new UsbLink(port);
        try {
            try {
                port.setDTR(true);
                port.setRTS(true);
            } catch (IOException | UnsupportedOperationException ignored) {
                // не у всех чипов есть эти линии — адаптеру они не обязательны
            }
            l.startReader();
            int found = 0;
            for (int baud : BAUDS) {
                port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
                if (l.answers()) {
                    found = baud;
                    break;
                }
                AppLog.log("USB: на скорости " + baud + " адаптер не ответил");
            }
            if (found == 0) throw new IOException("USB: адаптер не ответил ни на одной скорости порта");
            AppLog.log("USB: " + driver.getClass().getSimpleName() + ", скорость " + found);
        } catch (IOException | RuntimeException e) {
            l.close();
            throw e;
        }
        obd.connectStreams("USB", l.in, l.out, l);
    }

    @Override
    public void close() {
        running = false;
        in.closeBuffer();
        try {
            port.close();
        } catch (IOException ignored) {
        }
    }
}
