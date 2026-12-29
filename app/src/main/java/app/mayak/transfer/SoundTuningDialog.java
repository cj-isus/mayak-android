package app.mayak.transfer;

import static app.mayak.transfer.Design.*;
import static app.mayak.transfer.SoundWidgets.ACCENT;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Switch;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;

/** One draft across all tabs. Only Save changes the active profile. */
final class SoundTuningDialog {
    private final Design ui;
    private final SoundWidgets widgets;
    private final SoundProfile profile;
    private final ChatLink link;
    private final boolean example;
    private final List<byte[]> packets, compact;
    private final SoundTuning saved;
    private final ChatOptions options;
    private final int payloadBytes;
    private final EnumMap<SoundTuning.Control, SoundWidgets.Slider> sliders = new EnumMap<>(SoundTuning.Control.class);
    private final EnumMap<ChatOptions.Range, SoundWidgets.Slider> advanced = new EnumMap<>(ChatOptions.Range.class);
    private SoundWidgets.Choices mic, presets, tabs;
    private TextView band, estimate, detail, presetHint, micHint;
    private Switch shortText, highBand, seen, announce, passive;
    private LinearLayout automatic, recovery;
    private TextView reset, closeLab, save;
    private LinearLayout controls, menu;
    private boolean ready;
    private SoundLabPanel lab;
    private final int[] offsets = new int[3];
    private int page = -1;
    private ScrollView scroll;
    private LinearLayout content;
    private LinearLayout[] pages;
    private LinearLayout timing;

    SoundTuningDialog(Design ui, SoundProfile profile, ChatLink link, Protocol.Payload payload) {
        this.ui = ui;
        this.widgets = new SoundWidgets(ui);
        this.profile = profile;
        this.link = link;
        saved = SoundTuning.load(ui.context, profile);
        options = ChatOptions.load(ui.context, profile);
        example = payload == null;
        Protocol.Payload sample = example ? new Protocol.Payload(Protocol.Kind.TEXT, "",
                "Привет".getBytes(StandardCharsets.UTF_8)) : payload;
        payloadBytes = sample.bytes.length;
        packets = Protocol.frames(sample, Protocol.AUDIO_CHUNK);
        compact = profile.fixedBand() ? Protocol.soundFrames(sample, true) : packets;
    }

    Dialog show(Runnable dismissed) {
        return show(dismissed, false);
    }

