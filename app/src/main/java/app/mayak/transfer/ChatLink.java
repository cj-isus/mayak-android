package app.mayak.transfer;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.zip.CRC32;

/** Small, versioned control frames share the compact ultrasound modem with user messages. */
final class ChatLink {
    static final int HELLO = 1, DELIVERED = 2, SEEN = 3, CHECK = 4, MISSING = 5;
    private static final int MAGIC = 0x4d594331;
    private static final int PREFIX = 0x6d000000;
    static final long EXPIRY = 180_000;
    private static final long RECOVERY_WINDOW = 240_000;
    static final long DEDUPLICATION_WINDOW = RECOVERY_WINDOW + 60_000;
    private static final int MAX_PENDING = 24;
    private static final int MAX_CHECKS = 2;
    private static final long UNDECODED_CARRIER_LIMIT = 22_000;
    private static final long RECEIPT_SLOT = 10_000;
    final int self;
    final PairProbe probe;
    final ChatDiagnostics diagnostics = new ChatDiagnostics();
    private volatile ChatOptions options = ChatOptions.DEFAULT;
    private final String alias;
    private final Random random;
    private final LinkedHashMap<Long, Pending> receipts = new LinkedHashMap<>();
    private final LinkedHashMap<Long, Outgoing> outgoing = new LinkedHashMap<>();
    private long nextHello, quietUntil, lastAnnouncement, lastHeard;
    private long carrierUntil;
    private boolean quietChat, labVisible;
    private SoundProfile selected;
    private Control lastFrame;
    private int previousCarrier = -1;
    private long carrierChangedAt;
    private long busySince = -1, lastCarrierSample;

    ChatOptions options() { return options; }

    synchronized void labVisible(boolean visible) {
        labVisible = visible;
        if (!visible) probe.stop();
    }

    synchronized void configure(SoundProfile profile, ChatOptions settings) {
        profile(profile);
        if (settings.retries() == 0 || options.retries() == 0 || settings.passive() || options.passive())
            outgoing.clear();
        if (settings.passive()) receipts.clear();
        options = settings;
        if (!settings.seen()) {
            receipts.replaceAll((id, p) -> p.stage == SEEN
                    ? new Pending(DELIVERED, p.attempts, p.limit, p.due, p.expires) : p);
        }
    }

    private int allowedStage(int stage) {
        return stage == SEEN && !options.seen() ? DELIVERED : stage;
    }

    synchronized void profile(SoundProfile profile) {
        // Never replay audible or lower-band messages after changing the selected profile.
        if (selected != null && selected != profile) outgoing.clear();
        selected = profile;
        quietChat = profile == SoundProfile.QUIET;
    }

    synchronized SoundProfile controlProfile() {
        return quietChat ? SoundProfile.QUIET : SoundProfile.ULTRA;
    }

    synchronized boolean receiving(long now) {
        return now < carrierUntil;
    }
    private record Pending(int stage, int attempts, int limit, long due, long expires) {}
    private record Outgoing(Message message, int checks, int retries, boolean missing, long due, long expires) {}
    record Message(Protocol.Payload payload, SoundProfile profile, SoundTuning tuning, long id) {
        Message withCopies(int copies) {
            var copy = new SoundTuning(tuning.level(), tuning.gapMs(), copies, tuning.turnaroundMs(),
                    tuning.shortText(), tuning.highBand());
            return new Message(payload, profile, copy, id);
        }

        boolean compactText() {
            return tuning.compactFor(profile) && payload != null && payload.kind == Protocol.Kind.TEXT
                    && payload.bytes.length <= Protocol.SHORT_TEXT_LIMIT;
        }

