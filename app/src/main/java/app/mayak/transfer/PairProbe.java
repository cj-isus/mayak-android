package app.mayak.transfer;

import java.util.Arrays;
import java.util.Locale;
import java.util.Random;

/** Opt-in ping/echo over the compact physical modem. No transcript or file is created. */
final class PairProbe {
    static final int PING = 6, ECHO = 7;
    private static final long RESPONSE_WINDOW = 14_000, SESSION_WINDOW = 180_000;
    private static final int MAX_ECHOES = 8;
    private static final Locale RU = Locale.forLanguageTag("ru");

    enum Mode { IDLE, ORIGIN, RESPONDER }
    record State(Mode mode, int total, int sent, int received, int missed, long medianMs,
                 long secondsLeft, String status, String band) {
        boolean active() { return mode != Mode.IDLE; }
        String report() {
            if (band.isEmpty()) return status;
            String result = total == 0 ? "Ответчик · принято " + received + " · отправлено " + sent
                    : "Запросы " + sent + "/" + total + " · ответы " + received + " · тайм-ауты " + missed;
            if (medianMs >= 0) result += String.format(RU, "\nМедиана туда и обратно %.2f с", medianMs / 1000.);
            return status + " · " + band + "\n" + result;
        }
    }

    private final int self;
    private final Random random;
    private final long[] delays = new long[5];
    private final long[] answered = new long[MAX_ECHOES];
    private Mode mode = Mode.IDLE;
    private SoundProfile profile;
    private SoundTuning tuning;
    private String tag = "", status = "Тест пары ещё не запускался";
    private int total, sent, received, missed;
    private long until, due, started, timeout;
    private ChatLink.Control pending;

    PairProbe(int self, Random random) {
        this.self = self;
        this.random = random;
    }

    static boolean testFrame(int stage) { return stage == PING || stage == ECHO; }

    synchronized void start(SoundProfile profile, SoundTuning tuning, int rounds, long now) {
        if (!profile.fixedBand() || (rounds != 0 && rounds != 1 && rounds != 3 && rounds != 5))
            throw new IllegalArgumentException("Invalid pair configuration");
        this.profile = profile;
        this.tuning = tuning;
        tag = profile == SoundProfile.QUIET ? "Q" : tuning.highBand() ? "H" : "U";
        total = rounds;
        mode = rounds == 0 ? Mode.RESPONDER : Mode.ORIGIN;
        sent = received = missed = 0;
        pending = null;
        timeout = 0;
        until = now + SESSION_WINDOW;
        due = now + 450;
        status = rounds == 0 ? "Слушаю запросы" : "Жду свободный эфир";
    }

    synchronized void stop() { if (mode != Mode.IDLE) end("Остановлено"); }
    synchronized void clear() {
        if (mode == Mode.IDLE) {
            tag = "";
            total = sent = received = missed = 0;
            status = "Тест пары ещё не запускался";
        }
    }
    private void end(String result) {
        status = result;
        mode = Mode.IDLE;
        pending = null;
        timeout = 0;
    }

    private void advance(long now) {
        if (mode == Mode.IDLE) return;
        if (now >= until) { end("Время теста истекло"); return; }
        if (mode == Mode.ORIGIN && timeout > 0 && now >= timeout) {
            missed++;
            completeRound(now);
        }
    }

    private void completeRound(long now) {
        pending = null;
        timeout = 0;
        if (sent >= total) end(received == total ? "Все ответы получены" : "Тест завершён с потерями");
        else {
            due = now + 1900 + random.nextInt(600);
            status = "Пауза между запросами";
        }
    }

    synchronized boolean active(long now) { advance(now); return mode != Mode.IDLE; }

    synchronized ChatLink.Control next(long now) {
        advance(now);
        if (mode == Mode.IDLE || now < due || timeout != 0) return null;
        if (mode == Mode.ORIGIN && pending == null) {
            long reference = ((long) self << 32) | Integer.toUnsignedLong(random.nextInt());
            pending = new ChatLink.Control(PING, self, reference, tag);
        }
        if (pending != null) {
            started = now;
            status = pending.stage() == PING ? "Передаю запрос" : "Передаю ответ";
        }
        return pending;
    }

    synchronized boolean needed(ChatLink.Control control) {
        return pending != null && pending.equals(control) && timeout == 0;
    }

    synchronized ChatLink.Message signal(ChatLink.Control control) {
        if (!needed(control)) return null;
        return new ChatLink.Message(null, profile, tuning, 0).withCopies(1);
    }

    synchronized void finished(ChatLink.Control control, boolean success, long now) {
        if (!needed(control)) return;
        if (!success) { end("Передача прервана"); return; }
        sent++;
        if (mode == Mode.ORIGIN) {
            timeout = now + RESPONSE_WINDOW;
            status = "Жду ответ";
        } else {
            pending = null;
            status = "Слушаю запросы";
            if (sent >= MAX_ECHOES) end("Лимит ответов исчерпан");
        }
    }

    synchronized void hear(ChatLink.Control control, long now) {
        advance(now);
        if (mode == Mode.IDLE || control.sender() == self) return;
        if (!tag.equals(control.alias())) {
            if (mode == Mode.RESPONDER && pending == null) status = "Проверьте полосу второго телефона";
            return;
        }
        if (mode == Mode.RESPONDER && control.stage() == PING && pending == null
                && ChatLink.author(control.reference()) == control.sender() && received < MAX_ECHOES) {
            for (int i = 0; i < received; i++) if (answered[i] == control.reference()) return;
            answered[received++] = control.reference();
            pending = new ChatLink.Control(ECHO, self, control.reference(), tag);
            due = now + 1400 + random.nextInt(400);
            status = "Запрос принят";
        } else if (mode == Mode.ORIGIN && timeout != 0 && control.stage() == ECHO &&
                pending != null && control.reference() == pending.reference() && now >= started) {
            delays[received++] = now - started;
            completeRound(now);
        }
    }

    synchronized State snapshot(long now) {
        advance(now);
        long median = -1;
        if (total > 0 && received > 0) {
            long[] times = Arrays.copyOf(delays, received);
            Arrays.sort(times);
            median = (times[(received-1)/2] + times[received/2]) / 2;
        }
        String band = switch (tag) {
            case "H" -> "22,13 кГц";
            case "U" -> "20,63 кГц";
            case "Q" -> "18 кГц";
            default -> "";
        };
        return new State(mode, total, sent, received, missed, median,
                mode == Mode.IDLE ? 0 : (until - now + 999)/1000, status, band);
    }
}
