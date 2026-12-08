package android.os;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class ServiceManager {
    private static final ConcurrentHashMap<String, IBinder> SERVICES = new ConcurrentHashMap<>();

    public static class ServiceNotFoundException extends Exception {
        public ServiceNotFoundException(String name) {
            super("No service published for: " + name);
        }
    }

    public ServiceManager() {
    }

    public static IBinder getService(String name) {
        return name != null ? SERVICES.get(name) : null;
    }

    public static IBinder getServiceOrThrow(String name) throws ServiceNotFoundException {
        IBinder binder = getService(name);
        if(binder == null) {
            throw new ServiceNotFoundException(name);
        }
        return binder;
    }

    public static void addService(String name, IBinder service) {
        if(name != null && service != null) {
            SERVICES.put(name, service);
        }
    }

    public static IBinder checkService(String name) {
        return getService(name);
    }

    public static String[] listServices() {
        return SERVICES.keySet().toArray(new String[0]);
    }

    public static void initServiceCache(Map<String, IBinder> cache) {
        if(cache != null) {
            SERVICES.putAll(cache);
        }
    }
}
