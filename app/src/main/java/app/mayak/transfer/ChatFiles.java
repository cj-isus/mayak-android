package app.mayak.transfer;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static app.mayak.transfer.RadioEvents.*;

/** Explicit system pickers only. The page never gets a filesystem path. */
final class ChatFiles {
    private static final int PICK=81, EXPORT=82;
    private static final long LIMIT=64L*1024*1024;
    private final Activity host;
    private final Listener events;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private ValueCallback<Uri[]> chooser;
    private File temp;
    private FileOutputStream stream;
    private String name,mime;
    private boolean waiting;

    ChatFiles(Activity host,Listener events) {this.host=host;this.events=events;}
    boolean pick(ValueCallback<Uri[]> callback, WebChromeClient.FileChooserParams params) {
        if(chooser!=null) {callback.onReceiveValue(null);return true;}
        chooser=callback;
        String type="*/*";
        for (String accept:params.getAcceptTypes()) {
            if (accept.startsWith("image/")) type="image/*";
            if (accept.startsWith("audio/")) type="audio/*";
        }
        try {
            host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType(type),PICK);
        } catch(RuntimeException e) {
            chooser.onReceiveValue(null);
            chooser=null;
        }
        return true;
    }
    synchronized boolean begin(String title,String type) {
        if (waiting || title==null || title.isEmpty() || title.length()>160) return false;
        discard();
        name=title.replaceAll("[/\\\\\\p{Cntrl}]","_");
        mime="audio/wav".equals(type)||"text/html".equals(type)||"text/csv".equals(type)||
                "image/png".equals(type)||"application/json".equals(type) ? type : "application/octet-stream";
        try {
            temp=File.createTempFile("mayak-out-",".tmp",host.getCacheDir());
            stream=new FileOutputStream(temp);
            return true;
        } catch(Exception e) { discard(); return false; }
    }
    synchronized boolean append(String base64) {
        if(stream==null || base64==null || base64.length()>512*1024) return false;
        try {
            byte[] data=decode(base64);
            if(stream.getChannel().position()+data.length>LIMIT) throw new IllegalArgumentException();
            stream.write(data);
            return true;
        } catch(Exception e) {discard(); return false;}
    }
    synchronized void guest() {
        if (!begin("Маяк 2 — гость.html","text/html")) {fail();return;}
        try(InputStream asset=host.getAssets().open("messenger/index.html")) {
            copy(asset,stream);
        } catch(Exception e) { discard(); fail();return; }
        finish();
    }
    synchronized void finish() {
        if (stream==null || waiting) return;
        try {
            stream.close();stream=null;
            waiting=true;
            host.runOnUiThread(()->{
                try {
                    host.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE,name),EXPORT);
                } catch(RuntimeException e) { discard();fail(); }
            });
        } catch(Exception e) {discard();fail();}
    }
    synchronized boolean result(int code,int result,Intent data) {
        Uri uri=result==Activity.RESULT_OK && data!=null ? data.getData() : null;
        if(uri!=null && !"content".equals(uri.getScheme())) uri=null;
        if (code==PICK) {
            if (chooser!=null) chooser.onReceiveValue(uri==null ? null : new Uri[]{uri});
            chooser=null;return true;
        }
        if(code!=EXPORT) return false;
        if(uri==null || temp==null) {discard();return true;}
        final File source=temp;
        final Uri target=uri;
        waiting=false;temp=null;
        io.execute(()->{
            boolean ok=false;
            try(InputStream in=new FileInputStream(source);
                OutputStream out=host.getContentResolver().openOutputStream(target,"w")) {
                copy(in,out);
                ok=true;
            } catch(Exception ignored) {ok=false;}
            finally {source.delete();}
            if (ok) host.runOnUiThread(()->events.emit(event("saved")));
            else fail();
        });
        return true;
    }
    private static void copy(InputStream in,OutputStream out) throws Exception {
        byte[] chunk=new byte[32768];
        int n;
        while((n=in.read(chunk))!=-1) out.write(chunk,0,n);
    }
    private void fail() {
        host.runOnUiThread(()->events.emit(event("warning","message","Не удалось сохранить файл")));
    }
    private synchronized void discard() {
        if(stream!=null) try {stream.close();} catch(Exception ignored) {}
        stream=null;
        if(temp!=null) temp.delete();
        temp=null;
        waiting=false;
    }
    void close() {
        if (chooser!=null) chooser.onReceiveValue(null);
        chooser=null;
        discard();
        io.shutdown();
    }
}
