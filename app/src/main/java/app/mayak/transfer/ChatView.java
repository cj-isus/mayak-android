package app.mayak.transfer;

import static app.mayak.transfer.Design.*;
import static app.mayak.transfer.SignalArtwork.Mark.*;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat;

import java.util.function.Consumer;

final class ChatView {
    private static final int ACCENT = Channel.SOUND.color;
    private static final int SURFACE = 0xff1c292f;
    private static final int OUTGOING = 0xff302b41;
    private static final int QUOTE_SURFACE = 0xff252134;
    private static final int OUTLINE = 0xff514560;
    private static final int DARK_INK = 0xff231d30;
    private static final int ROW_HEIGHT = 48;

    final EditText input;
    final ChatSignalView spectrum;
    private final TextView retry;
    final SoundWidgets.Choices profiles;

    private final Design ui;
    private final Context context;
    private final FrameLayout monitor, fold;
    private final LinearLayout draftInfo;
    private final TextView estimate;
    private final Runnable testPair, retryAction;
    private String recoveryAction, recoveryHint;
    private boolean missingMic;
    private boolean folded, autoFolded;
    private SoundProfile selected;
    private SoundTuning tuning;
    private Protocol.Payload previewFile;
    private int previewBytes = -1;
    private TextView tryPair;
    private PairArtView pairIllustration;
    private final ScrollView scroll;
    private final LinearLayout body;
    private final LinearLayout messages;
    private final TextView status, counter, latest, accessoryTitle, accessorySubtitle;
    private final View dot;
    private final FrameLayout send, attach;
    private final LinearLayout accessory;
    private final SignalArtwork.Icon sendArrow, sendWave, accessoryFile, accessoryReply;
    private final ProgressBar spinner;
    private final PlaybackRing playbackRing;
    private final LinearLayout transfer;
    private final TextView transferStatus, transferTime;
    private final ProgressBar transferBar;
    private final java.util.Map<Long,TextView> labels = new java.util.HashMap<>();
    private final java.util.Map<Long,View> unread = new java.util.HashMap<>();
    private final java.util.function.LongPredicate seen;
    private String peer, serviceLabel, connectionLabel;
    private boolean listening;
    private final Runnable expirePeer = () -> { peer=null; renderStatus(); };
    private View empty;
    private boolean compactEmpty, minimalEmpty;
    private TextView emptyTitle, emptyHint;
    private PopupWindow menu;
    private int pending;
    private boolean readingEnd = true;
    private boolean sending;
    private boolean preparing;
    private boolean followScheduled;
    private boolean smoothFollow;
    private boolean overLimit;
    private int sendFill, dotFill;
    private TextView expandedDelivery;

