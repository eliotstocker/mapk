package android.webkit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.widget.FrameLayout;
import mapk.runtime.MacWebView;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

public class WebView extends FrameLayout implements MacWebView.Listener {
    public static final int RENDERER_PRIORITY_WAIVED = 0;
    public static final int RENDERER_PRIORITY_BOUND = 1;
    public static final int RENDERER_PRIORITY_IMPORTANT = 2;

    public interface Host {
        String getWindowTitle();
        int getCanvasOffsetX();
        int getCanvasOffsetY();
        boolean isWindowShowing();
        void postToUi(Runnable action);
    }

    private static final CopyOnWriteArrayList<WebView> ACTIVE_VIEWS = new CopyOnWriteArrayList<>();
    private static Paint clearPaint;
    private static volatile Host activeHost;

    private final WebSettings settings = new DroidWebSettings();
    private final Map<String, Object> jsInterfaces = new LinkedHashMap<>();
    private final List<String> history = new ArrayList<>();
    private final int[] windowLoc = new int[2];
    private final Rect visibleRect = new Rect();

    private WebViewClient client = new WebViewClient();
    private WebChromeClient chromeClient = new WebChromeClient();
    private DownloadListener downloadListener;
    private FindListener findListener;
    private int historyIndex = -1;
    private int progress = 100;
    private int initialScale;
    private MacWebView macWebView;
    private volatile boolean nativeVisible;
    private volatile boolean punchHoleRendered;
    private String pendingUrl;
    private String pendingHtml;
    private String pendingBaseUrl;
    private String currentUrl;
    private String currentTitle;

    public WebView(Context context) {
        this(context, null);
    }

