package android.content;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public class ContentResolver {
    private final Context context;

    public ContentResolver(Context context) {
        this.context = context;
    }

    public String getType(Uri uri) {
        if(uri == null) {
            return null;
        }
        String path = uri.getPath();
        if(path == null) {
            return null;
        }
        int dot = path.lastIndexOf('.');
        if(dot < 0 || dot + 1 >= path.length()) {
            return null;
        }
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(path.substring(dot + 1));
    }

    public InputStream openInputStream(Uri uri) throws FileNotFoundException {
        if(uri == null || uri.getPath() == null) {
            throw new FileNotFoundException("Null URI");
        }
        return new FileInputStream(new File(uri.getPath()));
    }

    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        String[] cols = projection != null && projection.length > 0
            ? projection
            : new String[] {"document_id", "mime_type"};
        List<Object[]> rows = new ArrayList<>();
        if(uri != null && uri.getPath() != null) {
            File dir = new File(uri.getPath());
            File[] files = dir.isDirectory() ? dir.listFiles() : null;
            if(files != null) {
                Arrays.sort(files, Comparator.comparing(File::getName));
                for(File f : files) {
                    if(!f.isFile()) {
                        continue;
                    }
                    String mime = getType(Uri.fromFile(f));
                    if(mime == null) {
                        mime = "application/octet-stream";
                    }
                    Object[] row = new Object[cols.length];
                    for(int c = 0; c < cols.length; c++) {
                        if("mime_type".equals(cols[c])) {
                            row[c] = mime;
                        } else if("_display_name".equals(cols[c])) {
                            row[c] = f.getName();
                        } else {
                            row[c] = f.getAbsolutePath();
                        }
                    }
                    rows.add(row);
                }
            }
        }
        return new MatrixCursor(cols, rows);
    }
}
