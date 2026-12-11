package pt.mkmedia.obdscanner;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 3.2: сервисные функции, которые работают без закрытых протоколов марок.
 * 1) Сброс сервиса (масло/ТО) кнопками на приборке — порядок по марке (общие способы; у конкретной модели может
 *    отличаться — тогда как в инструкции к машине). Электронного сброса через разъём нет: его команды марки не публикуют.
 * 2) Тесты датчиков — стандартный режим 06 (CAN): у каждой самопроверки значение и пределы, «пройден» = в пределах.
 */
final class ServiceGuide {
    private ServiceGuide() {}

    /** 3.12.3: порядок сброса собран ассистентом из общих описаний, официальной инструкции под каждую модель нет. */
    static final String NOTE = "Порядок — ориентир: собран ассистентом из общих описаний, а не из инструкции к вашей модели. "
            + "Если на машине не так — делайте, как в инструкции к машине.\n\n";

    static String serviceReset(String make) {
        String m = make == null ? "" : make;
        if (m.matches("Volkswagen|Audi|Skoda|Seat|Cupra")) {
            return "С меню на приборке или экране (большинство машин с ~2009): Настройки (или «Сервис») → «Сервис» → «Сброс» / «Сбросить масло» → подтвердить.\n\n"
                    + "Без меню (старые): выключите зажигание, нажмите и держите кнопку сброса суточного пробега (0.0 / SET), включите зажигание, держите кнопку ещё ~10 с, пока не пропадёт «Service» или не появится «---».";
        }
        if (m.matches("Toyota|Lexus")) {
            return "С экраном настроек (с ~2012): кнопками на руле → Настройки (шестерёнка) → «Техобслуживание» / «Scheduled maintenance» → «Сброс» → «Да».\n\n"
                    + "Без меню (Auris, Corolla, Yaris до ~2012): включите зажигание, кнопкой TRIP выберите одометр (ODO), выключите зажигание. Нажмите и держите TRIP, включите зажигание и держите ~10 с — пока на дисплее не появится «000000».";
        }
        if (m.matches("Renault|Dacia")) {
            return "С меню (новые): кнопками на руле или приборке → «Сервис» / «Обслуживание» → держать кнопку до сброса.\n\n"
                    + "Без меню: включите зажигание (двигатель не заводить), нажмите и держите кнопку сброса суточного пробега ~10 с — пока значок ключа или «OIL» не перестанет мигать и не покажется новый интервал.";
        }
        if (m.matches("Peugeot|Citroën|DS")) {
            return "Выключите зажигание. Нажмите и держите кнопку сброса суточного пробега, включите зажигание и держите ~10 с — пока на дисплее не появится «=0» и значок ключа не погаснет. Выключите зажигание.";
        }
        if (m.equals("Opel")) {
            return "С меню (с ~2010): Меню → «Информация о машине» → «Остаток ресурса масла» → держать кнопку SET/CLR ~5 с.\n\n"
                    + "Astra H, Corsa D, Zafira B и похожие: включите зажигание (не заводить), нажмите одновременно педали газа и тормоза до упора и держите ~10 с — пока «InSP» не замигает и не пропадёт.";
        }
        if (m.equals("Ford")) {
            return "С меню (с ~2011): кнопками на руле → «Настройки» → «Информация» → «Ресурс масла» → держать OK до «Сброшено».\n\n"
                    + "Focus/Fiesta/C-Max ~2004–2011: включите зажигание (не заводить), нажмите одновременно педали тормоза и газа до упора и держите 15–20 с — пока не появится «Service interval reset».";
        }
        if (m.equals("BMW") || m.equals("Mini")) {
            return "Включите зажигание, не заводя двигатель. Нажмите и держите кнопку сброса пробега (на приборке) ~10 с — появится пункт сервиса (масло, тормоза…). Короткими нажатиями выберите «Масло», затем держите кнопку, пока не появится «Reset?», отпустите и снова держите до сброса.";
        }
        if (m.equals("Mercedes-Benz") || m.equals("Smart")) {
            return "Кнопками на руле: Меню → «Сервис» (ASSYST PLUS) → «Сроки ТО» / «Полное ТО» → «Подтвердить завершение ТО» → «Да».";
        }
        if (m.matches("Fiat|Alfa Romeo|Lancia|Abarth|Jeep")) {
            // 3.12.4: инструкция Fiat Doblò 263 (603.81.853, стр. 25, «Service (Programmed maintenance)»): пункт меню только показывает
            // остаток до ТО; сообщение сбрасывает сервис Fiat при плановом обслуживании. Сброса кнопками в инструкции нет.
            return "По инструкции Fiat (Doblò 2010–2022): кнопка SET ESC → меню → «Service» только показывает, сколько км осталось до ТО. "
                    + "Сообщение «Service» сбрасывает сервис Fiat, когда делает плановое обслуживание; сброса кнопками на приборке в инструкции нет. "
                    + "Без сервиса — только диагностическая программа с функциями Fiat.";
        }
        if (m.equals("Honda")) {
            return "Включите зажигание. Кнопкой SELECT/RESET (или на руле) выберите остаток ресурса масла (%). Держите кнопку ~10 с — значение замигает, отпустите и держите ещё ~5 с до 100 %.";
        }
        if (m.matches("Hyundai|Kia|Genesis")) {
            return "Кнопками на руле: Настройки пользователя → «Интервал обслуживания» / «Service» → «Сброс». Старые без меню: включите зажигание, кнопкой TRIP выберите «Service in», держите кнопку ~5 с до сброса.";
        }
        if (m.matches("Nissan|Infiniti")) {
            return "Кнопками на руле или приборке: Настройки → «Обслуживание» → «Масло двигателя» → «Сброс».";
        }
        if (m.equals("Mazda")) {
            return "С меню (с ~2013): Настройки → «Сервис» / «Техобслуживание» → «Масло» → «Сброс».\n\nСтарые (Mazda 3/6 до ~2012): выключите зажигание, держите кнопку TRIP, включите зажигание и держите ~10 с до «000000».";
        }
        if (m.equals("Volvo")) {
            return "С меню: кнопки на рычаге/руле → «Сервис» → «Сброс». Старые (S40/V50/XC90 до ~2010): выключите зажигание, держите кнопку сброса пробега, поверните ключ в положение II и держите до звукового сигнала / пропадания значка.";
        }
        if (m.matches("Suzuki|Mitsubishi|Subaru")) {
            return "С меню: кнопки на руле/приборке → «Настройки» → «Сервис» → «Сброс». Без меню: включите зажигание, выберите одометр кнопкой TRIP и держите её ~10 с, пока значок сервиса не погаснет.";
        }
        return "У большинства машин: меню на приборке (кнопки на руле) → «Сервис» / «Обслуживание» → «Сброс». Без меню — включить зажигание и держать кнопку сброса суточного пробега ~10 с. Точный порядок — в инструкции к машине (раздел «Обслуживание»).";
    }

