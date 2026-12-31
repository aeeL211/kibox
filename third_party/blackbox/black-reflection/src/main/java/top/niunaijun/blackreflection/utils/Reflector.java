package top.niunaijun.blackreflection.utils;



import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

public class Reflector {
    public static final String LOG_TAG ="Reflector";
    
    protected Class<?> mType;
    protected Object mCaller;
    protected Constructor<?> mConstructor;
    protected Field mField;
    protected Method mMethod;
    
    
    public static Reflector on(String name) throws Exception {
        return on(name, true, Reflector.class.getClassLoader());
    }
    
    public static Reflector on(String name, boolean initialize) throws Exception {
        return on(name, initialize, Reflector.class.getClassLoader());
    }
    
    public static Reflector on(String name, boolean initialize, ClassLoader loader) throws Exception {
        try {
            return on(Class.forName(name, initialize, loader));
        } catch (Throwable e) {
            throw new Exception("Class not found: " + name, e);
        }
    }
    
    public static Reflector on(Class<?> type) {
        Reflector reflector = new Reflector();
        reflector.mType = type;
        return reflector;
    }
    
    public static Reflector with(Object caller) throws Exception {
        return on(caller.getClass()).bind(caller);
    }
    
    protected Reflector() {
    
    }
    
    public Reflector constructor(Class<?>... parameterTypes) throws Exception {
        try {
            mConstructor = mType.getDeclaredConstructor(parameterTypes);
            mConstructor.setAccessible(true);
            mField = null;
            mMethod = null;
            return this;
        } catch (Throwable e) {
            throw new Exception("Constructor not found on " + mType, e);
        }
    }
    
    @SuppressWarnings("unchecked")
    public <R> R newInstance(Object... initargs) throws Exception {
        if (mConstructor == null) {
            throw new Exception("Constructor was null!");
        }
        try {
            return (R) mConstructor.newInstance(initargs);
        } catch (InvocationTargetException e) {
            throw new Exception("Constructor threw: " + mType, e.getTargetException());
        } catch (Throwable e) {
            throw new Exception("Constructor failed: " + mType, e);
        }
    }
    
    protected Object checked(Object caller) throws Exception {
        if (caller == null || mType.isInstance(caller)) {
            return caller;
        }
        throw new Exception("Caller [" + caller + "] is not a instance of type [" + mType + "]!");
    }
    
    protected void check(Object caller, Member member, String name) throws Exception {
        if (member == null) {
            throw new Exception(name + " was null!");
        }
        if (caller == null && !Modifier.isStatic(member.getModifiers())) {
            throw new Exception("Need a caller!");
        }
        checked(caller);
    }
    
    public Reflector bind(Object caller) throws Exception {
        mCaller = checked(caller);
        return this;
    }
    
    public Reflector unbind() {
        mCaller = null;
        return this;
    }
    
    public Reflector field(String name) throws Exception {
        try {
            mField = findField(name);
            mField.setAccessible(true);
            mConstructor = null;
            mMethod = null;
            return this;
        } catch (Throwable e) {
            throw new Exception("Field not found: " + name, e);
        }
    }

    public Field getField() {
        return mField;
    }

    protected Field findField(String name) throws NoSuchFieldException {
        try {
            return mType.getField(name);
        } catch (NoSuchFieldException e) {
            for (Class<?> cls = mType; cls != null; cls = cls.getSuperclass()) {
                try {
                    return cls.getDeclaredField(name);
                } catch (NoSuchFieldException ex) {
                    
                }
            }
            throw e;
        }
    }
    
    @SuppressWarnings("unchecked")
    public <R> R get() throws Exception {
        return get(mCaller);
    }
    
    @SuppressWarnings("unchecked")
    public <R> R get(Object caller) throws Exception {
        check(caller, mField, "Field");
        try {
            return (R) mField.get(caller);
        } catch (Throwable e) {
            throw new Exception("Field read failed: " + mField, e);
        }
    }
    
    public Reflector set(Object value) throws Exception {
        return set(mCaller, value);
    }
    
    public Reflector set(Object caller, Object value) throws Exception {
        check(caller, mField, "Field");
        try {
            mField.set(caller, value);
            return this;
        } catch (Throwable e) {
            throw new Exception("Field write failed: " + mField, e);
        }
    }
    
    public Reflector method(String name, Class<?>... parameterTypes) throws Exception {
        try {
            mMethod = findMethod(name, parameterTypes);
            mMethod.setAccessible(true);
            mConstructor = null;
            mField = null;
            return this;
        } catch (NoSuchMethodException e) {
            throw new Exception("Method not found: " + name, e);
        }
    }

