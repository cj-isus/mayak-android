package app.mayak.transfer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.lifecycle.Lifecycle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 28)
public final class ChatComposerDeviceTest {
    private static final Instrumentation INSTRUMENTATION = InstrumentationRegistry.getInstrumentation();
    private static final long WAIT_MILLIS = 5_000;

    /** Start the receiver only after the sender logs "initial playback complete" for this run. */
    @Test public void livePairRecoversAMissedMessageAndLetsANewMessageInterrupt() {
        var args = InstrumentationRegistry.getArguments();
        String role = args.getString("live_retry", "");
        org.junit.Assume.assumeTrue(role.equals("sender") || role.equals("receiver"));
        String tag = args.getString("retry_tag");
        assertTrue(tag != null && tag.matches("[A-Za-z0-9]{1,12}"));
        String missed = "R-" + tag;
        String fresh = "N-" + tag;
        var context = INSTRUMENTATION.getTargetContext();
        var settings = SoundTuning.load(context, SoundProfile.ULTRA);
        boolean highBand = args.getString("high_band", "true").equals("true");
        new SoundTuning(18, 500, 2, 250, true, highBand).save(context, SoundProfile.ULTRA);
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(a -> a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            if (role.equals("receiver")) {
                await(scenario, a -> text(scroll(a), fresh) != null, "New message never reached the receiver", 150000);
                scenario.onActivity(a -> assertTrue("Interrupted retry arrived before the new message",
                        text(scroll(a), missed) == null));
                retryEvent(tag, role, "received new message");
                await(scenario, a -> text(scroll(a), missed) != null, "The interrupted retry did not resume", 140000);
                retryEvent(tag, role, "received missed message");
                SystemClock.sleep(32_000);
                scenario.onActivity(a -> assertEquals(1, countText(scroll(a), missed)));
                retryEvent(tag, role, "passed");
                return;
            }

            scenario.onActivity(a -> input(a).setText(missed));
            await(scenario, a -> required(a, R.id.chat_send).isEnabled(), "Sender not ready");
            scenario.onActivity(a -> click(required(a, R.id.chat_send)));
            await(scenario, a -> text(scroll(a), missed) != null, "Initial message did not play", 20000);
            retryEvent(tag, role, "initial playback complete");
            scenario.onActivity(a -> input(a).setText(fresh));
            await(scenario, a -> hasTextContaining(content(a), "Досылаю сообщение"), "No background retry", 130000);
            long start = SystemClock.uptimeMillis();
            scenario.onActivity(a -> click(required(a, R.id.chat_send)));
            await(scenario, a -> {
                var bar = (android.widget.ProgressBar) required(a, R.id.chat_transfer_progress);
                return bar.isShown() && bar.getProgress() > 10;
            }, "New playback waited for the background retry", 3000);
            retryEvent(tag, role, "new playback after " + (SystemClock.uptimeMillis() - start) + " ms");
            await(scenario, a -> {
                TextView row = text(scroll(a), missed);
                if (row == null) return false;
                View bubble = (View) row.getParent();
                return hasTextContaining(bubble, "Доставлено") || hasTextContaining(bubble, "Просмотрено");
            }, "No acknowledgement for the recovered message", 150000);
            scenario.onActivity(a -> assertEquals(1, countText(scroll(a), missed)));
            retryEvent(tag, role, "acknowledged missed message");
            retryEvent(tag, role, "passed");
        } catch (AssertionError | RuntimeException failure) {
            retryEvent(tag, role, "failed: " + failure.getMessage());
            throw failure;
        } finally {
            settings.save(context, SoundProfile.ULTRA);
        }
    }

    private static void retryEvent(String tag, String role, String line) {
        android.util.Log.i("MayakRetryQA", tag + " " + line);
        var file = new java.io.File(INSTRUMENTATION.getTargetContext().getFilesDir(), "retry-" + tag + "-" + role + ".txt");
        try (var out = new java.io.FileOutputStream(file, true)) {
            out.write((SystemClock.uptimeMillis() + " " + line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException failure) {
            throw new AssertionError("Could not record retry evidence", failure);
        }
    }

    private static int countText(View view, String value) {
        if (view instanceof TextView label) return value.contentEquals(label.getText()) ? 1 : 0;
        int count = 0;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) count += countText(group.getChildAt(i), value);
        }
        return count;
    }

