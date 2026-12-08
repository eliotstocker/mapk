package android.graphics;

import android.content.res.Resources;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;

public class BitmapFactory {
    public static Bitmap decodeByteArray(byte[] data, int offset, int length) {
        if(data == null || length < 1) {
            return null;
        }
        try(ByteArrayInputStream in = new ByteArrayInputStream(data, offset, length)) {
            return decodeStream(in);
        } catch(IOException e) {
            return null;
        }
    }

    public static Bitmap decodeStream(InputStream is) {
        if(is == null) {
            return null;
        }
        try {
            BufferedImage img = ImageIO.read(is);
            return img != null ? new Bitmap(img) : null;
        } catch(IOException e) {
            return null;
        }
    }

    public static Bitmap decodeResource(Resources res, int id) {
        if(res == null) {
            return null;
        }
        try(InputStream in = res.openRawResource(id)) {
            return decodeStream(in);
        } catch(Exception e) {
            return null;
        }
    }
}
