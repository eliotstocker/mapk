package android.webkit;

public class WebSettings {
    private boolean javaScriptEnabled = true;
    private boolean domStorageEnabled = true;
    private String userAgent = "Mozilla/5.0 (Macintosh; ARM64 Mac OS X) mAPK/0.1";

    public void setJavaScriptEnabled(boolean flag) {
        this.javaScriptEnabled = flag;
    }

    public boolean getJavaScriptEnabled() {
        return javaScriptEnabled;
    }

    public void setDomStorageEnabled(boolean flag) {
        this.domStorageEnabled = flag;
    }

    public boolean getDomStorageEnabled() {
        return domStorageEnabled;
    }

    public void setBuiltInZoomControls(boolean enabled) {
    }

    public void setUseWideViewPort(boolean use) {
    }

    public void setLoadWithOverviewMode(boolean overview) {
    }

    public void setUserAgentString(String ua) {
        if(ua != null) {
            this.userAgent = ua;
        }
    }

    public String getUserAgentString() {
        return userAgent;
    }
}
