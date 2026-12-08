package android.database.sqlite;

import android.content.Context;
import java.io.File;

public abstract class SQLiteOpenHelper {
    private final Context context;
    private final String name;
    private final int version;
    private SQLiteDatabase db;

    public SQLiteOpenHelper(Context context, String name, SQLiteDatabase.CursorFactory factory, int version) {
        this.context = context;
        this.name = name;
        this.version = version;
    }

    public abstract void onCreate(SQLiteDatabase db);
    public abstract void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion);

    public synchronized SQLiteDatabase getWritableDatabase() {
        if(db != null && db.isOpen()) {
            return db;
        }
        File dbFile = context.getDatabasePath(name != null ? name : "memory.db");
        db = SQLiteDatabase.openOrCreateDatabase(dbFile, null);
        int curVer = db.getVersion();
        if(curVer == 0) {
            onCreate(db);
            db.setVersion(version);
        } else if(curVer < version) {
            onUpgrade(db, curVer, version);
            db.setVersion(version);
        }
        return db;
    }

    public synchronized SQLiteDatabase getReadableDatabase() {
        return getWritableDatabase();
    }

    public synchronized void close() {
        if(db != null) {
            db.close();
            db = null;
        }
    }
}
