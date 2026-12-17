package pt.mkmedia.obdscanner;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

/**
 * 3.19.2: мост целиком без телефона — поддельный адаптер (отвечает как ELM327/OBDLink до «>») подключён к ObdConnection
 * потоками, мост включён, «другая программа» подключается к 127.0.0.1:35000 как AlfaOBD с адаптером WLAN и шлёт команды.
 */
public class BridgeTest {
    /** Поддельный адаптер: читает команды до \r, отвечает как ELM327. */
    private static void fakeAdapter(InputStream fromApp, OutputStream toApp) {
        Thread t = new Thread(() -> {
            StringBuilder cmd = new StringBuilder();
            try {
                int c;
                while ((c = fromApp.read()) >= 0) {
                    if (c != '\r') {
                        cmd.append((char) c);
                        continue;
                    }
                    String q = cmd.toString().trim().toUpperCase();
                    cmd.setLength(0);
                    String a;
                    if (q.equals("ATI") || q.equals("ATZ")) a = "ELM327 v1.4b";
                    else if (q.equals("STI")) a = "STN2255 v5.6.19";
                    else if (q.equals("0100")) a = "41 00 BE 3F A8 13";
                    else if (q.equals("ATDPN")) a = "A6";
                    else if (q.equals("22F190")) a = "62 F1 90 5A 46 41";
                    else if (q.startsWith("AT")) a = "OK";
                    else a = "NO DATA";
                    toApp.write((a + "\r\r>").getBytes("US-ASCII"));
                    toApp.flush();
                }
            } catch (Exception ignored) {
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static String readTillPrompt(InputStream in, long ms) throws Exception {
        StringBuilder sb = new StringBuilder();
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (in.available() > 0) {
                int c = in.read();
                if (c == '>') return sb.toString();
                sb.append((char) c);
            } else {
                Thread.sleep(5);
            }
        }
        return sb.toString();
    }

    @Test
    public void programTalksToAdapterThroughBridge() throws Exception {
        LiveRelay.disabled = true;
        // адаптер — на сокете (трубы Java привязаны к потоку-читателю, а мост читает адаптер из своего потока)
        java.net.ServerSocket fake = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
        Thread acc = new Thread(() -> {
            try {
                Socket a = fake.accept();
                fakeAdapter(a.getInputStream(), a.getOutputStream());
            } catch (Exception ignored) {
            }
        });
        acc.start();
        Socket link = new Socket("127.0.0.1", fake.getLocalPort());
        acc.join(3000);
        ObdConnection obd = new ObdConnection();
        obd.connectStreams("Тест", link.getInputStream(), link.getOutputStream(), link);
        assertTrue("адаптер не отвечает при подключении", obd.carResponding);

        CountDownLatch done = new CountDownLatch(1);
        Bridge.start(obd, why -> done.countDown());
        Socket s = null;
        for (int i = 0; i < 50 && s == null; i++) {
            try {
                s = new Socket(Bridge.HOST, Bridge.PORT);
            } catch (Exception e) {
                Thread.sleep(100);
            }
        }
        assertTrue("мост не принял подключение на 127.0.0.1:35000", s != null);
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();
        String[][] talk = {{"ATZ", "ELM327"}, {"STI", "STN2255"}, {"ATSP6", "OK"}, {"22F190", "62 F1 90"}};
        for (String[] t : talk) {
            out.write((t[0] + "\r").getBytes("US-ASCII"));
            out.flush();
            String r = readTillPrompt(in, 3000);
            assertTrue(t[0] + " → " + r, r.contains(t[1]));
        }
        for (int i = 0; i < 20 && Bridge.commands < talk.length; i++) Thread.sleep(50);
        assertTrue("записано команд: " + Bridge.commands, Bridge.commands == talk.length);
        assertTrue(Bridge.clientOn);
        s.close();
        Bridge.stop();
        assertTrue("мост не выключился", done.await(5, TimeUnit.SECONDS));
        assertFalse(Bridge.running);
        // после моста соединение снова наше: адаптер отвечает приложению
        obd.reinit();
        assertTrue(obd.carResponding);
    }
}
