package in.lightsout.autosync;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

public class SyncService extends Service {
    private static final java.util.concurrent.atomic.AtomicBoolean RUNNING=
        new java.util.concurrent.atomic.AtomicBoolean(false);
    public static boolean isRunning(){ return RUNNING.get(); }
    public IBinder onBind(Intent i){ return null; }
    public int onStartCommand(Intent intent,int flags,int startId){
        if(!RUNNING.compareAndSet(false,true)){ stopSelf(startId); return START_NOT_STICKY; }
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
        }catch(Exception e){ RUNNING.set(false); stopSelf(startId); return START_NOT_STICKY; }
        new Thread(()->{
            String result;
            try{
                final long[] lastNotify={0};
                final long[] speedEta={0,-1,0};
                SyncEngine engine=new SyncEngine(this,new SyncEngine.Progress(){
                    public void onProgress(String msg){ /* detail below carries it, throttled */ }
                    public void onSpeed(long bps,long eta,int active){
                        speedEta[0]=bps; speedEta[1]=eta; speedEta[2]=active;
                    }
                    public void onDetail(int done,int total,long doneB,long totalB,String current){
                        long now=System.currentTimeMillis();
                        if(now-lastNotify[0]<700&&done<total) return; // throttle UI churn
                        lastNotify[0]=now;
                        try{
                            String extra=(speedEta[0]>1024
                                ?" • "+MainActivity.fmtBytes(speedEta[0])+"/s":"")
                                +(speedEta[1]>0?" • ETA "+speedEta[1]+"s":"")
                                +(speedEta[2]>1?" • "+speedEta[2]+" files at once":"");
                            Notification.Builder nb=builder("sync","Lights Autosync",
                                done+"/"+total+" files • "+MainActivity.fmtBytes(Math.max(0,totalB-doneB))
                                +" left"+extra+(current.isEmpty()?"":" • "+current),true);
                            nb.setProgress(Math.max(1,total),done,false);
                            nm.notify(1,nb.build());
                        }catch(Exception ignored){}
                    }
                });
                String pairId=intent==null?null:intent.getStringExtra("pairId");
                boolean force=intent!=null&&intent.getBooleanExtra("forceReupload",false);
                String source=intent==null?"manual":intent.getStringExtra("source");
                SyncEngine.Result r=pairId==null?engine.syncAll(source==null?"manual":source)
                    :engine.syncSingle(pairId,force,source==null?"manual":source);
                result=r.summary();
            }catch(Exception e){ result="Sync failed: "+e.getMessage(); }
            RUNNING.set(false);
            Store store=new Store(this);
            if(store.settings().notify){
                try{ nm.notify(2,builder("done","Lights Autosync",result,false).build()); }
                catch(Exception ignored){}
            }
            sendBroadcast(new Intent("in.lightsout.autosync.SYNC_DONE").setPackage(getPackageName()));
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId);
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
