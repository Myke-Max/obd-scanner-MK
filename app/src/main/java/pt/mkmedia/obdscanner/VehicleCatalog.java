package pt.mkmedia.obdscanner;

import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Марки и модели для ручного выбора машины и расшифровка VIN (марка — по первым знакам, год — по 10-му знаку). */
final class VehicleCatalog {
    private VehicleCatalog() {}

    static final Map<String, String[]> MODELS = new LinkedHashMap<>();

    private static void m(String make, String... models) {
        MODELS.put(make, models);
    }

    static {
        m("Alfa Romeo", "147", "156", "159", "Giulietta", "MiTo", "Giulia", "Stelvio", "Tonale");
        m("Audi", "A1", "A2", "A3", "A4", "A5", "A6", "A7", "A8", "Q2", "Q3", "Q5", "Q7", "Q8", "TT", "e-tron");
        m("BMW", "1 серия", "2 серия", "3 серия", "4 серия", "5 серия", "6 серия", "7 серия", "X1", "X2", "X3", "X4", "X5", "X6", "Z4", "i3");
        m("Chevrolet", "Aveo", "Captiva", "Cruze", "Spark", "Lacetti", "Orlando");
        m("Citroën", "C1", "C2", "C3", "C3 Aircross", "C4", "C4 Picasso", "C5", "C5 Aircross", "Berlingo", "Jumpy", "Jumper", "Xsara", "Saxo");
        m("Cupra", "Born", "Formentor", "Leon", "Ateca");
        m("Dacia", "Sandero", "Logan", "Duster", "Lodgy", "Dokker", "Jogger", "Spring");
        m("DS", "DS3", "DS4", "DS5", "DS7");
        m("Fiat", "500", "500X", "500L", "Panda", "Punto", "Grande Punto", "Tipo", "Bravo", "Doblò", "Ducato", "Fiorino", "Qubo", "Stilo");
        m("Ford", "Fiesta", "Focus", "Mondeo", "Kuga", "Puma", "EcoSport", "C-Max", "S-Max", "Galaxy", "Ka", "Fusion", "Transit", "Transit Connect", "Ranger", "Mustang");
        m("Honda", "Civic", "Jazz", "Accord", "CR-V", "HR-V", "FR-V");
        m("Hyundai", "i10", "i20", "i30", "i40", "Kona", "Tucson", "Santa Fe", "ix20", "ix35", "Getz", "Accent", "IONIQ");
        m("Jaguar", "XE", "XF", "XJ", "F-Pace", "E-Pace", "X-Type", "S-Type");
        m("Jeep", "Renegade", "Compass", "Cherokee", "Grand Cherokee", "Wrangler");
        m("Kia", "Picanto", "Rio", "Ceed", "ProCeed", "Sportage", "Sorento", "Niro", "Stonic", "Venga", "Soul", "Optima");
        m("Lada", "Granta", "Vesta", "Niva", "Kalina", "Priora", "Largus");
        m("Land Rover", "Defender", "Discovery", "Discovery Sport", "Freelander", "Range Rover", "Range Rover Sport", "Evoque", "Velar");
        m("Lexus", "CT", "IS", "ES", "GS", "NX", "RX", "UX");
        m("Mazda", "2", "3", "5", "6", "CX-3", "CX-30", "CX-5", "CX-60", "MX-5");
        m("Mercedes-Benz", "A", "B", "C", "E", "S", "CLA", "CLK", "CLS", "GLA", "GLB", "GLC", "GLE", "ML", "Vito", "Sprinter", "Citan");
        m("Mini", "Cooper", "One", "Clubman", "Countryman", "Paceman");
        m("Mitsubishi", "Colt", "Lancer", "ASX", "Outlander", "Space Star", "L200", "Pajero");
        m("Nissan", "Micra", "Note", "Juke", "Qashqai", "X-Trail", "Leaf", "Navara", "Primera", "Almera", "Pulsar");
        m("Opel", "Corsa", "Astra", "Insignia", "Vectra", "Zafira", "Meriva", "Mokka", "Crossland", "Grandland", "Combo", "Vivaro", "Movano", "Adam", "Agila");
        m("Peugeot", "106", "107", "108", "206", "207", "208", "306", "307", "308", "407", "508", "2008", "3008", "5008", "Partner", "Expert", "Boxer", "Rifter");
        m("Porsche", "911", "Boxster", "Cayman", "Cayenne", "Macan", "Panamera", "Taycan");
        m("Renault", "Clio", "Mégane", "Captur", "Kadjar", "Scénic", "Laguna", "Twingo", "Kangoo", "Trafic", "Master", "Zoe", "Arkana", "Austral", "Talisman", "Koleos");
        m("Seat", "Ibiza", "Leon", "Arona", "Ateca", "Tarraco", "Altea", "Toledo", "Alhambra", "Mii");
        m("Skoda", "Fabia", "Octavia", "Superb", "Rapid", "Scala", "Kamiq", "Karoq", "Kodiaq", "Roomster", "Yeti", "Citigo", "Enyaq");
        m("Smart", "ForTwo", "ForFour");
        m("Subaru", "Impreza", "Forester", "Outback", "XV", "Legacy");
        m("Suzuki", "Swift", "Vitara", "SX4", "S-Cross", "Jimny", "Ignis", "Celerio", "Baleno");
        m("Tesla", "Model 3", "Model Y", "Model S", "Model X");
        m("Toyota", "Aygo", "Yaris", "Auris", "Corolla", "Avensis", "Prius", "C-HR", "RAV4", "Verso", "Land Cruiser", "Hilux", "GT86");
        m("Volkswagen", "Polo", "Golf", "Passat", "Jetta", "Tiguan", "Touran", "T-Roc", "T-Cross", "Touareg", "Sharan", "Up!", "Caddy", "Transporter", "Crafter", "Arteon", "Scirocco", "ID.3", "ID.4");
        m("Volvo", "S40", "S60", "S80", "S90", "V40", "V50", "V60", "V70", "V90", "XC40", "XC60", "XC90", "C30");
    }

