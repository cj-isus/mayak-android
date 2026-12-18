package app.mayak.transfer;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.os.Process;
import android.os.SystemClock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import static app.mayak.transfer.RadioEvents.*;

/** Owns the physical half-duplex link. Neither volume nor audio focus is changed. */
final class AcousticLink implements AutoCloseable {
    private final Context context;
    private final Listener listener;
    private final ExecutorService input=Executors.newSingleThreadExecutor();
    private final ExecutorService output=Executors.newSingleThreadExecutor();
    private final AtomicInteger captureGeneration=new AtomicInteger();
    private final AtomicInteger playGeneration=new AtomicInteger();
    private volatile boolean listening, sending, allowAudible, eco, visible=true;
    private volatile long muteUntil, deadline;
    private volatile String playing;
    private volatile int mask=AirModem.QUIET;

    AcousticLink(Context context, Listener listener) {
        this.context=context.getApplicationContext();
        this.listener=listener;
    }
    boolean isListening() { return listening; }
    void visible(boolean shown) { visible=shown; }
    void setDeadline(long value) { deadline=value; }
    void configure(boolean audible, boolean economy) {
        if (allowAudible && !audible) cancel();
        allowAudible=audible;
        eco=economy;
        mask=audible ? AirModem.ALL : AirModem.QUIET;
    }
    void start() {
        if (listening) return;
        listening=true;
        final int id=captureGeneration.incrementAndGet();
        input.execute(()->listen(id));
    }
    void cancel() {
        playGeneration.incrementAndGet();
    }
    void stop() {
        listening=false;
        captureGeneration.incrementAndGet();
        cancel();
    }
    @Override public void close() {
        stop();
        input.shutdown();
        output.shutdown();
    }

    private void requireIdleAudio() {
        AudioManager manager=context.getSystemService(AudioManager.class);
        if (manager==null || manager.getMode()!=AudioManager.MODE_NORMAL)
            throw new IllegalStateException("Дождитесь окончания звонка, затем включите приём");
    }

