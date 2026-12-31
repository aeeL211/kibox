package com.pairip;

import android.content.Context;

/**
 * Host stand-in for PairIP's bytecode VM runner. Guest methods replaced by
 * VMRunner.invoke become no-ops; the game logic lives in native IL2CPP code,
 * so the affected Java callbacks are not needed for launch.
 */
public final class VMRunner {
    private static Context context;

    private VMRunner() {
    }

    public static void setContext(Context value) {
        context = value;
    }

    public static Context getContext() {
        return context;
    }

    public static Object invoke(String name, Object[] args) {
        return null;
    }
}
