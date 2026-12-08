package android.database.sqlite;

import android.os.CancellationSignal;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.HashMap;
import java.util.Map;

public abstract class SQLiteProgram extends SQLiteClosable {
    private static final String[] EMPTY_COLUMNS = new String[0];
    final SQLiteDatabase mDatabase;
    final String mSql;
    final Map<Integer, Object> mBindArgs = new HashMap<>();

    SQLiteProgram(SQLiteDatabase db, String sql, Object[] bindArgs, CancellationSignal cancellationSignalForPrepare) {
        this.mDatabase = db;
        this.mSql = sql != null ? sql : "";
        if(bindArgs != null) {
            for(int i = 0; i < bindArgs.length; i++) {
                mBindArgs.put(i + 1, bindArgs[i]);
            }
        }
        if(db != null) {
            db.acquireReference();
        }
    }

    SQLiteDatabase getDatabase() {
        return mDatabase;
    }

    String getSql() {
        return mSql;
    }

    Object[] getBindArgs() {
        if(mBindArgs.isEmpty()) {
            return null;
        }
        int maxIdx = 0;
        for(Integer k : mBindArgs.keySet()) {
            if(k != null && k > maxIdx) {
                maxIdx = k;
            }
        }
        Object[] out = new Object[maxIdx];
        for(Map.Entry<Integer, Object> e : mBindArgs.entrySet()) {
            int idx = e.getKey();
            if(idx >= 1 && idx <= maxIdx) {
                out[idx - 1] = e.getValue();
            }
        }
        return out;
    }

    String[] getColumnNames() {
        return EMPTY_COLUMNS;
    }

    protected void onCorruption() {
        if(mDatabase != null) {
            mDatabase.onCorruption();
        }
    }

    public int getUniqueId() {
        return System.identityHashCode(this);
    }

    public void bindNull(int index) {
        mBindArgs.put(index, null);
    }

    public void bindLong(int index, long value) {
        mBindArgs.put(index, value);
    }

    public void bindDouble(int index, double value) {
        mBindArgs.put(index, value);
    }

    public void bindString(int index, String value) {
        if(value == null) {
            throw new IllegalArgumentException("the bind value at index " + index + " is null");
        }
        mBindArgs.put(index, value);
    }

    public void bindBlob(int index, byte[] value) {
        if(value == null) {
            throw new IllegalArgumentException("the bind value at index " + index + " is null");
        }
        mBindArgs.put(index, value);
    }

    public void clearBindings() {
        mBindArgs.clear();
    }

    public void bindAllArgsAsStrings(String[] bindArgs) {
        if(bindArgs == null) {
            return;
        }
        for(int i = bindArgs.length; i != 0; i--) {
            String val = bindArgs[i - 1];
            if(val == null) {
                bindNull(i);
            } else {
                bindString(i, val);
            }
        }
    }

    @Override
    protected void onAllReferencesReleased() {
        clearBindings();
        if(mDatabase != null) {
            mDatabase.releaseReference();
        }
    }

    void applyBindings(PreparedStatement ps) throws SQLException {
        for(Map.Entry<Integer, Object> e : mBindArgs.entrySet()) {
            int idx = e.getKey();
            if(idx < 1) {
                continue;
            }
            Object v = e.getValue();
            if(v == null) {
                ps.setNull(idx, Types.NULL);
            } else if(v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte) {
                ps.setLong(idx, ((Number) v).longValue());
            } else if(v instanceof Double || v instanceof Float) {
                ps.setDouble(idx, ((Number) v).doubleValue());
            } else if(v instanceof byte[]) {
                ps.setBytes(idx, (byte[]) v);
            } else if(v instanceof String) {
                ps.setString(idx, (String) v);
            } else if(v instanceof Boolean) {
                ps.setLong(idx, ((Boolean) v) ? 1L : 0L);
            } else {
                ps.setObject(idx, v);
            }
        }
    }
}
