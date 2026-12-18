package app.mayak.transfer;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Drives the public UI in an isolated debug profile, never a user's keyring. */
final class ChatDriver implements AutoCloseable {
    private final Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final String profile="qa-"+UUID.randomUUID().toString().replace("-","");
    final MessageVault store=new MessageVault(app,profile);
    ActivityScenario<MessengerActivity> screen;

    void launch() throws Exception {
        assertTrue("Use the standalone 2.0 QA package","app.mayak.transfer.v2".equals(app.getPackageName()));
        screen=ActivityScenario.launch(new Intent(app,MessengerActivity.class).putExtra("temporaryProfile",profile));
        await("!!document.querySelector('#nav .tab')",30000);
        assertTrue("Expected a temporary profile",store.read().contains("\"version\":2"));
    }
    void requireForeground() {
        var focused=new java.util.concurrent.atomic.AtomicBoolean();
        long deadline=SystemClock.elapsedRealtime()+5000;
        while(SystemClock.elapsedRealtime()<deadline) {
            screen.onActivity(a->focused.set(a.hasWindowFocus() && !a.isFinishing()));
            if(focused.get()) return;
            SystemClock.sleep(80);
        }
        fail("The phone is not displaying the QA activity");
    }
    void leave() {
        if(screen!=null) screen.close();
        screen=null;
    }
    @Override public void close() throws Exception {leave();store.delete();}
    private static WebView web(View view) {
        if(view instanceof WebView) return (WebView)view;
        if(view instanceof ViewGroup parent) for(int i=0;i<parent.getChildCount();i++) {
            WebView child=web(parent.getChildAt(i));
            if(child!=null) return child;
        }
        return null;
    }
    String js(String script) throws Exception {
        LinkedBlockingQueue<String> answer=new LinkedBlockingQueue<>();
        screen.onActivity(a->{
            WebView page=web(a.findViewById(android.R.id.content));
            assertNotNull(page);
            page.evaluateJavascript(script,s->answer.offer(s==null?"null":s));
        });
        String result=answer.poll(8,TimeUnit.SECONDS);
        assertNotNull("WebView response timeout",result);
        return String.valueOf(new JSONTokener(result).nextValue());
    }
    void await(String expression,long ms) throws Exception {
        long end=SystemClock.elapsedRealtime()+ms;
        while(SystemClock.elapsedRealtime()<end) {
            if("true".equals(js("Boolean("+expression+")"))) return;
            SystemClock.sleep(80);
        }
        fail("UI wait timed out: "+expression+" (panel: "+js("document.querySelector('h1,h2')?.textContent")+")");
    }
    void click(String selector) throws Exception {
        String item="document.querySelector("+JSONObject.quote(selector)+")";
        await(item,6000);
        js(item+".click();true");
    }
    void tap(String action) throws Exception {click("[data-action='"+action+"']");}
    void sheet(String action) throws Exception {click("#sheet [data-action='"+action+"']");}
    void value(String selector,String value) throws Exception {
        String expression="document.querySelector("+JSONObject.quote(selector)+")";
        await(expression,6000);
        assertEquals("true",js("(()=>{const el="+expression+";el.value="+JSONObject.quote(value)+
                ";el.dispatchEvent(new Event('input',{bubbles:true}));return true})()"));
    }
    JSONObject state() throws Exception {return new JSONObject(store.read());}
    String me() throws Exception {return state().getJSONObject("me").getString("id");}
    String card() throws Exception {
        JSONObject me=state().getJSONObject("me");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        bytes.write(RadioEvents.decode(me.getString("pub")));
        byte[] name=me.getString("label").getBytes(StandardCharsets.UTF_8);
        bytes.write(name.length);
        bytes.write(name);
        return "M2.K."+RadioEvents.encode(bytes.toByteArray());
    }
    void paste(String data) throws Exception {
        if("true".equals(js("document.querySelector('#sheet').open"))) sheet("dismiss");
        if("true".equals(js("!!document.querySelector('#history')"))) tap("back");
        click("#nav [data-id='chats']");
        click("#panel [data-action='add']");
        sheet("paste");
        value("#input-code",data);
        sheet("paste-ok");
    }
    String inspect(String card) throws Exception {
        paste(card);
        await("document.querySelectorAll('.digits span').length===4",6000);
        return js("document.querySelector('.digits').textContent");
    }
    void accept() throws Exception {
        sheet("confirm");
        await("!!document.querySelector('#compose textarea')",7000);
    }
    void submit(String value,String mode) throws Exception {
        value("#compose textarea",value);
        if("sound".equals(mode)) click("#compose .send");
        else {tap("attach");sheet("send-"+mode);}
    }
    String QR() throws Exception {
        await("document.querySelector('#qr')?.width>100",8000);
        String png=js("document.querySelector('#qr').toDataURL('image/png').split(',')[1]");
        byte[] raw=android.util.Base64.decode(png,android.util.Base64.DEFAULT);
        android.graphics.Bitmap image=android.graphics.BitmapFactory.decodeByteArray(raw,0,raw.length);
        int w=image.getWidth(),h=image.getHeight();
        int[] pixels=new int[w*h];
        image.getPixels(pixels,0,w,0,0,w,h);
        image.recycle();
        var bitmap=new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(
                new com.google.zxing.RGBLuminanceSource(w,h,pixels)));
        return new com.google.zxing.qrcode.QRCodeReader().decode(bitmap).getText();
    }
}
