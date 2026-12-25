package in.lightsout.autosync;

import android.app.job.JobParameters;
import android.app.job.JobService;

public class SyncJobService extends JobService {
    public boolean onStartJob(JobParameters params){
        Store store=new Store(this);
        Models.Settings s=store.settings();
        boolean instant=params.getJobId()==Scheduler.JOB_INSTANT;
        if(!instant&&!s.autosync){ jobFinished(params,false); return false; }
        if(!Scheduler.conditionsOk(this,s)){ jobFinished(params,false); return false; }
        new Thread(()->{
            try{ new SyncEngine(this,null).syncAll(false); }catch(Exception ignored){}
            jobFinished(params,false);
        }).start();
        return true;
    }
    public boolean onStopJob(JobParameters params){ return true; }
}
