package android.app;

import android.content.Context;
import android.content.ContextWrapper;
import android.os.Bundle;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class Application extends ContextWrapper {
    public interface ActivityLifecycleCallbacks {
        void onActivityCreated(Activity activity, Bundle savedInstanceState);
        void onActivityStarted(Activity activity);
        void onActivityResumed(Activity activity);
        void onActivityPaused(Activity activity);
        void onActivityStopped(Activity activity);
        void onActivitySaveInstanceState(Activity activity, Bundle outState);
        void onActivityDestroyed(Activity activity);
    }

    private final List<ActivityLifecycleCallbacks> lifecycleCallbacks = new CopyOnWriteArrayList<>();

    public Application() {
        super(null);
    }

    public final void attach(Context context) {
        if(getBaseContext() == null) {
            attachBaseContext(context);
        }
    }

    public void onCreate() {
    }

    public void onTerminate() {
    }

    @Override
    public Context getApplicationContext() {
        return this;
    }

    public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks callback) {
        if(callback != null && !lifecycleCallbacks.contains(callback)) {
            lifecycleCallbacks.add(callback);
        }
    }

    public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks callback) {
        lifecycleCallbacks.remove(callback);
    }

    public List<ActivityLifecycleCallbacks> getMapkLifecycleCallbacks() {
        return lifecycleCallbacks;
    }
}
