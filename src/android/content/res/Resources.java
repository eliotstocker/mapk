package android.content.res;

import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import mapk.apk.ApkPackage;
import mapk.apk.ResourceTable;
import mapk.runtime.AppIconLoader;
import mapk.runtime.MacSystemBridge;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

public class Resources {
    private final ApkPackage apk;
    private final DisplayMetrics metrics = new DisplayMetrics();
    private final Configuration config = new Configuration();

    public Resources(ApkPackage apk, float density) {
        this.apk = apk;
        this.metrics.density = density;
        this.metrics.scaledDensity = density;
        boolean dark = MacSystemBridge.isDarkMode();
        if(apk != null) {
            apk.resources.setNightMode(dark);
        }
        boolean tv = apk != null && apk.manifest.isTvApp;
        int typeMode = tv ? Configuration.UI_MODE_TYPE_TELEVISION : Configuration.UI_MODE_TYPE_NORMAL;
        int nightMode = dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        this.config.uiMode = typeMode | nightMode;
    }

    public ResourceTable getTable() {
        return apk != null ? apk.resources : ResourceTable.empty();
    }

    public ApkPackage getApk() {
        return apk;
    }

    public String getString(int id) {
        String val = getTable().getString(id);
        if(val == null) {
            throw new NotFoundException("String resource ID #0x" + Integer.toHexString(id));
        }
        return val;
    }

    public CharSequence getText(int id) {
        return getString(id);
    }

    public int getColor(int id) {
        Integer c = getTable().getColor(id);
        if(c == null) {
            throw new NotFoundException("Color resource ID #0x" + Integer.toHexString(id));
        }
        return c;
    }

    public float getDimension(int id) {
        Integer px = getTable().getDimensionPx(id, metrics.density);
        if(px == null) {
            throw new NotFoundException("Dimen resource ID #0x" + Integer.toHexString(id));
        }
        return px.floatValue();
    }

    public int getDimensionPixelSize(int id) {
        return Math.round(getDimension(id));
    }

    public Drawable getDrawable(int id) {
        Integer color = getTable().getColor(id);
        if(color != null) {
            return new ColorDrawable(color);
        }
        if(apk != null) {
            BufferedImage img = AppIconLoader.loadDrawableImage(apk, id, 128);
            if(img != null) {
                return new BitmapDrawable(this, new Bitmap(img));
            }
        }
        return null;
    }

    public InputStream openRawResource(int id) {
        String path = getTable().getResourcePath(id);
        if(path != null && apk != null) {
            try {
                byte[] bytes = apk.readEntry(path);
                if(bytes != null) {
                    return new ByteArrayInputStream(bytes);
                }
            } catch(IOException e) {
                //fall through
            }
        }
        throw new NotFoundException("Raw resource ID #0x" + Integer.toHexString(id));
    }

    public int getIdentifier(String name, String defType, String defPackage) {
        return getTable().getIdentifier(name, defType);
    }

    public DisplayMetrics getDisplayMetrics() {
        return metrics;
    }

    public Configuration getConfiguration() {
        return config;
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String msg) {
            super(msg);
        }
    }
}
