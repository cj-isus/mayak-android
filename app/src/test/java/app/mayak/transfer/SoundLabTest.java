package app.mayak.transfer;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import org.junit.Test;

public final class SoundLabTest {
    @Test public void composerForecastMatchesPlaybackForEveryPayloadSizeAndProfile() {
        for (var profile : SoundProfile.values()) {
            for (int copies : new int[]{1, 2, 3}) {
                var tuning = new SoundTuning(18, copies == 3 ? 700 : 500, copies, 250, true);
                for (int length = 1; length <= Protocol.MAX_SOUND; length++) {
                    var text = new Protocol.Payload(Protocol.Kind.TEXT, "", new byte[length]);
                    var forecast = ChatPlayback.draft(length, null, profile, tuning);
                    var frames = Protocol.soundFrames(text, tuning.compactFor(profile), 123456);
                    var timing = new ChatPlayback(frames, profile, tuning);
                    assertEquals(frames.size(), forecast.packets());
                    assertEquals(copies, forecast.copies());
                    assertEquals(timing.total, forecast.samples());
                    assertEquals(profile.fixedBand() && length <= 16, forecast.compact());
                    assertEquals(timing.total / 48000. + .25, forecast.seconds(), .00001);
                }
            }
        }
    }

    @Test public void forecastIncludesFilenamesAndAccountsForDisabledShortFrames() {
        var profile = SoundProfile.QUIET;
        var t = new SoundTuning(18, 500, 1, 250, true);
        assertEquals("6,0 с", ChatPlayback.draft(16, null, profile, t).duration());
        assertEquals("18,6 с", ChatPlayback.draft(17, null, profile, t).duration());
        var noShort = new SoundTuning(18, 500, 1, 250, false);
        assertFalse(ChatPlayback.draft(12, null, profile, noShort).compact());
        var file = new Protocol.Payload(Protocol.Kind.FILE, "документ с длинным именем.txt", new byte[10]);
        var plan = ChatPlayback.draft(10, file, profile, t);
        assertFalse(plan.compact());
        assertEquals(2,plan.packets());
        assertThrows(IllegalArgumentException.class, () -> ChatPlayback.draft(0,null,profile,t));
        assertThrows(IllegalArgumentException.class, () -> ChatPlayback.draft(257,null,profile,t));
    }

    private final ChatLink first = new ChatLink(11,"One",new Random(73));
    private final ChatLink second = new ChatLink(22,"Two",new Random(91));
    private final SoundTuning quiet = new SoundTuning(18,500,1,250,true);
    private final long id = first.newMessage();

    private static ChatOptions config(int retries, int seconds, boolean seen, boolean announce) {
        return new ChatOptions(retries, seconds, -83, 1150, seen, announce, ChatOptions.Mic.AUTO);
    }

    private ChatLink.Message shortMsg() {
        var data = "тест".getBytes(StandardCharsets.UTF_8);
        return new ChatLink.Message(new Protocol.Payload(Protocol.Kind.TEXT, "", data), SoundProfile.QUIET, quiet, id);
    }

    @Test public void invalidSettingsFallBackToExistingValues() {
        assertEquals(ChatOptions.DEFAULT, new ChatOptions(-1, 0, -64, 800, true, true, null));
        assertEquals(ChatOptions.DEFAULT, new ChatOptions(4, 23, -84, 2100, true, true, ChatOptions.Mic.AUTO));
        assertEquals(ChatOptions.Mic.AUTO, ChatOptions.Mic.read("unsupported"));
        for (ChatOptions.Mic input : ChatOptions.Mic.values()) assertEquals(input, ChatOptions.Mic.read(input.name()));
    }

    @Test public void readPrivacyIncludesPreviouslyQueuedReceiptsAndChecks() {
        second.opened(0);
        second.receipt(id, ChatLink.SEEN, 500);
        var visible = (ChatLink.Control)second.next(3000);
        assertEquals(ChatLink.SEEN, visible.stage());
        second.configure(SoundProfile.QUIET, config(2, 10, false, false));
        assertFalse(second.stillNeeded(visible));
        var hidden = (ChatLink.Control)second.next(3500);
        assertEquals(ChatLink.DELIVERED, hidden.stage());
        second.finished(hidden, true, 9600);
        second.reply(id, ChatLink.SEEN, 15000);
        assertEquals(ChatLink.DELIVERED, ((ChatLink.Control)second.next(18000)).stage());
        second.receipt(first.newMessage(), ChatLink.SEEN, 18500);
        assertEquals(ChatLink.DELIVERED, ((ChatLink.Control)second.next(21000)).stage());
    }

