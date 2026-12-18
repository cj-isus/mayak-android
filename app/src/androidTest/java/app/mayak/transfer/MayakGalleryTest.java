package app.mayak.transfer;

import static org.junit.Assert.*;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.View;
import android.view.WindowManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Assume;
import org.junit.Test;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Captures only the application's window using temporary QA profiles. */
public final class MayakGalleryTest {
    private static Context app() {return InstrumentationRegistry.getInstrumentation().getTargetContext();}
    static <T extends Activity> void shot(ActivityScenario<T> page,String name) throws Exception {
        if(!"1".equals(InstrumentationRegistry.getArguments().getString("mayak2_gallery"))) return;
        var ready=new LinkedBlockingQueue<Bitmap>();
        page.onActivity(a->{
            View content=a.findViewById(android.R.id.content);
            int w=content.getWidth(),h=content.getHeight();
            int[] p=new int[2];
            content.getLocationInWindow(p);
            Bitmap bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            PixelCopy.request(a.getWindow(),new Rect(p[0],p[1],p[0]+w,p[1]+h),bitmap,rc->{
                if(rc==PixelCopy.SUCCESS) ready.offer(bitmap);
            },new Handler(Looper.getMainLooper()));
        });
        Bitmap captured=ready.poll(4,TimeUnit.SECONDS);
        assertNotNull("PixelCopy failed",captured);
        try(FileOutputStream file=new FileOutputStream(new File(app().getCacheDir(),"gallery-"+name+".png"))) {
            assertTrue(captured.compress(Bitmap.CompressFormat.PNG,100,file));
        } finally {captured.recycle();}
    }
    private static void scene(ChatDriver p,String label) throws Exception {
        SystemClock.sleep(430);
        shot(p.screen,label);
    }
    private static void profile(ChatDriver p,String name) throws Exception {
        p.screen.onActivity(a->a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
        p.tap("name");p.value("#name",name);
        p.click("#sheet-form button");
        p.await("!document.querySelector('#sheet').open",5000);
    }
    @Test public void captureDemo() throws Exception {
        Assume.assumeTrue("Run only to capture app screens","1".equals(
                InstrumentationRegistry.getArguments().getString("mayak2_gallery")));
        try(var main=ActivityScenario.launch(MainActivity.class)) {
            SystemClock.sleep(520);shot(main,"01-home");
        }
        try(ChatDriver a=new ChatDriver(); ChatDriver b=new ChatDriver()) {
            a.launch();profile(a,"Иван");
            scene(a,"02-chats");
            a.tap("card");
            String invite=a.QR();
            a.leave();
            b.launch();profile(b,"Вячеслав");
            String peer=b.card();
            String code=b.inspect(invite);
            b.accept();
            b.submit("Ты уже на месте?","qr");
            String first=b.QR();
            b.leave();
            a.launch();
            assertEquals(code,a.inspect(peer));
            scene(a,"03-verify");
            a.accept();
            a.paste(first);
            a.sheet("dismiss");
            a.submit("Я у входа. А ты где?","qr");
            String second=a.QR();
            a.leave();
            b.launch();b.paste(second);b.sheet("ack-qr");
            String ack=b.QR();b.leave();
            a.launch();a.paste(ack);
            a.await("!document.querySelector('#sheet').open",6000);
            a.tap("open");
            a.value("#compose textarea","Встречаемся в 19:30");
            a.await("document.querySelector('.delivery')?.textContent==='Доставлено'",6000);
            scene(a,"04-dialog");
            a.tap("attach");scene(a,"05-send");a.sheet("dismiss");
            a.tap("back");
            scene(a,"06-history");
            a.click("#nav [data-id='near']");scene(a,"07-near");
            a.click("#nav [data-id='air']");scene(a,"08-spectrum");
            a.tap("test");scene(a,"09-check");a.sheet("dismiss");
            a.click("#nav [data-id='settings']");scene(a,"10-settings");
            a.tap("modes");scene(a,"11-modes");a.sheet("dismiss");
            a.tap("music");scene(a,"12-music");a.sheet("dismiss");
            a.tap("relay");scene(a,"13-relay");a.sheet("dismiss");
            a.tap("background");scene(a,"14-timer");a.sheet("dismiss");
            a.tap("guest");scene(a,"15-guest");
        }
    }
}
