package app.mayak.transfer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;
import static app.mayak.transfer.RadioEvents.*;

/** Bound while open. Only a deliberate timer opt-in starts a foreground service. */
public final class RadioService extends Service {
    static final String TIMER="mayak.radio.TIMER", STOP="mayak.radio.STOP";
    private static final String CHANNEL="mayak_listening";
    private static final int NOTICE=228;
    final class Local extends Binder { RadioService get() { return RadioService.this; } }
    private final Local local=new Local();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService storage=Executors.newSingleThreadExecutor();
    private final Runnable timeout=()->turnOff(true);
    private AcousticLink audio;
    private Listener listener;
    private RadioSpool spool;
    private long until;

    @Override public void onCreate() {
        super.onCreate();
        audio=new AcousticLink(this,this::fromAudio);
        NotificationChannel channel=new NotificationChannel(CHANNEL,"Приём сообщений рядом",
                NotificationManager.IMPORTANCE_LOW);
        channel.setSound(null,null);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }
    @Override public IBinder onBind(Intent intent) {
        if (spool==null) spool=new RadioSpool(this,intent.getBooleanExtra("isolated",false));
        return local;
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent==null || STOP.equals(intent.getAction())) turnOff(true);
        else if(TIMER.equals(intent.getAction())) {
            int minutes=intent.getIntExtra("minutes",0);
            if(!audio.isListening() || (minutes!=5 && minutes!=15 && minutes!=30)) {
                turnOff(true);
                return START_NOT_STICKY;
            }
            try {
                long millis=minutes*60000L;
                Notification notification=notification(System.currentTimeMillis()+millis);
                if (Build.VERSION.SDK_INT>=30)
                    startForeground(NOTICE,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
                else startForeground(NOTICE,notification);
                until=SystemClock.elapsedRealtime()+millis;
                audio.setDeadline(until);
                main.removeCallbacks(timeout);
                main.postDelayed(timeout,millis);
                emit(event("timer","minutes",minutes,"remaining",millis));
            } catch (RuntimeException e) {
                turnOff(false);
                emit(event("warning","message","Фоновый приём недоступен. Оставьте приложение открытым."));
            }
        }
        return START_NOT_STICKY;
    }
    private Notification notification(long when) {
        int flags=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MessengerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),flags);
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,RadioService.class).setAction(STOP),flags);
        return new Notification.Builder(this,CHANNEL)
                .setContentTitle("Маяк · фоновый приём")
                .setContentText("Микрофон включён. Звук не записывается в файл.")
                .setSmallIcon(R.drawable.ic_listening)
                .setWhen(when).setUsesChronometer(true).setChronometerCountDown(true)
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null,"Остановить",stop).build())
                .build();
    }
    void attach(Listener next) {
        listener=next;
        audio.visible(true);
        status();
        storage.execute(()->spool.replay(obj->main.post(()->emit(obj))));
    }
    void status() {
        long left=Math.max(0,until-SystemClock.elapsedRealtime());
        if(until>0 && left==0) turnOff(true);
        emit(event("listening","value",audio.isListening(),"remaining",left));
    }
    void pause() {
        audio.visible(false);
        if (!background()) turnOff(true);
    }
    void detach(Listener owner) {
        if(listener==owner) {
            listener=null;
            pause();
        }
    }
    boolean background() { return until>SystemClock.elapsedRealtime(); }
    void start(boolean audible,boolean economy) {
        audio.configure(audible,economy);
        if (audio.isListening()) status();
        else audio.start();
    }
    void play(String token,int mode,String[] wires,int level) { audio.transmit(token,mode,wires,level); }
    void cancel() { audio.cancel(); }
    void turnOff(boolean mic) {
        until=0;
        audio.setDeadline(0);
        main.removeCallbacks(timeout);
        if (mic) audio.stop();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        emit(event("timer","remaining",0));
        if(mic) emit(event("listening","value",false));
    }
    void done(String ticket) {
        storage.execute(()->{
            try { spool.done(ticket); }
            catch(Exception ignored) { /* ticket may repeat, chat will deduplicate */ }
        });
    }
    private void fromAudio(JSONObject obj) {
        String type=obj.optString("type");
        if("frame".equals(type)) {
            byte[] raw=decode(obj.optString("wire"));
            if ((raw[0]&255)<255 || (raw[1]&255)<240) {
                storage.execute(()->{
                    try { spool.keep(obj); }
                    catch(Exception ignored) {
                        main.post(()->emit(event("warning","message","Нет места в буфере приёма")));
                    }
                    main.post(()->emit(obj));
                });
                return;
            }
        }
        main.post(()->{
            if ("inputError".equals(type) || "timeLimit".equals(type)) turnOff(true);
            emit(obj);
        });
    }
    private void emit(JSONObject value) { if(listener!=null) listener.emit(value); }
    @Override public void onDestroy() {
        main.removeCallbacks(timeout);
        audio.close();
        listener=null;
        storage.shutdown();
        super.onDestroy();
    }
}
