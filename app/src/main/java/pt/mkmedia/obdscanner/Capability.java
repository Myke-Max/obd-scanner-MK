package pt.mkmedia.obdscanner;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 3.8: что приложение сможет сделать с машиной — ещё до подключения. По марке, модели, году, топливу и объёму двигателя
 * из того, что есть в самом приложении: закон об OBD (годы), база моделей OBDb, команды пробега, базы кодов, правила
 * теста двигателя и требования к адаптеру. Ничего не угадывает: чего нет в базах, помечено «?» или «✗».
 */
final class Capability {
    private Capability() {}

    static final class Line {
        final int state;   // 2 ✓, 1 ? (зависит от машины/адаптера), 0 ✗
        final String text;

        Line(int state, String text) {
            this.state = state;
            this.text = text;
        }
    }

    static final class Section {
        final String title;
        final List<Line> lines = new ArrayList<>();

        Section(String title) {
            this.title = title;
        }

        void add(int st, String t) {
            lines.add(new Line(st, t));
        }
    }

    static List<Section> of(String make, String model, int year, String fuel, double engineL) {
        List<Section> out = new ArrayList<>();
        boolean electric = fuel != null && fuel.startsWith("Электро");
        boolean diesel = fuel != null && fuel.startsWith("Дизель");
        boolean hybrid = fuel != null && fuel.startsWith("Гибрид");

        Section std = new Section("Стандартная диагностика");
        for (String l : VehicleCatalog.support(make, year, fuel)) {
            if (l.startsWith("✗")) continue;   // заводские функции — отдельным разделом ниже
            std.add(l.startsWith("✓") ? 2 : l.startsWith("?") ? 1 : 0, l.substring(1).trim());
        }
        out.add(std);

        Section codes = new Section("Описания кодов ошибок");
        codes.add(2, "9 533 стандартных кода: что значит, частые причины, признаки, примерная цена ремонта (база OBDex, по-английски)");
        codes.add(2, "≈250 самых частых — по-русски");
        int mk = DtcDatabase.makeCount(make);
        if (mk > 0) codes.add(2, "Коды марки (P1…, C1…, B1…, U1…): " + mk + " описаний для " + make + " (база Wal33D, по-английски)");
        else codes.add(1, "Кодов марки " + (make.isEmpty() ? "" : make + " ") + "в базах нет — у таких кодов будет только общее описание");
        out.add(codes);

        if (DdtProjects.group(make) != null) {
            Section ddt = new Section("Блоки марки (база DDT4All)");
            List<DdtProjects.Project> ps = DdtProjects.match(make, model);
            List<DdtProjects.Ecu> ecus = DdtProjects.ecusFor(make, model);
            if (!ps.isEmpty()) {
                List<String> names = new ArrayList<>();
                for (DdtProjects.Project p : ps) names.add(p.name);
                ddt.add(2, "Модели в базе: " + String.join(", ", names));
            } else if (!ecus.isEmpty()) {
                ddt.add(1, "Модели «" + model + "» в базе нет — поиск блоков возьмёт общие адреса " + make);
            }
            if (!ecus.isEmpty()) {
                Set<String> nm = new LinkedHashSet<>();
                for (DdtProjects.Ecu e : ecus) nm.add(e.shortName);
                ddt.add(2, "«Все блоки» проверит " + ecus.size() + " адресов этой марки по названиям: "
                        + String.join(", ", new ArrayList<>(nm).subList(0, Math.min(12, nm.size()))) + (nm.size() > 12 ? " и др." : ""));
                ddt.add(0, "Функции блоков (кодирование, адаптации) в открытой базе DDT4All нет — только адреса и названия");
            } else {
                ddt.add(1, "Модели «" + model + "» в базе нет");
            }
            out.add(ddt);
        }

        Section mdl = new Section("Данные модели (база OBDb)");
        String file = ModelData.bestMatch(make, model, year);
        if (file == null) {
            mdl.add(0, "Модели «" + (make + " " + model).trim() + "» в базе OBDb нет: данные модели, состояние узлов, батарея гибрида и пробег при событиях недоступны. Подходящую модель можно выбрать вручную после подключения.");
        } else {
            try {
                ModelData.Model m = ModelData.load(file);
                int y = year > 0 ? year : 0;
                Map<String, Integer> secs = ModelData.sections(m, y);
                int total = 0;
                for (int v : secs.values()) total += v;
                mdl.add(total > 0 ? 2 : 1, "Модель в базе: " + ModelData.titleOf(file) + " — показателей " + total + (year > 0 ? " для " + year + " г." : "")
                        + (total == 0 ? " (для этого года данных нет)" : ""));
                String origin = ModelData.originNote(make, model, year, file);   // 3.12: данные марки / близнеца — откуда
                if (!origin.isEmpty()) mdl.add(1, origin);
                if (ModelData.has(m, y, ModelData::isEventOdometer)) mdl.add(2, "Пробег, запомненный блоками при событиях — проверка скрутки");
                if (ModelData.has(m, y, ModelData::isBatteryDisconnect)) mdl.add(2, "Пробег после отключения аккумулятора — видно «подготовку» перед продажей");
                List<String> topics = new ArrayList<>();
                for (String[] t : ModelData.TOPICS) {
                    final String key = t[0];
                    if (ModelData.has(m, y, s -> ModelData.inTopic(key, s))) topics.add(t[2]);
                }
                if (!topics.isEmpty()) mdl.add(2, "Состояние узлов: " + String.join(", ", topics));
                if (Checks.hasHv(m, y)) mdl.add(2, "Батарея гибрида/электро: ячейки, разброс, здоровье");
            } catch (Exception e) {
                AppLog.log("Модель " + file + " не загрузилась: " + e);
                mdl.add(1, "Модель в базе есть (" + ModelData.titleOf(file) + "), но не прочиталась — причина в журнале");
            }
        }
        out.add(mdl);

        Section odo = new Section("Пробег в блоках");
        Set<String> mods = new LinkedHashSet<>();
        for (Odometer.Cmd c : Odometer.commandsFor(make, model)) mods.add(c.h);
        if (Odometer.isVag(make)) mods.add("714/713/70E/712/710 (VAG)");
        if (!mods.isEmpty()) odo.add(2, "Можно читать из блоков: " + String.join(", ", mods) + " — и сравнить между собой");
        else odo.add(1, "Для этой марки способ чтения пробега из блоков неизвестен");
        odo.add(1, "Стандартный пробег (01 A6) — только если машина его отдаёт (обычно новые машины)");
        out.add(odo);

        Section et = new Section("Тест двигателя по живым данным");
        if (electric) {
            et.add(0, "У электромобиля нет двигателя внутреннего сгорания — тест не применяется");
        } else {
            et.add(2, "Зарядка генератора (с нагрузкой), ровность холостого хода, температура, пропуски зажигания по цилиндрам (если машина отдаёт)");
            if (diesel) et.add(1, "Дизель: коррекции топлива, лямбда-зонды и катализатор проверяются только у бензина");
            else et.add(2, "Смесь (коррекции топлива), лямбда-зонды, катализатор");
            if (hybrid) et.add(1, "Гибрид: двигатель на стоянке может сам глохнуть — тест получится неполным");
            if (engineL > 0) et.add(2, String.format(Locale.ROOT, "Расход воздуха на холостом показывается для сравнения: для %.1f л грубое правило — около %.1f–%.1f г/с (1–2 г/с на литр, engineerfix; без оценки)", engineL, engineL, engineL * 2));
            else et.add(1, "Укажите объём двигателя — тогда расход воздуха на холостом сверится с нормой");
        }
        out.add(et);

        Section ad = new Section("Какой нужен адаптер");
        ad.add(2, "Ошибки двигателя, живые данные, тест двигателя — любой ELM327, даже дешёвый");
        if (year == 0 || year >= 2008) {
            ad.add(1, "Все блоки, пробег в блоках, данные модели — адаптер с командами ATCRA, ATFCSH, ATFCSD, ATFCSM (чип STN или полный ELM327); приложение проверит это само");
        }
        if (year > 0 && year < 2008) ad.add(1, "Машина до 2008 г. часто на шине K-line — для глубокого поиска лучше адаптер на чипе STN");
        ad.add(2, "Подключение: Bluetooth, Bluetooth LE, Wi‑Fi или USB");
        out.add(ad);

        Section no = new Section("Чего приложение не делает");
        no.add(0, "Кодирование, адаптации, программирование блоков и электронный сброс сервиса — у каждой марки свой закрытый протокол; сброс сервиса — пошаговая инструкция в «Сервис»");
        no.add(0, "Изменение пробега — нет и не будет");
        out.add(no);
        return out;
    }

    static String text(String title, List<Section> secs) {
        StringBuilder sb = new StringBuilder("ЧТО УМЕЕТ ПРИЛОЖЕНИЕ: ").append(title).append("\n");
        for (Section s : secs) {
            sb.append("\n").append(s.title.toUpperCase(Locale.ROOT)).append("\n");
            for (Line l : s.lines) sb.append(l.state == 2 ? " ✓ " : l.state == 1 ? " ? " : " ✗ ").append(l.text).append("\n");
        }
        return sb.toString();
    }
}