    ChatView(Design ui, LinearLayout root, LinearLayout body, LinearLayout microphone, SoundWidgets.Choices profiles,
             Runnable testPair, Runnable retryAction,
             String draft, Consumer<String> changeDraft, Runnable attachAction, Runnable removeAccessory,
             Runnable sendAction, java.util.function.LongPredicate seen) {
        this.ui = ui;
        this.profiles = profiles;
        this.testPair = testPair;
        this.retryAction = retryAction;
        this.seen = seen;
        context = ui.context;
        this.body = body;
        scroll = (ScrollView) body.getParent();
        scroll.setId(R.id.chat_conversation_scroll);

        LinearLayout connection = ui.col();
        connection.setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(4));
        dot = new View(context);
        microphone.addView(dot, new LinearLayout.LayoutParams(ui.dp(5), ui.dp(5)));
        status = ui.text("", 12, MUTED, false);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(0, -2, 1);
        statusParams.leftMargin = ui.dp(8);
        microphone.addView(status, statusParams);
        ui.add(connection, profiles.layout, 0);
        spectrum = new ChatSignalView(context);
        monitor = new FrameLayout(context);
        monitor.addView(spectrum, new FrameLayout.LayoutParams(-1,-1));
        folded = context.getSharedPreferences("chat.appearance", Context.MODE_PRIVATE).getBoolean("foldSpectrum", false);
        fold = action("Свернуть спектр", BACK, INK, () -> toggleChart());
        fold.setId(R.id.chat_chart_toggle);
        fold.setSoundEffectsEnabled(false);
        monitor.addView(fold, new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.TOP | Gravity.END));
        chartState(false);
        float fontScale = context.getResources().getConfiguration().fontScale;
        int spectrumHeight = 118 + Math.round(36 * Math.max(0, fontScale - 1));
        ui.addFixed(connection, monitor, folded ? 48 : spectrumHeight, 7);
        retry = ui.button("Подключить микрофон", INK, PANEL, retryAction);
        retry.setSoundEffectsEnabled(false);
        retry.setVisibility(View.GONE);
        ui.add(connection, retry, 4);
        root.addView(connection, 1, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout timeline = new FrameLayout(context);
        int scrollPosition = root.indexOfChild(scroll);
        root.removeView(scroll);
        timeline.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        root.addView(timeline, scrollPosition, new LinearLayout.LayoutParams(-1, 0, 1));
        body.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(12));
        body.setGravity(Gravity.CENTER_VERTICAL);
        messages = ui.col();
        ui.add(body, messages, 0);
        showEmpty();
        latest = ui.button("К последним", INK, SURFACE, () -> goToEnd(true));
        latest.setId(R.id.chat_latest);
        latest.setTextSize(13);
        latest.setMinHeight(ui.dp(48));
        latest.setVisibility(View.GONE);
        FrameLayout.LayoutParams latestPosition = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        latestPosition.setMargins(ui.dp(12), 0, ui.dp(12), ui.dp(10));
        timeline.addView(latest, latestPosition);
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            readingEnd = remaining() <= ui.dp(48);
            updateLatest();
            visibleMessages();
        });
        scroll.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (b - t != oldB - oldT && readingEnd) goToEnd(false);
        });

        LinearLayout composer = ui.col();
        composer.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(9));
        composer.setBackgroundColor(NIGHT);
        root.addView(composer, new LinearLayout.LayoutParams(-1, -2));
        transfer=ui.col();
        transfer.setBackground(ui.card(OUTGOING,OUTLINE,14));
        ui.inset(transfer,12,8);
        LinearLayout info=ui.row();
        transferStatus=ui.text("Подготовка сигнала…",12,INK,true);
        transferStatus.setId(R.id.chat_transfer_status);
        info.addView(transferStatus,new LinearLayout.LayoutParams(0,-2,1));
        transferTime=ui.text("",12,ACCENT,true);
        info.addView(transferTime);
        ui.add(transfer,info,0);
        transferBar=new ProgressBar(context,null,android.R.attr.progressBarStyleHorizontal);
        transferBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        transferBar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        transferBar.setProgressBackgroundTintList(ColorStateList.valueOf(OUTLINE));
        transferBar.setMax(1000);
        transferBar.setId(R.id.chat_transfer_progress);
        transferBar.setContentDescription("Передача звукового сигнала");
        ui.addFixed(transfer,transferBar,6,4);
        transfer.setVisibility(View.GONE);
        ui.add(composer,transfer,0);
        draftInfo = ui.row();
        draftInfo.setVisibility(View.GONE);
        ui.inset(draftInfo, 6, 3);
        estimate = ui.text("", 12, MINT, true);
        estimate.setId(R.id.chat_draft_estimate);
        draftInfo.addView(estimate, new LinearLayout.LayoutParams(0,-2,1));
        counter = ui.text("", 12, MUTED, false);
        counter.setId(R.id.chat_draft_bytes);
        counter.setGravity(Gravity.END);
        counter.setPadding(ui.dp(6),0,0,0);
        draftInfo.addView(counter);
        ui.add(composer, draftInfo, 1);

        accessory = ui.row();
        accessory.setId(R.id.chat_draft_accessory);
        accessory.setBackground(ui.card(OUTGOING, OUTLINE, 15));
        accessory.setPadding(ui.dp(6), 0, ui.dp(2), 0);
        FrameLayout badge = new FrameLayout(context);
        accessoryFile = icon(FILE, ACCENT, 20);
        accessoryReply = icon(REPLY, ACCENT, 20);
        badge.addView(accessoryFile, new FrameLayout.LayoutParams(-1, -1));
        badge.addView(accessoryReply, new FrameLayout.LayoutParams(-1, -1));
        accessory.addView(badge, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)));
        LinearLayout preview = ui.col();
        accessoryTitle = ui.text("", 12, ACCENT, true);
        accessorySubtitle = ui.text("", 13, INK, false);
        accessorySubtitle.setSingleLine(true);
        accessorySubtitle.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(preview, accessoryTitle, 0);
        ui.add(preview, accessorySubtitle, 3);
        accessory.addView(preview, new LinearLayout.LayoutParams(0, -2, 1));
        FrameLayout remove = action("Убрать из черновика", CLOSE, MUTED, removeAccessory);
        remove.setId(R.id.chat_remove_accessory);
        accessory.addView(remove, new LinearLayout.LayoutParams(ui.dp(ROW_HEIGHT), ui.dp(ROW_HEIGHT)));
        accessory.setVisibility(View.GONE);
        ui.add(composer, accessory, 3);

        LinearLayout row = ui.row();
        row.setGravity(Gravity.BOTTOM);
        LinearLayout field = ui.row();
        field.setGravity(Gravity.BOTTOM);
        field.setBackground(ui.card(SURFACE, 0xff455760, 24));
        attach = action("Прикрепить файл", ATTACH, ACCENT, attachAction);
        attach.setId(R.id.chat_attach);
        field.addView(attach, new LinearLayout.LayoutParams(ui.dp(ROW_HEIGHT), ui.dp(ROW_HEIGHT)));
        input = new EditText(context);
        input.setId(R.id.chat_message_input);
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setTextSize(16);
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setPadding(0, ui.dp(12), ui.dp(12), ui.dp(12));
        input.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        input.setHint("Сообщение");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE |
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        input.setMinHeight(ui.dp(ROW_HEIGHT));
        input.setMaxLines(4);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8192)});
        input.setVerticalScrollBarEnabled(true);
        input.setText(draft);
        input.setSelection(input.length());
        input.setOnFocusChangeListener((view, focused) ->
                field.setBackground(ui.card(SURFACE, focused ? ACCENT : 0xff455760, 24)));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                changeDraft.accept(s.toString());
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        field.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(field, new LinearLayout.LayoutParams(0, -2, 1));

        send = action("Отправить", null, DARK_INK, sendAction);
        send.setId(R.id.chat_send);
        send.setSoundEffectsEnabled(false);
        sendArrow = icon(UP, DARK_INK, 23);
        sendWave = icon(SOUND, DARK_INK, 20);
        playbackRing = new PlaybackRing(context);
        send.addView(sendArrow, new FrameLayout.LayoutParams(-1, -1));
        send.addView(sendWave, new FrameLayout.LayoutParams(-1, -1));
        send.addView(playbackRing, new FrameLayout.LayoutParams(-1,-1));
        spinner = new ProgressBar(context, null, android.R.attr.progressBarStyleSmall);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(DARK_INK));
        spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        send.addView(spinner, new FrameLayout.LayoutParams(ui.dp(21), ui.dp(21), Gravity.CENTER));
        LinearLayout.LayoutParams sendPosition = new LinearLayout.LayoutParams(ui.dp(ROW_HEIGHT), ui.dp(ROW_HEIGHT));
        sendPosition.leftMargin = ui.dp(7);
        row.addView(send, sendPosition);
        ui.add(composer, row, 4);

        root.setFocusableInTouchMode(true);
        root.requestFocus();
        View header = root.getChildAt(0);
        ViewTreeObserver.OnGlobalLayoutListener fitChat = () -> {
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
            boolean keyboard = insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
            int interior = root.getHeight() - root.getPaddingTop() - root.getPaddingBottom() - header.getHeight();
            int room = interior - composer.getHeight();
            // Leave room to read a message while composing or when a hardware error takes up a row.
            int monitorRoom = room - (retry.isShown() ? retry.getHeight() : 0);
            int profileHeight = Math.max(ui.dp(54), profiles.layout.getHeight());
            int chartRoom = monitorRoom - profileHeight - ui.dp(11);
            boolean small = keyboard || chartRoom < ui.dp(spectrumHeight + 150);
            if (small != autoFolded) {
                autoFolded = small;
                chartState(false);
            }
            int chartHeight = chartRoom < ui.dp(110) ? 0 : folded || small ? 48 : spectrumHeight;
            int chartVisibility = chartHeight > 0 && recoveryAction == null ? View.VISIBLE : View.GONE;
            if (chartHeight > 0 && monitor.getLayoutParams().height != ui.dp(chartHeight)) {
                var chartParams = monitor.getLayoutParams();
                chartParams.height = ui.dp(chartHeight);
                monitor.setLayoutParams(chartParams);
            }
            if (monitor.getVisibility() != chartVisibility) monitor.setVisibility(chartVisibility);
            int choices = keyboard && monitorRoom < profileHeight + ui.dp(82) ? View.GONE : View.VISIBLE;
            if (profiles.layout.getVisibility() != choices) profiles.layout.setVisibility(choices);
            int lines = keyboard && interior < ui.dp(190) ? 2 : 4;
            if (input.getMaxLines() != lines) input.setMaxLines(lines);
            if (empty != null) {
                int height = scroll.getHeight();
                boolean compact = height < ui.dp(236 + 52 * fontScale) || keyboard;
                boolean minimal = keyboard || height < ui.dp(100 + 35 * fontScale);
                // Preserve the pair shortcut even when large text makes the four profiles wrap.
                int spare = height - ui.dp((minimal ? 32 : 92) + 35 * fontScale);
                int artHeight = compact ? Math.min(ui.dp(minimal ? 56 : 80), spare) : ui.dp(118);
                int artVisible = artHeight >= ui.dp(46) ? View.VISIBLE : View.GONE;
                if (pairIllustration.getVisibility() != artVisible) pairIllustration.setVisibility(artVisible);
                if (artVisible == View.VISIBLE && pairIllustration.getLayoutParams().height != artHeight) {
                    var artParams = pairIllustration.getLayoutParams();
                    artParams.height = artHeight;
                    pairIllustration.setLayoutParams(artParams);
                }
                if (compact != compactEmpty || minimal != minimalEmpty) {
                    compactEmpty = compact;
                    minimalEmpty = minimal;
                    emptyTitle.setVisibility(compact ? View.GONE : View.VISIBLE);
                    renderStatus();
                }
            }
        };
        root.getViewTreeObserver().addOnGlobalLayoutListener(fitChat);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) {
                if (view.getViewTreeObserver().isAlive()) view.getViewTreeObserver().removeOnGlobalLayoutListener(fitChat);
                status.removeCallbacks(expirePeer);
                view.removeOnAttachStateChangeListener(this);
            }
        });
        connection("Подключаем микрофон…", false, false);
        updateDraft(0, false, false, null);
    }

    void profile(SoundProfile profile, SoundTuning tuning) {
        selected = profile;
        this.tuning = tuning;
        previewBytes = -1;
        // The current AudioTrack keeps its original band even if the next draft is reconfigured.
        if (!sending) spectrum.profile(profile, tuning.highBand());
        renderStatus();
    }

    private void toggleChart() {
        if (autoFolded) return;
        folded = !folded;
        context.getSharedPreferences("chat.appearance", Context.MODE_PRIVATE).edit()
                .putBoolean("foldSpectrum", folded).apply();
        chartState(true);
        monitor.requestLayout();
    }

    private void chartState(boolean animate) {
        spectrum.folded(folded || autoFolded);
        fold.setVisibility(autoFolded ? View.GONE : View.VISIBLE);
        fold.setContentDescription(folded ? "Развернуть спектр" : "Свернуть спектр");
        View chevron = fold.getChildAt(0);
        chevron.animate().cancel();
        int angle = folded ? -90 : 90;
        if (animate && ValueAnimator.areAnimatorsEnabled()) chevron.animate().rotation(angle).setDuration(180).start();
        else chevron.setRotation(angle);
    }

    void connection(String message, boolean listening, boolean sending) {
        boolean starting=sending && !this.sending;
        if (!sending && this.sending && selected != null) spectrum.profile(selected, tuning.highBand());
        if (recoveryAction != null) {
            recoveryAction = recoveryHint = null;
            missingMic = false;
            monitor.requestLayout();
        }
        if (!sending && pairIllustration != null) pairIllustration.playback(null);
        this.sending = sending;
        this.listening=listening;
        connectionLabel=message;
        serviceLabel=null;
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        renderStatus();
        boolean queued = sending && message.startsWith("Принимаю сигнал");
        spectrum.mode(listening || sending, sending && !queued);
        transfer.setVisibility(sending ? View.VISIBLE : View.GONE);
        if (starting || sending && preparing) {
            preparing = true;
            transferStatus.setText(queued ? "Ждём свободный эфир…" : "Подготовка сигнала…");
            transferTime.setText("");
            transferBar.setIndeterminate(true);
            transferBar.setProgress(0);
        } else if (!sending) preparing = false;
        renderSend();
    }

    void unavailable(String message, boolean permission, boolean settings) {
        connection(permission ? "Нет доступа к микрофону" : empty != null ? "Чат приостановлен" : message, false, false);
        missingMic = permission;
        recoveryAction = !permission ? "Повторить подключение" : settings ? "Открыть настройки" : "Разрешить доступ";
        recoveryHint = !permission ? message : settings
                ? "В настройках приложения откройте «Разрешения» и включите микрофон."
                : "Микрофон нужен для приёма сообщений и подтверждений от второго телефона.";
        retry.setText(recoveryAction);
        monitor.requestLayout();
        renderStatus();
    }

    void position(ChatPlayback.Position p) {
        if(!sending) return;
        if (preparing) {
            preparing = false;
            renderSend();
        }
        playbackRing.progress((float) p.played() / p.total());
        if (pairIllustration != null) pairIllustration.playback(p);
        String step=p.gap() ? "Пауза" : "Пакет "+p.packet()+"/"+p.packets();
        if(p.copies()>1) step+=" · копия "+p.copy()+"/"+p.copies();
        String timing=p.percent()+"% · "+p.secondsLeft()+" с";
        if(!TextUtils.equals(transferStatus.getText(),step)) transferStatus.setText(step);
        if(!TextUtils.equals(transferTime.getText(),timing)) transferTime.setText(timing);
        if (transferBar.isIndeterminate()) transferBar.setIndeterminate(false);
        transferBar.setProgress((int)(1000*p.played()/p.total()),false);
    }

    void peer(String name) {
        peer=name; status.removeCallbacks(expirePeer); status.postDelayed(expirePeer,85000);
        renderStatus();
    }
    void service(String label) {
        serviceLabel=label;
        // Background receipts and retries should not interrupt a screen reader composing a message.
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        spectrum.mode(label!=null || listening || sending,label!=null || sending);
        renderStatus();
    }
    private void renderStatus() {
        String value=serviceLabel!=null && !sending ? "Служебный эфир · "+serviceLabel :
                listening && peer!=null ? "На связи · "+peer : connectionLabel;
        if(!TextUtils.equals(value,status.getText())) status.setText(value);
        int color = recoveryAction != null ? GOLD : sending || serviceLabel != null ? ACCENT : listening ? MINT : MUTED;
        if (color != dotFill) {
            dot.setBackground(ui.card(color, 0, 3));
            dotFill = color;
        }
        // With a history or a small keyboard viewport, pin recovery above the messages.
        retry.setVisibility(recoveryAction != null && (empty == null || minimalEmpty) ? View.VISIBLE : View.GONE);
        if (emptyHint != null) {
            String title = sending ? "Передаём сообщение" : peer != null && listening ? "Собеседник на связи"
                    : listening ? "Начните разговор" : "Звуковой чат";
            String hint = sending ? "Оставьте телефоны рядом до конца передачи." : !listening ? connectionLabel : peer != null
                    ? "Напишите первое сообщение." : "Откройте звуковой чат на втором телефоне и положите его рядом.";
            if (compactEmpty && listening) hint = peer != null ? "Собеседник на связи" : "Откройте чат на обоих телефонах.";
            if (minimalEmpty && listening && selected != null) hint = selected.label + " · " + selected.bandLabel(tuning.highBand());
            if (compactEmpty && sending) hint = "Передаём сообщение…";
            if (recoveryAction != null) {
                title = missingMic ? "Включите микрофон" : "Подключение прервано";
                hint = recoveryHint;
            }
            if (!TextUtils.equals(title, emptyTitle.getText())) emptyTitle.setText(title);
            if (!TextUtils.equals(hint, emptyHint.getText())) emptyHint.setText(hint);
            pairIllustration.linked(peer != null && listening);
            pairIllustration.blocked(missingMic);
            String primary = recoveryAction == null ? "Проверить связь" : recoveryAction;
            if (!TextUtils.equals(tryPair.getText(),primary)) tryPair.setText(primary);
            boolean show = recoveryAction != null || !sending && listening && selected != null && selected.fixedBand();
            tryPair.setVisibility(!minimalEmpty && show ? View.VISIBLE : View.GONE);
        }
    }

    void updateDraft(int bytes, boolean canSend, boolean fileLoading, Protocol.Payload file) {
        boolean invalid = bytes > Protocol.MAX_SOUND;
        boolean wasVisible = draftInfo.getVisibility() == View.VISIBLE;
        boolean visible = fileLoading || invalid || !sending && bytes > 0 && selected != null;
        draftInfo.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible && (!wasVisible || bytes != previewBytes || previewFile != file || fileLoading)) {
            previewBytes = fileLoading ? -1 : bytes;
            previewFile = file;
            counter.setText(fileLoading ? "" : context.getString(R.string.chat_byte_count, bytes, Protocol.MAX_SOUND));
            counter.setTextColor(invalid ? Design.ERROR : bytes > Protocol.MAX_SOUND - 32 ? GOLD : MUTED);
            estimate.setTextColor(invalid ? Design.ERROR : MINT);
            if (fileLoading) estimate.setText("Читаем файл…");
            else if (invalid) estimate.setText("Сократите на " + (bytes - Protocol.MAX_SOUND) + " Б");
            else {
                var plan = ChatPlayback.draft(bytes, file, selected, tuning);
                String kind = plan.compact() ? "Короткий кадр" : "Пакетов " + plan.packets();
                var config = context.getResources().getConfiguration();
                if (config.fontScale > 1.24f) kind = plan.compact() ? "Короткий" : "Пакетов " + plan.packets();
                String time = "≈ " + plan.duration();
                estimate.setText(config.screenWidthDp / config.fontScale < 230 ? time : time + "  ·  " + kind);
                estimate.setContentDescription("До возврата к приёму около " + plan.duration() +
                        ". Пакетов " + plan.packets() + ", копий " + plan.copies());
            }
            if (fileLoading || invalid) estimate.setContentDescription(null);
            if (!wasVisible) arrive(draftInfo, 4, .98f);
        }
        if (invalid != overLimit) {
            ViewCompat.setStateDescription(input, invalid ? "Превышен звуковой лимит" : null);
            overLimit = invalid;
        }
        boolean wasEnabled = send.isEnabled();
        send.setEnabled(canSend);
        attach.setEnabled(!fileLoading);
        attach.setAlpha(fileLoading ? .6f : 1);
        renderSend();
        if (!wasEnabled && canSend && !sending) arrive(sendArrow, 3, .78f);
    }

    void draftAccessory(Protocol.Payload file, String quote, boolean animate) {
        boolean isFile = file != null;
        input.setEnabled(!isFile);
        input.setHint(isFile ? "К отправке выбран файл" : "Сообщение");
        if (!isFile && quote.isEmpty()) {
            accessory.setVisibility(View.GONE);
            return;
        }
        accessoryTitle.setText(isFile ? "Файл · " + file.bytes.length + " Б" : "Ответ на сообщение");
        accessorySubtitle.setText(isFile ? file.name : quote);
        accessoryFile.setVisibility(isFile ? View.VISIBLE : View.GONE);
        accessoryReply.setVisibility(isFile ? View.GONE : View.VISIBLE);
        accessory.setVisibility(View.VISIBLE);
        if (animate) arrive(accessory, 6, .97f);
    }

    void focusReply() {
        input.requestFocus();
        input.setSelection(input.length());
        input.post(() -> context.getSystemService(InputMethodManager.class)
                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT));
    }

    void played() {
        connection("Воспроизведено · включаем микрофон",false,false);
    }

    private void renderSend() {
        int fill = send.isEnabled() || sending ? ACCENT : 0xff526068;
        if (fill != sendFill) {
            send.setBackground(ui.ripple(ui.card(fill, 0, 24), 24));
            sendFill = fill;
        }
        send.setContentDescription(sending ? "Отправка" : "Отправить");
        boolean waiting = preparing && ValueAnimator.areAnimatorsEnabled();
        sendWave.setVisibility(sending && !waiting ? View.VISIBLE : View.INVISIBLE);
        playbackRing.setVisibility(sending && !preparing ? View.VISIBLE : View.INVISIBLE);
        sendArrow.setVisibility(sending ? View.INVISIBLE : View.VISIBLE);
        spinner.setVisibility(sending && waiting ? View.VISIBLE : View.GONE);
    }

    void append(Protocol.Payload payload, boolean received, long id, boolean needsSeen, String time, int stage, boolean animate, boolean trim,
                Runnable copy, Consumer<String> reply, Runnable save) {
        boolean follow = readingEnd || !received;
        if (empty != null) {
            messages.removeView(empty);
            empty = null;
            pairIllustration = null;
            tryPair = null;
            emptyTitle = null;
            emptyHint = null;
            body.setGravity(Gravity.BOTTOM);
        } else if (trim) {
            View oldest = messages.getChildAt(0);
            if (expandedDelivery != null && oldest.findViewById(R.id.chat_delivery_details) == expandedDelivery)
                expandedDelivery = null;
            if(oldest.getTag() instanceof Long key) { labels.remove(key); unread.remove(key); }
            LinearLayout.LayoutParams margins = (LinearLayout.LayoutParams) oldest.getLayoutParams();
            int removedHeight = oldest.getHeight() + margins.topMargin + margins.bottomMargin;
            messages.removeViewAt(0);
            if (!follow) scroll.scrollBy(0, -removedHeight);
        }
        boolean isFile = payload.kind == Protocol.Kind.FILE;
        LinearLayout container = ui.col();
        container.setTag(id);
        container.setPaddingRelative(received ? 0 : ui.dp(32), ui.dp(4), received ? ui.dp(32) : 0, 0);
        container.setGravity(received ? Gravity.START : Gravity.END);
        LinearLayout bubble = ui.col();
        GradientDrawable surface = ui.card(received ? SURFACE : OUTGOING, received ? LINE : OUTLINE, 17);
        float large = ui.dp(17), small = ui.dp(5);
        surface.setCornerRadii(new float[]{large, large, large, large,
                received ? large : small, received ? large : small,
                received ? small : large, received ? small : large});
        bubble.setBackground(new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(0x20ffffff), surface, null));
        ui.inset(bubble, 12, 8);
        String value = payload.preview();
        int quoteEnd = payload.kind == Protocol.Kind.TEXT && value.startsWith("> ") ? value.indexOf('\n') : -1;
        boolean quoted = quoteEnd > 2 && quoteEnd < value.length() - 1;
        if (quoted) {
            TextView quote = ui.text(value.substring(2, quoteEnd), 13, received ? MINT : ACCENT, false);
            quote.setBackground(ui.card(received ? NIGHT : QUOTE_SURFACE, 0, 8));
            quote.setMaxLines(2);
            quote.setEllipsize(TextUtils.TruncateAt.END);
            ui.inset(quote, 8, 5);
            ui.add(bubble, quote, 0);
            value = value.substring(quoteEnd + 1);
        }
        TextView content = ui.text(value, 16, INK, isFile);
        if (isFile) {
            TextView fileLabel = ui.label("ФАЙЛ · " + payload.bytes.length + " Б", received ? MINT : ACCENT);
            ui.add(bubble, fileLabel, 0);
        }
        ui.add(bubble, content, isFile || quoted ? 4 : 0);
        TextView meta = ui.text(time, 12, received ? MUTED : ACCENT, false);
        meta.setGravity(Gravity.END);
        ui.add(bubble, meta, 5);
        if (!received && id != 0) {
            var details = ui.text("", 13, 0xffe6dff6, false);
            details.setId(R.id.chat_delivery_details);
            details.setVisibility(View.GONE);
            details.setMaxWidth(ui.dp(248));
            details.setBackground(ui.card(QUOTE_SURFACE, 0, 10));
            ui.inset(details, 9, 7);
            ui.add(bubble, details, 6);
            meta.setTag(details);
            styleReceipt(meta, stage);
            if (!isFile) {
                bubble.setSoundEffectsEnabled(false);
                bubble.setOnClickListener(v -> {
                    if (expandedDelivery != null) expandedDelivery.setVisibility(View.GONE);
                    expandedDelivery = expandedDelivery == details ? null : details;
                    if (expandedDelivery == details) {
                        details.setVisibility(View.VISIBLE);
                        arrive(details, 3, .98f);
                        if (readingEnd) goToEnd(false);
                    }
                });
                ViewCompat.replaceAccessibilityAction(bubble, AccessibilityActionCompat.ACTION_CLICK,
                        "Пояснение к статусу доставки", null);
            }
        }
        if (isFile) {
            bubble.setOnClickListener(view -> save.run());
            ViewCompat.replaceAccessibilityAction(bubble, AccessibilityActionCompat.ACTION_CLICK, "Сохранить файл", null);
            TextView saveHint = ui.text("Сохранить файл", 13, received ? MINT : ACCENT, true);
            ui.add(bubble, saveHint, 7);
        }
        String replyText = value;
        Runnable replyAction = reply == null ? null : () -> reply.accept(replyText);
        bubble.setOnLongClickListener(anchor -> {
            showMenu(anchor, received, copy, replyAction, save);
            return true;
        });
        ViewCompat.replaceAccessibilityAction(bubble, AccessibilityActionCompat.ACTION_LONG_CLICK,
                "Действия с сообщением", null);
        container.addView(bubble, new LinearLayout.LayoutParams(-2, -2));
        ui.add(messages, container, 2);
        if(id!=0) {
            labels.put(id,meta);
            if(needsSeen) {
                unread.put(id,content);
                OneShotPreDrawListener.add(scroll,this::visibleMessages);
            }
        }
        if (!animate) return;
        arrive(bubble, 8, .98f);
        if (follow) goToEnd(false);
        else {
            pending++;
            updateLatest();
        }
    }

    void metadata(long id,String value) {
        TextView label=labels.get(id);
        if(label!=null && !TextUtils.equals(label.getText(),value)) label.setText(value);
    }

    void receipt(long id, String value, int stage) {
        TextView label = labels.get(id);
        if (label == null || !(label.getTag() instanceof TextView)) return;
        label.setText(value);
        styleReceipt(label, stage);
        arrive(label, 2, .98f);
    }

    private void styleReceipt(TextView label, int stage) {
        boolean seen = stage == ChatLink.SEEN, delivered = stage == ChatLink.DELIVERED;
        int color = seen ? MINT : delivered ? ACCENT : 0xffc7bed7;
        TextView details = (TextView) label.getTag();
        details.setText(seen ? "Сообщение появилось на экране собеседника." :
                delivered ? "Второй телефон принял сообщение. Отметки просмотра пока нет." :
                "Ваш телефон передал сигнал. Подтверждение от второго телефона пока не пришло.");
        label.setTextColor(color);
        label.setCompoundDrawablePadding(ui.dp(4));
        label.setCompoundDrawablesRelative(null, null, new ReceiptMark(stage, color, ui.dp(17)), null);
    }

    private static final class ReceiptMark extends Drawable {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int state;
        ReceiptMark(int state, int color, int size) {
            this.state = state;
            setBounds(0,0,size,size);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeWidth(1.7f);
            stroke.setColor(color);
        }
        @Override public void draw(Canvas c) {
            c.save();
            c.translate(getBounds().left, getBounds().top);
            c.scale(getBounds().width()/20f, getBounds().height()/20f);
            if (state == ChatLink.SEEN || state == ChatLink.DELIVERED) {
                float x = state == ChatLink.SEEN ? 1 : 4;
                c.drawLine(x,10,x+4,14,stroke);
                c.drawLine(x+4,14,x+12,5.5f,stroke);
                if (state == ChatLink.SEEN) {
                    c.drawLine(9,12.5f,10.5f,14,stroke);
                    c.drawLine(10.5f,14,18.5f,5.5f,stroke);
                }
            } else {
                for (int i=0;i<5;i++) {
                    float height = barHeight(i);
                    c.drawLine(3+3.5f*i,10-height,3+3.5f*i,10+height,stroke);
                }
            }
            c.restore();
        }
        private static float barHeight(int i) { return i==2 ? 6 : (i==1 || i==3) ? 3.5f : 1.5f; }
        @Override public void setAlpha(int alpha) { stroke.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { stroke.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** The circular fill follows the audio playback head, never a wall-clock animation. */
    private static final class PlaybackRing extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float pad;
        private float fraction;
        PlaybackRing(Context context) {
            super(context);
            float density = getResources().getDisplayMetrics().density;
            pad = density * 4.5f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.4f*density);
            p.setStrokeCap(Paint.Cap.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void progress(float value) {
            fraction = Math.max(0, Math.min(1, value));
            invalidate();
        }
        @Override protected void onDraw(Canvas canvas) {
            p.setColor(0x30231d30);
            canvas.drawCircle(getWidth()/2f, getHeight()/2f, getWidth()/2f-pad, p);
            p.setColor(DARK_INK);
            canvas.drawArc(pad,pad,getWidth()-pad,getHeight()-pad,-90,360*fraction,false,p);
        }
    }
    void visibleMessages() {
        if(unread.isEmpty() || !scroll.isShown() || !scroll.hasWindowFocus()) return;
        Rect rect=new Rect();
        for(var it=unread.entrySet().iterator();it.hasNext();) {
            var entry=it.next();
            View text=entry.getValue();
            if(text.getGlobalVisibleRect(rect) && rect.height()>=Math.min(text.getHeight(),ui.dp(16)) && rect.height()>0) {
                if (seen.test(entry.getKey())) it.remove();
            }
        }
    }

    void goToEnd(boolean smooth) {
        readingEnd = true;
        pending = 0;
        latest.setVisibility(View.GONE);
        smoothFollow |= smooth;
        if (followScheduled) return;
        followScheduled = true;
        OneShotPreDrawListener.add(scroll, () -> {
            if (smoothFollow && ValueAnimator.areAnimatorsEnabled()) scroll.smoothScrollTo(0, body.getHeight());
            else scroll.scrollTo(0, body.getHeight());
            followScheduled = false;
            smoothFollow = false;
        });
        scroll.invalidate();
    }

    void closeMenu() {
        if (menu != null) menu.dismiss();
    }

    private void showEmpty() {
        LinearLayout welcome = ui.col();
        welcome.setGravity(Gravity.CENTER_HORIZONTAL);
        pairIllustration = new PairArtView(context);
        pairIllustration.setId(R.id.chat_pair_art);
        welcome.addView(pairIllustration, new LinearLayout.LayoutParams(-1, ui.dp(118)));
        emptyTitle = ui.text("", 21, INK, true);
        emptyTitle.setGravity(Gravity.CENTER);
        ui.add(welcome, emptyTitle, 7);
        TextView hint = ui.text("", 14, MUTED, false);
        emptyHint = hint;
        hint.setGravity(Gravity.CENTER);
        hint.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        hint.setMaxWidth(ui.dp(292));
        LinearLayout.LayoutParams hintPosition = new LinearLayout.LayoutParams(-2,-2);
        hintPosition.setMargins(ui.dp(12), ui.dp(5), ui.dp(12), 0);
        welcome.addView(hint, hintPosition);
        tryPair = ui.button("Проверить связь", ACCENT, SoundWidgets.LILAC, () -> {
            if (recoveryAction != null) retryAction.run();
            else testPair.run();
        });
        tryPair.setId(R.id.chat_pair_shortcut);
        tryPair.setSoundEffectsEnabled(false);
        tryPair.setTextSize(14);
        ui.inset(tryPair, 19, 8);
        LinearLayout.LayoutParams pairParams = new LinearLayout.LayoutParams(-2,-2);
        pairParams.topMargin = ui.dp(14);
        welcome.addView(tryPair, pairParams);
        ui.add(messages, welcome, 0);
        empty = welcome;
    }

    private int remaining() {
        return body.getHeight() - scroll.getHeight() - scroll.getScrollY();
    }

    private void updateLatest() {
        if (remaining() <= ui.dp(16)) pending = 0;
        if (remaining() <= ui.dp(48) && pending == 0) {
            latest.setVisibility(View.GONE);
            return;
        }
        String caption = pending > 0 ? "↓  Новые · " + pending : "↓  К последним";
        if (!TextUtils.equals(latest.getText(), caption)) latest.setText(caption);
        if (latest.getVisibility() != View.VISIBLE) {
            latest.setVisibility(View.VISIBLE);
            arrive(latest, 5, .95f);
        }
    }

    private void showMenu(View anchor, boolean received, Runnable copy, Runnable reply, Runnable save) {
        closeMenu();
        LinearLayout options = ui.tile(0xff253138, LINE, 16);
        ui.inset(options, 4, 4);
        addOption(options, "Копировать", COPY, copy);
        if (reply != null) addOption(options, "Ответить", REPLY, reply);
        if (save != null) addOption(options, "Сохранить файл", FILE, save);
        Rect display = new Rect();
        anchor.getWindowVisibleDisplayFrame(display);
        float fontScale = context.getResources().getConfiguration().fontScale;
        int width = Math.min(display.width() - ui.dp(16), ui.dp(192 + 128 * Math.max(0, fontScale - 1)));
        width = Math.max(1, width);
        options.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = Math.min(options.getMeasuredHeight(), Math.max(1, display.height() - ui.dp(16)));
        int gap = ui.dp(5);
        int[] origin = new int[2];
        anchor.getLocationOnScreen(origin);
        Rect visible = new Rect();
        anchor.getLocalVisibleRect(visible);
        visible.offset(origin[0], origin[1]);
        boolean above = display.bottom - visible.bottom < height + 2 * gap
                && visible.top - display.top > display.bottom - visible.bottom;
        int desiredTop = above ? visible.top - height - gap : visible.bottom + gap;
        int top = Math.max(display.top + gap, Math.min(display.bottom - height - gap, desiredTop));
        int offset = top - origin[1] - anchor.getHeight();
        ScrollView popupScroll = new ScrollView(context);
        popupScroll.addView(options);
        menu = new PopupWindow(popupScroll, width, height, true);
        menu.setBackgroundDrawable(ui.card(Color.TRANSPARENT, 0, 16));
        menu.setOutsideTouchable(true);
        menu.setElevation(ui.dp(8));
        menu.setAnimationStyle(0);
        menu.setOnDismissListener(() -> menu = null);
        menu.showAsDropDown(anchor, 0, offset, received ? Gravity.START : Gravity.END);
        options.setPivotX(received ? 0 : width);
        options.setPivotY(above ? height : 0);
        arrive(options, above ? -5 : 5, .94f);
    }

    private void addOption(LinearLayout options, String text, SignalArtwork.Mark mark, Runnable run) {
        TextView option = ui.button(text, INK, Color.TRANSPARENT, () -> {
            closeMenu();
            run.run();
        });
        option.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        option.setTextSize(14);
        LinearLayout line = ui.row();
        line.addView(icon(mark, ACCENT, 19), new LinearLayout.LayoutParams(ui.dp(36), ui.dp(48)));
        line.addView(option, new LinearLayout.LayoutParams(0, -2, 1));
        line.setBackground(ui.ripple(ui.card(Color.TRANSPARENT, 0, 12), 12));
        line.setOnClickListener(view -> option.performClick());
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ui.add(options, line, 0);
    }

    private FrameLayout action(String label, SignalArtwork.Mark mark, int color, Runnable run) {
        FrameLayout button = new FrameLayout(context);
        button.setBackground(ui.ripple(ui.card(Color.TRANSPARENT, 0, 24), 24));
        button.setContentDescription(label);
        button.setFocusable(true);
        button.setOnClickListener(view -> run.run());
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        if (mark != null) button.addView(icon(mark, color, 22), new FrameLayout.LayoutParams(-1, -1));
        return button;
    }

    private SignalArtwork.Icon icon(SignalArtwork.Mark mark, int color, int size) {
        return new SignalArtwork.Icon(context, mark, color, size);
    }

    private void arrive(View view, int rise, float scale) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        view.animate().cancel();
        view.setTranslationY(ui.dp(rise));
        view.setAlpha(.35f);
        view.setScaleX(scale);
        view.setScaleY(scale);
        view.animate().translationY(0).alpha(1).scaleX(1).scaleY(1)
                .setInterpolator(new OvershootInterpolator(.66f)).setDuration(210).start();
    }

}