    @Test public void noRetriesPreservesManualDeliveryAndAllowsInboundConfirmation() {
        first.configure(SoundProfile.QUIET, config(0, 10, true, false));
        first.opened(0);
        first.sent(shortMsg(), 500);
        assertNull(first.next(14000));
        assertNull(first.next(60000));
        first.heard(new ChatLink.Control(ChatLink.DELIVERED, second.self, id, ""), 60500);
        first.heard(new ChatLink.Control(ChatLink.SEEN, second.self, id, ""), 62000);
        assertEquals(1, first.diagnostics.snapshot(62500).confirmed());
    }

    @Test public void quietDelayAndLimitTakeEffectImmediately() {
        first.configure(SoundProfile.QUIET, config(1, 21, true, false));
        first.opened(0);
        first.sent(shortMsg(), 1000);
        assertNull(first.next(21999));
        var repeat = (ChatLink.Retry) first.next(26000);
        assertEquals(1, repeat.attempt());
        first.finished(repeat, true, 33000);
        var probe = (ChatLink.Control) first.next(55000);
        first.finished(probe, true, 61000);
        first.heard(new ChatLink.Control(ChatLink.MISSING, second.self, id, ""), 69000);
        assertFalse(first.next(76000) instanceof ChatLink.Retry);
        first.configure(SoundProfile.QUIET, config(0, 21, true, false));
        assertFalse(first.stillNeeded(probe));
        assertFalse(first.stillNeeded(repeat));
    }

    @Test public void announcementOptOutIsIndependentFromReceipts() {
        second.configure(SoundProfile.ULTRA, config(2,10,true,false));
        second.opened(0);
        assertNull(second.next(50000));
        second.receipt(id, ChatLink.SEEN, 51000);
        assertEquals(ChatLink.SEEN, ((ChatLink.Control)second.next(55000)).stage());
    }

    @Test public void passiveModeSilencesAllServiceTrafficAndDoesNotReplayItWhenDisabled() {
        second.opened(0);
        second.receipt(id, ChatLink.SEEN, 1000);
        var old = second.next(3900);
        second.configure(SoundProfile.ULTRA, new ChatOptions(3,10,-83,1150,true,true,ChatOptions.Mic.AUTO,true));
        assertFalse(second.stillNeeded(old));
        second.receipt(id, ChatLink.SEEN, 5000);
        second.reply(id, ChatLink.DELIVERED, 5000);
        assertNull(second.next(50000));
        second.configure(SoundProfile.ULTRA, config(2,10,true,false));
        assertNull(second.next(51000));
    }

    @Test public void labPausesChatBeaconsButStillAllowsExplicitPairTest() {
        first.opened(0);
        var beacon = first.next(18000);
        first.labVisible(true);
        assertFalse(first.stillNeeded(beacon));
        assertNull(first.next(20000));
        first.probe.start(SoundProfile.ULTRA,quiet,1,21000);
        var signal = first.next(22500);
        assertTrue(first.stillNeeded(signal));
        first.labVisible(false);
        assertFalse(first.stillNeeded(signal));
        assertTrue(first.stillNeeded(beacon));
    }

    @Test public void lowerFrequencyAndAudibleRetriesCannotLeakIntoOtherProfiles() {
        first.profile(SoundProfile.FAST);
        first.opened(0);
        var message = new ChatLink.Message(shortMsg().payload(), SoundProfile.FAST, SoundTuning.DEFAULT, id);
        first.sent(message, 1000);
        first.profile(SoundProfile.QUIET);
        first.sent(message, 2000);
        assertNull(first.next(30000));
    }

    @Test public void selectedCarrierLevelOnlyChangesBusyDetection() {
        var fft = new ChatSpectrum();
        short[] pcm = new short[1024];
        for (int i=0; i<pcm.length; i++) pcm[i] = (short)Math.round(8*Math.sin(i*Math.PI*2*390/1024));
        var sensitive = fft.measure(pcm,0,pcm.length,-95);
        var strict = fft.measure(pcm,0,pcm.length,-65);
        assertEquals(390, sensitive.carrierBin());
        assertFalse(strict.busy());
        assertArrayEquals(sensitive.db(),strict.db(),0);
        first.configure(SoundProfile.QUIET,new ChatOptions(2,10,-95,1650,true,false,ChatOptions.Mic.MIC));
        first.carrier(390, 100);
        assertTrue(first.receiving(1749));
        assertFalse(first.receiving(1750));
    }

