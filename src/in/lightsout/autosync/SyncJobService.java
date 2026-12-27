package in.lightsout.autosync;

import android.app.job.JobParameters;
import android.app.job.JobService;

public class SyncJobService extends JobService {
    public boolean onStartJob(JobParameters params){
        Store store=new Store(this);
        Models.Settings s=store.settings();
        boolean instant=params.getJobId()==Scheduler.JOB_INSTANT;
        String source=instant?"instant":"autosync";
        if(!instant&&!s.autosync){ jobFinished(params,false); return false; }
        if(SyncEngine.isSyncing()||SyncService.isRunning()){
            store.log(now()+"  Sync trigger: "+source+" skipped (sync already running)");
            jobFinished(params,false); return false;
        }
        // Cooldown (v1.1.3): an instant job must never chain onto a sync
        // that just finished (e.g. triggered by our own writes).
        long lastEnd=store.status().optLong("lastEnd");
        if(instant&&lastEnd>0&&System.currentTimeMillis()-lastEnd<Scheduler.INSTANT_COOLDOWN_MS){
            store.log(now()+"  Sync trigger: instant skipped (cooldown after last sync)");
            jobFinished(params,false); return false;
        }
        if(!Scheduler.conditionsOk(this,s)){ jobFinished(params,false); return false; }
        new Thread(()->{
            try{ new SyncEngine(this,null).syncAll(source); }catch(Exception ignored){}
            jobFinished(params,false);
        }).start();
        return true;
    }
    private static String now(){
        return new java.text.SimpleDateFormat("dd MMM HH:mm:ss",java.util.Locale.US)
            .format(new java.util.Date());
    }
    // Do not ask Android to reschedule a stopped job (v1.1.3): returning
    // true here could re-fire syncs in a loop. Periodic autosync recurs
    // on its own schedule; instant is one-off by design.
    public boolean onStopJob(JobParameters params){ return false; }
}
