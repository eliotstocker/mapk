package mapk.layoutlib;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import mapk.runtime.MacVideoCodec;

public final class MediaMetadataBridge {
    private static final Map<Object, String> SOURCES =
        Collections.synchronizedMap(new IdentityHashMap<>());

    private MediaMetadataBridge() {
    }

    public static AssetFileDescriptor openAssetFd(AssetManager am, String fileName) throws IOException {
        if(am == null || fileName == null || fileName.isEmpty()) {
            throw new FileNotFoundException("Null asset file name");
        }
        byte[] bytes;
        try(InputStream in = am.open(fileName)) {
            bytes = in.readAllBytes();
        }
        File cacheDir = new File(System.getProperty("user.home"), ".mapk/cache/assets");
        if(!cacheDir.exists()) {
            cacheDir.mkdirs();
        }
        String safeName = fileName.replace('/', '_').replace('\\', '_');
        String hash = sha256Hex(bytes);
        File cached = new File(cacheDir, hash + "_" + safeName);
        if(!cached.isFile() || cached.length() != bytes.length) {
            Files.write(cached.toPath(), bytes);
        }
        ParcelFileDescriptor pfd = PosixParcelFileDescriptor.open(cached, ParcelFileDescriptor.MODE_READ_ONLY);
        return new AssetFileDescriptor(pfd, 0L, bytes.length);
    }

    public static void setDataSourcePath(Object mmr, String path) {
        if(mmr == null || path == null || path.isEmpty()) {
            throw new IllegalArgumentException("Invalid data source path");
        }
        if(path.startsWith("file://")) {
            path = Uri.parse(path).getPath();
        }
        SOURCES.put(mmr, path);
    }

    public static void setDataSourcePathMap(Object mmr, String path, Map<?, ?> headers) {
        setDataSourcePath(mmr, path);
    }

    public static void setDataSourceFd(Object mmr, FileDescriptor fd, long offset, long length) {
        if(mmr == null) {
            return;
        }
        File f = PosixParcelFileDescriptor.lookupFile(fd);
        if(f == null || !f.isFile()) {
            throw new IllegalArgumentException("Unsupported FileDescriptor");
        }
        SOURCES.put(mmr, f.getAbsolutePath());
    }

    public static void setDataSourceFdSimple(Object mmr, FileDescriptor fd) {
        setDataSourceFd(mmr, fd, 0L, 0L);
    }

    public static void setDataSourceUri(Object mmr, Context ctx, Uri uri) {
        if(mmr == null || uri == null) {
            throw new IllegalArgumentException("Null uri");
        }
        String raw = uri.toString();
        String scheme = uri.getScheme();
        if(scheme == null || "file".equals(scheme)) {
            if(raw.startsWith("file:///android_asset/") && ctx != null) {
                try(AssetFileDescriptor afd = openAssetFd(
                        ctx.getAssets(), raw.substring("file:///android_asset/".length()))) {
                    setDataSourceFd(mmr, afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                    return;
                } catch(IOException e) {
                    throw new IllegalArgumentException("Failed opening asset uri: " + raw, e);
                }
            }
            setDataSourcePath(mmr, uri.getPath());
            return;
        }
        if("asset".equals(scheme) && ctx != null) {
            String assetPath = uri.getPath();
            if(assetPath != null && assetPath.startsWith("/")) {
                assetPath = assetPath.substring(1);
            }
            try(AssetFileDescriptor afd = openAssetFd(ctx.getAssets(), assetPath)) {
                setDataSourceFd(mmr, afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                return;
            } catch(IOException e) {
                throw new IllegalArgumentException("Failed opening asset uri: " + raw, e);
            }
        }
        if(ctx != null) {
            try(AssetFileDescriptor afd = ctx.getContentResolver().openAssetFileDescriptor(uri, "r")) {
                if(afd != null) {
                    setDataSourceFd(mmr, afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                    return;
                }
            } catch(IOException ignored) {
            }
        }
        throw new IllegalArgumentException("Unsupported uri: " + raw);
    }

    public static Bitmap getFrameAtTime(Object mmr, long timeUs, int option,
            int dstWidth, int dstHeight, Object params) {
        String path = mmr != null ? SOURCES.get(mmr) : null;
        if(path == null || path.isEmpty() || !MacVideoCodec.isAvailable()) {
            return null;
        }
        int[] dims = new int[2];
        int[] pixels = MacVideoCodec.extractFrame(path, timeUs, dims);
        if(pixels == null || dims[0] < 1 || dims[1] < 1) {
            return null;
        }
        Bitmap bmp = Bitmap.createBitmap(pixels, dims[0], dims[1], Bitmap.Config.ARGB_8888);
        if(dstWidth > 0 && dstHeight > 0 && (dstWidth != dims[0] || dstHeight != dims[1])) {
            Bitmap scaled = Bitmap.createScaledBitmap(bmp, dstWidth, dstHeight, true);
            if(scaled != bmp) {
                bmp.recycle();
            }
            return scaled;
        }
        return bmp;
    }

    public static String extractMetadata(Object mmr, int keyCode) {
        String path = mmr != null ? SOURCES.get(mmr) : null;
        if(path == null || path.isEmpty() || !MacVideoCodec.isAvailable()) {
            return null;
        }
        long[] meta = MacVideoCodec.extractMetadata(path);
        if(meta == null || meta.length < 6) {
            return null;
        }
        switch(keyCode) {
            case MediaMetadataRetriever.METADATA_KEY_DURATION:
                return Long.toString(meta[0]);
            case MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH:
                return meta[4] != 0 ? Long.toString(meta[1]) : null;
            case MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT:
                return meta[4] != 0 ? Long.toString(meta[2]) : null;
            case MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION:
                return meta[4] != 0 ? Long.toString(meta[3]) : null;
            case MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO:
                return meta[4] != 0 ? "yes" : null;
            case MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO:
                return meta[5] != 0 ? "yes" : null;
            default:
                return null;
        }
    }

    public static void release(Object mmr) {
        if(mmr != null) {
            SOURCES.remove(mmr);
        }
    }

    public static void releaseAll() {
        SOURCES.clear();
    }

    private static String sha256Hex(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(16);
            for(int i = 0; i < 8 && i < digest.length; i++) {
                sb.append(String.format("%02x", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch(Exception e) {
            return Integer.toHexString(data.length);
        }
    }
}
