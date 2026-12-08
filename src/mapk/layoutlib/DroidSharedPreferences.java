package mapk.layoutlib;

import android.content.SharedPreferences;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

final class DroidSharedPreferences implements SharedPreferences {
    private static final String PREFIX_STRING = "s:";
    private static final String PREFIX_INT = "i:";
    private static final String PREFIX_LONG = "l:";
    private static final String PREFIX_FLOAT = "f:";
    private static final String PREFIX_BOOL = "b:";
    private static final String PREFIX_SET = "set:";

    private final File backingFile;
    private final Map<String, Object> values = new LinkedHashMap<>();
    private final List<OnSharedPreferenceChangeListener> listeners = new CopyOnWriteArrayList<>();

    DroidSharedPreferences(File backingFile) {
        this.backingFile = backingFile;
        load();
    }

    private synchronized void load() {
        values.clear();
        if(backingFile == null || !backingFile.isFile()) {
            return;
        }
        Properties props = new Properties();
        try(FileInputStream in = new FileInputStream(backingFile)) {
            props.load(in);
        } catch(IOException ignored) {
            return;
        }
        for(String key : props.stringPropertyNames()) {
            String raw = props.getProperty(key);
            if(raw == null) {
                continue;
            }
            values.put(key, decodeValue(raw));
        }
    }

    private synchronized void persist() {
        if(backingFile == null) {
            return;
        }
        File parent = backingFile.getParentFile();
        if(parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        Properties props = new Properties();
        for(Map.Entry<String, Object> entry : values.entrySet()) {
            String encoded = encodeValue(entry.getValue());
            if(encoded != null) {
                props.setProperty(entry.getKey(), encoded);
            }
        }
        try(FileOutputStream out = new FileOutputStream(backingFile)) {
            props.store(out, "mapk layoutlib shared_prefs");
        } catch(IOException ignored) {
        }
    }

    private static String encodeValue(Object val) {
        if(val == null) {
            return null;
        }
        if(val instanceof String) {
            return PREFIX_STRING + val;
        }
        if(val instanceof Integer) {
            return PREFIX_INT + val;
        }
        if(val instanceof Long) {
            return PREFIX_LONG + val;
        }
        if(val instanceof Float) {
            return PREFIX_FLOAT + val;
        }
        if(val instanceof Boolean) {
            return PREFIX_BOOL + val;
        }
        if(val instanceof Set) {
            StringBuilder sb = new StringBuilder(PREFIX_SET);
            boolean first = true;
            for(Object item : (Set<?>) val) {
                if(!first) {
                    sb.append('\u001f');
                }
                first = false;
                sb.append(item != null ? item.toString() : "");
            }
            return sb.toString();
        }
        return PREFIX_STRING + val.toString();
    }

    private static Object decodeValue(String raw) {
        if(raw.startsWith(PREFIX_STRING)) {
            return raw.substring(PREFIX_STRING.length());
        }
        if(raw.startsWith(PREFIX_INT)) {
            return Integer.parseInt(raw.substring(PREFIX_INT.length()));
        }
        if(raw.startsWith(PREFIX_LONG)) {
            return Long.parseLong(raw.substring(PREFIX_LONG.length()));
        }
        if(raw.startsWith(PREFIX_FLOAT)) {
            return Float.parseFloat(raw.substring(PREFIX_FLOAT.length()));
        }
        if(raw.startsWith(PREFIX_BOOL)) {
            return Boolean.parseBoolean(raw.substring(PREFIX_BOOL.length()));
        }
        if(raw.startsWith(PREFIX_SET)) {
            String body = raw.substring(PREFIX_SET.length());
            if(body.isEmpty()) {
                return new HashSet<String>();
            }
            return new HashSet<>(Arrays.asList(body.split("\u001f", -1)));
        }
        return raw;
    }

    @Override
    public synchronized Map<String, ?> getAll() {
        return new HashMap<>(values);
    }

    @Override
    public synchronized String getString(String key, String defValue) {
        Object val = values.get(key);
        return val instanceof String ? (String) val : defValue;
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized Set<String> getStringSet(String key, Set<String> defValues) {
        Object val = values.get(key);
        if(val instanceof Set) {
            return new HashSet<>((Set<String>) val);
        }
        return defValues;
    }

    @Override
    public synchronized int getInt(String key, int defValue) {
        Object val = values.get(key);
        return val instanceof Number ? ((Number) val).intValue() : defValue;
    }

    @Override
    public synchronized long getLong(String key, long defValue) {
        Object val = values.get(key);
        return val instanceof Number ? ((Number) val).longValue() : defValue;
    }

    @Override
    public synchronized float getFloat(String key, float defValue) {
        Object val = values.get(key);
        return val instanceof Number ? ((Number) val).floatValue() : defValue;
    }

    @Override
    public synchronized boolean getBoolean(String key, boolean defValue) {
        Object val = values.get(key);
        return val instanceof Boolean ? (Boolean) val : defValue;
    }

    @Override
    public synchronized boolean contains(String key) {
        return values.containsKey(key);
    }

    @Override
    public Editor edit() {
        return new EditorImpl();
    }

    @Override
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        if(listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    @Override
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        listeners.remove(listener);
    }

    private final class EditorImpl implements Editor {
        private final Map<String, Object> pending = new HashMap<>();
        private boolean clearRequested = false;

        @Override
        public Editor putString(String key, String value) {
            pending.put(key, value);
            return this;
        }

        @Override
        public Editor putStringSet(String key, Set<String> values) {
            pending.put(key, values != null ? new HashSet<>(values) : null);
            return this;
        }

        @Override
        public Editor putInt(String key, int value) {
            pending.put(key, value);
            return this;
        }

        @Override
        public Editor putLong(String key, long value) {
            pending.put(key, value);
            return this;
        }

        @Override
        public Editor putFloat(String key, float value) {
            pending.put(key, value);
            return this;
        }

        @Override
        public Editor putBoolean(String key, boolean value) {
            pending.put(key, value);
            return this;
        }

        @Override
        public Editor remove(String key) {
            pending.put(key, null);
            return this;
        }

        @Override
        public Editor clear() {
            clearRequested = true;
            return this;
        }

        @Override
        public boolean commit() {
            List<String> changedKeys = new ArrayList<>();
            synchronized(DroidSharedPreferences.this) {
                if(clearRequested) {
                    changedKeys.addAll(values.keySet());
                    values.clear();
                    clearRequested = false;
                }
                for(Map.Entry<String, Object> entry : pending.entrySet()) {
                    String k = entry.getKey();
                    Object v = entry.getValue();
                    if(v == null) {
                        if(values.remove(k) != null && !changedKeys.contains(k)) {
                            changedKeys.add(k);
                        }
                    } else {
                        values.put(k, v);
                        if(!changedKeys.contains(k)) {
                            changedKeys.add(k);
                        }
                    }
                }
                pending.clear();
                persist();
            }
            for(String k : changedKeys) {
                for(OnSharedPreferenceChangeListener listener : listeners) {
                    listener.onSharedPreferenceChanged(DroidSharedPreferences.this, k);
                }
            }
            return true;
        }

        @Override
        public void apply() {
            commit();
        }
    }
}
