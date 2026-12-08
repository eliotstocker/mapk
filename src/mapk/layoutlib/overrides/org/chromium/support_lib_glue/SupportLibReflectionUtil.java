package org.chromium.support_lib_glue;

import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SupportLibReflectionUtil {
    private static final String[] SUPPORTED_FEATURES = {
        "VISUAL_STATE_CALLBACK",
        "OFF_SCREEN_PRERASTER",
        "SAFE_BROWSING_ENABLE",
        "DISABLED_ACTION_MODE_MENU_ITEMS",
        "START_SAFE_BROWSING",
        "SAFE_BROWSING_ALLOWLIST",
        "SAFE_BROWSING_WHITELIST",
        "SAFE_BROWSING_PRIVACY_POLICY_URL",
        "SERVICE_WORKER_BASIC_USAGE",
        "SERVICE_WORKER_CACHE_MODE",
        "SERVICE_WORKER_CONTENT_ACCESS",
        "SERVICE_WORKER_FILE_ACCESS",
        "SERVICE_WORKER_BLOCK_NETWORK_LOADS",
        "SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST",
        "RECEIVE_WEB_RESOURCE_ERROR",
        "RECEIVE_HTTP_ERROR",
        "SHOULD_OVERRIDE_WITH_REDIRECTS",
        "SAFE_BROWSING_HIT",
        "WEB_RESOURCE_REQUEST_IS_REDIRECT",
        "WEB_RESOURCE_ERROR_GET_DESCRIPTION",
        "WEB_RESOURCE_ERROR_GET_CODE",
        "SAFE_BROWSING_RESPONSE_BACK_TO_SAFETY",
        "SAFE_BROWSING_RESPONSE_PROCEED",
        "SAFE_BROWSING_RESPONSE_SHOW_INTERSTITIAL",
        "WEB_MESSAGE_PORT_POST_MESSAGE",
        "WEB_MESSAGE_PORT_CLOSE",
        "WEB_MESSAGE_PORT_SET_MESSAGE_CALLBACK",
        "CREATE_WEB_MESSAGE_CHANNEL",
        "POST_WEB_MESSAGE",
        "WEB_MESSAGE_CALLBACK_ON_MESSAGE",
        "GET_WEB_VIEW_CLIENT",
        "GET_WEB_CHROME_CLIENT",
        "GET_WEB_VIEW_RENDERER",
        "WEB_VIEW_RENDERER_TERMINATE",
        "WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE",
        "TRACING_CONTROLLER_BASIC_USAGE",
        "PROXY_OVERRIDE",
        "PROXY_OVERRIDE:3",
        "PROXY_OVERRIDE_REVERSE_BYPASS",
        "SUPPRESS_ERROR_PAGE",
        "MULTI_PROCESS",
        "MULTI_PROCESS_QUERY",
        "FORCE_DARK",
        "FORCE_DARK_BEHAVIOR",
        "FORCE_DARK_STRATEGY",
        "ALGORITHMIC_DARKENING",
        "WEB_MESSAGE_LISTENER",
        "DOCUMENT_START_SCRIPT",
        "DOCUMENT_START_SCRIPT:1",
        "GET_VARIATIONS_HEADER",
        "REQUESTED_WITH_HEADER_ALLOW_LIST",
        "USER_AGENT_METADATA",
        "GET_COOKIE_INFO",
        "ENTERPRISE_AUTHENTICATION_APP_LINK_POLICY",
        "MULTI_PROFILE",
        "ATTRIBUTION_BEHAVIOR",
        "ATTRIBUTION_REGISTRATION_BEHAVIOR",
        "WEBVIEW_MEDIA_INTEGRITY_API_STATUS",
        "WEBVIEW_INTEGRITY_API_STATUS",
        "MUTE_AUDIO",
        "WEB_AUTHENTICATION",
        "SPECULATIVE_LOADING",
        "SPECULATIVE_LOADING_STATUS",
        "BACK_FORWARD_CACHE",
        "DELETE_BROWSING_DATA",
        "WEB_STORAGE_DELETE_BROWSING_DATA",
        "DEFAULT_TRAFFICSTATS_TAGGING",
        "PAYMENT_REQUEST",
        "WEB_MESSAGE_ARRAY_BUFFER",
        "SAVE_STATE"
    };

    private static final Object UNHANDLED = new Object();

    private static final InvocationHandler NOOP_HANDLER = (proxy, method, args) -> {
        Object obj = handleObjectMethod(proxy, method, args);
        if(obj != UNHANDLED) {
            return obj;
        }
        return defaultReturn(method.getReturnType());
    };

    private static final InvocationHandler CONVERTER_HANDLER = (proxy, method, args) -> {
        Object obj = handleObjectMethod(proxy, method, args);
        if(obj != UNHANDLED) {
            return obj;
        }
        String name = method.getName();
        if("convertSettings".equals(name)) {
            WebSettings settings = args != null && args.length > 0 && args[0] instanceof WebSettings ws ? ws : null;
            return createSettingsHandler(settings);
        }
        if(method.getReturnType() == InvocationHandler.class) {
            return NOOP_HANDLER;
        }
        return defaultReturn(method.getReturnType());
    };

    @SuppressWarnings("unchecked")
    private static final InvocationHandler STATICS_HANDLER = (proxy, method, args) -> {
        Object obj = handleObjectMethod(proxy, method, args);
        if(obj != UNHANDLED) {
            return obj;
        }
        switch(method.getName()) {
            case "getSafeBrowsingPrivacyPolicyUrl":
                return WebView.getSafeBrowsingPrivacyPolicyUrl();
            case "initSafeBrowsing":
            case "setSafeBrowsingAllowlist":
            case "setSafeBrowsingWhitelist":
                if(args != null && args.length > 1 && args[1] instanceof ValueCallback<?> cb) {
                    ((ValueCallback<Boolean>) cb).onReceiveValue(Boolean.TRUE);
                }
                return null;
            case "isMultiProcessEnabled":
                return Boolean.FALSE;
            case "getVariationsHeader":
                return "";
            default:
                return defaultReturn(method.getReturnType());
        }
    };

    private static final InvocationHandler FACTORY_HANDLER = (proxy, method, args) -> {
        Object obj = handleObjectMethod(proxy, method, args);
        if(obj != UNHANDLED) {
            return obj;
        }
        switch(method.getName()) {
            case "getSupportedFeatures":
                return SUPPORTED_FEATURES.clone();
            case "getWebkitToCompatConverter":
                return CONVERTER_HANDLER;
            case "getStatics":
                return STATICS_HANDLER;
            case "createWebView":
                WebView webView = args != null && args.length > 0 && args[0] instanceof WebView wv ? wv : null;
                return createWebViewHandler(webView);
            case "getProxyController":
            case "getServiceWorkerController":
            case "getTracingController":
            case "getDropDataProvider":
            case "getProfileStore":
            case "getWebViewBuilder":
            case "buildWebContent":
                return NOOP_HANDLER;
            default:
                return defaultReturn(method.getReturnType());
        }
    };

    private SupportLibReflectionUtil() {
    }

    public static InvocationHandler createWebViewProviderFactory() {
        return FACTORY_HANDLER;
    }

    private static InvocationHandler createSettingsHandler(WebSettings settings) {
        final int[] forceDarkBehavior = {2};
        final boolean[] willSuppressErrorPage = {false};
        final boolean[] backForwardCacheEnabled = {false};
        final int[] attributionBehavior = {0};
        final boolean[] paymentRequestEnabled = {false};
        final boolean[] hasEnrolledInstrumentEnabled = {false};
        final int[] webauthnSupport = {0};

        return (proxy, method, args) -> {
            Object obj = handleObjectMethod(proxy, method, args);
            if(obj != UNHANDLED) {
                return obj;
            }
            switch(method.getName()) {
                case "setAlgorithmicDarkeningAllowed":
                    if(settings != null && args != null && args.length > 0 && args[0] instanceof Boolean b) {
                        settings.setAlgorithmicDarkeningAllowed(b);
                    }
                    return null;
                case "isAlgorithmicDarkeningAllowed":
                    return settings != null && settings.isAlgorithmicDarkeningAllowed();
                case "setForceDark":
                    if(settings != null && args != null && args.length > 0 && args[0] instanceof Integer v) {
                        settings.setForceDark(v);
                    }
                    return null;
                case "getForceDark":
                    return settings != null ? settings.getForceDark() : WebSettings.FORCE_DARK_OFF;
                case "setForceDarkBehavior":
                    if(args != null && args.length > 0 && args[0] instanceof Integer v) {
                        forceDarkBehavior[0] = v;
                    }
                    return null;
                case "getForceDarkBehavior":
                    return forceDarkBehavior[0];
                case "setOffscreenPreRaster":
                    if(settings != null && args != null && args.length > 0 && args[0] instanceof Boolean b) {
                        settings.setOffscreenPreRaster(b);
                    }
                    return null;
                case "getOffscreenPreRaster":
                    return settings != null && settings.getOffscreenPreRaster();
                case "setSafeBrowsingEnabled":
                    if(settings != null && args != null && args.length > 0 && args[0] instanceof Boolean b) {
                        settings.setSafeBrowsingEnabled(b);
                    }
                    return null;
                case "getSafeBrowsingEnabled":
                    return settings == null || settings.getSafeBrowsingEnabled();
                case "setDisabledActionModeMenuItems":
                    if(settings != null && args != null && args.length > 0 && args[0] instanceof Integer v) {
                        settings.setDisabledActionModeMenuItems(v);
                    }
                    return null;
                case "getDisabledActionModeMenuItems":
                    return settings != null ? settings.getDisabledActionModeMenuItems() : 0;
                case "setWillSuppressErrorPage":
                    if(args != null && args.length > 0 && args[0] instanceof Boolean b) {
                        willSuppressErrorPage[0] = b;
                    }
                    return null;
                case "getWillSuppressErrorPage":
                    return willSuppressErrorPage[0];
                case "setBackForwardCacheEnabled":
                    if(args != null && args.length > 0 && args[0] instanceof Boolean b) {
                        backForwardCacheEnabled[0] = b;
                    }
                    return null;
                case "getBackForwardCacheEnabled":
                    return backForwardCacheEnabled[0];
                case "setAttributionBehavior":
                    if(args != null && args.length > 0 && args[0] instanceof Integer v) {
                        attributionBehavior[0] = v;
                    }
                    return null;
                case "getAttributionBehavior":
                    return attributionBehavior[0];
                case "setPaymentRequestEnabled":
                    if(args != null && args.length > 0 && args[0] instanceof Boolean b) {
                        paymentRequestEnabled[0] = b;
                    }
                    return null;
                case "getPaymentRequestEnabled":
                    return paymentRequestEnabled[0];
                case "setHasEnrolledInstrumentEnabled":
                    if(args != null && args.length > 0 && args[0] instanceof Boolean b) {
                        hasEnrolledInstrumentEnabled[0] = b;
                    }
                    return null;
                case "getHasEnrolledInstrumentEnabled":
                    return hasEnrolledInstrumentEnabled[0];
                case "setWebauthnSupport":
                    if(args != null && args.length > 0 && args[0] instanceof Integer v) {
                        webauthnSupport[0] = v;
                    }
                    return null;
                case "getWebauthnSupport":
                    return webauthnSupport[0];
                default:
                    return defaultReturn(method.getReturnType());
            }
        };
    }

    private static InvocationHandler createWebViewHandler(WebView webView) {
        final boolean[] muted = {false};
        return (proxy, method, args) -> {
            Object obj = handleObjectMethod(proxy, method, args);
            if(obj != UNHANDLED) {
                return obj;
            }
            switch(method.getName()) {
                case "getWebViewClient":
                    return webView != null ? webView.getWebViewClient() : null;
                case "getWebChromeClient":
                    return webView != null ? webView.getWebChromeClient() : null;
                case "isAudioMuted":
                    return muted[0];
                case "setAudioMuted":
                    if(args != null && args.length > 0 && args[0] instanceof Boolean b) {
                        muted[0] = b;
                    }
                    return null;
                case "createWebMessageChannel":
                    return new InvocationHandler[] {NOOP_HANDLER, NOOP_HANDLER};
                default:
                    return defaultReturn(method.getReturnType());
            }
        };
    }

    private static Object handleObjectMethod(Object proxy, Method method, Object[] args) {
        if(method.getDeclaringClass() != Object.class) {
            return UNHANDLED;
        }
        switch(method.getName()) {
            case "toString":
                return "SupportLibBoundaryProxy";
            case "hashCode":
                return System.identityHashCode(proxy);
            case "equals":
                return args != null && args.length > 0 && proxy == args[0];
            default:
                return UNHANDLED;
        }
    }

    private static Object defaultReturn(Class<?> rt) {
        if(rt == void.class || rt == Void.class) {
            return null;
        }
        if(rt == boolean.class || rt == Boolean.class) {
            return Boolean.FALSE;
        }
        if(rt == int.class || rt == Integer.class) {
            return 0;
        }
        if(rt == long.class || rt == Long.class) {
            return 0L;
        }
        if(rt == float.class || rt == Float.class) {
            return 0.0f;
        }
        if(rt == double.class || rt == Double.class) {
            return 0.0d;
        }
        if(rt == short.class || rt == Short.class) {
            return (short) 0;
        }
        if(rt == byte.class || rt == Byte.class) {
            return (byte) 0;
        }
        if(rt == char.class || rt == Character.class) {
            return '\0';
        }
        if(rt == String.class) {
            return "";
        }
        if(rt == String[].class) {
            return new String[0];
        }
        if(rt == List.class) {
            return Collections.emptyList();
        }
        if(rt == Set.class) {
            return Collections.emptySet();
        }
        if(rt == Map.class) {
            return Collections.emptyMap();
        }
        if(rt == InvocationHandler.class) {
            return NOOP_HANDLER;
        }
        if(rt == InvocationHandler[].class) {
            return new InvocationHandler[0];
        }
        return null;
    }
}
