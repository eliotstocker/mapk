package android.database.sqlite;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.DatabaseErrorHandler;
import android.database.SQLException;
import android.os.CancellationSignal;
import android.text.TextUtils;
import android.util.Pair;
import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

public class SQLiteDatabase extends SQLiteClosable {
    public static final int CONFLICT_ROLLBACK = 1;
    public static final int CONFLICT_ABORT = 2;
    public static final int CONFLICT_FAIL = 3;
    public static final int CONFLICT_IGNORE = 4;
    public static final int CONFLICT_REPLACE = 5;
    public static final int CONFLICT_NONE = 0;
    public static final String[] CONFLICT_VALUES = new String[] {
        "", " OR ROLLBACK ", " OR ABORT ", " OR FAIL ", " OR IGNORE ", " OR REPLACE "
    };

    public static final int SQLITE_MAX_LIKE_PATTERN_LENGTH = 50000;
    public static final int OPEN_READWRITE = 0;
    public static final int OPEN_READONLY = 1;
    public static final int NO_LOCALIZED_COLLATORS = 16;
    public static final int NO_DOUBLE_QUOTED_STRS = 32;
    public static final int CREATE_IF_NECESSARY = 0x10000000;
    public static final int ENABLE_WRITE_AHEAD_LOGGING = 0x20000000;
    public static final int ENABLE_LEGACY_COMPATIBILITY_WAL = Integer.MIN_VALUE;
    public static final int MAX_SQL_CACHE_SIZE = 100;

    public static final String JOURNAL_MODE_WAL = "WAL";
    public static final String JOURNAL_MODE_PERSIST = "PERSIST";
    public static final String JOURNAL_MODE_TRUNCATE = "TRUNCATE";
    public static final String JOURNAL_MODE_MEMORY = "MEMORY";
    public static final String JOURNAL_MODE_DELETE = "DELETE";
    public static final String JOURNAL_MODE_OFF = "OFF";

    public static final String SYNC_MODE_EXTRA = "EXTRA";
    public static final String SYNC_MODE_FULL = "FULL";
    public static final String SYNC_MODE_NORMAL = "NORMAL";
    public static final String SYNC_MODE_OFF = "OFF";

    public interface CursorFactory {
        Cursor newCursor(SQLiteDatabase db, SQLiteCursorDriver masterQuery, String editTable, SQLiteQuery query);
    }

    public static final class OpenParams {
        private final int lookasideSlotSize;
        private final int lookasideSlotCount;
        private final int openFlags;
        private final CursorFactory cursorFactory;
        private final DatabaseErrorHandler errorHandler;
        private final long idleConnectionTimeout;
        private final String journalMode;
        private final String syncMode;

        private OpenParams(Builder b) {
            this.lookasideSlotSize = b.lookasideSlotSize;
            this.lookasideSlotCount = b.lookasideSlotCount;
            this.openFlags = b.openFlags;
            this.cursorFactory = b.cursorFactory;
            this.errorHandler = b.errorHandler;
            this.idleConnectionTimeout = b.idleConnectionTimeout;
            this.journalMode = b.journalMode;
            this.syncMode = b.syncMode;
        }

        public int getLookasideSlotSize() {
            return lookasideSlotSize;
        }

        public int getLookasideSlotCount() {
            return lookasideSlotCount;
        }

        public int getOpenFlags() {
            return openFlags;
        }

        public CursorFactory getCursorFactory() {
            return cursorFactory;
        }

        public DatabaseErrorHandler getErrorHandler() {
            return errorHandler;
        }

        public long getIdleConnectionTimeout() {
            return idleConnectionTimeout;
        }

        public String getJournalMode() {
            return journalMode;
        }

        public String getSynchronousMode() {
            return syncMode;
        }

        public Builder toBuilder() {
            return new Builder(this);
        }

        public static final class Builder {
            private int lookasideSlotSize = -1;
            private int lookasideSlotCount = -1;
            private int openFlags;
            private CursorFactory cursorFactory;
            private DatabaseErrorHandler errorHandler;
            private long idleConnectionTimeout = -1L;
            private String journalMode;
            private String syncMode;

            public Builder() {
            }

