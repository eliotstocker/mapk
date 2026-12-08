package mapk.layoutlib;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.JobSchedulerImpl;
import android.app.NotificationManager;
import android.app.UiModeManager;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetManager;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.pm.ParceledListSlice;
import android.content.pm.ShortcutManager;
import android.content.pm.UserInfo;
import android.content.res.Configuration;
import android.hardware.HardwareBuffer;
import android.hardware.Sensor;
import android.hardware.SensorAdditionalInfo;
import android.hardware.SensorDirectChannel;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.TriggerEventListener;
import android.location.ILocationCallback;
import android.location.ILocationListener;
import android.location.ILocationManager;
import android.location.Location;
import android.location.LocationManager;
import android.location.provider.ProviderProperties;
import android.media.AudioManager;
import android.media.AudioRoutesInfo;
import android.media.MediaFrameworkPlatformInitializer;
import android.media.MediaRouter;
import android.media.MediaRouterClientState;
import android.media.MediaServiceManager;
import android.media.session.MediaSessionManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.os.BatteryManager;
import android.os.BatteryProperty;
import android.os.DeviceIdleManager;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.MemoryFile;
import android.os.PowerExemptionManager;
import android.os.PowerManager;
import android.os.Process;
import android.os.ServiceManager;
import android.os.UserManager;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.os.storage.VolumeInfo;
import android.telephony.TelephonyManager;
import mapk.runtime.MacSystemBridge;
import java.io.File;
import java.lang.reflect.Constructor;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

final class DroidSystemServices {
    private static final Set<String> SUPPORTED_NAMES = new HashSet<>();

    static {
        SUPPORTED_NAMES.add(Context.SHORTCUT_SERVICE);
        SUPPORTED_NAMES.add(Context.NOTIFICATION_SERVICE);
        SUPPORTED_NAMES.add(Context.AUDIO_SERVICE);
        SUPPORTED_NAMES.add(Context.ACTIVITY_SERVICE);
        SUPPORTED_NAMES.add(Context.UI_MODE_SERVICE);
        SUPPORTED_NAMES.add(Context.STORAGE_SERVICE);
        SUPPORTED_NAMES.add(Context.CONNECTIVITY_SERVICE);
        SUPPORTED_NAMES.add(Context.APP_OPS_SERVICE);
        SUPPORTED_NAMES.add(Context.ALARM_SERVICE);
        SUPPORTED_NAMES.add(Context.MEDIA_SESSION_SERVICE);
        SUPPORTED_NAMES.add(Context.POWER_SERVICE);
        SUPPORTED_NAMES.add(Context.APPWIDGET_SERVICE);
        SUPPORTED_NAMES.add(Context.JOB_SCHEDULER_SERVICE);
        SUPPORTED_NAMES.add(Context.BLUETOOTH_SERVICE);
        SUPPORTED_NAMES.add(Context.MEDIA_ROUTER_SERVICE);
        SUPPORTED_NAMES.add(Context.DEVICE_IDLE_CONTROLLER);
        SUPPORTED_NAMES.add(Context.POWER_EXEMPTION_SERVICE);
        SUPPORTED_NAMES.add(Context.USER_SERVICE);
        SUPPORTED_NAMES.add(Context.BATTERY_SERVICE);
        SUPPORTED_NAMES.add(Context.SENSOR_SERVICE);
        SUPPORTED_NAMES.add(Context.ACCOUNT_SERVICE);
        SUPPORTED_NAMES.add(Context.TELEPHONY_SERVICE);
        SUPPORTED_NAMES.add(Context.LOCATION_SERVICE);
    }

    private final LayoutlibRuntime runtime;
    private final Map<String, Object> cache = new HashMap<>();

    DroidSystemServices(LayoutlibRuntime runtime) {
        this.runtime = runtime;
    }

    boolean handles(String name) {
        return name != null && SUPPORTED_NAMES.contains(name);
    }

    static File resolveMediaRoot() {
        String configured = System.getProperty("mapk.media.dir");
        if(configured != null && !configured.isEmpty()) {
            File dir = new File(configured);
            if(dir.isDirectory()) {
                return dir;
            }
        }
        File home = new File(System.getProperty("user.home"));
        File music = new File(home, "Music");
        return music.isDirectory() ? music : home;
    }

