package android.database.sqlite;

import android.os.CancellationSignal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class SQLiteQuery extends SQLiteProgram {
    static final class Result {
        final String[] columns;
        final List<Object[]> rows;

        Result(String[] columns, List<Object[]> rows) {
            this.columns = columns;
            this.rows = rows;
        }
    }

    SQLiteQuery(SQLiteDatabase db, String query, CancellationSignal cancellationSignal) {
        super(db, query, null, cancellationSignal);
    }

    Result executeQuery() {
        acquireReference();
        try {
            mDatabase.acquireLock();
            try {
                Connection conn = mDatabase.requireConnection();
                try(PreparedStatement ps = conn.prepareStatement(mSql)) {
                    applyBindings(ps);
                    boolean hasResultSet = ps.execute();
                    if(!hasResultSet) {
                        return new Result(new String[0], new ArrayList<>());
                    }
                    try(ResultSet rs = ps.getResultSet()) {
                        ResultSetMetaData meta = rs.getMetaData();
                        int colCount = meta != null ? meta.getColumnCount() : 0;
                        String[] cols = new String[colCount];
                        for(int i = 0; i < colCount; i++) {
                            String label = meta.getColumnLabel(i + 1);
                            cols[i] = (label != null && !label.isEmpty()) ? label : meta.getColumnName(i + 1);
                        }
                        List<Object[]> rows = new ArrayList<>();
                        while(rs.next()) {
                            Object[] row = new Object[colCount];
                            for(int i = 0; i < colCount; i++) {
                                row[i] = rs.getObject(i + 1);
                            }
                            rows.add(row);
                        }
                        return new Result(cols, rows);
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

    @Override
    public String toString() {
        return "SQLiteQuery: " + mSql;
    }
}