    private void begin(int rounds) {
        first.configure(SoundProfile.QUIET, ChatOptions.DEFAULT);
        second.configure(SoundProfile.QUIET, ChatOptions.DEFAULT);
        first.opened(0);
        second.opened(0);
        second.probe.start(SoundProfile.QUIET, quiet, 0, 0);
        first.probe.start(SoundProfile.QUIET, quiet, rounds, 0);
    }

    private ChatLink.Control request(long start) {
        var ping = (ChatLink.Control)first.next(start);
        assertEquals(PairProbe.PING, ping.stage());
        assertEquals(ping, ChatLink.parse(ping.bytes()));
        assertEquals(1,first.probe.signal(ping).tuning().copies());
        assertEquals(SoundProfile.QUIET,first.probe.signal(ping).profile());
        first.finished(ping, true, start+6000);
        return ping;
    }

    private void exchange(long start, long delay) {
        var ping = request(start);
        assertFalse(second.heard(ChatLink.parse(ping.bytes()),start+6100));
        assertNull(second.next(start+7100));
        var echo = (ChatLink.Control)second.next(start+8000);
        assertEquals(PairProbe.ECHO, echo.stage());
        assertEquals(ping.reference(),echo.reference());
        second.finished(echo,true,start+14000);
        assertFalse(first.heard(ChatLink.parse(echo.bytes()),start+delay));
        first.heard(echo,start+delay+1);
        second.heard(ping,start+delay+100);
        assertNull(second.next(start+delay+3000));
    }

    @Test public void probeMeasuresOnlyMatchedResponsesAndMedianWithoutChatActivity() {
        begin(3);
        exchange(2000,14800);
        exchange(22000,15100);
        exchange(42000,14400);
        var stats = first.probe.snapshot(60000);
        assertFalse(stats.active());
        assertEquals(3,stats.sent());
        assertEquals(3,stats.received());
        assertEquals(14800,stats.medianMs());
        assertEquals(0,stats.missed());
        assertEquals(3,second.probe.snapshot(60000).sent());
        assertEquals(0,first.diagnostics.snapshot(60000).sent());
        assertEquals(0,second.diagnostics.snapshot(60000).received());
    }

    @Test public void mismatchedNonceBandAndExpiredResponsesNeverCount() {
        begin(1);
        var ping = request(2000);
        first.heard(new ChatLink.Control(PairProbe.ECHO,second.self,ping.reference(),"U"),13000);
        first.heard(new ChatLink.Control(PairProbe.ECHO,second.self,id,"Q"),14000);
        first.heard(new ChatLink.Control(PairProbe.ECHO,second.self,ping.reference(),"Q"),23000);
        var result = first.probe.snapshot(24000);
        assertEquals(0,result.received());
        assertEquals(1,result.missed());
        assertEquals(-1,result.medianMs());
        assertFalse(result.active());
    }

    @Test public void testProtocolRequiresValidTagSenderAndChecksum() {
        var ping = new ChatLink.Control(PairProbe.PING, first.self, id, "Q");
        byte[] raw = ping.bytes();
        assertNull(new Protocol.SoundInbox().accept(raw,0));
        assertEquals(ping,ChatLink.parse(raw));
        raw[6] ^= 1;
        assertNull(ChatLink.parse(raw));
        assertNull(ChatLink.parse(new ChatLink.Control(PairProbe.PING,second.self,id,"U").bytes()));
        assertNull(ChatLink.parse(new ChatLink.Control(PairProbe.ECHO,first.self,id,"Q").bytes()));
        assertNull(ChatLink.parse(new ChatLink.Control(PairProbe.ECHO,second.self,id,"unknown").bytes()));
        assertThrows(IllegalArgumentException.class, () -> first.probe.start(SoundProfile.FAST,quiet,1,0));
        assertThrows(IllegalArgumentException.class, () -> first.probe.start(SoundProfile.QUIET,quiet,50,0));
    }