    synchronized Object get(Context ctx, String name) {
        if(!handles(name)) {
            return null;
        }
        if(cache.containsKey(name)) {
            return cache.get(name);
        }
        Object created = createService(runtime, ctx, name);
        if(created != null) {
            cache.put(name, created);
        }
        return created;
    }

    private static Object createService(LayoutlibRuntime runtime, Context ctx, String name) {
        try {
            switch(name) {
                case Context.SHORTCUT_SERVICE: {
                    Class<?> iface = Class.forName("android.content.pm.IShortcutService");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        String m = method.getName();
                        if("addDynamicShortcuts".equals(m) || "setDynamicShortcuts".equals(m)
                                || "pushDynamicShortcut".equals(m) || "updateShortcuts".equals(m)) {
                            return Boolean.TRUE;
                        }
                        if("getMaxShortcutCountPerActivity".equals(m)) {
                            return 5;
                        }
                        return null;
                    });
                    Constructor<?> ctor = ShortcutManager.class.getDeclaredConstructor(Context.class, iface);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx, proxy);
                }
                case Context.NOTIFICATION_SERVICE: {
                    Object proxy = ActivityBootstrap.getOrCreateNotificationServiceProxy();
                    ActivityBootstrap.setStaticField(NotificationManager.class, "sService", proxy);
                    Constructor<NotificationManager> ctor = NotificationManager.class.getDeclaredConstructor(Context.class);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx);
                }
                case Context.AUDIO_SERVICE: {
                    try {
                        Class<?> iface = Class.forName("android.media.IAudioService");
                        Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                            String m = method.getName();
                            if("trackPlayer".equals(m)) {
                                return 1;
                            }
                            if("startWatchingRoutes".equals(m)) {
                                return new AudioRoutesInfo();
                            }
                            return null;
                        });
                        ActivityBootstrap.setStaticField(AudioManager.class, "sService", proxy);
                        ServiceManager.addService(Context.AUDIO_SERVICE,
                            ActivityBootstrap.createLocalBinder(new Object[] {proxy}));
                    } catch(Throwable ignored) {
                    }
                    Constructor<AudioManager> ctor = AudioManager.class.getDeclaredConstructor(Context.class);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx);
                }
                case Context.ACTIVITY_SERVICE: {
                    Object proxy = ActivityBootstrap.createActivityManagerProxy();
                    Object singleton = ActivityBootstrap.getStaticField(ActivityManager.class, "IActivityManagerSingleton");
                    if(singleton != null) {
                        ActivityBootstrap.setField(singleton, "mInstance", proxy);
                    }
                    Constructor<ActivityManager> ctor = ActivityManager.class.getDeclaredConstructor(Context.class, Handler.class);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx, new Handler(Looper.getMainLooper()));
                }
                case Context.UI_MODE_SERVICE: {
                    Class<?> iface = Class.forName("android.app.IUiModeManager");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        String m = method.getName();
                        if("getNightMode".equals(m)) {
                            return (runtime != null && runtime.isDarkMode())
                                ? UiModeManager.MODE_NIGHT_YES
                                : UiModeManager.MODE_NIGHT_NO;
                        }
                        if("getCurrentModeType".equals(m)) {
                            return (runtime != null && runtime.isTvApp())
                                ? Configuration.UI_MODE_TYPE_TELEVISION
                                : Configuration.UI_MODE_TYPE_NORMAL;
                        }
                        if("setApplicationNightMode".equals(m) && args != null && args.length > 0
                                && args[0] instanceof Integer mode && runtime != null) {
                            if(mode == UiModeManager.MODE_NIGHT_YES) {
                                runtime.setDarkMode(true);
                            } else if(mode == UiModeManager.MODE_NIGHT_NO) {
                                runtime.setDarkMode(false);
                            } else if(mode == UiModeManager.MODE_NIGHT_AUTO) {
                                runtime.setDarkMode(MacSystemBridge.isDarkMode());
                            }
                        }
                        return null;
                    });
                    ServiceManager.addService(Context.UI_MODE_SERVICE, ActivityBootstrap.createLocalBinder(new Object[] {proxy}));
                    Constructor<UiModeManager> ctor = UiModeManager.class.getDeclaredConstructor(Context.class);
                    ctor.setAccessible(true);
                    UiModeManager mgr = ctor.newInstance(ctx);
                    ActivityBootstrap.setField(mgr, "mService", proxy);
                    return mgr;
                }
                case Context.STORAGE_SERVICE: {
                    Class<?> iface = Class.forName("android.os.storage.IStorageManager");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        String m = method.getName();
                        if("getVolumeList".equals(m)) {
                            File root = resolveMediaRoot();
                            StorageVolume primary = new StorageVolume(
                                "emulated;0", root, root, "Internal shared storage",
                                true, false, true, false, false, 0L,
                                Process.myUserHandle(), null, "emulated", Environment.MEDIA_MOUNTED);
                            return new StorageVolume[] {primary};
                        }
                        if("getVolumes".equals(m)) {
                            VolumeInfo vol = new VolumeInfo(
                                VolumeInfo.ID_PRIVATE_INTERNAL, VolumeInfo.TYPE_PRIVATE, null, null);
                            vol.path = "/";
                            vol.internalPath = "/";
                            vol.state = VolumeInfo.STATE_MOUNTED;
                            return new VolumeInfo[] {vol};
                        }
                        if("getAllocatableBytes".equals(m)) {
                            return Math.max(1024L * 1024L * 1024L, resolveMediaRoot().getUsableSpace());
                        }
                        if("getCacheQuotaBytes".equals(m)) {
                            return 256L * 1024L * 1024L;
                        }
                        if("getCacheSizeBytes".equals(m)) {
                            return 0L;
                        }
                        if("allocateBytes".equals(m)) {
                            return null;
                        }
                        return null;
                    });
                    ActivityBootstrap.setStaticField(StorageManager.class, "sStorageManager", proxy);
                    ServiceManager.addService("mount", ActivityBootstrap.createLocalBinder(new Object[] {proxy}));
                    try {
                        StorageManager.invalidateVolumeListCache();
                    } catch(Throwable ignored) {
                    }
                    Constructor<StorageManager> ctor = StorageManager.class.getDeclaredConstructor(Context.class, Looper.class);
                    ctor.setAccessible(true);
                    StorageManager mgr = ctor.newInstance(ctx, Looper.getMainLooper());
                    ActivityBootstrap.setField(mgr, "mStorageManager", proxy);
                    return mgr;
                }
                case Context.CONNECTIVITY_SERVICE: {
                    Network activeNet = new Network(100);
                    NetworkCapabilities caps = new NetworkCapabilities()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
                    @SuppressWarnings("deprecation")
                    NetworkInfo netInfo = new NetworkInfo(-1, 0, "WIFI", "");
                    netInfo.setIsAvailable(true);
                    netInfo.setDetailedState(NetworkInfo.DetailedState.CONNECTED, null, null);
                    Class<?> iface = Class.forName("android.net.IConnectivityManager");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        String m = method.getName();
                        if("getActiveNetwork".equals(m) || "getActiveNetworkForUid".equals(m)
                                || "getNetworkForType".equals(m)) {
                            return activeNet;
                        }
                        if("getAllNetworks".equals(m)) {
                            return new Network[] {activeNet};
                        }
                        if("getNetworkCapabilities".equals(m)
                                || "getRedactedNetworkCapabilitiesForPackage".equals(m)) {
                            return caps;
                        }
                        if("getDefaultNetworkCapabilitiesForUser".equals(m)) {
                            return new NetworkCapabilities[] {caps};
                        }
                        if("getActiveNetworkInfo".equals(m) || "getActiveNetworkInfoForUid".equals(m)
                                || "getNetworkInfo".equals(m) || "getNetworkInfoForUid".equals(m)) {
                            return netInfo;
                        }
                        if("getAllNetworkInfo".equals(m)) {
                            return new NetworkInfo[] {netInfo};
                        }
                        if("isNetworkSupported".equals(m)) {
                            return Boolean.TRUE;
                        }
                        if("isActiveNetworkMetered".equals(m)) {
                            return Boolean.FALSE;
                        }
                        return null;
                    });
                    Constructor<?> ctor = ConnectivityManager.class.getDeclaredConstructor(Context.class, iface);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx, proxy);
                }
                case Context.TELEPHONY_SERVICE:
                    return new DroidTelephonyManager(ctx);
                case Context.APP_OPS_SERVICE: {
                    Class<?> iface = Class.forName("com.android.internal.app.IAppOpsService");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, null);
                    Constructor<?> ctor = AppOpsManager.class.getDeclaredConstructor(Context.class, iface);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx, proxy);
                }
                case Context.ALARM_SERVICE: {
                    Class<?> iface = Class.forName("android.app.IAlarmManager");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        String m = method.getName();
                        if("canScheduleExactAlarms".equals(m) || "hasScheduleExactAlarm".equals(m)) {
                            return Boolean.TRUE;
                        }
                        return null;
                    });
                    Constructor<?> ctor = AlarmManager.class.getDeclaredConstructor(iface, Context.class);
                    ctor.setAccessible(true);
                    return ctor.newInstance(proxy, ctx);
                }
                case Context.MEDIA_SESSION_SERVICE: {
                    Class<?> ctrlIface = Class.forName("android.media.session.ISessionController");
                    Object[] ctrlRef = new Object[1];
                    IBinder ctrlBinder = ActivityBootstrap.createLocalBinder(ctrlRef);
                    Object ctrlProxy = ActivityBootstrap.createDefaultProxy(ctrlIface, (method, args) -> {
                        String m = method.getName();
                        if("asBinder".equals(m)) {
                            return ctrlBinder;
                        }
                        if("getPackageName".equals(m)) {
                            return ctx.getPackageName();
                        }
                        if("getTag".equals(m)) {
                            return "mapk";
                        }
                        if("getSessionInfo".equals(m)) {
                            return new android.os.Bundle();
                        }
                        return null;
                    });
                    ctrlRef[0] = ctrlProxy;

                    Class<?> sessIface = Class.forName("android.media.session.ISession");
                    Object[] sessRef = new Object[1];
                    IBinder sessBinder = ActivityBootstrap.createLocalBinder(sessRef);
                    Object sessProxy = ActivityBootstrap.createDefaultProxy(sessIface, (method, args) -> {
                        String m = method.getName();
                        if("getController".equals(m)) {
                            return ctrlProxy;
                        }
                        if("getBinderForSetQueue".equals(m) || "asBinder".equals(m)) {
                            return sessBinder;
                        }
                        return null;
                    });
                    sessRef[0] = sessProxy;

                    Class<?> iface = Class.forName("android.media.session.ISessionManager");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        String m = method.getName();
                        if("createSession".equals(m)) {
                            return sessProxy;
                        }
                        if("isTrusted".equals(m)) {
                            return Boolean.TRUE;
                        }
                        return null;
                    });
                    if(MediaFrameworkPlatformInitializer.getMediaServiceManager() == null) {
                        MediaFrameworkPlatformInitializer.setMediaServiceManager(new MediaServiceManager());
                    }
                    ServiceManager.addService(Context.MEDIA_SESSION_SERVICE, ActivityBootstrap.createLocalBinder(new Object[] {proxy}));
                    Constructor<MediaSessionManager> ctor = MediaSessionManager.class.getDeclaredConstructor(Context.class);
                    ctor.setAccessible(true);
                    MediaSessionManager mgr = ctor.newInstance(ctx);
                    ActivityBootstrap.setField(mgr, "mService", proxy);
                    return mgr;
                }
                case Context.POWER_SERVICE: {
                    Class<?> pmIface = Class.forName("android.os.IPowerManager");
                    Class<?> thIface = Class.forName("android.os.IThermalService");
                    Object pmProxy = ActivityBootstrap.createDefaultProxy(pmIface, null);
                    Object thProxy = ActivityBootstrap.createDefaultProxy(thIface, null);
                    Constructor<PowerManager> ctor = PowerManager.class.getDeclaredConstructor(
                        Context.class, pmIface, thIface, Handler.class);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx, pmProxy, thProxy, new Handler(Looper.getMainLooper()));
                }
                case Context.APPWIDGET_SERVICE: {
                    Class<?> iface = Class.forName("com.android.internal.appwidget.IAppWidgetService");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        Class<?> rt = method.getReturnType();
                        if(rt == int[].class) {
                            return new int[0];
                        }
                        if(rt == ParceledListSlice.class) {
                            return ParceledListSlice.emptyList();
                        }
                        if(rt == android.os.Bundle.class) {
                            return new android.os.Bundle();
                        }
                        if(rt == List.class) {
                            return Collections.emptyList();
                        }
                        return null;
                    });
                    Constructor<AppWidgetManager> ctor = AppWidgetManager.class.getDeclaredConstructor(
                        Context.class, iface);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx, proxy);
                }
                case Context.JOB_SCHEDULER_SERVICE: {
                    Class<?> iface = Class.forName("android.app.job.IJobScheduler");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        String m = method.getName();
                        if("schedule".equals(m) || "enqueue".equals(m) || "scheduleAsPackage".equals(m)) {
                            return JobScheduler.RESULT_SUCCESS;
                        }
                        if("getAllPendingJobsInNamespace".equals(m)) {
                            return ParceledListSlice.emptyList();
                        }
                        if("getAllPendingJobs".equals(m)) {
                            return java.util.Collections.emptyMap();
                        }
                        return null;
                    });
                    Constructor<JobSchedulerImpl> ctor = JobSchedulerImpl.class.getDeclaredConstructor(
                        Context.class, iface);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx, proxy);
                }
                case Context.BLUETOOTH_SERVICE:
                    return new BluetoothManager(ctx);
                case Context.MEDIA_ROUTER_SERVICE: {
                    Class<?> iface = Class.forName("android.media.IMediaRouterService");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        if("getState".equals(method.getName())) {
                            return new MediaRouterClientState();
                        }
                        return null;
                    });
                    ServiceManager.addService(Context.MEDIA_ROUTER_SERVICE,
                        ActivityBootstrap.createLocalBinder(new Object[] {proxy}));
                    Constructor<MediaRouter> ctor = MediaRouter.class.getDeclaredConstructor(Context.class);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx);
                }
                case Context.DEVICE_IDLE_CONTROLLER: {
                    Class<?> iface = Class.forName("android.os.IDeviceIdleController");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        String m = method.getName();
                        if("isPowerSaveWhitelistApp".equals(m)
                                || "isPowerSaveWhitelistExceptIdleApp".equals(m)) {
                            return Boolean.TRUE;
                        }
                        return null;
                    });
                    Constructor<DeviceIdleManager> ctor = DeviceIdleManager.class.getDeclaredConstructor(
                        Context.class, iface);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx, proxy);
                }
                case Context.POWER_EXEMPTION_SERVICE: {
                    Constructor<PowerExemptionManager> ctor = PowerExemptionManager.class.getDeclaredConstructor(
                        Context.class);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx);
                }
                case Context.USER_SERVICE: {
                    UserInfo owner = new UserInfo(0, "Owner",
                        UserInfo.FLAG_PRIMARY | UserInfo.FLAG_ADMIN | UserInfo.FLAG_INITIALIZED);
                    Class<?> iface = Class.forName("android.os.IUserManager");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        String m = method.getName();
                        if("isUserUnlocked".equals(m) || "isUserUnlockingOrUnlocked".equals(m)
                                || "isUserRunning".equals(m) || "isUserRunningAndUnlocked".equals(m)) {
                            return Boolean.TRUE;
                        }
                        if("getUserInfo".equals(m)) {
                            return owner;
                        }
                        if("getUsers".equals(m) || "getProfiles".equals(m)) {
                            return Collections.singletonList(owner);
                        }
                        if("getProfileIds".equals(m) || "getProfileIdsWithDisabled".equals(m)
                                || "getEnabledProfileIds".equals(m)) {
                            return new int[] {0};
                        }
                        return null;
                    });
                    ServiceManager.addService(Context.USER_SERVICE,
                        ActivityBootstrap.createLocalBinder(new Object[] {proxy}));
                    try {
                        UserManager.invalidateIsUserUnlockedCache();
                    } catch(Throwable ignored) {
                    }
                    Constructor<UserManager> ctor = UserManager.class.getDeclaredConstructor(
                        Context.class, iface);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx, proxy);
                }
                case Context.BATTERY_SERVICE: {
                    Class<?> statsIface = Class.forName("com.android.internal.app.IBatteryStats");
                    Object statsProxy = ActivityBootstrap.createDefaultProxy(statsIface, (method, args) -> {
                        String m = method.getName();
                        if("isCharging".equals(m)) {
                            return Boolean.TRUE;
                        }
                        if("computeBatteryTimeRemaining".equals(m)) {
                            return -1L;
                        }
                        if("computeChargeTimeRemaining".equals(m)) {
                            return 0L;
                        }
                        return null;
                    });
                    Class<?> regIface = Class.forName("android.os.IBatteryPropertiesRegistrar");
                    Object regProxy = ActivityBootstrap.createDefaultProxy(regIface, (method, args) -> {
                        if("getProperty".equals(method.getName()) && args != null && args.length >= 2
                                && args[0] instanceof Integer propId && args[1] instanceof BatteryProperty prop) {
                            long val;
                            switch(propId) {
                                case BatteryManager.BATTERY_PROPERTY_CAPACITY:
                                    val = 100L;
                                    break;
                                case BatteryManager.BATTERY_PROPERTY_STATUS:
                                    val = BatteryManager.BATTERY_STATUS_CHARGING;
                                    break;
                                case BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER:
                                    val = 3000000L;
                                    break;
                                case BatteryManager.BATTERY_PROPERTY_CURRENT_NOW:
                                case BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE:
                                    val = 500000L;
                                    break;
                                case BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER:
                                    val = 10000000000L;
                                    break;
                                default:
                                    val = 0L;
                                    break;
                            }
                            prop.setLong(val);
                            return 0;
                        }
                        return null;
                    });
                    ServiceManager.addService("batterystats",
                        ActivityBootstrap.createLocalBinder(new Object[] {statsProxy}));
                    ServiceManager.addService("batteryproperties",
                        ActivityBootstrap.createLocalBinder(new Object[] {regProxy}));
                    Constructor<BatteryManager> ctor = BatteryManager.class.getDeclaredConstructor(
                        Context.class, statsIface, regIface);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx, statsProxy, regProxy);
                }
                case Context.SENSOR_SERVICE:
                    return new DroidSensorManager();
                case Context.ACCOUNT_SERVICE: {
                    Class<?> iface = Class.forName("android.accounts.IAccountManager");
                    Object proxy = ActivityBootstrap.createDefaultProxy(iface, (method, args) -> {
                        String m = method.getName();
                        if("getAccounts".equals(m) || "getAccountsAsUser".equals(m)
                                || "getAccountsForPackage".equals(m)
                                || "getAccountsByTypeForPackage".equals(m)
                                || "getAccountsByType".equals(m)
                                || "getAccountsByTypeAsUser".equals(m)) {
                            return new Account[0];
                        }
                        if("getAuthenticatorTypes".equals(m)) {
                            return new AuthenticatorDescription[0];
                        }
                        return null;
                    });
                    ServiceManager.addService(Context.ACCOUNT_SERVICE,
                        ActivityBootstrap.createLocalBinder(new Object[] {proxy}));
                    Constructor<AccountManager> ctor = AccountManager.class.getDeclaredConstructor(
                        Context.class, iface);
                    ctor.setAccessible(true);
                    return ctor.newInstance(ctx, proxy);
                }
                case Context.LOCATION_SERVICE:
                    return createLocationManager(ctx);
                default:
                    return null;
            }
        } catch(Throwable t) {
            Throwable root = t.getCause() != null ? t.getCause() : t;
            System.err.println("[layoutlib] Failed creating service " + name + ": " + root);
            return null;
        }
    }

    private static final class DroidSensorManager extends SensorManager {
        @Override
        protected List<Sensor> getFullSensorList() {
            return Collections.emptyList();
        }

        @Override
        protected List<Sensor> getFullDynamicSensorList() {
            return Collections.emptyList();
        }

        @Override
        protected void unregisterListenerImpl(SensorEventListener listener, Sensor sensor) {
        }

        @Override
        protected boolean registerListenerImpl(SensorEventListener listener, Sensor sensor, int delayUs,
                Handler handler, int maxReportLatencyUs, int reservedFlags) {
            return false;
        }

        @Override
        protected boolean flushImpl(SensorEventListener listener) {
            return false;
        }

        @Override
        protected SensorDirectChannel createDirectChannelImpl(MemoryFile mem, HardwareBuffer buf) {
            return null;
        }

        @Override
        protected void destroyDirectChannelImpl(SensorDirectChannel channel) {
        }

        @Override
        protected int configureDirectChannelImpl(SensorDirectChannel channel, Sensor sensor, int rate) {
            return 0;
        }

        @Override
        protected void registerDynamicSensorCallbackImpl(DynamicSensorCallback callback, Handler handler) {
        }

        @Override
        protected void unregisterDynamicSensorCallbackImpl(DynamicSensorCallback callback) {
        }

        @Override
        protected boolean requestTriggerSensorImpl(TriggerEventListener listener, Sensor sensor) {
            return false;
        }

        @Override
        protected boolean cancelTriggerSensorImpl(TriggerEventListener listener, Sensor sensor, boolean disable) {
            return false;
        }

        @Override
        protected boolean initDataInjectionImpl(boolean enable, int mode) {
            return false;
        }

        @Override
        protected boolean injectSensorDataImpl(Sensor sensor, float[] values, int accuracy, long timestamp) {
            return false;
        }

        @Override
        protected boolean setOperationParameterImpl(SensorAdditionalInfo parameter) {
            return false;
        }
    }

    private static final class DroidTelephonyManager extends TelephonyManager {
        DroidTelephonyManager(Context ctx) {
            super(ctx);
        }

        private static String defaultCountry() {
            return Locale.getDefault().getCountry().toLowerCase(Locale.ROOT);
        }

        @Override
        public String getSimCountryIso() {
            return defaultCountry();
        }

        @Override
        public String getNetworkCountryIso() {
            return defaultCountry();
        }

        @Override
        public String getNetworkCountryIso(int slotIndex) {
            return defaultCountry();
        }

        @Override
        public int getPhoneType() {
            return PHONE_TYPE_NONE;
        }

        @Override
        public int getSimState() {
            return SIM_STATE_ABSENT;
        }

        @Override
        public int getSimState(int slotIndex) {
            return SIM_STATE_ABSENT;
        }

        @Override
        public String getNetworkOperatorName() {
            return "";
        }

        @Override
        public String getNetworkOperator() {
            return "";
        }
    }

    private static LocationManager createLocationManager(Context ctx) throws Exception {
        List<String> providers = List.of(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
            LocationManager.FUSED_PROVIDER
        );
        CopyOnWriteArrayList<ILocationListener> listeners = new CopyOnWriteArrayList<>();
        Location[] injected = {null};
        Handler mainHandler = new Handler(Looper.getMainLooper());
        ProviderProperties defaultProps = new ProviderProperties.Builder()
            .setHasAltitudeSupport(true)
            .setHasSpeedSupport(true)
            .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
            .setAccuracy(ProviderProperties.ACCURACY_FINE)
            .build();

        ILocationManager proxy = (ILocationManager) ActivityBootstrap.createDefaultProxy(
                ILocationManager.class, (method, args) -> {
            String m = method.getName();
            switch(m) {
                case "getAllProviders":
                case "getProviders":
                    return new java.util.ArrayList<>(providers);
                case "getBestProvider":
                    return LocationManager.GPS_PROVIDER;
                case "hasProvider":
                    return args != null && args.length > 0 && args[0] instanceof String p
                        && providers.contains(p);
                case "isProviderEnabledForUser":
                case "isLocationEnabledForUser":
                    return Boolean.TRUE;
                case "getProviderProperties":
                    return defaultProps;
                case "getProviderPackages":
                    return Collections.singletonList(ctx.getPackageName());
                case "getBackgroundThrottlingWhitelist":
                    return new String[0];
                case "getLastLocation": {
                    String provider = (args != null && args.length > 0 && args[0] instanceof String p)
                        ? p : LocationManager.GPS_PROVIDER;
                    return buildLocation(provider, injected[0]);
                }
                case "getCurrentLocation": {
                    String provider = (args != null && args.length > 0 && args[0] instanceof String p)
                        ? p : LocationManager.GPS_PROVIDER;
                    ILocationCallback cb = (args != null && args.length > 2 && args[2] instanceof ILocationCallback c)
                        ? c : null;
                    Location loc = buildLocation(provider, injected[0]);
                    if(cb != null) {
                        mainHandler.post(() -> {
                            try {
                                cb.onLocation(loc);
                            } catch(Throwable ignored) {
                            }
                        });
                    }
                    return null;
                }
                case "registerLocationListener": {
                    String provider = (args != null && args.length > 0 && args[0] instanceof String p)
                        ? p : LocationManager.GPS_PROVIDER;
                    ILocationListener listener = (args != null && args.length > 2 && args[2] instanceof ILocationListener l)
                        ? l : null;
                    if(listener != null && !listeners.contains(listener)) {
                        listeners.add(listener);
                        MacSystemBridge.setLocationUpdatesEnabled(true);
                        Location loc = buildLocation(provider, injected[0]);
                        if(loc != null) {
                            mainHandler.post(() -> {
                                try {
                                    listener.onLocationChanged(Collections.singletonList(loc), null);
                                } catch(Throwable ignored) {
                                }
                            });
                        }
                    }
                    return null;
                }
                case "unregisterLocationListener": {
                    if(args != null && args.length > 0 && args[0] instanceof ILocationListener listener) {
                        listeners.remove(listener);
                        if(listeners.isEmpty()) {
                            MacSystemBridge.setLocationUpdatesEnabled(false);
                        }
                    }
                    return null;
                }
                case "injectLocation": {
                    if(args != null && args.length > 0 && args[0] instanceof Location loc) {
                        injected[0] = new Location(loc);
                        notifyLocationListeners(mainHandler, listeners, injected[0]);
                    }
                    return null;
                }
                case "setTestProviderLocation": {
                    if(args != null && args.length > 1 && args[1] instanceof Location loc) {
                        injected[0] = new Location(loc);
                        notifyLocationListeners(mainHandler, listeners, injected[0]);
                    }
                    return null;
                }
                default:
                    return null;
            }
        });
        ServiceManager.addService(Context.LOCATION_SERVICE,
            ActivityBootstrap.createLocalBinder(new Object[] {proxy}));
        ActivityBootstrap.setStaticField(LocationManager.class, "sLocationEnabledCache", null);
        return new LocationManager(ctx, proxy);
    }

    private static void notifyLocationListeners(Handler handler,
            List<ILocationListener> listeners, Location loc) {
        if(loc == null || listeners.isEmpty()) {
            return;
        }
        List<Location> batch = Collections.singletonList(new Location(loc));
        handler.post(() -> {
            for(ILocationListener listener : listeners) {
                try {
                    listener.onLocationChanged(batch, null);
                } catch(Throwable ignored) {
                }
            }
        });
    }

    private static Location buildLocation(String provider, Location injected) {
        if(injected != null) {
            Location copy = new Location(injected);
            if(provider != null && !provider.isEmpty()) {
                copy.setProvider(provider);
            }
            return copy;
        }
        double[] coords = MacSystemBridge.getLastLocation();
        if(coords == null || coords.length < 2) {
            return null;
        }
        Location loc = new Location(provider != null ? provider : LocationManager.GPS_PROVIDER);
        loc.setLatitude(coords[0]);
        loc.setLongitude(coords[1]);
        if(coords.length > 2) {
            loc.setAltitude(coords[2]);
        }
        if(coords.length > 3 && coords[3] > 0) {
            loc.setAccuracy((float) coords[3]);
        }
        if(coords.length > 4 && coords[4] >= 0) {
            loc.setSpeed((float) coords[4]);
        }
        long ts = coords.length > 5 && coords[5] > 0 ? (long) coords[5] : System.currentTimeMillis();
        loc.setTime(ts);
        loc.setElapsedRealtimeNanos(System.nanoTime());
        return loc;
    }
}
