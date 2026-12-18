package app.mayak.transfer;

import static org.junit.Assert.*;
import android.app.KeyguardManager;
import android.content.Context;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.WindowManager;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Two-device acceptance, coordinated by tools/mayak2_pair.py. The control
 * channel only carries public cards, timing gates and observations. A random
 * challenge is appended locally at the transmitting device and can reach
 * the receiver only over the microphone. No app transcript is exported.
 */
@RunWith(AndroidJUnit4.class)
public final class AirPairDeviceTest {
    private final Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
    private String prefix;

    private File path(String name) {return new File(app.getCacheDir(),prefix+name);}
    private void write(String name,String value) throws Exception {
        File tmp=path("swap");
        Files.write(tmp.toPath(),value.getBytes(StandardCharsets.UTF_8));
        assertTrue(tmp.renameTo(path(name)));
    }
    private void live() {
        assertFalse("Pair cancelled",path("stop").exists());
        assertEquals("Audio is in use",AudioManager.MODE_NORMAL,app.getSystemService(AudioManager.class).getMode());
        assertTrue("Unlock the test phone",app.getSystemService(PowerManager.class).isInteractive()
                && !app.getSystemService(KeyguardManager.class).isKeyguardLocked());
    }
    private String waitFor(String name,long seconds) throws Exception {
        long end=SystemClock.elapsedRealtime()+1000*seconds;
        while(SystemClock.elapsedRealtime()<end) {
            live();
            if(path(name).exists()) {
                String s=new String(Files.readAllBytes(path(name).toPath()),StandardCharsets.UTF_8).trim();
                if(!s.isEmpty()) return s;
            }
            SystemClock.sleep(120);
        }
        throw new AssertionError("Coordinator timeout at "+name);
    }
    private static String sum(String s) throws Exception {
        return RadioEvents.encode(java.security.MessageDigest.getInstance("SHA-256")
                .digest(s.getBytes(StandardCharsets.UTF_8)));
    }
    private static int attempts(JSONArray a) {
        int count=0;
        for(int i=0;i<a.length();i++) count+=a.optInt(i);
        return count;
    }

