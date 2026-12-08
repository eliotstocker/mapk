package android.database;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class MatrixCursor implements Cursor {
    private final String[] columns;
    private final List<Object[]> rows = new ArrayList<>();
    private int position = -1;
    private boolean closed;

    public MatrixCursor(String[] columns) {
        this(columns, null);
    }

    public MatrixCursor(String[] columns, List<Object[]> rows) {
        this.columns = columns != null ? columns : new String[0];
        if(rows != null) {
            this.rows.addAll(rows);
        }
    }

    public MatrixCursor(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int colCount = meta.getColumnCount();
        this.columns = new String[colCount];
        for(int i = 0; i < colCount; i++) {
            this.columns[i] = meta.getColumnLabel(i + 1);
        }
        while(rs.next()) {
            Object[] row = new Object[colCount];
            for(int i = 0; i < colCount; i++) {
                row[i] = rs.getObject(i + 1);
            }
            rows.add(row);
        }
    }

    public void addRow(Object[] columnValues) {
        if(columnValues != null) {
            rows.add(columnValues);
        }
    }

    @Override
    public int getCount() {
        return rows.size();
    }

    @Override
    public int getPosition() {
        return position;
    }

    @Override
    public boolean moveToFirst() {
        if(rows.size() < 1) {
            position = -1;
            return false;
        }
        position = 0;
        return true;
    }

    @Override
    public boolean moveToNext() {
        if(position + 1 >= rows.size()) {
            position = rows.size();
            return false;
        }
        position++;
        return true;
    }

    @Override
    public boolean moveToPosition(int pos) {
        if(pos < 0 || pos >= rows.size()) {
            return false;
        }
        position = pos;
        return true;
    }

    @Override
    public int getColumnIndex(String columnName) {
        if(columnName == null) {
            return -1;
        }
        for(int i = 0; i < columns.length; i++) {
            if(columnName.equalsIgnoreCase(columns[i])) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public int getColumnIndexOrThrow(String columnName) {
        int idx = getColumnIndex(columnName);
        if(idx < 0) {
            throw new IllegalArgumentException("Column not found: " + columnName);
        }
        return idx;
    }

    @Override
    public String getString(int columnIndex) {
        Object v = rows.get(position)[columnIndex];
        return v != null ? v.toString() : null;
    }

    @Override
    public int getInt(int columnIndex) {
        Object v = rows.get(position)[columnIndex];
        if(v instanceof Number) {
            return ((Number) v).intValue();
        }
        return v != null ? Integer.parseInt(v.toString()) : 0;
    }

    @Override
    public long getLong(int columnIndex) {
        Object v = rows.get(position)[columnIndex];
        if(v instanceof Number) {
            return ((Number) v).longValue();
        }
        return v != null ? Long.parseLong(v.toString()) : 0L;
    }

    @Override
    public double getDouble(int columnIndex) {
        Object v = rows.get(position)[columnIndex];
        if(v instanceof Number) {
            return ((Number) v).doubleValue();
        }
        return v != null ? Double.parseDouble(v.toString()) : 0.0;
    }

    @Override
    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        closed = true;
    }
}