    private static final String[][] WMI = {
            {"WVW", "Volkswagen"}, {"WV1", "Volkswagen"}, {"WV2", "Volkswagen"}, {"WVG", "Volkswagen"}, {"3VW", "Volkswagen"},
            {"WAU", "Audi"}, {"WUA", "Audi"}, {"TRU", "Audi"}, {"TMB", "Skoda"}, {"VSS", "Seat"},
            {"WBA", "BMW"}, {"WBS", "BMW"}, {"WBX", "BMW"}, {"WBY", "BMW"}, {"WMW", "Mini"},
            {"WDB", "Mercedes-Benz"}, {"WDD", "Mercedes-Benz"}, {"WDC", "Mercedes-Benz"}, {"WDF", "Mercedes-Benz"},
            {"W1K", "Mercedes-Benz"}, {"W1N", "Mercedes-Benz"}, {"W1V", "Mercedes-Benz"}, {"WME", "Smart"},
            {"VF1", "Renault"}, {"VF6", "Renault"}, {"UU1", "Dacia"}, {"VF3", "Peugeot"}, {"VF7", "Citroën"}, {"VR1", "DS"},
            {"ZFA", "Fiat"}, {"ZFC", "Fiat"}, {"ZAR", "Alfa Romeo"}, {"ZAC", "Jeep"}, {"1C4", "Jeep"},
            {"W0L", "Opel"}, {"W0V", "Opel"}, {"VXK", "Opel"}, {"WF0", "Ford"}, {"1FA", "Ford"}, {"1FM", "Ford"},
            {"SB1", "Toyota"}, {"JT", "Toyota"}, {"NMT", "Toyota"}, {"VNK", "Toyota"}, {"AHT", "Toyota"}, {"MR0", "Toyota"},
            {"JTH", "Lexus"}, {"JHM", "Honda"}, {"SHH", "Honda"}, {"SHS", "Honda"},
            {"KMH", "Hyundai"}, {"TMA", "Hyundai"}, {"NLH", "Hyundai"}, {"KNA", "Kia"}, {"KNE", "Kia"}, {"U5Y", "Kia"},
            {"JMZ", "Mazda"}, {"JM1", "Mazda"}, {"JN1", "Nissan"}, {"SJN", "Nissan"}, {"VSK", "Nissan"},
            {"JMB", "Mitsubishi"}, {"JMY", "Mitsubishi"}, {"JS", "Suzuki"}, {"TSM", "Suzuki"}, {"JF1", "Subaru"},
            {"YV1", "Volvo"}, {"YV4", "Volvo"}, {"SAL", "Land Rover"}, {"SAJ", "Jaguar"}, {"WP0", "Porsche"}, {"WP1", "Porsche"},
            {"5YJ", "Tesla"}, {"LRW", "Tesla"}, {"XW8", "Volkswagen"}, {"XTA", "Lada"}, {"KL1", "Chevrolet"},
    };

    /** Марка по VIN или "" если неизвестна. */
    static String makeFromVin(String vin) {
        if (vin == null || vin.length() < 3) return "";
        String v = vin.toUpperCase(Locale.ROOT);
        String best = "";
        int bestLen = 0;
        for (String[] w : WMI) {
            if (v.startsWith(w[0]) && w[0].length() > bestLen) {
                best = w[1];
                bestLen = w[0].length();
            }
        }
        return best;
    }

    /** Модельный год по 10-му знаку VIN (0 — не удалось). Из двух вариантов (циклы по 30 лет) берётся тот, что не в будущем. */
    static int yearFromVin(String vin) {
        if (vin == null || vin.length() < 10) return 0;
        char c = Character.toUpperCase(vin.charAt(9));
        String codes = "ABCDEFGHJKLMNPRSTVWXY123456789";
        int i = codes.indexOf(c);
        if (i < 0) return 0;
        int year = 1980 + i;
        int now = Calendar.getInstance().get(Calendar.YEAR);
        while (year + 30 <= now + 1) year += 30;
        return year;
    }

    static boolean validVin(String vin) {
        return vin != null && vin.length() == 17 && !vin.matches("0+") && vin.matches("[A-HJ-NPR-Z0-9]{17}");
    }
}
