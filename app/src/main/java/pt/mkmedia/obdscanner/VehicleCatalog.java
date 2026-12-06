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
        m("Abarth", "500", "595", "695", "124 Spider", "Punto");
        m("Aiways", "U5", "U6");
        m("Alfa Romeo", "33", "145", "146", "147", "155", "156", "159", "164", "166", "Brera", "Spider", "GT", "Giulietta", "MiTo", "Giulia", "Stelvio", "Tonale", "Junior");
        m("Alpine", "A110", "A290");
        m("Aston Martin", "DB9", "DB11", "DBS", "Vantage", "Rapide", "DBX");
        m("Audi", "80", "100", "A1", "A2", "A3", "A4", "A4 allroad", "A5", "A6", "A6 allroad", "A7", "A8", "Q2", "Q3", "Q4 e-tron", "Q5", "Q7", "Q8", "TT", "R8", "RS3", "RS4", "RS6", "S3", "S4", "e-tron", "e-tron GT");
        m("Bentley", "Continental", "Flying Spur", "Bentayga", "Mulsanne");
        m("BMW", "1 серия", "2 серия", "2 серия Active Tourer", "3 серия", "4 серия", "5 серия", "6 серия", "7 серия", "8 серия", "X1", "X2", "X3", "X4", "X5", "X6", "X7", "Z3", "Z4", "i3", "i4", "i5", "i7", "iX", "iX1", "iX3", "M2", "M3", "M4", "M5");
        m("Buick", "Encore", "Enclave", "Envision", "LaCrosse", "Regal");
        m("BYD", "Atto 3", "Dolphin", "Seal", "Seal U", "Han", "Tang", "Sealion 7");
        m("Cadillac", "ATS", "CTS", "CT5", "XT4", "XT5", "XT6", "Escalade", "Lyriq");
        m("Chery", "Tiggo 4", "Tiggo 7", "Tiggo 8", "Omoda 5", "Jaecoo 7");
        m("Chevrolet", "Aveo", "Captiva", "Cruze", "Spark", "Lacetti", "Orlando", "Trax", "Malibu", "Camaro", "Corvette", "Silverado", "Tahoe", "Equinox", "Volt", "Bolt", "Kalos", "Matiz", "Epica", "Nubira");
        m("Chrysler", "300C", "Voyager", "Grand Voyager", "PT Cruiser", "Sebring", "Pacifica", "Ypsilon", "Delta");
        m("Citroën", "C1", "C2", "C3", "C3 Picasso", "C3 Aircross", "C4", "C4 Picasso", "C4 Cactus", "C4 X", "C5", "C5 Aircross", "C5 X", "C6", "C8", "Berlingo", "Jumpy", "Jumper", "SpaceTourer", "Xsara", "Xsara Picasso", "Saxo", "Xantia", "DS3", "DS4", "DS5", "ë-C4", "Ami");
        m("Cupra", "Born", "Formentor", "Leon", "Ateca", "Tavascan", "Terramar");
        m("Dacia", "Sandero", "Sandero Stepway", "Logan", "Logan MCV", "Duster", "Lodgy", "Dokker", "Jogger", "Spring", "Bigster");
        m("Daewoo", "Matiz", "Kalos", "Lanos", "Nubira", "Lacetti", "Tacuma");
        m("Daihatsu", "Cuore", "Sirion", "Terios", "Materia", "Charade", "Copen");
        m("Dodge", "Caliber", "Journey", "Nitro", "Avenger", "Durango", "Charger", "Challenger", "RAM 1500");
        m("DS", "DS3", "DS3 Crossback", "DS4", "DS5", "DS7", "DS9");
        m("Ferrari", "California", "Portofino", "Roma", "F8", "488", "812", "SF90", "Purosangue");
        m("Fiat", "500", "500X", "500L", "500e", "600", "Panda", "Punto", "Grande Punto", "Punto Evo", "Tipo", "Bravo", "Brava", "Doblò", "Ducato", "Fiorino", "Qubo", "Stilo", "Seicento", "Croma", "Idea", "Linea", "Sedici", "Multipla", "Scudo", "Talento", "Fullback");
        m("Ford", "Fiesta", "Focus", "Mondeo", "Kuga", "Puma", "EcoSport", "C-Max", "Grand C-Max", "S-Max", "Galaxy", "Ka", "Ka+", "Fusion", "B-Max", "Edge", "Explorer", "Transit", "Transit Custom", "Transit Connect", "Transit Courier", "Tourneo", "Ranger", "Mustang", "Mustang Mach-E", "F-150", "Escape", "Bronco");
        m("Genesis", "G70", "G80", "G90", "GV60", "GV70", "GV80");
        m("GMC", "Sierra", "Yukon", "Acadia", "Terrain", "Canyon");
        m("Great Wall", "Wingle", "Steed", "Haval H6", "Haval Jolion");
        m("Honda", "Civic", "Jazz", "Accord", "CR-V", "HR-V", "FR-V", "CR-Z", "Insight", "Legend", "e", "ZR-V", "e:Ny1", "Pilot", "Odyssey");
        m("Hyundai", "i10", "i20", "i30", "i40", "Kona", "Kona Electric", "Tucson", "Santa Fe", "ix20", "ix35", "ix55", "Getz", "Accent", "Elantra", "Sonata", "IONIQ", "IONIQ 5", "IONIQ 6", "Bayon", "Matrix", "Atos", "Coupe", "Veloster", "H-1", "Staria");
        m("Infiniti", "Q30", "Q50", "Q60", "Q70", "QX30", "QX50", "QX70", "FX");
        m("Isuzu", "D-Max", "Trooper");
        m("Iveco", "Daily");
        m("Jaguar", "XE", "XF", "XJ", "XK", "F-Type", "F-Pace", "E-Pace", "I-Pace", "X-Type", "S-Type");
        m("Jeep", "Renegade", "Compass", "Cherokee", "Grand Cherokee", "Wrangler", "Patriot", "Avenger", "Gladiator");
        m("Kia", "Picanto", "Rio", "Ceed", "ProCeed", "XCeed", "Sportage", "Sorento", "Niro", "e-Niro", "Stonic", "Venga", "Soul", "Optima", "Carens", "Carnival", "Stinger", "EV3", "EV6", "EV9", "Cerato");
        m("Lada", "Granta", "Vesta", "Niva", "Niva Travel", "Kalina", "Priora", "Largus", "XRAY", "2107", "2110");
        m("Lamborghini", "Huracán", "Urus", "Aventador", "Revuelto");
        m("Lancia", "Ypsilon", "Delta", "Musa", "Lybra", "Thesis", "Phedra");
        m("Land Rover", "Defender", "Discovery", "Discovery Sport", "Freelander", "Freelander 2", "Range Rover", "Range Rover Sport", "Evoque", "Velar");
        m("Leapmotor", "T03", "C10");
        m("Lexus", "CT", "IS", "ES", "GS", "LS", "NX", "RX", "UX", "LBX", "RZ", "LC");
        m("Lincoln", "Navigator", "Aviator", "Corsair", "Nautilus", "MKZ");
        m("Lotus", "Elise", "Exige", "Evora", "Emira", "Eletre");
        m("Lynk & Co", "01", "02");
        m("Maserati", "Ghibli", "Quattroporte", "Levante", "Grecale", "GranTurismo", "MC20");
        m("Mazda", "2", "3", "5", "6", "CX-3", "CX-30", "CX-5", "CX-60", "CX-7", "CX-9", "MX-5", "MX-30", "RX-8", "BT-50", "Premacy");
        m("Mercedes-Benz", "A", "B", "C", "E", "S", "CLA", "CLK", "CLS", "SL", "SLK", "SLC", "G", "GL", "GLA", "GLB", "GLC", "GLE", "GLK", "GLS", "ML", "R", "V", "Vito", "Viano", "Sprinter", "Citan", "EQA", "EQB", "EQC", "EQE", "EQS", "X");
        m("MG", "MG3", "MG4", "MG5", "ZS", "ZS EV", "HS", "Marvel R", "Cyberster", "MG6", "TF");
        m("Mini", "Cooper", "One", "Cooper S", "Clubman", "Countryman", "Paceman", "Coupe", "Roadster", "Aceman");
        m("Mitsubishi", "Colt", "Lancer", "ASX", "Outlander", "Outlander PHEV", "Eclipse Cross", "Space Star", "L200", "Pajero", "Pajero Sport", "Carisma", "Galant", "Grandis", "i-MiEV");
        m("Nio", "ET5", "ET7", "EL6");
        m("Nissan", "Micra", "Note", "Juke", "Qashqai", "Qashqai+2", "X-Trail", "Leaf", "Ariya", "Navara", "Primera", "Almera", "Pulsar", "Murano", "Pathfinder", "Patrol", "Terrano", "Tiida", "Pixo", "Cube", "NV200", "NV300", "Primastar", "Townstar", "350Z", "370Z", "GT-R");
        m("Opel", "Corsa", "Astra", "Insignia", "Vectra", "Zafira", "Zafira Life", "Meriva", "Mokka", "Crossland", "Grandland", "Combo", "Vivaro", "Movano", "Adam", "Agila", "Antara", "Tigra", "Signum", "Frontera", "Omega", "Karl", "Ampera");
        m("Peugeot", "106", "107", "108", "206", "207", "208", "306", "307", "308", "406", "407", "408", "508", "607", "807", "1007", "2008", "3008", "4007", "5008", "Partner", "Expert", "Boxer", "Rifter", "Traveller", "Bipper", "RCZ", "iOn", "e-208", "e-2008");
        m("Polestar", "2", "3", "4");
        m("Porsche", "911", "Boxster", "Cayman", "Cayenne", "Macan", "Panamera", "Taycan");
        m("RAM", "1500", "2500", "ProMaster");
        m("Renault", "Clio", "Mégane", "Captur", "Kadjar", "Scénic", "Grand Scénic", "Laguna", "Twingo", "Kangoo", "Trafic", "Master", "Zoe", "Arkana", "Austral", "Talisman", "Koleos", "Espace", "Modus", "Fluence", "Latitude", "Symbol", "Thalia", "Wind", "Rafale", "Symbioz", "Megane E-Tech", "5 E-Tech", "Express");
        m("Rolls-Royce", "Ghost", "Phantom", "Wraith", "Cullinan", "Spectre");
        m("Rover", "25", "45", "75", "200", "400", "Streetwise");
        m("Saab", "9-3", "9-5", "9-7X");
        m("Seat", "Ibiza", "Leon", "Arona", "Ateca", "Tarraco", "Altea", "Altea XL", "Toledo", "Alhambra", "Mii", "Cordoba", "Exeo", "Arosa");
        m("Skoda", "Fabia", "Octavia", "Superb", "Rapid", "Scala", "Kamiq", "Karoq", "Kodiaq", "Roomster", "Yeti", "Citigo", "Enyaq", "Elroq", "Felicia");
        m("Smart", "ForTwo", "ForFour", "Roadster", "#1", "#3");
        m("SsangYong", "Tivoli", "Korando", "Rexton", "Musso", "Kyron", "Actyon", "Torres");
        m("Subaru", "Impreza", "Forester", "Outback", "XV", "Crosstrek", "Legacy", "Levorg", "BRZ", "WRX", "Solterra");
        m("Suzuki", "Swift", "Vitara", "Grand Vitara", "SX4", "S-Cross", "Jimny", "Ignis", "Celerio", "Baleno", "Alto", "Splash", "Liana", "Wagon R", "Across", "Swace");
        m("Tesla", "Model 3", "Model Y", "Model S", "Model X");
        m("Toyota", "Aygo", "Aygo X", "Yaris", "Yaris Cross", "Auris", "Corolla", "Corolla Cross", "Avensis", "Prius", "Prius+", "C-HR", "RAV4", "Verso", "Verso-S", "Urban Cruiser", "Land Cruiser", "Hilux", "GT86", "GR86", "Supra", "Camry", "bZ4X", "Proace", "Proace City", "iQ", "Highlander");
        m("Volkswagen", "Polo", "Golf", "Golf Plus", "Golf Sportsvan", "Passat", "Passat CC", "CC", "Jetta", "Bora", "Tiguan", "Tiguan Allspace", "Touran", "T-Roc", "T-Cross", "Taigo", "Touareg", "Sharan", "Up!", "Fox", "Lupo", "Caddy", "Transporter", "Multivan", "Caravelle", "California", "Crafter", "Amarok", "Arteon", "Scirocco", "Beetle", "Eos", "Phaeton", "ID.3", "ID.4", "ID.5", "ID.7", "ID. Buzz");
        m("Volvo", "S40", "S60", "S80", "S90", "V40", "V50", "V60", "V70", "V90", "XC40", "XC60", "XC70", "XC90", "C30", "C70", "EX30", "EX40", "EX90", "EC40");
        m("Xpeng", "G6", "G9", "P7");
        m("Zeekr", "001", "X", "7X");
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
            {"5YJ", "Tesla"}, {"LRW", "Tesla"}, {"7SA", "Tesla"}, {"XW8", "Volkswagen"}, {"XTA", "Lada"}, {"KL1", "Chevrolet"},
            {"KLA", "Daewoo"}, {"1G1", "Chevrolet"}, {"1GC", "Chevrolet"}, {"1GT", "GMC"}, {"1G6", "Cadillac"}, {"1GY", "Cadillac"},
            {"2G1", "Chevrolet"}, {"1C3", "Chrysler"}, {"2C3", "Chrysler"}, {"1B3", "Dodge"}, {"2B3", "Dodge"}, {"1D7", "Dodge"},
            {"3C6", "RAM"}, {"1LN", "Lincoln"}, {"5LM", "Lincoln"}, {"2FM", "Ford"}, {"3FA", "Ford"}, {"MAJ", "Ford"}, {"NM0", "Ford"},
            {"ZFF", "Ferrari"}, {"ZHW", "Lamborghini"}, {"ZAM", "Maserati"}, {"ZLA", "Lancia"}, {"SCC", "Lotus"}, {"SCB", "Bentley"},
            {"SCA", "Rolls-Royce"}, {"SCF", "Aston Martin"}, {"SAR", "Rover"}, {"YS3", "Saab"}, {"VR3", "Peugeot"}, {"VR7", "Citroën"},
            {"VF8", "Alpine"}, {"VNV", "Renault"}, {"UU6", "Dacia"}, {"ZCF", "Iveco"}, {"VJ1", "Iveco"},
            {"KPT", "SsangYong"}, {"KNM", "Renault"}, {"KMF", "Hyundai"}, {"KMJ", "Hyundai"}, {"5NP", "Hyundai"}, {"KMT", "Genesis"},
            {"5XY", "Kia"}, {"KND", "Kia"}, {"JNK", "Infiniti"}, {"JN8", "Nissan"}, {"5N1", "Nissan"}, {"1N4", "Nissan"},
            {"JDA", "Daihatsu"}, {"JAA", "Isuzu"}, {"MPA", "Isuzu"}, {"JM3", "Mazda"}, {"MMB", "Mitsubishi"}, {"MMC", "Mitsubishi"},
            {"JSA", "Suzuki"}, {"MA3", "Suzuki"}, {"JF2", "Subaru"}, {"4S4", "Subaru"}, {"JHL", "Honda"}, {"2HG", "Honda"}, {"1HG", "Honda"},
            {"4T1", "Toyota"}, {"5TD", "Toyota"}, {"2T1", "Toyota"}, {"JTJ", "Lexus"}, {"2T2", "Lexus"},
            {"LGX", "BYD"}, {"LC0", "BYD"}, {"LSJ", "MG"}, {"SDP", "MG"}, {"LPS", "Polestar"}, {"YSM", "Polestar"},
            {"LVV", "Chery"}, {"LGW", "Great Wall"}, {"LB3", "Lynk & Co"}, {"L6T", "Lynk & Co"}, {"LRB", "Buick"},
            {"YV2", "Volvo"}, {"LYV", "Volvo"}, {"WMZ", "Mini"}, {"WMA", "MAN"}, {"WDA", "Mercedes-Benz"}, {"VSE", "Suzuki"},
            {"VWV", "Volkswagen"}, {"WVV", "Volkswagen"}, {"VSX", "Opel"}, {"SAD", "Jaguar"}, {"SAJ", "Jaguar"},
            {"NMA", "Hyundai"}, {"MAL", "Hyundai"}, {"MZB", "Kia"}, {"VSA", "Mercedes-Benz"},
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

    private static boolean isVag(String make) {
        return make.equals("Volkswagen") || make.equals("Audi") || make.equals("Skoda") || make.equals("Seat") || make.equals("Cupra");
    }

    /**
     * Что приложение точно сможет с этой машиной, по закону о бортовой диагностике: EOBD обязателен в Европе для бензина
     * с 2001 г., для дизеля с 2004 г.; OBD-II в США — с 1996 г. С ~2008 г. почти у всех CAN — тогда и поиск всех блоков.
     * Возвращает строки вида «✓ …» / «? …».
     */
    static java.util.List<String> support(String make, int year, String fuel) {
        java.util.List<String> out = new java.util.ArrayList<>();
        boolean diesel = fuel != null && fuel.startsWith("Дизель");
        boolean electric = fuel != null && fuel.startsWith("Электро");
        if (electric) {
            out.add("? У электромобилей стандартной диагностики двигателя по закону нет: часть функций может не работать");
            if (year >= 2008) out.add("✓ Ошибки блоков по шине CAN («Все блоки»), если машина пускает к ним через разъём");
            if (make.equals("Tesla")) out.add("? У Tesla разъём диагностики нестандартный — нужен переходник");
            return out;
        }
        int need = diesel ? 2004 : 2001;
        if (year == 0) {
            out.add("✓ Ошибки двигателя, стирание, живые данные, готовность, стоп-кадр — у всех машин с разъёмом OBD-II (Европа: бензин с 2001, дизель с 2004; США — с 1996)");
        } else if (year >= need) {
            out.add("✓ Ошибки двигателя и их стирание");
            out.add("✓ Живые данные и приборы, готовность систем, стоп-кадр, VIN и сведения о блоке");
        } else if (year >= 1996) {
            out.add("? Машина " + year + " года: в Европе OBD до " + need + " не был обязателен. Если разъём есть — скорее всего заработает (часто старая шина K-line)");
        } else {
            out.add("? До 1996 года стандартной диагностики OBD-II не было — приложение, скорее всего, не подключится");
        }
        if (year >= 2008) out.add("✓ Поиск ошибок во всех блоках (ABS, подушки, кузов и др.) и их стирание — по шине CAN");
        else if (year >= need) out.add("? Ошибки других блоков — только если у машины уже шина CAN (часто с 2006–2008)");
        if (isVag(make)) out.add("✓ VAG: все блоки с номерами ошибок как в VCDS, пробег в блоках, проверка скрутки");
        if (make.equals("Toyota") || make.equals("Lexus")) out.add("✓ Toyota: поиск пробега в блоках");
        out.add("✗ Заводские функции (сброс сервиса, адаптации, программирование) — нет: у каждой марки свой закрытый протокол");
        return out;
    }
}
