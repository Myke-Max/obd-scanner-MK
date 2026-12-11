package pt.mkmedia.obdscanner;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 3.10: напоминания о сервисе для машины из гаража: что когда меняли (пробег и дата) и через сколько менять снова.
 * Сроки по умолчанию — ориентир, их поставил ассистент (не регламент марки); у каждой машины свои — сверить с сервисной
 * книжкой и поправить. 3.12.3: у дизеля 1.3 MultiJet (Fiat и машины с тем же мотором) вместо «Ремень ГРМ» — «Цепь ГРМ»:
 * у этого мотора привод распредвала цепью (fiatforum, Autodoc; инструкция Fiat Punto — замена ремня «кроме 1.3 Multijet»;
 * Википедия «Fiat JTD»: тот же мотор — Opel/Vauxhall 1.3 CDTI, Suzuki 1.3 DDiS). Срока замены цепи у Fiat нет — без срока.
 */
final class ServicePlan {
    private ServicePlan() {}

    static final long DAY = 24L * 3600 * 1000;

    static final class Item {
        String key, name;
        int everyKm, everyMonths;   // 0 — не по этому признаку
        long lastKm = -1, lastTime = 0;   // -1/0 — не указано

        Item(String key, String name, int km, int months) {
            this.key = key;
            this.name = name;
            this.everyKm = km;
            this.everyMonths = months;
        }

        boolean set() {
            return lastKm >= 0 || lastTime > 0;
        }

        /** Сколько км осталось (отрицательное — просрочено) или Long.MAX_VALUE, если не считается. */
        long kmLeft(long nowKm) {
            if (everyKm <= 0 || lastKm < 0 || nowKm < 0) return Long.MAX_VALUE;
            return lastKm + everyKm - nowKm;
        }

        /** Сколько дней осталось или Long.MAX_VALUE. */
        long daysLeft(long now) {
            if (everyMonths <= 0 || lastTime <= 0) return Long.MAX_VALUE;
            return (lastTime + everyMonths * 30L * DAY - now) / DAY;
        }

        /** 0 — просрочено, 1 — скоро (меньше 1000 км или 30 дней), 2 — в порядке, -1 — нет данных. */
        int state(long nowKm, long now) {
            if (!set()) return -1;
            long k = kmLeft(nowKm), d = daysLeft(now);
            if (k == Long.MAX_VALUE && d == Long.MAX_VALUE) return -1;
            if (k <= 0 || d <= 0) return 0;
            if (k < 1000 || d < 30) return 1;
            return 2;
        }

        String status(long nowKm, long now) {
            if (!set()) return "не указано, когда меняли";
            long k = kmLeft(nowKm), d = daysLeft(now);
            List<String> parts = new ArrayList<>();
            if (k != Long.MAX_VALUE) parts.add(k <= 0 ? "просрочено на " + fmt(-k) + " км" : "через " + fmt(k) + " км");
            if (d != Long.MAX_VALUE) parts.add(d <= 0 ? "просрочено на " + months(-d) : "через " + months(d));
            if (parts.isEmpty()) return nowKm < 0 && lastKm >= 0 ? "укажите текущий пробег" : "не указано, когда меняли";
            return String.join(" или ", parts);
        }
    }

    static String fmt(long km) {
        return String.format(Locale.ROOT, "%,d", km).replace(',', ' ');
    }

    static String months(long days) {
        if (days < 45) return days + " дн.";
        return Math.round(days / 30.0) + " мес.";
    }

    /** Марки, у которых дизель 1.3 — мотор Fiat 1.3 MultiJet (Википедия «Fiat JTD»). */
    static final String MJ13_MAKES = "Fiat|Abarth|Alfa Romeo|Lancia|Opel|Vauxhall|Suzuki|Ram";

    /** Дизель 1.3 MultiJet: ГРМ на цепи. Объём не указан — не знаем, ремень оставляем. */
    static boolean chainMj13(Garage.Car car) {
        return car != null && car.fuel != null && car.fuel.startsWith("Дизель") && car.make != null
                && car.make.matches(MJ13_MAKES) && car.engineL >= 1.2 && car.engineL <= 1.35;
    }

