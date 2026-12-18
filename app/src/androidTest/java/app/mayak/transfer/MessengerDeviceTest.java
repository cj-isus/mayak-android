package app.mayak.transfer;

import static org.junit.Assert.*;
import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class MessengerDeviceTest {
    @Test public void twoSeparateKeystoreProfilesPairAndTransferThroughRenderedQR() throws Exception {
        try(ChatDriver a=new ChatDriver(); ChatDriver b=new ChatDriver()) {
            a.launch();
            a.tap("card");
            String cardA=a.QR();
            assertEquals(a.card(),cardA);
            a.leave();
            b.launch();
            String cardB=b.card();
            assertNotEquals(cardA,cardB);
            String safety=b.inspect(cardA);
            b.accept();b.leave();
            a.launch();
            assertEquals(cardA,a.card());
            assertEquals(safety,a.inspect(cardB));
            a.accept();
            String message="Скоро буду 👋";
            a.submit(message,"qr");
            String sealed=a.QR();
            assertTrue(sealed.startsWith("M2.D."));
            assertFalse(sealed.contains("Скоро"));
            a.leave();
            b.launch();
            b.paste(sealed);
            b.sheet("ack-qr");
            String response=b.QR();
            assertEquals(message,b.state().getJSONArray("messages").getJSONObject(0).getString("text"));
            b.leave();
            a.launch();
            a.paste(response);
            a.await("!document.querySelector('#sheet').open",6000);
            a.tap("open");
            a.await("document.querySelector('.delivery')?.textContent==='Доставлено'",6000);
            a.leave();
            b.launch();
            b.paste(sealed);
            b.await("!document.querySelector('#sheet').open",6000);
            assertEquals(1,b.state().getJSONArray("messages").length());
        }
    }

    @Test public void profilesDialogsAndAudibleWarning() throws Exception {
        try(ChatDriver p=new ChatDriver()) {
            p.launch();
            p.click("#nav [data-id='settings']");
            p.tap("modes");
            p.click("#sheet [data-id='audible']");
            p.await("document.querySelector('[data-action=audible-ok]')",6000);
            assertEquals("auto",p.state().getJSONObject("settings").getString("profile"));
            p.sheet("dismiss");
            p.tap("modes");p.click("#sheet [data-id='upper']");
            p.await("!document.querySelector('#sheet').open",6000);
            assertEquals("upper",p.state().getJSONObject("settings").getString("profile"));
            p.click("#nav [data-id='air']");
            p.await("document.querySelector('[data-band]')?.textContent.includes('22,83')",6000);
            assertEquals("true",p.js("isSecureContext && !!crypto.subtle"));
            assertEquals("true",p.js("!!document.querySelector('canvas.scope') && !document.querySelector('iframe')"));
        }
    }

    @Test public void visibleTimerAndExplicitStop() throws Exception {
        Assume.assumeTrue("Run only on prepared target","true".equals(
                InstrumentationRegistry.getArguments().getString("testMicrophone")));
        try(ChatDriver p=new ChatDriver()) {
            p.launch();
            p.click("#nav [data-id='air']");
            p.tap("radio");
            p.await("document.querySelector('[data-state]')?.textContent.includes('Слушаем') || document.querySelector('[data-state]')?.textContent.includes('только приём')",12000);
            p.click("#nav [data-id='settings']");
            p.tap("background");p.click("#sheet [data-id='5']");
            p.await("document.querySelector('[data-action=background]')?.innerText.includes('Таймер включён')",12000);
            p.screen.moveToState(androidx.lifecycle.Lifecycle.State.CREATED);
            android.os.SystemClock.sleep(1000);
            p.screen.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED);
            p.await("document.querySelector('[data-action=background]')?.innerText.includes('Таймер включён')",6000);
            Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
            var nm=app.getSystemService(android.app.NotificationManager.class);
            boolean stopped=false;
            for(var item:nm.getActiveNotifications()) if(item.getId()==228) {
                item.getNotification().actions[0].actionIntent.send();
                stopped=true;
            }
            assertTrue("Timer has a visible notification action",stopped);
            p.await("document.querySelector('[data-action=background]')?.innerText.includes('Только при открытом')",6000);
            p.click("#nav [data-id='air']");
            p.await("document.querySelector('[data-state]')?.textContent.includes('выключен')",6000);
        }
    }
}
