package app.mayak.transfer;

import static app.mayak.transfer.Design.*;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.view.PreviewView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends ComponentActivity {
    enum Page { HOME, COMPOSE, RECEIVE, PREPARE, TRANSMIT, LISTEN, CHAT, RESULT, HISTORY, METRICS, ERROR, PRIVACY }
    private static final int DARK = 0xff172321;
    private static final int GOOD_PANEL = 0xff1b3028;
    private static final int BAD_PANEL = 0xff302727;
    private static final int BAD_LINE = 0xff75534e;
    private static final int AUDIO_PANEL = 0xff232435;
    private static final int OPTICAL_PANEL = 0xff1b303b;
    private static final Locale RU = Locale.forLanguageTag("ru-RU");
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private String receiptAccessKey = "";
    private Design ui;
    private Journal journal;
    private Page page = Page.HOME;
    private LinearLayout root, body;
    private FrameLayout badgeSlot;
    private Channel mode = Channel.QR;
    private SoundProfile soundProfile = SoundProfile.ULTRA;
    private AlertDialog tuningDialog;
    private Protocol.Kind kind = Protocol.Kind.FILE;
    private Protocol.Payload file, outgoing, incoming;
    private String text = "", code = "";
    private String draftError = "";
    private String errorMessage = "";
    private boolean errorReceiving;
    private boolean probeShown;
    private boolean probeInFlight;
    private boolean samples;
    private boolean saving;
    private boolean loadingFile;
    private Channel historyFilter;
    private Uri savedUri;
    private long receiveStarted;
    private long receiveMs;
    private long receiveId;
    private HardwareSession session;
    private Runnable permissionAction;
    private TextView stageStatus, progressText, micStatus, noiseStatus, dataStatus, opticalStatus, timer;
    private TextView hybridCamera, hybridSound, hybridBlocks;
    private TextView hybridQrDetail, hybridSoundDetail, hybridRecoveredDetail;
    private int hybridQrCount, hybridSoundCount, hybridRecoveredCount, hybridTotal;
    private Design.Meter wave, packetBar, micBar, noiseBar;
    private Design.Reticle reticle;
    private SignalArtwork.Bits opticalBits;
    private ImageView qrImage;
    private boolean didHaptic;
    private final ArrayList<ChatEntry> chatLog = new ArrayList<>();
    private ChatView chat;
    private String chatDraft = "", chatQuote = "";
    private boolean chatListening;
    private boolean chatLoadingAttachment;
    private Protocol.Payload chatFile, chatAttachment;
    private ChatSend chatSending;
    private final Protocol.SoundInbox chatInbox = new Protocol.SoundInbox(null, ChatLink.DEDUPLICATION_WINDOW);
    private ChatLink chatLink;
    private final java.util.LinkedHashMap<Integer,String> peerNames = new java.util.LinkedHashMap<>();

    private record ChatEntry(Protocol.Payload payload, boolean received, long timestamp, long id, int receipt) {
        ChatEntry withReceipt(int next) { return new ChatEntry(payload,received,timestamp,id,next); }
    }
    private record ChatSend(Protocol.Payload payload, String draft, String quote) {}

    private final ActivityResultLauncher<String[]> pickDocument = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                loadingFile = true;
                draftError = "";
                if (page == Page.COMPOSE) compose();
                io.execute(() -> {
                    try {
                        Protocol.Payload result = Documents.read(getContentResolver(), uri);
                        handler.post(() -> {
                            if (isDestroyed()) return;
                            loadingFile = false;
                            file = result;
                            if (page == Page.COMPOSE && kind == Protocol.Kind.FILE) compose();
                        });
                    } catch (Exception e) {
                        handler.post(() -> {
                            if (isDestroyed()) return;
                            loadingFile = false;
                            draftError = e instanceof IllegalArgumentException ? e.getMessage() :
                                    "Не удалось прочитать файл. Выберите доступный документ.";
                            if (page == Page.COMPOSE) compose();
                        });
                    }
                });
            });
    private final ActivityResultLauncher<Intent> createDocument = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                Uri uri = result.getData() == null ? null : result.getData().getData();
                if (result.getResultCode() != RESULT_OK || uri == null || incoming == null) return;
                Protocol.Payload payload = incoming;
                long id = receiveId;
                saving = true;
                errorMessage = "";
                result();
                io.execute(() -> {
                    try {
                        Documents.write(getContentResolver(), uri, payload);
                        String detail = "Файл сохранён · SHA-256 совпал";
                        try { journal.saved(id); }
                        catch (RuntimeException failure) { detail = "Файл сохранён, запись в журнале не обновилась"; }
                        String status = detail;
                        handler.post(() -> {
                            if (isDestroyed() || incoming != payload) return;
                            saving = false;
                            savedUri = uri;
                            if (!status.endsWith("совпал")) errorMessage = status;
                            if (page == Page.RESULT) result();
                        });
                    } catch (Exception failure) {
                        handler.post(() -> {
                            if (isDestroyed() || incoming != payload) return;
                            saving = false;
                            errorMessage = "Не удалось сохранить файл. Выберите другую папку и повторите.";
                            if (page == Page.RESULT) result();
                        });
                    }
                });
            });
    private final ActivityResultLauncher<String> permit = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                Runnable action = permissionAction;
                permissionAction = null;
                if (granted && action != null) action.run();
                else if (!granted) failScreen(mode == Channel.SOUND ? "Нет доступа к микрофону." : "Нет доступа к камере.",
                        page == Page.RECEIVE);
            });
    private final ActivityResultLauncher<String[]> permitHybrid = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(), granted -> {
                if (page != Page.RECEIVE || mode != Channel.HYBRID) return;
                if (hasHybridPermissions()) listen();
                else failScreen("Нет доступа к камере или микрофону. Для «QR + звук» нужны оба разрешения.", true);
            });
    private final ActivityResultLauncher<String> permitChat = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (page != Page.CHAT) return;
                if (granted) startChat();
                else chatUnavailable("Для общения разрешите доступ к микрофону.");
            });
    private final ActivityResultLauncher<String[]> pickChatDocument = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                chatLoadingAttachment = true;
                refreshChatSend();
                io.execute(() -> {
                    try {
                        Protocol.Payload payload = Documents.readSoundAttachment(getContentResolver(), uri);
                        handler.post(() -> {
                            if (isDestroyed()) return;
                            chatAttachment = payload;
                            chatLoadingAttachment = false;
                            refreshChatAccessory(true);
                        });
                    } catch (Exception error) {
                        String message = error instanceof IllegalArgumentException ? error.getMessage() :
                                "Не удалось прочитать файл. Выберите доступный документ.";
                        handler.post(() -> {
                            if (isDestroyed()) return;
                            chatLoadingAttachment = false;
                            refreshChatSend();
                            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                        });
                    }
                });
            });
    private final ActivityResultLauncher<String> saveChatDocument = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("application/octet-stream"), uri -> {
                Protocol.Payload payload = chatFile;
                chatFile = null;
                if (uri == null || payload == null) return;
                io.execute(() -> {
                    String message;
                    try {
                        Documents.write(getContentResolver(), uri, payload);
                        message = "Файл сохранён";
                    } catch (Exception failure) {
                        message = "Не удалось сохранить файл";
                    }
                    String status = message;
                    handler.post(() -> {
                        if (!isDestroyed()) Toast.makeText(this, status, Toast.LENGTH_SHORT).show();
                    });
                });
            });

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        var prefs=getSharedPreferences("chat.identity",MODE_PRIVATE);
        var entropy=new java.security.SecureRandom();
        int station=prefs.getInt("station",0);
        if(!ChatLink.member(station)) {
            station=0x6d000000|(entropy.nextInt()&0xffffff);
            prefs.edit().putInt("station",station).apply();
        }
        chatLink=new ChatLink(station,android.os.Build.MANUFACTURER,entropy);
        ui = new Design(this);
        journal = new Journal(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        var barAppearance = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        barAppearance.setAppearanceLightStatusBars(false);
        barAppearance.setAppearanceLightNavigationBars(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getWindow().setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        if (state != null) {
            mode = Channel.valueOf(state.getString("mode", "QR"));
            soundProfile = SoundProfile.valueOf(state.getString("soundProfile", SoundProfile.ULTRA.name()));
            kind = Protocol.Kind.valueOf(state.getString("kind", "FILE"));
            file = restore(state, "file");
            incoming = restore(state, "incoming");
            text = state.getString("text", "");
            code = state.getString("code", "");
            receiveMs = state.getLong("time");
            receiveId = state.getLong("entry");
            samples = state.getBoolean("historySamples");
            String filter = state.getString("historyChannel");
            if (filter != null) historyFilter = Channel.valueOf(filter);
            draftError = state.getString("draftError", "");
            errorMessage = state.getString("errorMessage", "");
            errorReceiving = state.getBoolean("errorReceiving");
            String uri = state.getString("savedUri");
            if (uri != null) savedUri = Uri.parse(uri);
            int[] counts = state.getIntArray("hybridCounts");
            if (counts != null && counts.length == 4) {
                hybridQrCount = counts[0];
                hybridSoundCount = counts[1];
                hybridRecoveredCount = counts[2];
                hybridTotal = counts[3];
            }
            Page prior = Page.valueOf(state.getString("page", "HOME"));
            chatDraft = state.getString("chatDraft", "");
            chatQuote = state.getString("chatQuote", "");
            Bundle names=state.getBundle("chatPeers");
            if(names!=null) for(String k:names.keySet()) peerNames.put(Integer.parseInt(k),names.getString(k));
            chatFile = restore(state, "chatFile");
            chatAttachment = restore(state, "chatAttachment");
            for (int i = 0; i < Math.min(24, state.getInt("chatLength")); i++) {
                String key = "chat-" + i;
                Protocol.Payload payload = restore(state, key);
                if (payload != null) chatLog.add(new ChatEntry(payload, state.getBoolean(key + "Received"),
                        state.getLong(key + "Time", System.currentTimeMillis()),state.getLong(key+"Id"),state.getInt(key+"Receipt")));
            }
            if (prior == Page.CHAT) {
                soundChat();
                return;
            }
            if (prior == Page.RESULT && incoming != null) { result(); return; }
            if (prior == Page.COMPOSE) { compose(); return; }
            if (prior == Page.RECEIVE) { receivePicker(); return; }
            if (prior == Page.PREPARE || prior == Page.TRANSMIT) {
                outgoing = draft();
                prepare();
                return;
            }
            if (prior == Page.LISTEN) { receivePicker(); return; }
            if (prior == Page.ERROR) { failScreen(errorMessage, errorReceiving); return; }
            if (prior == Page.HISTORY) { history(false); return; }
            if (prior == Page.METRICS) { history(true); return; }
            if (prior == Page.PRIVACY) { privacy(); return; }
        }
        home();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("page", page.name());
        out.putString("mode", mode.name());
        out.putString("soundProfile", soundProfile.name());
        out.putString("kind", kind.name());
        out.putString("text", text);
        out.putString("code", code);
        store(out, "file", file);
        store(out, "incoming", incoming);
        out.putLong("time", receiveMs);
        out.putLong("entry", receiveId);
        out.putBoolean("historySamples", samples);
        if (historyFilter != null) out.putString("historyChannel", historyFilter.name());
        out.putString("draftError", draftError);
        out.putString("errorMessage", errorMessage);
        out.putBoolean("errorReceiving", errorReceiving);
        if (page == Page.RESULT && mode == Channel.HYBRID) {
            out.putIntArray("hybridCounts", new int[]{hybridQrCount, hybridSoundCount, hybridRecoveredCount, hybridTotal});
        }
        if (savedUri != null) out.putString("savedUri", savedUri.toString());
        out.putString("chatDraft", chatDraft);
        out.putString("chatQuote", chatQuote);
        Bundle names=new Bundle();
        for(var peer:peerNames.entrySet()) names.putString(String.valueOf(peer.getKey()),peer.getValue());
        out.putBundle("chatPeers",names);
        out.putInt("chatLength", chatLog.size());
        store(out, "chatFile", chatFile);
        store(out, "chatAttachment", chatAttachment);
        for (int i = 0; i < chatLog.size(); i++) {
            ChatEntry entry = chatLog.get(i);
            String key = "chat-" + i;
            store(out, key, entry.payload());
            out.putBoolean(key + "Received", entry.received());
            out.putLong(key + "Time", entry.timestamp());
            out.putLong(key+"Id",entry.id());
            out.putInt(key+"Receipt",entry.receipt());
        }
    }

    private static void store(Bundle state, String key, Protocol.Payload p) {
        if (p == null) return;
        state.putString(key + "Kind", p.kind.name());
        state.putString(key + "Name", p.name);
        state.putByteArray(key, p.bytes);
    }

    private static Protocol.Payload restore(Bundle state, String key) {
        byte[] value = state.getByteArray(key);
        return value == null ? null : new Protocol.Payload(Protocol.Kind.valueOf(state.getString(key + "Kind")),
                state.getString(key + "Name"), value);
    }

    private void screen(Page target, String title, Channel badge) {
        screen(target, title, badge, null);
    }

    private void screen(Page target, String title, Channel badge, View subtitle) {
        if (chat != null) chat.closeMenu();
        if (page == Page.CHAT && target != Page.CHAT) hideKeyboard();
        page = target;
        root = ui.col();
        root.setBackgroundColor(NIGHT);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets keyboard = insets.getInsets(WindowInsetsCompat.Type.ime());
            int width = getResources().getConfiguration().screenWidthDp;
            int gutter = ui.dp(Math.max(0, width - 640) / 2f);
            view.setPadding(bars.left + gutter, bars.top, bars.right + gutter, Math.max(bars.bottom, keyboard.bottom));
            return insets;
        });
        LinearLayout header = ui.row();
        ui.inset(header, 18, 6);
        if (target == Page.HOME) {
            ImageView logo = new ImageView(this);
            logo.setImageResource(R.drawable.beacon_mark);
            logo.setBackground(ui.card(0xff342a20, 0xff60472e, 12));
            logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            header.addView(logo, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)));
        } else if (target != Page.HISTORY && target != Page.METRICS) {
            FrameLayout arrow = new FrameLayout(this);
            arrow.addView(new SignalArtwork.Icon(this, SignalArtwork.Mark.BACK, INK, 18),
                    new FrameLayout.LayoutParams(ui.dp(33), ui.dp(33), Gravity.CENTER));
            arrow.setBackground(ui.ripple(ui.card(PANEL, LINE, 12), 12));
            ui.action(arrow, "Назад", this::back);
            header.addView(arrow, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        }
        TextView titleView = ui.text(title, 19, INK, true);
        ViewCompat.setAccessibilityHeading(titleView, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1);
        if (header.getChildCount() > 0) titleParams.leftMargin = ui.dp(11);
        if (subtitle == null) header.addView(titleView, titleParams);
        else {
            LinearLayout titles = ui.col();
            ui.add(titles, titleView, 0);
            ui.add(titles, subtitle, 2);
            header.addView(titles, titleParams);
        }
        badgeSlot = badge == null ? null : new FrameLayout(this);
        if (badgeSlot != null) {
            updateBadge(badge);
            header.addView(badgeSlot, new LinearLayout.LayoutParams(-2, -2));
        }
        header.setMinimumHeight(ui.dp(56));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroll = new ScrollView(this);
        scroll.setDefaultFocusHighlightEnabled(false);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        body = ui.col();
        body.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(15));
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (target == Page.HOME || target == Page.HISTORY || target == Page.METRICS) navigation();
        setContentView(root);
        ViewCompat.setAccessibilityPaneTitle(root, title);
        ViewCompat.requestApplyInsets(root);
        stageStatus = progressText = micStatus = noiseStatus = dataStatus = opticalStatus = timer = null;
        hybridCamera = hybridSound = hybridBlocks = null;
        hybridQrDetail = hybridSoundDetail = hybridRecoveredDetail = null;
        wave = packetBar = micBar = noiseBar = null;
        reticle = null;
        opticalBits = null;
        qrImage = null;
        chat = null;
        chatListening = false;
        chatSending = null;
    }

    private void updateBadge(Channel badge) {
        badgeSlot.removeAllViews();
        badgeSlot.addView(channelChip(badge), new FrameLayout.LayoutParams(-2, -2));
    }

    private void navigation() {
        LinearLayout nav = ui.row();
        ui.inset(nav, 11, 5);
        nav.setBackgroundColor(NIGHT);
        View divider = new View(this);
        divider.setBackgroundColor(LINE);
        root.addView(divider, new LinearLayout.LayoutParams(-1, ui.dp(1)));
        Page[] pages = {Page.HOME, Page.HISTORY, Page.METRICS};
        String[] titles = {"Главная", "История", "Метрики"};
        SignalArtwork.Mark[] marks = {SignalArtwork.Mark.HOME, SignalArtwork.Mark.HISTORY, SignalArtwork.Mark.METRICS};
        for (int i = 0; i < pages.length; i++) {
            Page item = pages[i];
            boolean selected = item == page;
            int ink = selected ? GOLD : MUTED;
            LinearLayout button = ui.col();
            button.setGravity(Gravity.CENTER);
            button.setMinimumHeight(ui.dp(54));
            ui.inset(button, 3, 5);
            button.setBackground(ui.ripple(ui.card(Color.TRANSPARENT, 0, 14), 14));
            View icon = new SignalArtwork.Icon(this, marks[i], ink, 20);
            if (selected) icon.setBackground(ui.card(0xff3d3023, 0, 16));
            button.addView(icon, new LinearLayout.LayoutParams(ui.dp(54), ui.dp(28)));
            TextView label = ui.text(titles[i], 12, ink, selected);
            label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            button.addView(label);
            button.setSelected(selected);
            ui.action(button, titles[i], () -> {
                if (item == page) return;
                if (item == Page.HOME) home(); else history(item == Page.METRICS);
            });
            LinearLayout.LayoutParams pos = new LinearLayout.LayoutParams(0, -2, 1);
            pos.setMargins(ui.dp(2), 0, ui.dp(2), 0);
            nav.addView(button, pos);
        }
        root.addView(nav, new LinearLayout.LayoutParams(-1, -2));
    }

    private void heading(String title, String summary) {
        TextView titleView = ui.text(title, 30, INK, true);
        titleView.setLetterSpacing(-.038f);
        ViewCompat.setAccessibilityHeading(titleView, true);
        ui.add(body, titleView, 0);
        ui.add(body, ui.text(summary, 14, MUTED, false), 8);
    }

    private TextView footer(String main, int tint, Runnable action, String secondary, Runnable alternative) {
        body.addView(new View(this), new LinearLayout.LayoutParams(-1, ui.dp(12), 1));
        boolean darkText = tint != PANEL && tint != Color.TRANSPARENT;
        TextView primary = ui.button(main, darkText ? DARK : INK, tint, action);
        ui.add(body, primary, 12);
        if (secondary != null) {
            int background = page == Page.RESULT || page == Page.ERROR ? PANEL : Color.TRANSPARENT;
            ui.add(body, ui.button(secondary, background == PANEL ? INK : MUTED, background, alternative), 7);
        }
        return primary;
    }

    private LinearLayout info(String title, String note, int tone, int background, int border) {
        LinearLayout card = ui.tile(background, border, 14);
        ui.add(card, ui.text(title, 14, tone, true), 0);
        if (note != null) ui.add(card, ui.text(note, 14, MUTED, false), 6);
        return card;
    }

    private void home() {
        endSession();
        screen(Page.HOME, "Маяк", null, ui.text("Передача без сети", 13, MUTED, false));
        LinearLayout copy = ui.col();
        FrameLayout banner = ui.artworkPanel(copy);
        banner.setBackground(ui.card(NIGHT, 0, 22));
        banner.setForeground(ui.ripple(ui.card(Color.TRANSPARENT, 0xff51443b, 22), 22));
        banner.setClipToOutline(true);
        ImageView art = new ImageView(this);
        art.setImageResource(R.drawable.lens);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        banner.addView(art, new FrameLayout.LayoutParams(-1, -1));
        View fade = new View(this);
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xfa10191c, 0xc310191c, 0x1710191c}));
        banner.addView(fade, new FrameLayout.LayoutParams(-1, -1));
        ui.inset(copy, 20, 20);
        copy.addView(insetIcon(SignalArtwork.Mark.SOUND, GOLD, 0xff382e25, 20),
                new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
        TextView big = ui.text("Звуковой чат", 29, INK, true);
        big.setLetterSpacing(-.035f);
        ui.add(copy, big, 18);
        ui.add(copy, ui.text("Сообщения между\nтелефонами рядом", 15, INK, false), 5);
        banner.addView(copy, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        FrameLayout.LayoutParams open = new FrameLayout.LayoutParams(ui.dp(34), ui.dp(34), Gravity.TOP | Gravity.END);
        open.setMargins(0, ui.dp(14), ui.dp(14), 0);
        banner.addView(insetIcon(SignalArtwork.Mark.NEXT, INK, 0xff352e25, 16), open);
        ui.action(banner, "Звуковой чат", this::openSoundChat);
        var configuration = getResources().getConfiguration();
        banner.setMinimumHeight(ui.dp(configuration.screenWidthDp < 380 ? 165 : 190));
        ui.add(body, banner, 4);
        boolean sideBySide = configuration.screenWidthDp >= 360 && configuration.fontScale <= 1.15f;
        LinearLayout actions = sideBySide ? ui.row() : ui.col();
        LinearLayout send = homeAction(SignalArtwork.Mark.SEND, "Отправить", "Файл, текст или код", GOLD, sideBySide, this::compose);
        LinearLayout receive = homeAction(SignalArtwork.Mark.RECEIVE, "Принять", "QR, звук и вспышки", MINT, sideBySide, this::receivePicker);
        if (sideBySide) {
            actions.setBaselineAligned(false);
            actions.addView(send, new LinearLayout.LayoutParams(0, -1, 1));
            LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, -1, 1);
            right.setMarginStart(ui.dp(10));
            actions.addView(receive, right);
        } else {
            ui.add(actions, send, 0);
            ui.add(actions, receive, 8);
        }
        ui.add(body, actions, 12);
        body.addView(new View(this), new LinearLayout.LayoutParams(-1, ui.dp(18), 1));
        LinearLayout privacy = ui.row();
        ui.inset(privacy, 9, 8);
        privacy.setMinimumHeight(ui.dp(48));
        privacy.setBackground(ui.ripple(ui.card(Color.TRANSPARENT, 0, 12), 12));
        privacy.addView(new SignalArtwork.Icon(this, SignalArtwork.Mark.SHIELD, MUTED, 18),
                new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
        TextView link = ui.text(getString(R.string.privacy_title), 14, MUTED, false);
        LinearLayout.LayoutParams linkSize = new LinearLayout.LayoutParams(0, -2, 1);
        linkSize.setMarginStart(ui.dp(9));
        privacy.addView(link, linkSize);
        privacy.addView(new SignalArtwork.Icon(this, SignalArtwork.Mark.NEXT, MUTED, 15),
                new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
        ui.action(privacy, getString(R.string.privacy_title), this::privacy);
        ui.add(body, privacy, 0);
    }

    private void privacy() {
        screen(Page.PRIVACY, getString(R.string.privacy_title), null);
        TextView intro = ui.text(getString(R.string.privacy_intro), 17, INK, false);
        intro.setLineSpacing(ui.dp(3), 1);
        ui.add(body, intro, 3);
        int[][] sections = {{R.string.privacy_sensors_title, R.string.privacy_sensors},
                {R.string.privacy_transfer_title, R.string.privacy_transfer},
                {R.string.privacy_storage_title, R.string.privacy_storage},
                {R.string.privacy_registry_title, R.string.privacy_registry},
                {R.string.privacy_support_title, R.string.privacy_support}};
        for (int[] section : sections) {
            View divider = new View(this);
            divider.setBackgroundColor(LINE);
            ui.addFixed(body, divider, 1, 20);
            TextView subtitle = ui.text(getString(section[0]), 17, INK, true);
            ViewCompat.setAccessibilityHeading(subtitle, true);
            ui.add(body, subtitle, 15);
            TextView paragraph = ui.text(getString(section[1]), 15, MUTED, false);
            paragraph.setLineSpacing(ui.dp(4), 1);
            ui.add(body, paragraph, 7);
        }
    }

    private LinearLayout channelChip(Channel channel) {
        LinearLayout chip = ui.row();
        chip.setGravity(Gravity.CENTER);
        int tint = channel.color;
        chip.setBackground(ui.card(SignalArtwork.tint(tint, 12), SignalArtwork.tint(tint, 40), 8));
        ui.inset(chip, 8, 5);
        chip.addView(new SignalArtwork.Icon(this, SignalArtwork.mark(channel), tint, 11),
                new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15)));
        TextView label = ui.label(channel.label, tint);
        label.setLetterSpacing(0);
        LinearLayout.LayoutParams pos = new LinearLayout.LayoutParams(-2, -2);
        pos.leftMargin = ui.dp(4);
        chip.addView(label, pos);
        return chip;
    }

    private View insetIcon(SignalArtwork.Mark mark, int color, int fill, int size) {
        View icon = new SignalArtwork.Icon(this, mark, color, size);
        icon.setBackground(ui.card(fill, 0, 10));
        return icon;
    }

    private LinearLayout homeAction(SignalArtwork.Mark glyph, String title, String subtitle, int color,
                                    boolean sideBySide, Runnable action) {
        LinearLayout card = sideBySide ? ui.col() : ui.row();
        boolean send = glyph == SignalArtwork.Mark.SEND;
        card.setBackground(ui.ripple(ui.card(send ? 0xff2e2a24 : 0xff1a302c,
                send ? 0xff564534 : 0xff355047, 18), 18));
        ui.inset(card, 15, 15);
        card.addView(insetIcon(glyph, color, send ? 0xff483a29 : 0xff28473c, 22),
                new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
        LinearLayout copy = ui.col();
        ui.add(copy, ui.text(title, 18, INK, true), 0);
        ui.add(copy, ui.text(subtitle, 13, MUTED, false), 4);
        if (sideBySide) ui.add(card, copy, 14);
        else {
            LinearLayout.LayoutParams text = new LinearLayout.LayoutParams(0, -2, 1);
            text.setMarginStart(ui.dp(13));
            card.addView(copy, text);
        }
        ui.action(card, title, action);
        return card;
    }

    private void compose() {
        endSession();
        screen(Page.COMPOSE, "Отправить", null);
        heading("Что передаём?", "Выберите содержимое, затем способ передачи.");
        ui.add(body, segments(new String[]{"Файл", "Текст", "Код"}, kind.ordinal(), selected -> {
            kind = Protocol.Kind.values()[selected];
            draftError = "";
            compose();
        }), 13);

        EditText input = null;
        TextView count = null;
        if (kind == Protocol.Kind.FILE) {
            if (file != null) ui.add(body, payloadCard(file), 12);
            TextView choose = ui.button(loadingFile ? "Читаем файл…" : file == null ? "Выбрать файл" : "Заменить файл",
                    file == null ? GOLD : INK, PANEL, () -> {
                        try {
                            pickDocument.launch(new String[]{"*/*"});
                        } catch (android.content.ActivityNotFoundException unavailable) {
                            draftError = "На телефоне нет приложения для выбора файлов.";
                            compose();
                        }
                    });
            choose.setEnabled(!loadingFile);
            ui.add(body, choose, 10);
            ui.add(body, ui.text("До 64 КиБ по QR или по QR со звуком. Только звуком — до 256 Б.", 13, MUTED, false), 7);
        } else {
            input = new EditText(this);
            boolean hex = kind == Protocol.Kind.CODE;
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | (hex
                    ? android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    : android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES));
            input.setSingleLine(hex);
            input.setGravity((hex ? Gravity.CENTER_VERTICAL : Gravity.TOP) | Gravity.START);
            if (hex) input.setTypeface(Typeface.MONOSPACE);
            input.setTextSize(hex ? 23 : 17);
            input.setTextColor(INK);
            input.setHintTextColor(MUTED);
            input.setHint(hex ? "Код, например A5" : "Текст сообщения");
            input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(hex ? 2 : Protocol.MAX_FILE)});
            android.graphics.drawable.StateListDrawable inputSurface = new android.graphics.drawable.StateListDrawable();
            inputSurface.addState(new int[]{android.R.attr.state_focused}, ui.card(PANEL, GOLD, 14));
            inputSurface.addState(new int[0], ui.card(PANEL, LINE, 14));
            input.setBackground(inputSurface);
            ui.inset(input, 13, 11);
            input.setMinLines(hex ? 1 : 3);
            input.setMaxLines(hex ? 1 : 6);
            input.setText(hex ? code : text);
            count = ui.text("", 13, MUTED, false);
            ui.add(body, input, 12);
            ui.add(body, count, 6);
        }
        if (!draftError.isEmpty()) ui.add(body, info("Проверьте данные", draftError, ERROR, BAD_PANEL, BAD_LINE), 10);
        ui.add(body, ui.label("СПОСОБ ПЕРЕДАЧИ", MUTED), 14);
        ModePicker choices = new ModePicker(this);
        ui.add(body, choices, 3);
        TextView next = ui.button("Продолжить", DARK, GOLD, () -> {
            outgoing = draft();
            if (!mode.supports(outgoing)) return;
            hideKeyboard();
            probeShown = false;
            prepare();
        });
        body.addView(new View(this), new LinearLayout.LayoutParams(-1, ui.dp(8), 1));
        ui.add(body, next, 11);
        TextView sizeLabel = count;
        Runnable updateNext = () -> {
            next.setEnabled(!loadingFile && choices.getChildAt(mode.ordinal()).isEnabled());
            next.setAlpha(next.isEnabled() ? 1f : .42f);
            String title = switch (mode) {
                case QR -> "Продолжить по QR";
                case SOUND -> "Продолжить со звуком";
                case FLASH -> "Продолжить со вспышками";
                case HYBRID -> "Продолжить с QR и звуком";
            };
            if (!title.contentEquals(next.getText())) {
                next.setText(title);
                next.setBackground(ui.ripple(ui.card(mode.color, 0, 14), 14));
            }
        };
        boolean hasFlash = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                ? HardwareSession.torchId(this) != null : getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH);
        for (Channel channel : Channel.values()) {
            ui.add(choices, method(channel, () -> {
                mode = channel;
                choices.select(mode, true);
                updateNext.run();
            }), 7);
        }
        Runnable update = () -> {
            Protocol.Payload candidate = draft();
            if (candidate != null && (!mode.supports(candidate) || (mode == Channel.FLASH && !hasFlash))) mode = Channel.QR;
            if (sizeLabel != null) {
                boolean hex = kind == Protocol.Kind.CODE;
                boolean invalid = hex ? !code.matches("[0-9a-fA-F]{0,2}") : candidate == null && !text.isEmpty();
                int bytes = hex ? 0 : candidate == null ? text.getBytes(StandardCharsets.UTF_8).length : candidate.bytes.length;
                String caption = hex ? (invalid ? "Используйте цифры 0–9 и буквы A–F." :
                        candidate == null ? "Два знака из диапазонов 0–9 и A–F" : "Код готов · 1 Б")
                        : (invalid ? "Лимит 64 КиБ превышен · " : "") + Measures.size(bytes) + " · UTF-8";
                sizeLabel.setText(caption);
                sizeLabel.setTextColor(invalid ? ERROR : MUTED);
            }
            for (Channel channel : Channel.values()) {
                boolean enabled = channel.supports(candidate) && (channel != Channel.FLASH || hasFlash);
                String reason = switch (channel) {
                    case FLASH -> !hasFlash ? "Задний фонарик недоступен" : kind != Protocol.Kind.CODE
                            ? "Доступно для кода длиной 1 Б" : channel.route;
                    case SOUND -> candidate != null && !channel.supports(candidate)
                            ? "Превышен лимит звука · до 256 Б" : channel.route;
                    default -> channel.route;
                };
                ((ModePicker.Option) choices.getChildAt(channel.ordinal())).availability(enabled, reason);
            }
            choices.select(choices.getChildAt(mode.ordinal()).isEnabled() ? mode : null, false);
            updateNext.run();
        };
        if (input != null) input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int n) {
                if (kind == Protocol.Kind.CODE) code = s.toString();
                else text = s.toString();
                update.run();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        update.run();
    }

    private Protocol.Payload draft() {
        if (kind == Protocol.Kind.FILE) return file;
        if (kind == Protocol.Kind.CODE) {
            if (!code.matches("[0-9a-fA-F]{2}")) return null;
            return new Protocol.Payload(kind, "Код", new byte[]{(byte) Integer.parseInt(code, 16)});
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 1 || bytes.length > Protocol.MAX_FILE) return null;
        return new Protocol.Payload(kind, "Сообщение", bytes);
    }

    private ModePicker.Option method(Channel channel, Runnable select) {
        int tint = channel.color;
        return new ModePicker.Option(ui, channel,
                insetIcon(SignalArtwork.mark(channel), tint, SignalArtwork.tint(tint, 24), 19), select);
    }

    private View segments(String[] segments, int selected, java.util.function.IntConsumer select) {
        LinearLayout group = ui.row();
        boolean scrollable = segments.length > 4;
        ui.inset(group, 4, 4);
        group.setBackground(ui.card(0xff172529, LINE, 12));
        for (int i = 0; i < segments.length; i++) {
            int index = i;
            TextView segment = ui.button(segments[i], i == selected ? GOLD : MUTED,
                    i == selected ? 0xff384234 : Color.TRANSPARENT, () -> select.accept(index));
            segment.setTextSize(12);
            segment.setMinHeight(ui.dp(48));
            segment.setSelected(i == selected);
            if (scrollable) {
                segment.setSingleLine(true);
                ui.inset(segment, 8, 9);
            }
            group.addView(segment, new LinearLayout.LayoutParams(scrollable ? -2 : 0, -2, 1));
        }
        if (!scrollable) return group;
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setFillViewport(true);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(group, new FrameLayout.LayoutParams(-2, -2));
        if (selected >= 0 && selected < group.getChildCount()) {
            scroll.post(() -> scroll.scrollTo(Math.max(0, group.getChildAt(selected).getRight() - scroll.getWidth()), 0));
        }
        return scroll;
    }

    private LinearLayout payloadCard(Protocol.Payload payload) {
        boolean code = payload.kind == Protocol.Kind.CODE;
        String type = switch (payload.kind) {
            case FILE -> "Файл";
            case TEXT -> "Текст UTF-8";
            case CODE -> "Шестнадцатеричный код";
        };
        int tint = code ? mode.color : GOLD;
        LinearLayout card = ui.row();
        card.setBackground(ui.surface(0xff1f2e33, PANEL, LINE, 15));
        ui.inset(card, 12, 11);
        card.addView(insetIcon(code ? SignalArtwork.mark(mode) : SignalArtwork.Mark.FILE,
                tint, SignalArtwork.tint(tint, 34), 23), new LinearLayout.LayoutParams(ui.dp(43), ui.dp(43)));
        LinearLayout copy = ui.col();
        TextView name = ui.text(payload.preview(), code ? 29 : 16, code ? tint : INK, true);
        name.setMaxLines(payload.kind == Protocol.Kind.TEXT ? 5 : 2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        if (code) {
            name.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            name.setLetterSpacing(.12f);
        }
        ui.add(copy, name, 0);
        ui.add(copy, ui.text(Measures.size(payload.bytes.length) + " · " + type, 12, MUTED, false), 4);
        LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(0, -2, 1);
        position.leftMargin = ui.dp(11);
        card.addView(copy, position);
        return card;
    }

    private void prepare() {
        endSession();
        if (outgoing == null || !mode.supports(outgoing)) { compose(); return; }
        screen(Page.PREPARE, "Подготовка", mode);
        switch (mode) {
            case QR -> {
                heading("Передать по QR", "На втором телефоне откройте «Принять» и выберите «QR-коды».");
                ui.add(body, payloadCard(outgoing), 13);
                ui.add(body, info("Экран → камера", "Держите QR-код в рамке до подтверждения на телефоне получателя.",
                        GOLD, PANEL, LINE), 10);
                footer("Показать QR-коды", GOLD, this::transmit, "Сменить способ", this::compose);
            }
            case SOUND -> {
                heading("Передать звуком", "Включите приём звука на втором телефоне и положите его рядом.");
                ui.add(body, payloadCard(outgoing), 13);
                ui.add(body, soundProfiles(), 10);
                ui.add(body, info("Динамик телефона", "Отключите наушники. Сигнал повторяется, пока идёт передача.",
                        mode.color, AUDIO_PANEL, 0xff514764), 10);
                footer("Воспроизвести сигнал", mode.color, this::transmit, "Сменить способ", this::compose);
            }
            case HYBRID -> {
                heading("Передать по QR и звуку", "На втором телефоне откройте приём «QR + звук».");
                ui.add(body, payloadCard(outgoing), 13);
                ui.add(body, info("Экран и динамик работают вместе",
                        "Направьте камеру получателя на экран. Оставьте динамик и микрофон рядом.",
                        mode.color, GOOD_PANEL, 0xff39534a), 10);
                footer("Показать QR и включить звук", mode.color, this::transmit, "Сменить способ", this::compose);
            }
            case FLASH -> {
                heading("Передать вспышками", "Поверните фонарик к камере второго телефона.");
                ui.add(body, payloadCard(outgoing), 13);
                ui.add(body, info(probeShown ? "Импульс подан" : "Пробный режим", probeShown ?
                                "Убедитесь, что получатель увидел источник света в метке." :
                                "На получателе откройте «Вспышки». Начните с одного пробного импульса.",
                        mode.color, OPTICAL_PANEL, 0xff476776), 10);
                footer(probeShown ? "Передать код" : "Подать пробный импульс", mode.color,
                        () -> withPermission(Manifest.permission.CAMERA, probeShown ? this::transmit : this::probe),
                        probeShown ? "Повторить пробный импульс" : "Сменить способ",
                        probeShown ? () -> withPermission(Manifest.permission.CAMERA, this::probe) : this::compose);
            }
        }
    }

    private void probe() {
        endSession();
        probeInFlight = true;
        screen(Page.TRANSMIT, "Пробный импульс", Channel.FLASH);
        heading("Проверяем фонарик", "Камера второго телефона должна смотреть на источник света.");
        footer("Остановить", PANEL, this::prepare, null, null);
        startSession();
        session.sendFlash((byte) 0, true);
    }

    private void transmit() {
        transmitScreen(mode, outgoing);
        startSession();
        HardwareSession active = session;
        if (mode == Channel.QR || mode == Channel.HYBRID) {
            WindowManager.LayoutParams attributes = getWindow().getAttributes();
            attributes.screenBrightness = .94f;
            getWindow().setAttributes(attributes);
            if (mode == Channel.HYBRID) active.sendHybrid(outgoing);
            else active.sendQr(outgoing);
        } else if (mode == Channel.SOUND) {
            active.sendSound(outgoing, soundProfile, SoundTuning.load(this, soundProfile));
        } else {
            active.sendFlash(outgoing.bytes[0], false);
        }
    }

    void transmitScreen(Channel channel, Protocol.Payload payload) {
        endSession();
        mode = channel;
        outgoing = payload;
        probeInFlight = false;
        screen(Page.TRANSMIT, "Отправка", mode);
        switch (mode) {
            case QR, HYBRID -> {
                boolean hybrid = mode == Channel.HYBRID;
                heading(hybrid ? "Передаём по QR и звуку" : "Покажите QR-коды",
                        "Наведите камеру второго телефона на этот экран.");
                LinearLayout content = ui.col();
                FrameLayout signal = ui.artworkPanel(content);
                signal.setBackground(ui.surface(0xff282820, 0xff192325, 0xff695640, 22));
                signal.setClipToOutline(true);
                signal.addView(new SignalArtwork.Rings(this, GOLD, false), new FrameLayout.LayoutParams(-1, -1));
                content.setGravity(Gravity.CENTER_HORIZONTAL);
                ui.inset(content, 12, 14);
                qrImage = new ImageView(this);
                qrImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
                qrImage.setContentDescription("QR-код передачи");
                qrImage.setBackgroundColor(Color.WHITE);
                int qrSide = ui.dp(Math.min(284, Math.min(getResources().getConfiguration().screenWidthDp - 72,
                        Math.max(168, getResources().getConfiguration().screenHeightDp / 2))));
                content.addView(qrImage, new LinearLayout.LayoutParams(qrSide, qrSide));
                stageStatus = ui.text("Готовим кадры…", 14, GOLD, true);
                stageStatus.setGravity(Gravity.CENTER);
                ui.add(content, stageStatus, 12);
                signal.addView(content, new FrameLayout.LayoutParams(-1, -2));
                ui.add(body, signal, 13);
                if (hybrid) hybridPanel(false);
            }
            case SOUND -> {
                heading("Передаём звуком", soundProfile.label + " · " + soundHint(soundProfile));
                audioPanel(false);
            }
            case FLASH -> {
                heading("Идут вспышки", "Держите фонарик в поле зрения камеры.");
                LinearLayout optical = ui.tile(OPTICAL_PANEL, 0xff476776, 18);
                optical.setBackground(ui.surface(0xff234252, OPTICAL_PANEL, 0xff436372, 18));
                stageStatus = ui.label("Готовим фонарик…", mode.color);
                ui.add(optical, stageStatus, 0);
                FrameLayout optic = new FrameLayout(this);
                optic.setBackground(ui.card(0xff1b323e, 0, 14));
                FrameLayout lens = new FrameLayout(this);
                lens.setBackground(ui.card(0xff1b323e, 0xff4c7a88, 80));
                lens.setClipToOutline(true);
                ImageView art = new ImageView(this);
                art.setImageResource(R.drawable.lens);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setAlpha(.73f);
                art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                lens.addView(art, new FrameLayout.LayoutParams(-1, -1));
                optic.addView(lens, new FrameLayout.LayoutParams(ui.dp(120), ui.dp(120), Gravity.CENTER));
                optic.addView(new SignalArtwork.Rings(this, mode.color, false), new FrameLayout.LayoutParams(-1, -1));
                ui.addFixed(optical, optic, 159, 10);
                opticalBits = new SignalArtwork.Bits(this, false);
                ui.addFixed(optical, opticalBits, 21, 5);
                ui.add(body, optical, 13);
            }
        }
        ui.add(body, payloadCard(outgoing), 12);
        if (mode == Channel.SOUND) {
            LinearLayout playback = ui.tile(PANEL, LINE, 15);
            LinearLayout elapsed = ui.row();
            elapsed.addView(ui.text("Время передачи", 14, MUTED, false), new LinearLayout.LayoutParams(0, -2, 1));
            timer = ui.text("0:00", 16, mode.color, true);
            timer.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            elapsed.addView(timer);
            ui.add(playback, elapsed, 0);
            ui.add(playback, ui.text("Блоки повторяются. Остановите звук, когда получатель подтвердит приём.", 13, MUTED, false), 6);
            ui.add(body, playback, 10);
        } else {
            ui.add(body, ui.text("Подтверждение результата появится у получателя.", 12, MUTED, false), 10);
        }
        String stop = switch (mode) {
            case QR -> "Завершить показ";
            case SOUND -> "Остановить звук";
            case FLASH -> "Остановить вспышки";
            case HYBRID -> "Остановить передачу";
        };
        footer(stop,
                mode == Channel.QR ? PANEL : mode.color, this::transmitStopped, null, null);
    }

    private void receivePicker() {
        endSession();
        screen(Page.RECEIVE, "Принять", mode);
        heading("Выберите способ", "Используйте тот же способ, что и отправитель.");
        ModePicker choices = new ModePicker(this);
        ui.add(body, choices, 0);
        LinearLayout accessCard = ui.tile(PANEL, LINE, 14);
        TextView accessTitle = ui.text("", 14, mode.color, true);
        ui.add(accessCard, accessTitle, 0);
        TextView accessNote = ui.text("", 13, MUTED, false);
        ui.add(accessCard, accessNote, 6);
        ui.add(body, accessCard, 12);
        TextView primary = footer("", mode.color, this::beginListening, "Звуковой чат", this::openSoundChat);
        View chatAction = body.getChildAt(body.getChildCount() - 1);
        Runnable render = () -> {
            boolean ready = switch (mode) {
                case HYBRID -> hasHybridPermissions();
                case SOUND -> checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
                default -> checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
            };
            accessTitle.setText(switch (mode) {
                case SOUND -> ready ? "Микрофон доступен" : "Разрешите доступ к микрофону";
                case HYBRID -> ready ? "Камера и микрофон доступны" : "Нужен доступ к камере и микрофону";
                default -> ready ? "Камера доступна" : "Разрешите доступ к камере";
            });
            accessNote.setText(ready ? switch (mode) {
                case QR -> "Наведите камеру на QR-код отправителя.";
                case HYBRID -> "Наведите камеру на QR-код и держите микрофон рядом с динамиком отправителя.";
                case SOUND -> "Поднесите микрофон к динамику отправителя. Профиль определится автоматически.";
                case FLASH -> "Наведите камеру на фонарик отправителя.";
            } : "Нажмите кнопку ниже и подтвердите разрешение в окне Android.");
            accessTitle.setTextColor(mode.color);
            primary.setText(switch (mode) {
                case SOUND -> "Открыть микрофон";
                case HYBRID -> "Открыть камеру и микрофон";
                default -> "Открыть камеру";
            });
            primary.setBackground(ui.ripple(ui.card(mode.color, 0, 14), 14));
            chatAction.setVisibility(mode == Channel.SOUND ? View.VISIBLE : View.GONE);
            updateBadge(mode);
        };
        for (Channel channel : Channel.values()) {
            ModePicker.Option row = method(channel, () -> {
                mode = channel;
                choices.select(mode, true);
                render.run();
            });
            row.availability(true, channel.route);
            ui.add(choices, row, 7);
        }
        choices.select(mode, false);
        render.run();
    }

    private View soundProfiles() { return soundProfiles(false); }

    private String soundHint(SoundProfile profile) {
        if (profile != SoundProfile.ULTRA) return profile.hint;
        return SoundTuning.load(this, profile).highBand() ? "22,13–22,83 кГц · повышенная полоса"
                : "20,63–21,33 кГц · основная полоса";
    }

    private View soundProfiles(boolean compact) {
        LinearLayout panel = compact ? ui.col() : ui.tile(AUDIO_PANEL, 0xff514764, 16);
        if (compact) panel.setBackground(ui.card(PANEL, 0, 14));
        LinearLayout choices = ui.row();
        LinearLayout secondRow = compact ? null : ui.row();
        SoundProfile[] profiles = {SoundProfile.ULTRA, SoundProfile.QUIET, SoundProfile.FAST, SoundProfile.ROBUST};
        TextView[] buttons = new TextView[profiles.length];
        TextView hint = ui.text("", 13, INK, false);
        Runnable update = () -> {
            for (int i = 0; i < profiles.length; i++) {
                boolean selected = profiles[i] == soundProfile;
                buttons[i].setSelected(selected);
                buttons[i].setTextColor(selected ? DARK : compact ? MUTED : INK);
                int fill = selected ? Channel.SOUND.color : PANEL;
                buttons[i].setBackground(ui.ripple(ui.card(fill, compact ? 0 : LINE, 10), 10));
                String profileHint = soundHint(profiles[i]);
                buttons[i].setTooltipText(profileHint);
                buttons[i].setContentDescription(profiles[i].label + ". " + profileHint);
            }
            if (!compact) hint.setText(soundHint(soundProfile));
        };
        for (int i = 0; i < profiles.length; i++) {
            SoundProfile profile = profiles[i];
            TextView button = ui.button(profile.label, INK, PANEL, () -> {
                soundProfile = profile;
                if (compact && chat != null) chat.spectrum.profile(profile);
                update.run();
            });
            button.setTextSize(compact ? 13 : 14);
            button.setMinHeight(ui.dp(48));
            button.setSingleLine(compact);
            ui.inset(button, compact ? 7 : 6, 8);
            LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(compact ? -2 : 0, -2, 1);
            if (compact ? i > 0 : i % 2 == 1) position.leftMargin = ui.dp(4);
            (compact || i < 2 ? choices : secondRow).addView(button, position);
            buttons[i] = button;
        }
        FrameLayout tune = new FrameLayout(this);
        tune.addView(new SignalArtwork.Icon(this, SignalArtwork.Mark.TUNE, Channel.SOUND.color, 20),
                new FrameLayout.LayoutParams(-1, -1));
        tune.setContentDescription("Настройки звука");
        tune.setTooltipText("Настройки звука");
        tune.setFocusable(true);
        tune.setBackground(ui.ripple(ui.card(Color.TRANSPARENT, 0, 12), 12));
        tune.setOnClickListener(v -> {
            Protocol.Payload sample = compact ? chatAttachment : outgoing;
            if (compact && sample == null && !chatDraft.trim().isEmpty()) {
                byte[] bytes = chatMessage().getBytes(StandardCharsets.UTF_8);
                if (bytes.length <= Protocol.MAX_SOUND) sample = new Protocol.Payload(Protocol.Kind.TEXT, "Сообщение", bytes);
            }
            tuningDialog = new SoundTuningDialog(ui, soundProfile, compact, sample).show();
            tuningDialog.setOnDismissListener(d -> {
                tuningDialog = null;
                update.run();
            });
        });
        LinearLayout top = ui.row();
        if (compact) {
            HorizontalScrollView strip = new HorizontalScrollView(this);
            strip.setHorizontalScrollBarEnabled(false);
            strip.setFillViewport(true);
            strip.addView(choices, new FrameLayout.LayoutParams(-2, -2));
            top.addView(strip, new LinearLayout.LayoutParams(0, -2, 1));
            strip.post(() -> {
                for (TextView button : buttons) {
                    if (button.isSelected()) {
                        strip.scrollTo(Math.max(0, button.getRight() - strip.getWidth()), 0);
                        break;
                    }
                }
            });
        } else {
            top.addView(ui.text("Профиль звука", 16, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        }
        top.addView(tune, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        ui.add(panel, top, 0);
        if (!compact) {
            ui.add(panel, choices, 2);
            ui.add(panel, secondRow, 4);
            ui.add(panel, hint, 9);
        }
        update.run();
        return panel;
    }

    private void openSoundChat() {
        soundChat();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startChat();
        else permitChat.launch(Manifest.permission.RECORD_AUDIO);
    }

    private void soundChat() {
        endSession();
        mode = Channel.SOUND;
        LinearLayout microphone = ui.row();
        screen(Page.CHAT, "Звуковой чат", null, microphone);
        chat = new ChatView(ui, root, body, microphone, soundProfiles(true), this::retryChatPermission, chatDraft, value -> {
            chatDraft = value;
            refreshChatSend();
        }, this::chooseChatAttachment, () -> {
            if (chatAttachment != null) chatAttachment = null;
            else chatQuote = "";
            refreshChatAccessory(false);
        }, this::sendChat, this::chatSeen);
        chat.spectrum.profile(soundProfile);
        for (ChatEntry entry : chatLog) addChatLine(entry, false, false);
        chat.goToEnd(false);
        refreshChatAccessory(false);
    }

    private void retryChatPermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startChat();
        else if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            permitChat.launch(Manifest.permission.RECORD_AUDIO);
        } else {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        }
    }

    private void chooseChatAttachment() {
        try {
            pickChatDocument.launch(new String[]{"*/*"});
        } catch (android.content.ActivityNotFoundException unavailable) {
            Toast.makeText(this, "Выбор файла недоступен", Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshChatAccessory(boolean animate) {
        if (chat == null) return;
        chat.draftAccessory(chatAttachment, chatQuote, animate);
        refreshChatSend();
    }

    private String chatMessage() {
        return chatQuote.isEmpty() ? chatDraft : "> " + chatQuote + "\n" + chatDraft;
    }

    private boolean canSendChat(int count) {
        return chatListening && chatSending == null && !chatLoadingAttachment && count <= Protocol.MAX_SOUND
                && (chatAttachment != null || !chatDraft.trim().isEmpty());
    }

    private void refreshChatSend() {
        if (chat == null) return;
        int count = chatAttachment != null ? chatAttachment.bytes.length :
                chatMessage().getBytes(StandardCharsets.UTF_8).length;
        chat.updateDraft(count, canSendChat(count), chatLoadingAttachment);
    }

    private void startChat() {
        if (page != Page.CHAT || session != null) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            chatUnavailable("Для общения разрешите доступ к микрофону.");
            return;
        }
        chat.retry.setVisibility(View.GONE);
        chat.connection("Подключаем микрофон…", false, false);
        startSession();
        session.startSoundConversation(chatInbox,chatLink);
        long cutoff = System.currentTimeMillis() - ChatLink.EXPIRY;
        for (ChatEntry entry : chatLog) {
            if (entry.received() && entry.id() != 0 && entry.timestamp() >= cutoff) {
                chatLink.receipt(entry.id(), entry.receipt(), SystemClock.uptimeMillis());
            }
        }
        chat.visibleMessages();
    }

    private void chatUnavailable(String message) {
        endSession();
        chatListening = false;
        chatSending = null;
        chat.connection(message, false, false);
        chat.retry.setVisibility(View.VISIBLE);
        refreshChatSend();
    }

    private void sendChat() {
        if (session == null) return;
        byte[] bytes = chatAttachment == null ? chatMessage().getBytes(StandardCharsets.UTF_8) : chatAttachment.bytes;
        if (!canSendChat(bytes.length)) return;
        Protocol.Payload payload = chatAttachment != null ? chatAttachment :
                new Protocol.Payload(Protocol.Kind.TEXT, "Сообщение", bytes);
        if (session.sendConversation(payload, soundProfile, SoundTuning.load(this, soundProfile))) {
            chatSending = new ChatSend(payload, chatDraft, chatQuote);
            chatListening = false;
            chat.connection("Готовим звуковой сигнал…", false, true);
            refreshChatSend();
        }
    }

    private void chatLine(Protocol.Payload payload, boolean received) {
        chatLine(payload,received,0);
    }
    private void chatLine(Protocol.Payload payload, boolean received,long id) {
        boolean trim = chatLog.size() == 24;
        if (trim) chatLog.remove(0);
        ChatEntry entry = new ChatEntry(payload,received,System.currentTimeMillis(),id,received ? ChatLink.DELIVERED : 0);
        chatLog.add(entry);
        addChatLine(entry, true, trim);
    }

    private void addChatLine(ChatEntry entry, boolean animate, boolean trim) {
        Protocol.Payload payload = entry.payload();
        Runnable save = payload.kind == Protocol.Kind.FILE ? () -> saveChatAttachment(payload) : null;
        chat.append(payload,entry.received(),entry.id(),entry.received() && entry.receipt()<ChatLink.SEEN,
                chatMeta(entry),animate,trim,() -> copyChat(payload.preview()),
                payload.kind == Protocol.Kind.TEXT ? this::replyToChat : null, save);
    }

    private String chatMeta(ChatEntry e) {
        String time=android.text.format.DateFormat.getTimeFormat(this).format(e.timestamp());
        if(e.id()==0) return time;
        int author=ChatLink.author(e.id());
        if(e.received()) return (ChatLink.member(author) ? ChatLink.label(author,peerNames.get(author)) : "Собеседник")+"  ·  "+time;
        String receipt=e.receipt()==ChatLink.SEEN ? "Просмотрено" : e.receipt()==ChatLink.DELIVERED ? "Доставлено" : "Воспроизведено";
        return time+"  ·  "+receipt;
    }
    private boolean chatSeen(long id) {
        if(page!=Page.CHAT || session==null || !hasWindowFocus()) return false;
        for(int i=0;i<chatLog.size();i++) {
            ChatEntry entry=chatLog.get(i);
            if(entry.received() && entry.id()==id) {
                chatLog.set(i,entry.withReceipt(ChatLink.SEEN));
                chatLink.receipt(id,ChatLink.SEEN,SystemClock.uptimeMillis());
                return true;
            }
        }
        return false;
    }
    private void handlePeer(ChatLink.Control frame) {
        if(page!=Page.CHAT || chat==null) return;
        if(peerNames.size()>=32 && !peerNames.containsKey(frame.sender())) peerNames.remove(peerNames.keySet().iterator().next());
        peerNames.put(frame.sender(),frame.alias());
        chat.peer(ChatLink.label(frame.sender(),frame.alias()));
        for(int i=0;i<chatLog.size();i++) {
            ChatEntry entry=chatLog.get(i);
            if(!entry.received() && ChatLink.confirms(frame.stage()) && entry.id()==frame.reference()
                    && ChatLink.author(entry.id())==chatLink.self && frame.stage()>entry.receipt()) {
                entry=entry.withReceipt(frame.stage());
                chatLog.set(i,entry);
                chat.metadata(entry.id(),chatMeta(entry));
            } else if(entry.received() && ChatLink.author(entry.id())==frame.sender()) {
                chat.metadata(entry.id(),chatMeta(entry));
            }
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if(focused && chat!=null && page==Page.CHAT) chat.visibleMessages();
    }

    private void copyChat(String value) {
        try {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Сообщение", value));
            if (android.os.Build.VERSION.SDK_INT < 33) {
                Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show();
            }
        } catch (RuntimeException unavailable) {
            Toast.makeText(this, "Не удалось скопировать", Toast.LENGTH_SHORT).show();
        }
    }

    private void replyToChat(String text) {
        if (chatAttachment != null) {
            Toast.makeText(this, "Сначала отправьте или уберите вложение", Toast.LENGTH_SHORT).show();
            return;
        }
        String snippet = text.replaceAll("[\\s\\p{Z}]+", " ").trim();
        if (snippet.codePointCount(0, snippet.length()) > 28) {
            snippet = snippet.substring(0, snippet.offsetByCodePoints(0, 28)) + "…";
        }
        chatQuote = snippet;
        refreshChatAccessory(true);
        chat.focusReply();
    }

    private void saveChatAttachment(Protocol.Payload payload) {
        chatFile = payload;
        try {
            saveChatDocument.launch(payload.name);
        } catch (android.content.ActivityNotFoundException unavailable) {
            chatFile = null;
            Toast.makeText(this, "Системное окно сохранения недоступно", Toast.LENGTH_SHORT).show();
        }
    }

    private void beginListening() {
        if (mode == Channel.HYBRID) {
            if (hasHybridPermissions()) listen();
            else permitHybrid.launch(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO});
        } else {
            withPermission(mode == Channel.SOUND ? Manifest.permission.RECORD_AUDIO : Manifest.permission.CAMERA, this::listen);
        }
    }

    private boolean hasHybridPermissions() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void withPermission(String permission, Runnable action) {
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) action.run();
        else {
            permissionAction = action;
            permit.launch(permission);
        }
    }

    private void listen() {
        PreviewView camera = listenScreen();
        startSession();
        HardwareSession active = session;
        if (mode == Channel.HYBRID) active.receiveHybrid(this, camera);
        else if (mode == Channel.SOUND) active.receiveSound();
        else active.receiveCamera(this, camera, mode);
        handler.postDelayed(() -> {
            if (session == active && page == Page.LISTEN) {
                failScreen(switch (mode) {
                    case SOUND -> "Не удалось распознать звук. Поднесите телефоны ближе и уберите шум.";
                    case FLASH -> "Код не принят. Проверьте фон, положение фонарика и повторите.";
                    case HYBRID -> "Не все блоки получены. Проверьте QR в рамке, громкость динамика и повторите.";
                    case QR -> "Время вышло. Поместите весь QR-код в рамку и попросите снова показать кадры.";
                }, true);
            }
        }, mode == Channel.FLASH ? 75_000 : 180_000);
    }

    PreviewView listenScreen() {
        endSession();
        screen(Page.LISTEN, "Приём", mode);
        receiveStarted = SystemClock.uptimeMillis();
        didHaptic = false;
        hybridQrCount = hybridSoundCount = hybridRecoveredCount = hybridTotal = 0;
        if (mode == Channel.SOUND) {
            heading("Слушаем сигнал", "Держите микрофон рядом с динамиком отправителя. Профиль определится автоматически.");
            audioPanel(true);
            progressCard("Ждём первый звуковой блок");
        } else if (mode == Channel.HYBRID) {
            heading("Принимаем QR и звук", "Держите QR в рамке и микрофон рядом с динамиком.");
        } else {
            heading(mode == Channel.QR ? "Держите QR в рамке" : "Держите свет в метке",
                    mode == Channel.QR ? "Коснитесь изображения для фокусировки." :
                            "Сначала попросите отправителя дать пробный импульс.");
        }
        PreviewView camera = null;
        if (mode != Channel.SOUND) {
            boolean flash = mode == Channel.FLASH;
            FrameLayout view = new FrameLayout(this);
            view.setBackground(ui.surface(flash ? 0xff294551 : 0xff243733, NIGHT,
                    flash ? 0xff436372 : 0xff465b52, 19));
            view.setClipToOutline(true);
            camera = new PreviewView(this);
            camera.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
            camera.setScaleType(PreviewView.ScaleType.FIT_CENTER);
            camera.setContentDescription(flash ? "Камера для считывания вспышек" : "Камера для считывания QR-кода");
            view.addView(camera, new FrameLayout.LayoutParams(-1, -1));
            reticle = new Design.Reticle(this, flash);
            view.addView(reticle, new FrameLayout.LayoutParams(-1, -1));
            if (flash) {
                LinearLayout info = ui.tile(OPTICAL_PANEL, 0xff476776, 16);
                info.setBackground(ui.surface(0xff233b47, OPTICAL_PANEL, 0xff476776, 18));
                opticalStatus = ui.text("Ждём пробный импульс", 14, mode.color, true);
                opticalBits = new SignalArtwork.Bits(this, true);
                ui.add(info, opticalStatus, 0);
                ui.addFixed(info, view, 198, 10);
                ui.addFixed(info, opticalBits, 38, 10);
                ui.add(body, info, 13);
            } else {
                ui.addFixed(body, view, mode == Channel.HYBRID ? 212 : 236, 13);
                if (mode == Channel.HYBRID) hybridPanel(true);
                progressCard(mode == Channel.HYBRID ? getString(R.string.hybrid_waiting) : "Ждём первый QR-код");
            }
        }
        footer("Отменить приём", PANEL, () -> {
            recordFailure("Приём отменён");
            receivePicker();
        }, null, null);
        return camera;
    }

    private void progressCard(String label) {
        LinearLayout p = ui.tile(GOOD_PANEL, 0xff39534a, 15);
        progressText = ui.text(label, 15, INK, true);
        packetBar = new Design.Meter(this, MINT, false);
        packetBar.segments(0, 12);
        ui.add(p, progressText, 0);
        ui.addFixed(p, packetBar, 9, 8);
        if (mode == Channel.HYBRID) hybridDetails(p);
        ui.add(body, p, 11);
    }

    private void hybridDetails(LinearLayout card) {
        LinearLayout detailPanel = ui.tile(PANEL, LINE, 12);
        hybridQrDetail = ui.text("", 12, INK, false);
        hybridSoundDetail = ui.text("", 12, INK, false);
        hybridRecoveredDetail = ui.text("", 12, Channel.SOUND.color, true);
        ui.add(detailPanel, hybridQrDetail, 0);
        ui.add(detailPanel, hybridSoundDetail, 4);
        detailPanel.setVisibility(View.GONE);
        hybridBlocks = ui.button("", INK, Color.TRANSPARENT, () -> {
            boolean open = detailPanel.getVisibility() != View.VISIBLE;
            if (ValueAnimator.areAnimatorsEnabled() && card.isLaidOut()) {
                TransitionManager.beginDelayedTransition(card,
                        new AutoTransition().setOrdering(TransitionSet.ORDERING_TOGETHER).setDuration(185));
            }
            detailPanel.setVisibility(open ? View.VISIBLE : View.GONE);
            hybridBlocks.setSelected(open);
            ViewCompat.setStateDescription(hybridBlocks, getString(open ? R.string.details_open : R.string.details_closed));
            updateHybridSummary(page == Page.RESULT ? hybridSoundCount : hybridSoundCount - hybridRecoveredCount);
        });
        hybridBlocks.setTextSize(12);
        hybridBlocks.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ViewCompat.setStateDescription(hybridBlocks, getString(R.string.details_closed));
        ui.add(card, hybridRecoveredDetail, 5);
        ui.add(card, hybridBlocks, 3);
        ui.add(card, detailPanel, 3);
        renderHybridCounts(page == Page.RESULT, false);
    }

    private void updateHybridSummary(int sound) {
        String summary = getString(R.string.hybrid_blocks, hybridQrCount, sound);
        hybridBlocks.setText(getString(hybridBlocks.isSelected()
                ? R.string.hybrid_details_summary_open : R.string.hybrid_details_summary_closed, summary));
        hybridBlocks.setContentDescription(getString(R.string.hybrid_details_label, summary));
    }

    private void renderHybridCounts(boolean confirmed, boolean animate) {
        int recovered = confirmed ? hybridRecoveredCount : 0;
        int directSound = hybridSoundCount - hybridRecoveredCount;
        packetBar.hybrid(hybridQrCount, directSound + recovered, recovered, hybridTotal, animate);
        updateHybridSummary(directSound + recovered);
        hybridQrDetail.setText(getString(R.string.hybrid_qr_detail, hybridQrCount));
        hybridSoundDetail.setText(getString(R.string.hybrid_sound_detail, directSound));
        hybridRecoveredDetail.setVisibility(recovered == 0 ? View.GONE : View.VISIBLE);
        if (recovered > 0) hybridRecoveredDetail.setText(recoveredText());
    }

    private String recoveredText() {
        return getResources().getQuantityString(R.plurals.hybrid_recovered, hybridRecoveredCount, hybridRecoveredCount);
    }

    private void hybridPanel(boolean receive) {
        LinearLayout panel = ui.tile(AUDIO_PANEL, 0xff514764, 18);
        if (receive) {
            hybridCamera = ui.text("QR · Включаем камеру…", 12, GOLD, true);
            ui.add(panel, hybridCamera, 0);
        }
        hybridSound = ui.text(receive ? "Звук · Включаем микрофон…" : "Звук · Готовим сигнал…",
                12, Channel.SOUND.color, true);
        ui.add(panel, hybridSound, receive ? 7 : 0);
        wave = new Design.Meter(this, Channel.SOUND.color, true);
        wave.setBackground(ui.card(0xff1c202d, 0, 10));
        wave.setClipToOutline(true);
        ui.addFixed(panel, wave, 46, 8);
        ui.add(body, panel, 10);
    }

    private void audioPanel(boolean receive) {
        LinearLayout audio = ui.tile(AUDIO_PANEL, 0xff514764, 18);
        audio.setBackground(ui.surface(0xff2a2940, 0xff1b202c, 0xff514764, 18));
        stageStatus = ui.text(receive ? "Включаем микрофон…" : "Готовим сигнал…", 15, Channel.SOUND.color, true);
        ui.add(audio, stageStatus, 0);
        wave = new Design.Meter(this, Channel.SOUND.color, true);
        wave.setBackground(ui.card(0xff1c202d, 0, 10));
        wave.setClipToOutline(true);
        ui.addFixed(audio, wave, receive ? 105 : 127, 10);
        if (receive) {
            micStatus = ui.text("Уровень микрофона", 13, MUTED, false);
            micBar = new Design.Meter(this, Channel.SOUND.color, false);
            noiseStatus = ui.text("Фоновый шум", 13, MUTED, false);
            noiseBar = new Design.Meter(this, ERROR, false);
            dataStatus = ui.text("Данные пока не распознаны", 13, MUTED, false);
            ui.add(audio, micStatus, 8);
            ui.addFixed(audio, micBar, 7, 4);
            ui.add(audio, noiseStatus, 8);
            ui.addFixed(audio, noiseBar, 7, 4);
            ui.add(audio, dataStatus, 10);
        } else {
            ui.add(audio, ui.text("Уровень выходного сигнала", 13, MUTED, false), 7);
        }
        ui.add(body, audio, 13);
    }

    private void startSession() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        session = new HardwareSession(this, sessionEvents(SystemClock.uptimeMillis()));
    }

    HardwareSession.Events sessionEvents(long started) {
        return new HardwareSession.Events() {
            private long lastElapsedSecond = -1;

            @Override public void qr(Bitmap bitmap) {
                if (qrImage == null) return;
                android.graphics.drawable.BitmapDrawable frame = new android.graphics.drawable.BitmapDrawable(getResources(), bitmap);
                frame.setFilterBitmap(false);
                qrImage.setImageDrawable(frame);
            }
            @Override public void lane(Protocol.Carrier carrier, boolean available, String message) {
                TextView status = carrier == Protocol.Carrier.QR ?
                        (page == Page.TRANSMIT ? stageStatus : hybridCamera) : hybridSound;
                if (status == null) return;
                status.setText(getString(R.string.hybrid_lane_status, carrier == Protocol.Carrier.QR ? "QR" : Channel.SOUND.label, message));
                status.setTextColor(available ? (carrier == Protocol.Carrier.QR ? GOLD : Channel.SOUND.color) : ERROR);
            }
            @Override public void hybridProgress(int qr, int sound, int total, int recovered) {
                if (page != Page.LISTEN || mode != Channel.HYBRID || hybridBlocks == null) return;
                boolean firstQr = hybridQrCount == 0 && qr > 0;
                hybridQrCount = qr;
                hybridSoundCount = sound;
                hybridTotal = total;
                hybridRecoveredCount = recovered;
                int direct = qr + sound - recovered;
                progressText.setText(getString(R.string.hybrid_collecting, direct, total));
                renderHybridCounts(false, true);
                if (firstQr && reticle != null) reticle.pulse();
                if (direct > 0) firstHaptic();
            }
            @Override public void progress(int current, int total, String label) {
                if (stageStatus != null && (page == Page.TRANSMIT || total == 0)) stageStatus.setText(label);
                if (progressText != null && (total > 0 || mode != Channel.SOUND))
                    progressText.setText(total > 0 ? label + " · " + current + " из " + total : label);
                if (opticalStatus != null && total == 0) opticalStatus.setText(label);
                if (packetBar != null) packetBar.segments(current, total == 0 ? 12 : total);
                if (opticalBits != null && page == Page.TRANSMIT) {
                    opticalBits.update(current, (outgoing.bytes[0] & 0xff) >>> (8 - current));
                }
                if (dataStatus != null && current > 0) {
                    dataStatus.setText("Данные распознаны");
                    dataStatus.setTextColor(MINT);
                }
                if (page == Page.LISTEN && current > 0 && !didHaptic) {
                    if (mode == Channel.QR && reticle != null) reticle.pulse();
                    firstHaptic();
                }
            }
            @Override public void audio(float[] levels, float volume, float noise) {
                if (wave != null) wave.wave(levels);
                if (micBar != null) micBar.segments(Math.round(volume * 12), 12);
                if (noiseBar != null) noiseBar.segments(Math.round(noise * 12), 12);
                if (micStatus != null) micStatus.setText(volume < .025f ? "Микрофон · тихо" : "Микрофон · есть звук");
                if (noiseStatus != null) noiseStatus.setText(noise < .2f ? "Фоновый шум · низкий" : "Фоновый шум · повышенный");
                long seconds = (SystemClock.uptimeMillis() - started) / 1000;
                if (timer != null && seconds != lastElapsedSecond) {
                    lastElapsedSecond = seconds;
                    timer.setText(String.format(RU, "%d:%02d", seconds / 60, seconds % 60));
                }
            }
            @Override public void optical(float contrast, boolean pulse, int count, int prefix, boolean corrupted) {
                if (opticalStatus != null) opticalStatus.setText(corrupted ? "Код повреждён · повторите передачу" :
                        count == 8 ? "Проверяем контрольную сумму" :
                                count > 0 ? "Распознано " + count + " из 8 бит" : pulse ? "Источник обнаружен" :
                                contrast > 180 ? "Яркий фон · измените угол" : "Ждём пробный импульс");
                if (opticalBits != null) opticalBits.update(count, prefix);
                if (pulse && !didHaptic) {
                    if (reticle != null) reticle.pulse();
                    firstHaptic();
                }
            }
            @Override public void conversation(boolean sending, String status) {
                if (page != Page.CHAT) return;
                chatListening = !sending;
                chat.connection(status, !sending, sending);
                refreshChatSend();
            }
            @Override public void conversationSent(Protocol.Payload payload) {
                conversationSent(payload,0);
            }
            @Override public void spectrum(ChatSpectrum.Frame frame) {
                if(page==Page.CHAT && chat!=null) chat.spectrum.frame(frame);
            }
            @Override public void playbackPosition(ChatPlayback.Position pos) {
                if(page==Page.CHAT && chat!=null) chat.position(pos);
            }
            @Override public void service(String label) {
                if(page==Page.CHAT && chat!=null) chat.service(label);
            }
            @Override public void peerFrame(ChatLink.Control frame) { handlePeer(frame); }
            @Override public int chatReceiptStage(long id) {
                for (ChatEntry entry : chatLog) {
                    if (entry.received() && entry.id() == id) return entry.receipt();
                }
                return 0;
            }
            @Override public void chatReceived(Protocol.Payload payload,long id) {
                if(page!=Page.CHAT) return;
                int previous = chatReceiptStage(id);
                if (id != 0 && ChatLink.confirms(previous)) {
                    chatLink.receipt(id, previous, SystemClock.uptimeMillis());
                    return;
                }
                chatLine(payload,true,id);
            }
            @Override public void conversationSent(Protocol.Payload payload,long id) {
                if (page != Page.CHAT) return;
                chatLine(payload,false,id);
                ChatSend completed = chatSending;
                if (completed != null && completed.payload() == payload) {
                    chatSending = null;
                    if (chatAttachment == payload) chatAttachment = null;
                    if (payload.kind == Protocol.Kind.TEXT && chatDraft.equals(completed.draft())
                            && chatQuote.equals(completed.quote())) {
                        chatQuote = "";
                        chat.input.setText("");
                    }
                    refreshChatAccessory(false);
                }
                chat.played();
            }
            @Override public void conversationSendError(String message) {
                if (page != Page.CHAT) return;
                chatSending = null;
                chat.connection(message, false, false);
                refreshChatSend();
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
            }
            @Override public void received(Protocol.Payload payload, long millis) {
                if (page == Page.CHAT) chatLine(payload, true);
                else accept(payload, millis);
            }
            @Override public void finished() {
                if (page == Page.TRANSMIT && mode == Channel.FLASH && probeInFlight) {
                    probeInFlight = false;
                    probeShown = true;
                    prepare();
                } else transmitDone();
            }
            @Override public void error(String message) {
                if (page == Page.CHAT) chatUnavailable(message);
                else failScreen(message, page == Page.LISTEN);
            }
        };
    }

    private void firstHaptic() {
        if (didHaptic) return;
        didHaptic = true;
        root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    private void endSession() {
        if (session == null) return;
        session.close();
        session = null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams attributes = getWindow().getAttributes();
        attributes.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(attributes);
    }

    private void transmitDone() {
        transmissionSummary("Передача завершена", "Результат приёма появится на втором телефоне.");
    }

    private void transmitStopped() {
        String title = switch (mode) {
            case QR -> "Показ QR завершён";
            case SOUND -> "Звук остановлен";
            case FLASH -> "Вспышки остановлены";
            case HYBRID -> "Передача остановлена";
        };
        transmissionSummary(title, "Проверьте результат на втором телефоне. Если данные пришли не полностью, повторите передачу.");
    }

    private void transmissionSummary(String title, String subtitle) {
        endSession();
        screen(Page.PREPARE, "Отправка", mode);
        heading(title, subtitle);
        if (outgoing != null) ui.add(body, payloadCard(outgoing), 16);
        footer("На главную", mode.color, this::home, "Подготовить повтор", this::prepare);
    }

    private void accept(Protocol.Payload payload, long millis) {
        endSession();
        receiveStarted = 0;
        incoming = payload;
        savedUri = null;
        saving = false;
        errorMessage = "";
        receiveMs = millis;
        String name = payload.kind == Protocol.Kind.CODE ? "Код " + payload.preview() : payload.name;
        try {
            receiveId = journal.add(mode, name, payload.bytes.length, millis, true,
                    mode == Channel.FLASH ? "CRC-8 совпал" : "SHA-256 совпал");
        } catch (RuntimeException failure) {
            receiveId = 0;
            errorMessage = "Данные приняты. Журнал недоступен.";
        }
        result(true);
    }

    private void result() { result(false); }

    private void result(boolean freshReceipt) {
        if (incoming == null) { home(); return; }
        screen(Page.RESULT, "Результат", mode);
        Protocol.Payload payload = incoming;
        boolean isFile = payload.kind == Protocol.Kind.FILE;
        LinearLayout confirmation = ui.tile(GOOD_PANEL, 0xff39534a, 20);
        confirmation.setBackground(ui.surface(0xff243c34, GOOD_PANEL, 0xff39534a, 20));
        confirmation.setGravity(Gravity.CENTER_HORIZONTAL);
        Design.ReceiptSeal seal = new Design.ReceiptSeal(this);
        seal.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams sealSize = new LinearLayout.LayoutParams(ui.dp(70), ui.dp(70));
        confirmation.addView(seal, sealSize);
        TextView title = ui.text(isFile ? savedUri != null ? "Файл сохранён" : "Файл принят" :
                payload.kind == Protocol.Kind.CODE ? "Код принят" : "Сообщение принято", 29, INK, true);
        title.setGravity(Gravity.CENTER);
        title.setLetterSpacing(-.034f);
        ViewCompat.setAccessibilityHeading(title, true);
        ui.add(confirmation, title, 4);
        TextView subtitle = ui.text("Время приёма " + Measures.time(receiveMs) +
                "  ·  " + Measures.rate(payload.bytes.length, receiveMs), 14, MUTED, false);
        subtitle.setGravity(Gravity.CENTER);
        ui.add(confirmation, subtitle, 6);
        ui.add(body, confirmation, 0);
        if (freshReceipt) seal.play();
        if (payload.kind == Protocol.Kind.TEXT) {
            LinearLayout message = ui.tile(PANEL, LINE, 15);
            ui.add(message, ui.text("Текст сообщения · " + Measures.size(payload.bytes.length), 13, MUTED, true), 0);
            TextView value = ui.text(payload.preview(), 17, INK, false);
            value.setMaxLines(6);
            value.setEllipsize(TextUtils.TruncateAt.END);
            ui.add(message, value, 7);
            TextView expand = ui.button("Прочитать целиком", INK, PANEL, () -> {
                AlertDialog full = new AlertDialog.Builder(this).setTitle("Текст сообщения")
                        .setMessage(payload.preview()).setPositiveButton("Готово", null).show();
                TextView fullText = full.findViewById(android.R.id.message);
                if (fullText != null) fullText.setTextIsSelectable(true);
            });
            expand.setVisibility(View.GONE);
            ui.add(message, expand, 8);
            value.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
                android.text.Layout layout = value.getLayout();
                int last = layout == null ? -1 : layout.getLineCount() - 1;
                boolean clipped = last >= 0 && layout.getEllipsisCount(last) > 0;
                expand.setVisibility(clipped ? View.VISIBLE : View.GONE);
            });
            ui.add(body, message, 12);
        } else {
            ui.add(body, payloadCard(payload), 12);
        }
        ui.add(body, info("Целостность подтверждена", mode == Channel.FLASH ? "CRC-8 совпал" :
                "SHA-256 совпал · " + Protocol.hashLabel(payload), MINT, GOOD_PANEL, 0xff39534a), 11);
        if (mode == Channel.HYBRID && hybridTotal > 0) {
            progressCard(getString(R.string.hybrid_complete));
            if (freshReceipt && hybridRecoveredCount > 0) {
                packetBar.hybrid(hybridQrCount, hybridSoundCount - hybridRecoveredCount, 0, hybridTotal, false);
                packetBar.hybrid(hybridQrCount, hybridSoundCount, hybridRecoveredCount, hybridTotal, true);
            }
        }
        if (!errorMessage.isEmpty()) ui.add(body, info("Требуется внимание", errorMessage, ERROR, BAD_PANEL, BAD_LINE), 10);
        if (isFile) {
            if (savedUri != null) {
                String location = savedUri.getLastPathSegment();
                ui.add(body, info("Копия сохранена", location != null && location.startsWith("primary:Download/") ?
                        "Папка «Загрузки»" : "В расположении, выбранном при сохранении", MINT, GOOD_PANEL, 0xff39534a), 10);
            }
            TextView save = footer(saving ? "Сохраняем…" : savedUri == null ? "Сохранить файл" : "Открыть файл", MINT,
                    () -> {
                        if (saving) return;
                        if (savedUri == null) saveDocument(payload); else openDocument(payload);
                    }, "В историю", () -> history(false));
            save.setEnabled(!saving);
            save.setAlpha(saving ? .65f : 1f);
        } else {
            footer(payload.kind == Protocol.Kind.CODE ? "Скопировать код" : "Скопировать текст", MINT,
                    () -> {
                        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(payload.name, payload.preview()));
                        Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show();
                    }, "В историю", () -> history(false));
        }
    }

    private void saveDocument(Protocol.Payload payload) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(Documents.mime(payload));
        intent.putExtra(Intent.EXTRA_TITLE, payload.name);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try { createDocument.launch(intent); }
        catch (android.content.ActivityNotFoundException noPicker) {
            errorMessage = "Системное приложение для сохранения файлов недоступно.";
            result();
        }
    }

    private void openDocument(Protocol.Payload payload) {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(savedUri, Documents.mime(payload));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(intent); }
        catch (android.content.ActivityNotFoundException unsupported) {
            if (Documents.mime(payload).startsWith("text/")) {
                new android.app.AlertDialog.Builder(this).setTitle(payload.name)
                        .setMessage(new String(payload.bytes, StandardCharsets.UTF_8)).setPositiveButton("Готово", null).show();
            } else {
                errorMessage = "На телефоне нет приложения для открытия этого типа файла.";
                result();
            }
        }
    }

    private void recordFailure(String reason) {
        if (receiveStarted == 0) return;
        try {
            journal.add(mode, "Попытка приёма", 0, SystemClock.uptimeMillis() - receiveStarted, false, reason);
        } catch (RuntimeException ignored) {
            Toast.makeText(this, "Не удалось сохранить запись в журнале", Toast.LENGTH_SHORT).show();
        }
        receiveStarted = 0;
    }

    private void failScreen(String message, boolean receiving) {
        if (receiving) recordFailure(message);
        endSession();
        errorReceiving = receiving;
        errorMessage = message;
        screen(Page.ERROR, receiving ? "Приём" : "Отправка", mode);
        boolean permission = message.startsWith("Нет доступа");
        LinearLayout issue = ui.tile(BAD_PANEL, BAD_LINE, 19);
        issue.setBackground(ui.surface(0xff422d2b, BAD_PANEL, BAD_LINE, 19));
        issue.addView(insetIcon(SignalArtwork.Mark.ERROR, ERROR, 0xff573b34, 23),
                new LinearLayout.LayoutParams(ui.dp(37), ui.dp(37)));
        TextView title = ui.text(permission ? "Нужно разрешение" :
                receiving ? "Не удалось принять данные" : "Не удалось передать данные", 23, INK, true);
        ViewCompat.setAccessibilityHeading(title, true);
        ui.add(issue, title, 10);
        ui.add(issue, ui.text(message, 15, INK, false), 8);
        if (permission) ui.add(issue, ui.text("Откройте раздел «Разрешения» в настройках приложения.", 14, MUTED, false), 8);
        ui.add(body, issue, 4);
        footer(permission ? "Открыть настройки" : "Повторить", mode.color,
                permission ? () -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null))) : receiving ? this::beginListening : this::prepare,
                "Выбрать другой способ", receiving ? this::receivePicker : this::compose);
    }

    private void history(boolean metrics) {
        endSession();
        screen(metrics ? Page.METRICS : Page.HISTORY, metrics ? "Метрики" : "История", null);
        heading(metrics ? "Скорость по каналам" : "Попытки приёма", samples ?
                "Учебный пример с готовыми записями." : metrics ?
                "По результатам приёма на этом телефоне." : "Последние 100 попыток на этом телефоне.");
        ui.add(body, segments(new String[]{"На устройстве", "Учебные"}, samples ? 1 : 0, i -> {
            samples = i == 1;
            history(metrics);
        }), 12);
        if (!samples && !metrics && (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            ui.add(body, ui.button("Проверка ДЗ №3", INK, PANEL, this::receiptStudy), 8);
        }
        List<Journal.Attempt> rows;
        try { rows = samples ? example() : journal.list(metrics ? 0 : 100); }
        catch (RuntimeException failure) {
            ui.add(body, info("Журнал недоступен", "Обновите список, чтобы ещё раз загрузить записи.",
                    ERROR, BAD_PANEL, BAD_LINE), 12);
            ui.add(body, ui.button("Обновить", INK, PANEL, () -> history(metrics)), 8);
            return;
        }
        if (rows.isEmpty()) {
            LinearLayout empty = ui.tile(PANEL, LINE, 18);
            empty.addView(insetIcon(metrics ? SignalArtwork.Mark.METRICS : SignalArtwork.Mark.HISTORY,
                    GOLD, SignalArtwork.tint(GOLD, 23), 22), new LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)));
            TextView emptyTitle = ui.text(metrics ? "Пока нет замеров" : "Пока нет попыток приёма", 20, INK, true);
            ViewCompat.setAccessibilityHeading(emptyTitle, true);
            ui.add(empty, emptyTitle, 12);
            ui.add(empty, ui.text(metrics ? "После первой попытки здесь появится статистика. Скорость рассчитывается для успешных приёмов."
                    : "Примите сообщение, код или файл. Здесь появятся время, способ и результат.", 14, MUTED, false), 6);
            ui.add(empty, ui.button("Перейти к приёму", DARK, GOLD, this::receivePicker), 14);
            ui.add(body, empty, 13);
            return;
        }
        if (metrics) metricRows(rows); else attemptRows(rows);
    }

    private void attemptRows(List<Journal.Attempt> rows) {
        String[] labels = {"Все", "QR", "Звук", "Вспышки", "QR+звук"};
        ui.add(body, segments(labels, historyFilter == null ? 0 : historyFilter.ordinal() + 1, i -> {
            historyFilter = i == 0 ? null : Channel.values()[i - 1];
            history(false);
        }), 8);
        boolean shown = false;
        SimpleDateFormat dayFormat = new SimpleDateFormat("d MMMM yyyy", RU);
        SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", RU);
        String previousDay = "";
        for (Journal.Attempt row : rows) {
            if (historyFilter != null && row.channel() != historyFilter) continue;
            shown = true;
            String day = samples ? "" : dayFormat.format(row.date());
            if (!day.equals(previousDay)) {
                TextView section = ui.text(day, 13, MUTED, true);
                ViewCompat.setAccessibilityHeading(section, true);
                ui.add(body, section, 16);
                previousDay = day;
            }
            String when = samples ? "" : timeFormat.format(row.date());
            String outcome = attemptOutcome(row);
            LinearLayout tile = channelRow(row.channel(), row.name(),
                    row.channel().label + (row.bytes() > 0 ? " · " + Measures.size(row.bytes()) : "") +
                            (samples ? "" : " · " + when),
                    row.success() ? Measures.time(row.duration()) : outcome, row.success() ? MINT :
                            outcome.equals("Сбой") ? ERROR : MUTED);
            tile.setBackground(ui.ripple(ui.card(PANEL, LINE, 14), 14));
            String description = row.name() + ". " + row.channel().label + ". " + outcome + ". " +
                    (row.bytes() > 0 ? Measures.size(row.bytes()) + ". " : "") +
                    Measures.time(row.duration()) + (samples ? ". Учебный пример" : ". " + day + ", " + when);
            ui.action(tile, description, () -> attemptDetails(row, !samples && row.success() && row.bytes() > 0));
            ui.add(body, tile, 8);
        }
        if (!shown) {
            ui.add(body, info("Нет записей по этому каналу", "Для других способов в журнале есть записи.", INK, PANEL, LINE), 12);
            ui.add(body, ui.button("Показать все способы", INK, PANEL, () -> {
                historyFilter = null;
                history(false);
            }), 8);
        }
    }

    private String attemptOutcome(Journal.Attempt row) {
        if (row.success()) return "Принято";
        if (row.detail().startsWith("Приём отменён")) return "Отмена";
        if (row.detail().startsWith("Приём остановлен")) return "Остановлено";
        return "Сбой";
    }

    private void attemptDetails(Journal.Attempt row, boolean canRegister) {
        LinearLayout content = receiptContents();
        LinearLayout summary = ui.tile(PANEL, LINE, 14);
        ui.add(summary, ui.text(attemptOutcome(row), 19, row.success() ? MINT : INK, true), 0);
        ui.add(summary, ui.text(row.detail(), 14, MUTED, false), 6);
        ui.add(content, summary, 0);
        ui.add(content, receiptFact("Способ", row.channel().label), 10);
        ui.add(content, receiptFact("Длительность", Measures.time(row.duration())), 0);
        if (row.bytes() > 0) ui.add(content, receiptFact("Объём", Measures.size(row.bytes())), 0);
        if (samples) ui.add(content, ui.text("Учебный пример", 13, MUTED, false), 6);
        else ui.add(content, receiptFact("Дата", new SimpleDateFormat("dd.MM.yyyy, HH:mm", RU).format(row.date())), 0);
        AlertDialog.Builder details = new AlertDialog.Builder(this).setTitle(row.name()).setView(receiptScroll(content))
                .setNegativeButton("Готово", null);
        if (canRegister) details.setPositiveButton("В онлайн-реестр", (dialog, which) -> registerReceipt(row, null, false));
        details.show();
    }

    private void receiptStudy() {
        if (receiptAccessKey.isEmpty()) {
            LinearLayout content = receiptContents();
            ReceiptInput key = receiptField(content, "Код записи команды", true);
            AlertDialog gate = new AlertDialog.Builder(this).setTitle("Доступ для проверки").setView(receiptScroll(content))
                    .setNegativeButton("Закрыть", null).setPositiveButton("Продолжить", null).create();
            gate.setOnShowListener(ignored -> gate.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String value = key.getText().toString().trim();
                if (!validReceiptKey(key, value)) return;
                receiptAccessKey = value;
                gate.dismiss();
                receiptStudy();
            }));
            key.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            key.setOnEditorActionListener((field, actionId, event) ->
                    actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE &&
                            gate.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            gate.show();
            return;
        }
        String[] tasks = {"Участник 1 · вручную", "Участник 1 · из журнала",
                "Участник 2 · из журнала", "Участник 2 · вручную"};
        new AlertDialog.Builder(this).setTitle("Четыре замера ДЗ №3")
                .setItems(tasks, (dialog, i) -> {
                    boolean manual = i == 0 || i == 3;
                    int person = i / 2 + 1;
                    int[] sizes = {2048, 3072, 3584, 2560};
                    int[] durations = {1460, 1540, 1620, 1390};
                    var row = new Journal.Attempt(-(i + 1), System.currentTimeMillis(), Channel.QR, "Учебная квитанция",
                            sizes[i], durations[i], true, "Сценарий ДЗ №3");
                    registerReceipt(row, person + (manual ? "-manual" : "-auto"), manual);
                }).setNegativeButton("Закрыть", null).show();
    }

    private void registerReceipt(Journal.Attempt row, String study, boolean manual) {
        long start = SystemClock.elapsedRealtime();
        String id = ReceiptRegistry.receiptId(this, row);
        LinearLayout contents = receiptContents();
        LinearLayout preview = ui.tile(PANEL, LINE, 14);
        ui.add(preview, ui.text(row.channel().label, 16, row.channel().color, true), 0);
        ui.add(preview, receiptFact("Объём", row.bytes() + " Б"), 5);
        ui.add(preview, receiptFact("Длительность", row.duration() + " мс"), 0);
        ui.add(contents, preview, 0);
        ui.add(contents, ui.text("В реестр попадут способ, время приёма, длительность и объём. Содержимое и имя файла останутся на телефоне.", 13, MUTED, false), 9);
        LinearLayout credentials = ui.col();
        ReceiptInput access = receiptField(credentials, "Код записи команды", true);
        access.setText(receiptAccessKey);
        credentials.setVisibility(study == null ? View.VISIBLE : View.GONE);
        ui.add(contents, credentials, 4);
        ReceiptInput size = manual ? receiptField(contents, "Размер в байтах", false) : null;
        ReceiptInput duration = manual ? receiptField(contents, "Длительность в мс", false) : null;
        TextView status = ui.text("", 13, MUTED, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        ui.add(contents, status, 10);
        int[] attempts = {0};
        boolean[] counted = {false};

        var dialog = new AlertDialog.Builder(this).setTitle("Квитанция в реестр").setView(receiptScroll(contents))
                .setNegativeButton("Закрыть", null).setPositiveButton("Сохранить", null)
                .setNeutralButton("Открыть", null).create();
        dialog.setOnShowListener(ignored -> {
            var send = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            var open = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            open.setVisibility(View.GONE);
            send.setOnClickListener(view -> {
                String key = access.getText().toString().trim();
                if (!validReceiptKey(access, key)) return;
                attempts[0]++;
                if (manual) {
                    if (!size.getText().toString().equals(Integer.toString(row.bytes()))) {
                        size.showIssue("Сверьте объём с квитанцией выше");
                        return;
                    }
                    if (!duration.getText().toString().equals(Long.toString(row.duration()))) {
                        duration.showIssue("Сверьте длительность с квитанцией выше");
                        return;
                    }
                    size.setEnabled(false);
                    duration.setEnabled(false);
                }
                open.setVisibility(View.GONE);
                status.setVisibility(View.VISIBLE);
                status.setTextColor(MUTED);
                status.setText("Проверяем запись в реестре…");
                getSystemService(android.view.inputmethod.InputMethodManager.class)
                        .hideSoftInputFromWindow(view.getWindowToken(), 0);
                send.setEnabled(false);
                access.setEnabled(false);
                io.execute(() -> {
                    var reply = ReceiptRegistry.publish(id, row, key);
                    handler.post(() -> {
                        if (isDestroyed() || !dialog.isShowing()) return;
                        access.setEnabled(true);
                        if (manual) {
                            size.setEnabled(true);
                            duration.setEnabled(true);
                        }
                        send.setEnabled(true);
                        if (reply.code() == 401 || reply.code() == 403) {
                            status.setVisibility(View.GONE);
                            credentials.setVisibility(View.VISIBLE);
                            access.showIssue(reply.message());
                            return;
                        }
                        status.setTextColor(reply.saved() ? MINT : ERROR);
                        status.setText(reply.message());
                        if (reply.saved()) {
                            receiptAccessKey = key;
                            if (study != null && !counted[0]) {
                                counted[0] = true;
                                long elapsed = SystemClock.elapsedRealtime() - start;
                                status.setText(String.format(RU, getString(R.string.receipt_study_status),
                                        reply.message(), elapsed / 1000.0, attempts[0]));
                                android.util.Log.i("MayakStudy", study + " " + elapsed + " " + attempts[0] + " " + id);
                            }
                            send.setText("Проверить повтор");
                            open.setVisibility(View.VISIBLE);
                            open.setOnClickListener(button -> {
                                try {
                                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(reply.link())));
                                } catch (android.content.ActivityNotFoundException missing) {
                                    copyChat(reply.link());
                                }
                            });
                        }
                    });
                });
            });
        });
        dialog.show();
    }

    private LinearLayout receiptContents() {
        LinearLayout content = ui.col();
        ui.inset(content, 22, 12);
        content.setFocusableInTouchMode(true);
        return content;
    }

    private ScrollView receiptScroll(LinearLayout contents) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(contents);
        return scroll;
    }

    private LinearLayout receiptFact(String label, String value) {
        LinearLayout row = ui.row();
        ui.inset(row, 0, 4);
        row.addView(ui.text(label, 14, MUTED, false), new LinearLayout.LayoutParams(0, -2, 1));
        TextView number = ui.text(value, 14, INK, true);
        number.setGravity(Gravity.END);
        number.setFontFeatureSettings("tnum");
        row.addView(number, new LinearLayout.LayoutParams(0, -2, 1));
        ViewCompat.setScreenReaderFocusable(row, true);
        return row;
    }

    private ReceiptInput receiptField(LinearLayout contents, String label, boolean password) {
        ReceiptInput field = new ReceiptInput(ui);
        field.setId(View.generateViewId());
        field.setSingleLine(true);
        field.setInputType(password ? android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                : android.text.InputType.TYPE_CLASS_NUMBER);
        field.setTextSize(16);
        field.setTextColor(INK);
        field.setMinHeight(ui.dp(48));
        if (password) {
            field.setSaveEnabled(false);
            field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(128)});
        }
        TextView title = ui.text(label, 14, MUTED, true);
        title.setLabelFor(field.getId());
        ui.add(contents, title, 8);
        ui.add(contents, field, 0);
        ui.add(contents, field.issue, 3);
        return field;
    }

    private static final class ReceiptInput extends EditText {
        final TextView issue;

        ReceiptInput(Design ui) {
            super(ui.context);
            issue = ui.text("", 14, ERROR, false);
            issue.setVisibility(View.GONE);
            issue.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        }

        void showIssue(String message) {
            requestFocus();
            issue.setVisibility(View.VISIBLE);
            issue.setText(message);
            issue.post(() -> issue.requestRectangleOnScreen(new android.graphics.Rect(0, 0,
                    issue.getWidth(), issue.getHeight()), true));
        }

        @Override protected void onTextChanged(CharSequence value, int start, int before, int count) {
            super.onTextChanged(value, start, before, count);
            if (issue != null && issue.getVisibility() == View.VISIBLE) {
                issue.setVisibility(View.GONE);
                issue.setText("");
            }
        }

        @Override public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo node) {
            super.onInitializeAccessibilityNodeInfo(node);
            if (issue != null && issue.getVisibility() == View.VISIBLE) {
                node.setContentInvalid(true);
                node.setError(issue.getText());
            }
        }
    }

    private boolean validReceiptKey(ReceiptInput field, String key) {
        if (key.matches("[A-Za-z0-9_-]{16,128}")) return true;
        field.showIssue(getString(R.string.receipt_invalid_key));
        return false;
    }

    private void metricRows(List<Journal.Attempt> rows) {
        int success = 0;
        for (Journal.Attempt row : rows) if (row.success()) success++;
        LinearLayout summary = ui.tile(PANEL, LINE, 17);
        TextView summaryTitle = ui.text("Успешные приёмы", 15, INK, true);
        ViewCompat.setAccessibilityHeading(summaryTitle, true);
        ui.add(summary, summaryTitle, 0);
        int accent = success > 0 ? MINT : INK;
        TextView percentage = ui.text(String.format(RU, "%.0f %%", 100.0 * success / rows.size()), 34, accent, true);
        percentage.setFontFeatureSettings("tnum");
        ui.add(summary, percentage, 4);
        android.widget.ProgressBar share = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        share.setMax(rows.size());
        share.setProgress(success);
        share.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
        share.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(LINE));
        share.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ui.addFixed(summary, share, 8, 6);
        ui.add(summary, ui.text("Подтверждено " + success + " из " + rows.size(), 14, MUTED, false), 6);
        ui.add(body, summary, 12);
        LinearLayout compare = ui.tile(PANEL, LINE, 14);
        TextView comparisonTitle = ui.text("Приём кода A5", 16, INK, true);
        ViewCompat.setAccessibilityHeading(comparisonTitle, true);
        ui.add(compare, comparisonTitle, 0);
        ui.add(compare, ui.text("Один байт на каждом канале. В таблице — медианное время приёма.", 13, MUTED, false), 5);
        ui.add(compare, comparisonRow("Канал", "Время", "бит/с", true), 9);
        boolean hasPaired = false;
        for (Channel channel : Channel.values()) {
            List<Long> times = new ArrayList<>();
            long bytes = 0;
            long duration = 0;
            for (Journal.Attempt row : rows) {
                if (row.channel() != channel || !row.success()) continue;
                times.add(row.duration());
                bytes += row.bytes();
                duration += row.duration();
            }
            if (times.isEmpty()) ui.add(body, channelRow(channel, channel.label, "Нет успешных приёмов",
                    "—", MUTED), 8);
            else {
                long median = Math.round(Measures.median(times.stream().mapToLong(v -> v).toArray()));
                // Use the ratio of totals, rather than averaging throughput from unequal files.
                String rate = Measures.rate(bytes, duration);
                ui.add(body, channelRow(channel, channel.label, "Принято " + times.size() + " · медиана " + Measures.time(median),
                        rate, channel.color), 8);
            }
            long[] paired = rows.stream().filter(r -> r.channel() == channel && r.success()
                            && r.bytes() == 1 && r.name().equals("Код A5"))
                    .mapToLong(Journal.Attempt::duration).toArray();
            if (paired.length > 0) hasPaired = true;
            long pairMedian = Math.round(Measures.median(paired));
            View divider = new View(this);
            divider.setBackgroundColor(LINE);
            ui.addFixed(compare, divider, 1, 6);
            ui.add(compare, comparisonRow(channel.label, paired.length == 0 ? "—" : Measures.time(pairMedian),
                    pairMedian <= 0 ? "—" : String.format(RU, "%.2f", 8000.0 / pairMedian), false), 6);
        }
        if (hasPaired) ui.add(body, compare, 10);
        else ui.add(body, info("Сравнение одного байта", "Примите код A5 разными способами, чтобы сравнить время передачи одинаковых данных.",
                INK, PANEL, LINE), 10);
        ui.add(body, ui.text("Скорость — общий объём успешно принятых данных, делённый на время их приёма от запуска до проверки. " +
                "Отмены и тайм-ауты учитываются в общем числе попыток.", 13, MUTED, false), 10);
    }

    private LinearLayout channelRow(Channel channel, String title, String detail, String value, int tone) {
        LinearLayout row = ui.row();
        row.setBackground(ui.card(PANEL, LINE, 14));
        ui.inset(row, 12, 11);
        row.addView(insetIcon(SignalArtwork.mark(channel), channel.color, SignalArtwork.tint(channel.color, 26), 17),
                new LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)));
        LinearLayout copy = ui.col();
        TextView name = ui.text(title, 16, INK, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(copy, name, 0);
        ui.add(copy, ui.text(detail, 13, MUTED, false), 4);
        LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(0, -2, 1);
        position.setMargins(ui.dp(9), 0, ui.dp(6), 0);
        row.addView(copy, position);
        TextView tag = ui.text(value, 13, tone, true);
        tag.setFontFeatureSettings("tnum");
        tag.setBackground(ui.card(SignalArtwork.tint(tone, 25), 0, 7));
        ui.inset(tag, 6, 4);
        var config = getResources().getConfiguration();
        if (config.screenWidthDp < 350 || config.fontScale > 1.25f) {
            LinearLayout.LayoutParams tagPosition = new LinearLayout.LayoutParams(-2, -2);
            tagPosition.topMargin = ui.dp(6);
            copy.addView(tag, tagPosition);
        } else {
            row.addView(tag);
        }
        return row;
    }

    private LinearLayout comparisonRow(String label, String time, String rate, boolean header) {
        LinearLayout row = ui.row();
        int tone = header ? MUTED : INK;
        row.addView(ui.text(label, 13, tone, header), new LinearLayout.LayoutParams(0, -2, 1.3f));
        TextView timeCell = ui.text(time, 13, tone, header);
        timeCell.setFontFeatureSettings("tnum");
        timeCell.setGravity(Gravity.END);
        row.addView(timeCell, new LinearLayout.LayoutParams(0, -2, 1));
        TextView rateCell = ui.text(rate, 13, tone, header);
        rateCell.setFontFeatureSettings("tnum");
        rateCell.setGravity(Gravity.END);
        row.addView(rateCell, new LinearLayout.LayoutParams(0, -2, 1));
        if (!header) {
            row.setContentDescription(label + ". " + (time.equals("—") ? "Замера нет" :
                    "Время " + time + (rate.equals("—") ? "" : ". Скорость " + rate + " бит в секунду")));
            ViewCompat.setScreenReaderFocusable(row, true);
        }
        return row;
    }

    private static List<Journal.Attempt> example() {
        return java.util.Arrays.asList(
                new Journal.Attempt(1, 0, Channel.QR, "маршрут.txt", 4096, 3200, true, "Учебный пример SHA-256"),
                new Journal.Attempt(2, 0, Channel.SOUND, "Сообщение", 46, 5750, true, "Учебный пример SHA-256"),
                new Journal.Attempt(3, 0, Channel.FLASH, "Код A5", 1, 16000, true, "Учебный пример CRC-8"),
                new Journal.Attempt(4, 0, Channel.SOUND, "Попытка приёма", 0, 180000, false, "Учебный тайм-аут"),
                new Journal.Attempt(5, 0, Channel.QR, "Код A5", 1, 800, true, "Учебный прогон одного байта"),
                new Journal.Attempt(6, 0, Channel.SOUND, "Код A5", 1, 2000, true, "Учебный прогон одного байта"));
    }

    private void hideKeyboard() {
        getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    private void back() {
        switch (page) {
            case HOME -> finish();
            case COMPOSE, RECEIVE, CHAT, RESULT, HISTORY, METRICS, PRIVACY -> home();
            case PREPARE -> compose();
            case TRANSMIT -> prepare();
            case LISTEN -> {
                recordFailure("Приём отменён");
                receivePicker();
            }
            case ERROR -> { if (errorReceiving) receivePicker(); else compose(); }
        }
    }

    @Override protected void onStop() {
        super.onStop();
        if (page == Page.CHAT) {
            endSession();
            chatListening = false;
            chatSending = null;
            chat.closeMenu();
            chat.connection("Прослушивание приостановлено", false, false);
            refreshChatSend();
            return;
        }
        if (session == null) return;
        boolean waiting = page == Page.LISTEN;
        if (waiting) recordFailure("Приём остановлен при сворачивании");
        endSession();
        if (waiting) receivePicker(); else prepare();
    }

    @Override protected void onResume() {
        super.onResume();
        if (page == Page.CHAT) {
            startChat();
            return;
        }
        if (page != Page.ERROR || !errorMessage.startsWith("Нет доступа")) return;
        String permission = mode == Channel.SOUND ? Manifest.permission.RECORD_AUDIO : Manifest.permission.CAMERA;
        if (mode == Channel.HYBRID ? hasHybridPermissions() : checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            if (errorReceiving) receivePicker(); else prepare();
        }
    }

    @Override protected void onDestroy() {
        if (tuningDialog != null) tuningDialog.dismiss();
        endSession();
        handler.removeCallbacksAndMessages(null);
        io.execute(journal::close);
        io.shutdown();
        super.onDestroy();
    }
}
