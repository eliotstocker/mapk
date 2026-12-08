package android.webkit;

import java.util.HashMap;
import java.util.Map;

public class MimeTypeMap {
    private static final MimeTypeMap INSTANCE = new MimeTypeMap();
    private static final Map<String, String> EXT_MAP = new HashMap<>();

    static {
        EXT_MAP.put("mp3", "audio/mpeg");
        EXT_MAP.put("m4a", "audio/mp4");
        EXT_MAP.put("aac", "audio/aac");
        EXT_MAP.put("wav", "audio/wav");
        EXT_MAP.put("flac", "audio/flac");
        EXT_MAP.put("ogg", "audio/ogg");
        EXT_MAP.put("oga", "audio/ogg");
        EXT_MAP.put("opus", "audio/opus");
        EXT_MAP.put("m3u", "audio/x-mpegurl");
        EXT_MAP.put("m3u8", "audio/x-mpegurl");
        EXT_MAP.put("aiff", "audio/aiff");
        EXT_MAP.put("aif", "audio/aiff");
        EXT_MAP.put("caf", "audio/x-caf");
        EXT_MAP.put("mp4", "video/mp4");
    }

    public static MimeTypeMap getSingleton() {
        return INSTANCE;
    }

    public String getMimeTypeFromExtension(String extension) {
        if(extension == null) {
            return null;
        }
        return EXT_MAP.get(extension.toLowerCase());
    }
}