    @Test public void acousticExchange() throws Exception {
        Bundle args=InstrumentationRegistry.getArguments();
        String nonce=args.getString("qaRun","");
        Assume.assumeTrue("Run the two-device coordinator",!nonce.isEmpty());
        assertTrue(nonce.matches("[a-f0-9]{32}"));
        prefix="air2-"+nonce+"-";
        String role=args.getString("qaRole","");
        assertTrue(role.equals("A") || role.equals("B"));
        JSONArray cases=new JSONArray(new String(RadioEvents.decode(args.getString("qaCases","")),
                StandardCharsets.UTF_8));
        assertTrue(cases.length()>0 && cases.length()<=80);
        live();
        try(ChatDriver p=new ChatDriver()) {
            p.launch();
            p.screen.onActivity(a->a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            write("card",p.card());
            String peer=waitFor("peer",90);
            assertTrue(peer.matches("M2\\.K\\.[a-zA-Z0-9_-]{80,220}"));
            write("digits",p.inspect(peer));
            assertEquals("ok",waitFor("trust",90));
            p.accept();
            p.click("#detail .dialog-head [data-action=radio]");
            p.await("document.querySelector('#detail .dialog-head .live')",12000);
            String current="auto";
            for(int i=0;i<cases.length();i++) {
                live();
                JSONObject row=cases.getJSONObject(i);
                boolean tx=role.equals(row.getString("from"));
                String mode=row.getString("mode");
                assertTrue(Arrays.asList("auto","range","fast","balanced","steady","upper").contains(mode));
                if(!mode.equals(current)) {
                    p.tap("attach");p.sheet("modes");
                    p.click("#sheet [data-action=mode][data-id='"+mode+"']");
                    p.await("!document.querySelector('#sheet').open",5000);
                    current=mode;
                }
                String label="t"+i;
                int volume=app.getSystemService(AudioManager.class).getStreamVolume(AudioManager.STREAM_MUSIC);
                assertTrue("Media volume is zero. Set a comfortable level manually.",volume>0);
                write(label+"ready",String.valueOf(volume));
                waitFor(label+"go",90);
                p.requireForeground();
                live();
                int budget=row.getInt("timeout");
                assertTrue(budget>=3 && budget<=90);
                long start=SystemClock.elapsedRealtime(), end=start+budget*1000L;
                // A two-digit ordinal leaves room for the entire random challenge in 8 bytes.
                String phrase=String.format(java.util.Locale.ROOT,"%02d",i);
                String size=row.getString("size");
                assertTrue(Arrays.asList("compact","full","multi").contains(size));
                String id="",digest="";
                if(tx) {
                    String suffix=java.util.UUID.randomUUID().toString().substring(0,6);
                    String text=phrase+(size.equals("compact") ? "" : " "+row.getString("body")+" ")+suffix;
                    digest=sum(text);
                    p.submit(text,"sound");
                }
                JSONObject result=new JSONObject().put("tx",tx).put("at",0).put("ack",0)
                        .put("volume",volume).put("attempts",0).put("count",0);
                boolean done=false;
                while(SystemClock.elapsedRealtime()<end) {
                    live();
                    JSONObject state=p.state();
                    JSONArray messages=state.getJSONArray("messages");
                    int hits=0;
                    for(int j=0;j<messages.length();j++) {
                        JSONObject msg=messages.getJSONObject(j);
                        if (!msg.optString("text","").startsWith(phrase) || msg.has("routes")!=tx) continue;
                        hits++;
                        id=msg.getString("id");
                        result.put("at",msg.getLong("at")).put("count",hits);
                        if(tx) {
                            JSONObject route=msg.getJSONArray("routes").getJSONObject(0);
                            JSONArray wires=route.getJSONArray("wires");
                            if(!result.has("size")) {
                                byte[] wire=RadioEvents.decode(wires.getString(0));
                                assertEquals(48,wire.length);
                                boolean tiny=Arrays.equals(Arrays.copyOfRange(wire,32,48),new byte[16]);
                                String actualSize=wires.length()>1?"multi":tiny?"compact":"full";
                                assertEquals("Unexpected physical frame size",size,actualSize);
                                result.put("size",actualSize);
                            }
                            result.put("attempts",attempts(route.getJSONArray("attempts")))
                                    .put("mode",route.optInt("mode",-1)).put("ack",route.optLong("ackAt",0))
                                    .put("parts",route.getJSONArray("wires").length()).put("stage",route.getString("stage"));
                            done=route.has("ackAt");
                        } else {
                            digest=sum(msg.getString("text"));
                            result.put("quality",msg.optInt("quality")).put("offset",msg.optDouble("offset",0))
                                    .put("mode",msg.optInt("mode",-1)).put("source",msg.optString("via"))
                                    .put("combined",msg.optBoolean("combined"));
                            done=true;
                        }
                    }
                    if(done || (!tx && path(label+"finish").exists())) break;
                    SystemClock.sleep(100);
                }
                if(tx && !done && !id.isEmpty()) {
                    String selector=".message[data-message='"+id+"'] .bubble";
                    p.click(selector);
                    if ("true".equals(p.js("!!document.querySelector('#sheet [data-action=stop]')"))) p.sheet("stop");
                    else p.sheet("dismiss");
                }
                if(tx) {
                    assertTrue("The composer did not create an outgoing message",result.has("size"));
                    assertTrue("The phone did not transmit any frame",result.getInt("attempts")>0);
                }
                result.put("elapsed",SystemClock.elapsedRealtime()-start).put("digest",digest);
                write(label+"result",result.toString());
                waitFor(label+"next",100);
            }
            write("done","ok");
            waitFor("close",60);
        } finally {
            File[] files=app.getCacheDir().listFiles((dir,name)->name.startsWith(prefix));
            if(files!=null) for(File file:files) file.delete();
        }
    }
}
