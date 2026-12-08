package mapk.layoutlib;

import com.android.ide.common.rendering.api.AssetRepository;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class ApkAssetRepository extends AssetRepository {
    private static final String FW_PREFIX = "framework:";
    private static final String APK_PREFIX = "apk:";

    private final ZipFile frameworkZip;
    private final ZipFile apkZip;

    ApkAssetRepository(ZipFile frameworkZip, ZipFile apkZip) {
        this.frameworkZip = frameworkZip;
        this.apkZip = apkZip;
    }

    @Override
    public boolean isSupported() {
        return true;
    }

    @Override
    public boolean isFileResource(String path) {
        return path != null
            && (path.startsWith(FW_PREFIX) || path.startsWith(APK_PREFIX) || path.startsWith("res/"));
    }

    @Override
    public InputStream openAsset(String path, int mode) throws IOException {
        if(path == null || path.length() < 1) {
            throw new FileNotFoundException("Empty asset path");
        }
        String normalized = path.startsWith("/") ? path.substring(1) : path;
        String entryName = normalized.startsWith("assets/") ? normalized : ("assets/" + normalized);
        byte[] bytes = readZipEntry(apkZip, entryName);
        if(bytes != null) {
            return new ByteArrayInputStream(bytes);
        }
        throw new FileNotFoundException("Asset not found: " + path);
    }

    @Override
    public InputStream openNonAsset(int cookie, String path, int mode) throws IOException {
        if(path == null) {
            throw new FileNotFoundException("Null asset path");
        }
        byte[] bytes = readBytesForPath(frameworkZip, apkZip, path);
        if(bytes != null) {
            return new ByteArrayInputStream(bytes);
        }
        throw new FileNotFoundException("Asset not found: " + path);
    }

    static byte[] readBytesForPath(ZipFile frameworkZip, ZipFile apkZip, String path) throws IOException {
        if(path == null) {
            return null;
        }
        if(path.startsWith(FW_PREFIX)) {
            return readZipEntry(frameworkZip, path.substring(FW_PREFIX.length()));
        }
        if(path.startsWith(APK_PREFIX)) {
            return readZipEntry(apkZip, path.substring(APK_PREFIX.length()));
        }
        byte[] bytes = readZipEntry(apkZip, path);
        if(bytes != null) {
            return bytes;
        }
        bytes = readZipEntry(frameworkZip, path);
        if(bytes != null) {
            return bytes;
        }
        File file = new File(path);
        if(file.isFile()) {
            return Files.readAllBytes(file.toPath());
        }
        return null;
    }

    private static byte[] readZipEntry(ZipFile zip, String entryPath) throws IOException {
        if(zip == null || entryPath == null) {
            return null;
        }
        String clean = entryPath.startsWith("/") ? entryPath.substring(1) : entryPath;
        ZipEntry entry = zip.getEntry(clean);
        if(entry == null) {
            return null;
        }
        try(InputStream in = zip.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }
}
