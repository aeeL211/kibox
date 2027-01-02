package top.niunaijun.blackbox.fake.delegate;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import black.android.app.BRActivity;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.GmsCore;
import top.niunaijun.blackbox.fake.hook.HookManager;
import top.niunaijun.blackbox.fake.hook.IInjectHook;
import top.niunaijun.blackbox.fake.service.HCallbackProxy;
import top.niunaijun.blackbox.fake.service.IActivityClientProxy;
import top.niunaijun.blackbox.utils.HackAppUtils;
import top.niunaijun.blackbox.utils.compat.ActivityCompat;
import top.niunaijun.blackbox.utils.compat.ActivityManagerCompat;
import top.niunaijun.blackbox.utils.compat.ContextCompat;

public final class AppInstrumentation extends BaseInstrumentationDelegate implements IInjectHook {

    private static final String TAG = "KIBOX";
    private static final String PAIRIP_APPLICATION = "com.pairip.application.Application";

    private static AppInstrumentation sAppInstrumentation;

    public static AppInstrumentation get() {
        if (sAppInstrumentation == null) {
            synchronized (AppInstrumentation.class) {
                if (sAppInstrumentation == null) {
                    sAppInstrumentation = new AppInstrumentation();
                }
            }
        }
        return sAppInstrumentation;
    }

    public AppInstrumentation() {
    }

    @Override
    public void injectHook() {
        install(BlackBoxCore.mainThread());
    }