    Dialog show(Runnable dismissed, boolean pairFirst) {
        Dialog dialog = new Dialog(ui.context, android.R.style.Theme_Material_Dialog_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = ui.col();
        root.setBackground(ui.surface(0xff1a292f, NIGHT, LINE, 25));
        ui.inset(root, 14, 14);
        var head = ui.row();
        var config = ui.context.getResources().getConfiguration();
        boolean narrow = config.screenWidthDp / config.fontScale < 230;
        if (config.screenWidthDp >= 365 && config.fontScale <= 1.15f) {
            var mark = new SignalArtwork.Icon(ui.context, SignalArtwork.Mark.SOUND, ACCENT, 21);
            mark.setBackground(ui.card(SoundWidgets.LILAC, 0, 14));
            var size = new LinearLayout.LayoutParams(ui.dp(42),ui.dp(42));
            size.rightMargin = ui.dp(11);
            head.addView(mark, size);
        }
        var summary = ui.col();
        var title = ui.text(narrow ? profile.label : "Звук · " + profile.label,
                config.fontScale > 1.25f ? 17 : 20, INK, true);
        androidx.core.view.ViewCompat.setAccessibilityHeading(title,true);
        ui.add(summary, title, 0);
        band = widgets.note("");
        if (narrow) band.setTextSize(11);
        ui.add(summary, band, 3);
        widgets.cell(head, summary, 1, 0);
        reset = ui.button("Сбросить", MUTED, Color.TRANSPARENT, this::reset);
        reset.setSoundEffectsEnabled(false);
        reset.setTextSize(13);
        ui.inset(reset, 6, 6);
        head.addView(reset);
        ui.add(root, head, 0);
        tabs = widgets.new Choices(new String[]{"Основные", "Канал", "Тесты"}, 3, 0, this::page);
        ui.add(root, tabs.layout, 9);
        menu = ui.col();
        if (config.screenHeightDp >= 590 && config.fontScale <= 1.4f) ui.add(root, menu, 0);
        scroll = new ScrollView(ui.context);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        content = ui.col();
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        timing = ui.tile(0xff1a302f, 0xff2e514d, 15);
        estimate = ui.text("", 14, MINT, true);
        detail = widgets.note("");
        estimate.setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED);
        detail.setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED);
        ui.add(timing, estimate, 0);
        ui.add(timing, detail, 3);
        // Keep the controls reachable on shallow screens and with large system fonts.
        if (config.screenHeightDp >= 540 && (config.fontScale <= 1.4f || config.screenHeightDp >= 740))
            ui.add(root, timing, 9);
        controls = ui.row();
        var cancel = ui.button("Отмена", INK, PANEL, dialog::dismiss);
        cancel.setSoundEffectsEnabled(false);
        if (narrow) {
            cancel.setTextSize(13);
            ui.inset(cancel,3,7);
        }
        widgets.cell(controls, cancel, .82f, 0);
        save = ui.button("Сохранить", NIGHT, ACCENT, () -> {
            settings().save(ui.context, profile);
            if (link != null) {
                ChatOptions selected = chatOptions();
                selected.save(ui.context, profile);
                link.configure(profile, selected);
            }
            dialog.dismiss();
        });
        save.setSoundEffectsEnabled(false);
        if (narrow) {
            save.setTextSize(13);
            ui.inset(save,3,7);
        }
        widgets.cell(controls, save, 1.18f, 8);
        ui.add(root, controls, 10);
        closeLab = ui.button("Закрыть", INK, PANEL, dialog::dismiss);
        closeLab.setSoundEffectsEnabled(false);
        ui.add(root, closeLab, 8);
        pages = new LinearLayout[]{ui.col(), ui.col(), ui.col()};
        basics(pages[0]);
        channel(pages[1]);
        lab = new SoundLabPanel(widgets, link, profile, this::settings, this::chatOptions);
        if (menu.getParent() == null) ui.add(pages[2], menu, 0);
        lab.build(pages[2], menu, scroll);
        ready = true;
        refresh();
        if (pairFirst && link != null && profile.fixedBand()) {
            lab.choosePair();
            tabs.choose(2);
        } else page(0);
        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            lab.close();
            dismissed.run();
        });
        dialog.setCanceledOnTouchOutside(true);
        var window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.CENTER);
        window.setDimAmount(.64f);
        dialog.show();
        var metrics = ui.context.getResources().getDisplayMetrics();
        int reserved = ui.dp(82);
        if (ui.context instanceof android.app.Activity activity) {
            var insets = androidx.core.view.ViewCompat.getRootWindowInsets(activity.getWindow().getDecorView());
            if (insets != null) {
                var bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()
                        | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
                reserved = Math.max(reserved, bars.top + bars.bottom + ui.dp(16));
            }
        }
        window.setLayout(Math.min(ui.dp(500), metrics.widthPixels - ui.dp(16)),
                Math.min(ui.dp(860), metrics.heightPixels - reserved));
        return dialog;
    }

    private void page(int target) {
        if (page == target) return;
        int previous = page;
        if (page >= 0) offsets[page] = scroll.getScrollY();
        page = target;
        content.removeAllViews();
        ui.add(content, pages[page], 0);
        if (timing.getParent() == null) ui.add(content, timing, 9);
        // Reserve the action's height so the navigation never jumps when switching pages.
        reset.setVisibility(page == 2 ? View.INVISIBLE : View.VISIBLE);
        menu.setVisibility(page == 2 ? View.VISIBLE : View.GONE);
        timing.setVisibility(page == 2 ? View.GONE : View.VISIBLE);
        actions();
        lab.visible(page == 2);
        if (previous >= 0) SoundWidgets.enter(pages[page], ui.dp(target > previous ? 14 : -14));
        scroll.post(() -> { if (page == target) scroll.scrollTo(0, offsets[target]); });
    }

    private void actions() {
        boolean edited = !settings().equals(saved) || !chatOptions().equals(options);
        boolean justTests = page == 2 && !edited;
        controls.setVisibility(justTests ? View.GONE : View.VISIBLE);
        closeLab.setVisibility(justTests ? View.VISIBLE : View.GONE);
        band.setTextColor(edited ? ACCENT : MUTED);
        androidx.core.view.ViewCompat.setStateDescription(save, edited ? "Есть несохранённые изменения" : null);
    }

    private void basics(LinearLayout body) {
        var card = widgets.group(body);
        ui.add(card, widgets.title("Режим передачи"), 0);
        presets = widgets.new Choices(new String[]{"Скорость", "Баланс", "Запас"}, 3, -1, this::preset);
        ui.add(card, presets.layout, 10);
        presetHint = widgets.note("");
        ui.add(card, presetHint, 9);
        if (profile.fixedBand()) {
            widgets.separator(card);
            shortText = widgets.check(card, "Ускорять короткие сообщения", saved.shortText(),
                    "До 16 байт UTF-8. Подходит для «Привет» и коротких кодов.", this::refresh);
        }
        if (profile == SoundProfile.ULTRA) {
            highBand = widgets.check(card, ui.context.getString(R.string.ultra_high_band), saved.highBand(),
                    "Если сигнал теряется, попробуйте основную полосу.", this::refresh);
        } else if (profile == SoundProfile.QUIET) {
            ui.add(card, ui.text("Некоторые люди слышат эти частоты.", 13, GOLD, false), 8);
        }
        var levels = widgets.group(body);
        slider(levels, SoundTuning.Control.LEVEL, "Меняет амплитуду сигнала внутри приложения. Громкость телефона остаётся прежней.");
        widgets.separator(levels);
        slider(levels, SoundTuning.Control.COPIES, "Копии передаются подряд, даже если первая дошла.");
        if (link != null) {
            var service = widgets.group(body);
            ui.add(service, widgets.title("В чате"), 0);
            passive = widgets.check(service, "Пассивный приём", options.passive(),
                    "Без автоматических ответов, досылок и объявлений. Вручную отправлять можно.", this::refresh);
            automatic = ui.col();
            ui.add(service, automatic, 0);
            widgets.separator(automatic);
            seen = widgets.check(automatic, "Отметка «Просмотрено»", options.seen(),
                    "Если выключить, собеседник увидит только подтверждение доставки.", this::refresh);
            if (profile != SoundProfile.QUIET) {
                widgets.separator(automatic);
                announce = widgets.check(automatic, "Объявлять о присутствии", options.announce(),
                        "Периодически сообщать другим телефонам, что вы рядом.", this::refresh);
            }
        }
        ui.add(body, widgets.note("Настройки сохраняются отдельно для каждого профиля."), 12);
    }

    private void channel(LinearLayout body) {
        if (link != null) {
            var input = widgets.group(body);
            ui.add(input, widgets.title("Источник микрофона"), 0);
            String[] labels = new String[ChatOptions.Mic.values().length];
            for (var m : ChatOptions.Mic.values()) labels[m.ordinal()] = m.label;
            mic = widgets.new Choices(labels, 2, options.mic().ordinal(), i -> refresh());
            ui.add(input, mic.layout, 10);
            micHint = widgets.note("");
            ui.add(input, micHint, 9);
            recovery = widgets.group(body);
            option(recovery, ChatOptions.Range.RETRIES, "Лимит досылок", "",
                    "Число повторов без подтверждения. Ноль отключает досылки и сверки.");
            if (profile == SoundProfile.QUIET) {
                widgets.separator(recovery);
                option(recovery, ChatOptions.Range.RETRY_DELAY, "До первого повтора", "с",
                        "Для короткого пакета. В свободном эфире к паузе добавляется до 4 с, чтобы телефоны не заговорили одновременно.");
            }
            var detection = widgets.group(body);
            option(detection, ChatOptions.Range.CARRIER, "Порог несущей", "дБFS",
                    "Для частот от 18 кГц. Ниже порог — чаще ждём слабый сигнал. Декодер работает независимо.");
            widgets.separator(detection);
            option(detection, ChatOptions.Range.GUARD, "После сигнала", "мс",
                    "Защитная пауза перед служебным ответом. В «Тихом» действует и для ваших сообщений.");
        }
        var rhythm = widgets.group(body);
        slider(rhythm, SoundTuning.Control.GAP, "Тишина между пакетами и их копиями.");
        if (link != null) {
            widgets.separator(rhythm);
            slider(rhythm, SoundTuning.Control.TURNAROUND, "Даёт эху затихнуть, прежде чем микрофон снова включится.");
        } else {
            ui.add(body, widgets.note("Параметры микрофона и досылок находятся в звуковом чате."), 12);
        }
    }

    private void option(LinearLayout body, ChatOptions.Range range, String title, String unit, String note) {
        int initial = switch (range) {
            case RETRIES -> options.retries();
            case RETRY_DELAY -> options.retrySeconds();
            case CARRIER -> options.carrierDb();
            case GUARD -> options.guardMs();
        };
        advanced.put(range, widgets.new Slider(body, title, unit, range.min, range.max, range.step, initial,
                note, this::refresh));
    }

    private void slider(LinearLayout body, SoundTuning.Control c, String help) {
        sliders.put(c, widgets.new Slider(body, c.title, c.unit, c.min, c.max, c.step, saved.value(c), help,
                this::refresh));
    }

    private int value(SoundTuning.Control c) {
        return sliders.containsKey(c) ? sliders.get(c).value() : saved.value(c);
    }

    private SoundTuning settings() {
        return new SoundTuning(value(SoundTuning.Control.LEVEL), value(SoundTuning.Control.GAP),
                value(SoundTuning.Control.COPIES), value(SoundTuning.Control.TURNAROUND),
                shortText != null && shortText.isChecked(), highBand != null && highBand.isChecked());
    }

    private ChatOptions chatOptions() {
        if (link == null) return options;
        return new ChatOptions(advanced.get(ChatOptions.Range.RETRIES).value(),
                advanced.containsKey(ChatOptions.Range.RETRY_DELAY) ? advanced.get(ChatOptions.Range.RETRY_DELAY).value()
                        : options.retrySeconds(),
                advanced.get(ChatOptions.Range.CARRIER).value(), advanced.get(ChatOptions.Range.GUARD).value(),
                seen.isChecked(), announce == null ? options.announce() : announce.isChecked(), ChatOptions.Mic.values()[mic.index()],
                passive.isChecked());
    }

    private void preset(int index) {
        ready = false;
        sliders.get(SoundTuning.Control.COPIES).set(index + 1);
        sliders.get(SoundTuning.Control.GAP).set(index == 2 ? 700 : 500);
        if (shortText != null) shortText.setChecked(true);
        ready = true;
        refresh();
    }

    private void reset() {
        ready = false;
        if (shortText != null) shortText.setChecked(true);
        if (highBand != null) highBand.setChecked(false);
        sliders.forEach((c, slider) -> slider.set(c == SoundTuning.Control.COPIES ? SoundTuning.defaultCopies(profile) : c.initial));
        advanced.forEach((c, slider) -> slider.set(c.initial));
        if (mic != null) mic.mark(0);
        if (passive != null) passive.setChecked(false);
        if (seen != null) seen.setChecked(true);
        if (announce != null) announce.setChecked(true);
        ready = true;
        refresh();
        tabs.choose(0);
        offsets[0] = 0;
        scroll.scrollTo(0, 0);
    }

    private void refresh() {
        if (!ready) return;
        var t = settings();
        int slot = t.copies() - 1;
        if (t.gapMs() != (slot == 2 ? 700 : 500) || (profile.fixedBand() && !t.shortText())) slot = -1;
        presets.mark(slot);
        presetHint.setText(switch (slot) {
            case 0 -> "Одна копия. Пауза между пакетами 500 мс.";
            case 1 -> "Две копии. Пауза 500 мс.";
            case 2 -> "Три копии. Пауза 700 мс. Для нестабильного приёма.";
            default -> "Свои параметры · копий " + t.copies() + " · пауза " + t.gapMs() + " мс";
        });
        if (link != null) {
            automatic.setVisibility(passive.isChecked() ? View.GONE : View.VISIBLE);
            recovery.setVisibility(passive.isChecked() ? View.GONE : View.VISIBLE);
        }
        if (mic != null) micHint.setText(switch (chatOptions().mic()) {
            case AUTO -> "Без обработки, если доступно. Иначе — режим распознавания.";
            case RAW -> "Запрос прямого входа. На неподдерживаемом устройстве включится резервный режим.";
            case VOICE -> "Вход Android для распознавания речи. Сравните с обычным микрофоном.";
            case MIC -> "Стандартный микрофон Android. Обработка зависит от телефона.";
        });
        band.setText(profile.bandLabel(t.highBand()));
        actions();
        var frames = t.shortText() ? compact : packets;
        double seconds = ChatPlayback.estimate(frames, profile, t, link != null).seconds();
        var ru = Locale.forLanguageTag("ru");
        if (example && link != null)
            estimate.setText(String.format(ru, "«Привет» · до приёма ≈ %.1f с", seconds));
        else
            estimate.setText(String.format(ru, "%s ≈ %.1f с%s",
                    link != null ? "До возврата к приёму" : "Один проход", seconds, example ? " для «Привет»" : ""));
        String kind = Protocol.isShortSoundPacket(frames.get(0)) ? "Короткий кадр" : "Пакетов " + frames.size();
        detail.setText(kind + " · " + payloadBytes + " Б · " + t.copies() + (t.copies() == 1 ? " копия" : " копии"));
    }
}
