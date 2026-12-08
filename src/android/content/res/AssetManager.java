package android.content.res;

import mapk.apk.ApkPackage;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class AssetManager {
    private final ApkPackage apk;

    public AssetManager(ApkPackage apk) {
        this.apk = apk;
    }

    public InputStream open(String fileName) throws IOException {
        if(apk == null) {
            throw new IOException("No APK attached");
        }
        String path = fileName.startsWith("assets/") ? fileName : ("assets/" + fileName);
        return apk.openEntry(path);
    }

    public String[] list(String path) throws IOException {
        if(apk == null) {
            throw new IOException("No APK attached");
        }
        String clean = path == null ? "" : path.trim();
        while(clean.startsWith("/")) {
            clean = clean.substring(1);
        }
        while(clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        if("assets".equals(clean)) {
            clean = "";
        } else if(clean.startsWith("assets/")) {
            clean = clean.substring("assets/".length());
        }
        String prefix = clean.isEmpty() ? "assets/" : ("assets/" + clean + "/");
        List<String> entries = apk.listEntries(prefix);
        Set<String> children = new LinkedHashSet<>();
        for(String entry : entries) {
            String rest = entry.substring(prefix.length());
            if(rest.isEmpty()) {
                continue;
            }
            int slash = rest.indexOf('/');
            children.add(slash > -1 ? rest.substring(0, slash) : rest);
        }
        return children.toArray(new String[0]);
    }
}
