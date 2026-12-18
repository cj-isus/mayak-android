package app.mayak.transfer;

import android.content.Context;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Crash buffer for unopened, already sealed radio frames. No microphone audio
 * and no unencrypted discovery cards. A ticket is removed only after the
 * WebView has durably processed it. Replaying a ticket is idempotent.
 */
final class RadioSpool {
    private final AtomicFile file;
    private final ArrayList<JSONObject> frames = new ArrayList<>();
    private static final int LIMIT=320;
    private static final long MAX_AGE=30*60*1000L;
    RadioSpool(Context context,boolean isolated) {
        file=new AtomicFile(new File(isolated?context.getCacheDir():context.getNoBackupFilesDir(),"pending.m2"));
        if(isolated) file.delete();
        try {
            JSONArray a=new JSONArray(new String(file.readFully(),StandardCharsets.UTF_8));
            for(int i=0;i<Math.min(LIMIT,a.length());i++) frames.add(a.getJSONObject(i));
            compact();
        } catch (Exception ignored) {
            // Missing on the first run. A corrupt transient spool never
            // overrides the encrypted conversation vault or its counters.
        }
    }
    private void compact() {
        long now=System.currentTimeMillis();
        frames.removeIf(frame -> now-frame.optLong("at")>MAX_AGE || frame.optLong("at")>now+30000);
        while(frames.size()>LIMIT) frames.remove(0);
    }
    synchronized void keep(JSONObject event) throws Exception {
        event.put("ticket",UUID.randomUUID().toString()).put("at",System.currentTimeMillis());
        frames.add(event);
        compact();
        write();
    }
    synchronized void done(String ticket) throws Exception {
        for(Iterator<JSONObject> it=frames.iterator();it.hasNext();) {
            if(ticket.equals(it.next().optString("ticket"))) {
                it.remove();
                write();
                return;
            }
        }
    }
    synchronized void replay(RadioEvents.Listener listener) {
        compact();
        for (JSONObject event:frames) listener.emit(event);
    }
    private void write() throws Exception {
        if(frames.isEmpty()) { file.delete(); return; }
        FileOutputStream out=file.startWrite();
        try {
            out.write(new JSONArray(frames).toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
        } catch(Exception e) {
            file.failWrite(out);
            throw e;
        }
    }
}