    /**
     * Replaces ActivityThread.mInstrumentation with this delegate using a plain
     * reflective field write, so failures are logged instead of being swallowed
     * by the reflection proxy. Also makes sure Instrumentation.mThread is set on
     * both the delegate and the wrapped base instrumentation.
     */
    public boolean install(Object activityThread) {
        if (activityThread == null) {
            Log.w(TAG, "ActivityThread is null, instrumentation not installed");
            return false;
        }
        try {
            Field field = findField(activityThread.getClass(), "mInstrumentation");
            if (field == null) {
                Log.e(TAG, "mInstrumentation field not found on " + activityThread.getClass().getName());
                return false;
            }
            field.setAccessible(true);
            Object current = field.get(activityThread);
            AppInstrumentation self = get();
            if (current == self) {
                ensureThread(self, self.mBaseInstrumentation, activityThread);
                return true;
            }
            if (!(current instanceof Instrumentation)) {
                Log.w(TAG, "Unexpected mInstrumentation value: " + current);
                return false;
            }
            Instrumentation base = (Instrumentation) current;
            if (checkInstrumentation(base)) {
                return true;
            }
            self.mBaseInstrumentation = base;
            ensureThread(self, base, activityThread);
            field.set(activityThread, self);
            Object now = field.get(activityThread);
            boolean ok = now == self;
            Log.i(TAG, "Instrumentation hooked: thread@" + Integer.toHexString(System.identityHashCode(activityThread))
                    + " base=" + base.getClass().getSimpleName() + "@" + Integer.toHexString(System.identityHashCode(base))
                    + " baseThread=" + (getInstrumentationThread(base) != null)
                    + " delegateThread=" + (getInstrumentationThread(self) != null)
                    + " ok=" + ok);
            return ok;
        } catch (Throwable t) {
            Log.e(TAG, "Instrumentation hook failed", t);
            return false;
        }
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> cls = type; cls != null; cls = cls.getSuperclass()) {
            try {
                return cls.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private static Object getInstrumentationThread(Instrumentation instrumentation) {
        if (instrumentation == null) {
            return null;
        }
        try {
            Field field = findField(Instrumentation.class, "mThread");
            if (field == null) {
                return null;
            }
            field.setAccessible(true);
            return field.get(instrumentation);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void ensureThread(Instrumentation self, Instrumentation base, Object activityThread) {
        if (activityThread == null) {
            return;
        }
        try {
            Field field = findField(Instrumentation.class, "mThread");
            if (field == null) {
                return;
            }
            field.setAccessible(true);
            if (base != null && field.get(base) == null) {
                field.set(base, activityThread);
            }
            if (self != null && field.get(self) == null) {
                field.set(self, activityThread);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Could not initialize Instrumentation.mThread: " + t);
        }
    }

    /** Returns a usable base instrumentation even if injection somehow ran late. */
    private Instrumentation base() {
        Instrumentation base = mBaseInstrumentation;
        if (base == null) {
            base = new Instrumentation();
            ensureThread(base, null, BlackBoxCore.mainThread());
        }
        return base;
    }

    private Instrumentation getCurrInstrumentation() {
        Object activityThread = BlackBoxCore.mainThread();
        if (activityThread == null) {
            return null;
        }
        try {
            Field field = findField(activityThread.getClass(), "mInstrumentation");
            if (field == null) {
                return null;
            }
            field.setAccessible(true);
            Object value = field.get(activityThread);
            return value instanceof Instrumentation ? (Instrumentation) value : null;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public boolean isBadEnv() {
        Instrumentation instrumentation = getCurrInstrumentation();
        return instrumentation != this && !checkInstrumentation(instrumentation);
    }

    private boolean checkInstrumentation(Instrumentation instrumentation) {
        if (instrumentation == null) {
            return false;
        }
        if (instrumentation instanceof AppInstrumentation) {
            return true;
        }
        Class<?> clazz = instrumentation.getClass();
        if (Instrumentation.class.equals(clazz)) {
            return false;
        }
        do {
            Field[] fields = clazz.getDeclaredFields();
            for (Field field : fields) {
                if (Instrumentation.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    try {
                        Object obj = field.get(instrumentation);
                        if (obj instanceof AppInstrumentation) {
                            return true;
                        }
                    } catch (Exception e) {
                        return false;
                    }
                }
            }
            clazz = clazz.getSuperclass();
        } while (clazz != null && !Instrumentation.class.equals(clazz));
        return false;
    }

    private void checkHCallback() {
        HookManager.get().checkEnv(HCallbackProxy.class);
    }

    private void checkActivity(Activity activity) {
        HackAppUtils.enableQQLogOutput(activity.getPackageName(), activity.getClassLoader());
        checkHCallback();
        HookManager.get().checkEnv(IActivityClientProxy.class);
        ActivityInfo info = BRActivity.get(activity).mActivityInfo();
        Log.i(TAG, "Activity onCreate: " + activity.getClass().getName()
                + " orientation=" + (info != null ? info.screenOrientation : -1));
        ContextCompat.fix(activity);
        if (info != null && info.theme != 0) {
            activity.getTheme().applyStyle(info.theme, true);
        }
        ActivityCompat.fix(activity);
        if (info != null) {
            ActivityManagerCompat.setActivityOrientation(activity, info.screenOrientation);
        }
    }

    /**
     * Starts the PairIP VM payload without running the license/signature stub.
     * Setting the context first keeps VMRunner from calling InitContextProvider,
     * which would replace ActivityThread.mInstrumentation with a plain
     * Instrumentation.
     */
    private static void startPairIpVm(ClassLoader cl, Context context) {
        try {
            Class<?> vmRunner = Class.forName("com.pairip.VMRunner", true, cl);
            Method setContext = vmRunner.getDeclaredMethod("setContext", Context.class);
            setContext.setAccessible(true);
            setContext.invoke(null, context);
            Class<?> launcher = Class.forName("com.pairip.StartupLauncher", true, cl);
            Method launch = launcher.getDeclaredMethod("launch");
            launch.setAccessible(true);
            launch.invoke(null);
            Log.i(TAG, "PairIP VM started without license check");
        } catch (Throwable t) {
            Throwable cause = t instanceof InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            Log.w(TAG, "PairIP VM start skipped", cause);
        }
    }

    /**
     * Makes LoadedApk instantiate a plain Application instead of PairIP's
     * license-enforcing wrapper and starts the PairIP VM with the guest context
     * already set. Call after the guest class loader exists and before
     * LoadedApk.makeApplication reads the application class name.
     */
    public static void replacePairIpApplication(ApplicationInfo appInfo, ClassLoader cl, Context context) {
        if (appInfo == null || !PAIRIP_APPLICATION.equals(appInfo.className)) {
            return;
        }
        appInfo.className = "android.app.Application";
        startPairIpVm(cl, context);
        Log.i(TAG, "PairIP application replaced with android.app.Application");
    }

    @Override
    public Application newApplication(ClassLoader cl, String className, Context context) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        ContextCompat.fix(context);

        String appClass = className;
        if (PAIRIP_APPLICATION.equals(className)) {
            startPairIpVm(cl, context);
            appClass = "android.app.Application";
        }
        Application app = base().newApplication(cl, appClass, context);
        if (!appClass.equals(className)) {
            Log.i(TAG, "PairIP application replaced with " + app.getClass().getName());
        }
        return app;
    }

    private static void applyGuestFullscreen(Activity activity) {
        // Service screens such as microG login are normal forms; hiding the
        // system bars there makes the keyboard sit too low.
        if (GmsCore.isGoogleService(activity.getPackageName())) {
            return;
        }
        ActivityCompat.applyFullscreen(activity);
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle, PersistableBundle persistentState) {
        checkActivity(activity);
        super.callActivityOnCreate(activity, icicle, persistentState);
        applyGuestFullscreen(activity);
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle) {
        checkActivity(activity);
        super.callActivityOnCreate(activity, icicle);
        applyGuestFullscreen(activity);
    }

    @Override
    public void callActivityOnResume(Activity activity) {
        super.callActivityOnResume(activity);
        applyGuestFullscreen(activity);
    }

    @Override
    public void callApplicationOnCreate(Application app) {
        checkHCallback();
        super.callApplicationOnCreate(app);
    }

    @Override
    public Activity newActivity(ClassLoader cl, String className, Intent intent) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        return base().newActivity(cl, className, intent);
    }
}
