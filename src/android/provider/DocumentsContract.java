package android.provider;

import android.net.Uri;
import java.io.File;

public final class DocumentsContract {
    public static final class Document {
        public static final String COLUMN_DOCUMENT_ID = "document_id";
        public static final String COLUMN_MIME_TYPE = "mime_type";
    }

    public static String getTreeDocumentId(Uri documentUri) {
        return documentUri != null ? documentUri.getPath() : "";
    }

    public static Uri buildChildDocumentsUriUsingTree(Uri treeUri, String parentDocumentId) {
        if(parentDocumentId != null && !parentDocumentId.isEmpty()) {
            return Uri.fromFile(new File(parentDocumentId));
        }
        return treeUri;
    }

    public static Uri buildDocumentUriUsingTree(Uri treeUri, String documentId) {
        if(documentId != null && !documentId.isEmpty()) {
            return Uri.fromFile(new File(documentId));
        }
        return treeUri;
    }
}
