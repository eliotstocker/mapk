package android.graphics;

import java.io.IOException;

public class ImageDecoder_Delegate {
    private static final Object DECODE_LOCK = new Object();

    static Bitmap decodeBitmapImpl(ImageDecoder.Source src, ImageDecoder.OnHeaderDecodedListener listener)
            throws IOException {
        if(src instanceof ImageDecoder.ResourceSource rs) {
            return BitmapFactory.decodeResource(rs.mResources, rs.mResId);
        }
        synchronized(DECODE_LOCK) {
            //serialize native ImageDecoder JNI calls to prevent cross-thread JNIEnv collisions
            return ImageDecoder.decodeBitmapImpl_Original(src, listener);
        }
    }
}
