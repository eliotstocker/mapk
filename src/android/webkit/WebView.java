package android.webkit;

import android.content.Context;
import android.net.Uri;
import android.util.AttributeSet;
import android.view.View;
import mapk.runtime.AndroidHost;
import mapk.runtime.MacWebView;
import java.awt.Color;
import java.awt.Point;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.HierarchyBoundsAdapter;
import java.awt.event.HierarchyEvent;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

public class WebView extends View implements MacWebView.Listener {
    private final WebSettings settings = new WebSettings();
    private WebViewClient client = new WebViewClient();
    private WebChromeClient chromeClient = new WebChromeClient();
    private final Map<String, Object> jsInterfaces = new LinkedHashMap<>();
    private final List<String> history = new ArrayList<>();
    private int historyIndex = -1;

    private MacWebView macWebView;
    private String pendingUrl;
    private String pendingHtml;
    private String pendingBaseUrl;
    private String currentUrl;
    private JLabel placeholderLabel;

    public WebView(Context context) {
        this(context, null);
    }

    public WebView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public WebView(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public WebView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    @Override
    protected JComponent createSwingComponent() {
        JPanel panel = new JPanel(new java.awt.BorderLayout());
        panel.setOpaque(true);
        panel.setBackground(new Color(0xF8F9FB));
        placeholderLabel = new JLabel("WKWebView", SwingConstants.CENTER);
        placeholderLabel.setForeground(new Color(0x8892A0));
        panel.add(placeholderLabel, java.awt.BorderLayout.CENTER);

        panel.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                syncNativeFrame();
            }

            @Override
            public void componentMoved(ComponentEvent e) {
                syncNativeFrame();
            }

            @Override
            public void componentShown(ComponentEvent e) {
                if(macWebView != null) {
                    macWebView.setVisible(true);
                    syncNativeFrame();
                }
            }

            @Override
            public void componentHidden(ComponentEvent e) {
                if(macWebView != null) {
                    macWebView.setVisible(false);
                }
            }
        });
        panel.addHierarchyBoundsListener(new HierarchyBoundsAdapter() {
            @Override
            public void ancestorMoved(HierarchyEvent e) {
                syncNativeFrame();
            }

            @Override
            public void ancestorResized(HierarchyEvent e) {
                syncNativeFrame();
            }
        });
        return panel;
    }

    public WebSettings getSettings() {
        return settings;
    }

    public void setWebViewClient(WebViewClient client) {
        this.client = client != null ? client : new WebViewClient();
    }

    public void setWebChromeClient(WebChromeClient client) {
        this.chromeClient = client != null ? client : new WebChromeClient();
    }

    public void loadUrl(String url) {
        if(url == null) {
            return;
        }
        this.currentUrl = url;
        this.pendingUrl = url;
        this.pendingHtml = null;
        if(macWebView != null) {
            macWebView.loadUrl(url);
        }
        if(placeholderLabel != null) {
            placeholderLabel.setText("WKWebView: " + url);
        }
    }

    public void loadData(String data, String mimeType, String encoding) {
        loadDataWithBaseURL("about:blank", data, mimeType, encoding, null);
    }

    public void loadDataWithBaseURL(String baseUrl, String data, String mimeType, String encoding, String historyUrl) {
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
                SwingUtilities.invokeLater(() -> resultCallback.onReceiveValue(res));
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

    public void goForward() {
        if(historyIndex + 1 < history.size()) {
            historyIndex++;
        }
        if(macWebView != null) {
            macWebView.goForward();
        }
    }

    public void reload() {
        if(macWebView != null) {
            macWebView.reload();
        }
    }

    public String getUrl() {
        return currentUrl;
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if(macWebView != null) {
            macWebView.setVisible(visibility == VISIBLE);
        }
    }

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureNativeCreated();
        syncNativeFrame();
        SwingUtilities.invokeLater(this::syncNativeFrame);
    }

    @Override
    public void onDetachedFromWindow() {
        destroy();
        super.onDetachedFromWindow();
    }

    public void destroy() {
        if(macWebView != null) {
            macWebView.destroy();
            macWebView = null;
        }
    }

    private void ensureNativeCreated() {
        if(macWebView != null || !MacWebView.isAvailable()) {
            return;
        }
        AndroidHost host = getContext() != null ? getContext().getMapkHost() : null;
        if(host != null && host.isHeadless()) {
            return;
        }
        String winTitle = host != null ? host.getWindowTitle() : "";
        macWebView = new MacWebView(this);
        macWebView.create(winTitle, 0, 0, Math.max(100, component.getWidth()), Math.max(100, component.getHeight()));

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
        if(macWebView == null) {
            return;
        }
        JRootPane root = SwingUtilities.getRootPane(component);
        if(root == null || !component.isShowing()) {
            macWebView.setVisible(false);
            return;
        }
        Point pt = SwingUtilities.convertPoint(component, 0, 0, root);
        int w = component.getWidth();
        int h = component.getHeight();
        if(w < 1 || h < 1) {
            macWebView.setVisible(false);
            return;
        }
        macWebView.setVisible(getVisibility() == VISIBLE);
        macWebView.setFrame(pt.x, pt.y, w, h);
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

    @Override
    public void onPageStarted(String url) {
        this.currentUrl = url;
        SwingUtilities.invokeLater(() -> {
            if(client != null) {
                client.onPageStarted(this, url, null);
            }
        });
    }

    @Override
    public void onPageFinished(String url) {
        this.currentUrl = url;
        if(url != null && !url.isEmpty()) {
            if(historyIndex < 0 || !url.equals(history.get(historyIndex))) {
                while(history.size() > historyIndex + 1) {
                    history.remove(history.size() - 1);
                }
                history.add(url);
                historyIndex = history.size() - 1;
            }
        }
        SwingUtilities.invokeLater(() -> {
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
}
