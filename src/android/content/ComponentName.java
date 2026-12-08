package android.content;

public final class ComponentName {
    private final String packageName;
    private final String className;

    public ComponentName(String pkg, String cls) {
        this.packageName = pkg;
        this.className = cls;
    }

    public ComponentName(Context pkg, Class<?> cls) {
        this.packageName = pkg != null ? pkg.getPackageName() : "";
        this.className = cls != null ? cls.getName() : "";
    }

    public String getPackageName() {
        return packageName;
    }

    public String getClassName() {
        return className;
    }

    @Override
    public String toString() {
        return packageName + "/" + className;
    }
}
