package app.mayak.transfer;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Locale;

/** In-memory counters and aggregate levels only. Never holds PCM, messages or station IDs. */
final class ChatDiagnostics {
    private static final int[] BINS = {384, 440, 472};
    static double startHz(int band) { return BINS[band] * ChatSpectrum.HZ; }
    static final String[] LABELS = {"18,00", "20,63", "22,13"};
    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final int LIMIT = 32, WINDOW = 5_000;
    private final ArrayDeque<String> events = new ArrayDeque<>();
    private final ArrayDeque<ModemBench.Result> bench = new ArrayDeque<>();
    private final int[][] samples = new int[BINS.length][100];
    private final int[] levels = {-120, -120, -120};
    private int messagesOut, messagesIn, duplicates, repeats, receipts, failed, checks, badControl;
    private int peak = -1, db, clipping, frames, carrierFrames, count;
    private long started = -1, lastFrame = -1, measuring = -1;
    private String source = "Микрофон не активен", measurement = "Замер ещё не проводился";
    private boolean listening;

    record Snapshot(boolean listening, String source, int[] levels, int peak, int db, int clipping,
                    int frames, int carriers, int sent, int received, int confirmed, int repeated,
                    int duplicates, int failed, int checks, int badControl, String log,
                    int measurementMs, String measurement) {
        String peakLabel() {
            if (!listening || peak < 0) return "—";
            return String.format(RU, "%.2f кГц · %d дБFS", peak * ChatSpectrum.HZ / 1000., db);
        }
        String counts() {
            return "Отправлено " + sent + "  ·  принято " + received + "\nПодтверждено " + confirmed
                    + "  ·  досылок " + repeated + "\nДубликатов " + duplicates + "  ·  сверок " + checks
                    + "\nОшибок вывода " + failed + "\nОшибок служебных кадров " + badControl
                    + "\nКадров с несущей " + carriers + " / " + frames + "\nПерегрузок входа " + clipping;
        }
    }

    synchronized void result(ModemBench.Result result) {
        if (bench.size() == 16) bench.removeLast();
        bench.addFirst(result);
    }

    synchronized ModemBench.Result[] results() { return bench.toArray(new ModemBench.Result[0]); }

    private void event(long now, String title) {
        if (started < 0) started = now;
        if (events.size() == LIMIT) events.removeFirst();
        long s = Math.max(0, now - started) / 1000;
        events.addFirst(String.format(Locale.ROOT, "%02d:%02d  %s", s / 60, s % 60, title));
    }

    synchronized void open(ChatOptions.Mic actual, boolean fallback, long now) {
        source = actual.label + (fallback ? " · резерв" : "") + " · 48 кГц";
        listening = true;
        lastFrame = -1;
        event(now, "Приём · " + source);
    }

    synchronized void close() {
        listening = false;
        if (measuring >= 0) cancelMeasurement("Микрофон прервал замер. Повторите в паузе.");
    }

    synchronized void tx(long now, SoundProfile profile, int bytes) {
        messagesOut++;
        event(now, "Отправлено · " + profile.label + " · " + bytes + " Б");
    }

    synchronized void rx(long now, int bytes) {
        messagesIn++;
        event(now, "Принято · " + bytes + " Б");
    }

    synchronized void duplicate(long now) { duplicates++; event(now, "Повторный пакет"); }
    synchronized void invalid(long now) { badControl++; event(now, "Служебный кадр отклонён"); }
    synchronized void error(long now) { failed++; event(now, "Ошибка воспроизведения"); }
    synchronized void confirmed(long now) { receipts++; event(now, "Доставка подтверждена"); }
    synchronized void service(ChatLink.Action action, boolean sent, long now) {
        if (!sent) { event(now, "Служебная передача прервана"); return; }
        if (action instanceof ChatLink.Retry) { repeats++; event(now, "Досылка"); return; }
        int stage = ((ChatLink.Control)action).stage();
        if (stage == ChatLink.CHECK) checks++;
        event(now, switch (stage) {
            case PairProbe.PING -> "Тест · запрос";
            case PairProbe.ECHO -> "Тест · ответ";
            case ChatLink.HELLO -> "Присутствие";
            case ChatLink.CHECK -> "Сверка доставки";
            case ChatLink.MISSING -> "Ответ о пропуске";
            default -> "Подтверждение отправлено";
        });
    }

    synchronized void sample(ChatSpectrum.Frame frame, boolean clipped, long now) {
        if (!listening) return;
        if (measuring >= 0 && lastFrame >= 0 && now - lastFrame > 500)
            cancelMeasurement("Пропуск данных. Повторите замер.");
        lastFrame = now;
        frames++;
        if (clipped) clipping++;
        if (frame.busy()) carrierFrames++;
        peak = frame.widePeak();
        db = peak < 0 ? -120 : Math.round(frame.db()[peak]);
        for (int i = 0; i < BINS.length; i++) {
            float max = -120;
            for (int bin = BINS[i]; bin < BINS[i] + 16; bin++) max = Math.max(max, frame.db()[bin]);
            levels[i] = Math.round(max);
            if (measuring >= 0 && count < samples[i].length) samples[i][count] = levels[i];
        }
        if (measuring < 0) return;
        if (count < samples[0].length) count++;
        if (now - measuring < WINDOW) return;
        if (count < 20) { cancelMeasurement("Слишком мало кадров для замера."); return; }
        int best = 0, min = Integer.MAX_VALUE;
        StringBuilder text = new StringBuilder("Фон · 5 с · ").append(count).append(" кадров");
        int ties = 0;
        for (int i = 0; i < BINS.length; i++) {
            Arrays.sort(samples[i], 0, count);
            int level = samples[i][(int)Math.ceil(count * .9) - 1];
            if (level < min) { min = level; best = i; ties = 1; }
            else if (level == min) ties++;
            text.append("\n").append(LABELS[i]).append(" кГц · ").append(level).append(" дБFS");
        }
        text.append(min <= -119 ? "\nНижний предел измерения. Проверьте микрофон."
                : ties > 1 ? "\nОднозначного минимума нет." : "\nСамый низкий фон · " + LABELS[best] + " кГц");
        measurement = text.toString();
        measuring = -1;
        event(now, "Замер фона завершён");
    }

    synchronized void startMeasurement(long now) {
        if (!listening || lastFrame < 0 || now - lastFrame > 750) {
            cancelMeasurement("Нет данных микрофона. Дождитесь приёма.");
            return;
        }
        count = 0;
        measuring = now;
        measurement = "Идёт замер фона";
    }

    synchronized void cancelMeasurement(String reason) {
        measuring = -1;
        measurement = reason;
    }

    synchronized void reset() {
        events.clear();
        bench.clear();
        messagesOut = messagesIn = duplicates = repeats = receipts = failed = checks = badControl = 0;
        frames = carrierFrames = clipping = 0;
        started = -1;
        cancelMeasurement("Замер ещё не проводился");
    }

    synchronized Snapshot snapshot(long now) {
        boolean live = listening && lastFrame >= 0 && now - lastFrame <= 750;
        if (!live && measuring >= 0) cancelMeasurement("Замер прерван. Проверьте микрофон.");
        return new Snapshot(live, live ? source : "Нет данных микрофона", levels.clone(), peak, db,
                clipping, frames, carrierFrames, messagesOut, messagesIn, receipts, repeats,
                duplicates, failed, checks, badControl, String.join("\n", events),
                measuring < 0 ? 0 : (int)Math.max(1, WINDOW - (now - measuring)), measurement);
    }
}