    /** Start once per phone with -e live_chat sender|receiver and an identical unique -e message. */
    @Test public void livePairPresenceSpectrumAndReadReceipt() throws Exception {
        var args = InstrumentationRegistry.getArguments();
        String role = args.getString("live_chat", "");
        org.junit.Assume.assumeTrue(role.equals("sender") || role.equals("receiver"));
        String value = args.getString("message");
        String peerBrand = args.getString("peer_brand");
        assertTrue(value != null && !value.isEmpty() && peerBrand != null && !peerBrand.isEmpty());
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(a -> a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            await(scenario, a -> required(a, R.id.chat_spectrum).isShown(), "Spectrum is missing");
            String marker = "На связи · " + peerBrand;
            if (role.equals("receiver")) {
                await(scenario, a -> text(scroll(a), value) != null, "Incoming message never appeared", 160000);
                var receiptTime = SystemClock.uptimeMillis();
                android.util.Log.i("MayakLiveQA", "receiver received");
                await(scenario, a -> hasTextPrefix(scroll(a), peerBrand + " · "), "Missing sender on incoming bubble", 95000);
                saveScreen("received");
                // Keep the receiving chat in the foreground until the return packet can play and retry.
                while (SystemClock.uptimeMillis() - receiptTime < 65000) SystemClock.sleep(500);
            } else {
                await(scenario, a -> hasTextPrefix(content(a), marker), "No acoustic peer announcement from " + peerBrand, 150000);
                android.util.Log.i("MayakLiveQA", "sender presence");
                scenario.onActivity(a -> input(a).setText(value));
                await(scenario, a -> required(a, R.id.chat_send).isEnabled(), "Unable to send");
                scenario.onActivity(a -> click(required(a, R.id.chat_send)));
                android.util.Log.i("MayakLiveQA", "sender send");
                await(scenario, a -> {
                    var bar = (android.widget.ProgressBar)required(a, R.id.chat_transfer_progress);
                    return bar.isShown() && bar.getProgress() >= 150 && bar.getProgress() < 800;
                }, "Playback progress did not move", 12000);
                saveScreen("transmitting");
                await(scenario, a -> {
                    TextView row = text(scroll(a), value);
                    return row != null && hasTextContaining((View)row.getParent(), "Просмотрено");
                }, "No read receipt for this outgoing bubble", 100000);
                android.util.Log.i("MayakLiveQA", "sender saw read receipt");
                saveScreen("seen");
                // Leave time for the peer to learn our identity if the outgoing message preempted HELLO.
                SystemClock.sleep(53000);
            }
        }
    }