    public WebView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public WebView(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs, defStyleAttr, 0);
    }

    public WebView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        setWillNotDraw(false);
    }

    public static void setHost(Host host) {
        activeHost = host;
        if(host != null) {
            syncAllFrames();
        }
    }

    public static void syncAllFrames() {
        for(WebView view : ACTIVE_VIEWS) {
            view.syncNativeFrame();
        }
    }

    public static boolean hasVisibleNativeWebView() {
        for(WebView view : ACTIVE_VIEWS) {
            if(view.nativeVisible && view.macWebView != null && view.punchHoleRendered) {
                return true;
            }
        }
        return false;
    }

    public static void destroyAll() {
        for(WebView view : ACTIVE_VIEWS) {
            view.destroy();
        }
        ACTIVE_VIEWS.clear();
    }

    public static void setWebContentsDebuggingEnabled(boolean enabled) {
        //no-op
    }

    public static void setDataDirectorySuffix(String suffix) {
        //no-op
    }

    public static void disableWebView() {
        //no-op
    }

    public static void enableSlowWholeDocumentDraw() {
        //no-op
    }

    public static String findAddress(String addr) {
        return null;
    }

    public static android.content.pm.PackageInfo getCurrentWebViewPackage() {
        return WebViewFactory.getLoadedPackageInfo();
    }

    public static void clearClientCertPreferences(Runnable onCleared) {
        if(onCleared != null) {
            onCleared.run();
        }
    }

    public static void startSafeBrowsing(Context context, ValueCallback<Boolean> callback) {
        if(callback != null) {
            callback.onReceiveValue(Boolean.TRUE);
        }
    }

    public static android.net.Uri getSafeBrowsingPrivacyPolicyUrl() {
        return android.net.Uri.parse("https://policies.google.com/privacy");
    }

    public WebSettings getSettings() {
        return settings;
    }

    public void setWebViewClient(WebViewClient client) {
        this.client = client != null ? client : new WebViewClient();
    }

    public WebViewClient getWebViewClient() {
        return client;
    }

    public void setWebChromeClient(WebChromeClient client) {
        this.chromeClient = client != null ? client : new WebChromeClient();
    }

    public WebChromeClient getWebChromeClient() {
        return chromeClient;
    }

    public void setDownloadListener(DownloadListener listener) {
        this.downloadListener = listener;
    }

    public DownloadListener getDownloadListener() {
        return downloadListener;
    }

    public void loadUrl(String url) {
        loadUrlInternal(url);
    }

    public void loadUrl(String url, Map<String, String> additionalHttpHeaders) {
        loadUrlInternal(url);
    }

    private void loadUrlInternal(String url) {
        if(url == null) {
            return;
        }
        this.currentUrl = url;
        this.pendingUrl = url;
        this.pendingHtml = null;
        if(macWebView != null) {
            macWebView.loadUrl(url);
        }
    }

    public void loadData(String data, String mimeType, String encoding) {
        loadDataInternal("about:blank", data);
    }

    public void loadDataWithBaseURL(String baseUrl, String data, String mimeType, String encoding, String historyUrl) {
        loadDataInternal(baseUrl, data);
    }

    private void loadDataInternal(String baseUrl, String data) {
        this.pendingHtml = data != null ? data : "";
        this.pendingBaseUrl = baseUrl != null ? baseUrl : "about:blank";
        this.pendingUrl = null;
        this.currentUrl = this.pendingBaseUrl;
        if(macWebView != null) {
            macWebView.loadHtml(this.pendingHtml, this.pendingBaseUrl);
        }
    }

    public void evaluateJavascript(String script, ValueCallback<String> resultCallback) {
        if(macWebView == null) {
            if(resultCallback != null) {
                resultCallback.onReceiveValue(null);
            }
            return;
        }
        macWebView.evalJs(script, res -> {
            if(resultCallback != null) {
                dispatchToUi(() -> resultCallback.onReceiveValue(res));
            }
        });
    }

    public void addJavascriptInterface(Object object, String name) {
        if(object == null || name == null || name.isEmpty()) {
            return;
        }
        jsInterfaces.put(name, object);
        if(macWebView != null) {
            registerBridgeInterface(name, object);
        }
    }

    public void removeJavascriptInterface(String name) {
        jsInterfaces.remove(name);
    }

    public boolean canGoBack() {
        return historyIndex > 0;
    }

    public void goBack() {
        if(canGoBack()) {
            historyIndex--;
        }
        if(macWebView != null) {
            macWebView.goBack();
        }
    }

    public boolean canGoForward() {
        return historyIndex >= 0 && historyIndex + 1 < history.size();
    }

    public void goForward() {
        if(canGoForward()) {
            historyIndex++;
        }
        if(macWebView != null) {
            macWebView.goForward();
        }
    }

    public boolean canGoBackOrForward(int steps) {
        int idx = historyIndex + steps;
        return idx >= 0 && idx < history.size();
    }

    public void goBackOrForward(int steps) {
        if(steps < 0) {
            for(int i = 0; i < -steps && canGoBack(); i++) {
                goBack();
            }
        } else if(steps > 0) {
            for(int i = 0; i < steps && canGoForward(); i++) {
                goForward();
            }
        }
    }

    public void clearCache(boolean includeDiskFiles) {
        //no-op
    }

    public void clearCache() {
        //no-op
    }

    public void clearHistory() {
        history.clear();
        historyIndex = -1;
    }

    public void clearFormData() {
        //no-op
    }

    public void clearSslPreferences() {
        //no-op
    }

    public void clearMatches() {
        //no-op
    }

    public void clearView() {
        //no-op
    }

    public WebBackForwardList copyBackForwardList() {
        return new DroidWebBackForwardList(new ArrayList<>(history), historyIndex, currentTitle);
    }

    public android.print.PrintDocumentAdapter createPrintDocumentAdapter() {
        return createPrintDocumentAdapter("default");
    }

    public android.print.PrintDocumentAdapter createPrintDocumentAdapter(String documentName) {
        return new android.print.PrintDocumentAdapter() {
            @Override
            public void onLayout(android.print.PrintAttributes oldAttributes,
                    android.print.PrintAttributes newAttributes,
                    android.os.CancellationSignal cancellationSignal,
                    LayoutResultCallback callback,
                    android.os.Bundle extras) {
                if(callback != null) {
                    callback.onLayoutCancelled();
                }
            }

            @Override
            public void onWrite(android.print.PageRange[] pages,
                    android.os.ParcelFileDescriptor destination,
                    android.os.CancellationSignal cancellationSignal,
                    WriteResultCallback callback) {
                if(callback != null) {
                    callback.onWriteCancelled();
                }
            }
        };
    }

    public void findAllAsync(String find) {
        if(findListener != null) {
            findListener.onFindResultReceived(0, 0, true);
        }
    }

    public void findNext(boolean forward) {
        //no-op
    }

    public void setFindListener(FindListener listener) {
        this.findListener = listener;
    }

    public android.net.http.SslCertificate getCertificate() {
        return null;
    }

    public HitTestResult getHitTestResult() {
        return new HitTestResult();
    }

    public static ClassLoader getWebViewClassLoader() {
        return WebView.class.getClassLoader();
    }

    public android.os.Looper getWebViewLooper() {
        return android.os.Looper.getMainLooper();
    }

    public int getProgress() {
        return progress;
    }

    public int getContentHeight() {
        return getHeight();
    }

    public float getScale() {
        return 1.0f;
    }

    public android.graphics.Bitmap getFavicon() {
        return null;
    }

    public void setInitialScale(int scaleInPercent) {
        this.initialScale = scaleInPercent;
    }

    public void setRendererPriorityPolicy(int rendererRequestedPriority, boolean waivedWhenNotVisible) {
        //no-op
    }

    public boolean pageUp(boolean top) {
        return false;
    }

    public boolean pageDown(boolean bottom) {
        return false;
    }

    public boolean zoomIn() {
        return false;
    }

    public boolean zoomOut() {
        return false;
    }

    public void zoomBy(float zoomFactor) {
        //no-op
    }

    public void pauseTimers() {
        //no-op
    }

    public void resumeTimers() {
        //no-op
    }

    public void requestFocusNodeHref(android.os.Message hrefMsg) {
        //no-op
    }

    public void requestImageRef(android.os.Message msg) {
        //no-op
    }

    public void saveWebArchive(String filename) {
        saveWebArchive(filename, false, null);
    }

    public void saveWebArchive(String basename, boolean autoname, ValueCallback<String> callback) {
        if(callback != null) {
            callback.onReceiveValue(null);
        }
    }

    public WebBackForwardList saveState(android.os.Bundle outState) {
        return copyBackForwardList();
    }

    public WebBackForwardList restoreState(android.os.Bundle inState) {
        return copyBackForwardList();
    }

    public void postUrl(String url, byte[] postData) {
        loadUrlInternal(url);
    }

    public void postVisualStateCallback(long requestId, VisualStateCallback callback) {
        if(callback != null) {
            callback.onComplete(requestId);
        }
    }

    public void reload() {
        if(macWebView != null) {
            macWebView.reload();
        }
    }

    public void stopLoading() {
        //no-op
    }

    public String getUrl() {
        return currentUrl;
    }

    public String getOriginalUrl() {
        return currentUrl;
    }

    public String getTitle() {
        return currentTitle;
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if(macWebView != null) {
            boolean vis = visibility == VISIBLE && isShown();
            if(!vis) {
                nativeVisible = false;
                punchHoleRendered = false;
                macWebView.setVisible(false);
            } else {
                syncNativeFrame();
            }
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if(!ACTIVE_VIEWS.contains(this)) {
            ACTIVE_VIEWS.add(this);
        }
        ensureNativeCreated();
        syncNativeFrame();
    }

    @Override
    protected void onDetachedFromWindow() {
        ACTIVE_VIEWS.remove(this);
        destroy();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        syncNativeFrame();
    }

    private static Paint getClearPaint() {
        if(clearPaint == null) {
            Paint p = new Paint();
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            clearPaint = p;
        }
        return clearPaint;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Host host = activeHost;
        if(nativeVisible && macWebView != null && host != null && host.isWindowShowing()) {
            canvas.drawRect(0, 0, getWidth(), getHeight(), getClearPaint());
            punchHoleRendered = true;
        }
    }

    public void destroy() {
        ACTIVE_VIEWS.remove(this);
        nativeVisible = false;
        punchHoleRendered = false;
        if(macWebView != null) {
            macWebView.destroy();
            macWebView = null;
        }
    }

    public void onPause() {
        nativeVisible = false;
        punchHoleRendered = false;
        if(macWebView != null) {
            macWebView.setVisible(false);
        }
    }

    public void onResume() {
        syncNativeFrame();
    }

    private void ensureNativeCreated() {
        Host host = activeHost;
        if(macWebView != null || host == null || !MacWebView.isAvailable()) {
            return;
        }
        String winTitle = host.getWindowTitle();
        macWebView = new MacWebView(this);
        macWebView.create(winTitle != null ? winTitle : "", 0, 0, Math.max(100, getWidth()), Math.max(100, getHeight()));

        for(Map.Entry<String, Object> entry : jsInterfaces.entrySet()) {
            registerBridgeInterface(entry.getKey(), entry.getValue());
        }
        if(pendingHtml != null) {
            macWebView.loadHtml(pendingHtml, pendingBaseUrl);
        } else if(pendingUrl != null) {
            macWebView.loadUrl(pendingUrl);
        }
    }

    private void syncNativeFrame() {
        boolean prevVisible = nativeVisible;
        if(macWebView == null) {
            nativeVisible = false;
            punchHoleRendered = false;
            return;
        }
        Host host = activeHost;
        if(host == null || !host.isWindowShowing() || !isAttachedToWindow() || !isShown() || getAlpha() <= 0.01f) {
            nativeVisible = false;
            punchHoleRendered = false;
            macWebView.setVisible(false);
            if(prevVisible && host != null) {
                host.postToUi(this::invalidate);
            }
            return;
        }
        boolean visible = getGlobalVisibleRect(visibleRect);
        android.view.View root = getRootView();
        if(visible && root != null && root.getWidth() > 0 && root.getHeight() > 0) {
            visible = visibleRect.intersect(0, 0, root.getWidth(), root.getHeight());
        }
        if(!visible || visibleRect.width() < 1 || visibleRect.height() < 1) {
            nativeVisible = false;
            punchHoleRendered = false;
            macWebView.setVisible(false);
            if(prevVisible) {
                host.postToUi(this::invalidate);
            }
            return;
        }
        int x = host.getCanvasOffsetX() + visibleRect.left;
        int y = host.getCanvasOffsetY() + visibleRect.top;
        nativeVisible = true;
        macWebView.setVisible(true);
        macWebView.setFrame(x, y, visibleRect.width(), visibleRect.height());
        if(!prevVisible) {
            host.postToUi(this::invalidate);
        }
    }

    private void registerBridgeInterface(String name, Object target) {
        List<String> methodNames = new ArrayList<>();
        for(Method m : target.getClass().getMethods()) {
            if(m.isAnnotationPresent(JavascriptInterface.class)) {
                methodNames.add(m.getName());
            }
        }
        macWebView.registerJsInterface(name, methodNames.toArray(new String[0]));
    }

    private void dispatchToUi(Runnable action) {
        Host host = activeHost;
        if(host != null) {
            host.postToUi(action);
        }
    }

    @Override
    public void onPageStarted(String url) {
        this.currentUrl = url;
        this.progress = 10;
        dispatchToUi(() -> {
            if(client != null) {
                client.onPageStarted(this, url, null);
            }
        });
    }

    @Override
    public void onPageFinished(String url) {
        this.currentUrl = url;
        this.progress = 100;
        if(url != null && !url.isEmpty()) {
            if(historyIndex < 0 || !url.equals(history.get(historyIndex))) {
                while(history.size() > historyIndex + 1) {
                    history.remove(history.size() - 1);
                }
                history.add(url);
                historyIndex = history.size() - 1;
            }
        }
        dispatchToUi(() -> {
            if(client != null) {
                client.onPageFinished(this, url);
            }
        });
    }

    @Override
    public String onJsCall(String iface, String method, String argsJson) {
        Object target = jsInterfaces.get(iface);
        if(target == null || method == null) {
            return "";
        }
        List<String> args = parseJsonStringArray(argsJson);
        for(Method m : target.getClass().getMethods()) {
            if(!m.getName().equals(method) || !m.isAnnotationPresent(JavascriptInterface.class)) {
                continue;
            }
            if(m.getParameterCount() != args.size()) {
                continue;
            }
            try {
                Class<?>[] pTypes = m.getParameterTypes();
                Object[] converted = new Object[pTypes.length];
                for(int i = 0; i < pTypes.length; i++) {
                    converted[i] = convertArg(args.get(i), pTypes[i]);
                }
                Object res = m.invoke(target, converted);
                return res != null ? res.toString() : "";
            } catch(Exception e) {
                e.printStackTrace();
                return "";
            }
        }
        return "";
    }

    private static Object convertArg(String raw, Class<?> type) {
        if(type == String.class) {
            return raw;
        }
        if(type == int.class || type == Integer.class) {
            return Integer.parseInt(raw);
        }
        if(type == long.class || type == Long.class) {
            return Long.parseLong(raw);
        }
        if(type == boolean.class || type == Boolean.class) {
            return Boolean.parseBoolean(raw);
        }
        if(type == double.class || type == Double.class) {
            return Double.parseDouble(raw);
        }
        return raw;
    }

    private static List<String> parseJsonStringArray(String json) {
        List<String> out = new ArrayList<>();
        if(json == null) {
            return out;
        }
        String s = json.trim();
        if(s.length() < 2 || s.charAt(0) != '[') {
            return out;
        }
        int i = 1;
        int n = s.length() - 1;
        while(i < n) {
            char c = s.charAt(i);
            if(Character.isWhitespace(c) || c == ',') {
                i++;
                continue;
            }
            if(c == '"') {
                i++;
                StringBuilder sb = new StringBuilder();
                while(i < n) {
                    char ch = s.charAt(i++);
                    if(ch == '\\' && i < n) {
                        char esc = s.charAt(i++);
                        switch(esc) {
                            case 'n': sb.append('\n'); break;
                            case 'r': sb.append('\r'); break;
                            case 't': sb.append('\t'); break;
                            default: sb.append(esc); break;
                        }
                    } else if(ch == '"') {
                        break;
                    } else {
                        sb.append(ch);
                    }
                }
                out.add(sb.toString());
            } else {
                int start = i;
                while(i < n && s.charAt(i) != ',') {
                    i++;
                }
                out.add(s.substring(start, i).trim());
            }
        }
        return out;
    }

    private static final class DroidWebSettings extends WebSettings {
        private boolean navDump;
        private boolean supportZoom = true;
        private boolean mediaPlaybackRequiresUserGesture = true;
        private boolean builtInZoomControls;
        private boolean displayZoomControls = true;
        private boolean allowFileAccess = true;
        private boolean allowContentAccess = true;
        private boolean loadWithOverviewMode;
        private boolean smoothTransition;
        private boolean useWebViewBackgroundForOverscroll;
        private boolean saveFormData = true;
        private boolean savePassword;
        private int textZoom = 100;
        private boolean acceptThirdPartyCookies;
        private ZoomDensity defaultZoom = ZoomDensity.MEDIUM;
        private boolean lightTouchEnabled;
        private int userAgent;
        private boolean useWideViewPort;
        private boolean supportMultipleWindows;
        private LayoutAlgorithm layoutAlgorithm = LayoutAlgorithm.NARROW_COLUMNS;
        private String standardFontFamily = "sans-serif";
        private String fixedFontFamily = "monospace";
        private String sansSerifFontFamily = "sans-serif";
        private String serifFontFamily = "serif";
        private String cursiveFontFamily = "cursive";
        private String fantasyFontFamily = "fantasy";
        private int minimumFontSize = 8;
        private int minimumLogicalFontSize = 8;
        private int defaultFontSize = 16;
        private int defaultFixedFontSize = 13;
        private boolean loadsImagesAutomatically = true;
        private boolean blockNetworkImage;
        private boolean blockNetworkLoads;
        private boolean javaScriptEnabled;
        private boolean allowUniversalAccessFromFileURLs;
        private boolean allowFileAccessFromFileURLs;
        private boolean pluginsEnabled;
        private PluginState pluginState = PluginState.OFF;
        private String databasePath = "";
        private String geolocationDatabasePath = "";
        private boolean databaseEnabled;
        private boolean domStorageEnabled;
        private boolean geolocationEnabled = true;
        private boolean javaScriptCanOpenWindowsAutomatically;
        private String defaultTextEncodingName = "UTF-8";
        private String userAgentString = "Mozilla/5.0 (Macintosh; mAPK) AppleWebKit/605.1.15";
        private RenderPriority renderPriority = RenderPriority.NORMAL;
        private int cacheMode = LOAD_DEFAULT;
        private int mixedContentMode = MIXED_CONTENT_NEVER_ALLOW;
        private boolean videoOverlayEnabled = true;
        private boolean offscreenPreRaster;
        private boolean safeBrowsingEnabled = true;
        private int forceDark = FORCE_DARK_OFF;
        private boolean algorithmicDarkeningAllowed;
        private int disabledActionModeMenuItems;

        @Override public void setNavDump(boolean enabled) { navDump = enabled; }
        @Override public boolean getNavDump() { return navDump; }
        @Override public void setSupportZoom(boolean support) { supportZoom = support; }
        @Override public boolean supportZoom() { return supportZoom; }
        @Override public void setMediaPlaybackRequiresUserGesture(boolean require) { mediaPlaybackRequiresUserGesture = require; }
        @Override public boolean getMediaPlaybackRequiresUserGesture() { return mediaPlaybackRequiresUserGesture; }
        @Override public void setBuiltInZoomControls(boolean enabled) { builtInZoomControls = enabled; }
        @Override public boolean getBuiltInZoomControls() { return builtInZoomControls; }
        @Override public void setDisplayZoomControls(boolean enabled) { displayZoomControls = enabled; }
        @Override public boolean getDisplayZoomControls() { return displayZoomControls; }
        @Override public void setAllowFileAccess(boolean allow) { allowFileAccess = allow; }
        @Override public boolean getAllowFileAccess() { return allowFileAccess; }
        @Override public void setAllowContentAccess(boolean allow) { allowContentAccess = allow; }
        @Override public boolean getAllowContentAccess() { return allowContentAccess; }
        @Override public void setLoadWithOverviewMode(boolean overview) { loadWithOverviewMode = overview; }
        @Override public boolean getLoadWithOverviewMode() { return loadWithOverviewMode; }
        @Override public void setEnableSmoothTransition(boolean enable) { smoothTransition = enable; }
        @Override public boolean enableSmoothTransition() { return smoothTransition; }
        @Override public void setUseWebViewBackgroundForOverscrollBackground(boolean view) { useWebViewBackgroundForOverscroll = view; }
        @Override public boolean getUseWebViewBackgroundForOverscrollBackground() { return useWebViewBackgroundForOverscroll; }
        @Override public void setSaveFormData(boolean save) { saveFormData = save; }
        @Override public boolean getSaveFormData() { return saveFormData; }
        @Override public void setSavePassword(boolean save) { savePassword = save; }
        @Override public boolean getSavePassword() { return savePassword; }
        @Override public void setTextZoom(int textZoom) { this.textZoom = textZoom; }
        @Override public int getTextZoom() { return textZoom; }
        @Override public void setAcceptThirdPartyCookies(boolean accept) { acceptThirdPartyCookies = accept; }
        @Override public boolean getAcceptThirdPartyCookies() { return acceptThirdPartyCookies; }
        @Override public void setDefaultZoom(ZoomDensity zoom) { defaultZoom = zoom; }
        @Override public ZoomDensity getDefaultZoom() { return defaultZoom; }
        @Override public void setLightTouchEnabled(boolean enabled) { lightTouchEnabled = enabled; }
        @Override public boolean getLightTouchEnabled() { return lightTouchEnabled; }
        @Override public void setUserAgent(int ua) { userAgent = ua; }
        @Override public int getUserAgent() { return userAgent; }
        @Override public void setUseWideViewPort(boolean use) { useWideViewPort = use; }
        @Override public boolean getUseWideViewPort() { return useWideViewPort; }
        @Override public void setSupportMultipleWindows(boolean support) { supportMultipleWindows = support; }
        @Override public boolean supportMultipleWindows() { return supportMultipleWindows; }
        @Override public void setLayoutAlgorithm(LayoutAlgorithm l) { layoutAlgorithm = l; }
        @Override public LayoutAlgorithm getLayoutAlgorithm() { return layoutAlgorithm; }
        @Override public void setStandardFontFamily(String font) { standardFontFamily = font; }
        @Override public String getStandardFontFamily() { return standardFontFamily; }
        @Override public void setFixedFontFamily(String font) { fixedFontFamily = font; }
        @Override public String getFixedFontFamily() { return fixedFontFamily; }
        @Override public void setSansSerifFontFamily(String font) { sansSerifFontFamily = font; }
        @Override public String getSansSerifFontFamily() { return sansSerifFontFamily; }
        @Override public void setSerifFontFamily(String font) { serifFontFamily = font; }
        @Override public String getSerifFontFamily() { return serifFontFamily; }
        @Override public void setCursiveFontFamily(String font) { cursiveFontFamily = font; }
        @Override public String getCursiveFontFamily() { return cursiveFontFamily; }
        @Override public void setFantasyFontFamily(String font) { fantasyFontFamily = font; }
        @Override public String getFantasyFontFamily() { return fantasyFontFamily; }
        @Override public void setMinimumFontSize(int size) { minimumFontSize = size; }
        @Override public int getMinimumFontSize() { return minimumFontSize; }
        @Override public void setMinimumLogicalFontSize(int size) { minimumLogicalFontSize = size; }
        @Override public int getMinimumLogicalFontSize() { return minimumLogicalFontSize; }
        @Override public void setDefaultFontSize(int size) { defaultFontSize = size; }
        @Override public int getDefaultFontSize() { return defaultFontSize; }
        @Override public void setDefaultFixedFontSize(int size) { defaultFixedFontSize = size; }
        @Override public int getDefaultFixedFontSize() { return defaultFixedFontSize; }
        @Override public void setLoadsImagesAutomatically(boolean flag) { loadsImagesAutomatically = flag; }
        @Override public boolean getLoadsImagesAutomatically() { return loadsImagesAutomatically; }
        @Override public void setBlockNetworkImage(boolean flag) { blockNetworkImage = flag; }
        @Override public boolean getBlockNetworkImage() { return blockNetworkImage; }
        @Override public void setBlockNetworkLoads(boolean flag) { blockNetworkLoads = flag; }
        @Override public boolean getBlockNetworkLoads() { return blockNetworkLoads; }
        @Override public void setJavaScriptEnabled(boolean flag) { javaScriptEnabled = flag; }
        @Override public boolean getJavaScriptEnabled() { return javaScriptEnabled; }
        @Override public void setAllowUniversalAccessFromFileURLs(boolean flag) { allowUniversalAccessFromFileURLs = flag; }
        @Override public boolean getAllowUniversalAccessFromFileURLs() { return allowUniversalAccessFromFileURLs; }
        @Override public void setAllowFileAccessFromFileURLs(boolean flag) { allowFileAccessFromFileURLs = flag; }
        @Override public boolean getAllowFileAccessFromFileURLs() { return allowFileAccessFromFileURLs; }
        @Override public void setPluginsEnabled(boolean flag) { pluginsEnabled = flag; }
        @Override public boolean getPluginsEnabled() { return pluginsEnabled; }
        @Override public void setPluginState(PluginState state) { pluginState = state; }
        @Override public PluginState getPluginState() { return pluginState; }
        @Override public void setDatabasePath(String path) { databasePath = path; }
        @Override public String getDatabasePath() { return databasePath; }
        @Override public void setGeolocationDatabasePath(String path) { geolocationDatabasePath = path; }
        @Override public void setDatabaseEnabled(boolean flag) { databaseEnabled = flag; }
        @Override public boolean getDatabaseEnabled() { return databaseEnabled; }
        @Override public void setDomStorageEnabled(boolean flag) { domStorageEnabled = flag; }
        @Override public boolean getDomStorageEnabled() { return domStorageEnabled; }
        @Override public void setGeolocationEnabled(boolean flag) { geolocationEnabled = flag; }
        @Override public void setJavaScriptCanOpenWindowsAutomatically(boolean flag) { javaScriptCanOpenWindowsAutomatically = flag; }
        @Override public boolean getJavaScriptCanOpenWindowsAutomatically() { return javaScriptCanOpenWindowsAutomatically; }
        @Override public void setDefaultTextEncodingName(String encoding) { defaultTextEncodingName = encoding; }
        @Override public String getDefaultTextEncodingName() { return defaultTextEncodingName; }
        @Override public void setUserAgentString(String ua) { userAgentString = ua; }
        @Override public String getUserAgentString() { return userAgentString; }
        @Override public void setNeedInitialFocus(boolean flag) {}
        @Override public void setRenderPriority(RenderPriority priority) { renderPriority = priority; }
        @Override public void setCacheMode(int mode) { cacheMode = mode; }
        @Override public int getCacheMode() { return cacheMode; }
        @Override public void setMixedContentMode(int mode) { mixedContentMode = mode; }
        @Override public int getMixedContentMode() { return mixedContentMode; }
        @Override public void setVideoOverlayForEmbeddedEncryptedVideoEnabled(boolean flag) { videoOverlayEnabled = flag; }
        @Override public boolean getVideoOverlayForEmbeddedEncryptedVideoEnabled() { return videoOverlayEnabled; }
        @Override public void setOffscreenPreRaster(boolean enabled) { offscreenPreRaster = enabled; }
        @Override public boolean getOffscreenPreRaster() { return offscreenPreRaster; }
        @Override public void setSafeBrowsingEnabled(boolean enabled) { safeBrowsingEnabled = enabled; }
        @Override public boolean getSafeBrowsingEnabled() { return safeBrowsingEnabled; }
        @Override public void setForceDark(int forceDark) { this.forceDark = forceDark; }
        @Override public int getForceDark() { return forceDark; }
        @Override public void setAlgorithmicDarkeningAllowed(boolean allow) { algorithmicDarkeningAllowed = allow; }
        @Override public boolean isAlgorithmicDarkeningAllowed() { return algorithmicDarkeningAllowed; }
        @Override public void setDisabledActionModeMenuItems(int menuItems) { disabledActionModeMenuItems = menuItems; }
        @Override public int getDisabledActionModeMenuItems() { return disabledActionModeMenuItems; }
    }

    public static class HitTestResult {
        public static final int UNKNOWN_TYPE = 0;
        public static final int ANCHOR_TYPE = 1;
        public static final int PHONE_TYPE = 2;
        public static final int GEO_TYPE = 3;
        public static final int EMAIL_TYPE = 4;
        public static final int IMAGE_TYPE = 5;
        public static final int IMAGE_ANCHOR_TYPE = 6;
        public static final int SRC_ANCHOR_TYPE = 7;
        public static final int SRC_IMAGE_ANCHOR_TYPE = 8;
        public static final int EDIT_TEXT_TYPE = 9;

        private int type = UNKNOWN_TYPE;
        private String extra;

        public int getType() {
            return type;
        }

        public String getExtra() {
            return extra;
        }

        public void setType(int type) {
            this.type = type;
        }

        public void setExtra(String extra) {
            this.extra = extra;
        }
    }

    public class WebViewTransport {
        private WebView webview;

        public synchronized void setWebView(WebView webview) {
            this.webview = webview;
        }

        public synchronized WebView getWebView() {
            return webview;
        }
    }

    public interface FindListener {
        void onFindResultReceived(int activeMatchOrdinal, int numberOfMatches, boolean isDoneCounting);
    }

    public static abstract class VisualStateCallback {
        public abstract void onComplete(long requestId);
    }

    private static final class DroidWebHistoryItem extends WebHistoryItem {
        private final int id;
        private final String url;
        private final String title;

        DroidWebHistoryItem(int id, String url, String title) {
            this.id = id;
            this.url = url;
            this.title = title;
        }

        @Override
        public int getId() {
            return id;
        }

        @Override
        public String getUrl() {
            return url;
        }

        @Override
        public String getOriginalUrl() {
            return url;
        }

        @Override
        public String getTitle() {
            return title;
        }

        @Override
        public android.graphics.Bitmap getFavicon() {
            return null;
        }

        @Override
        protected WebHistoryItem clone() {
            return new DroidWebHistoryItem(id, url, title);
        }
    }

    private static final class DroidWebBackForwardList extends WebBackForwardList {
        private final List<DroidWebHistoryItem> items;
        private final int currentIndex;

        DroidWebBackForwardList(List<String> urls, int currentIndex, String currentTitle) {
            this.items = new ArrayList<>(urls.size());
            for(int i = 0; i < urls.size(); i++) {
                String u = urls.get(i);
                String t = i == currentIndex ? currentTitle : u;
                items.add(new DroidWebHistoryItem(i, u, t));
            }
            this.currentIndex = currentIndex;
        }

        private DroidWebBackForwardList(List<DroidWebHistoryItem> items, int currentIndex) {
            this.items = new ArrayList<>(items);
            this.currentIndex = currentIndex;
        }

        @Override
        public synchronized WebHistoryItem getCurrentItem() {
            if(currentIndex < 0 || currentIndex >= items.size()) {
                return null;
            }
            return items.get(currentIndex);
        }

        @Override
        public synchronized int getCurrentIndex() {
            return currentIndex;
        }

        @Override
        public synchronized WebHistoryItem getItemAtIndex(int index) {
            if(index < 0 || index >= items.size()) {
                return null;
            }
            return items.get(index);
        }

        @Override
        public synchronized int getSize() {
            return items.size();
        }

        @Override
        protected synchronized WebBackForwardList clone() {
            return new DroidWebBackForwardList(items, currentIndex);
        }
    }

    public class PrivateAccess {
    }
}