        Message forRetry() {
            return withCopies(compactText() ? Math.min(2, tuning.copies()) : 1);
        }
    }
    sealed interface Action permits Control, Retry {}
    record Retry(Message message, int attempt) implements Action {}
    record Control(int stage, int sender, long reference, String alias) implements Action {
        byte[] bytes() {
            ByteBuffer b = ByteBuffer.allocate(Protocol.SHORT_PACKET);
            b.putInt(MAGIC).putInt(sender).put((byte)stage).putLong(reference);
            byte[] label = alias.getBytes(StandardCharsets.US_ASCII);
            b.put(label, 0, Math.min(label.length, 12));
            CRC32 crc = new CRC32();
            crc.update(b.array(), 0, 29);
            b.putInt(29, (int)crc.getValue());
            return b.array();
        }
    }
    ChatLink(int self, String name, Random random) {
        this.self = PREFIX | (self & 0xffffff);
        probe = new PairProbe(this.self, random);
        String clean = name.replaceAll("[^A-Za-z0-9 _-]", "").trim();
        this.alias = clean.substring(0, Math.min(clean.length(), 12));
        this.random = random;
    }
    static boolean member(int id) { return (id & 0xff000000) == PREFIX; }
    static int author(long message) { return (int)(message >>> 32); }
    static boolean confirms(int stage) { return stage == DELIVERED || stage == SEEN; }
    static String label(int id, String name) {
        return (name == null || name.isEmpty() ? "Маяк" : name) + " · " + String.format(Locale.ROOT,"%04X",id & 0xffff);
    }
    synchronized long newMessage() { return ((long) self << 32) | Integer.toUnsignedLong(random.nextInt()); }
    static boolean isControl(byte[] b) {
        return b != null && b.length == Protocol.SHORT_PACKET && ByteBuffer.wrap(b).getInt() == MAGIC;
    }
    static Control parse(byte[] bytes) {
        if (!isControl(bytes)) return null;
        ByteBuffer b = ByteBuffer.wrap(bytes);
        CRC32 crc = new CRC32(); crc.update(bytes,0,29);
        if ((int)crc.getValue() != b.getInt(29)) return null;
        int sender = b.getInt(4), stage = bytes[8] & 255;
        long ref = b.getLong(9);
        if (!member(sender) || stage < HELLO || stage > PairProbe.ECHO) return null;
        if (stage == HELLO ? ref != 0 : !member(author(ref))) return null;
        boolean request = stage == CHECK || stage == PairProbe.PING;
        if (stage != HELLO && (author(ref) == sender) != request) return null;
        int end = 17;
        while (end < 29 && bytes[end] != 0) {
            int c = bytes[end++] & 255;
            if (c < 32 || c > 126) return null;
        }
        String label = new String(bytes,17,end-17,StandardCharsets.US_ASCII);
        if (PairProbe.testFrame(stage) && !(label.equals("Q") || label.equals("U") || label.equals("H"))) return null;
        return new Control(stage, sender, ref, label);
    }
    synchronized void opened(long now) {
        carrierUntil = 0;
        nextHello = now + 5000 + random.nextInt(11000);
        quietUntil = now + 1200;
        lastFrame = null;
        previousCarrier = -1;
        busySince = -1;
    }
    synchronized boolean heard(Control frame, long now) {
        if (frame == null || frame.sender == self) return false;
        if (PairProbe.testFrame(frame.stage)) {
            probe.hear(frame, now);
            return false; // Lab traffic never changes the transcript or peer identity.
        }
        // Overlapping decoder windows may report the same physical packet more than once.
        if (frame.equals(lastFrame) && now - lastHeard < 1500) return false;
        lastFrame = frame;
        lastHeard = now;
        if (author(frame.reference) == self) {
            if (confirms(frame.stage)) {
                if (outgoing.remove(frame.reference) != null) diagnostics.confirmed(now);
            } else if (frame.stage == MISSING) {
                Outgoing item = outgoing.get(frame.reference);
                if (item != null && item.checks > 0 && !item.missing && now < item.expires) {
                    outgoing.put(frame.reference, new Outgoing(item.message, item.checks, item.retries,
                            true, now + 1700 + random.nextInt(1800), item.expires));
                }
            }
        }
        if (lastAnnouncement == 0 || now - lastAnnouncement >= 30000) {
            nextHello = Math.min(nextHello, now + 1400 + random.nextInt(1600));
        }
        return true;
    }
    synchronized void carrier(long now) {
        busySince = now;
        defer(now);
    }

