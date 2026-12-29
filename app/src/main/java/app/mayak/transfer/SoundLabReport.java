package app.mayak.transfer;

import android.os.Build;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Explicit allow-list for a user-initiated clipboard export. No payloads or audio samples. */
final class SoundLabReport {
    static String json(SoundProfile profile, SoundTuning t, ChatOptions settings,
                       ChatDiagnostics history, ChatLink link, long now) throws JSONException {
        JSONObject root = new JSONObject().put("schema", "mayak.sound.v1")
                .put("androidApi", Build.VERSION.SDK_INT).put("sampleRateHz", SoundModem.SAMPLE_RATE);
        JSONObject config = new JSONObject().put("profile", profile.name()).put("highBand", t.highBand())
                .put("levelPercent", t.level()).put("copies", t.copies()).put("gapMs", t.gapMs())
                .put("shortText", t.shortText());
        root.put("saved", config);
        if (link != null) {
            config.put("turnaroundMs", t.turnaroundMs()).put("mic", settings.mic().name())
                    .put("guardMs", settings.guardMs()).put("carrierDbfs", settings.carrierDb())
                    .put("passive", settings.passive()).put("readReceipts", settings.seen())
                    .put("announce", profile != SoundProfile.QUIET && settings.announce())
                    .put("retries", settings.retries());
            if (profile == SoundProfile.QUIET) config.put("retryDelaySec", settings.retrySeconds());
            var s = history.snapshot(now);
            root.put("session", new JSONObject().put("sent", s.sent()).put("received", s.received())
                    .put("confirmed", s.confirmed()).put("retransmissions", s.repeated())
                    .put("duplicatePackets", s.duplicates()).put("checks",s.checks())
                    .put("playbackFailures", s.failed()).put("invalidControls",s.badControl())
                    .put("sampledFrames", s.frames()).put("carrierFrames", s.carriers())
                    .put("clippedFrames",s.clipping()).put("events",s.log()));
            JSONObject input = new JSONObject().put("live", s.listening()).put("source",s.source())
                    .put("measurement", s.measurement());
            if (s.listening()) {
                input.put("peakHz", s.peak() < 0 ? JSONObject.NULL : s.peak() * ChatSpectrum.HZ)
                        .put("peakDbfs", s.peak() < 0 ? JSONObject.NULL : s.db());
                JSONArray bands = new JSONArray();
                for (int i = 0; i < s.levels().length; i++) {
                    bands.put(new JSONObject().put("startHz", ChatDiagnostics.startHz(i))
                            .put("peakDbfs", s.levels()[i]));
                }
                input.put("bands", bands);
            }
            root.put("microphone", input);
            var pair = link.probe.snapshot(now);
            if (!pair.band().isEmpty()) root.put("pair",new JSONObject().put("band",pair.band())
                    .put("role",pair.total() == 0 ? "responder" : "origin").put("requested",pair.total())
                    .put("sent",pair.sent()).put("received",pair.received()).put("timeouts",pair.missed())
                    .put("state", pair.status())
                    .put("medianRttMs",pair.medianMs() < 0 ? JSONObject.NULL : pair.medianMs()));
        }
        JSONArray runs = new JSONArray();
        for (ModemBench.Result r : history.results()) {
            var c = r.scenario();
            JSONObject run = new JSONObject().put("profile", r.profile().name())
                    .put("highBand", r.highBand()).put("levelPercent",r.level())
                    .put("channel",c.channel().name()).put("compact",r.compact()).put("payloadBytes",r.bytes())
                    .put("exact",r.exact()).put("attempts",r.attempts()).put("samplesPerRun",r.samples())
                    .put("elapsedMs",r.elapsedMs());
            switch (c.channel()) {
                case GAP -> run.put("dropoutMs", c.parameter());
                case ECHO -> run.put("echoDelayMs", c.parameter()).put("echoGain",.55);
                case NOISE -> run.put("snrDb", c.parameter());
                case CLEAN -> { }
            }
            runs.put(run);
        }
        return root.put("digital",runs).toString(2);
    }

    private SoundLabReport() {}
}