            public Builder(OpenParams params) {
                this.lookasideSlotSize = params.lookasideSlotSize;
                this.lookasideSlotCount = params.lookasideSlotCount;
                this.openFlags = params.openFlags;
                this.cursorFactory = params.cursorFactory;
                this.errorHandler = params.errorHandler;
                this.idleConnectionTimeout = params.idleConnectionTimeout;
                this.journalMode = params.journalMode;
                this.syncMode = params.syncMode;
            }

            public Builder setLookasideConfig(int slotSize, int slotCount) {
                this.lookasideSlotSize = slotSize;
                this.lookasideSlotCount = slotCount;
                return this;
            }

            public boolean isWriteAheadLoggingEnabled() {
                return (openFlags & ENABLE_WRITE_AHEAD_LOGGING) != 0;
            }

            public Builder setOpenFlags(int openFlags) {
                this.openFlags = openFlags;
                return this;
            }

            public Builder addOpenFlags(int openFlags) {
                this.openFlags |= openFlags;
                return this;
            }

            public Builder removeOpenFlags(int openFlags) {
                this.openFlags &= ~openFlags;
                return this;
            }

            public void setWriteAheadLoggingEnabled(boolean enabled) {
                if(enabled) {
                    addOpenFlags(ENABLE_WRITE_AHEAD_LOGGING);
                } else {
                    removeOpenFlags(ENABLE_WRITE_AHEAD_LOGGING);
                }
            }

            public Builder setCursorFactory(CursorFactory cursorFactory) {
                this.cursorFactory = cursorFactory;
                return this;
            }

            public Builder setErrorHandler(DatabaseErrorHandler errorHandler) {
                this.errorHandler = errorHandler;
                return this;
            }

            public Builder setIdleConnectionTimeout(long idleConnectionTimeoutMs) {
                this.idleConnectionTimeout = idleConnectionTimeoutMs;
                return this;
            }

            public Builder setJournalMode(String journalMode) {
                this.journalMode = journalMode;
                return this;
            }

            public Builder setSynchronousMode(String syncMode) {
                this.syncMode = syncMode;
                return this;
            }

            public OpenParams build() {
                return new OpenParams(this);
            }
        }
    }

    private static final class TxEntry {
        boolean successful;
        final SQLiteTransactionListener listener;

        TxEntry(SQLiteTransactionListener listener) {
            this.listener = listener;
        }
    }

    private final String mPath;
    private final int mOpenFlags;
    private final CursorFactory mCursorFactory;
    private final DatabaseErrorHandler mErrorHandler;
    private final Connection mConnection;
    private final ReentrantLock mLock = new ReentrantLock(true);
    private final ArrayDeque<TxEntry> mTxStack = new ArrayDeque<>();
    private boolean mTxChildFailed;
    private boolean mWalEnabled;
    private volatile boolean mClosed;

    private SQLiteDatabase(String path, int openFlags, CursorFactory factory, DatabaseErrorHandler errorHandler) {
        this.mPath = (path == null || path.isEmpty()) ? ":memory:" : path;
        this.mOpenFlags = openFlags;
        this.mCursorFactory = factory;
        this.mErrorHandler = errorHandler;
        this.mWalEnabled = (openFlags & ENABLE_WRITE_AHEAD_LOGGING) != 0;

        if(!":memory:".equals(this.mPath)) {
            File f = new File(this.mPath);
            File parent = f.getParentFile();
            if(parent != null && !parent.exists()) {
                parent.mkdirs();
            }
        }
        try {
            Class.forName("org.sqlite.JDBC");
            this.mConnection = DriverManager.getConnection("jdbc:sqlite:" + this.mPath);
            try(Statement st = mConnection.createStatement()) {
                st.execute("PRAGMA busy_timeout = 5000");
            }
        } catch(Exception e) {
            throw new SQLiteCantOpenDatabaseException("Cannot open database '" + this.mPath + "': " + e.getMessage(), e);
        }
    }

    public static SQLiteDatabase openDatabase(String path, CursorFactory factory, int flags) {
        return openDatabase(path, factory, flags, null);
    }

    public static SQLiteDatabase openDatabase(File path, OpenParams openParams) {
        if(path == null) {
            throw new IllegalArgumentException("path must not be null");
        }
        OpenParams p = openParams != null ? openParams : new OpenParams.Builder().build();
        return new SQLiteDatabase(path.getPath(), p.getOpenFlags(), p.getCursorFactory(), p.getErrorHandler());
    }