    private void defer(long now) {
        carrierUntil = now + options.guardMs();
        quietUntil = Math.max(quietUntil, carrierUntil);
    }

    synchronized void carrier(int bin, long now) {
        if (bin < 0 || previousCarrier < 0 || Math.abs(previousCarrier - bin) > 1) {
            previousCarrier = bin;
            carrierChangedAt = now;
        }
        if (bin < 0) return;
        if (busySince < 0 || now - lastCarrierSample > options.guardMs()) busySince = now;
        lastCarrierSample = now;
        // Narrow hopping bins may still be interference. Real packets reset this window.
        if (now - carrierChangedAt < 440 && now - busySince < UNDECODED_CARRIER_LIMIT) defer(now);
    }
    synchronized void receipt(long id, int stage, long now) {
        if (options.passive() || !member(author(id)) || author(id) == self || !confirms(stage)) return;
        stage = allowedStage(stage);
        Pending old = receipts.get(id);
        if (old != null && confirms(old.stage) && old.stage >= stage && old.expires > now) return;
        // A compact receipt occupies the speaker (and disables RX) for 5.76 s.
        // In quiet chat repeat only on a CHECK or an actual duplicate.
        queueReceipt(id, stage, quietChat ? 1 : 3, now);
    }

    synchronized void reply(long id, int knownStage, long now) {
        if (options.passive() || !member(author(id)) || author(id) == self) return;
        Pending prior = receipts.get(id);
        int stage = allowedStage(knownStage);
        if (prior != null && confirms(prior.stage) && now < prior.expires) {
            stage = confirms(stage) ? Math.max(stage, prior.stage) : prior.stage;
        }
        if (prior != null && prior.stage == stage && prior.due <= now + 1800 && prior.attempts < prior.limit
                && now < prior.expires) return;
        queueReceipt(id, stage, 1, now);
    }

    synchronized void duplicate(long id, long now) {
        Pending prior = receipts.get(id);
        if (prior == null || !confirms(prior.stage)) return;
        if (prior.attempts >= prior.limit && (quietChat || now >= prior.due)) reply(id, prior.stage, now);
    }

    private void queueReceipt(long id, int stage, int limit, long now) {
        if (!receipts.containsKey(id) && receipts.size() >= MAX_PENDING) {
            receipts.remove(receipts.keySet().iterator().next());
        }
        receipts.put(id, new Pending(stage, 0, limit, now + 1200 + random.nextInt(850), now + EXPIRY));
    }

    synchronized void sent(Message message, long now) {
        if (author(message.id) != self) return;
        diagnostics.tx(now, message.profile, message.payload.bytes.length);
        if (selected != null && message.profile != selected) return;
        if (message.profile == SoundProfile.QUIET) {
            if (!quietChat) return; // the selected profile changed during playback
            // Leave room for turnaround, a complete receipt and recorder startup.
            quietUntil = Math.max(quietUntil, now + RECEIPT_SLOT);
        }
        if (outgoing.size() >= MAX_PENDING) outgoing.remove(outgoing.keySet().iterator().next());
        // A short packet costs exactly as much airtime as CHECK. Repeat the
        // same ID once instead of spending two full exchanges asking if it arrived.
        boolean direct = message.profile == SoundProfile.QUIET && message.compactText();
        long delay = direct ? options.retrySeconds() * 1000L + random.nextInt(4000) : 18_000 + random.nextInt(6000);
        outgoing.put(message.id, new Outgoing(message, 0, 0, direct, now + delay, now + RECOVERY_WINDOW));
    }

