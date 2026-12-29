package app.mayak.transfer;

import static app.mayak.transfer.Design.*;
import static app.mayak.transfer.SoundWidgets.ACCENT;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Switch;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONException;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;

/** A lab attached to the existing session. No second hardware recorder, no sound on entry. */
final class SoundLabPanel {
    private static final int AIR = 0, BENCH = 1, PAIR = 2, REPORT = 3;
    private static final int[] RUNS = {1, 3, 5};
    private final SoundWidgets w;
    private final Design ui;
    private final ChatLink link;
    private final SoundProfile profile;
    private final Supplier<SoundTuning> tuning;
    private final Supplier<ChatOptions> options;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LinearLayout[] pages = new LinearLayout[4];
    private final TextView[] values = new TextView[3];
    private final ProgressBar[] meters = new ProgressBar[3];
    private final ChatDiagnostics history;
    private boolean visible, closed;
    private int page, generation;
    private TextView source, peak, noise, measure, outcome, start, echo, ping, pair, pairNote, summary, log, notice, runsLog;
    private ProgressBar benchProgress;
    private SoundWidgets.Choices channel, severity, runs, rounds;
    private SoundWidgets.Choices picker;
    private ScrollView scroll;
    private final int[] offsets = new int[4];
    private PairArtView pairArt;
    private LinearLayout results;
    private final TextView[] counts = new TextView[4];
    private LinearLayout strength, setup, pairSetup;
    private Switch full, compare;
    private Thread worker;
    private long confirmClear;

    SoundLabPanel(SoundWidgets widgets, ChatLink link, SoundProfile profile,
                  Supplier<SoundTuning> tuning, Supplier<ChatOptions> options) {
        this.w = widgets;
        ui = widgets.ui;
        this.link = link;
        history = link == null ? new ChatDiagnostics() : link.diagnostics;
        this.profile = profile;
        this.tuning = tuning;
        this.options = options;
    }

    void build(LinearLayout body, LinearLayout navigation, ScrollView scroll) {
        this.scroll = scroll;
        boolean pairAvailable = link != null && profile.fixedBand();
        int[] sections = link == null ? new int[]{BENCH, REPORT} : pairAvailable
                ? new int[]{AIR, BENCH, PAIR, REPORT} : new int[]{AIR, BENCH, REPORT};
        String[] names = {"Эфир", "Модем", "Пара", "Отчёт"};
        String[] tabs = new String[sections.length];
        for (int i = 0; i < tabs.length; i++) tabs[i] = names[sections[i]];
        picker = w.new Choices(tabs, tabs.length, 0, i -> select(sections[i]));
        picker.asSubnavigation();
        picker.layout.setId(R.id.sound_lab_sections);
        ui.add(navigation, picker.layout, 2);
        for (int i : sections) {
            pages[i] = ui.col();
            ui.add(body, pages[i], 0);
        }
        if (link != null) buildAir(pages[AIR]);
        buildBench(pages[BENCH]);
        if (pairAvailable) buildPair(pages[PAIR]);
        buildReport(pages[REPORT]);
        page = sections[0];
        select(page);
    }

    void choosePair() {
        if (pages[PAIR] != null) picker.choose(PAIR);
    }

    private void select(int target) {
        int previous = page;
        if (previous != target) {
            if (visible) offsets[previous] = scroll.getScrollY();
            stopTests();
        }
        page = target;
        for (int i = 0; i < pages.length; i++) if (pages[i] != null)
            pages[i].setVisibility(i == page ? View.VISIBLE : View.GONE);
        if (visible) {
            refresh();
            SoundWidgets.enter(pages[page],ui.dp(target > previous ? 12 : -12));
            scroll.post(() -> {
                if (!closed && visible && page == target) scroll.scrollTo(0,offsets[target]);
            });
        }
    }

