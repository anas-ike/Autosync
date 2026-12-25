package in.lightsout.autosync;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;

public class Scheduler {
    public static final int JOB_ID=1001, JOB_INSTANT=1002;
    public static void apply(Context ctx){
        Store store=new Store(ctx);
        Models.Settings s=store.settings();
        JobScheduler js=(JobScheduler)ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if(js==null) return;
        if(!s.autosync){ js.cancel(JOB_ID); return; }
        JobInfo.Builder b=new JobInfo.Builder(JOB_ID,new ComponentName(ctx,SyncJobService.class))
            .setPeriodic(Math.max(15,s.intervalMinutes)*60_000L)
            .setPersisted(true)
            .setRequiredNetworkType(s.wifiOnly?JobInfo.NETWORK_TYPE_UNMETERED:JobInfo.NETWORK_TYPE_ANY);
        if(s.chargingOnly) b.setRequiresCharging(true);
        if(Build.VERSION.SDK_INT>=26) b.setRequiresBatteryNotLow(s.minBattery>15);
        js.schedule(b.build());
    }
    /** Instant upload: one-off expedited job when a pair asks for it. */
    public static void instant(Context ctx){
        boolean any=false;
        for(Models.Pair p:new Store(ctx).pairs()) if(p.enabled&&p.instantUpload) any=true;
        if(!any) return;
        JobScheduler js=(JobScheduler)ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if(js==null) return;
        JobInfo.Builder b=new JobInfo.Builder(JOB_INSTANT,new ComponentName(ctx,SyncJobService.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setMinimumLatency(2000).setOverrideDeadline(60_000);
        if(Build.VERSION.SDK_INT>=31) b.setExpedited(true);
        js.schedule(b.build());
    }
    public static boolean conditionsOk(Context ctx,Models.Settings s){
        ConnectivityManager cm=(ConnectivityManager)ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        if(cm!=null){
            NetworkCapabilities cap=cm.getNetworkCapabilities(cm.getActiveNetwork());
            if(cap==null) return false;
            if(s.wifiOnly&&!cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return false;
        }
        BatteryManager bm=(BatteryManager)ctx.getSystemService(Context.BATTERY_SERVICE);
        if(bm!=null){
            int level=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            boolean charging=bm.isCharging();
            if(s.chargingOnly&&!charging) return false;
            if(level>=0&&level<s.minBattery&&!charging) return false;
        }
        return true;
    }
    public static void startSync(Context ctx){ startSync(ctx,null,false); }
    public static void startSync(Context ctx,String pairId,boolean forceReupload){
        Intent i=new Intent(ctx,SyncService.class);
        if(pairId!=null) i.putExtra("pairId",pairId);
        i.putExtra("forceReupload",forceReupload);
        if(Build.VERSION.SDK_INT>=26) ctx.startForegroundService(i); else ctx.startService(i);
    }
}