    public Method getMethod() {
        return mMethod;
    }

    protected Method findMethod(String name, Class<?>... parameterTypes) throws NoSuchMethodException {
        try {
            return mType.getMethod(name, parameterTypes);
        } catch (NoSuchMethodException e) {
            for (Class<?> cls = mType; cls != null; cls = cls.getSuperclass()) {
                try {
                    return cls.getDeclaredMethod(name, parameterTypes);
                } catch (NoSuchMethodException ex) {
                    
                }
            }
            throw e;
        }
    }
    
    public <R> R call(Object... args) throws Exception {
        return callByCaller(mCaller, args);
    }
    
    @SuppressWarnings("unchecked")
    public <R> R callByCaller(Object caller, Object... args) throws Exception {
        check(caller, mMethod, "Method");
        try {
            return (R) mMethod.invoke(caller, args);
        } catch (InvocationTargetException e) {
            throw new Exception("Method threw: " + mMethod, e.getTargetException());
        } catch (Throwable e) {
            throw new Exception("Method failed: " + mMethod, e);
        }
    }
    
    public static class QuietReflector extends Reflector {

        protected Throwable mIgnored;

        /** One reflective step that may fail; the failure is recorded, not thrown. */
        @FunctionalInterface
        private interface Attempt<R> {
            R run() throws Exception;
        }

        public static QuietReflector on(String name) {
            return on(name, true, QuietReflector.class.getClassLoader());
        }

        public static QuietReflector on(String name, boolean initialize) {
            return on(name, initialize, QuietReflector.class.getClassLoader());
        }

        public static QuietReflector on(String name, boolean initialize, ClassLoader loader) {
            try {
                return on(Class.forName(name, initialize, loader), null);
            } catch (Throwable e) {
                return on((Class<?>) null, e);
            }
        }

        public static QuietReflector on(Class<?> type) {
            return on(type, (type == null) ? new Exception("Type was null!") : null);
        }

        private static QuietReflector on(Class<?> type, Throwable ignored) {
            QuietReflector reflector = new QuietReflector();
            reflector.mType = type;
            reflector.mIgnored = ignored;
            return reflector;
        }

        public static QuietReflector with(Object caller) {
            if (caller == null) {
                return on((Class<?>) null);
            }
            return on(caller.getClass()).bind(caller);
        }

        protected QuietReflector() {

        }

        public Throwable getIgnored() {
            return mIgnored;
        }

        protected boolean skip() {
            return skipAlways() || mIgnored != null;
        }

        protected boolean skipAlways() {
            return mType == null;
        }

        /**
         * Runs one step unless it is already known to be unusable. The first
         * error is kept so {@link #getIgnored()} can explain the failure, and a
         * later step clears it when it succeeds.
         */
        private <R> R attempt(boolean skip, Attempt<R> action, R fallback) {
            if (skip) {
                return fallback;
            }
            mIgnored = null;
            try {
                return action.run();
            } catch (Throwable e) {
                mIgnored = e;
                return fallback;
            }
        }

        @Override
        public QuietReflector constructor(Class<?>... parameterTypes) {
            attempt(skipAlways(), () -> super.constructor(parameterTypes), null);
            return this;
        }

        @Override
        public <R> R newInstance(Object... initargs) {
            return attempt(skip(), () -> super.newInstance(initargs), null);
        }

        @Override
        public QuietReflector bind(Object obj) {
            attempt(skipAlways(), () -> super.bind(obj), null);
            return this;
        }

        @Override
        public QuietReflector unbind() {
            super.unbind();
            return this;
        }

        @Override
        public QuietReflector field(String name) {
            attempt(skipAlways(), () -> super.field(name), null);
            return this;
        }

        @Override
        public <R> R get() {
            return attempt(skip(), () -> super.get(), null);
        }

        @Override
        public <R> R get(Object caller) {
            return attempt(skip(), () -> super.get(caller), null);
        }

        @Override
        public QuietReflector set(Object value) {
            attempt(skip(), () -> super.set(value), null);
            return this;
        }

        @Override
        public QuietReflector set(Object caller, Object value) {
            attempt(skip(), () -> super.set(caller, value), null);
            return this;
        }

        @Override
        public QuietReflector method(String name, Class<?>... parameterTypes) {
            attempt(skipAlways(), () -> super.method(name, parameterTypes), null);
            return this;
        }

        @Override
        public <R> R call(Object... args) {
            return attempt(skip(), () -> super.call(args), null);
        }

        @Override
        public <R> R callByCaller(Object caller, Object... args) {
            return attempt(skip(), () -> super.callByCaller(caller, args), null);
        }
    }
}