    static List<Item> defaults(Garage.Car car) {
        List<Item> l = defaults(car == null ? null : car.fuel);
        if (chainMj13(car)) {
            for (int k = 0; k < l.size(); k++) {
                if (l.get(k).key.equals("belt")) l.set(k, new Item("chain", "Цепь ГРМ (1.3 MultiJet — цепь, срока замены у Fiat нет; слушать на холодном пуске)", 0, 0));
            }
        }
        return l;
    }

    static List<Item> defaults(String fuel) {
        boolean diesel = fuel != null && fuel.startsWith("Дизель");
        boolean electric = fuel != null && fuel.startsWith("Электро");
        List<Item> l = new ArrayList<>();
        if (!electric) {
            l.add(new Item("oil", "Масло и масляный фильтр", 15000, 12));
            l.add(new Item("air", "Воздушный фильтр", 30000, 24));
            l.add(new Item("fuel", "Топливный фильтр", diesel ? 30000 : 60000, diesel ? 24 : 48));
            if (!diesel) l.add(new Item("plugs", "Свечи зажигания", 60000, 48));
            l.add(new Item("belt", "Ремень ГРМ (если ремень, а не цепь)", 120000, 72));
        }
        l.add(new Item("cabin", "Салонный фильтр", 15000, 12));
        l.add(new Item("brake", "Тормозная жидкость", 0, 24));
        l.add(new Item("coolant", "Охлаждающая жидкость", 0, 60));
        return l;
    }

    static final class Plan {
        long nowKm = -1;
        final List<Item> items = new ArrayList<>();

        /** Самое срочное: {название, состояние} или null. */
        Item nearest(long now) {
            Item best = null;
            long bestScore = Long.MAX_VALUE;
            for (Item i : items) {
                if (i.state(nowKm, now) < 0) continue;
                long score = Math.min(i.kmLeft(nowKm) == Long.MAX_VALUE ? Long.MAX_VALUE : i.kmLeft(nowKm) / 30,   // ≈30 км в день
                        i.daysLeft(now));
                if (score < bestScore) {
                    bestScore = score;
                    best = i;
                }
            }
            return best;
        }
    }

    static Plan load(Context c, Garage.Car car) {
        Plan p = new Plan();
        p.items.addAll(defaults(car));
        String raw = c.getSharedPreferences("obd_service", Context.MODE_PRIVATE).getString("plan_" + car.id, "");
        if (raw.isEmpty()) return p;
        try {
            JSONObject o = new JSONObject(raw);
            p.nowKm = o.optLong("nowKm", -1);
            JSONArray a = o.optJSONArray("items");
            for (int k = 0; a != null && k < a.length(); k++) {
                JSONObject j = a.getJSONObject(k);
                for (Item i : p.items) {
                    if (!i.key.equals(j.optString("key"))) continue;
                    i.everyKm = j.optInt("km", i.everyKm);
                    i.everyMonths = j.optInt("mo", i.everyMonths);
                    i.lastKm = j.optLong("lastKm", -1);
                    i.lastTime = j.optLong("lastTime", 0);
                }
            }
        } catch (Exception e) {
            AppLog.log("Напоминания о сервисе не прочитались: " + e);
        }
        return p;
    }

    static void save(Context c, Garage.Car car, Plan p) {
        try {
            JSONObject o = new JSONObject();
            o.put("nowKm", p.nowKm);
            JSONArray a = new JSONArray();
            for (Item i : p.items) {
                JSONObject j = new JSONObject();
                j.put("key", i.key);
                j.put("km", i.everyKm);
                j.put("mo", i.everyMonths);
                j.put("lastKm", i.lastKm);
                j.put("lastTime", i.lastTime);
                a.put(j);
            }
            o.put("items", a);
            c.getSharedPreferences("obd_service", Context.MODE_PRIVATE).edit().putString("plan_" + car.id, o.toString()).apply();
        } catch (Exception e) {
            AppLog.log("Напоминания о сервисе не сохранились: " + e);
        }
    }
}
