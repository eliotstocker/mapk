package android.app;

public class ActivityManager_Delegate {
    private static volatile IActivityManager sService = new IActivityManager.Default();

    public ActivityManager_Delegate() {
    }

    public static IActivityManager getService() {
        return sService;
    }

    public static void setService(IActivityManager service) {
        if(service != null) {
            sService = service;
        }
    }
}
