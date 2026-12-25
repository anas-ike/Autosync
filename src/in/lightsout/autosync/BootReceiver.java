package in.lightsout.autosync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    public void onReceive(Context ctx,Intent intent){ Scheduler.apply(ctx); }
}
