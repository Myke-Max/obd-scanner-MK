package pt.mkmedia.obdscanner;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** «Гараж»: сохранённые машины (марка, модель, год, топливо, VIN) и выбранная сейчас. */
final class Garage {
    private Garage() {}

    static final class Car {
        String id, make = "", model = "", fuel = "", vin = "";
        /** 3.5: модель в базе OBDb (имя файла), "-" — «моей модели нет», "" — подобрать автоматически. */
        String obdb = "";
        int year;
        /** 3.8: объём двигателя, л (0 — не указан) — для нормы расхода воздуха в тесте двигателя. */
        double engineL;

        String title() {
            String t = (make + " " + model).trim();
            return t.isEmpty() ? "Машина без названия" : t;
        }

        String subtitle() {
            StringBuilder sb = new StringBuilder();
            if (year > 0) sb.append(year);
            if (!fuel.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(fuel);
            if (engineL > 0) sb.append(sb.length() > 0 ? " · " : "").append(String.format(java.util.Locale.ROOT, "%.1f л", engineL));
            if (!vin.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(vin);
            return sb.toString();
        }

        JSONObject json() throws org.json.JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("make", make);
            o.put("model", model);
            o.put("fuel", fuel);
            o.put("vin", vin);
            o.put("year", year);
            o.put("obdb", obdb);
            o.put("engineL", engineL);
            return o;
        }

        static Car from(JSONObject o) {
            Car c = new Car();
            c.id = o.optString("id", String.valueOf(System.nanoTime()));
            c.make = o.optString("make", "");
            c.model = o.optString("model", "");
            c.fuel = o.optString("fuel", "");
            c.vin = o.optString("vin", "");
            c.year = o.optInt("year", 0);
            c.obdb = o.optString("obdb", "");
            c.engineL = o.optDouble("engineL", 0);
            return c;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("garage", Context.MODE_PRIVATE);
    }

    static List<Car> all(Context c) {
        List<Car> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("cars", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(Car.from(a.getJSONObject(i)));
        } catch (Exception e) {
            AppLog.log("Гараж не прочитался: " + e);
        }
        return out;
    }

    private static void saveAll(Context c, List<Car> cars) {
        JSONArray a = new JSONArray();
        try {
            for (Car car : cars) a.put(car.json());
        } catch (Exception e) {
            AppLog.log("Гараж не сохранился: " + e);
            return;
        }
        prefs(c).edit().putString("cars", a.toString()).apply();
    }

    static void save(Context c, Car car) {
        List<Car> cars = all(c);
        boolean found = false;
        for (int i = 0; i < cars.size(); i++) {
            if (cars.get(i).id.equals(car.id)) {
                cars.set(i, car);
                found = true;
            }
        }
        if (!found) cars.add(car);
        saveAll(c, cars);
    }

    static void remove(Context c, String id) {
        List<Car> cars = all(c);
        for (int i = cars.size() - 1; i >= 0; i--) if (cars.get(i).id.equals(id)) cars.remove(i);
        saveAll(c, cars);
        if (id.equals(prefs(c).getString("current", ""))) prefs(c).edit().remove("current").apply();
    }

    static Car current(Context c) {
        String id = prefs(c).getString("current", "");
        for (Car car : all(c)) if (car.id.equals(id)) return car;
        return null;
    }

    static void setCurrent(Context c, String id) {
        prefs(c).edit().putString("current", id).apply();
    }

    /** Машина с этим VIN из гаража или null. */
    static Car byVin(Context c, String vin) {
        if (vin == null || vin.isEmpty()) return null;
        for (Car car : all(c)) if (vin.equalsIgnoreCase(car.vin)) return car;
        return null;
    }

    static Car newCar() {
        Car c = new Car();
        c.id = String.valueOf(System.currentTimeMillis());
        return c;
    }
}
