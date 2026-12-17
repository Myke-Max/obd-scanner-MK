package pt.mkmedia.obdscanner;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * 3.19.0: пока работает мост, на экране — другая программа (AlfaOBD), а приложение в фоне. Android 14+ «замораживает» фоновые
 * приложения, и мост бы встал; служба переднего плана (уведомление «Мост работает») держит приложение живым. Сама ничего не
 * делает — мост в Bridge.
 */
public class BridgeService extends Service {
    static final int ID = 7002;
    static final String CH = "bridge";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CH, "Мост для другой программы", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Пока мост работает, приложение остаётся включённым в фоне");
                if (nm != null) nm.createNotificationChannel(ch);
                b = new Notification.Builder(this, CH);
            } else {
                b = new Notification.Builder(this);
            }
            Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE);
            Notification n = b.setSmallIcon(android.R.drawable.stat_sys_data_bluetooth).setContentTitle("Мост работает")
                    .setContentText("Команды программы записываются в журнал. Выключить — в приложении.").setOngoing(true)
                    .setContentIntent(pi).build();
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            else startForeground(ID, n);
            AppLog.log("Мост: служба переднего плана запущена");
        } catch (RuntimeException e) {
            AppLog.log("Мост: служба переднего плана не запустилась — Android может усыпить приложение в фоне: " + e);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
