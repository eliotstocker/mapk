package android.content;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

public interface SharedPreferences {
    Map<String, ?> getAll();
    String getString(String key, String defValue);
    Set<String> getStringSet(String key, Set<String> defValues);
    int getInt(String key, int defValue);
    long getLong(String key, long defValue);
    float getFloat(String key, float defValue);
    boolean getBoolean(String key, boolean defValue);
    boolean contains(String key);
    Editor edit();

    interface Editor {
        Editor putString(String key, String value);
        Editor putStringSet(String key, Set<String> values);
        Editor putInt(String key, int value);
        Editor putLong(String key, long value);
        Editor putFloat(String key, float value);
        Editor putBoolean(String key, boolean value);
        Editor remove(String key);
        Editor clear();
        boolean commit();
        void apply();
    }

    final class PropertiesSharedPreferences implements SharedPreferences {
        private final File file;
        private final Properties props = new Properties();

        public PropertiesSharedPreferences(File file) {
            this.file = file;
            if(file.isFile()) {
                try(FileInputStream in = new FileInputStream(file)) {
                    props.load(in);
                } catch(IOException e) {
                    //ignore corrupt prefs on load
                }
            }
        }

        private synchronized void save() {
            File parent = file.getParentFile();
            if(parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try(FileOutputStream out = new FileOutputStream(file)) {
                props.store(out, "mapk preferences");
            } catch(IOException e) {
                //best effort save
            }
        }

        @Override
        public synchronized Map<String, ?> getAll() {
            Map<String, Object> out = new HashMap<>();
            for(String key : props.stringPropertyNames()) {
                out.put(key, props.getProperty(key));
            }
            return out;
        }

        @Override
        public synchronized String getString(String key, String defValue) {
            String raw = props.getProperty(key);
            return raw != null ? raw : defValue;
        }

        @Override
        public synchronized Set<String> getStringSet(String key, Set<String> defValues) {
            String raw = props.getProperty(key);
            if(raw == null) {
                return defValues;
            }
            Set<String> set = new HashSet<>();
            if(raw.length() > 0) {
                for(String part : raw.split("\u001F", -1)) {
                    set.add(part);
                }
            }
            return set;
        }

        @Override
        public synchronized int getInt(String key, int defValue) {
            String raw = props.getProperty(key);
            if(raw == null) {
                return defValue;
            }
            try {
                return Integer.parseInt(raw);
            } catch(NumberFormatException e) {
                return defValue;
            }
        }

        @Override
        public synchronized long getLong(String key, long defValue) {
            String raw = props.getProperty(key);
            if(raw == null) {
                return defValue;
            }
            try {
                return Long.parseLong(raw);
            } catch(NumberFormatException e) {
                return defValue;
            }
        }

        @Override
        public synchronized float getFloat(String key, float defValue) {
            String raw = props.getProperty(key);
            if(raw == null) {
                return defValue;
            }
            try {
                return Float.parseFloat(raw);
            } catch(NumberFormatException e) {
                return defValue;
            }
        }

        @Override
        public synchronized boolean getBoolean(String key, boolean defValue) {
            String raw = props.getProperty(key);
            return raw != null ? Boolean.parseBoolean(raw) : defValue;
        }

        @Override
        public synchronized boolean contains(String key) {
            return props.containsKey(key);
        }

        @Override
        public Editor edit() {
            return new EditorImpl();
        }

        private final class EditorImpl implements Editor {
            private final Map<String, String> updates = new HashMap<>();
            private final Set<String> removals = new HashSet<>();
            private boolean clearAll;

            @Override
            public Editor putString(String key, String value) {
                if(value == null) {
                    return remove(key);
                }
                updates.put(key, value);
                removals.remove(key);
                return this;
            }

            @Override
            public Editor putStringSet(String key, Set<String> values) {
                if(values == null) {
                    return remove(key);
                }
                updates.put(key, String.join("\u001F", values));
                removals.remove(key);
                return this;
            }

            @Override
            public Editor putInt(String key, int value) {
                updates.put(key, Integer.toString(value));
                removals.remove(key);
                return this;
            }

            @Override
            public Editor putLong(String key, long value) {
                updates.put(key, Long.toString(value));
                removals.remove(key);
                return this;
            }

            @Override
            public Editor putFloat(String key, float value) {
                updates.put(key, Float.toString(value));
                removals.remove(key);
                return this;
            }

            @Override
            public Editor putBoolean(String key, boolean value) {
                updates.put(key, Boolean.toString(value));
                removals.remove(key);
                return this;
            }

            @Override
            public Editor remove(String key) {
                removals.add(key);
                updates.remove(key);
                return this;
            }

            @Override
            public Editor clear() {
                clearAll = true;
                updates.clear();
                removals.clear();
                return this;
            }

            @Override
            public boolean commit() {
                synchronized(PropertiesSharedPreferences.this) {
                    if(clearAll) {
                        props.clear();
                    }
                    for(String k : removals) {
                        props.remove(k);
                    }
                    for(Map.Entry<String, String> e : updates.entrySet()) {
                        props.setProperty(e.getKey(), e.getValue());
                    }
                    save();
                }
                return true;
            }

            @Override
            public void apply() {
                commit();
            }
        }
    }
}
