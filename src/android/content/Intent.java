package android.content;

import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import java.util.ArrayList;

public class Intent {
    public static final String ACTION_MAIN = "android.intent.action.MAIN";
    public static final String ACTION_VIEW = "android.intent.action.VIEW";
    public static final String ACTION_SEND = "android.intent.action.SEND";
    public static final String ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE";
    public static final String ACTION_GET_CONTENT = "android.intent.action.GET_CONTENT";
    public static final String ACTION_OPEN_DOCUMENT_TREE = "android.intent.action.OPEN_DOCUMENT_TREE";

    public static final String EXTRA_STREAM = "android.intent.extra.STREAM";
    public static final String EXTRA_KEY_EVENT = "android.intent.extra.KEY_EVENT";

    public static final int FLAG_ACTIVITY_NEW_TASK = 0x10000000;
    public static final int FLAG_ACTIVITY_NO_HISTORY = 0x40000000;
    public static final int FLAG_ACTIVITY_NO_ANIMATION = 0x00010000;

    private String action;
    private String type;
    private Uri data;
    private ComponentName component;
    private Bundle extras;
    private int flags;

    public Intent() {
    }

    public Intent(String action) {
        this.action = action;
    }

    public Intent(String action, Uri uri) {
        this.action = action;
        this.data = uri;
    }

    public Intent(Context packageContext, Class<?> cls) {
        this.component = new ComponentName(packageContext, cls);
    }

    public Intent(Intent o) {
        if(o != null) {
            this.action = o.action;
            this.type = o.type;
            this.data = o.data;
            this.component = o.component;
            this.flags = o.flags;
            if(o.extras != null) {
                this.extras = new Bundle(o.extras);
            }
        }
    }

    public Intent setType(String type) {
        this.type = type;
        return this;
    }

    public String getType() {
        return type;
    }

    public Intent setAction(String action) {
        this.action = action;
        return this;
    }

    public String getAction() {
        return action;
    }

    public Intent setData(Uri data) {
        this.data = data;
        return this;
    }

    public Uri getData() {
        return data;
    }

    public Intent setComponent(ComponentName component) {
        this.component = component;
        return this;
    }

    public Intent setClass(Context packageContext, Class<?> cls) {
        this.component = new ComponentName(packageContext, cls);
        return this;
    }

    public ComponentName getComponent() {
        return component;
    }

    public Intent addFlags(int flags) {
        this.flags |= flags;
        return this;
    }

    public int getFlags() {
        return flags;
    }

    private Bundle ensureExtras() {
        if(extras == null) {
            extras = new Bundle();
        }
        return extras;
    }

    public Bundle getExtras() {
        return extras;
    }

    public Intent putExtra(String name, String value) {
        ensureExtras().putString(name, value);
        return this;
    }

    public Intent putExtra(String name, byte value) {
        ensureExtras().putByte(name, value);
        return this;
    }

    public byte getByteExtra(String name, byte defaultValue) {
        return extras != null ? extras.getByte(name, defaultValue) : defaultValue;
    }

    public <T extends Parcelable> T getParcelableExtra(String name) {
        return extras != null ? extras.getParcelable(name) : null;
    }

    public Intent putParcelableArrayListExtra(String name, ArrayList<? extends Parcelable> value) {
        ensureExtras().putParcelableArrayList(name, value);
        return this;
    }

    public <T extends Parcelable> ArrayList<T> getParcelableArrayListExtra(String name) {
        return extras != null ? extras.getParcelableArrayList(name) : null;
    }

    public Intent putExtra(String name, int value) {
        ensureExtras().putInt(name, value);
        return this;
    }

    public Intent putExtra(String name, long value) {
        ensureExtras().putLong(name, value);
        return this;
    }

    public Intent putExtra(String name, boolean value) {
        ensureExtras().putBoolean(name, value);
        return this;
    }

    public Intent putExtra(String name, float value) {
        ensureExtras().putFloat(name, value);
        return this;
    }

    public Intent putExtras(Bundle src) {
        ensureExtras().putAll(src);
        return this;
    }

    public String getStringExtra(String name) {
        return extras != null ? extras.getString(name) : null;
    }

    public int getIntExtra(String name, int defaultValue) {
        return extras != null ? extras.getInt(name, defaultValue) : defaultValue;
    }

    public long getLongExtra(String name, long defaultValue) {
        return extras != null ? extras.getLong(name, defaultValue) : defaultValue;
    }

    public boolean getBooleanExtra(String name, boolean defaultValue) {
        return extras != null ? extras.getBoolean(name, defaultValue) : defaultValue;
    }

    public float getFloatExtra(String name, float defaultValue) {
        return extras != null ? extras.getFloat(name, defaultValue) : defaultValue;
    }

    public boolean hasExtra(String name) {
        return extras != null && extras.containsKey(name);
    }
}
