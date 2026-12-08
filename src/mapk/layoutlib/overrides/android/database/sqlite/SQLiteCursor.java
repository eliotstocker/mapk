package android.database.sqlite;

import android.database.AbstractCursor;
import android.database.Cursor;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class SQLiteCursor extends AbstractCursor {
    private final SQLiteCursorDriver mDriver;
    private final SQLiteQuery mQuery;
    private String[] mColumns;
    private List<Object[]> mRows;

    @Deprecated
    public SQLiteCursor(SQLiteDatabase db, SQLiteCursorDriver driver, String editTable, SQLiteQuery query) {
        this(driver, editTable, query);
    }

    public SQLiteCursor(SQLiteCursorDriver driver, String editTable, SQLiteQuery query) {
        if(query == null) {
            throw new IllegalArgumentException("query object cannot be null");
        }
        this.mDriver = driver;
        this.mQuery = query;
        loadRows();
    }

    private void loadRows() {
        SQLiteQuery.Result result = mQuery.executeQuery();
        this.mColumns = result.columns;
        this.mRows = result.rows;
    }

    public SQLiteDatabase getDatabase() {
        return mQuery.getDatabase();
    }

    @Override
    public int getCount() {
        return mRows != null ? mRows.size() : 0;
    }

    @Override
    public String[] getColumnNames() {
        return mColumns != null ? mColumns : new String[0];
    }

    private Object getValue(int column) {
        checkPosition();
        if(mRows == null || mPos < 0 || mPos >= mRows.size()) {
            throw new IndexOutOfBoundsException("Cursor position " + mPos + " out of bounds");
        }
        Object[] row = mRows.get(mPos);
        if(column < 0 || column >= row.length) {
            throw new IndexOutOfBoundsException("Column " + column + " out of bounds (count=" + row.length + ")");
        }
        return row[column];
    }

    @Override
    public String getString(int column) {
        Object v = getValue(column);
        if(v == null) {
            return null;
        }
        if(v instanceof byte[]) {
            return new String((byte[]) v, StandardCharsets.UTF_8);
        }
        return v.toString();
    }

    @Override
    public short getShort(int column) {
        return (short) getLong(column);
    }

    @Override
    public int getInt(int column) {
        return (int) getLong(column);
    }

    @Override
    public long getLong(int column) {
        Object v = getValue(column);
        if(v == null) {
            return 0L;
        }
        if(v instanceof Number) {
            return ((Number) v).longValue();
        }
        if(v instanceof Boolean) {
            return ((Boolean) v) ? 1L : 0L;
        }
        try {
            return Long.parseLong(v.toString().trim());
        } catch(NumberFormatException e) {
            try {
                return (long) Double.parseDouble(v.toString().trim());
            } catch(NumberFormatException ignored) {
                return 0L;
            }
        }
    }

    @Override
    public float getFloat(int column) {
        return (float) getDouble(column);
    }

    @Override
    public double getDouble(int column) {
        Object v = getValue(column);
        if(v == null) {
            return 0.0d;
        }
        if(v instanceof Number) {
            return ((Number) v).doubleValue();
        }
        if(v instanceof Boolean) {
            return ((Boolean) v) ? 1.0d : 0.0d;
        }
        try {
            return Double.parseDouble(v.toString().trim());
        } catch(NumberFormatException ignored) {
            return 0.0d;
        }
    }

    @Override
    public byte[] getBlob(int column) {
        Object v = getValue(column);
        if(v == null) {
            return null;
        }
        if(v instanceof byte[]) {
            return (byte[]) v;
        }
        return v.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public int getType(int column) {
        Object v = getValue(column);
        if(v == null) {
            return Cursor.FIELD_TYPE_NULL;
        }
        if(v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte || v instanceof Boolean) {
            return Cursor.FIELD_TYPE_INTEGER;
        }
        if(v instanceof Float || v instanceof Double) {
            return Cursor.FIELD_TYPE_FLOAT;
        }
        if(v instanceof byte[]) {
            return Cursor.FIELD_TYPE_BLOB;
        }
        return Cursor.FIELD_TYPE_STRING;
    }

    @Override
    public boolean isNull(int column) {
        return getValue(column) == null;
    }

    public void setSelectionArguments(String[] selectionArgs) {
        if(mDriver != null) {
            mDriver.setBindArguments(selectionArgs);
        } else {
            mQuery.clearBindings();
            mQuery.bindAllArgsAsStrings(selectionArgs);
        }
    }

    public void setFillWindowForwardOnly(boolean fillWindowForwardOnly) {
    }

    @Override
    public boolean requery() {
        if(isClosed()) {
            return false;
        }
        loadRows();
        if(mDriver != null) {
            mDriver.cursorRequeried(this);
        }
        return super.requery();
    }

    @Override
    public void deactivate() {
        super.deactivate();
        if(mDriver != null) {
            mDriver.cursorDeactivated();
        }
    }

    @Override
    public void close() {
        super.close();
        mQuery.close();
        if(mDriver != null) {
            mDriver.cursorClosed();
        }
    }
}
