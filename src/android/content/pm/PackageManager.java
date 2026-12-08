package android.content.pm;

public abstract class PackageManager {
    public static final int PERMISSION_GRANTED = 0;
    public static final int PERMISSION_DENIED = -1;

    public abstract int checkPermission(String permName, String pkgName);

    public boolean hasSystemFeature(String name) {
        return true;
    }
}
