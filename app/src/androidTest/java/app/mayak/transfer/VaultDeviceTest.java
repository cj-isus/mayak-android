package app.mayak.transfer;

import static org.junit.Assert.*;
import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.UUID;

@RunWith(AndroidJUnit4.class)
public final class VaultDeviceTest {
    private final Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
    @Test public void keystoreReopenIsolationAndTamperRejection() throws Exception {
        String name="vault-test-"+UUID.randomUUID();
        MessageVault vault=new MessageVault(app,name);
        String payload="{\"rev\":1,\"message\":\"Никакого открытого текста\"}";
        File actual=new File(app.getNoBackupFilesDir(),"mayak.v2."+name);
        try {
            assertEquals("",vault.read());
            assertEquals("ok",vault.write(payload,0));
            byte[] sealed=Files.readAllBytes(actual.toPath());
            assertFalse(new String(sealed,StandardCharsets.UTF_8).contains("открытого текста"));
            assertEquals(payload,new MessageVault(app,name).read());
            assertEquals("stale",vault.write("повтор",0));
            assertEquals(payload,vault.read());
            assertEquals("ok",vault.write(payload,1));
            byte[] next=Files.readAllBytes(actual.toPath());
            assertFalse(java.util.Arrays.equals(java.util.Arrays.copyOfRange(sealed,12,24),
                    java.util.Arrays.copyOfRange(next,12,24)));
            next[next.length-1]^=1;
            Files.write(actual.toPath(),next);
            try {vault.read();fail("Accepted modified GCM tag");} catch(Exception expected) {}
        } finally {vault.delete();}
        assertFalse(actual.exists());
    }
    @Test public void spoolTicketsAreDurableUntilAcknowledged() throws Exception {
        RadioSpool spool=new RadioSpool(app,true);
        JSONObject packet=RadioEvents.event("frame","wire",RadioEvents.encode(new byte[48]));
        spool.keep(packet);
        ArrayList<JSONObject> copy=new ArrayList<>();
        spool.replay(copy::add);
        assertEquals(1,copy.size());
        spool.done("not-a-ticket");
        spool.replay(copy::add);
        assertEquals(2,copy.size());
        spool.done(packet.getString("ticket"));
        spool.replay(copy::add);
        assertEquals(2,copy.size());
    }
}
