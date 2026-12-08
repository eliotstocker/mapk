package android.net.http;

import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import javax.net.ssl.X509TrustManager;

public class X509TrustManagerExtensions {
    private final X509TrustManager trustManager;

    public X509TrustManagerExtensions(X509TrustManager tm) throws IllegalArgumentException {
        if(tm == null) {
            throw new IllegalArgumentException("tm == null");
        }
        this.trustManager = tm;
    }

    public List<X509Certificate> checkServerTrusted(X509Certificate[] chain, String authType, String host)
            throws CertificateException {
        trustManager.checkServerTrusted(chain, authType);
        return chain != null ? Arrays.asList(chain) : Collections.emptyList();
    }

    public List<X509Certificate> checkServerTrusted(X509Certificate[] chain, byte[] ocspData,
            byte[] tlsSctData, String authType, String host) throws CertificateException {
        return checkServerTrusted(chain, authType, host);
    }

    public boolean isUserAddedCertificate(X509Certificate cert) {
        return false;
    }

    public boolean isSameTrustConfiguration(String hostname1, String hostname2) {
        return true;
    }
}