    @Test public void legacyIdleModeNeverEchoesAndStoppingWithdrawsInFlightProbe() {
        second.profile(SoundProfile.QUIET);
        second.opened(0);
        second.heard(new ChatLink.Control(PairProbe.PING, first.self, id, "Q"),2000);
        assertNull(second.next(6000));
        begin(3);
        var ping = (ChatLink.Control)first.next(2000);
        assertTrue(first.stillNeeded(ping));
        first.probe.stop();
        assertFalse(first.stillNeeded(ping));
        assertNull(first.probe.signal(ping));
        assertFalse(second.probe.active(180000));
        assertNull(second.next(190000));
    }

    @Test public void failureIsNotAReplyAndCarrierDelaysTest() {
        begin(1);
        first.carrier(2100);
        assertNull(first.next(3000));
        var action = first.next(3600);
        assertNotNull(action);
        first.finished(action,false,4000);
        assertFalse(first.probe.active(4100));
        assertEquals(0,first.probe.snapshot(5000).sent());
        assertEquals(0,first.probe.snapshot(5000).received());
    }

    private static ChatSpectrum.Frame peak(int bin,int value) {
        float[] db = new float[513];
        Arrays.fill(db,-110);
        db[bin] = value;
        return new ChatSpectrum.Frame(db,bin,bin,bin);
    }

    @Test public void measuresFiveSecondsOfRealFramesAndRejectsIsolatedOutliers() {
        ChatDiagnostics d = first.diagnostics;
        d.open(ChatOptions.Mic.VOICE,true,0);
        d.sample(peak(389,-62),true,1);
        d.startMeasurement(1);
        for (int i = 1; i<=50; i++) d.sample(peak(389,i==12 ? -2 : -62),false,1+i*100);
        var s = d.snapshot(5100);
        assertTrue(s.listening());
        assertEquals(-62,s.levels()[0]);
        assertEquals(-110,s.levels()[1]);
        assertTrue(s.measurement().contains("-62"));
        assertTrue(s.measurement().contains("50 кадров"));
        assertEquals(0,s.measurementMs());
        assertEquals(1,s.clipping());
        assertFalse(d.snapshot(6000).listening());
        d.close();
        assertFalse(d.snapshot(6100).listening());
    }

    @Test public void stoppingMicOrStaleFramesCannotCreateAResult() {
        var d = first.diagnostics;
        d.startMeasurement(0);
        assertEquals(0,d.snapshot(300).measurementMs());
        d.open(ChatOptions.Mic.RAW,false,500);
        d.sample(peak(380,-90),false,600);
        d.startMeasurement(700);
        d.close();
        assertEquals(0,d.snapshot(900).measurementMs());
        d.open(ChatOptions.Mic.MIC,false,1600);
        d.sample(peak(450,-90),false,1600);
        d.startMeasurement(1600);
        d.sample(peak(450,-30),true,3200);
        assertEquals(0,d.snapshot(3200).measurementMs());
        assertFalse(d.snapshot(3300).measurement().contains("кГц"));
    }

    @Test public void boundedEventsAndCountersAreClearedWithoutChatMutation() {
        first.profile(SoundProfile.QUIET);
        first.sent(shortMsg(),100);
        for (int i=0; i<60; i++) first.diagnostics.rx(200+i,16);
        var s = first.diagnostics.snapshot(300);
        assertEquals(32,s.log().split("\n").length);
        assertFalse(s.log().contains("тест"));
        first.diagnostics.reset();
        assertTrue(first.diagnostics.snapshot(300).log().isEmpty());
        assertEquals(0,first.diagnostics.snapshot(300).received());
        assertNotNull(first.next(15000));
    }

    @Test public void noiseAndPayloadSelectionAreReproducible() {
        assertEquals(4.,ModemBench.noiseLevel(new short[]{4,-4,4,-4},0),1e-8);
        assertEquals(120,new ModemBench.Scenario(ModemBench.Channel.GAP,2,1,false).parameter());
        assertEquals(-12,new ModemBench.Scenario(ModemBench.Channel.NOISE,2,3,true).parameter());
        for (String value : new String[]{"Тест 0","Проверка 0"}) {
            var data = new Protocol.Payload(Protocol.Kind.TEXT,"",value.getBytes(StandardCharsets.UTF_8));
            var packets = Protocol.soundFrames(data,true,id);
            assertEquals(1,packets.size());
            assertEquals(data.bytes.length<=16,Protocol.isShortSoundPacket(packets.get(0)));
        }
    }
}
