package top.niunaijun.blackreflection.utils;

import top.niunaijun.blackreflection.annotation.BClass;
import top.niunaijun.blackreflection.annotation.BClassName;
import top.niunaijun.blackreflection.annotation.BClassNameNotProcess;


public class ClassUtil {
    /**
     * Resolves the game class a menu interface points at. Returns null when the
     * name is not on this build, which the caller treats as "feature absent".
     */
    public static Class<?> classReady(Class<?> clazz) {
        BClassNameNotProcess notProcess = clazz.getAnnotation(BClassNameNotProcess.class);
        if (notProcess != null) {
            return classReady(notProcess.value());
        }
        BClass bClass = clazz.getAnnotation(BClass.class);
        if (bClass != null) {
            return bClass.value();
        }
        BClassName bClassName = clazz.getAnnotation(BClassName.class);
        if (bClassName != null) {
            return classReady(bClassName.value());
        }
        return null;
    }

    private static Class<?> classReady(String clazz) {
        try {
            return Class.forName(clazz);
        } catch (ClassNotFoundException ignored) {
        }
        return null;
    }
}
