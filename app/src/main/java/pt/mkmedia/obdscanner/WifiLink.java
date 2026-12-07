package pt.mkmedia.obdscanner;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * 3.7: Wi‑Fi адаптер (обычно 192.168.0.10, порт 35000). У такого Wi‑Fi нет интернета, и Android может слать данные
 * через мобильную сеть — поэтому соединение привязывается именно к Wi‑Fi.
 */
final class WifiLink {
    private WifiLink() {}

    static void connect(Context ctx, ObdConnection obd, String host, int port) throws IOException {
        Socket s = new Socket();
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network wifi = null;
            if (cm != null) {
                for (Network n : cm.getAllNetworks()) {
                    NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                    if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = n;
                }
            }
            if (wifi == null) throw new IOException("Телефон не подключён к Wi‑Fi адаптера (сеть обычно называется OBDII, WiFi_OBDII, V-LINK)");
            wifi.bindSocket(s);
            s.connect(new InetSocketAddress(host, port), 8000);
            s.setTcpNoDelay(true);
        } catch (IOException e) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
            throw e;
        }
        obd.connectStreams("Wi‑Fi", s.getInputStream(), s.getOutputStream(), s);
    }
}