    void visible(boolean shown) {
        visible = shown;
        if (link != null) link.labVisible(shown);
        if (!shown) stopTests();
        handler.removeCallbacks(tick);
        if (shown) tick.run();
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            if (closed || !visible) return;
            refresh();
            handler.postDelayed(this, page == AIR ? 300 : 600);
        }
    };

    private static void set(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private void refresh() {
        long now = SystemClock.uptimeMillis();
        if (page == AIR) {
            var s = link.diagnostics.snapshot(now);
            set(source, s.source());
            set(peak, s.peakLabel());
            for (int i = 0; i < 3; i++) {
                int level = s.levels()[i];
                meters[i].setProgress(s.listening() ? Math.max(0, 100 + level) : 0);
                set(values[i], s.listening() ? (level <= -120 ? "≤ −120" : Integer.toString(level)) : "—");
            }
            boolean measuring = s.measurementMs() > 0;
            set(measure, measuring ? "Остановить замер" : "Измерить фон · 5 с");
            set(noise, s.measurement() + (measuring ? " · " + (s.measurementMs() + 999)/1000 + " с" : ""));
        } else if (page == PAIR) {
            var p = link.probe.snapshot(now);
            pairArt.linked(p.received() > 0);
            pair.setTextColor(p.missed() > 0 ? GOLD : p.active() || p.received() > 0 ? MINT : MUTED);
            set(pair, p.report() + (p.active() ? "\nДо автостопа " + p.secondsLeft() + " с" : ""));
            pairSetup.setVisibility(p.active() ? View.GONE : View.VISIBLE);
            echo.setVisibility(p.active() ? View.GONE : View.VISIBLE);
            set(ping, p.active() ? "Остановить тест" : "Отправить запрос");
        } else if (page == REPORT) {
            if (link != null) {
                var s = link.diagnostics.snapshot(now);
                set(counts[0], Integer.toString(s.sent()));
                set(counts[1], Integer.toString(s.received()));
                set(counts[2], Integer.toString(s.confirmed()));
                set(counts[3], Integer.toString(s.repeated()));
                set(summary, "Дубликаты " + s.duplicates() + "  ·  Сверки " + s.checks()
                        + "\nС несущей " + s.carriers() + " из " + s.frames() + " кадров"
                        + "\nОшибки вывода " + s.failed() + "  ·  Перегрузки " + s.clipping()
                        + "\nОшибки служебных кадров " + s.badControl());
                set(log, s.log().isEmpty() ? "Событий пока нет" : s.log());
            }
            set(runsLog, resultsText());
        }
    }

    private ProgressBar meter(int color) {
        var meter = new ProgressBar(ui.context, null, android.R.attr.progressBarStyleHorizontal);
        meter.setMax(100);
        meter.setProgressTintList(ColorStateList.valueOf(color));
        meter.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        meter.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return meter;
    }

    private void buildAir(LinearLayout body) {
        var card = w.group(body);
        ui.add(card, ui.label("ПИК НА ВХОДЕ", MINT), 0);
        peak = ui.text("—", 20, INK, true);
        source = w.note("");
        ui.add(card, peak, 6);
        ui.add(card, source, 5);
        w.separator(card);
        var legend = ui.row();
        w.cell(legend, w.note("Начало полосы, кГц"), 1, 0);
        legend.addView(w.note("дБFS"));
        ui.add(card, legend, 12);
        for (int i = 0; i < 3; i++) {
            var row = ui.row();
            var name = ui.text(ChatDiagnostics.LABELS[i], 14, INK, true);
            row.addView(name);
            meters[i] = meter(i == 0 ? GOLD : i == 1 ? ACCENT : MINT);
            var size = new LinearLayout.LayoutParams(0, ui.dp(15), 1);
            size.leftMargin = ui.dp(12);
            size.rightMargin = ui.dp(6);
            row.addView(meters[i], size);
            values[i] = ui.text("—", 14, INK, true);
            values[i].setMinWidth(ui.dp(57));
            values[i].setGravity(Gravity.END);
            row.addView(values[i]);
            ui.add(card, row, 12);
        }
        var capture = w.group(body);
        ui.add(capture, w.title("Фон по полосам"), 0);
        ui.add(capture, w.note("Оставьте оба телефона в тишине. Замер использует действующий микрофон чата."), 6);
        measure = ui.button("Измерить фон · 5 с", NIGHT, MINT, () -> {
            long now = SystemClock.uptimeMillis();
            if (link.diagnostics.snapshot(now).measurementMs() > 0)
                link.diagnostics.cancelMeasurement("Замер остановлен");
            else link.diagnostics.startMeasurement(now);
            refresh();
        });
        ui.add(capture, measure, 12);
        noise = ui.text("", 14, INK, false);
        ui.add(capture, noise, 10);
        ui.add(body, w.note("Для каждой полосы берём 90-й процентиль пиков. Низкий фон сам по себе не доказывает, что телефон принимает эту полосу."), 12);
        if (!profile.fixedBand()) ui.add(body, w.note("Проверка пары доступна в «Тихом» и «Ультра»."), 8);
    }

    private void buildBench(LinearLayout body) {
        var card = w.group(body);
        ui.add(card, w.title("Цифровой тест"), 0);
        ui.add(card, w.note("Без звука. Сравним полученный пакет с исходным по байтам."), 6);
        setup = ui.col();
        ui.add(card, setup, 12);
        channel = w.new Choices(new String[]{"Чисто", "Шум", "Эхо", "Пропуск"}, 2, 0, this::strength);
        ui.add(setup, channel.layout, 0);
        strength = ui.col();
        ui.add(setup, strength, 10);
        strength(0);
        ui.add(setup, w.note("Число прогонов"), 10);
        runs = w.new Choices(new String[]{"1", "3", "5"}, 3, 0, i -> {});
        ui.add(setup, runs.layout, 6);
        full = w.check(setup, "Длинный текст · 18 Б", false, "", () -> {});
        if (profile.fixedBand()) compare = w.check(setup, "Сравнить три полосы", false, "", () -> {});
        outcome = ui.text("", 14, MINT, false);
        outcome.setVisibility(View.GONE);
        ui.add(card, outcome, 10);
        results = ui.col();
        results.setId(R.id.sound_bench_result);
        results.setVisibility(View.GONE);
        ui.add(card, results, 0);
        start = ui.button("Проверить модем", NIGHT, ACCENT, this::toggleBench);
        ui.add(card, start, 12);
        benchProgress = meter(MINT);
        benchProgress.setVisibility(View.GONE);
        ui.addFixed(card, benchProgress, 14, 8);
        ui.add(body, w.note("Обычный текст занимает 10 байт. Амплитуда и формат пакета берутся с первой вкладки. Автоповторы отключены."), 12);
        if (profile.fixedBand()) ui.add(body, w.note("На трёх частотах проверяем одинаковые данные с одинаковыми помехами. Для проверки динамика и микрофона откройте «Пара»."), 8);
    }

    private void strength(int choice) {
        strength.removeAllViews();
        strength.setVisibility(choice == 0 ? View.GONE : View.VISIBLE);
        if (choice == 0) { severity = null; return; }
        String[] labels = switch (choice) {
            case 1 -> new String[]{"+12 дБ", "0 дБ", "−12 дБ"};
            case 2 -> new String[]{"8 мс", "28 мс", "50 мс"};
            default -> {
                var values = new String[ModemBench.gapLevels()];
                for (int i=0;i<values.length;i++) values[i] = String.valueOf(ModemBench.gapMs(i));
                yield values;
            }
        };
        String hint = switch (choice) {
            case 1 -> "Отношение сигнала к шуму";
            case 2 -> "Задержка эха · амплитуда 55 %";
            default -> "Длительность пропуска, мс";
        };
        ui.add(strength, w.note(hint), 0);
        severity = w.new Choices(labels, choice == 3 ? 4 : 3, 1, i -> {});
        ui.add(strength, severity.layout, 6);
    }

    private void toggleBench() {
        if (worker != null) { cancelBench(); return; }
        SoundTuning t = tuning.get();
        var scenario = new ModemBench.Scenario(ModemBench.Channel.values()[channel.index()],
                severity == null ? 0 : severity.index(), RUNS[runs.index()], full.isChecked());
        int key = ++generation;
        int bands = compare != null && compare.isChecked() ? 3 : 1;
        setup.setVisibility(View.GONE);
        results.setVisibility(View.GONE);
        results.removeAllViews();
        start.setText("Остановить тест");
        outcome.setVisibility(View.VISIBLE);
        outcome.setText("Подготовка сигнала…");
        benchProgress.setProgress(0);
        benchProgress.setVisibility(View.VISIBLE);
        worker = new Thread(() -> {
            try {
                ModemBench.Result[] group = new ModemBench.Result[bands];
                for (int i = 0; i < bands; i++) {
                    final int band = i;
                    SoundProfile target = bands == 1 ? profile : i == 0 ? SoundProfile.QUIET : SoundProfile.ULTRA;
                    SoundTuning selected = bands == 1 ? t :
                            new SoundTuning(t.level(),t.gapMs(),1,t.turnaroundMs(),t.shortText(),i == 2);
                    group[i] = ModemBench.run(target, selected, scenario, (run, total, pct) -> handler.post(() -> {
                        if (closed || generation != key) return;
                        int current = run + band * total;
                        benchProgress.setProgress(((current-1)*100 + pct)/(total*bands));
                        outcome.setText("Прогон " + current + " из " + (total*bands) + " · " + pct + " %");
                    }));
                }
                handler.post(() -> {
                    if (closed || generation != key) return;
                    for (int i = bands-1; i >= 0; i--) history.result(group[i]);
                    if (bands == 1) endBench(group[0].report());
                    else compareScores(group);
                });
            } catch (CancellationException ignored) {
                // User left the page or stopped the test.
            } catch (RuntimeException | LinkageError failure) {
                handler.post(() -> {
                    if (!closed && generation == key) endBench("Модем недоступен. Повторите после окончания передачи.");
                });
            }
        }, "mayak-modem-test");
        worker.setPriority(Thread.NORM_PRIORITY - 1);
        worker.start();
    }

    private void cancelBench() {
        if (worker == null) return;
        generation++;
        worker.interrupt();
        endBench("Тест остановлен");
    }

    private void compareScores(ModemBench.Result[] group) {
        int matches = 0, attempts = 0;
        for (var r : group) {
            matches += r.exact();
            attempts += r.attempts();
            var row = ui.row();
            var label = ui.text(r.band() + " кГц", 14, INK, true);
            w.cell(row, label, 1, 0);
            int color = r.exact() == r.attempts() ? MINT : r.exact() == 0 ? ERROR : GOLD;
            row.addView(ui.text(r.exact() + " из " + r.attempts(), 14, color, true));
            ui.add(results,row,9);
            var strip = ui.row();
            strip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            for (int i=0; i<r.attempts(); i++) {
                var cell = new View(ui.context);
                cell.setBackground(ui.card(i < r.exact() ? color : 0xff48555c,0,3));
                var size = new LinearLayout.LayoutParams(0,ui.dp(5),1);
                if (i > 0) size.leftMargin = ui.dp(3);
                strip.addView(cell,size);
            }
            ui.add(results,strip,5);
        }
        results.setVisibility(View.VISIBLE);
        endBench(group[0].scenario().label() + " · " + group[0].bytes() + " Б\nСовпало " + matches + " из " + attempts);
        SoundWidgets.enter(results,ui.dp(8));
    }

    private void endBench(String text) {
        worker = null;
        start.setText("Проверить модем");
        outcome.setText(text);
        setup.setVisibility(View.VISIBLE);
        benchProgress.setVisibility(View.GONE);
        outcome.post(() -> {
            if (visible && !closed && page == BENCH)
                outcome.requestRectangleOnScreen(new android.graphics.Rect(0,0,outcome.getWidth(),
                        outcome.getHeight()+(results.isShown() ? results.getHeight() : 0)+ui.dp(65)),true);
        });
    }

    private void buildPair(LinearLayout body) {
        var card = w.group(body);
        pairArt = new PairArtView(ui.context);
        pairArt.setId(R.id.chat_pair_art);
        ui.addFixed(card, pairArt, ui.context.getResources().getConfiguration().screenHeightDp < 730 ? 66 : 91, 0);
        var title = w.title("Проверка связи");
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        ui.add(card, title, 4);
        var instruction = w.note("Выберите одну полосу на обоих телефонах. На одном включите ответчик, с другого отправьте запрос.");
        instruction.setGravity(Gravity.CENTER_HORIZONTAL);
        instruction.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        ui.add(card, instruction, 6);
        pairSetup = ui.col();
        ui.add(card, pairSetup, 10);
        ui.add(pairSetup, w.note("Число запросов"), 0);
        rounds = w.new Choices(new String[]{"1", "3", "5"}, 3, 0, i -> {});
        ui.add(pairSetup, rounds.layout, 6);
        echo = ui.button("Включить ответчик", INK, SoundWidgets.LILAC, () -> beginPair(0));
        ui.add(card, echo, 12);
        ping = ui.button("Отправить запрос", NIGHT, ACCENT, () -> {
            if (link.probe.active(SystemClock.uptimeMillis())) { link.probe.stop(); refresh(); }
            else beginPair(RUNS[rounds.index()]);
        });
        ui.add(card, ping, 9);
        pair = ui.text("", 15, MINT, true);
        ui.add(card, pair, 14);
        pairNote = ui.text("", 13, GOLD, false);
        ui.add(card, pairNote, 4);
        ui.add(body, w.note("Тест передаёт коды через динамик, не добавляя их в чат. Ответчик остановится при выходе, через 3 минуты или после 8 ответов."), 10);
        ui.add(body, w.note("Замер включает путь туда и обратно. Запрос и ответ передаются по одному разу."), 8);
    }

    private void beginPair(int count) {
        long now = SystemClock.uptimeMillis();
        if (!link.diagnostics.snapshot(now).listening()) {
            pairNote.setText("Дождитесь включения микрофона в чате.");
            return;
        }
        SoundTuning current = tuning.get();
        if (!current.equals(SoundTuning.load(ui.context, profile)) || !options.get().equals(link.options())) {
            pairNote.setText("Сначала сохраните изменения и заново откройте тест.");
            return;
        }
        pairNote.setText("");
        link.probe.start(profile, current, count, now);
        refresh();
    }

    private void buildReport(LinearLayout body) {
        var card = w.group(body);
        ui.add(card, w.title("Сводка сеанса"), 0);
        if (link != null) {
            String[] captions = {"Отправлено","Принято","Подтверждено","Досылки"};
            var config = ui.context.getResources().getConfiguration();
            int cardWidth = Math.min(config.screenWidthDp - 16, 500) - 28 - 26;
            float longest = ui.text("",12,INK,false).getPaint().measureText(captions[2]);
            int columns = 2 * longest + ui.dp(49) <= ui.dp(cardWidth) ? 2 : 1;
            for (int i = 0; i < captions.length; i += columns) {
                var row = ui.row();
                for (int k = i; k < i+columns; k++) {
                    var tile = columns == 2 ? ui.col() : ui.row();
                    tile.setBackground(ui.card(k == 1 || k == 2 ? 0xff1a3736 : 0xff2b293d,0,14));
                    ui.inset(tile,10,9);
                    counts[k] = ui.text("0",columns == 2 ? 21 : 16,k == 1 || k == 2 ? MINT : ACCENT, true);
                    var label = ui.text(captions[k],12,INK,false);
                    if (columns == 2) {
                        ui.add(tile,counts[k],0);
                        ui.add(tile,label,2);
                    } else {
                        w.cell(tile,label,1,0);
                        tile.addView(counts[k]);
                    }
                    w.cell(row,tile,1,k == i ? 0 : 7);
                }
                ui.add(card,row,i == 0 ? 11 : 7);
            }
            summary = ui.text("", 13, MUTED, false);
            summary.setLineSpacing(ui.dp(5),1f);
            ui.add(card, summary, 10);
        }
        ui.add(card, w.note("Без текста переписки, аудио и идентификаторов устройств."), 9);
        ui.add(card, ui.button("Скопировать отчёт", NIGHT, MINT, () -> copy(false)), 12);
        ui.add(card, ui.button("Скопировать JSON", INK, SoundWidgets.LILAC, () -> copy(true)), 8);
        var clear = ui.button("Очистить показатели", MUTED, NIGHT, this::clear);
        ui.add(card, clear, 8);
        notice = ui.text("", 13, MINT, true);
        ui.add(card, notice, 5);
        var runs = w.group(body);
        ui.add(runs, w.title("Последние прогоны"), 0);
        runsLog = ui.text("", 14, MUTED, false);
        ui.add(runs, runsLog, 8);
        if (link != null) {
            var timeline = w.group(body);
            ui.add(timeline, w.title("События сеанса"), 0);
            log = ui.text("", 13, MUTED, false);
            ui.add(timeline, log, 9);
        }
    }

    private void clear() {
        long now = SystemClock.uptimeMillis();
        if (now >= confirmClear) {
            confirmClear = now + 4000;
            notice.setText("Нажмите ещё раз в течение 4 с. Чат сохранится.");
            handler.postDelayed(() -> {
                if (confirmClear != 0 && SystemClock.uptimeMillis() >= confirmClear) notice.setText("");
            }, 4100);
            return;
        }
        confirmClear = 0;
        history.reset();
        if (link != null) link.probe.clear();
        if (pairNote != null) pairNote.setText("");
        outcome.setVisibility(View.GONE);
        results.removeAllViews();
        results.setVisibility(View.GONE);
        notice.setText("Показатели очищены");
        refresh();
    }

    private String resultsText() {
        StringBuilder text = new StringBuilder();
        for (var result : history.results()) {
            if (text.length() > 0) text.append("\n\n");
            text.append(result.report());
        }
        return text.length() == 0 ? "Нет результатов модема" : text.toString();
    }

    private String describe(SoundTuning t, ChatOptions settings) {
        String text = profile.label + (t.highBand() ? " · верхняя полоса" : "") + " · амплитуда " + t.level()
                + "% · копий " + t.copies() + " · пауза " + t.gapMs() + " мс · короткий кадр " + (t.shortText() ? "да" : "нет");
        if (link == null) return text;
        return text + "\nМикрофон " + settings.mic().label + " · порог " + settings.carrierDb()
                + " дБFS · защита " + settings.guardMs() + " мс · до приёма " + t.turnaroundMs()
                + " мс · досылок " + settings.retries() + (profile == SoundProfile.QUIET ? " · задержка " + settings.retrySeconds() + " с" : "")
                + (settings.passive() ? "\nПассивный приём" : "");
    }

    private void copy(boolean json) {
        confirmClear = 0;
        StringBuilder text = new StringBuilder("Маяк · звуковой чат · Android API ").append(Build.VERSION.SDK_INT);
        text.append("\nСохранённые настройки\n").append(describe(SoundTuning.load(ui.context, profile),
                ChatOptions.load(ui.context, profile)));
        if (link != null) {
            long now = SystemClock.uptimeMillis();
            var s = link.diagnostics.snapshot(now);
            text.append("\n\nЧат с начала сеанса\n").append(s.counts()).append("\n").append(s.source())
                    .append("\n").append(s.measurement()).append("\n\nПара\n")
                    .append(link.probe.snapshot(now).report())
                    .append("\n\nПоследние события\n").append(s.log());
        }
        if (history.results().length != 0) text.append("\n\nЦифровые тесты\n").append(resultsText());
        try {
            String value = json ? SoundLabReport.json(profile, SoundTuning.load(ui.context,profile),
                    ChatOptions.load(ui.context,profile), history, link, SystemClock.uptimeMillis()) : text.toString();
            ui.context.getSystemService(ClipboardManager.class).setPrimaryClip(
                    ClipData.newPlainText("Маяк · диагностика", value));
            notice.setText(json ? "JSON в буфере обмена" : "Отчёт в буфере обмена");
        } catch (RuntimeException | JSONException unavailable) {
            notice.setText("Нет доступа к буферу обмена");
        }
    }

    private void stopTests() {
        cancelBench();
        if (link != null) {
            link.probe.stop();
            if (link.diagnostics.snapshot(SystemClock.uptimeMillis()).measurementMs() > 0)
                link.diagnostics.cancelMeasurement("Замер остановлен");
        }
    }

    void close() {
        closed = true;
        if (link != null) link.labVisible(false);
        stopTests();
        handler.removeCallbacksAndMessages(null);
    }
}
