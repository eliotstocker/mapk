package android.os;

public class Bundle extends BaseBundle {
    public Bundle() {
    }

    public Bundle(Bundle src) {
        if(src != null) {
            map.putAll(src.map);
        }
    }

    public void putCharSequence(String key, CharSequence value) {
        map.put(key, value);
    }

    public CharSequence getCharSequence(String key) {
        return getCharSequence(key, null);
    }

    public CharSequence getCharSequence(String key, CharSequence defaultValue) {
        Object val = map.get(key);
        return val instanceof CharSequence ? (CharSequence) val : defaultValue;
    }

    public void putByte(String key, byte value) {
        map.put(key, value);
    }

    public byte getByte(String key, byte defaultValue) {
        Object val = map.get(key);
        return val instanceof Number ? ((Number) val).byteValue() : defaultValue;
    }

    public void putParcelable(String key, Parcelable value) {
        map.put(key, value);
    }

    @SuppressWarnings("unchecked")
    public <T extends Parcelable> T getParcelable(String key) {
        Object val = map.get(key);
        return val instanceof Parcelable ? (T) val : null;
    }

    public void putParcelableArrayList(String key, java.util.ArrayList<? extends Parcelable> value) {
        map.put(key, value);
    }

    @SuppressWarnings("unchecked")
    public <T extends Parcelable> java.util.ArrayList<T> getParcelableArrayList(String key) {
        Object val = map.get(key);
        return val instanceof java.util.ArrayList ? (java.util.ArrayList<T>) val : null;
    }

    public void putFloat(String key, float value) {
        map.put(key, value);
    }

    public float getFloat(String key, float defaultValue) {
        Object val = map.get(key);
        return val instanceof Number ? ((Number) val).floatValue() : defaultValue;
    }

    public void putAll(Bundle other) {
        if(other != null) {
            map.putAll(other.map);
        }
    }
}