    public static SQLiteDatabase openDatabase(String path, CursorFactory factory, int flags, DatabaseErrorHandler errorHandler) {
        return new SQLiteDatabase(path, flags, factory, errorHandler);
    }

    public static SQLiteDatabase openOrCreateDatabase(File file, CursorFactory factory) {
        return openOrCreateDatabase(file.getPath(), factory);
    }

    public static SQLiteDatabase openOrCreateDatabase(String path, CursorFactory factory) {
        return openDatabase(path, factory, CREATE_IF_NECESSARY, null);
    }

    public static SQLiteDatabase openOrCreateDatabase(String path, CursorFactory factory, DatabaseErrorHandler errorHandler) {
        return openDatabase(path, factory, CREATE_IF_NECESSARY, errorHandler);
    }

    public static SQLiteDatabase create(CursorFactory factory) {
        return openDatabase(":memory:", factory, CREATE_IF_NECESSARY, null);
    }

    public static SQLiteDatabase createInMemory(OpenParams openParams) {
        OpenParams p = openParams != null ? openParams : new OpenParams.Builder().build();
        return openDatabase(":memory:", p.getCursorFactory(), p.getOpenFlags(), p.getErrorHandler());
    }

    public static boolean deleteDatabase(File file) {
        return deleteDatabase(file, true);
    }

    public static boolean deleteDatabase(File file, boolean removeCorrupt) {
        if(file == null) {
            throw new IllegalArgumentException("file must not be null");
        }
        boolean deleted = file.delete();
        deleted |= new File(file.getPath() + "-journal").delete();
        deleted |= new File(file.getPath() + "-shm").delete();
        deleted |= new File(file.getPath() + "-wal").delete();
        return deleted;
    }

    public static int releaseMemory() {
        return 0;
    }

    void acquireLock() {
        if(mClosed) {
            throw new IllegalStateException("attempt to re-open an already-closed object: " + this);
        }
        mLock.lock();
        if(mClosed) {
            mLock.unlock();
            throw new IllegalStateException("attempt to re-open an already-closed object: " + this);
        }
    }

    void releaseLock() {
        if(mLock.isHeldByCurrentThread()) {
            mLock.unlock();
        }
    }

    Connection requireConnection() {
        if(mClosed) {
            throw new IllegalStateException("database is closed: " + mPath);
        }
        return mConnection;
    }

    SQLiteException wrapException(java.sql.SQLException e, String sql) {
        String msg = e.getMessage();
        String full = msg != null ? msg : "SQLite error";
        if(sql != null && !sql.isEmpty()) {
            full += " (while compiling: " + sql + ")";
        }
        if(msg != null && msg.toLowerCase(Locale.ROOT).contains("constraint")) {
            SQLiteConstraintException ex = new SQLiteConstraintException(full);
            ex.initCause(e);
            return ex;
        }
        return new SQLiteException(full, e);
    }

    void onCorruption() {
        if(mErrorHandler != null) {
            mErrorHandler.onCorruption(this);
        }
    }

    @Override
    protected void onAllReferencesReleased() {
        if(mClosed) {
            return;
        }
        mClosed = true;
        try {
            mConnection.close();
        } catch(java.sql.SQLException ignored) {
        }
    }

    public void setLockingEnabled(boolean lockingEnabled) {
    }

    public void beginTransaction() {
        beginTransactionInternal(null, true);
    }

    public void beginTransactionNonExclusive() {
        beginTransactionInternal(null, false);
    }

    public void beginTransactionReadOnly() {
        beginTransactionInternal(null, false);
    }

    public void beginTransactionWithListener(SQLiteTransactionListener listener) {
        beginTransactionInternal(listener, true);
    }

    public void beginTransactionWithListenerNonExclusive(SQLiteTransactionListener listener) {
        beginTransactionInternal(listener, false);
    }

    public void beginTransactionWithListenerReadOnly(SQLiteTransactionListener listener) {
        beginTransactionInternal(listener, false);
    }