    private void listen(int id) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        final ChatSpectrum spectrum=new ChatSpectrum();
        short[] chunk=new short[1024];
        int activeMask=mask;
        boolean paused=false;
        AudioRecord record=null;
        try (AirModem decoder=new AirModem(activeMask)) {
            if (id!=captureGeneration.get()) return;
            requireIdleAudio();
            record=HardwareSession.soundCapture(context);
            if (record.getState()!=AudioRecord.STATE_INITIALIZED || record.getSampleRate()!=AirModem.RATE)
                throw new IllegalStateException("Нет входа 48 кГц");
            record.startRecording();
            if (record.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)
                throw new IllegalStateException("Микрофон занят");
            AudioManager audio=context.getSystemService(AudioManager.class);
            long last=0, routeCheck=0;
            boolean started=false;
            while(listening && id==captureGeneration.get()) {
                int n=record.read(chunk,0,chunk.length,AudioRecord.READ_BLOCKING);
                if (n<=0) throw new IllegalStateException("Вход звука прерван");
                long now=SystemClock.elapsedRealtime();
                if (deadline!=0 && now>=deadline) {
                    listening=false;
                    listener.emit(event("timeLimit"));
                    break;
                }
                if (now-routeCheck>400) {
                    requireIdleAudio();
                    if (android.os.Build.VERSION.SDK_INT>=29) {
                        var active=record.getActiveRecordingConfiguration();
                        if (active!=null && active.isClientSilenced())
                            throw new IllegalStateException("Android временно выключил микрофон. Повторите приём.");
                    }
                    AudioDeviceInfo device=record.getRoutedDevice();
                    if (device!=null && device.getType()!=AudioDeviceInfo.TYPE_BUILTIN_MIC)
                        throw new IllegalStateException("Выберите встроенный микрофон телефона");
                    routeCheck=now;
                }
                if (!started) {
                    listener.emit(event("listening","value",true,"volume",audio.getStreamVolume(AudioManager.STREAM_MUSIC),
                            "max",audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                            "source",record.getAudioSource(),"rate",record.getSampleRate()));
                    started=true;
                }
                if (sending || now<muteUntil) { paused=true; continue; }
                if (paused || activeMask!=mask) {
                    activeMask=mask;
                    decoder.reset(activeMask);
                    paused=false;
                }
                int progress=decoder.feed(chunk,n);
                AirModem.Frame result;
                while((result=decoder.poll())!=null) {
                    listener.emit(event("frame","wire",encode(result.wire),"mode",result.mode,
                            "quality",result.quality,"combined",result.combined,"offset",result.offset));
                }
                if (visible && now-last>=(eco ? 230 : 67)) {
                    ChatSpectrum.Frame frame=spectrum.measure(chunk,0,n);
                    byte[] levels=new byte[512];
                    for(int i=0;i<levels.length;i++) levels[i]=(byte)Math.max(0,Math.min(120,-Math.round(frame.db()[i])));
                    listener.emit(event("spectrum","levels",encode(levels),"activity",progress,
                            "volume",audio.getStreamVolume(AudioManager.STREAM_MUSIC)));
                    last=now;
                }
            }
        } catch (RuntimeException e) {
            if (id==captureGeneration.get()) {
                listening=false;
                listener.emit(event("inputError","message",e instanceof IllegalStateException ?
                        e.getMessage() : "Проверьте доступ к микрофону и повторите"));
            }
        } finally {
            if (record!=null) {
                try { record.stop(); } catch (RuntimeException ignored) {}
                record.release();
            }
        }
    }

    void transmit(String token,int mode,String[] wires,int requested) {
        if (!listening || mode<0 || mode>AirModem.AUDIBLE || (mode==AirModem.AUDIBLE && !allowAudible) ||
                wires.length<1 || wires.length>2 || playing!=null) {
            listener.emit(event("txError","token",token,"message","Проверьте режим связи и включите приём"));
            return;
        }
        playing=token;
        int id=playGeneration.incrementAndGet();
        output.execute(()->play(id,token,mode,wires,requested));
    }
    private void play(int id,String token,int mode,String[] wires,int requested) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        AudioTrack track=null;
        String fault=null;
        try {
            requireIdleAudio();
            AudioManager manager=context.getSystemService(AudioManager.class);
            if (manager.getStreamVolume(AudioManager.STREAM_MUSIC)==0 || manager.isStreamMute(AudioManager.STREAM_MUSIC))
                throw new IllegalStateException("Звук мультимедиа выключен. Выберите комфортную громкость.");
            int level=OutputLevel.choose(manager.getStreamVolume(AudioManager.STREAM_MUSIC),
                    manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC),requested,mode==AirModem.AUDIBLE);
            short[][] parts=new short[wires.length][];
            for(int i=0;i<wires.length;i++) {
                parts[i]=AirModem.encode(decode(wires[i]),mode);
                if(parts[i]==null) throw new IllegalArgumentException();
                OutputLevel.apply(parts[i],level);
            }
            if (id!=playGeneration.get()) return;
            track=HardwareSession.soundPlayback(context,true);
            if (track.getState()!=AudioTrack.STATE_INITIALIZED || track.getSampleRate()!=AirModem.RATE)
                throw new IllegalStateException("Нет выхода 48 кГц");
            sending=true;
            track.play();
            int prefix=HardwareSession.confirmSpeaker(track);
            requireIdleAudio();
            int queued=prefix;
            int total=parts[0].length*parts.length+(parts.length-1)*4320;
            long started=SystemClock.elapsedRealtime(), last=0;
            boolean interrupted=false;
            for (int p=0; p<parts.length && !interrupted; p++) {
                if (p>0) {
                    short[] gap=new short[4320];
                    queued+=write(track,gap,0,gap.length);
                }
                short[] pcm=parts[p];
                for(int at=0;at<pcm.length;) {
                    requireSpeaker(track);
                    int n=Math.min(480,pcm.length-at);
                    if (id!=playGeneration.get() || !listening) {
                        // Smoothly stop retries and control tones before a new send.
                        n=Math.min(n,384);
                        for (int j=0;j<n;j++)
                            pcm[at+j]=(short)(pcm[at+j]*(.5+.5*Math.cos(Math.PI*j/Math.max(1,n-1))));
                        interrupted=true;
                    }
                    int done=write(track,pcm,at,n);
                    queued+=done;
                    at+=done;
                    long now=SystemClock.elapsedRealtime();
                    if(now-last>=70) {
                        requireIdleAudio();
                        int head=Math.max(0,track.getPlaybackHeadPosition()-prefix);
                        if (visible) listener.emit(event("progress","token",token,"sent",head,"total",total,"level",level));
                        last=now;
                    }
                    if(interrupted) break;
                }
            }
            long deadline=started+total/48L+1500;
            while(track.getPlaybackHeadPosition()<queued) {
                requireSpeaker(track);
                if (SystemClock.elapsedRealtime()>deadline) throw new IllegalStateException("Динамик не завершил отправку");
                SystemClock.sleep(4);
            }
        } catch (RuntimeException e) {
            fault=e instanceof IllegalStateException ? e.getMessage() : "Не удалось запустить динамик";
        } finally {
            if(track!=null) {
                try { track.stop(); } catch(RuntimeException ignored) {}
                track.release();
            }
            muteUntil=SystemClock.elapsedRealtime()+36;
            sending=false;
            playing=null;
            if (id!=playGeneration.get()) listener.emit(event("cancelled","token",token));
            else if (fault!=null) listener.emit(event("txError","message",fault,"token",token));
            else listener.emit(event("sent","token",token));
        }
    }
    private static void requireSpeaker(AudioTrack track) {
        AudioDeviceInfo d=track.getRoutedDevice();
        if (d==null || d.getType()!=AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            throw new IllegalStateException("Вывод изменился. Выберите встроенный динамик.");
    }
    private static int write(AudioTrack track, short[] samples, int at, int n) {
        int count=track.write(samples,at,n,AudioTrack.WRITE_BLOCKING);
        if (count<=0) throw new IllegalStateException("Передача прервана аудиосистемой");
        return count;
    }
}
