package app.mayak.transfer;

import static org.junit.Assert.*;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.os.SystemClock;
import android.view.WindowManager;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Test;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One-phone integration test. Observe the actual outgoing wave with a second
 * in-memory receiver in the test process. Replay only the recovered packet
 * to the other isolated profile on the SAME phone. Repeat for the reply.
 * Does not estimate range or two-device latency. Never saves PCM.
 */
public final class AcousticChatDeviceTest {
    private final Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final AtomicBoolean focus=new AtomicBoolean();
    private String mode;
    private void checkRoute() {
        AudioManager audio=app.getSystemService(AudioManager.class);
        assertEquals(AudioManager.MODE_NORMAL,audio.getMode());
        assertTrue(audio.getStreamVolume(AudioManager.STREAM_MUSIC)>0);
        assertTrue("The QA window is no longer visible",focus.get());
    }
    private void listen(ChatDriver p) throws Exception {
        p.screen.onActivity(a->{
            a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            focus.set(a.hasWindowFocus());
            a.getWindow().getDecorView().getViewTreeObserver().addOnWindowFocusChangeListener(focus::set);
        });
        p.requireForeground();
        checkRoute();
        p.click("#detail .dialog-head [data-action=radio]");
        p.await("document.querySelector('#detail .dialog-head .live')",8000);
        SystemClock.sleep(260);
    }
    private void config(ChatDriver p) throws Exception {
        p.click("#nav [data-id='settings']");
        p.tap("peak");p.click("#sheet [data-action=output][data-id='1']");
        p.await("!document.querySelector('#sheet').open",5000);
        p.tap("modes");p.click("#sheet [data-action=mode][data-id='"+mode+"']");
        p.await("!document.querySelector('#sheet').open",5000);
        p.click("[data-action=toggle][data-id=retry]");
        p.await("!document.querySelector('[data-id=retry] .on')",5000);
        p.click("#nav [data-id='chats']");
    }
    private void replay(AirModem.Frame recovered) throws Exception {
        assertTrue(recovered.mode>=0 && recovered.mode<4);
        checkRoute();
        short[] pcm=AirModem.encode(recovered.wire,recovered.mode);
        OutputLevel.apply(pcm,1);
        AudioTrack speaker=HardwareSession.soundPlayback(app,true);
        try {
            speaker.play();
            int prefix=HardwareSession.confirmSpeaker(speaker);
            for(int i=0;i<pcm.length;) {
                checkRoute();
                assertEquals(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,speaker.getRoutedDevice().getType());
                int n=speaker.write(pcm,i,Math.min(960,pcm.length-i));
                assertTrue(n>0);
                i+=n;
            }
            long deadline=SystemClock.elapsedRealtime()+2000;
            while(speaker.getPlaybackHeadPosition()<prefix+pcm.length && SystemClock.elapsedRealtime()<deadline)
                SystemClock.sleep(5);
            assertTrue(speaker.getPlaybackHeadPosition()>=prefix+pcm.length);
        } finally {
            try {speaker.stop();} finally {speaker.release();}
        }
    }
    private final class Observer implements AutoCloseable {
        private final AudioRecord mic=HardwareSession.soundCapture(app);
        private final java.util.concurrent.ExecutorService work=java.util.concurrent.Executors.newSingleThreadExecutor();
        private final java.util.concurrent.BlockingQueue<AirModem.Frame> results=
                new java.util.concurrent.LinkedBlockingQueue<>();
        private volatile boolean closed;
        Observer() {
            mic.startRecording();
            assertEquals(AudioRecord.RECORDSTATE_RECORDING,mic.getRecordingState());
            work.execute(()->{
                try(AirModem decoder=new AirModem(AirModem.QUIET)) {
                    short[] block=new short[1024];
                    while(!closed) {
                        int n=mic.read(block,0,block.length);
                        if(n<=0) break;
                        decoder.feed(block,n);
                        AirModem.Frame candidate;
                        while((candidate=decoder.poll())!=null) results.add(candidate);
                    }
                }
            });
            SystemClock.sleep(200);
            assertEquals(AudioDeviceInfo.TYPE_BUILTIN_MIC,mic.getRoutedDevice().getType());
        }
        AirModem.Frame waitFor(int hint,byte[] skip) throws Exception {
            long end=SystemClock.elapsedRealtime()+7000;
            while(SystemClock.elapsedRealtime()<end) {
                checkRoute();
                var f=results.poll(100,TimeUnit.MILLISECONDS);
                if(f!=null && (f.wire[0]&255)*256+(f.wire[1]&255)==hint &&
                        !java.util.Arrays.equals(f.wire,skip)) return f;
            }
            throw new AssertionError("Acoustic observer did not recover the burst");
        }
        @Override public void close() {
            closed=true;
            mic.stop();
            work.shutdownNow();
            try {work.awaitTermination(2,TimeUnit.SECONDS);} catch(InterruptedException ignored) {}
            mic.release();
        }
    }
    @Test public void twoProfilesOneSpeaker() throws Exception {
        var args=InstrumentationRegistry.getArguments();
        Assume.assumeTrue("Explicit quiet loop only","1".equals(args.getString("mayak2_chat_loop")));
        mode=args.getString("profile","fast");
        assertTrue(mode.equals("fast")||mode.equals("balanced"));
        try(ChatDriver a=new ChatDriver(); ChatDriver b=new ChatDriver()) {
            a.launch();config(a);
            String keyA=a.card(),idA=a.me();
            a.leave();
            b.launch();config(b);
            String keyB=b.card(),idB=b.me();
            String code=b.inspect(keyA);
            b.accept();
            int hintB=b.state().getJSONObject("peers").getJSONObject(idA).getInt("hint");
            b.leave();
            a.launch();
            assertEquals(code,a.inspect(keyB));
            a.accept();
            int hintA=a.state().getJSONObject("peers").getJSONObject(idB).getInt("hint");
            listen(a);
            String message="Да "+java.util.UUID.randomUUID().toString().substring(0,4);
            AirModem.Frame text;
            try(Observer passive=new Observer()) {
                a.submit(message,"sound");
                text=passive.waitFor(hintB,null);
            }
            JSONObject route=a.state().getJSONArray("messages").getJSONObject(0)
                    .getJSONArray("routes").getJSONObject(0);
            assertArrayEquals(RadioEvents.decode(route.getJSONArray("wires").getString(0)),text.wire);
            a.leave();
            b.launch();b.tap("open");listen(b);
            AirModem.Frame ack;
            try(Observer passive=new Observer()) {
                replay(text);
                b.await("document.querySelector('#history .theirs')",8000);
                ack=passive.waitFor(hintA,text.wire);
            }
            assertEquals(message,b.js("document.querySelector('.theirs .body-text').textContent"));
            b.leave();
            a.launch();a.tap("open");listen(a);
            replay(ack);
            a.await("document.querySelector('.mine .delivery')?.textContent==='Доставлено'",8000);
            assertEquals(1,a.state().getJSONArray("messages").length());
        }
    }
}
