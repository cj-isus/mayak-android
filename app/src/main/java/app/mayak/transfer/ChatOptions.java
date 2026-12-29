package app.mayak.transfer;

import android.content.Context;
import android.content.SharedPreferences;

/** Conversation settings only. Plain one-way transmissions retain their existing contract. */
record ChatOptions(int retries, int retrySeconds, int carrierDb, int guardMs,
                   boolean seen, boolean announce, Mic mic, boolean passive) {
    ChatOptions(int retries, int retrySeconds, int carrierDb, int guardMs,
                boolean seen, boolean announce, Mic mic) {
        this(retries, retrySeconds, carrierDb, guardMs, seen, announce, mic, false);
    }
    enum Mic {
        AUTO("Авто"), RAW("Без обработки"), VOICE("Распознавание"), MIC("Стандартный");
        final String label;
        Mic(String label) { this.label = label; }

        static Mic read(String name) {
            for (Mic m : values()) if (m.name().equals(name)) return m;
            return AUTO;
        }
    }

    enum Range {
        RETRIES(0, 3, 1, 2), RETRY_DELAY(10, 22, 1, 10),
        CARRIER(-95, -65, 2, -83), GUARD(450, 2050, 100, 1150);
        final int min, max, step, initial;
        Range(int min, int max, int step, int initial) {
            this.min = min;
            this.max = max;
            this.step = step;
            this.initial = initial;
        }
        int checked(int value) {
            return value >= min && value <= max && (value - min) % step == 0 ? value : initial;
        }
    }

    static final ChatOptions DEFAULT = new ChatOptions(Range.RETRIES.initial, Range.RETRY_DELAY.initial,
            Range.CARRIER.initial, Range.GUARD.initial, true, true, Mic.AUTO);

    ChatOptions {
        retries = Range.RETRIES.checked(retries);
        retrySeconds = Range.RETRY_DELAY.checked(retrySeconds);
        carrierDb = Range.CARRIER.checked(carrierDb);
        guardMs = Range.GUARD.checked(guardMs);
        if (mic == null) mic = Mic.AUTO;
    }

    private static SharedPreferences prefs(Context context, SoundProfile profile) {
        return context.getSharedPreferences("chat.options." + profile.name(), Context.MODE_PRIVATE);
    }

    static ChatOptions load(Context context, SoundProfile profile) {
        var p = prefs(context, profile);
        return new ChatOptions(p.getInt("retries", DEFAULT.retries), p.getInt("retrySeconds", DEFAULT.retrySeconds),
                p.getInt("carrierDb", DEFAULT.carrierDb), p.getInt("guardMs", DEFAULT.guardMs),
                p.getBoolean("seen", DEFAULT.seen), p.getBoolean("announce", DEFAULT.announce),
                Mic.read(p.getString("mic", Mic.AUTO.name())), p.getBoolean("passive", false));
    }

    void save(Context context, SoundProfile profile) {
        prefs(context, profile).edit().putInt("retries", retries).putInt("retrySeconds", retrySeconds)
                .putInt("carrierDb", carrierDb).putInt("guardMs", guardMs)
                .putBoolean("seen", seen).putBoolean("announce", announce)
                .putString("mic", mic.name()).putBoolean("passive", passive).apply();
    }
}
