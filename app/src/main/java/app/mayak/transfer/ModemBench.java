package app.mayak.transfer;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CancellationException;

/** Reproducible, offline tests of the shipped JNI codec. No AudioTrack or AudioRecord. */
final class ModemBench {
    private static final int[] DROPOUTS = {8,40,120,400,640,800,960,1200};
    static int gapLevels() { return DROPOUTS.length; }
    static int gapMs(int severity) { return DROPOUTS[severity]; }
    enum Channel {
        CLEAN("Без помех"), NOISE("Шум"), ECHO("Эхо"), GAP("Пропуск");
        final String label;
        Channel(String label) { this.label = label; }
    }

    record Scenario(Channel channel, int severity, int runs, boolean full) {
        Scenario {
            if (channel == null || severity < 0 || severity >= (channel == Channel.GAP ? gapLevels() : 3)
                    || (runs != 1 && runs != 3 && runs != 5))
                throw new IllegalArgumentException("Invalid bench settings");
        }
        int parameter() {
            return switch (channel) {
                case CLEAN -> 0;
                case NOISE -> 12 - severity * 12;
                case ECHO -> switch (severity) { case 0 -> 8; case 1 -> 28; default -> 50; };
                case GAP -> gapMs(severity);
            };
        }
        String label() {
            return switch (channel) {
                case CLEAN -> channel.label;
                case NOISE -> channel.label + " · SNR " + parameter() + " дБ";
                default -> channel.label + " · " + parameter() + " мс";
            };
        }
    }

    record Result(int exact, int attempts, long samples, long elapsedMs, int bytes,
                  SoundProfile profile, int level, boolean highBand, boolean compact, Scenario scenario) {
        String band() {
            return switch (profile) {
                case ULTRA -> highBand ? "22,13" : "20,63";
                case QUIET -> "18,00";
                default -> profile.label;
            };
        }
        String report() {
            String condition = (profile.fixedBand() ? band() + " кГц" : profile.label)
                    + " · " + scenario.label() + " · " + level + " %";
            return String.format(Locale.forLanguageTag("ru"),
                    "%s\nСовпало %d из %d · %d Б\nСигнал %.2f с · расчёт %d мс",
                    condition, exact, attempts, bytes, samples / (double) SoundModem.SAMPLE_RATE, elapsedMs);
        }
    }

    interface Progress { void step(int run, int total, int percent); }
    private static void check() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    static Result run(SoundProfile profile, SoundTuning tuning, Scenario test, Progress progress) {
        long start = System.nanoTime();
        int exact = 0, bytes = 0;
        long samples = 0;
        for (int i = 0; i < test.runs; i++) {
            check();
            progress.step(i + 1, test.runs, 0);
            byte[] data = (test.full ? "Проверка " + i : "Тест " + i).getBytes(StandardCharsets.UTF_8);
            bytes = data.length;
            var payload = new Protocol.Payload(Protocol.Kind.TEXT, "", data);
            var packets = Protocol.soundFrames(payload, tuning.compactFor(profile), 0x6d000001a0110000L+i);
            if (packets.size() != 1) throw new IllegalStateException("Слишком длинный тестовый пакет");
            byte[] frame = packets.get(0);
            int tx = SoundModem.create(false);
            if (tx < 0) throw new IllegalStateException("Нет свободного передатчика");
            short[] wave;
            try {
                wave = SoundModem.encodeProfile(tx, frame, profile, tuning.level(), tuning.highBand());
                if (wave == null || wave.length != profile.packetSamples(frame))
                    throw new IllegalStateException("Не удалось собрать сигнал");
            } finally { SoundModem.destroy(tx); }
            samples = wave.length;
            check();
            if (decode(wave, Protocol.expandSoundPacket(frame), test, i, progress)) exact++;
        }
        return new Result(exact, test.runs, samples, (System.nanoTime() - start) / 1_000_000,
                bytes, profile, tuning.level(), tuning.highBand(),
                tuning.compactFor(profile) && bytes <= Protocol.SHORT_TEXT_LIMIT, test);
    }

    private static boolean decode(short[] wave, byte[] expected, Scenario test, int run, Progress progress) {
        int rx = SoundModem.create(true);
        if (rx < 0) throw new IllegalStateException("Нет свободного декодера");
        try {
            Random random = new Random(247L + run);
            int lead = 611 + (run * 337) % 1024;
            int total = lead + wave.length + SoundModem.SAMPLE_RATE / 2;
            int width = test.parameter() * SoundModem.SAMPLE_RATE / 1000;
            int gapAt = Math.min(wave.length / 3 + random.nextInt(wave.length / 3),
                    wave.length - Math.max(0, width));
            double sigma = test.channel == Channel.NOISE ? noiseLevel(wave, test.parameter()) : 0;
            short[] buffer = new short[2048];
            int last = 0;
            boolean found = false;
            for (int pos = 0; pos < total; pos += buffer.length) {
                check();
                int n = Math.min(buffer.length, total - pos);
                for (int i = 0; i < n; i++) {
                    int index = pos + i - lead;
                    double value = index >= 0 && index < wave.length ? wave[index] : 0;
                    switch (test.channel) {
                        case NOISE -> value += sigma * random.nextGaussian();
                        case ECHO -> {
                            if (index >= width && index - width < wave.length) value += .55 * wave[index - width];
                        }
                        case GAP -> { if (index >= gapAt && index < gapAt + width) value = 0; }
                        case CLEAN -> { }
                    }
                    buffer[i] = (short)Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(value)));
                }
                byte[] result = SoundModem.decode(rx, buffer, n);
                if (result != null) found |= Arrays.equals(expected, result);
                int percent = (pos+n) * 100 / total;
                if (percent >= last + 5 || percent == 100) {
                    progress.step(run + 1, test.runs, percent);
                    last = percent;
                }
            }
            return found;
        } finally { SoundModem.destroy(rx); }
    }

    static double noiseLevel(short[] samples, int snr) {
        double energy = 0;
        for (short sample : samples) energy += (double)sample * sample;
        return Math.sqrt(energy / samples.length) / Math.pow(10, snr / 20.);
    }

    private ModemBench() {}
}