    private void beginTransactionInternal(SQLiteTransactionListener listener, boolean exclusive) {
        acquireReference();
        mLock.lock();
        try {
            if(mClosed) {
                throw new IllegalStateException("database is closed");
            }
            if(mTxStack.isEmpty()) {
                mTxChildFailed = false;
                try(Statement st = mConnection.createStatement()) {
                    st.execute(exclusive ? "BEGIN IMMEDIATE" : "BEGIN");
                } catch(java.sql.SQLException e) {
                    throw wrapException(e, "BEGIN");
                }
            }
            mTxStack.push(new TxEntry(listener));
            if(listener != null) {
                listener.onBegin();
            }
        } catch(Throwable t) {
            mLock.unlock();
            releaseReference();
            throw t;
        }
    }

    public void setTransactionSuccessful() {
        if(!inTransaction()) {
            throw new IllegalStateException("no current transaction");
        }
        TxEntry top = mTxStack.peek();
        if(top == null || top.successful) {
            throw new IllegalStateException("transaction already marked successful");
        }
        top.successful = true;
    }

    public void endTransaction() {
        if(!inTransaction()) {
            throw new IllegalStateException("no current transaction");
        }
        try {
            TxEntry top = mTxStack.pop();
            boolean succeeded = top.successful && !mTxChildFailed;
            if(!succeeded) {
                mTxChildFailed = true;
            }
            if(top.listener != null) {
                if(succeeded) {
                    top.listener.onCommit();
                } else {
                    top.listener.onRollback();
                }
            }
            if(mTxStack.isEmpty()) {
                String cmd = succeeded ? "COMMIT" : "ROLLBACK";
                try(Statement st = mConnection.createStatement()) {
                    st.execute(cmd);
                } catch(java.sql.SQLException e) {
                    throw wrapException(e, cmd);
                }
            }
        } finally {
            mLock.unlock();
            releaseReference();
        }
    }

    public boolean inTransaction() {
        return mLock.isHeldByCurrentThread() && !mTxStack.isEmpty();
    }

    public boolean isDbLockedByCurrentThread() {
        return mLock.isHeldByCurrentThread();
    }

    @Deprecated
    public boolean isDbLockedByOtherThreads() {
        return mLock.isLocked() && !mLock.isHeldByCurrentThread();
    }

    public boolean yieldIfContendedSafely() {
        return false;
    }

    public boolean yieldIfContendedSafely(long sleepAfterYieldDelay) {
        return false;
    }

    public SQLiteStatement compileStatement(String sql) throws SQLException {
        acquireReference();
        try {
            return new SQLiteStatement(this, sql, null);
        } finally {
            releaseReference();
        }
    }

    public void execSQL(String sql) throws SQLException {
        execSQL(sql, null);
    }

    public void execSQL(String sql, Object[] bindArgs) throws SQLException {
        if((bindArgs == null || bindArgs.length < 1) && sql != null) {
            String stmt = leadingSqlStatement(sql);
            if("BEGIN".equals(stmt) || "BEGIN TRANSACTION".equals(stmt)
                    || "BEGIN DEFERRED".equals(stmt) || "BEGIN DEFERRED TRANSACTION".equals(stmt)) {
                beginTransactionNonExclusive();
                return;
            }
            if("BEGIN IMMEDIATE".equals(stmt) || "BEGIN IMMEDIATE TRANSACTION".equals(stmt)
                    || "BEGIN EXCLUSIVE".equals(stmt) || "BEGIN EXCLUSIVE TRANSACTION".equals(stmt)) {
                beginTransaction();
                return;
            }
            if("COMMIT".equals(stmt) || "COMMIT TRANSACTION".equals(stmt)
                    || "END".equals(stmt) || "END TRANSACTION".equals(stmt)) {
                if(inTransaction()) {
                    setTransactionSuccessful();
                    endTransaction();
                }
                return;
            }
            if("ROLLBACK".equals(stmt) || "ROLLBACK TRANSACTION".equals(stmt)) {
                if(inTransaction()) {
                    endTransaction();
                }
                return;
            }
        }
        acquireReference();
        try {
            try(SQLiteStatement st = new SQLiteStatement(this, sql, bindArgs)) {
                st.execute();
            }
        } finally {
            releaseReference();
        }
    }

