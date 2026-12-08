package android.webkit;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.net.Uri;
import java.lang.reflect.Proxy;
import java.util.concurrent.ConcurrentHashMap;

public final class WebViewFactory {
    public static final int LIBLOAD_SUCCESS = 0;

    private static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Mac Desktop) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.200 Mobile Safari/537.36";

    private static final PackageInfo PACKAGE_INFO = createPackageInfo();
    private static final CookieManager COOKIE_MANAGER = new InMemoryCookieManager();
    private static final WebStorage WEB_STORAGE = new WebStorage();
    private static final GeolocationPermissions GEOLOCATION_PERMISSIONS = new GeolocationPermissions();
    private static final WebViewDatabase WEB_VIEW_DATABASE = new NoOpWebViewDatabase();
    private static final WebViewFactoryProvider.Statics STATICS = createStaticsProxy();
    private static final WebViewFactoryProvider PROVIDER = createProviderProxy();
    private static final StartupTimestamps sTimestamps = new StartupTimestamps();

    private static volatile String sDataDirectorySuffix;

    private static PackageInfo createPackageInfo() {
        PackageInfo info = new PackageInfo();
        info.packageName = "com.google.android.webview";
        info.versionName = "131.0.6778.200";
        info.versionCode = 677820000;
        info.setLongVersionCode(677820000L);
        return info;
    }

    @SuppressWarnings("unchecked")
    private static WebViewFactoryProvider.Statics createStaticsProxy() {
        return (WebViewFactoryProvider.Statics) Proxy.newProxyInstance(
                WebViewFactory.class.getClassLoader(),
                new Class<?>[] {WebViewFactoryProvider.Statics.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    switch(name) {
                        case "getDefaultUserAgent":
                            return DEFAULT_USER_AGENT;
                        case "getSafeBrowsingPrivacyPolicyUrl":
                            return Uri.parse("https://policies.google.com/privacy");
                        case "clearClientCertPreferences":
                            if(args != null && args.length > 0 && args[0] instanceof Runnable r) {
                                r.run();
                            }
                            return null;
                        case "initSafeBrowsing":
                        case "setSafeBrowsingWhitelist":
                            if(args != null && args.length > 1 && args[1] instanceof ValueCallback<?> cb) {
                                ((ValueCallback<Boolean>) cb).onReceiveValue(Boolean.TRUE);
                            }
                            return null;
                        case "findAddress":
                        case "parseFileChooserResult":
                            return null;
                        case "toString":
                            return "WebViewFactoryProvider.StaticsProxy";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return args != null && args.length > 0 && proxy == args[0];
                        default:
                            return null;
                    }
                });
    }

    private static WebViewFactoryProvider createProviderProxy() {
        return (WebViewFactoryProvider) Proxy.newProxyInstance(
                WebViewFactory.class.getClassLoader(),
                new Class<?>[] {WebViewFactoryProvider.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    switch(name) {
                        case "getStatics":
                            return STATICS;
                        case "getCookieManager":
                            return COOKIE_MANAGER;
                        case "getWebStorage":
                            return WEB_STORAGE;
                        case "getGeolocationPermissions":
                            return GEOLOCATION_PERMISSIONS;
                        case "getWebViewDatabase":
                            return WEB_VIEW_DATABASE;
                        case "getWebViewClassLoader":
                            return WebViewFactory.class.getClassLoader();
                        case "toString":
                            return "WebViewFactoryProviderProxy";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return args != null && args.length > 0 && proxy == args[0];
                        default:
                            return null;
                    }
                });
    }

    public static WebViewFactoryProvider getProvider() {
        return PROVIDER;
    }

    public static PackageInfo getLoadedPackageInfo() {
        return PACKAGE_INFO;
    }

    static StartupTimestamps getStartupTimestamps() {
        return sTimestamps;
    }

    static boolean isWebViewSupported() {
        return true;
    }

    static void disableWebView() {
        //no-op
    }

    static void setDataDirectorySuffix(String suffix) {
        sDataDirectorySuffix = suffix;
    }

    static String getDataDirectorySuffix() {
        return sDataDirectorySuffix;
    }

    public static String getWebViewLibrary(ApplicationInfo ai) {
        return null;
    }

    public static void prepareWebViewInZygote() {
        //no-op
    }

    public static int onWebViewProviderChanged(PackageInfo packageInfo) {
        return 0;
    }

    public static IWebViewUpdateService getUpdateService() {
        return null;
    }

    static IWebViewUpdateService getUpdateServiceUnchecked() {
        return null;
    }

    static class MissingWebViewPackageException extends Exception {
        public MissingWebViewPackageException(String message) {
            super(message);
        }

        public MissingWebViewPackageException(Exception e) {
            super(e);
        }
    }

    public static class StartupTimestamps {
        public long getWebViewLoadStart() {
            return 0L;
        }

        public long getCreateContextStart() {
            return 0L;
        }

        public long getCreateContextEnd() {
            return 0L;
        }

        public long getAddAssetsStart() {
            return 0L;
        }

        public long getAddAssetsEnd() {
            return 0L;
        }

        public long getGetClassLoaderStart() {
            return 0L;
        }

        public long getGetClassLoaderEnd() {
            return 0L;
        }

        public long getNativeLoadStart() {
            return 0L;
        }

        public long getNativeLoadEnd() {
            return 0L;
        }

        public long getProviderClassForNameStart() {
            return 0L;
        }

        public long getProviderClassForNameEnd() {
            return 0L;
        }
    }

    private static final class InMemoryCookieManager extends CookieManager {
        private final ConcurrentHashMap<String, String> cookies = new ConcurrentHashMap<>();
        private volatile boolean acceptCookies = true;
        private volatile boolean acceptThirdPartyCookies = true;
        private volatile boolean allowFileSchemeCookies = false;

        @Override
        public void setAcceptCookie(boolean accept) {
            acceptCookies = accept;
        }

        @Override
        public boolean acceptCookie() {
            return acceptCookies;
        }

        @Override
        public void setAcceptThirdPartyCookies(WebView webview, boolean accept) {
            acceptThirdPartyCookies = accept;
        }

        @Override
        public boolean acceptThirdPartyCookies(WebView webview) {
            return acceptThirdPartyCookies;
        }

        @Override
        public void setCookie(String url, String value) {
            if(url == null) {
                return;
            }
            if(value == null) {
                cookies.remove(url);
                return;
            }
            cookies.put(url, value);
        }

        @Override
        public void setCookie(String url, String value, ValueCallback<Boolean> callback) {
            setCookie(url, value);
            if(callback != null) {
                callback.onReceiveValue(Boolean.TRUE);
            }
        }

        @Override
        public String getCookie(String url) {
            if(url == null) {
                return null;
            }
            return cookies.get(url);
        }

        @Override
        public String getCookie(String url, boolean privateBrowsing) {
            return getCookie(url);
        }

        @Override
        public void removeSessionCookie() {
            cookies.clear();
        }

        @Override
        public void removeSessionCookies(ValueCallback<Boolean> callback) {
            cookies.clear();
            if(callback != null) {
                callback.onReceiveValue(Boolean.TRUE);
            }
        }

        @Override
        public void removeAllCookie() {
            cookies.clear();
        }

        @Override
        public void removeAllCookies(ValueCallback<Boolean> callback) {
            cookies.clear();
            if(callback != null) {
                callback.onReceiveValue(Boolean.TRUE);
            }
        }

        @Override
        public boolean hasCookies() {
            return !cookies.isEmpty();
        }

        @Override
        public boolean hasCookies(boolean privateBrowsing) {
            return hasCookies();
        }

        @Override
        public void removeExpiredCookie() {
            //no-op
        }

        @Override
        public void flush() {
            //no-op
        }

        @Override
        protected boolean allowFileSchemeCookiesImpl() {
            return allowFileSchemeCookies;
        }

        @Override
        protected void setAcceptFileSchemeCookiesImpl(boolean accept) {
            allowFileSchemeCookies = accept;
        }
    }

    private static final class NoOpWebViewDatabase extends WebViewDatabase {
        @Override
        public boolean hasUsernamePassword() {
            return false;
        }

        @Override
        public void clearUsernamePassword() {
            //no-op
        }

        @Override
        public boolean hasHttpAuthUsernamePassword() {
            return false;
        }

        @Override
        public void clearHttpAuthUsernamePassword() {
            //no-op
        }

        @Override
        public void setHttpAuthUsernamePassword(String host, String realm, String username, String password) {
            //no-op
        }

        @Override
        public String[] getHttpAuthUsernamePassword(String host, String realm) {
            return null;
        }

        @Override
        public boolean hasFormData() {
            return false;
        }

        @Override
        public void clearFormData() {
            //no-op
        }
    }
}
