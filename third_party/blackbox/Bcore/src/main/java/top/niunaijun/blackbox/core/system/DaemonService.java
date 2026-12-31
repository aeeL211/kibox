package top.niunaijun.blackbox.core.system;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/**
 * Keeps the host service process alive so SystemCallProvider stays warm.
 *
 * This is a plain started service on purpose: a foreground service would force
 * a permanent notification, and the launcher never shows one.
 */
public class DaemonService extends Service {

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    /**
     * The launcher task is the only thing that shows a box window, so removing
     * it ends the session: kill the routed game processes, then stop this
     * service. Routing the cleanup through the daemon covers the game process
     * even when it started no service of its own.
     */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        BProcessManagerService.get().killAll();
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }
}
