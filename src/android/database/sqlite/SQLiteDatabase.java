package android.database.sqlite;

import android.database.Cursor;
import android.database.MatrixCursor;
import java.io.Closeable;
import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

public class SQLiteDatabase implements Closeable {
    public interface CursorFactory {
    }

    private final Connection conn;
    private boolean closed;

    private SQLiteDatabase(Connection conn) {
        this.conn = conn;
    }

    public static SQLiteDatabase openOrCreateDatabase(File file, CursorFactory factory) {
        File parent = file.getParentFile();
        if(parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try {
            Class.forName("org.sqlite.JDBC");
            Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
            return new SQLiteDatabase(c);
        } catch(Exception e) {
            throw new RuntimeException("Failed to open SQLite DB: " + file, e);
        }
    }

    public void execSQL(String sql) {
        try(Statement st = conn.createStatement()) {
            st.execute(sql);
        } catch(SQLException e) {
            throw new RuntimeException("SQLite execSQL failed: " + sql, e);
        }
    }

    public void execSQL(String sql, Object[] bindArgs) {
        try(PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, bindArgs);
            ps.execute();
        } catch(SQLException e) {
            throw new RuntimeException("SQLite execSQL failed: " + sql, e);
        }
    }

    public Cursor rawQuery(String sql, String[] selectionArgs) {
        try(PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, selectionArgs);
            try(ResultSet rs = ps.executeQuery()) {
                return new MatrixCursor(rs);
            }
        } catch(SQLException e) {
            throw new RuntimeException("SQLite rawQuery failed: " + sql, e);
        }
    }

    private static void bind(PreparedStatement ps, Object[] args) throws SQLException {
        if(args == null) {
            return;
        }
        for(int i = 0; i < args.length; i++) {
            ps.setObject(i + 1, args[i]);
        }
    }

    public int getVersion() {
        try(Cursor c = rawQuery("PRAGMA user_version", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public void setVersion(int version) {
        execSQL("PRAGMA user_version = " + version);
    }

    public boolean isOpen() {
        return !closed;
    }

    @Override
    public void close() {
        if(closed) {
            return;
        }
        closed = true;
        try {
            conn.close();
        } catch(SQLException e) {
            //ignore close failure
        }
    }
}
