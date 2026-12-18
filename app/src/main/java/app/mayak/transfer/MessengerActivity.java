package app.mayak.transfer;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import java.io.ByteArrayInputStream;
import java.util.Collections;
import org.json.JSONObject;
import static app.mayak.transfer.RadioEvents.*;

/** Hosts a single, bundled and network-isolated document. The JS bridge is
 * never exposed to a URL, page or frame supplied by a user or a remote host. */
public final class MessengerActivity extends ComponentActivity {
    static final String ORIGIN="https://appassets.androidplatform.net";
    private static final String PAGE=ORIGIN+"/index.html";
    private static final int RECORD=91, WEB_DEVICE=92, NOTIFY=93;
    private WebView web;
    private FrameLayout root;
    private MessageVault vault;
    private ChatFiles files;
    private RadioService service;
    private boolean bound,ready,resumed,requested,audible,eco;
    private int minutes;
    private PermissionRequest webPermission;
    private final Listener events=this::dispatch;
    private final ServiceConnection connection=new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name,IBinder binder) {
            service=((RadioService.Local)binder).get();
            if (ready && resumed) service.attach(events);
            if(requested) enable();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            service=null;
            dispatch(event("inputError","message","Приём прерван. Запустите микрофон снова."));
        }
    };
    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        String qa=getIntent().getStringExtra("temporaryProfile");
        boolean isolated=(getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0
                && qa!=null && qa.matches("qa-[a-f0-9]{32}");
        vault=new MessageVault(this,isolated?qa:"chat");
        files=new ChatFiles(this,events);
        root=new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(17,25,29));
        web=new WebView(this);
        web.setBackgroundColor(Color.TRANSPARENT);
        root.addView(web,new FrameLayout.LayoutParams(-1,-1));
        WindowCompat.setDecorFitsSystemWindows(getWindow(),false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        ViewCompat.setOnApplyWindowInsetsListener(root,(view,insets)->{
            Insets safe=insets.getInsets(WindowInsetsCompat.Type.systemBars()|
                    WindowInsetsCompat.Type.ime()|WindowInsetsCompat.Type.displayCutout());
            view.setPadding(safe.left,safe.top,safe.right,safe.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        setContentView(root);
        WebSettings cfg=web.getSettings();
        cfg.setJavaScriptEnabled(true);
        cfg.setAllowFileAccess(false);
        cfg.setAllowContentAccess(false);
        cfg.setBlockNetworkLoads(true);
        cfg.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        cfg.setCacheMode(WebSettings.LOAD_NO_CACHE);
        cfg.setSupportMultipleWindows(false);
        cfg.setJavaScriptCanOpenWindowsAutomatically(false);
        cfg.setGeolocationEnabled(false);
        cfg.setSaveFormData(false);
        web.setImportantForAutofill(WebView.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest request) {
                return true;
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest request) {
                if (PAGE.equals(request.getUrl().toString()) && request.isForMainFrame() && "GET".equals(request.getMethod())) {
                    try {
                        return new WebResourceResponse("text/html","UTF-8",200,"OK",
                                Collections.singletonMap("Cache-Control","no-store"),getAssets().open("messenger/index.html"));
                    } catch(Exception ignored) {}
                }
                return new WebResourceResponse("text/plain","UTF-8",403,"Blocked",
                        Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest request) {
                String[] resources=request.getResources();
                if (!resumed || !ready || webPermission!=null ||
                        !ORIGIN.equals(request.getOrigin().toString().replaceAll("/$","")) || resources.length!=1) {
                    request.deny();
                    return;
                }
                String permission;
                if(PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resources[0])) permission=Manifest.permission.CAMERA;
                else if(PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resources[0])) permission=Manifest.permission.RECORD_AUDIO;
                else { request.deny(); return; }
                if(granted(permission)) request.grant(resources);
                else {
                    webPermission=request;
                    requestPermissions(new String[]{permission},WEB_DEVICE);
                }
            }
            @Override public void onPermissionRequestCanceled(PermissionRequest request) {
                if(webPermission==request) webPermission=null;
            }
            @Override public boolean onShowFileChooser(WebView w,ValueCallback<Uri[]> cb,FileChooserParams params) {
                return ready && resumed && files.pick(cb,params);
            }
        });
        web.addJavascriptInterface(new Bridge(),"MayakNative");
        getOnBackPressedDispatcher().addCallback(this,new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if(!ready) { finish();return; }
                web.evaluateJavascript("window.mayakBack && window.mayakBack()",answer->{
                    if(!"true".equals(answer)) finish();
                });
            }
        });
        bound=bindService(new Intent(this,RadioService.class).putExtra("isolated",isolated),connection,BIND_AUTO_CREATE);
        web.loadUrl(PAGE);
    }
    private boolean granted(String p) { return checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED; }
    private void enable() {
        if(!resumed || !ready || service==null) return;
        requested=false;
        if(!granted(Manifest.permission.RECORD_AUDIO))
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},RECORD);
        else service.start(audible,eco);
    }
    private void timer(int value) {
        if (service==null || !resumed) return;
        if (value==0) {service.turnOff(false);return;}
        if (value!=5 && value!=15 && value!=30) return;
        minutes=value;
        if (Build.VERSION.SDK_INT>=33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY);
            return;
        }
        try {
            startForegroundService(new Intent(this,RadioService.class).setAction(RadioService.TIMER)
                    .putExtra("minutes",value));
        } catch(RuntimeException e) {
            dispatch(event("warning","message","Android не разрешил фоновый приём"));
        }
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(code,permissions,results);
        boolean ok=results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED;
        if(code==RECORD) {
            if (ok) { requested=true; enable(); }
            else dispatch(event("inputError","message","Для приёма звуком разрешите доступ к микрофону"));
        } else if (code==NOTIFY) {
            if(ok) { if(resumed) timer(minutes); else root.post(()->timer(minutes)); }
            else dispatch(event("warning","message","Для таймера разрешите уведомление с кнопкой остановки"));
        } else if(code==WEB_DEVICE && webPermission!=null) {
            if(ok) webPermission.grant(webPermission.getResources());
            else webPermission.deny();
            webPermission=null;
        }
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data) {
        if(!files.result(requestCode,resultCode,data)) super.onActivityResult(requestCode,resultCode,data);
    }
    @Override protected void onResume() {
        super.onResume();
        resumed=true;
        web.onResume();
        if (ready && service!=null) service.attach(events);
        if (requested) enable();
        dispatch(event("visibility","visible",true));
    }
    @Override protected void onPause() {
        resumed=false;
        dispatch(event("visibility","visible",false));
        super.onPause();
    }
    @Override protected void onStop() {
        if (service!=null) service.pause();
        if (service==null || !service.background()) web.onPause();
        super.onStop();
    }
    @Override protected void onDestroy() {
        ready=false;
        if (service!=null) service.detach(events);
        if (bound) unbindService(connection);
        files.close();
        web.removeJavascriptInterface("MayakNative");
        ((ViewGroup)web.getParent()).removeView(web);
        web.destroy();
        super.onDestroy();
    }
    private void dispatch(JSONObject value) {
        if (ready && !isDestroyed() && !isFinishing())
            web.evaluateJavascript("window.mayakEvent && window.mayakEvent("+value+")",null);
    }

    private final class Bridge {
        @JavascriptInterface public String load() {
            try {return vault.read();} catch(Exception e) {return "!";}
        }
        @JavascriptInterface public String save(String data,long expected) {
            try {return vault.write(data,expected);} catch(Exception e) {return "error";}
        }
        @JavascriptInterface public void ready() {
            runOnUiThread(()->{
                ready=true;
                if(service!=null && resumed) service.attach(events);
            });
        }
        @JavascriptInterface public void listen(boolean allowSound,boolean economy) {
            runOnUiThread(()->{
                audible=allowSound;eco=economy;requested=true;
                enable();
            });
        }
        @JavascriptInterface public void off() {
            runOnUiThread(()->{requested=false;if(service!=null) service.turnOff(true);});
        }
        @JavascriptInterface public void background(int value) { runOnUiThread(()->timer(value)); }
        @JavascriptInterface public void play(String token,int mode,String wire,int level) {
            if(token==null || !token.matches("[A-Za-z0-9_-]{1,48}") || wire==null || wire.length()>129) return;
            runOnUiThread(()->{
                if(service!=null && (resumed || service.background())) service.play(token,mode,wire.split(","),level);
                else dispatch(event("txError","token",token,"message","Откройте «Маяк» для отправки"));
            });
        }
        @JavascriptInterface public void cancel() {runOnUiThread(()->{if(service!=null) service.cancel();});}
        @JavascriptInterface public void done(String ticket) {
            runOnUiThread(()->{if(service!=null) service.done(ticket);});
        }
        @JavascriptInterface public boolean beginExport(String name,String mime) {return files.begin(name,mime);}
        @JavascriptInterface public boolean appendExport(String chunk) {return files.append(chunk);}
        @JavascriptInterface public void endExport() {files.finish();}
        @JavascriptInterface public void guest() {files.guest();}
        @JavascriptInterface public void close() {runOnUiThread(MessengerActivity.this::finish);}
        @JavascriptInterface public void light(boolean value) {
            runOnUiThread(()->{
                root.setBackgroundColor(value?Color.rgb(243,245,243):Color.rgb(17,25,29));
                var controller=WindowCompat.getInsetsController(getWindow(),root);
                controller.setAppearanceLightStatusBars(value);
                controller.setAppearanceLightNavigationBars(value);
            });
        }
    }
}
