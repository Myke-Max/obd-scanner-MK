package pt.mkmedia.obdscanner;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Поддельный адаптер для автотестов: отвечает как адаптер ELM327/STN с настоящей машиной (ATH0, ATS0 — без пробелов).
 * Ответы задаются тестом: для текущего заголовка (ATSH …) или для любого. Неизвестная команда — «NO DATA».
 * AT/ST-команды — «OK» (кроме заданных тестом).
 */
class FakeObd extends ObdConnection {
    final Map<String, String> any = new HashMap<>();       // команда → ответ (при любом заголовке)
    final Map<String, String> byHeader = new HashMap<>();  // "заголовок|команда" → ответ
    final List<String> sent = new ArrayList<>();
    String header = "7DF";

    FakeObd() {
        LiveRelay.disabled = true;
    }

    FakeObd on(String cmd, String answer) {
        any.put(norm(cmd), answer);
        return this;
    }

    FakeObd on(String hdr, String cmd, String answer) {
        byHeader.put(norm(hdr) + "|" + norm(cmd), answer);
        return this;
    }

    private static String norm(String s) {
        return s.replace(" ", "").toUpperCase(Locale.ROOT);
    }

    @Override
    public synchronized String monitor(String cmd, int durationMs) {
        sent.add(cmd.replace(" ", ""));
        return "";
    }

    @Override
    public synchronized String send(String cmd, int timeoutMs) {
        String c = norm(cmd);
        sent.add(c);
        if (c.startsWith("ATSH")) {
            header = c.substring(4);
            return "OK";
        }
        String h = byHeader.get(header + "|" + c);
        if (h != null) return h;
        String a = any.get(c);
        if (a != null) return a;
        if (c.equals("ATFI")) return "BUS INIT: ...ERROR";      // блок по этому адресу не отвечает
        if (c.startsWith("STIFI")) return "NO DATA";
        if (c.startsWith("AT") || c.startsWith("ST")) return "OK";
        return "NO DATA";
    }
}
