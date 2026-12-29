package app.mayak.transfer;

import java.util.List;
import java.util.Locale;

/** Maps the AudioTrack playback head to the message's packet, copy and silent gap. */
final class ChatPlayback {
    private static final Locale RU = Locale.forLanguageTag("ru");

    /** Same frame lengths and inter-copy silence as the playback head, plus the selected guard.
     * Does not include microphone startup, channel contention or confirmation from another phone. */
    record Estimate(long samples, int guardMs, int packets, int copies, boolean compact) {
        double seconds() { return samples / (double) SoundModem.SAMPLE_RATE + guardMs / 1000.; }
        String duration() { return String.format(RU, "%.1f с", seconds()); }
    }

    static Estimate estimate(List<byte[]> frames, SoundProfile profile, SoundTuning tuning, boolean chat) {
        var playback = new ChatPlayback(frames, profile, tuning);
        return new Estimate(playback.total, chat ? tuning.turnaroundMs() : tuning.gapMs(),
                frames.size(), tuning.copies(), Protocol.isShortSoundPacket(frames.get(0)));
    }

    static Estimate draft(int bytes, Protocol.Payload file, SoundProfile profile, SoundTuning tuning) {
        if (bytes < 1 || bytes > Protocol.MAX_SOUND) throw new IllegalArgumentException("Invalid audio size");
        // Only the size is needed for text. Leave the user's draft and the session ID generator untouched.
        var sample = file != null ? file : new Protocol.Payload(Protocol.Kind.TEXT, "", new byte[bytes]);
        return estimate(Protocol.soundFrames(sample, tuning.compactFor(profile), 0L), profile, tuning, true);
    }

    record Position(int packet, int packets, int copy, int copies, boolean gap, long played, long total) {
        int percent() { return (int)(100 * played / total); }
        int secondsLeft() { return (int)((total - played + SoundModem.SAMPLE_RATE - 1) / SoundModem.SAMPLE_RATE); }
    }
    final long total;
    private final int[] lengths;
    private final int copies, gap;
    ChatPlayback(List<byte[]> frames, SoundProfile profile, SoundTuning tuning) {
        copies=tuning.copies(); gap=tuning.gapSamples(); lengths=new int[frames.size()];
        long size=(long)(frames.size()*copies-1)*gap;
        for(int i=0;i<lengths.length;i++) { lengths[i]=profile.packetSamples(frames.get(i)); size+=(long)copies*lengths[i]; }
        total=size;
    }
    Position at(long head) {
        long played=Math.max(0,Math.min(head,total)), offset=played;
        for(int i=0;i<lengths.length;i++) for(int c=1;c<=copies;c++) {
            if(i!=0 || c!=1) {
                if(offset<gap) return new Position(i+1,lengths.length,c,copies,true,played,total);
                offset-=gap;
            }
            if(offset<lengths[i]) return new Position(i+1,lengths.length,c,copies,false,played,total);
            offset-=lengths[i];
        }
        return new Position(lengths.length,lengths.length,copies,copies,false,played,total);
    }
}
