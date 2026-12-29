package app.mayak.transfer;

import static org.junit.Assert.*;

import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
public final class SoundLabDeviceTest {
    private static final SoundProfile QUIET = SoundProfile.QUIET;
    private static final SoundTuning DEFAULT = new SoundTuning(18,500,1,250,true);
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    private static TextView label(View root, String text) {
        if (root instanceof TextView row && text.contentEquals(row.getText())) return row;
        if (root instanceof ViewGroup group) {
            for (int i=0; i<group.getChildCount(); i++) {
                TextView found = label(group.getChildAt(i),text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static TextView item(Dialog d, String text) {
        var row = label(d.getWindow().getDecorView(),text);
        assertNotNull("Missing control " + text,row);
        assertTrue("Hidden control " + text,row.isShown());
        return row;
    }

    private static void click(Dialog d, String text) {
        var target = item(d,text);
        assertTrue(target.isEnabled());
        if (target instanceof CompoundButton option) {
            // CompoundButton changes its value even without an OnClickListener.
            boolean previous = option.isChecked();
            option.performClick();
            assertEquals(text, !previous, option.isChecked());
        } else assertTrue(text,target.performClick());
    }

    private static Dialog open(MainActivity a, ChatLink link) {
        return new SoundTuningDialog(new Design(a),QUIET,link,null).show(() -> {});
    }

    private static View action(Dialog d, String name) {
        var matches = new java.util.ArrayList<View>();
        d.getWindow().getDecorView().findViewsWithText(matches,name,View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        assertEquals(name,1,matches.size());
        return matches.get(0);
    }

    @Test public void fineControlsClampAtLimitsAndCancelRestoresProfile() {
        var original = SoundTuning.load(context, QUIET);
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(a -> {
                var link = new ChatLink(42,"Lab",new Random(10));
                var d = open(a, link);
                var more = action(d, "Увеличить · Амплитуда сигнала");
                var less = action(d, "Уменьшить · Амплитуда сигнала");
                // Work in the dialog draft only. Do not write a high volume preset to the device.
                for (int level = original.level(); level < 30; level++) assertTrue(more.performClick());
                assertFalse(more.isEnabled());
                item(d, "30 %");
                assertTrue(less.performClick());
                item(d, "29 %");
                assertTrue(more.isEnabled());
                for (int level = 29; level > 6; level--) assertTrue(less.performClick());
                assertFalse(less.isEnabled());
                item(d, "6 %");
                if (original.level() == 6) assertTrue(more.performClick());
                click(d, "Тесты");
                item(d, "Сохранить");
                click(d, "Отмена");
            });
            assertEquals(original, SoundTuning.load(context,QUIET));
        }
    }

    @Test public void quickPairOpensWithoutTransmittingAndClosingRestoresNormalChat() {
        var link = new ChatLink(58,"Lab",new Random(11));
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(a -> {
                var d = new SoundTuningDialog(new Design(a),QUIET,link,null).show(() -> {},true);
                assertTrue(item(d,"Пара").isSelected());
                assertTrue(item(d,"Тесты").isSelected());
                item(d,"Включить ответчик");
                assertFalse(link.probe.active(SystemClock.uptimeMillis()));
                click(d,"Закрыть");
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertFalse(link.probe.active(SystemClock.uptimeMillis()));
        }
    }

    @Test public void choicesKeepWordsAndTouchTargetsOnNarrowScreensWithLargeText() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (float scale : new float[]{1f, 1.3f, 1.8f}) {
                var config = new Configuration(context.getResources().getConfiguration());
                config.fontScale = scale;
                var ui = new Design(context.createConfigurationContext(config));
                var w = new SoundWidgets(ui);
                for (String[] words : new String[][]{
                        {"Скорость", "Баланс", "Запас"}, {"Распознавание", "Стандартный"},
                        {"Эфир", "Модем", "Пара", "Отчёт"}}) {
                    var choice = w.new Choices(words,words.length,0,i -> {});
                    for (int dp : new int[]{250, 380, 250}) {
                        var group = choice.layout;
                        group.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(dp), View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                        group.layout(0,0,group.getMeasuredWidth(),group.getMeasuredHeight());
                        for (var button : choice.buttons) {
                            String message = button.getText() + " at " + dp + "dp and scale " + scale;
                            assertEquals(message, 1, button.getLineCount());
                            assertTrue(message, button.getWidth() >= ui.dp(48));
                            assertTrue(message, button.getHeight() >= ui.dp(48));
                            assertTrue(message, button.getRight() <= ((View)button.getParent()).getWidth());
                        }
                    }
                    assertTrue(choice.buttons[1].performClick());
                    assertEquals(1, choice.index());
                    assertTrue(choice.buttons[1].isSelected());
                }
            }
        });
    }

    @Test public void savingAndCancellingAllTabsKeepsIndependentProfiles() {
        var old = SoundTuning.load(context, QUIET);
        var oldOptions = ChatOptions.load(context,QUIET);
        var ultra = ChatOptions.load(context,SoundProfile.ULTRA);
        DEFAULT.save(context,QUIET);
        ChatOptions.DEFAULT.save(context,QUIET);
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            var link = new ChatLink(42,"Lab",new Random(10));
            scenario.onActivity(a -> {
                var d = open(a, link);
                click(d,"Запас");
                click(d,"Канал");
                click(d,"Стандартный");
                click(d,"Отмена");
            });
            assertEquals(DEFAULT,SoundTuning.load(context, QUIET));
            assertEquals(ChatOptions.DEFAULT,ChatOptions.load(context,QUIET));
            scenario.onActivity(a -> {
                var d = open(a, link);
                click(d,"Баланс");
                click(d,"Отметка «Просмотрено»");
                click(d,"Канал");
                click(d,"Распознавание");
                click(d,"Тесты");
                click(d,"Пара");
                click(d,"Включить ответчик");
                item(d,"Дождитесь включения микрофона в чате.");
                click(d,"Сохранить");
            });
            assertEquals(2,SoundTuning.load(context,QUIET).copies());
            assertEquals(ChatOptions.Mic.VOICE,link.options().mic());
            assertFalse(link.options().seen());
            assertEquals(link.options(),ChatOptions.load(context,QUIET));
            assertEquals(ultra,ChatOptions.load(context,SoundProfile.ULTRA));
            scenario.onActivity(a -> {
                var d = open(a,link);
                click(d,"Пассивный приём");
                click(d,"Канал");
                assertNull(label(d.getWindow().getDecorView(),"Отметка «Просмотрено»"));
                click(d,"Сбросить");
                assertTrue(((CompoundButton)item(d,"Ускорять короткие сообщения")).isChecked());
                assertFalse(((CompoundButton)item(d,"Пассивный приём")).isChecked());
                click(d,"Сохранить");
            });
            assertEquals(DEFAULT, SoundTuning.load(context,QUIET));
            assertEquals(ChatOptions.DEFAULT, ChatOptions.load(context,QUIET));
        } finally { old.save(context,QUIET); oldOptions.save(context,QUIET); }
    }

    @Test public void allProfilesCleanAndFixedBandExtendedPacketsRoundTrip() {
        for (SoundProfile profile : SoundProfile.values()) {
            for (boolean full : new boolean[]{false,true}) {
                var result = ModemBench.run(profile, DEFAULT,
                        new ModemBench.Scenario(ModemBench.Channel.CLEAN,0,1,full), (i,n,p) -> {});
                assertEquals(result.report(),1,result.exact());
                assertEquals(full ? 18 : 10,result.bytes());
                assertEquals(!full && profile.fixedBand(),result.compact());
            }
        }
    }

    @Test public void interferenceSweepIsDeterministicAndUsesTheSelectedBand() throws Exception {
        ChatDiagnostics sweep = new ChatDiagnostics();
        for (var c : ModemBench.Channel.values()) {
            for (int i=0; i<3; i++) {
                var profile = i == 0 ? QUIET : SoundProfile.ULTRA;
                var t = new SoundTuning(18,500,1,250,true,i == 2);
                var scenario = new ModemBench.Scenario(c,1,3,false);
                var r = ModemBench.run(profile,t,scenario,(a,b,p) -> {});
                sweep.result(r);
                android.util.Log.i("MayakBench",r.report().replace('\n',' '));
                assertEquals(3,r.attempts());
                assertEquals(276480L,r.samples());
                assertEquals(i == 2,r.highBand());
                if (c == ModemBench.Channel.CLEAN) assertEquals(3,r.exact());
                if (i == 0) assertEquals(r.exact(),ModemBench.run(profile,t,scenario,(a,b,p) -> {}).exact());
            }
        }
        writeReport(sweep);
    }

    @Test public void measureLongDropouts() throws Exception {
        ChatDiagnostics sweep = new ChatDiagnostics();
        for (int gap=3;gap<ModemBench.gapLevels();gap++) {
            for (int band=0;band<3;band++) {
                var profile = band == 0 ? QUIET : SoundProfile.ULTRA;
                var tuning = new SoundTuning(18,500,1,250,true,band == 2);
                var scenario = new ModemBench.Scenario(ModemBench.Channel.GAP,gap,3,false);
                var result = ModemBench.run(profile,tuning,scenario,(a,b,p) -> {});
                assertEquals(3,result.attempts());
                assertTrue(result.exact() >= 0 && result.exact() <= result.attempts());
                assertEquals(276480L,result.samples());
                sweep.result(result);
            }
        }
        assertEquals(15,sweep.results().length);
        writeReport(sweep);
    }

    private void writeReport(ChatDiagnostics sweep) throws Exception {
        JSONObject report = new JSONObject(SoundLabReport.json(QUIET, DEFAULT, ChatOptions.DEFAULT, sweep, null, 0));
        report.remove("saved");
        try (var file = context.openFileOutput("sound-lab.json", Context.MODE_PRIVATE)) {
            file.write(report.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static ChatLink.Control throughModem(ChatLink.Control frame, ChatLink.Message txSpec) {
        int tx = SoundModem.create(false), rx = SoundModem.create(true);
        assertTrue(tx >= 0 && rx >= 0);
        try {
            var tuning = txSpec.tuning();
            short[] wave = SoundModem.encodeProfile(tx,frame.bytes(),txSpec.profile(),tuning.level(),tuning.highBand());
            assertNotNull(wave);
            assertEquals(276480,wave.length);
            short[] stream = new short[wave.length+24000];
            System.arraycopy(wave,0,stream,713,wave.length);
            short[] chunk = new short[2048];
            for (int pos=0; pos<stream.length; pos+=chunk.length) {
                int count = Math.min(stream.length-pos,chunk.length);
                System.arraycopy(stream,pos,chunk,0,count);
                byte[] decoded = SoundModem.decode(rx,chunk,count);
                if (decoded != null && Arrays.equals(decoded,frame.bytes())) return ChatLink.parse(decoded);
            }
            throw new AssertionError("Control frame did not survive the modem");
        } finally { SoundModem.destroy(tx); SoundModem.destroy(rx); }
    }

    @Test public void probeAndEchoTraverseTheActualModemInBothDirections() {
        for (int i=0; i<3; i++) {
            var origin = new ChatLink(11,"One",new Random(12));
            var echo = new ChatLink(12,"Two",new Random(45));
            var profile = i == 0 ? QUIET : SoundProfile.ULTRA;
            var t = new SoundTuning(18,500,1,250,true,i == 2);
            for (var link : new ChatLink[]{origin,echo}) {
                link.configure(profile,ChatOptions.DEFAULT);
                link.opened(0);
                link.labVisible(true);
            }
            echo.probe.start(profile,t,0,0);
            origin.probe.start(profile,t,1,0);
            var request = (ChatLink.Control)origin.next(1500);
            var ping = throughModem(request,origin.probe.signal(request));
            origin.finished(request,true,7600);
            assertFalse(echo.heard(ping,7700));
            var reply = (ChatLink.Control)echo.next(10000);
            var pong = throughModem(reply,echo.probe.signal(reply));
            echo.finished(reply,true,16100);
            assertFalse(origin.heard(pong,16200));
            assertEquals(1,origin.probe.snapshot(17000).received());
            assertEquals(1,echo.probe.snapshot(17000).sent());
        }
    }

    @Test public void jsonContainsMeasurementsWithoutMessageDataOrDeviceIdentity() throws Exception {
        var link = new ChatLink(12,"PrivateName",new Random(51));
        link.configure(QUIET,ChatOptions.DEFAULT);
        link.sent(new ChatLink.Message(new Protocol.Payload(Protocol.Kind.TEXT,"","privateABC".getBytes()),QUIET,DEFAULT,link.newMessage()),100);
        link.diagnostics.result(ModemBench.run(QUIET,DEFAULT,
                new ModemBench.Scenario(ModemBench.Channel.NOISE,0,1,false),(i,n,p) -> {}));
        var json = SoundLabReport.json(QUIET,DEFAULT,link.options(),link.diagnostics,link,500);
        var obj = new JSONObject(json);
        assertEquals(1,obj.getJSONObject("session").getInt("sent"));
        assertEquals(12,obj.getJSONArray("digital").getJSONObject(0).getInt("snrDb"));
        assertFalse(obj.has("pair"));
        assertFalse(json.contains("PrivateName"));
        assertFalse(json.contains("privateABC"));
        assertFalse(json.contains(String.valueOf(link.self)));
    }

    @Test public void compareFromTheUiAndCancelNeverLeaveTheResponderEnabled() throws Exception {
        var link = new ChatLink(53,"Test",new Random(73));
        var ref = new AtomicReference<Dialog>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(a -> {
                Dialog d = open(a,link);
                ref.set(d);
                click(d,"Тесты");
                click(d,"Модем");
                click(d,"Сравнить три полосы");
                click(d,"Проверить модем");
                click(d,"Остановить тест");
                click(d,"Проверить модем");
            });
            long deadline = SystemClock.uptimeMillis()+60000;
            while (link.diagnostics.results().length < 3 && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(120);
            assertEquals(3,link.diagnostics.results().length);
            scenario.onActivity(a -> {
                var d = ref.get();
                click(d,"Отчёт");
                click(d,"Очистить показатели");
                assertEquals(3,link.diagnostics.results().length);
                click(d,"Очистить показатели");
                assertEquals(0,link.diagnostics.results().length);
                click(d,"Пара");
                long now = SystemClock.uptimeMillis();
                link.configure(QUIET,ChatOptions.load(a,QUIET));
                link.diagnostics.open(ChatOptions.Mic.VOICE,false,now);
                link.diagnostics.sample(new ChatSpectrum().measure(new short[1024],0,1024),false,now);
                click(d,"Включить ответчик");
                assertTrue(link.probe.active(now));
                click(d,"Эфир");
                assertFalse(link.probe.active(now));
                assertFalse(label(d.getWindow().getDecorView(), "Сохранить").isShown());
                click(d,"Закрыть");
            });
        }
    }
}