    synchronized Action next(long now) {
        if (probe.active(now)) return now < quietUntil ? null : probe.next(now);
        if (labVisible || options.passive()) return null;
        if (now < quietUntil) return null;
        for (Iterator<Map.Entry<Long, Pending>> i = receipts.entrySet().iterator(); i.hasNext();) {
            var item = i.next();
            Pending pending = item.getValue();
            if (now >= pending.expires) {
                i.remove();
            } else if (pending.attempts < pending.limit && now >= pending.due) {
                return new Control(pending.stage, self, item.getKey(), alias);
            }
        }
        for (Iterator<Outgoing> i = outgoing.values().iterator(); i.hasNext();) {
            Outgoing item = i.next();
            if (now >= item.expires || item.retries >= options.retries() && item.checks >= MAX_CHECKS) {
                i.remove();
                continue;
            }
            if (options.retries() == 0 || now < item.due) continue;
            if (item.retries < options.retries() && (item.missing || item.checks >= MAX_CHECKS)) {
                return new Retry(item.message, item.retries + 1);
            }
            return new Control(CHECK, self, item.message.id, alias);
        }
        // In the quiet band receipts already identify us. Avoid an unsolicited
        // six-second transmission while the other phone may be starting a message.
        return !quietChat && options.announce() && now >= nextHello ? new Control(HELLO, self, 0, alias) : null;
    }

    synchronized boolean stillNeeded(Action action) {
        if (action instanceof Control c && PairProbe.testFrame(c.stage)) return probe.needed(c);
        if (labVisible || options.passive()) return false;
        if (action instanceof Retry retry)
            return retry.attempt <= options.retries() && outgoing.containsKey(retry.message.id);
        Control control = (Control) action;
        if (control.stage == CHECK) return options.retries() > 0 && outgoing.containsKey(control.reference);
        if (control.stage == HELLO) return !quietChat && options.announce();
        Pending current = receipts.get(control.reference);
        return current != null && current.stage == control.stage;
    }

    synchronized void finished(Action action, boolean transmitted, long now) {
        diagnostics.service(action, transmitted, now);
        quietUntil = Math.max(quietUntil, now + 1250 + random.nextInt(1000));
        if (action instanceof Control test && PairProbe.testFrame(test.stage)) {
            probe.finished(test, transmitted, now);
            return;
        }
        if (action instanceof Retry retry) {
            if (transmitted && retry.message.profile == SoundProfile.QUIET) {
                quietUntil = Math.max(quietUntil, now + RECEIPT_SLOT);
            }
            Outgoing item = outgoing.get(retry.message.id);
            if (item == null) return;
            outgoing.put(retry.message.id, transmitted
                    ? new Outgoing(item.message, 0, retry.attempt, false, now + 16_000 + random.nextInt(5000), item.expires)
                    : new Outgoing(item.message, item.checks, item.retries, item.missing,
                            now + 2500 + random.nextInt(2500), item.expires));
            return;
        }
        Control frame = (Control) action;
        if (transmitted) lastAnnouncement = now;
        if (transmitted || frame.stage == HELLO) nextHello = now + 30_000 + random.nextInt(15_000);
        if (frame.stage == CHECK) {
            Outgoing item = outgoing.get(frame.reference);
            if (item != null) {
                outgoing.put(frame.reference, new Outgoing(item.message, item.checks + (transmitted ? 1 : 0),
                        item.retries, item.missing, now + (transmitted ? 13_000 : 2500) + random.nextInt(4000),
                        item.expires));
            }
            return;
        }
        Pending pending = receipts.get(frame.reference);
        if (pending != null && pending.stage == frame.stage) {
            receipts.put(frame.reference, new Pending(pending.stage, pending.attempts + (transmitted ? 1 : 0),
                    pending.limit, now + (transmitted ? 14000 : 2000) + random.nextInt(5000), pending.expires));
        }
    }
}
