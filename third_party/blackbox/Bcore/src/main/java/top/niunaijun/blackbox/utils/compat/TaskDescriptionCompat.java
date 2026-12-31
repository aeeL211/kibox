package top.niunaijun.blackbox.utils.compat;

import android.app.ActivityManager;
import android.content.Context;

import top.niunaijun.blackbox.BlackBoxCore;

/**
 * Recents belongs to the launcher, not to the cloned game. Whatever label the
 * guest sets, the card keeps the SWL Launcher name and icon.
 */
public final class TaskDescriptionCompat {
    private TaskDescriptionCompat() {
    }

    public static ActivityManager.TaskDescription fix(ActivityManager.TaskDescription description) {
        if (description == null)
            return null;
        Context context = BlackBoxCore.getContext();
        CharSequence label = context.getApplicationInfo().loadLabel(context.getPackageManager());
        return new ActivityManager.TaskDescription(label.toString(), null, description.getPrimaryColor());
    }
}
