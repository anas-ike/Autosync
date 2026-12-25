package in.lightsout.autosync;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

public class SyncService extends Service {
    private static volatile boolean running=false;
    public static boolean isRunning(){ return running; }
    public IBinder onBind(Intent i){ return null; }
    public int onStartCommand(Intent intent,int flags,int startId){
        if(running){ return START_NOT_STICKY; }
        running=true;
        NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        if(Build.VERSION.SDK_INT>=26){
            nm.createNotificationChannel(new NotificationChannel("sync","Sync",NotificationManager.IMPORTANCE_LOW));
            nm.createNotificationChannel(new NotificationChannel("done","Sync results",NotificationManager.IMPORTANCE_DEFAULT));
        }
        Notification.Builder b=builder("sync","Lights Autosync","Syncing…",true);
        try{
            if(Build.VERSION.SDK_INT>=34)
                startForeground(1,b.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(1,b.build());
        }catch(Exception e){ running=false; stopSelf(); return START_NOT_STICKY; }
        new Thread(()->{
            String result;
            try{
                SyncEngine engine=new SyncEngine(this,new SyncEngine.Progress(){
                    public void onProgress(String msg){
                        try{ nm.notify(1,builder("sync","Lights Autosync",msg,true).build()); }
                        catch(Exception ignored){}
                    }
                    public void onDetail(int done,int total,long doneB,long totalB,String current){
                        try{
                            Notification.Builder nb=builder("sync","Lights Autosync",
                                done+"/"+total+" files • "+MainActivity.fmtBytes(Math.max(0,totalB-doneB))
                                +" left"+(current.isEmpty()?"":" • "+current),true);
                            nb.setProgress(Math.max(1,total),done,false);
                            nm.notify(1,nb.build());
                        }catch(Exception ignored){}
                    }
                });
                String pairId=intent==null?null:intent.getStringExtra("pairId");
                boolean force=intent!=null&&intent.getBooleanExtra("forceReupload",false);
                SyncEngine.Result r=pairId==null?engine.syncAll(false):engine.syncSingle(pairId,force);
                result=r.summary();
            }catch(Exception e){ result="Sync failed: "+e.getMessage(); }
            running=false;
            Store store=new Store(this);
            if(store.settings().notify){
                try{ nm.notify(2,builder("done","Lights Autosync",result,false).build()); }
                catch(Exception ignored){}
            }
            sendBroadcast(new Intent("in.lightsout.autosync.SYNC_DONE").setPackage(getPackageName()));
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf();
        }).start();
        return START_NOT_STICKY;
    }
    private Notification.Builder builder(String ch,String title,String text,boolean ongoing){
        Intent open=new Intent(this,MainActivity.class);
        PendingIntent pi=PendingIntent.getActivity(this,0,open,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b=Build.VERSION.SDK_INT>=26
            ?new Notification.Builder(this,ch):new Notification.Builder(this);
        return b.setContentTitle(title).setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(pi).setOngoing(ongoing).setOnlyAlertOnce(true);
    }
}
