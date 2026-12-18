package app.mayak.transfer;

import static org.junit.Assert.*;
import android.app.KeyguardManager;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.WindowManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.PrintWriter;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Assume;
import org.junit.Test;

/** Optional local acoustic self-test. A single handset cannot establish range,
 * cross-device delivery or human audibility. Only aggregate values leave RAM. */
public final class AirLoopDeviceTest {
    private static final double[] LOW={20750,20200,20500,22000};
    private static final double[] HIGH={22800,21600,21500,22950};
    private final Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final SecureRandom rng=new SecureRandom();
    private final AtomicBoolean focused=new AtomicBoolean();
    private final UltrasonicSpectrumTest.Analyzer spectrum=new UltrasonicSpectrumTest.Analyzer();
    @Test public void actualSpeakerToMic() throws Exception {
        Bundle args=InstrumentationRegistry.getArguments();
        Assume.assumeTrue("Run only on a free handset", "1".equals(args.getString("mayak2_loop")));
        int repeats=Integer.parseInt(args.getString("repeats","1"));
        int level=Integer.parseInt(args.getString("level","2"));
        boolean tiny="1".equals(args.getString("short","0"));
        String modes=args.getString("modes","0123");
        assertTrue(repeats>=1 && repeats<=10);
        assertTrue(level>=1 && level<=18);
        assertTrue(modes.matches("[0-3]{1,4}"));
        AudioManager audio=app.getSystemService(AudioManager.class);
        int volume=audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        assertTrue("Use the media speaker at a comfortable volume",volume>0 && !audio.isStreamMute(AudioManager.STREAM_MUSIC));
        assertEquals(AudioManager.MODE_NORMAL,audio.getMode());
        assertTrue(app.getSystemService(PowerManager.class).isInteractive());
        assertFalse(app.getSystemService(KeyguardManager.class).isKeyguardLocked());
        ExecutorService out=Executors.newSingleThreadExecutor();
        try (ActivityScenario<MainActivity> screen=ActivityScenario.launch(MainActivity.class);
             PrintWriter csv=new PrintWriter(new File(app.getCacheDir(),"mayak2-loop.csv"),"UTF-8")) {
            screen.onActivity(a->{
                a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                focused.set(a.hasWindowFocus());
                a.getWindow().getDecorView().getViewTreeObserver().addOnWindowFocusChangeListener(focused::set);
            });
            long deadline=SystemClock.elapsedRealtime()+5000;
            while(!focused.get() && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(50);
            csv.println("trial,mode,peak_percent,volume,max_volume,source,exact,candidates,quality,shift_hz,pcm_ms,rx_block_ms,decode_cpu_ms,base_low_dbfs,rx_low_dbfs,base_band_dbfs,rx_band_dbfs");
            for(int i=1;i<=repeats;i++) for(char m:modes.toCharArray()) {
                assertEquals("Audio is in use, no transmission",AudioManager.MODE_NORMAL,audio.getMode());
                assertTrue("Testing activity lost focus",focused.get());
                assertEquals(volume,audio.getStreamVolume(AudioManager.STREAM_MUSIC));
                trial(csv,i,m-'0',level,volume,audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),tiny,out);
            }
        } finally {out.shutdownNow();}
    }

    private void trial(PrintWriter csv,int trial,int mode,int level,int volume,int max,boolean tiny,ExecutorService out) throws Exception {
        byte[] expected=new byte[48];rng.nextBytes(expected);
        expected[0]&=127;
        if(tiny) Arrays.fill(expected,32,48,(byte)0);
        short[] pcm=AirModem.encode(expected,mode);
        OutputLevel.apply(pcm,level);
        AudioRecord mic=HardwareSession.soundCapture(app);
        AudioTrack speaker=null;
        try(AirModem rx=new AirModem(AirModem.QUIET)) {
            mic.startRecording();
            assertEquals(AudioRecord.RECORDSTATE_RECORDING,mic.getRecordingState());
            speaker=HardwareSession.soundPlayback(app,true);
            speaker.play();
            HardwareSession.confirmSpeaker(speaker);
            short[] base=new short[28800];
            capture(mic,base);
            assertNotNull(mic.getRoutedDevice());
            assertEquals(AudioDeviceInfo.TYPE_BUILTIN_MIC,mic.getRoutedDevice().getType());
            final AudioTrack track=speaker;
            final AudioManager audio=app.getSystemService(AudioManager.class);
            assertEquals(AudioManager.MODE_NORMAL,audio.getMode());
            assertTrue("Testing screen is no longer visible",focused.get());
            final long start=SystemClock.elapsedRealtime();
            var sent=out.submit(()->{
                int p=0;
                while (p<pcm.length) {
                    if (!focused.get() || audio.getMode()!=AudioManager.MODE_NORMAL || track.getRoutedDevice()==null ||
                            track.getRoutedDevice().getType()!=AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                        throw new IllegalStateException("Output changed");
                    int n=track.write(pcm,p,Math.min(480,pcm.length-p));
                    if(n<=0) throw new IllegalStateException("Write failed");
                    p+=n;
                }
            });
            short[] received=new short[pcm.length+26112], block=new short[1024];
            boolean exact=false;
            int k=0,candidates=0,quality=0;
            long time=-1,cpu=0;
            double offset=0;
            while(k<received.length) {
                int n=mic.read(block,0,Math.min(received.length-k,block.length),AudioRecord.READ_BLOCKING);
                if(n<=0) throw new IllegalStateException("Input stopped");
                System.arraycopy(block,0,received,k,n);
                k+=n;
                long before=android.os.Debug.threadCpuTimeNanos();
                rx.feed(block,n);
                AirModem.Frame result;
                while((result=rx.poll())!=null) {
                    candidates++;
                    if(result.mode==mode && result.quality>quality) {quality=result.quality;offset=result.offset;}
                    if(Arrays.equals(result.wire,expected) && !exact) {
                        exact=true;
                        time=SystemClock.elapsedRealtime()-start;
                    }
                }
                cpu+=android.os.Debug.threadCpuTimeNanos()-before;
            }
            sent.get(3,TimeUnit.SECONDS);
            var baseline=spectrum.measure(base,LOW[mode],HIGH[mode]);
            var signal=spectrum.measure(received,LOW[mode],HIGH[mode]);
            csv.printf(Locale.ROOT,"%d,%d,%d,%d,%d,%d,%d,%d,%d,%.1f,%d,%d,%.2f,%.2f,%.2f,%.2f,%.2f%n",
              trial,mode,level,volume,max,mic.getAudioSource(),exact?1:0,candidates,quality,offset,pcm.length/48,time,cpu/1e6,
              baseline.audibleDbfs(),signal.audibleDbfs(),baseline.carrierDbfs(),signal.carrierDbfs());
            csv.flush();
        } finally {
            if(speaker!=null) {try { speaker.stop(); } finally { speaker.release(); }}
            try {mic.stop();} finally {mic.release();}
        }
    }

    private static void capture(AudioRecord mic,short[] data) {
        for(int i=0;i<data.length;) {
            int n=mic.read(data,i,data.length-i);
            if(n<=0) throw new IllegalStateException("Microphone failed");
            i+=n;
        }
    }
}
