package android.database.sqlite;

import android.os.ParcelFileDescriptor;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

public class SQLiteStatement extends SQLiteProgram {
    SQLiteStatement(SQLiteDatabase db, String sql, Object[] bindArgs) {
        super(db, sql, bindArgs, null);
    }

    public void execute() {
        acquireReference();
        try {
            mDatabase.acquireLock();
            try {
                Connection conn = mDatabase.requireConnection();
                try(PreparedStatement ps = conn.prepareStatement(mSql)) {
                    applyBindings(ps);
                    ps.execute();
                }
            } catch(SQLException e) {
                throw mDatabase.wrapException(e, mSql);
            } finally {
                mDatabase.releaseLock();
            }
        } finally {
            releaseReference();
        }
    }

    public int executeUpdateDelete() {
        acquireReference();
        try {
            mDatabase.acquireLock();
            try {
                Connection conn = mDatabase.requireConnection();
                try(PreparedStatement ps = conn.prepareStatement(mSql)) {
                    applyBindings(ps);
                    return ps.executeUpdate();
                }
            } catch(SQLException e) {
                throw mDatabase.wrapException(e, mSql);
            } finally {
                mDatabase.releaseLock();
            }
        } finally {
            releaseReference();
        }
    }

    public long executeInsert() {
        acquireReference();
        try {
            mDatabase.acquireLock();
            try {
                Connection conn = mDatabase.requireConnection();
                int updated;
                try(PreparedStatement ps = conn.prepareStatement(mSql)) {
                    applyBindings(ps);
                    updated = ps.executeUpdate();
                }
                if(updated > 0) {
                    try(Statement st = conn.createStatement();
                        ResultSet rs = st.executeQuery("SELECT last_insert_rowid()")) {
                        if(rs.next()) {
                            return rs.getLong(1);
                        }
                    }
                }
                return -1L;
            } catch(SQLException e) {
                throw mDatabase.wrapException(e, mSql);
            } finally {
                mDatabase.releaseLock();
            }
        } finally {
            releaseReference();
        }
    }

    public long simpleQueryForLong() {
        acquireReference();
        try {
            mDatabase.acquireLock();
            try {
                Connection conn = mDatabase.requireConnection();
                try(PreparedStatement ps = conn.prepareStatement(mSql)) {
                    applyBindings(ps);
                    try(ResultSet rs = ps.executeQuery()) {
                        if(!rs.next()) {
                            throw new SQLiteException("No rows returned for: " + mSql);
                        }
                        return rs.getLong(1);
                    }
                }
            } catch(SQLException e) {
                throw mDatabase.wrapException(e, mSql);
            } finally {
                mDatabase.releaseLock();
            }
        } finally {
            releaseReference();
        }
    }

    public String simpleQueryForString() {
        acquireReference();
        try {
            mDatabase.acquireLock();
            try {
                Connection conn = mDatabase.requireConnection();
                try(PreparedStatement ps = conn.prepareStatement(mSql)) {
                    applyBindings(ps);
                    try(ResultSet rs = ps.executeQuery()) {
                        if(!rs.next()) {
                            throw new SQLiteException("No rows returned for: " + mSql);
                        }
                        return rs.getString(1);
                    }
                }
            } catch(SQLException e) {
                throw mDatabase.wrapException(e, mSql);
            } finally {
                mDatabase.releaseLock();
            }
        } finally {
            releaseReference();
        }
    }

    public ParcelFileDescriptor simpleQueryForBlobFileDescriptor() {
        return null;
    }

    @Override
    public String toString() {
        return "SQLiteProgram: " + mSql;
    }
}