    // On two devices run this method with -e quiet_pair echo first, then
    // -e quiet_pair origin. Only the origin knows the random suffix in advance.
    @Test public void quietChatRoundTripThroughSpeakers() {
        String role = InstrumentationRegistry.getArguments().getString("quiet_pair", "");
        org.junit.Assume.assumeTrue(role.equals("origin") || role.equals("echo"));
        boolean origin = role.equals("origin");
        var target = INSTRUMENTATION.getTargetContext();
        var prefs = target.getSharedPreferences("chat.identity", Context.MODE_PRIVATE);
        boolean wasQuiet = prefs.getBoolean("quietChat", false);
        var previous = ChatOptions.load(target, SoundProfile.QUIET);
        var previousTuning = SoundTuning.load(target, SoundProfile.QUIET);
        // The paired acceptance test requires read receipts and one compact copy.
        // Keep the developer's chosen input, carrier guard and amplitude.
        new ChatOptions(previous.retries(),previous.retrySeconds(),previous.carrierDb(),previous.guardMs(),
                true,false,previous.mic(),false).save(target,SoundProfile.QUIET);
        new SoundTuning(previousTuning.level(),previousTuning.gapMs(),1,previousTuning.turnaroundMs(),true)
                .save(target,SoundProfile.QUIET);
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(a -> {
                a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                click(text(content(a), "Тихий"));
                assertTrue(text(content(a), "Тихий").isSelected());
            });
            String[] token = { UUID.randomUUID().toString().substring(0, 8) };
            if (!origin) {
                await(scenario, a -> hasLabel(scroll(a), label -> {
                    if (!label.matches("Тест[0-9a-f]{8}")) return false;
                    token[0] = label.substring(4);
                    return true;
                }), "No quiet challenge on the receiving phone", 100000);
                // Allow the read receipt to finish before sending the echo.
                SystemClock.sleep(10500);
            }
            String outgoing = (origin ? "Тест" : "Эхо") + token[0];
            String incoming = (origin ? "Эхо" : "Тест") + token[0];
            scenario.onActivity(a -> input(a).setText(outgoing));
            await(scenario, a -> required(a, R.id.chat_send).isEnabled(), "Chat is not ready");
            long start = SystemClock.uptimeMillis();
            scenario.onActivity(a -> click(required(a, R.id.chat_send)));
            await(scenario, a -> text(scroll(a), incoming) != null, "Missing matching echo", 95000);
            await(scenario, a -> {
                TextView bubble = text(scroll(a), outgoing);
                return bubble != null && hasTextContaining((View) bubble.getParent(), "Просмотрено");
            }, "No read receipt for the exact outgoing message", 60000);
            android.util.Log.i("MayakLiveQA", role + " verified in " + (SystemClock.uptimeMillis() - start) + " ms");
            if (origin) SystemClock.sleep(11000);
            scenario.onActivity(a -> {
                assertEquals(1, countMessage(scroll(a), incoming));
                assertEquals(1, countMessage(scroll(a), outgoing));
            });
        } finally {
            prefs.edit().putBoolean("quietChat", wasQuiet).apply();
            previous.save(target,SoundProfile.QUIET);
            previousTuning.save(target,SoundProfile.QUIET);
        }
    }

    private static int countMessage(View view, String value) {
        if (view instanceof TextView row) return value.contentEquals(row.getText()) ? 1 : 0;
        int count = 0;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) count += countMessage(group.getChildAt(i), value);
        }
        return count;
    }

    private static boolean hasTextPrefix(View view, String prefix) {
        return hasLabel(view, s -> s.regionMatches(true, 0, prefix, 0, prefix.length()));
    }

    private static boolean hasTextContaining(View view, String part) {
        return hasLabel(view, s -> s.contains(part));
    }

    private static boolean hasLabel(View view, Predicate<String> predicate) {
        if (view instanceof TextView label && label.isShown() && predicate.test(label.getText().toString())) return true;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasLabel(group.getChildAt(i), predicate)) return true;
            }
        }
        return false;
    }

    private static void saveScreen(String name) throws Exception {
        var bitmap = INSTRUMENTATION.getUiAutomation().takeScreenshot();
        assertNotNull("Cannot capture current chat", bitmap);
        var file = new java.io.File(INSTRUMENTATION.getTargetContext().getFilesDir(), "live-" + name + ".png");
        try (var out = new java.io.FileOutputStream(file)) {
            assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out));
        } finally { bitmap.recycle(); }
    }

    @Test public void freshChatSelectsUltrasoundAndSendHasNoClickSound() {
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(activity -> {
                assertTrue(text(content(activity), "Ультра").isSelected());
                assertFalse(required(activity, R.id.chat_send).isSoundEffectsEnabled());
            });
        }
    }

    @Test public void spectrumTracksProfileAndUsesTheMeasuredPeakForTheDisplayedRange() {
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(activity -> {
                var chart = (ChatSignalView) required(activity, R.id.chat_spectrum);
                click(text(content(activity), "Быстрый"));
                assertTrue(chart.getContentDescription().toString().contains("0–24"));
                float[] levels = new float[ChatSpectrum.HALF + 1];
                Arrays.fill(levels, -100f);
                levels[64] = -24f;
                levels[480] = -53f;
                chart.mode(true, false);
                chart.frame(new ChatSpectrum.Frame(levels, 64, 480, 480));
                click(chart);
                String upper = chart.getContentDescription().toString();
                assertTrue(upper, upper.contains("22,50 кГц") && upper.contains("-53 dBFS"));
                click(chart);
                String wide = chart.getContentDescription().toString();
                assertTrue(wide, wide.contains("3,00 кГц") && wide.contains("-24 dBFS"));
                click(text(content(activity), "Ультра"));
                assertTrue(chart.getContentDescription().toString().contains("18–24"));
            });
        }
    }

    @Test public void playbackSwitchesFromPreparationToActualAudioProgress() {
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(activity -> {
                HardwareSession.Events events = activity.sessionEvents(0);
                events.conversation(true, "Отправляю");
                var progress = (android.widget.ProgressBar) required(activity, R.id.chat_transfer_progress);
                assertTrue(progress.isIndeterminate());
                var chart = required(activity, R.id.chat_spectrum);
                assertTrue(chart.getContentDescription().toString().contains("18–24"));
                click(text(content(activity), "Быстрый"));
                assertTrue("Active track must keep the actual band", chart.getContentDescription().toString().contains("18–24"));
                events.playbackPosition(new ChatPlayback.Position(1, 2, 1, 1, false, 12000, 48000));
                assertFalse(progress.isIndeterminate());
                assertEquals(250, progress.getProgress());
                assertTrue(hasTextContaining(content(activity), "Пакет 1/2"));
                events.conversation(false, "Слушаю");
                assertFalse(progress.isShown());
                assertTrue(chart.getContentDescription().toString().contains("Слышимые тоны"));
                assertTrue(chart.getContentDescription().toString().contains("0–24"));
            });
        }
    }

    @Test public void receiptsOnlyAdvanceTheMatchingOutgoingBubbleAndSurviveRecreation() {
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(a -> {
                int self = a.getSharedPreferences("chat.identity", 0).getInt("station", 0);
                long first = ((long)self << 32) | 1, second = first + 1;
                int peer = self ^ 8;
                var events = a.sessionEvents(0);
                events.conversationSent(message("Первое"), first);
                events.conversationSent(message("Второе"), second);
                events.peerFrame(new ChatLink.Control(ChatLink.MISSING, peer, second, "Телефон"));
                assertTrue(hasTextContaining((View)text(scroll(a), "Второе").getParent(), "Воспроизведено"));
                events.peerFrame(new ChatLink.Control(ChatLink.DELIVERED, peer, second, "Телефон"));
                assertTrue(hasTextContaining((View)text(scroll(a), "Второе").getParent(), "Доставлено"));
                events.peerFrame(new ChatLink.Control(ChatLink.SEEN, peer, second, "Телефон"));
                events.peerFrame(new ChatLink.Control(ChatLink.DELIVERED, peer, second, "Телефон"));
            });
            scenario.recreate();
            scenario.onActivity(a -> {
                assertTrue(hasTextContaining((View)text(scroll(a), "Первое").getParent(), "Воспроизведено"));
                assertTrue(hasTextContaining((View)text(scroll(a), "Второе").getParent(), "Просмотрено"));
                View spectrum = required(a, R.id.chat_spectrum);
                assertTrue(spectrum.getContentDescription().toString().contains("18–24"));
                click(spectrum);
                assertTrue(spectrum.getContentDescription().toString().contains("0–24"));
            });
        }
    }

    @Test public void messageBelowTheViewportIsSeenOnlyAfterScrollingToIt() {
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(a -> {
                for (int i = 0; i < 18; i++) a.sessionEvents(0).received(message("Сообщение " + i + "\nИстория"), 0);
            });
            await(scenario, a -> scroll(a).getScrollY() > 0 && !scroll(a).canScrollVertically(1), "No history");
            scenario.onActivity(a -> {
                scroll(a).scrollTo(0, 0);
                a.sessionEvents(0).chatReceived(message("Новое"), 0x6d12345600000009L);
            });
            await(scenario, a -> isShown(a, R.id.chat_latest), "New message stole focus");
            scenario.onActivity(a -> {
                assertEquals(ChatLink.DELIVERED, lastReceipt(a));
                click(required(a, R.id.chat_latest));
            });
            await(scenario, a -> lastReceipt(a) == ChatLink.SEEN, "Visible message never marked seen");
        }
    }

    private static int lastReceipt(MainActivity activity) {
        var state = new android.os.Bundle();
        activity.onSaveInstanceState(state);
        return state.getInt("chat-" + (state.getInt("chatLength") - 1) + "Receipt");
    }

    @Test public void ultrasonicPlaybackShowsTwoCopiesAndReturnsToTheMicrophone() throws Exception {
        var context = INSTRUMENTATION.getTargetContext();
        var saved = SoundTuning.load(context, SoundProfile.ULTRA);
        new SoundTuning(18, 500, 2, 250, true, true).save(context, SoundProfile.ULTRA);
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(a -> input(a).setText("На связи"));
            await(scenario, a -> required(a, R.id.chat_send).isEnabled(), "Microphone unavailable");
            scenario.onActivity(a -> click(required(a, R.id.chat_send)));
            await(scenario, a -> {
                var bar = (android.widget.ProgressBar)required(a, R.id.chat_transfer_progress);
                return bar.isShown() && bar.getProgress() > 120 && bar.getProgress() < 470
                        && hasTextContaining(content(a), "копия 1/2")
                        && required(a, R.id.chat_spectrum).getContentDescription().toString().startsWith("ПЕРЕДАТЧИК");
            }, "First copy has no playback telemetry", 8000);
            boolean capture = InstrumentationRegistry.getArguments().containsKey("capture_monitor");
            if (capture) saveScreen("copy-one");
            await(scenario, a -> hasTextPrefix(content(a), "Пауза · копия 2/2"), "No pause before the next copy", 8000);
            await(scenario, a -> hasTextContaining(content(a), "Пакет 1/1 · копия 2/2"), "Second copy is missing");
            if (capture) saveScreen("copy-two");
            await(scenario, a -> text(scroll(a), "На связи") != null && !isShown(a, R.id.chat_transfer_progress)
                    && required(a, R.id.chat_spectrum).getContentDescription().toString().startsWith("МИКРОФОН"),
                    "Playback completed without returning to the microphone", 10000);
        } finally { saved.save(context, SoundProfile.ULTRA); }
    }

    @Test @SdkSuppress(minSdkVersion = 29) public void shortQuietTextUpdatesEstimateAndPersists() {
        var context = INSTRUMENTATION.getTargetContext();
        SoundTuning previous = SoundTuning.load(context, SoundProfile.QUIET);
        SoundTuning.DEFAULT.save(context, SoundProfile.QUIET);
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(activity -> {
                click(text(content(activity), "Тихий"));
                input(activity).setText("Привет");
                java.util.ArrayList<View> settings = new java.util.ArrayList<>();
                content(activity).findViewsWithText(settings, "Настройки звука", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                assertEquals(1, settings.size());
                click(settings.get(0));
                for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                    TextView option = text(root, "Ускорять короткие сообщения");
                    if (option == null) continue;
                    assertNotNull(text(root, "До возврата к приёму ≈ 18,6 с"));
                    option.performClick();
                    assertTrue(((android.widget.CompoundButton) option).isChecked());
                    assertNotNull(text(root, "До возврата к приёму ≈ 6,0 с"));
                    click(text(root, "Сохранить"));
                    return;
                }
                throw new AssertionError("Quiet settings did not open");
            });
            INSTRUMENTATION.waitForIdleSync();
            assertTrue(SoundTuning.load(context, SoundProfile.QUIET).shortText());
        } finally { previous.save(context, SoundProfile.QUIET); }
    }

    @Test public void playbackUsesSettingsFromTheMomentOfSending() {
        var context = INSTRUMENTATION.getTargetContext();
        SoundTuning previous = SoundTuning.load(context, SoundProfile.FAST);
        SoundTuning custom = new SoundTuning(9, 650, 2, 650);
        custom.save(context, SoundProfile.FAST);
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(activity -> {
                click(text(content(activity), "Быстрый"));
                input(activity).setText("A");
            });
            await(scenario, activity -> required(activity, R.id.chat_send).isEnabled(), "Microphone unavailable");
            long[] start = new long[1];
            scenario.onActivity(activity -> {
                start[0] = SystemClock.elapsedRealtime();
                click(required(activity, R.id.chat_send));
                SoundTuning.DEFAULT.save(context, SoundProfile.FAST);
                input(activity).setText("B");
            });
            await(scenario, activity -> required(activity, R.id.chat_send).isEnabled(), "Microphone did not reopen", 20_000);
            long elapsed = SystemClock.elapsedRealtime() - start[0];
            var packets = Protocol.frames(message("A"), Protocol.AUDIO_CHUNK);
            long samples = 0;
            for (byte[] packet : packets) samples += SoundProfile.FAST.packetSamples(packet.length);
            long expected = samples * 1000 * custom.copies() / SoundModem.SAMPLE_RATE
                    + (packets.size() * custom.copies() - 1L) * custom.gapMs() + custom.turnaroundMs();
            assertTrue("Transmission finished early: " + elapsed + " ms vs " + expected, elapsed >= expected - 140);
            scenario.onActivity(activity -> assertEquals("B", input(activity).getText().toString()));
        } finally { previous.save(context, SoundProfile.FAST); }
    }

    @Test public void draftAndMessagesSurviveRecreationOnHome() {
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(activity -> {
                input(activity).setText("Ещё пишу");
                activity.sessionEvents(SystemClock.uptimeMillis()).received(message("До встречи"), 0);
                activity.getOnBackPressedDispatcher().onBackPressed();
            });
            scenario.recreate();
            scenario.onActivity(activity -> {
                enterChat(activity);
                assertEquals("Ещё пишу", input(activity).getText().toString());
                assertNotNull(text(content(activity), "До встречи"));
            });
        }
    }

    @Test public void returningToChatReopensMicrophoneAndKeepsProfile() {
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(activity -> {
                click(text(content(activity), "Тихий"));
                input(activity).setText("Вернусь в чат");
            });
            for (int pass = 0; pass < 3; pass++) {
                await(scenario, activity -> required(activity, R.id.chat_send).isEnabled(),
                        "Audio capture did not become ready");
                scenario.moveToState(Lifecycle.State.CREATED);
                scenario.onActivity(activity -> assertFalse(required(activity, R.id.chat_send).isEnabled()));
                scenario.moveToState(Lifecycle.State.RESUMED);
            }
            await(scenario, activity -> required(activity, R.id.chat_send).isEnabled(),
                    "Audio capture did not resume");
            scenario.onActivity(activity -> {
                assertTrue(text(content(activity), "Тихий").isSelected());
                assertEquals("Вернусь в чат", input(activity).getText().toString());
            });
        }
    }

    @Test public void incomingBurstKeepsVisibleMessageInPlaceWhenHistoryIsFull() {
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            String anchor = "Строка 14\nВторая строка\nТретья строка";
            scenario.onActivity(activity -> {
                HardwareSession.Events events = activity.sessionEvents(SystemClock.uptimeMillis());
                for (int i = 0; i < 24; i++) {
                    events.received(message("Строка " + i + "\nВторая строка\nТретья строка"), 0);
                }
            });
            await(scenario, activity -> scroll(activity).getScrollY() > 0 && !scroll(activity).canScrollVertically(1),
                    "Initial messages did not finish layout");
            int[] position = new int[2];
            scenario.onActivity(activity -> {
                ScrollView timeline = scroll(activity);
                timeline.scrollTo(0, timeline.getScrollY() / 2);
                text(content(activity), anchor).getLocationOnScreen(position);
                HardwareSession.Events events = activity.sessionEvents(SystemClock.uptimeMillis());
                for (int i = 0; i < 3; i++) events.received(message("Новое " + i), 0);
            });
            INSTRUMENTATION.waitForIdleSync();
            scenario.onActivity(activity -> {
                int[] after = new int[2];
                text(content(activity), anchor).getLocationOnScreen(after);
                assertEquals("Visible message shifted after older entries were removed", position[1], after[1], 2);
            });
        }
    }

    @Test public void multilineDraftUsesUtf8BudgetAndSurvivesRecreation() {
        String draft = "Первая строка\nВторая строка";
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(activity -> {
                EditText input = input(activity);
                View send = required(activity, R.id.chat_send);
                HardwareSession.Events events = activity.sessionEvents(SystemClock.uptimeMillis());
                events.conversation(false, "Микрофон включён");
                assertFalse("An empty draft cannot be sent", send.isEnabled());
                assertTrue("The input needs space for multiple lines", input.getMaxLines() > 1);

                char[] withinLimit = new char[Protocol.MAX_SOUND / 2];
                Arrays.fill(withinLimit, 'я');
                input.setText(new String(withinLimit));
                assertTrue("A draft of exactly 256 UTF-8 bytes should fit", send.isEnabled());
                input.append("я");
                assertFalse("129 Cyrillic characters need 258 UTF-8 bytes", send.isEnabled());

                input.setText(draft);
                events.conversation(true, "Воспроизводим звуковой сигнал");
                assertFalse("Starting another transmission during playback must be blocked", send.isEnabled());
                assertEquals(draft, input.getText().toString());
                events.conversation(false, "Микрофон включён");
                assertTrue(send.isEnabled());
                events.received(message("Входящее сообщение"), 0);
                assertEquals(draft, input.getText().toString());
            });
            scenario.recreate();
            scenario.onActivity(activity -> {
                assertEquals(draft, input(activity).getText().toString());
                assertNotNull(text(content(activity), "Входящее сообщение"));
            });
        }
    }

    @Test public void longPressCopiesAndQuotesWhileKeepingTypedText() {
        String incoming = "Встречаемся у маяка";
        String draft = "Хорошо";
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(activity -> {
                activity.sessionEvents(SystemClock.uptimeMillis()).received(message(incoming), 0);
                input(activity).setText(draft);
            });
            await(scenario, activity -> {
                View bubble = text(content(activity), incoming);
                return bubble != null && bubble.isShown() && bubble.getHeight() > 0;
            }, "The incoming bubble did not become visible");
            scenario.onActivity(activity -> longPressBubble(activity, incoming));
            choosePopupAction("Копировать");
            await(scenario, activity -> {
                ClipData clip = activity.getSystemService(ClipboardManager.class).getPrimaryClip();
                return clip != null && clip.getItemCount() > 0 && incoming.contentEquals(clip.getItemAt(0).getText());
            }, "Copy did not put the message text on the clipboard");

            scenario.onActivity(activity -> longPressBubble(activity, incoming));
            choosePopupAction("Ответить");
            await(scenario, activity -> isShown(activity, R.id.chat_draft_accessory),
                    "Reply did not show its draft preview");
            scenario.onActivity(activity -> {
                View accessory = required(activity, R.id.chat_draft_accessory);
                assertNotNull(text(accessory, incoming));
                assertEquals(draft, input(activity).getText().toString());
                click(required(activity, R.id.chat_remove_accessory));
                assertEquals(draft, input(activity).getText().toString());
            });
            await(scenario, activity -> !isShown(activity, R.id.chat_draft_accessory),
                    "The quote preview did not close");
        }
    }

    @Test @SdkSuppress(minSdkVersion = 29)
    public void chosenDocumentAppearsAsRemovableAttachment() throws Exception {
        ContentResolver resolver = INSTRUMENTATION.getTargetContext().getContentResolver();
        String name = "mayak-" + UUID.randomUUID().toString().substring(0, 8) + ".txt";
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri document = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
        assertNotNull("Could not create a disposable test document", document);
        try {
            try (OutputStream file = resolver.openOutputStream(document)) {
                assertNotNull(file);
                file.write("Маяк".getBytes(StandardCharsets.UTF_8));
            }
            String draft = "Черновик";
            try (ActivityScenario<MainActivity> scenario = openChat()) {
                scenario.onActivity(activity -> input(activity).setText(draft));
                IntentFilter filter = IntentFilter.create(Intent.ACTION_OPEN_DOCUMENT, "*/*");
                filter.addCategory(Intent.CATEGORY_OPENABLE);
                Instrumentation.ActivityResult result = new Instrumentation.ActivityResult(
                        Activity.RESULT_OK, new Intent().setData(document));
                Instrumentation.ActivityMonitor picker = INSTRUMENTATION.addMonitor(filter, result, true);
                try {
                    scenario.onActivity(activity -> click(required(activity, R.id.chat_attach)));
                    await(scenario, activity -> isShown(activity, R.id.chat_draft_accessory),
                            "The chosen document did not reach the composer");
                    assertEquals("The paperclip must open the Android document picker", 1, picker.getHits());
                } finally {
                    INSTRUMENTATION.removeMonitor(picker);
                }
                scenario.onActivity(activity -> {
                    View accessory = required(activity, R.id.chat_draft_accessory);
                    assertNotNull(text(accessory, name));
                    assertEquals(draft, input(activity).getText().toString());
                    click(required(activity, R.id.chat_remove_accessory));
                    assertEquals(draft, input(activity).getText().toString());
                });
                await(scenario, activity -> !isShown(activity, R.id.chat_draft_accessory),
                        "The attachment preview did not close");
            }
        } finally {
            resolver.delete(document, null, null);
        }
    }

    @Test public void incomingMessageDoesNotStealScrollWhenReadingEarlierMessages() {
        try (ActivityScenario<MainActivity> scenario = openChat()) {
            scenario.onActivity(activity -> {
                HardwareSession.Events events = activity.sessionEvents(SystemClock.uptimeMillis());
                for (int i = 1; i <= 18; i++) {
                    events.received(message("Сообщение " + i + "\nВторая строка\nТретья строка"), 0);
                }
            });
            await(scenario, activity -> scroll(activity).getScrollY() > 0 && !scroll(activity).canScrollVertically(1),
                    "The conversation did not follow new messages at the bottom");
            scenario.onActivity(activity -> {
                scroll(activity).scrollTo(0, 0);
                assertTrue(scroll(activity).canScrollVertically(1));
                activity.sessionEvents(SystemClock.uptimeMillis()).received(message("Новое сообщение"), 0);
            });
            await(scenario, activity -> isShown(activity, R.id.chat_latest),
                    "There is no action to jump to the incoming message");
            scenario.onActivity(activity -> {
                assertEquals("Incoming traffic stole the reader's scroll position", 0, scroll(activity).getScrollY());
                click(required(activity, R.id.chat_latest));
            });
            await(scenario, activity -> !scroll(activity).canScrollVertically(1)
                            && !isShown(activity, R.id.chat_latest),
                    "The jump action did not reach the bottom");
        }
    }

    @Test public void forecastFollowsUtf8BudgetProfileAndReturnToShortMode() {
        var target = INSTRUMENTATION.getTargetContext();
        var old = SoundTuning.load(target, SoundProfile.QUIET);
        var prefs = target.getSharedPreferences("chat.identity",Context.MODE_PRIVATE);
        boolean wasQuiet = prefs.getBoolean("quietChat",false);
        new SoundTuning(18,500,1,250,true).save(target,SoundProfile.QUIET);
        try (var scenario = openChat()) {
            scenario.onActivity(a -> {
                click(text(content(a),"Тихий"));
                var estimate = (TextView)required(a,R.id.chat_draft_estimate);
                var count = (TextView)required(a,R.id.chat_draft_bytes);
                assertFalse(estimate.isShown());
                input(a).setText("Телефон!");
                assertTrue(estimate.isShown());
                assertTrue(estimate.getText().toString().contains("6,0"));
                assertTrue(count.getText().toString().contains("15 / 256"));
                input(a).append("я");
                assertTrue(estimate.getText().toString().contains("18,6"));
                click(text(content(a),"Быстрый"));
                assertFalse(estimate.getText().toString().contains("18,6"));
                click(text(content(a),"Тихий"));
                assertTrue(estimate.getText().toString().contains("18,6"));
                input(a).setText(new String(new char[129]).replace('\0','а'));
                assertEquals("Сократите на 2 Б",estimate.getText().toString());
                assertFalse(required(a,R.id.chat_send).isEnabled());
                input(a).setText("Привет");
                assertTrue(estimate.getText().toString().contains("6,0"));
                input(a).setText("");
                assertFalse(estimate.isShown());
            });
        } finally {
            old.save(target,SoundProfile.QUIET);
            prefs.edit().putBoolean("quietChat",wasQuiet).apply();
        }
    }

    @Test public void monitorFoldsAndKeepsItsSettingWithoutChangingTheBand() {
        var target = INSTRUMENTATION.getTargetContext();
        var prefs = target.getSharedPreferences("chat.appearance",Context.MODE_PRIVATE);
        boolean folded = prefs.getBoolean("foldSpectrum",false);
        prefs.edit().putBoolean("foldSpectrum",false).apply();
        try (var scenario = openChat()) {
            int[] heights = {0};
            await(scenario,a -> isShown(a,R.id.chat_chart_toggle),"No fold button");
            scenario.onActivity(a -> {
                heights[0] = required(a,R.id.chat_spectrum).getHeight();
                click(required(a,R.id.chat_chart_toggle));
            });
            await(scenario,a -> required(a,R.id.chat_spectrum).getHeight() < heights[0], "No extra room in chat");
            assertTrue(prefs.getBoolean("foldSpectrum",false));
            scenario.recreate();
            scenario.onActivity(a -> {
                var toggle = required(a,R.id.chat_chart_toggle);
                assertEquals("Развернуть спектр",toggle.getContentDescription().toString());
                click(toggle);
            });
            await(scenario,a -> required(a,R.id.chat_spectrum).getHeight() == heights[0],"Did not restore spectrum");
        } finally { prefs.edit().putBoolean("foldSpectrum",folded).apply(); }
    }

    @Test public void outgoingStatusExplanationTracksVerifiedReceiptsOnly() {
        try (var scenario = openChat()) {
            scenario.onActivity(a -> {
                int self = a.getSharedPreferences("chat.identity",0).getInt("station",0);
                long id = ((long)self << 32) | 63;
                var events = a.sessionEvents(0);
                events.conversationSent(message("Статус"),id);
                var bubble = (View)text(scroll(a),"Статус").getParent();
                var details = (TextView)bubble.findViewById(R.id.chat_delivery_details);
                assertNotNull(details);
                assertFalse(details.isShown());
                click(bubble);
                assertTrue(details.isShown());
                assertTrue(details.getText().toString().contains("пока не пришло"));
                events.peerFrame(new ChatLink.Control(ChatLink.SEEN,self^8,id+1,"Телефон"));
                assertTrue(details.getText().toString().contains("пока не пришло"));
                events.peerFrame(new ChatLink.Control(ChatLink.DELIVERED,self^8,id,"Телефон"));
                assertTrue(details.getText().toString().contains("принял сообщение"));
                events.peerFrame(new ChatLink.Control(ChatLink.SEEN,self^8,id,"Телефон"));
                assertTrue(hasTextContaining(bubble,"Просмотрено"));
                click(bubble);
                assertFalse(details.isShown());
            });
        }
    }

    @Test public void reconnectAfterMicrophoneErrorPreservesDraftAndHistory() {
        try (var scenario = openChat()) {
            scenario.onActivity(a -> input(a).setText("Черновик"));
            await(scenario,a -> required(a,R.id.chat_send).isEnabled(),"No microphone",10000);
            scenario.onActivity(a -> a.sessionEvents(0).error("Микрофон занят"));
            await(scenario,a -> !isShown(a,R.id.chat_spectrum) && isShown(a,R.id.chat_pair_shortcut),
                    "Inactive chart obscures recovery");
            scenario.onActivity(a -> {
                var button = (TextView)required(a,R.id.chat_pair_shortcut);
                assertEquals("Повторить подключение",button.getText().toString());
                assertFalse(required(a,R.id.chat_send).isEnabled());
                click(button);
            });
            await(scenario,a -> required(a,R.id.chat_send).isEnabled() && isShown(a,R.id.chat_spectrum),
                    "Retry did not reconnect",10000);
            scenario.onActivity(a -> {
                assertEquals("Черновик",input(a).getText().toString());
                var events = a.sessionEvents(0);
                events.received(message("До встречи"),0);
                events.error("Микрофон занят");
                var retry = text(content(a),"Повторить подключение");
                assertTrue(retry.isShown());
                click(retry);
            });
            await(scenario,a -> required(a,R.id.chat_send).isEnabled(),"No microphone with history",10000);
            scenario.onActivity(a -> {
                assertEquals("Черновик",input(a).getText().toString());
                assertNotNull(text(scroll(a),"До встречи"));
            });
        }
    }

    @Test public void deliveryHintsFollowOneBubbleAndPreserveDraft() throws Exception {
        // The conversation is a UI fixture. No audio or actual receipts are required.
        try (var scenario = openChat()) {
            scenario.onActivity(a -> {
                var events = a.sessionEvents(0);
                int self = a.getSharedPreferences("chat.identity",0).getInt("station",0);
                long first = ((long)self << 32) | 71, second = first + 1;
                events.received(message("Встретимся у входа?"),0);
                events.conversationSent(message("> Встретимся у входа?\nДа, у главного"),first);
                events.peerFrame(new ChatLink.Control(ChatLink.SEEN,self ^ 8,first,"Саша"));
                events.received(message("Хорошо, уже иду"),0);
                events.conversationSent(message("Я на месте"),second);
                events.conversation(false, "Слушаю все профили");
                events.peerFrame(new ChatLink.Control(ChatLink.DELIVERED,self ^ 8,second,"Саша"));
                input(a).setText("Жду");
                var one = (View)text(scroll(a),"Да, у главного").getParent();
                var two = (View)text(scroll(a),"Я на месте").getParent();
                click(one);
                var firstDetails = (TextView)one.findViewById(R.id.chat_delivery_details);
                assertTrue(firstDetails.isShown());
                assertTrue(firstDetails.getText().toString().contains("на экране"));
                assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(
                        firstDetails.getCurrentTextColor(), 0xff252134) >= 4.5);
                click(two);
                assertFalse(firstDetails.isShown());
                assertTrue(two.findViewById(R.id.chat_delivery_details).isShown());
                assertEquals("Жду",input(a).getText().toString());
            });
            if (InstrumentationRegistry.getArguments().containsKey("capture_monitor")) {
                INSTRUMENTATION.waitForIdleSync();
                SystemClock.sleep(480);
                saveScreen("receipts-ui");
            }
        }
    }

    private static ActivityScenario<MainActivity> openChat() {
        var context = INSTRUMENTATION.getTargetContext();
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            var automation = INSTRUMENTATION.getUiAutomation();
            assertNotNull("Grant microphone access before starting the detached pair test", automation);
            automation.grantRuntimePermission(context.getPackageName(), Manifest.permission.RECORD_AUDIO);
        }
        ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class);
        try {
            scenario.onActivity(ChatComposerDeviceTest::enterChat);
            return scenario;
        } catch (AssertionError | RuntimeException failure) {
            scenario.close();
            throw failure;
        }
    }

    private static void enterChat(MainActivity activity) {
        View action = text(content(activity), "Звуковой чат");
        assertNotNull("Home has no sound chat action", action);
        while (!action.isClickable() && action.getParent() instanceof View parent) action = parent;
        click(action);
    }

    private static void longPressBubble(MainActivity activity, String message) {
        View bubble = text(content(activity), message);
        assertNotNull("Incoming message is missing", bubble);
        while (!bubble.isLongClickable() && bubble.getParent() instanceof View parent) bubble = parent;
        assertTrue("The message has no long-press action", bubble.performLongClick());
    }

    private static void choosePopupAction(String label) {
        UiAutomation automation = INSTRUMENTATION.getUiAutomation();
        long deadline = SystemClock.uptimeMillis() + WAIT_MILLIS;
        do {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root != null) {
                for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(label)) {
                    if (!label.contentEquals(node.getText() == null ? "" : node.getText())) continue;
                    AccessibilityNodeInfo target = node;
                    while (target != null && !target.isClickable()) target = target.getParent();
                    if (target == null) continue;
                    Rect bounds = new Rect();
                    target.getBoundsInScreen(bounds);
                    float density = INSTRUMENTATION.getTargetContext().getResources().getDisplayMetrics().density;
                    assertTrue("Message action is clipped: " + label, bounds.height() >= Math.round(44 * density));
                    if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
                }
            }
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Message action is unavailable: " + label);
    }

    private static void await(ActivityScenario<MainActivity> scenario, Predicate<MainActivity> condition, String error) {
        await(scenario, condition, error, WAIT_MILLIS);
    }

    private static void await(ActivityScenario<MainActivity> scenario, Predicate<MainActivity> condition,
                              String error, long timeout) {
        long deadline = SystemClock.uptimeMillis() + timeout;
        boolean[] match = {false};
        do {
            scenario.onActivity(activity -> match[0] = condition.test(activity));
            if (match[0]) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError(error);
    }

    private static void click(View view) {
        assertTrue("Action is disabled", view.isEnabled());
        assertTrue("Action has no click handler", view.performClick());
    }

    private static View required(MainActivity activity, int id) {
        View view = activity.findViewById(id);
        assertNotNull("Missing " + activity.getResources().getResourceEntryName(id), view);
        return view;
    }

    private static boolean isShown(MainActivity activity, int id) {
        View view = activity.findViewById(id);
        return view != null && view.isShown();
    }

    private static View content(MainActivity activity) { return activity.findViewById(android.R.id.content); }

    private static EditText input(MainActivity activity) { return (EditText) required(activity, R.id.chat_message_input); }

    private static ScrollView scroll(MainActivity activity) {
        return (ScrollView) required(activity, R.id.chat_conversation_scroll);
    }

    private static Protocol.Payload message(String text) {
        return new Protocol.Payload(Protocol.Kind.TEXT, "Сообщение", text.getBytes(StandardCharsets.UTF_8));
    }

    private static TextView text(View view, String value) {
        if (view instanceof TextView label && value.contentEquals(label.getText())) return label;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView match = text(group.getChildAt(i), value);
                if (match != null) return match;
            }
        }
        return null;
    }
}
