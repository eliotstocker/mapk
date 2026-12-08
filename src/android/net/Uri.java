package android.net;

import android.os.Parcelable;
import java.io.File;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

public class Uri implements Parcelable {
    private final String raw;
    private final URI parsed;

    private Uri(String raw) {
        this.raw = raw != null ? raw : "";
        URI u = null;
        try {
            u = URI.create(this.raw);
        } catch(Exception e) {
            //fallback to raw string
        }
        this.parsed = u;
    }

    public static Uri parse(String uriString) {
        return new Uri(uriString);
    }

    public static Uri fromFile(File file) {
        return new Uri(file != null ? file.toURI().toString() : "");
    }

    public static Uri fromParts(String scheme, String ssp, String fragment) {
        StringBuilder sb = new StringBuilder();
        if(scheme != null) {
            sb.append(scheme).append(":");
        }
        if(ssp != null) {
            sb.append(ssp);
        }
        if(fragment != null) {
            sb.append("#").append(fragment);
        }
        return new Uri(sb.toString());
    }

    public String getScheme() {
        return parsed != null ? parsed.getScheme() : null;
    }

    public String getHost() {
        return parsed != null ? parsed.getHost() : null;
    }

    public String getPath() {
        return parsed != null ? parsed.getPath() : raw;
    }

    public String getQuery() {
        return parsed != null ? parsed.getQuery() : null;
    }

    public String getQueryParameter(String key) {
        String q = getQuery();
        if(q == null || key == null) {
            return null;
        }
        for(String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            String k = eq > -1 ? pair.substring(0, eq) : pair;
            String decodedK = URLDecoder.decode(k, StandardCharsets.UTF_8);
            if(key.equals(decodedK)) {
                return eq > -1 ? URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8) : "";
            }
        }
        return null;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public String toString() {
        return raw;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Uri && raw.equals(((Uri) o).raw);
    }

    @Override
    public int hashCode() {
        return raw.hashCode();
    }
}
