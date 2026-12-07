package pt.mkmedia.obdscanner;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 3.7: адаптер Bluetooth LE (iCar Pro BLE, vLinker MC+/BM+, Carista, OBDLink CX и т.п.). У разных моделей свои номера
 * служб, поэтому служба выбирается сама: первая нестандартная, где есть характеристика для уведомлений и для записи.
 */
@SuppressLint("MissingPermission")
final class BleLink implements Closeable {
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final StreamBuffer in = new StreamBuffer();
    private final Semaphore writeDone = new Semaphore(0);
    private final CountDownLatch ready = new CountDownLatch(1);
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic rx, tx;
    private volatile String error;
    private volatile int mtu = 23;
    private boolean noResponse;

    private BleLink() {}

    private static boolean standardService(UUID u) {
        String s = u.toString().toLowerCase();
        // общие службы Bluetooth: доступ, атрибуты, сведения об устройстве, батарея
        return s.startsWith("00001800-") || s.startsWith("00001801-") || s.startsWith("0000180a-") || s.startsWith("0000180f-");
    }

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                AppLog.log("Bluetooth LE: соединение есть, ищу службы");
                if (!g.requestMtu(185)) g.discoverServices();
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                if (ready.getCount() > 0) error = "адаптер разорвал соединение (код " + status + ")";
                in.closeBuffer();
                ready.countDown();
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int m, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = m;
            g.discoverServices();
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            for (BluetoothGattService s : g.getServices()) {
                if (standardService(s.getUuid())) continue;
                BluetoothGattCharacteristic n = null, w = null;
                for (BluetoothGattCharacteristic ch : s.getCharacteristics()) {
                    int p = ch.getProperties();
                    if (n == null && (p & (BluetoothGattCharacteristic.PROPERTY_NOTIFY | BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0) n = ch;
                    if (w == null && (p & (BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0) w = ch;
                }
                if (n != null && w != null) {
                    rx = n;
                    tx = w;
                    noResponse = (w.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0;
                    AppLog.log("Bluetooth LE: служба " + s.getUuid() + ", чтение " + n.getUuid() + ", запись " + w.getUuid());
                    break;
                }
            }
            if (rx == null) {
                error = "у устройства нет службы для обмена данными — это не OBD-адаптер или он не поддерживает Bluetooth LE";
                ready.countDown();
                return;
            }
            g.setCharacteristicNotification(rx, true);
            BluetoothGattDescriptor d = rx.getDescriptor(CCCD);
            if (d == null) {
                ready.countDown();
                return;
            }
            byte[] v = (rx.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                    ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;
            d.setValue(v);
            if (!g.writeDescriptor(d)) ready.countDown();
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) AppLog.log("Bluetooth LE: уведомления не включились, код " + status);
            ready.countDown();
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] value) {
            in.push(value, value.length);   // Android 13+
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] v = ch.getValue();       // Android до 13
            if (v != null) in.push(v, v.length);
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
            writeDone.release();
        }
    };

    private final OutputStream out = new OutputStream() {
        private final java.io.ByteArrayOutputStream pending = new java.io.ByteArrayOutputStream();

        @Override
        public void write(int b) {
            pending.write(b);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void flush() throws IOException {
            byte[] all = pending.toByteArray();
            pending.reset();
            int chunk = Math.max(20, mtu - 3);
            for (int i = 0; i < all.length; i += chunk) {
                byte[] part = java.util.Arrays.copyOfRange(all, i, Math.min(all.length, i + chunk));
                tx.setWriteType(noResponse ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                tx.setValue(part);
                writeDone.drainPermits();
                if (!gatt.writeCharacteristic(tx)) throw new IOException("Bluetooth LE: запись не принята");
                try {
                    // без подтверждения — короткая пауза, чтобы следующий кусок не потерялся
                    if (!writeDone.tryAcquire(noResponse ? 60 : 2000, TimeUnit.MILLISECONDS) && !noResponse) throw new IOException("Bluetooth LE: адаптер не подтвердил запись");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Прервано");
                }
            }
        }
    };

    static void connect(Context ctx, BluetoothDevice dev, ObdConnection obd) throws IOException {
        BleLink l = new BleLink();
        AppLog.log("Bluetooth LE: подключение к " + dev.getName() + " " + dev.getAddress());
        l.gatt = dev.connectGatt(ctx, false, l.cb, BluetoothDevice.TRANSPORT_LE);
        try {
            if (!l.ready.await(15, TimeUnit.SECONDS)) l.error = "адаптер не ответил за 15 секунд";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            l.error = "прервано";
        }
        if (l.error != null || l.rx == null) {
            l.close();
            throw new IOException("Bluetooth LE: " + (l.error != null ? l.error : "служба не найдена"));
        }
        obd.connectStreams("Bluetooth LE", l.in, l.out, l);
    }

    @Override
    public void close() {
        in.closeBuffer();
        if (gatt != null) {
            gatt.disconnect();
            gatt.close();
        }
    }
}
