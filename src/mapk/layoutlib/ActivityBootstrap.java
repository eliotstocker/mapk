package mapk.layoutlib;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityManager_Delegate;
import android.app.Application;
import android.app.FragmentController;
import android.app.IActivityManager;
import android.app.Instrumentation;
import android.app.ITransientNotificationCallback;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.IIntentSender;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.ActivityInfo;
import android.hardware.input.InputManagerGlobal;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.ServiceManager;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class ActivityBootstrap {
    interface ToastHook {
        void onEnqueue(IBinder token, CharSequence text, int duration, ITransientNotificationCallback callback);
        void onCancel(IBinder token);
    }

    private static boolean proxiesInstalled;
    private static volatile String activePackageName = "mapk";
    private static final Map<IBinder, ActivityManager.PendingIntentInfo> INTENT_SENDER_INFO = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<IBinder, Intent> INTENT_SENDER_INTENTS = Collections.synchronizedMap(new WeakHashMap<>());
    private static Object mainThread;
    private static volatile java.util.function.BiConsumer<Intent, Integer> startActivityHook;
    private static volatile java.util.function.Consumer<IBinder> finishActivityHook;
    private static volatile ToastHook toastHook;
    private static Object notificationServiceProxy;

    static final class IntentSenderTarget {
        final Intent intent;
        final int type;
        final String creatorPackage;

        IntentSenderTarget(Intent intent, int type, String creatorPackage) {
            this.intent = intent;
            this.type = type;
            this.creatorPackage = creatorPackage;
        }
    }

    static IntentSenderTarget resolveIntentSender(IntentSender sender) {
        if(sender == null) {
            return null;
        }
        IIntentSender target = sender.getTarget();
        IBinder binder = target != null ? target.asBinder() : null;
        if(binder == null) {
            return null;
        }
        Intent baseIntent = INTENT_SENDER_INTENTS.get(binder);
        if(baseIntent == null) {
            return null;
        }
        ActivityManager.PendingIntentInfo info = INTENT_SENDER_INFO.get(binder);
        int type = info != null ? info.getIntentSenderType() : ActivityManager.INTENT_SENDER_BROADCAST;
        String pkg = info != null ? info.getCreatorPackage() : activePackageName;
        return new IntentSenderTarget(baseIntent, type, pkg);
    }

    static void setStartActivityHook(java.util.function.BiConsumer<Intent, Integer> hook) {
        startActivityHook = hook;
    }

    static void setFinishActivityHook(java.util.function.Consumer<IBinder> hook) {
        finishActivityHook = hook;
    }

    static void setToastHook(ToastHook hook) {
        toastHook = hook;
    }

    private ActivityBootstrap() {
    }

    public static String getActivePackageName() {
        return activePackageName;
    }

    public static KeyCharacterMap loadKeyCharacterMap(int deviceId) {
        //preserve real Generic.kcm for deviceId 0 while falling back when VIRTUAL_KEYBOARD (-1) is absent
        InputManagerGlobal im = InputManagerGlobal.getInstance();
        InputDevice dev = im != null ? im.getInputDevice(deviceId) : null;
        if(dev == null && im != null) {
            dev = im.getInputDevice(KeyCharacterMap.VIRTUAL_KEYBOARD);
        }
        if(dev == null && im != null) {
            dev = im.getInputDevice(KeyCharacterMap.BUILT_IN_KEYBOARD);
        }
        return dev != null ? dev.getKeyCharacterMap() : KeyCharacterMap.obtainEmptyMap(deviceId);
    }

    static void setActivePackageName(String pkg) {
        if(pkg != null && !pkg.isEmpty()) {
            activePackageName = pkg;
        }
    }

    static synchronized void installSystemProxies() {
        if(proxiesInstalled) {
            return;
        }
        try {
            Class<?> accCls = Class.forName("android.app.IActivityClientController");
            Object accProxy = createDefaultProxy(accCls, (method, args) -> {
                String mName = method.getName();
                if("finishActivity".equals(mName) || "finishActivityAffinity".equals(mName)) {
                    IBinder token = (args != null && args.length > 0 && args[0] instanceof IBinder)
                        ? (IBinder) args[0] : null;
                    java.util.function.Consumer<IBinder> hook = finishActivityHook;
                    if(hook != null) {
                        hook.accept(token);
                    }
                    return Boolean.TRUE;
                }
                if("onBackPressed".equals(mName) && args != null) {
                    for(Object arg : args) {
                        if(arg instanceof android.app.IRequestFinishCallback cb) {
                            try {
                                cb.requestFinish();
                            } catch(Throwable ignored) {
                            }
                            break;
                        }
                    }
                    return null;
                }
                return null;
            });

            Class<?> atmCls = Class.forName("android.app.IActivityTaskManager");
            Object atmProxy = createDefaultProxy(atmCls, (method, args) -> {
                if("getActivityClientController".equals(method.getName())) {
                    return accProxy;
                }
                if("startActivity".equals(method.getName()) && args != null) {
                    Intent intent = null;
                    for(Object arg : args) {
                        if(arg instanceof Intent in) {
                            intent = in;
                            break;
                        }
                    }
                    int reqCode = args.length > 7 && args[7] instanceof Integer rc ? rc : -1;
                    java.util.function.BiConsumer<Intent, Integer> hook = startActivityHook;
                    if(intent != null && hook != null) {
                        hook.accept(intent, reqCode);
                    }
                    return 0;
                }
                return null;
            });

            Class<?> activityClientCls = Class.forName("android.app.ActivityClient");
            Object accSingleton = getStaticField(activityClientCls, "INTERFACE_SINGLETON");
            if(accSingleton != null) {
                setField(accSingleton, "mInstance", accProxy);
                setField(accSingleton, "mKnownInstance", accProxy);
            }

            Class<?> atmClass = Class.forName("android.app.ActivityTaskManager");
            Object atmSingleton = getStaticField(atmClass, "IActivityTaskManagerSingleton");
            if(atmSingleton != null) {
                setField(atmSingleton, "mInstance", atmProxy);
            }

            Object notifProxy = getOrCreateNotificationServiceProxy();
            setStaticField(NotificationManager.class, "sService", notifProxy);
            setStaticField(Toast.class, "sService", notifProxy);
            ServiceManager.addService(Context.NOTIFICATION_SERVICE,
                createLocalBinder(new Object[] {notifProxy}));

            Object amProxy = createActivityManagerProxy();
            ActivityManager_Delegate.setService((IActivityManager) amProxy);
            Object amSingleton = getStaticField(ActivityManager.class, "IActivityManagerSingleton");
            if(amSingleton != null) {
                setField(amSingleton, "mInstance", amProxy);
            }

            Class<?> pmCls = Class.forName("android.content.pm.IPackageManager");
            Object pmProxy = createDefaultProxy(pmCls, (method, args) -> {
                String m = method.getName();
                if("getPackagesForUid".equals(m)) {
                    return new String[] {activePackageName};
                }
                if("getNameForUid".equals(m)) {
                    return activePackageName;
                }
                return null;
            });
            setStaticField(Class.forName("android.app.ActivityThread"), "sPackageManager", pmProxy);

            Class<?> appOpsCls = Class.forName("com.android.internal.app.IAppOpsService");
            Object appOpsProxy = createDefaultProxy(appOpsCls, null);
            setStaticField(Class.forName("android.app.AppOpsManager"), "sService", appOpsProxy);
        } catch(Throwable t) {
            System.err.println("[layoutlib] Failed installing activity proxies: " + t.getMessage());
        }
        proxiesInstalled = true;
    }

    static Object createActivityManagerProxy() throws ClassNotFoundException {
        Class<?> senderCls = Class.forName("android.content.IIntentSender");
        Class<?> amCls = Class.forName("android.app.IActivityManager");
        return createDefaultProxy(amCls, (method, args) -> {
            String m = method.getName();
            if("getIntentSenderWithFeature".equals(m) || "getIntentSender".equals(m)) {
                Object[] senderRef = new Object[1];
                IBinder senderBinder = createLocalBinder(senderRef);
                Object senderProxy = createDefaultProxy(senderCls, (sm, sargs) -> {
                    if("asBinder".equals(sm.getName())) {
                        return senderBinder;
                    }
                    return null;
                });
                senderRef[0] = senderProxy;
                int type = args != null && args.length > 0 && args[0] instanceof Integer ? (Integer) args[0] : 2;
                String pkg = args != null && args.length > 1 && args[1] instanceof String ? (String) args[1] : activePackageName;
                boolean withFeature = "getIntentSenderWithFeature".equals(m);
                int intentsIdx = withFeature ? 6 : 5;
                int flagsIdx = withFeature ? 8 : 7;
                int flags = args != null && args.length > flagsIdx && args[flagsIdx] instanceof Integer ? (Integer) args[flagsIdx] : 0;
                boolean immutable = (flags & PendingIntent.FLAG_IMMUTABLE) != 0;
                INTENT_SENDER_INFO.put(senderBinder, new ActivityManager.PendingIntentInfo(pkg, 10000, immutable, type));
                if(args != null && args.length > intentsIdx && args[intentsIdx] instanceof Intent[] intents && intents.length > 0 && intents[0] != null) {
                    INTENT_SENDER_INTENTS.put(senderBinder, intents[0]);
                }
                return senderProxy;
            }
            if("getInfoForIntentSender".equals(m)) {
                IBinder binder = args != null && args.length > 0 && args[0] instanceof IInterface ? ((IInterface) args[0]).asBinder() : null;
                ActivityManager.PendingIntentInfo info = binder != null ? INTENT_SENDER_INFO.get(binder) : null;
                if(info != null) {
                    return info;
                }
                return new ActivityManager.PendingIntentInfo(activePackageName, 10000, true, 2);
            }
            if("isIntentSenderAnActivity".equals(m)) {
                IBinder binder = args != null && args.length > 0 && args[0] instanceof IInterface ? ((IInterface) args[0]).asBinder() : null;
                ActivityManager.PendingIntentInfo info = binder != null ? INTENT_SENDER_INFO.get(binder) : null;
                return info != null && info.getIntentSenderType() == 2;
            }
            if("getIntentForIntentSender".equals(m)) {
                IBinder binder = args != null && args.length > 0 && args[0] instanceof IInterface ? ((IInterface) args[0]).asBinder() : null;
                return binder != null ? INTENT_SENDER_INTENTS.get(binder) : null;
            }
            return null;
        });
    }

    static IBinder createLocalBinder(Object[] ifaceRef) {
        return (IBinder) Proxy.newProxyInstance(
            IBinder.class.getClassLoader(), new Class<?>[] {IBinder.class}, (proxy, method, args) -> {
                String m = method.getName();
                if("equals".equals(m)) {
                    return args != null && args.length > 0 && proxy == args[0];
                }
                if("hashCode".equals(m)) {
                    return System.identityHashCode(proxy);
                }
                if("toString".equals(m)) {
                    return "LocalBinder@" + Integer.toHexString(System.identityHashCode(proxy));
                }
                if("queryLocalInterface".equals(m)) {
                    return ifaceRef[0] instanceof IInterface ? (IInterface) ifaceRef[0] : null;
                }
                if("isBinderAlive".equals(m) || "pingBinder".equals(m) || "transact".equals(m)) {
                    return Boolean.TRUE;
                }
                return null;
            });
    }

    static synchronized Object getOrCreateNotificationServiceProxy() throws ClassNotFoundException {
        if(notificationServiceProxy == null) {
            notificationServiceProxy = createNotificationServiceProxy();
        }
        return notificationServiceProxy;
    }

    static Object createNotificationServiceProxy() throws ClassNotFoundException {
        Class<?> iface = Class.forName("android.app.INotificationManager");
        return createDefaultProxy(iface, (method, args) -> {
            String m = method.getName();
            if("enqueueTextToast".equals(m)) {
                IBinder token = args != null && args.length > 1 && args[1] instanceof IBinder ? (IBinder) args[1] : null;
                CharSequence text = args != null && args.length > 2 && args[2] instanceof CharSequence ? (CharSequence) args[2] : null;
                int duration = args != null && args.length > 3 && args[3] instanceof Integer ? (Integer) args[3] : Toast.LENGTH_SHORT;
                ITransientNotificationCallback cb = args != null && args.length > 6 && args[6] instanceof ITransientNotificationCallback
                    ? (ITransientNotificationCallback) args[6] : null;
                if(text != null) {
                    System.out.println("[Toast] " + text);
                    ToastHook hook = toastHook;
                    if(hook != null) {
                        hook.onEnqueue(token, text, duration, cb);
                    }
                }
                return Boolean.TRUE;
            }
            if("enqueueToast".equals(m)) {
                IBinder token = args != null && args.length > 1 && args[1] instanceof IBinder ? (IBinder) args[1] : null;
                Object tn = args != null && args.length > 2 ? args[2] : null;
                int duration = args != null && args.length > 3 && args[3] instanceof Integer ? (Integer) args[3] : Toast.LENGTH_SHORT;
                String text = extractToastText(tn);
                if(text != null && text.length() > 0) {
                    System.out.println("[Toast] " + text);
                    ToastHook hook = toastHook;
                    if(hook != null) {
                        hook.onEnqueue(token, text, duration, null);
                    }
                }
                return Boolean.TRUE;
            }
            if("cancelToast".equals(m)) {
                IBinder token = args != null && args.length > 1 && args[1] instanceof IBinder ? (IBinder) args[1] : null;
                ToastHook hook = toastHook;
                if(hook != null && token != null) {
                    hook.onCancel(token);
                }
                return null;
            }
            return null;
        });
    }

    private static String extractToastText(Object tn) {
        if(tn == null) {
            return null;
        }
        try {
            Object rawView = getField(tn, "mNextView");
            if(!(rawView instanceof View)) {
                rawView = getField(tn, "mView");
            }
            if(!(rawView instanceof View v)) {
                return null;
            }
            View msg = v.findViewById(android.R.id.message);
            if(msg instanceof TextView tv && tv.getText() != null && tv.getText().length() > 0) {
                return tv.getText().toString();
            }
            StringBuilder sb = new StringBuilder();
            collectTextViews(v, sb);
            String collected = sb.toString().trim();
            return collected.length() > 0 ? collected : null;
        } catch(Throwable ignored) {
            return null;
        }
    }

    private static void collectTextViews(View view, StringBuilder sb) {
        if(view instanceof TextView tv) {
            CharSequence txt = tv.getText();
            if(txt != null && txt.length() > 0) {
                if(sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(txt);
            }
            return;
        }
        if(view instanceof ViewGroup vg) {
            for(int i = 0; i < vg.getChildCount(); i++) {
                collectTextViews(vg.getChildAt(i), sb);
            }
        }
    }

    interface ProxyOverride {
        Object handle(Method method, Object[] args);
    }

    static Object createDefaultProxy(Class<?> iface, ProxyOverride override) {
        return Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[] {iface}, (proxy, method, args) -> {
            String m = method.getName();
            if("equals".equals(m)) {
                return args != null && args.length > 0 && proxy == args[0];
            }
            if("hashCode".equals(m)) {
                return System.identityHashCode(proxy);
            }
            if("toString".equals(m)) {
                return iface.getName() + "Proxy@" + Integer.toHexString(System.identityHashCode(proxy));
            }
            if(override != null) {
                Object custom = override.handle(method, args);
                if(custom != null) {
                    return custom;
                }
            }
            Class<?> rt = method.getReturnType();
            if(rt == boolean.class) {
                return false;
            }
            if(rt == int.class) {
                return 0;
            }
            if(rt == long.class) {
                return 0L;
            }
            if(rt == float.class) {
                return 0.0f;
            }
            if(rt == double.class) {
                return 0.0d;
            }
            if(rt == List.class) {
                return Collections.emptyList();
            }
            if(rt == Map.class) {
                return Collections.emptyMap();
            }
            if("android.content.pm.ParceledListSlice".equals(rt.getName())) {
                try {
                    return rt.getMethod("emptyList").invoke(null);
                } catch(Exception ignored) {
                }
            }
            return null;
        });
    }

    static void attachApplication(Application app, Context base) {
        if(app == null) {
            return;
        }
        try {
            Method attachBase = ContextWrapper.class.getDeclaredMethod("attachBaseContext", Context.class);
            attachBase.setAccessible(true);
            attachBase.invoke(app, base);
        } catch(Exception e) {
            throw new RuntimeException("Failed to attach Application context", e);
        }
    }

    static void attachService(Service svc, Context base, Application app, String className) {
        if(svc == null) {
            return;
        }
        try {
            Object amProxy = createActivityManagerProxy();
            Binder token = new Binder();
            if(app != null) {
                Method attach = Service.class.getMethod("attach", Context.class,
                    Class.forName("android.app.ActivityThread"), String.class,
                    android.os.IBinder.class, Application.class, Object.class);
                attach.invoke(svc, base, null, className, token, app, amProxy);
            } else {
                Method attachBase = ContextWrapper.class.getDeclaredMethod("attachBaseContext", Context.class);
                attachBase.setAccessible(true);
                attachBase.invoke(svc, base);
                setField(svc, "mClassName", className);
                setField(svc, "mToken", token);
                setField(svc, "mActivityManager", amProxy);
            }
        } catch(Exception e) {
            throw new RuntimeException("Failed to attach Service " + className, e);
        }
    }

    static void attachBase(Activity act, Context base) {
        try {
            Method attachBase = ContextWrapper.class.getDeclaredMethod("attachBaseContext", Context.class);
            attachBase.setAccessible(true);
            attachBase.invoke(act, base);
        } catch(Exception e) {
            throw new RuntimeException("Failed to attach base context", e);
        }
    }

    static void attachActivity(Activity act, Context base, Application app, Window window,
            WindowManager wm, Intent intent, ComponentName component, ActivityInfo info,
            CharSequence title, Instrumentation instr, int themeResId) {
        try {
            if(act.getBaseContext() == null) {
                attachBase(act, base);
            }

            setActivityField(act, "mApplication", app);
            setActivityField(act, "mWindow", window);
            setActivityField(act, "mWindowManager", wm);
            setActivityField(act, "mIntent", intent);
            setActivityField(act, "mComponent", component);
            setActivityField(act, "mActivityInfo", info);
            setActivityField(act, "mTitle", title);
            setActivityField(act, "mInstrumentation", instr);
            setActivityField(act, "mUiThread", Thread.currentThread());
            setActivityField(act, "mParent", null);
            setActivityField(act, "mToken", new Binder());
            Object thread = getOrCreateMainThread();
            if(thread != null) {
                setActivityField(act, "mMainThread", thread);
                setField(thread, "mInitialApplication", app);
                setField(thread, "mInstrumentation", instr);
            }

            Object fragments = getActivityField(act, "mFragments");
            if(fragments instanceof FragmentController) {
                ((FragmentController) fragments).attachHost(null);
            }

            window.setWindowManager(wm, null, component != null ? component.getClassName() : null);
            window.setCallback(act);
            if(window.getLayoutInflater() != null) {
                window.getLayoutInflater().setPrivateFactory(act);
            }
            if(themeResId != 0) {
                act.setTheme(themeResId);
            }
            if(window instanceof DroidWindow) {
                ((DroidWindow) window).applyThemeWindowBackground();
            }
        } catch(Exception e) {
            throw new RuntimeException("Failed to attach Activity " + act.getClass().getName(), e);
        }
    }

    static synchronized Object getOrCreateMainThread() {
        if(mainThread != null) {
            return mainThread;
        }
        try {
            Class<?> cls = Class.forName("android.app.ActivityThread");
            Constructor<?> ctor = cls.getDeclaredConstructor();
            ctor.setAccessible(true);
            mainThread = ctor.newInstance();
        } catch(Throwable t) {
            System.err.println("[layoutlib] Failed creating ActivityThread: " + t.getMessage());
        }
        return mainThread;
    }

    static void deliverActivityResult(Activity act, int requestCode, int resultCode, Intent data) {
        if(act == null) {
            return;
        }
        try {
            setActivityField(act, "mStartedActivity", false);
            Method m = Activity.class.getDeclaredMethod("onActivityResult", int.class, int.class, Intent.class);
            m.setAccessible(true);
            m.invoke(act, requestCode, resultCode, data);
        } catch(Throwable t) {
            t.printStackTrace(System.err);
        }
    }

    static void performCreate(Instrumentation instr, Activity act, Bundle state) {
        instr.callActivityOnCreate(act, state);
    }

    static void performStart(Instrumentation instr, Activity act) {
        invokeActivityMethod(act, "dispatchActivityPreStarted");
        FragmentController fc = getFragments(act);
        if(fc != null) {
            fc.noteStateNotSaved();
            fc.execPendingActions();
        }
        instr.callActivityOnStart(act);
        if(fc != null) {
            fc.dispatchStart();
            fc.reportLoaderStart();
        }
        invokeActivityMethod(act, "dispatchActivityPostStarted");
    }

    static void performPostCreate(Instrumentation instr, Activity act, Bundle state) {
        instr.callActivityOnPostCreate(act, state);
    }

    static void performResume(Instrumentation instr, Activity act) {
        invokeActivityMethod(act, "dispatchActivityPreResumed");
        FragmentController fc = getFragments(act);
        if(fc != null) {
            fc.execPendingActions();
        }
        instr.callActivityOnResume(act);
        if(fc != null) {
            fc.dispatchResume();
            fc.execPendingActions();
        }
        invokeActivityMethod(act, "onPostResume");
        invokeActivityMethod(act, "dispatchActivityPostResumed");
    }

    static void performPause(Instrumentation instr, Activity act) {
        invokeActivityMethod(act, "dispatchActivityPrePaused");
        instr.callActivityOnPause(act);
        invokeActivityMethod(act, "dispatchActivityPostPaused");
    }

    static void performStop(Instrumentation instr, Activity act) {
        FragmentController fc = getFragments(act);
        if(fc != null) {
            fc.doLoaderStop(act.isChangingConfigurations());
        }
        invokeActivityMethod(act, "dispatchActivityPreStopped");
        if(fc != null) {
            fc.dispatchStop();
        }
        instr.callActivityOnStop(act);
        invokeActivityMethod(act, "dispatchActivityPostStopped");
    }

    static void performDestroy(Instrumentation instr, Activity act) {
        invokeActivityMethod(act, "dispatchActivityPreDestroyed");
        instr.callActivityOnDestroy(act);
        invokeActivityMethod(act, "dispatchActivityPostDestroyed");
    }

    static void performSaveInstanceState(Instrumentation instr, Activity act, Bundle outState) {
        if(act == null || outState == null) {
            return;
        }
        try {
            instr.callActivityOnSaveInstanceState(act, outState);
        } catch(Throwable ignored) {
        }
    }

    static Object retainNonConfigurationInstances(Activity act) {
        if(act == null) {
            return null;
        }
        try {
            setActivityField(act, "mChangingConfigurations", true);
            Method m = Activity.class.getDeclaredMethod("retainNonConfigurationInstances");
            m.setAccessible(true);
            return m.invoke(act);
        } catch(Throwable ignored) {
            return null;
        }
    }

    static void setLastNonConfigurationInstances(Activity act, Object nci) {
        if(act == null || nci == null) {
            return;
        }
        try {
            setActivityField(act, "mLastNonConfigurationInstances", nci);
        } catch(Throwable ignored) {
        }
    }

    private static FragmentController getFragments(Activity act) {
        try {
            Object fragments = getActivityField(act, "mFragments");
            if(fragments instanceof FragmentController) {
                return (FragmentController) fragments;
            }
        } catch(Exception ignored) {
        }
        return null;
    }

    private static void invokeActivityMethod(Activity act, String name) {
        try {
            Method m = Activity.class.getDeclaredMethod(name);
            m.setAccessible(true);
            m.invoke(act);
        } catch(Exception e) {
            Throwable cause = e.getCause();
            if(cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if(cause instanceof Error) {
                throw (Error) cause;
            }
            throw new RuntimeException("Failed calling Activity." + name, e);
        }
    }

    private static Field findField(Class<?> cls, String name) {
        for(Class<?> cur = cls; cur != null; cur = cur.getSuperclass()) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch(NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    static void setField(Object target, String name, Object value) throws IllegalAccessException {
        Field f = findField(target.getClass(), name);
        if(f != null) {
            f.set(target, value);
        }
    }

    static void setStaticField(Class<?> cls, String name, Object value) throws IllegalAccessException {
        Field f = findField(cls, name);
        if(f != null) {
            f.set(null, value);
        }
    }

    private static void setActivityField(Activity act, String name, Object value) throws IllegalAccessException {
        try {
            Field f = Activity.class.getDeclaredField(name);
            f.setAccessible(true);
            f.set(act, value);
        } catch(NoSuchFieldException ignored) {
        }
    }

    private static Object getActivityField(Activity act, String name) throws IllegalAccessException {
        try {
            Field f = Activity.class.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(act);
        } catch(NoSuchFieldException ignored) {
            return null;
        }
    }

    static Object getStaticField(Class<?> cls, String name) throws IllegalAccessException {
        Field f = findField(cls, name);
        return f != null ? f.get(null) : null;
    }

    private static Object getField(Object target, String name) throws IllegalAccessException {
        Field f = findField(target.getClass(), name);
        return f != null ? f.get(target) : null;
    }
}