    private static String leadingSqlStatement(String sql) {
        int i = 0;
        int n = sql.length();
        while(i < n) {
            char c = sql.charAt(i);
            if(Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if(c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                i += 2;
                while(i < n && sql.charAt(i) != '\n') {
                    i++;
                }
                continue;
            }
            if(c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                i += 2;
                while(i + 1 < n && !(sql.charAt(i) == '*' && sql.charAt(i + 1) == '/')) {
                    i++;
                }
                i = Math.min(n, i + 2);
                continue;
            }
            break;
        }
        String trimmed = sql.substring(i).trim();
        while(trimmed.endsWith(";")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
        }
        StringBuilder sb = new StringBuilder(trimmed.length());
        boolean lastSpace = false;
        for(int k = 0; k < trimmed.length(); k++) {
            char ch = trimmed.charAt(k);
            if(Character.isWhitespace(ch)) {
                if(!lastSpace) {
                    sb.append(' ');
                    lastSpace = true;
                }
            } else {
                sb.append(Character.toUpperCase(ch));
                lastSpace = false;
            }
        }
        return sb.toString();
    }

    public int executeSql(String sql, Object[] bindArgs) throws SQLException {
        acquireReference();
        try {
            try(SQLiteStatement st = new SQLiteStatement(this, sql, bindArgs)) {
                return st.executeUpdateDelete();
            }
        } finally {
            releaseReference();
        }
    }

    public Cursor rawQuery(String sql, String[] selectionArgs) {
        return rawQueryWithFactory(null, sql, selectionArgs, null, null);
    }

    public Cursor rawQuery(String sql, String[] selectionArgs, CancellationSignal cancellationSignal) {
        return rawQueryWithFactory(null, sql, selectionArgs, null, cancellationSignal);
    }

    public Cursor rawQueryWithFactory(CursorFactory cursorFactory, String sql, String[] selectionArgs, String editTable) {
        return rawQueryWithFactory(cursorFactory, sql, selectionArgs, editTable, null);
    }

    public Cursor rawQueryWithFactory(CursorFactory cursorFactory, String sql, String[] selectionArgs,
            String editTable, CancellationSignal cancellationSignal) {
        acquireReference();
        try {
            CursorFactory factory = cursorFactory != null ? cursorFactory : mCursorFactory;
            SQLiteQuery query = new SQLiteQuery(this, sql, cancellationSignal);
            query.bindAllArgsAsStrings(selectionArgs);
            SQLiteCursorDriver driver = new SQLiteCursorDriver() {
                @Override
                public Cursor query(CursorFactory f, String[] bindArgs) {
                    if(bindArgs != null) {
                        query.clearBindings();
                        query.bindAllArgsAsStrings(bindArgs);
                    }
                    return f != null ? f.newCursor(SQLiteDatabase.this, this, editTable, query)
                        : new SQLiteCursor(this, editTable, query);
                }

                @Override
                public void cursorDeactivated() {
                }

                @Override
                public void cursorRequeried(Cursor cursor) {
                }

                @Override
                public void cursorClosed() {
                }

                @Override
                public void setBindArguments(String[] bindArgs) {
                    query.clearBindings();
                    query.bindAllArgsAsStrings(bindArgs);
                }
            };
            return driver.query(factory, null);
        } finally {
            releaseReference();
        }
    }

    public Cursor query(boolean distinct, String table, String[] columns, String selection,
            String[] selectionArgs, String groupBy, String having, String orderBy, String limit) {
        return queryWithFactory(null, distinct, table, columns, selection, selectionArgs, groupBy, having, orderBy, limit, null);
    }

    public Cursor query(boolean distinct, String table, String[] columns, String selection,
            String[] selectionArgs, String groupBy, String having, String orderBy, String limit,
            CancellationSignal cancellationSignal) {
        return queryWithFactory(null, distinct, table, columns, selection, selectionArgs, groupBy, having, orderBy, limit, cancellationSignal);
    }

    public Cursor queryWithFactory(CursorFactory cursorFactory, boolean distinct, String table, String[] columns,
            String selection, String[] selectionArgs, String groupBy, String having, String orderBy, String limit) {
        return queryWithFactory(cursorFactory, distinct, table, columns, selection, selectionArgs, groupBy, having, orderBy, limit, null);
    }

    public Cursor queryWithFactory(CursorFactory cursorFactory, boolean distinct, String table, String[] columns,
            String selection, String[] selectionArgs, String groupBy, String having, String orderBy, String limit,
            CancellationSignal cancellationSignal) {
        String sql = SQLiteQueryBuilder.buildQueryString(distinct, table, columns, selection, groupBy, having, orderBy, limit);
        return rawQueryWithFactory(cursorFactory, sql, selectionArgs, findEditTable(table), cancellationSignal);
    }

    public Cursor query(String table, String[] columns, String selection, String[] selectionArgs,
            String groupBy, String having, String orderBy) {
        return query(false, table, columns, selection, selectionArgs, groupBy, having, orderBy, null);
    }

    public Cursor query(String table, String[] columns, String selection, String[] selectionArgs,
            String groupBy, String having, String orderBy, String limit) {
        return query(false, table, columns, selection, selectionArgs, groupBy, having, orderBy, limit);
    }

    public long insert(String table, String nullColumnHack, ContentValues values) {
        try {
            return insertWithOnConflict(table, nullColumnHack, values, CONFLICT_NONE);
        } catch(SQLException e) {
            return -1L;
        }
    }

    public long insertOrThrow(String table, String nullColumnHack, ContentValues values) throws SQLException {
        return insertWithOnConflict(table, nullColumnHack, values, CONFLICT_NONE);
    }

    public long replace(String table, String nullColumnHack, ContentValues initialValues) {
        try {
            return insertWithOnConflict(table, nullColumnHack, initialValues, CONFLICT_REPLACE);
        } catch(SQLException e) {
            return -1L;
        }
    }

    public long replaceOrThrow(String table, String nullColumnHack, ContentValues initialValues) throws SQLException {
        return insertWithOnConflict(table, nullColumnHack, initialValues, CONFLICT_REPLACE);
    }

    public long insertWithOnConflict(String table, String nullColumnHack, ContentValues initialValues, int conflictAlgorithm) {
        acquireReference();
        try {
            StringBuilder sql = new StringBuilder();
            sql.append("INSERT");
            sql.append(CONFLICT_VALUES[conflictAlgorithm]);
            sql.append(" INTO ").append(table).append('(');

            int size = (initialValues != null && initialValues.size() > 0) ? initialValues.size() : 0;
            Object[] bindArgs = null;
            if(size > 0) {
                bindArgs = new Object[size];
                int i = 0;
                for(Map.Entry<String, Object> entry : initialValues.valueSet()) {
                    if(i > 0) {
                        sql.append(',');
                    }
                    sql.append(entry.getKey());
                    bindArgs[i++] = entry.getValue();
                }
                sql.append(") VALUES (");
                for(int j = 0; j < size; j++) {
                    if(j > 0) {
                        sql.append(',');
                    }
                    sql.append('?');
                }
            } else {
                sql.append(nullColumnHack).append(") VALUES (NULL");
            }
            sql.append(')');

            try(SQLiteStatement st = new SQLiteStatement(this, sql.toString(), bindArgs)) {
                return st.executeInsert();
            }
        } finally {
            releaseReference();
        }
    }

    public int delete(String table, String whereClause, String[] whereArgs) {
        acquireReference();
        try {
            String sql = "DELETE FROM " + table + (!TextUtils.isEmpty(whereClause) ? " WHERE " + whereClause : "");
            try(SQLiteStatement st = new SQLiteStatement(this, sql, whereArgs)) {
                return st.executeUpdateDelete();
            }
        } finally {
            releaseReference();
        }
    }

    public int update(String table, ContentValues values, String whereClause, String[] whereArgs) {
        return updateWithOnConflict(table, values, whereClause, whereArgs, CONFLICT_NONE);
    }

    public int updateWithOnConflict(String table, ContentValues values, String whereClause, String[] whereArgs, int conflictAlgorithm) {
        if(values == null || values.size() < 1) {
            throw new IllegalArgumentException("Empty values");
        }
        acquireReference();
        try {
            StringBuilder sql = new StringBuilder();
            sql.append("UPDATE ");
            sql.append(CONFLICT_VALUES[conflictAlgorithm]);
            sql.append(table).append(" SET ");

            int setSize = values.size();
            int whereSize = whereArgs != null ? whereArgs.length : 0;
            Object[] bindArgs = new Object[setSize + whereSize];
            int i = 0;
            for(Map.Entry<String, Object> entry : values.valueSet()) {
                if(i > 0) {
                    sql.append(',');
                }
                sql.append(entry.getKey()).append("=?");
                bindArgs[i++] = entry.getValue();
            }
            if(whereArgs != null) {
                for(int j = 0; j < whereSize; j++) {
                    bindArgs[i++] = whereArgs[j];
                }
            }
            if(!TextUtils.isEmpty(whereClause)) {
                sql.append(" WHERE ").append(whereClause);
            }
            try(SQLiteStatement st = new SQLiteStatement(this, sql.toString(), bindArgs)) {
                return st.executeUpdateDelete();
            }
        } finally {
            releaseReference();
        }
    }

    public int getVersion() {
        try(SQLiteStatement st = compileStatement("PRAGMA user_version")) {
            return (int) st.simpleQueryForLong();
        }
    }

    public void setVersion(int version) {
        execSQL("PRAGMA user_version = " + version);
    }

    public boolean needUpgrade(int newVersion) {
        return newVersion > getVersion();
    }

    public boolean isReadOnly() {
        return (mOpenFlags & OPEN_READONLY) != 0;
    }

    public boolean isInMemoryDatabase() {
        return ":memory:".equals(mPath);
    }

    public boolean isOpen() {
        return !mClosed;
    }

    public final String getPath() {
        return mPath;
    }

    public void setLocale(Locale locale) {
    }

    public void setMaxSqlCacheSize(int cacheSize) {
        if(cacheSize > MAX_SQL_CACHE_SIZE || cacheSize < 0) {
            throw new IllegalStateException("expected value between 0 and " + MAX_SQL_CACHE_SIZE);
        }
    }

    public void setForeignKeyConstraintsEnabled(boolean enable) {
        execSQL(enable ? "PRAGMA foreign_keys = ON" : "PRAGMA foreign_keys = OFF");
    }

    public boolean enableWriteAheadLogging() {
        mWalEnabled = true;
        return true;
    }

    public void disableWriteAheadLogging() {
        mWalEnabled = false;
    }

    public boolean isWriteAheadLoggingEnabled() {
        return mWalEnabled;
    }

    public void reopenReadWrite() {
    }

    public void execPerConnectionSQL(String sql, Object[] bindArgs) throws SQLException {
        execSQL(sql, bindArgs);
    }

    public long getMaximumSize() {
        return 0L;
    }

    public long setMaximumSize(long numBytes) {
        return numBytes;
    }

    public long getPageSize() {
        try(SQLiteStatement st = compileStatement("PRAGMA page_size")) {
            return st.simpleQueryForLong();
        }
    }

    public void setPageSize(long numBytes) {
        execSQL("PRAGMA page_size = " + numBytes);
    }

    public List<Pair<String, String>> getAttachedDbs() {
        List<Pair<String, String>> out = new ArrayList<>();
        acquireLock();
        try {
            try(Statement st = mConnection.createStatement();
                ResultSet rs = st.executeQuery("PRAGMA database_list")) {
                while(rs.next()) {
                    out.add(new Pair<>(rs.getString(2), rs.getString(3)));
                }
            }
        } catch(java.sql.SQLException e) {
            throw wrapException(e, "PRAGMA database_list");
        } finally {
            releaseLock();
        }
        return out;
    }

    public boolean isDatabaseIntegrityOk() {
        return true;
    }

    public static String findEditTable(String tables) {
        if(!TextUtils.isEmpty(tables)) {
            int spacepos = tables.indexOf(' ');
            int commapos = tables.indexOf(',');
            if(spacepos > 0 && (spacepos < commapos || commapos < 0)) {
                return tables.substring(0, spacepos);
            } else if(commapos > 0 && (commapos < spacepos || spacepos < 0)) {
                return tables.substring(0, commapos);
            }
            return tables;
        }
        throw new IllegalStateException("Invalid tables");
    }

    @Override
    public String toString() {
        return "SQLiteDatabase: " + mPath;
    }
}
