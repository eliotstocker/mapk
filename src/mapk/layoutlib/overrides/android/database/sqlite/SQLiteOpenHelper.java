package android.database.sqlite;

import android.content.Context;
import android.database.DatabaseErrorHandler;
import java.io.File;

public abstract class SQLiteOpenHelper implements AutoCloseable {
    private final Context mContext;
    private final String mName;
    private final int mNewVersion;
    private final int mMinimumSupportedVersion;
    private SQLiteDatabase.OpenParams.Builder mOpenParamsBuilder;
    private SQLiteDatabase mDatabase;
    private boolean mIsInitializing;

    public SQLiteOpenHelper(Context context, String name, SQLiteDatabase.CursorFactory factory, int version) {
        this(context, name, factory, version, null);
    }

    public SQLiteOpenHelper(Context context, String name, SQLiteDatabase.CursorFactory factory, int version,
            DatabaseErrorHandler errorHandler) {
        this(context, name, factory, version, 0, errorHandler);
    }

    public SQLiteOpenHelper(Context context, String name, int version, SQLiteDatabase.OpenParams openParams) {
        this(context, name, version, 0, openParams.toBuilder());
    }

    public SQLiteOpenHelper(Context context, String name, SQLiteDatabase.CursorFactory factory, int version,
            int minimumSupportedVersion, DatabaseErrorHandler errorHandler) {
        this(context, name, version, minimumSupportedVersion, new SQLiteDatabase.OpenParams.Builder());
        mOpenParamsBuilder.setCursorFactory(factory);
        mOpenParamsBuilder.setErrorHandler(errorHandler);
    }

    private SQLiteOpenHelper(Context context, String name, int version, int minimumSupportedVersion,
            SQLiteDatabase.OpenParams.Builder openParamsBuilder) {
        if(version < 1) {
            throw new IllegalArgumentException("Version must be >= 1, was " + version);
        }
        this.mContext = context;
        this.mName = name;
        this.mNewVersion = version;
        this.mMinimumSupportedVersion = Math.max(0, minimumSupportedVersion);
        this.mOpenParamsBuilder = openParamsBuilder;
    }

    public String getDatabaseName() {
        return mName;
    }

    public void setWriteAheadLoggingEnabled(boolean enabled) {
        synchronized(this) {
            if(mOpenParamsBuilder.isWriteAheadLoggingEnabled() != enabled) {
                if(mDatabase != null && mDatabase.isOpen() && !mDatabase.isReadOnly()) {
                    if(enabled) {
                        mDatabase.enableWriteAheadLogging();
                    } else {
                        mDatabase.disableWriteAheadLogging();
                    }
                }
                mOpenParamsBuilder.setWriteAheadLoggingEnabled(enabled);
            }
        }
    }

    public void setLookasideConfig(int slotSize, int slotCount) {
        synchronized(this) {
            mOpenParamsBuilder.setLookasideConfig(slotSize, slotCount);
        }
    }

    public void setOpenParams(SQLiteDatabase.OpenParams openParams) {
        synchronized(this) {
            mOpenParamsBuilder = openParams.toBuilder();
        }
    }

    public void setIdleConnectionTimeout(long idleConnectionTimeoutMs) {
        synchronized(this) {
            mOpenParamsBuilder.setIdleConnectionTimeout(idleConnectionTimeoutMs);
        }
    }

    public SQLiteDatabase getWritableDatabase() {
        synchronized(this) {
            return getDatabaseLocked(true);
        }
    }

    public SQLiteDatabase getReadableDatabase() {
        synchronized(this) {
            return getDatabaseLocked(false);
        }
    }

    private SQLiteDatabase getDatabaseLocked(boolean writable) {
        if(mDatabase != null) {
            if(!mDatabase.isOpen()) {
                mDatabase = null;
            } else if(!writable || !mDatabase.isReadOnly()) {
                return mDatabase;
            }
        }
        if(mIsInitializing) {
            throw new IllegalStateException("getDatabase called recursively");
        }

        SQLiteDatabase db = mDatabase;
        try {
            mIsInitializing = true;
            SQLiteDatabase.OpenParams params = mOpenParamsBuilder.build();
            if(db == null) {
                if(mName == null) {
                    db = SQLiteDatabase.createInMemory(params);
                } else {
                    File dbFile = mContext != null ? mContext.getDatabasePath(mName) : new File(mName);
                    File parent = dbFile.getParentFile();
                    if(parent != null && !parent.exists()) {
                        parent.mkdirs();
                    }
                    db = SQLiteDatabase.openDatabase(dbFile, params);
                }
            }
            onConfigure(db);
            int version = db.getVersion();
            if(version != mNewVersion) {
                if(version > 0 && version < mMinimumSupportedVersion) {
                    File dbFile = new File(db.getPath());
                    onBeforeDelete(db);
                    db.close();
                    SQLiteDatabase.deleteDatabase(dbFile);
                    mIsInitializing = false;
                    return getDatabaseLocked(writable);
                }
                db.beginTransaction();
                try {
                    if(version == 0) {
                        onCreate(db);
                    } else if(version > mNewVersion) {
                        onDowngrade(db, version, mNewVersion);
                    } else {
                        onUpgrade(db, version, mNewVersion);
                    }
                    db.setVersion(mNewVersion);
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            }
            onOpen(db);
            mDatabase = db;
            return db;
        } finally {
            mIsInitializing = false;
            if(db != null && db != mDatabase) {
                db.close();
            }
        }
    }

    @Override
    public synchronized void close() {
        if(mIsInitializing) {
            throw new IllegalStateException("Closed during initialization");
        }
        if(mDatabase != null && mDatabase.isOpen()) {
            mDatabase.close();
            mDatabase = null;
        }
    }

    public void onConfigure(SQLiteDatabase db) {
    }

    public void onBeforeDelete(SQLiteDatabase db) {
    }

    public abstract void onCreate(SQLiteDatabase db);

    public abstract void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion);

    public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new SQLiteException("Can't downgrade database from version " + oldVersion + " to " + newVersion);
    }

    public void onOpen(SQLiteDatabase db) {
    }
}