    // ---------------- режим 06: тесты самопроверки ----------------

    static final class Test {
        final String name;
        final boolean pass;
        final String detail;
        /** 3.7: номер проверки, теста и значение — для подсчёта пропусков по цилиндрам (MID A2–AD). */
        int mid, tid, value;

        Test(String name, boolean pass, String detail) {
            this.name = name;
            this.pass = pass;
            this.detail = detail;
        }
    }

    private static String midName(int mid) {
        if (mid >= 0x01 && mid <= 0x10) {
            int n = mid - 1;
            return "Лямбда-зонд б" + (n / 4 + 1) + " д" + (n % 4 + 1);
        }
        switch (mid) {
            case 0x21: return "Катализатор банк 1";
            case 0x22: return "Катализатор банк 2";
            case 0x31: return "EGR";
            case 0x35: return "Клапан VVT";
            case 0x39: return "EVAP (крышка бака / 0,150\")";
            case 0x3A: return "EVAP (0,090\")";
            case 0x3B: return "EVAP (0,040\")";
            case 0x3C: return "EVAP (0,020\")";
            case 0x3D: return "Клапан продувки";
            case 0x71: return "Вторичный воздух";
            case 0x81: return "Топливная система банк 1";
            case 0x82: return "Топливная система банк 2";
            case 0x85: return "Наддув банк 1";
            case 0x90: return "Нейтрализатор NOx";
            case 0x98: return "SCR (AdBlue)";
            case 0xB0: return "Сажевый фильтр (DPF)";
            case 0xA1: return "Пропуски зажигания (общие)";
            default:
                if (mid >= 0x41 && mid <= 0x50) return "Подогрев лямбда-зонда " + (mid - 0x40);
                if (mid >= 0xA2 && mid <= 0xAD) return "Пропуски зажигания цилиндр " + (mid - 0xA1);
                return String.format(Locale.ROOT, "Проверка %02X", mid);
        }
    }

    /** Все тесты режима 06 (только CAN). Пустой список — машина не отдаёт. */
    static List<Test> mode06(ObdConnection obd) throws IOException {
        List<Test> out = new ArrayList<>();
        List<Integer> mids = new ArrayList<>();
        for (int base = 0x00; base <= 0xE0; base += 0x20) {
            List<Integer> d = ObdParser.findData(obd.send(String.format(Locale.ROOT, "06%02X", base), 3000), 6, base);
            if (d == null || d.size() < 4) break;
            long mask = ((long) d.get(0) << 24) | ((long) d.get(1) << 16) | ((long) d.get(2) << 8) | d.get(3);
            for (int i = 0; i < 32; i++) if (((mask >> (31 - i)) & 1) == 1 && (base + 1 + i) % 0x20 != 0) mids.add(base + 1 + i);
            if ((mask & 1) == 0) break;
        }
        for (int mid : mids) {
            String raw = obd.send(String.format(Locale.ROOT, "06%02X", mid), 3000);
            for (List<Integer> r : ObdParser.findAllData(raw, 6, mid)) {
                // ответ (CAN): 46 MID [TID, единицы, значение(2), мин(2), макс(2)] MID [TID…] … — запись 9 байт с MID
                for (int i = 0; i + 7 < r.size(); i += 9) {
                    int tid = r.get(i);
                    int uasId = r.get(i + 1);
                    int val = (r.get(i + 2) << 8) | r.get(i + 3);
                    int min = (r.get(i + 4) << 8) | r.get(i + 5);
                    int max = (r.get(i + 6) << 8) | r.get(i + 7);
                    boolean signed = uasId >= 0x80;
                    if (signed) {
                        val = (short) val;
                        min = (short) min;
                        max = (short) max;
                    }
                    boolean pass = val >= min && val <= max;
                    // 3.9: в единицах по таблице SAE J1979 (UASID); неизвестный номер — «сырые» числа, как раньше
                    Mode06Units.Uas u = Mode06Units.get(uasId);
                    String detail = u == null ? "значение " + val + ", допуск " + min + "…" + max
                            : "значение " + Mode06Units.format(u, u.apply(val)) + ", допуск " + Mode06Units.format(u, u.apply(min))
                            + " … " + Mode06Units.format(u, u.apply(max));
                    Test t = new Test(midName(mid) + String.format(Locale.ROOT, " · тест %02X", tid), pass, detail);
                    t.mid = mid;
                    t.tid = tid;
                    t.value = val;
                    out.add(t);
                }
            }
        }
        return out;
    }
}
