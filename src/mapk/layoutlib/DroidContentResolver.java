package mapk.layoutlib;

import android.content.ContentProvider;
import android.content.ContentUris;
import android.content.Context;
import android.content.UriPermission;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import com.android.layoutlib.bridge.android.BridgeContentResolver;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import mapk.runtime.MacSystemBridge;

final class DroidContentResolver extends BridgeContentResolver {
    public static final String PICKER_AUTHORITY = "mapk.picker";
    private static final String DOCUMENTS_AUTHORITY = "com.android.externalstorage.documents";
    private static final AtomicLong NEXT_PICKED_ID = new AtomicLong(1L);
    private static final ConcurrentHashMap<Long, File> PICKED_FILES = new ConcurrentHashMap<>();
    private static final String[] DEFAULT_MEDIA_PROJECTION = {
        "_id", "_display_name", "_data", "_size", "date_added",
        "date_modified", "mime_type", "volume_name", "relative_path",
        "is_music", "title"
    };
    private static final String[] DEFAULT_ALBUM_PROJECTION = {
        "_id", "album", "artist", "numsongs", "minyear", "maxyear", "album_art"
    };
    private static final String[] DEFAULT_DOC_PROJECTION = {
        "document_id", "_display_name", "mime_type", "_size", "last_modified"
    };
    private static final Set<String> AUDIO_EXTS = new HashSet<>(Arrays.asList(
        "mp3", "flac", "ogg", "oga", "opus", "m4a", "m4b", "aac", "wav", "wma"
    ));
    private static final int ATOM_MOOV = 0x6d6f6f76;
    private static final int ATOM_MDAT = 0x6d646174;
    private static final int ATOM_FREE = 0x66726565;
    private static final int ATOM_UDTA = 0x75647461;
    private static final int ATOM_META = 0x6d657461;
    private static final int ATOM_ILST = 0x696c7374;
    private static final int ATOM_COVR = 0x636f7672;
    private static final int ATOM_DATA = 0x64617461;
    private static final int MAX_MOOV_BYTES = 8 * 1024 * 1024;

    private static final class AlbumRecord {
        final long albumId;
        final String album;
        String artist;
        int numSongs;
        int minYear;
        int maxYear;

        AlbumRecord(long albumId, String album, String artist) {
            this.albumId = albumId;
            this.album = album;
            this.artist = artist;
        }
    }

    private final Context ownerContext;
    private final LayoutlibRuntime runtime;
    private final File mediaRoot;
    private final boolean explicitMediaDir;
    private final Map<Long, File> idToFile = new HashMap<>();
    private final Map<File, Long> fileToId = new HashMap<>();
    private final Map<Long, Long> albumIdToArtworkTrackId = new HashMap<>();
    private final Map<Long, AlbumRecord> albumsById = new HashMap<>();
    private final Map<Long, MacSystemBridge.AppleMusicTrack> idToAppleTrack = new HashMap<>();
    private final Map<Long, byte[]> albumArtCache = new HashMap<>();
    private final Set<Long> skippedInjectIds = new HashSet<>();
    private final List<UriPermission> persistedPermissions = new ArrayList<>();
    private long nextId = 1L;

    DroidContentResolver(Context context, LayoutlibRuntime runtime, File mediaRoot) {
        super(context);
        this.ownerContext = context;
        this.runtime = runtime;
        String configured = System.getProperty("mapk.media.dir");
        this.explicitMediaDir = configured != null && !configured.isEmpty();
        this.mediaRoot = mediaRoot != null ? mediaRoot : DroidSystemServices.resolveMediaRoot();
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        return query(uri, projection, selection, selectionArgs, sortOrder, null);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder, CancellationSignal cancellationSignal) {
        Cursor c = queryCustom(uri, projection, selection);
        if(c != null) {
            return c;
        }
        Cursor sup = super.query(uri, projection, selection, selectionArgs, sortOrder, cancellationSignal);
        return sup != null ? sup : new MatrixCursor(projection != null ? projection : new String[0]);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, Bundle queryArgs, CancellationSignal cancellationSignal) {
        String selection = queryArgs != null ? queryArgs.getString("android:query-arg-sql-selection") : null;
        Cursor c = queryCustom(uri, projection, selection);
        if(c != null) {
            return c;
        }
        Cursor sup = super.query(uri, projection, queryArgs, cancellationSignal);
        return sup != null ? sup : new MatrixCursor(projection != null ? projection : new String[0]);
    }

    @Override
    public ParcelFileDescriptor openFileDescriptor(Uri uri, String mode) throws FileNotFoundException {
        return openFileDescriptor(uri, mode, null);
    }

    @Override
    public ParcelFileDescriptor openFileDescriptor(Uri uri, String mode,
            CancellationSignal signal) throws FileNotFoundException {
        byte[] artBytes = resolveAlbumArtBytes(uri);
        if(artBytes != null && artBytes.length > 0) {
            try {
                long albumId = ContentUris.parseId(uri);
                File cacheDir = ownerContext.getCacheDir();
                if(!cacheDir.exists()) {
                    cacheDir.mkdirs();
                }
                File cacheFile = new File(cacheDir, "albumart_" + albumId + ".img");
                Files.write(cacheFile.toPath(), artBytes);
                RandomAccessFile raf = new RandomAccessFile(cacheFile, "r");
                return new OwnedParcelFileDescriptor(raf, cacheFile, artBytes.length, false);
            } catch(Exception e) {
                throw new FileNotFoundException("Failed opening album art for " + uri + ": " + e.getMessage());
            }
        }
        File file = resolveFile(uri);
        if(file == null && uri != null && "content".equals(uri.getScheme())) {
            ContentProvider provider = runtime != null ? runtime.getContentProvider(uri.getAuthority()) : null;
            if(provider != null) {
                return provider.openFile(uri, mode != null ? mode : "r");
            }
        }
        if(file == null || !file.isFile()) {
            throw new FileNotFoundException("No file backing URI: " + uri);
        }
        if("media".equals(uri.getAuthority())) {
            file = maybeInjectAppleMusicCover(uri, file);
        }
        boolean rw = mode != null && mode.contains("w");
        try {
            RandomAccessFile raf = new RandomAccessFile(file, rw ? "rw" : "r");
            return new OwnedParcelFileDescriptor(raf, file, file.length(), rw);
        } catch(FileNotFoundException e) {
            throw e;
        } catch(IOException e) {
            throw new FileNotFoundException("Failed opening " + file + ": " + e.getMessage());
        }
    }

    private static final class OwnedParcelFileDescriptor extends ParcelFileDescriptor {
        private final RandomAccessFile raf;
        private final File backingFile;
        private final FileDescriptor fd;
        private final long statSize;
        private final boolean rw;

        OwnedParcelFileDescriptor(RandomAccessFile raf, File backingFile, long statSize, boolean rw) throws IOException {
            //pass null wrapper to bypass ART-only FileDescriptor.getOwnerId$
            super((ParcelFileDescriptor) null);
            this.raf = raf;
            this.backingFile = backingFile;
            this.fd = raf.getFD();
            this.statSize = statSize;
            this.rw = rw;
            PosixParcelFileDescriptor.registerFile(this.fd, backingFile);
        }

        @Override
        public ParcelFileDescriptor dup() throws IOException {
            return PosixParcelFileDescriptor.open(backingFile, rw ? MODE_READ_WRITE : MODE_READ_ONLY);
        }

        @Override
        public int detachFd() {
            try {
                int mode = rw ? MODE_READ_WRITE : MODE_READ_ONLY;
                int detached = PosixParcelFileDescriptor.open(backingFile, mode).detachFd();
                raf.close();
                return detached;
            } catch(IOException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public FileDescriptor getFileDescriptor() {
            return fd;
        }

        @Override
        public long getStatSize() {
            return statSize;
        }

        @Override
        public boolean canDetectErrors() {
            return false;
        }

        @Override
        public void checkError() {
        }

        @Override
        public void close() throws IOException {
            raf.close();
        }
    }

    @Override
    public InputStream openInputStream(Uri uri) throws FileNotFoundException {
        byte[] artBytes = resolveAlbumArtBytes(uri);
        if(artBytes != null && artBytes.length > 0) {
            return new ByteArrayInputStream(artBytes);
        }
        File file = resolveFile(uri);
        if(file == null && uri != null && "content".equals(uri.getScheme())) {
            ContentProvider provider = runtime != null ? runtime.getContentProvider(uri.getAuthority()) : null;
            if(provider != null) {
                ParcelFileDescriptor pfd = provider.openFile(uri, "r");
                if(pfd != null) {
                    return new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                }
            }
        }
        if(file == null || !file.isFile()) {
            throw new FileNotFoundException("No file backing URI: " + uri);
        }
        if("media".equals(uri.getAuthority())) {
            file = maybeInjectAppleMusicCover(uri, file);
        }
        return new FileInputStream(file);
    }

    @Override
    public AssetFileDescriptor openAssetFileDescriptor(Uri uri, String mode) throws FileNotFoundException {
        return openAssetFileDescriptor(uri, mode, null);
    }

    @Override
    public AssetFileDescriptor openAssetFileDescriptor(Uri uri, String mode,
            CancellationSignal signal) throws FileNotFoundException {
        ParcelFileDescriptor pfd = openFileDescriptor(uri, mode, signal);
        long statSize = pfd != null ? pfd.getStatSize() : AssetFileDescriptor.UNKNOWN_LENGTH;
        long len = statSize >= 0L ? statSize : AssetFileDescriptor.UNKNOWN_LENGTH;
        return new AssetFileDescriptor(pfd, 0L, len);
    }

    @Override
    public AssetFileDescriptor openTypedAssetFileDescriptor(Uri uri, String mimeTypeFilter, Bundle opts)
            throws FileNotFoundException {
        return openAssetFileDescriptor(uri, "r", null);
    }

    @Override
    public AssetFileDescriptor openTypedAssetFileDescriptor(Uri uri, String mimeTypeFilter, Bundle opts,
            CancellationSignal signal) throws FileNotFoundException {
        return openAssetFileDescriptor(uri, "r", signal);
    }

    @Override
    public void takePersistableUriPermission(Uri uri, int modeFlags) {
        if(uri == null) {
            return;
        }
        for(int i = 0; i < persistedPermissions.size(); i++) {
            if(uri.equals(persistedPermissions.get(i).getUri())) {
                return;
            }
        }
        persistedPermissions.add(new UriPermission(uri, modeFlags, System.currentTimeMillis()));
    }

    @Override
    public void releasePersistableUriPermission(Uri uri, int modeFlags) {
        if(uri == null) {
            return;
        }
        persistedPermissions.removeIf(p -> uri.equals(p.getUri()));
    }

    @Override
    public List<UriPermission> getPersistedUriPermissions() {
        return new ArrayList<>(persistedPermissions);
    }

    @Override
    public List<UriPermission> getOutgoingPersistedUriPermissions() {
        return new ArrayList<>(persistedPermissions);
    }

    @Override
    public String getType(Uri uri) {
        if(uri != null) {
            File file = resolveFile(uri);
            if(file != null) {
                return file.isDirectory() ? DocumentsContract.Document.MIME_TYPE_DIR : detectMimeType(file);
            }
        }
        return super.getType(uri);
    }

    public static Uri registerPickedFile(File file) {
        if(file == null || !file.isFile()) {
            return null;
        }
        long id = NEXT_PICKED_ID.getAndIncrement();
        PICKED_FILES.put(id, file);
        return new Uri.Builder()
            .scheme("content")
            .authority(PICKER_AUTHORITY)
            .appendPath("item")
            .appendPath(String.valueOf(id))
            .appendPath(file.getName())
            .build();
    }

    private static File resolvePickedFile(Uri uri) {
        if(uri == null || !PICKER_AUTHORITY.equals(uri.getAuthority())) {
            return null;
        }
        List<String> segs = uri.getPathSegments();
        if(segs == null || segs.size() < 2 || !"item".equals(segs.get(0))) {
            return null;
        }
        try {
            long id = Long.parseLong(segs.get(1));
            return PICKED_FILES.get(id);
        } catch(NumberFormatException ignored) {
            return null;
        }
    }

    private Cursor queryCustom(Uri uri, String[] projection, String selection) {
        if(uri == null) {
            return null;
        }
        String auth = uri.getAuthority();
        String path = uri.getPath();
        if(PICKER_AUTHORITY.equals(auth)) {
            return queryPickedFile(uri, projection);
        }
        if("media".equals(auth) && path != null && path.contains("/audio/media")) {
            return queryMediaStoreAudio(projection, selection);
        }
        if("media".equals(auth) && path != null && path.contains("/audio/albums")) {
            return queryMediaStoreAlbums(projection);
        }
        if(DOCUMENTS_AUTHORITY.equals(auth)) {
            return queryDocuments(uri, projection);
        }
        return null;
    }

    private Cursor queryPickedFile(Uri uri, String[] projection) {
        String[] cols = (projection != null && projection.length > 0)
            ? projection
            : new String[] {"_display_name", "_size", "mime_type", "_data", "last_modified"};
        MatrixCursor cursor = new MatrixCursor(cols);
        File file = resolvePickedFile(uri);
        if(file == null || !file.isFile()) {
            return cursor;
        }
        List<String> segs = uri.getPathSegments();
        long id = 0L;
        if(segs != null && segs.size() >= 2) {
            try {
                id = Long.parseLong(segs.get(1));
            } catch(NumberFormatException ignored) {
            }
        }
        Object[] row = new Object[cols.length];
        for(int i = 0; i < cols.length; i++) {
            switch(cols[i]) {
                case "_id":
                    row[i] = id;
                    break;
                case "_display_name":
                    row[i] = file.getName();
                    break;
                case "_size":
                    row[i] = file.length();
                    break;
                case "mime_type":
                    row[i] = detectMimeType(file);
                    break;
                case "_data":
                    row[i] = file.getAbsolutePath();
                    break;
                case "last_modified":
                    row[i] = file.lastModified();
                    break;
                case "date_modified":
                case "date_added":
                    row[i] = file.lastModified() / 1000L;
                    break;
                case "title":
                    row[i] = stripExtension(file.getName());
                    break;
                case "document_id":
                    row[i] = "picked:" + id;
                    break;
                default:
                    row[i] = null;
                    break;
            }
        }
        cursor.addRow(row);
        return cursor;
    }

    private synchronized Cursor queryMediaStoreAudio(String[] projection, String selection) {
        String[] cols = (projection != null && projection.length > 0) ? projection : DEFAULT_MEDIA_PROJECTION;
        MatrixCursor cursor = new MatrixCursor(cols);

        if(!explicitMediaDir) {
            List<MacSystemBridge.AppleMusicTrack> appleTracks = MacSystemBridge.queryAppleMusicTracks();
            if(appleTracks.size() > 0) {
                albumsById.clear();
                albumIdToArtworkTrackId.clear();
                boolean musicOnly = selection != null && selection.contains("is_music=1");
                for(MacSystemBridge.AppleMusicTrack track : appleTracks) {
                    File file = new File(track.path);
                    if(!file.isFile()) {
                        continue;
                    }
                    if(musicOnly && track.mediaKind != 1) {
                        continue;
                    }
                    long id = toPositiveId(track.persistentId, file.getAbsolutePath());
                    String albumKey = !track.album.isEmpty()
                        ? track.album
                        : (file.getParent() != null ? file.getParent() : "");
                    long albumId = toPositiveId(track.albumId, albumKey);
                    String artistKey = !track.artist.isEmpty() ? track.artist : track.albumArtist;
                    long artistId = toPositiveId(track.artistId, artistKey);

                    idToFile.put(id, file);
                    fileToId.put(file, id);
                    idToAppleTrack.put(id, track);

                    AlbumRecord rec = albumsById.get(albumId);
                    if(rec == null) {
                        String recArtist = !track.albumArtist.isEmpty() ? track.albumArtist : track.artist;
                        rec = new AlbumRecord(albumId, track.album, recArtist);
                        albumsById.put(albumId, rec);
                    }
                    rec.numSongs++;
                    if(track.year > 0) {
                        if(rec.minYear < 1 || track.year < rec.minYear) {
                            rec.minYear = track.year;
                        }
                        if(track.year > rec.maxYear) {
                            rec.maxYear = track.year;
                        }
                    }
                    if(track.hasArtwork && track.persistentId != 0L && !albumIdToArtworkTrackId.containsKey(albumId)) {
                        albumIdToArtworkTrackId.put(albumId, track.persistentId);
                    }

                    Object[] row = new Object[cols.length];
                    for(int i = 0; i < cols.length; i++) {
                        row[i] = appleTrackColumnValue(cols[i], track, file, id, albumId, artistId);
                    }
                    cursor.addRow(row);
                }
                return cursor;
            }
        }

        List<File> audioFiles = new ArrayList<>();
        collectAudioFiles(mediaRoot, audioFiles);
        Collections.sort(audioFiles, Comparator.comparing(File::getAbsolutePath));

        for(File f : audioFiles) {
            long id = getOrAssignId(f);
            Object[] row = new Object[cols.length];
            for(int i = 0; i < cols.length; i++) {
                row[i] = mediaColumnValue(cols[i], f, id);
            }
            cursor.addRow(row);
        }
        return cursor;
    }

    private synchronized Cursor queryMediaStoreAlbums(String[] projection) {
        if(albumsById.isEmpty() && !explicitMediaDir) {
            queryMediaStoreAudio(null, null);
        }
        String[] cols = (projection != null && projection.length > 0) ? projection : DEFAULT_ALBUM_PROJECTION;
        MatrixCursor cursor = new MatrixCursor(cols);
        List<AlbumRecord> albums = new ArrayList<>(albumsById.values());
        albums.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(
            a.album != null ? a.album : "", b.album != null ? b.album : ""));

        for(AlbumRecord rec : albums) {
            Object[] row = new Object[cols.length];
            for(int i = 0; i < cols.length; i++) {
                switch(cols[i]) {
                    case "_id":
                        row[i] = rec.albumId;
                        break;
                    case "album":
                        row[i] = rec.album;
                        break;
                    case "artist":
                        row[i] = rec.artist;
                        break;
                    case "numsongs":
                        row[i] = rec.numSongs;
                        break;
                    case "minyear":
                        row[i] = rec.minYear > 0 ? rec.minYear : null;
                        break;
                    case "maxyear":
                        row[i] = rec.maxYear > 0 ? rec.maxYear : null;
                        break;
                    case "album_art":
                        row[i] = albumIdToArtworkTrackId.containsKey(rec.albumId)
                            ? ("content://media/external/audio/albumart/" + rec.albumId)
                            : null;
                        break;
                    default:
                        row[i] = null;
                        break;
                }
            }
            cursor.addRow(row);
        }
        return cursor;
    }

    private Object appleTrackColumnValue(String col, MacSystemBridge.AppleMusicTrack track,
            File file, long id, long albumId, long artistId) {
        switch(col) {
            case "_id":
                return id;
            case "_display_name":
                return file.getName();
            case "_data":
                return file.getAbsolutePath();
            case "_size":
                return track.fileSize > 0L ? track.fileSize : file.length();
            case "date_added":
                return track.dateAddedSec > 0L ? track.dateAddedSec : (file.lastModified() / 1000L);
            case "date_modified": {
                long mod = track.dateModifiedSec > 0L ? track.dateModifiedSec : (file.lastModified() / 1000L);
                //bump mtime by 1s so Auxio re-indexes ITLibrary artwork into tracks without covr
                return (track.hasArtwork && isM4aFile(file.getName())) ? (mod + 1L) : mod;
            }
            case "mime_type":
                return detectMimeType(file);
            case "volume_name":
                return "external_primary";
            case "relative_path":
                return computeRelativeParent(file);
            case "is_music":
                return track.mediaKind == 1 ? 1 : 0;
            case "is_podcast":
                return track.mediaKind == 2 ? 1 : 0;
            case "is_audiobook":
                return track.mediaKind == 3 ? 1 : 0;
            case "title":
                return !track.title.isEmpty() ? track.title : stripExtension(file.getName());
            case "artist":
                return !track.artist.isEmpty() ? track.artist : null;
            case "album":
                return !track.album.isEmpty() ? track.album : null;
            case "album_artist":
                return !track.albumArtist.isEmpty() ? track.albumArtist : null;
            case "album_id":
                return albumId;
            case "artist_id":
                return artistId;
            case "duration":
                return track.durationMs;
            case "track":
                if(track.trackNumber < 1) {
                    return null;
                }
                return track.discNumber > 0 ? (track.discNumber * 1000 + track.trackNumber) : track.trackNumber;
            case "disc_number":
                return track.discNumber > 0 ? track.discNumber : null;
            case "year":
                return track.year > 0 ? track.year : null;
            case "genre":
                return !track.genre.isEmpty() ? track.genre : null;
            case "composer":
                return !track.composer.isEmpty() ? track.composer : null;
            default:
                return null;
        }
    }

    private Object mediaColumnValue(String col, File file, long id) {
        switch(col) {
            case "_id":
                return id;
            case "_display_name":
                return file.getName();
            case "_data":
                return file.getAbsolutePath();
            case "_size":
                return file.length();
            case "date_added":
            case "date_modified":
                return file.lastModified() / 1000L;
            case "mime_type":
                return detectMimeType(file);
            case "volume_name":
                return "external_primary";
            case "relative_path":
                return computeRelativeParent(file);
            case "is_music":
                return 1;
            case "title":
                return stripExtension(file.getName());
            default:
                return null;
        }
    }

    private Cursor queryDocuments(Uri uri, String[] projection) {
        String[] cols = (projection != null && projection.length > 0) ? projection : DEFAULT_DOC_PROJECTION;
        MatrixCursor cursor = new MatrixCursor(cols);
        String docId = extractDocumentId(uri);
        File target = resolveDocumentFile(docId);
        if(target == null || !target.exists()) {
            return cursor;
        }
        String path = uri.getPath();
        boolean isChildren = path != null && path.endsWith("/children");
        if(isChildren) {
            File[] children = target.listFiles();
            if(children != null) {
                Arrays.sort(children, Comparator.comparing(File::getName));
                for(File child : children) {
                    if(child.getName().startsWith(".")) {
                        continue;
                    }
                    String childId = toDocumentId(child);
                    cursor.addRow(buildDocumentRow(cols, child, childId));
                }
            }
        } else {
            cursor.addRow(buildDocumentRow(cols, target, docId != null ? docId : toDocumentId(target)));
        }
        return cursor;
    }

    private Object[] buildDocumentRow(String[] cols, File file, String docId) {
        Object[] row = new Object[cols.length];
        for(int i = 0; i < cols.length; i++) {
            switch(cols[i]) {
                case "document_id":
                    row[i] = docId;
                    break;
                case "_display_name":
                    row[i] = file.equals(mediaRoot) ? "Internal shared storage" : file.getName();
                    break;
                case "mime_type":
                    row[i] = file.isDirectory() ? DocumentsContract.Document.MIME_TYPE_DIR : detectMimeType(file);
                    break;
                case "_size":
                    row[i] = file.isDirectory() ? 0L : file.length();
                    break;
                case "last_modified":
                    row[i] = file.lastModified();
                    break;
                case "flags":
                    row[i] = 0;
                    break;
                default:
                    row[i] = null;
                    break;
            }
        }
        return row;
    }

    private synchronized byte[] resolveAlbumArtBytes(Uri uri) {
        if(uri == null || !"media".equals(uri.getAuthority())) {
            return null;
        }
        String path = uri.getPath();
        if(path == null || !path.contains("/audio/albumart")) {
            return null;
        }
        try {
            long albumId = ContentUris.parseId(uri);
            Long trackPersistentId = albumIdToArtworkTrackId.get(albumId);
            if(trackPersistentId == null && !explicitMediaDir && albumsById.isEmpty()) {
                queryMediaStoreAudio(null, null);
                trackPersistentId = albumIdToArtworkTrackId.get(albumId);
            }
            if(trackPersistentId == null) {
                return null;
            }
            byte[] bytes = MacSystemBridge.readAppleMusicArtwork(trackPersistentId);
            return (bytes != null && bytes.length > 0) ? bytes : null;
        } catch(Exception ignored) {
            return null;
        }
    }

    private synchronized File resolveFile(Uri uri) {
        if(uri == null) {
            return null;
        }
        String scheme = uri.getScheme();
        if("file".equals(scheme)) {
            return uri.getPath() != null ? new File(uri.getPath()) : null;
        }
        String auth = uri.getAuthority();
        if("media".equals(auth)) {
            try {
                long id = ContentUris.parseId(uri);
                File found = idToFile.get(id);
                if(found != null) {
                    return found;
                }
                if(!explicitMediaDir) {
                    List<MacSystemBridge.AppleMusicTrack> appleTracks = MacSystemBridge.queryAppleMusicTracks();
                    for(MacSystemBridge.AppleMusicTrack t : appleTracks) {
                        File f = new File(t.path);
                        if(f.isFile()) {
                            long tid = toPositiveId(t.persistentId, f.getAbsolutePath());
                            idToFile.put(tid, f);
                            fileToId.put(f, tid);
                            idToAppleTrack.put(tid, t);
                        }
                    }
                    found = idToFile.get(id);
                    if(found != null) {
                        return found;
                    }
                }
                List<File> rescan = new ArrayList<>();
                collectAudioFiles(mediaRoot, rescan);
                Collections.sort(rescan, Comparator.comparing(File::getAbsolutePath));
                for(File f : rescan) {
                    getOrAssignId(f);
                }
                return idToFile.get(id);
            } catch(Exception ignored) {
                return null;
            }
        }
        if(PICKER_AUTHORITY.equals(auth)) {
            return resolvePickedFile(uri);
        }
        if(DOCUMENTS_AUTHORITY.equals(auth)) {
            return resolveDocumentFile(extractDocumentId(uri));
        }
        return null;
    }

    private static long toPositiveId(long rawId, String fallbackKey) {
        if(rawId != 0L) {
            long pos = rawId & Long.MAX_VALUE;
            return pos > 0L ? pos : 1L;
        }
        String key = fallbackKey != null ? fallbackKey : "";
        long h = key.hashCode() & 0x7fffffffL;
        return h > 0L ? h : 1L;
    }

    private String extractDocumentId(Uri uri) {
        try {
            if(DocumentsContract.isDocumentUri(ownerContext, uri)) {
                return DocumentsContract.getDocumentId(uri);
            }
        } catch(Exception ignored) {
        }
        List<String> segs = uri.getPathSegments();
        for(int i = segs.size() - 1; i >= 0; i--) {
            if("document".equals(segs.get(i)) && i + 1 < segs.size()) {
                return segs.get(i + 1);
            }
        }
        for(int i = 0; i + 1 < segs.size(); i++) {
            if("tree".equals(segs.get(i))) {
                return segs.get(i + 1);
            }
        }
        return "primary:";
    }

    private File resolveDocumentFile(String docId) {
        if(docId == null || docId.isEmpty()) {
            return mediaRoot;
        }
        int colon = docId.indexOf(':');
        String rel = colon >= 0 ? docId.substring(colon + 1) : docId;
        while(rel.startsWith("/")) {
            rel = rel.substring(1);
        }
        return rel.isEmpty() ? mediaRoot : new File(mediaRoot, rel);
    }

    private String toDocumentId(File file) {
        String rootPath = mediaRoot.getAbsolutePath();
        String filePath = file.getAbsolutePath();
        if(filePath.equals(rootPath)) {
            return "primary:";
        }
        String rel = filePath.startsWith(rootPath + File.separator)
            ? filePath.substring(rootPath.length() + 1)
            : file.getName();
        return "primary:" + rel.replace(File.separatorChar, '/');
    }

    private String computeRelativeParent(File file) {
        File parent = file.getParentFile();
        if(parent == null || parent.equals(mediaRoot)) {
            return "";
        }
        String rootPath = mediaRoot.getAbsolutePath();
        String parentPath = parent.getAbsolutePath();
        if(parentPath.startsWith(rootPath + File.separator)) {
            String rel = parentPath.substring(rootPath.length() + 1).replace(File.separatorChar, '/');
            return rel.endsWith("/") ? rel : (rel + "/");
        }
        return "";
    }

    private long getOrAssignId(File file) {
        Long existing = fileToId.get(file);
        if(existing != null) {
            return existing;
        }
        long id = nextId++;
        fileToId.put(file, id);
        idToFile.put(id, file);
        return id;
    }

    private static void collectAudioFiles(File dir, List<File> out) {
        if(dir == null || !dir.isDirectory()) {
            return;
        }
        File[] children = dir.listFiles();
        if(children == null) {
            return;
        }
        for(File child : children) {
            String name = child.getName();
            if(name.startsWith(".")) {
                continue;
            }
            if(child.isDirectory()) {
                collectAudioFiles(child, out);
            } else if(child.isFile() && isAudioFile(name)) {
                out.add(child);
            }
        }
    }

    private static boolean isAudioFile(String name) {
        String ext = getExtension(name);
        return AUDIO_EXTS.contains(ext);
    }

    private static boolean isM4aFile(String name) {
        String ext = getExtension(name);
        return "m4a".equals(ext) || "m4b".equals(ext);
    }

    private synchronized File maybeInjectAppleMusicCover(Uri uri, File original) {
        long id;
        try {
            id = ContentUris.parseId(uri);
        } catch(Exception ignored) {
            return original;
        }
        MacSystemBridge.AppleMusicTrack track = idToAppleTrack.get(id);
        if(track == null || !track.hasArtwork || !isM4aFile(original.getName()) || skippedInjectIds.contains(id)) {
            return original;
        }

        File cacheRoot = new File(System.getProperty("user.home"), ".mapk/cache/apple-music-art");
        File cached = new File(cacheRoot, id + "_" + original.lastModified() + "_" + original.length() + ".m4a");
        if(cached.isFile() && cached.length() == original.length()) {
            return cached;
        }

        long albumKeyId = toPositiveId(track.albumId, !track.album.isEmpty() ? track.album : original.getParent());
        byte[] artBytes = albumArtCache.get(albumKeyId);
        if(artBytes == null) {
            artBytes = MacSystemBridge.readAppleMusicArtwork(track.persistentId);
            if(artBytes != null && artBytes.length > 0) {
                albumArtCache.put(albumKeyId, artBytes);
            }
        }
        if(artBytes == null || artBytes.length < 1) {
            return original;
        }

        File tmp = null;
        try {
            long moovStart = -1L;
            int moovSize = 0;
            long freeSize = 0L;
            byte[] origMoov;
            try(RandomAccessFile raf = new RandomAccessFile(original, "r")) {
                long fileLen = raf.length();
                byte[] hdr = new byte[8];
                long pos = 0L;
                while(pos + 8L <= fileLen) {
                    raf.seek(pos);
                    raf.readFully(hdr);
                    long sz = readU32(hdr, 0);
                    int typ = readS32(hdr, 4);
                    if(sz == 1L && pos + 16L <= fileLen) {
                        sz = raf.readLong();
                    }
                    if(sz < 8L || pos + sz > fileLen) {
                        break;
                    }
                    if(typ == ATOM_MOOV) {
                        if(sz <= MAX_MOOV_BYTES) {
                            moovStart = pos;
                            moovSize = (int) sz;
                        }
                        break;
                    }
                    if(typ == ATOM_MDAT) {
                        break;
                    }
                    pos += sz;
                }
                if(moovStart < 0L || moovSize < 16) {
                    skippedInjectIds.add(id);
                    return original;
                }
                long freeStart = moovStart + moovSize;
                if(freeStart + 8L > fileLen) {
                    skippedInjectIds.add(id);
                    return original;
                }
                raf.seek(freeStart);
                raf.readFully(hdr);
                freeSize = readU32(hdr, 0);
                int freeTyp = readS32(hdr, 4);
                if(freeTyp != ATOM_FREE || freeSize < 8L || freeStart + freeSize > fileLen) {
                    skippedInjectIds.add(id);
                    return original;
                }
                origMoov = new byte[moovSize];
                raf.seek(moovStart);
                raf.readFully(origMoov);
            }

            int[] udta = findChildAtom(origMoov, 8, moovSize, ATOM_UDTA);
            if(udta == null) {
                skippedInjectIds.add(id);
                return original;
            }
            int[] meta = findChildAtom(origMoov, udta[0] + 8, udta[0] + udta[1], ATOM_META);
            if(meta == null || meta[1] < 12) {
                skippedInjectIds.add(id);
                return original;
            }
            //meta is a FullBox (8-byte atom header + 4-byte version/flags)
            int[] ilst = findChildAtom(origMoov, meta[0] + 12, meta[0] + meta[1], ATOM_ILST);
            if(ilst == null) {
                skippedInjectIds.add(id);
                return original;
            }
            int ilstEnd = ilst[0] + ilst[1];
            if(findChildAtom(origMoov, ilst[0] + 8, ilstEnd, ATOM_COVR) != null) {
                skippedInjectIds.add(id);
                return original;
            }

            int covrSize = 24 + artBytes.length;
            long newFreeSize = freeSize - covrSize;
            if(newFreeSize < 0L || (newFreeSize > 0L && newFreeSize < 8L)) {
                skippedInjectIds.add(id);
                return original;
            }

            if(!cacheRoot.exists() && !cacheRoot.mkdirs()) {
                return original;
            }
            tmp = new File(cacheRoot, cached.getName() + ".tmp");
            if(!MacSystemBridge.cloneFile(original.getAbsolutePath(), tmp.getAbsolutePath())) {
                tmp.delete();
                return original;
            }

            byte[] patch = new byte[moovSize + covrSize + (newFreeSize >= 8L ? 8 : 0)];
            System.arraycopy(origMoov, 0, patch, 0, ilstEnd);
            addU32(patch, 0, covrSize);
            addU32(patch, udta[0], covrSize);
            addU32(patch, meta[0], covrSize);
            addU32(patch, ilst[0], covrSize);

            boolean isPng = artBytes.length >= 4
                && (artBytes[0] & 0xff) == 0x89
                && artBytes[1] == 0x50
                && artBytes[2] == 0x4e
                && artBytes[3] == 0x47;
            writeU32(patch, ilstEnd, covrSize);
            writeS32(patch, ilstEnd + 4, ATOM_COVR);
            writeU32(patch, ilstEnd + 8, 16L + artBytes.length);
            writeS32(patch, ilstEnd + 12, ATOM_DATA);
            writeU32(patch, ilstEnd + 16, isPng ? 14L : 13L);
            writeU32(patch, ilstEnd + 20, 0L);
            System.arraycopy(artBytes, 0, patch, ilstEnd + 24, artBytes.length);

            int tailLen = moovSize - ilstEnd;
            if(tailLen > 0) {
                System.arraycopy(origMoov, ilstEnd, patch, ilstEnd + covrSize, tailLen);
            }
            if(newFreeSize >= 8L) {
                int freeOff = moovSize + covrSize;
                writeU32(patch, freeOff, newFreeSize);
                writeS32(patch, freeOff + 4, ATOM_FREE);
            }

            try(RandomAccessFile rw = new RandomAccessFile(tmp, "rw")) {
                rw.seek(moovStart);
                rw.write(patch);
            }
            Files.move(tmp.toPath(), cached.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return cached;
        } catch(Exception ignored) {
            if(tmp != null && tmp.exists()) {
                tmp.delete();
            }
            return original;
        }
    }

    private static int[] findChildAtom(byte[] buf, int start, int end, int targetType) {
        int pos = start;
        while(pos + 8 <= end) {
            long sz = readU32(buf, pos);
            int typ = readS32(buf, pos + 4);
            if(sz < 8L || pos + sz > end) {
                break;
            }
            if(typ == targetType) {
                return new int[] {pos, (int) sz};
            }
            pos += (int) sz;
        }
        return null;
    }

    private static long readU32(byte[] buf, int off) {
        return ((long) (buf[off] & 0xff) << 24)
            | ((long) (buf[off + 1] & 0xff) << 16)
            | ((long) (buf[off + 2] & 0xff) << 8)
            | (long) (buf[off + 3] & 0xff);
    }

    private static int readS32(byte[] buf, int off) {
        return ((buf[off] & 0xff) << 24)
            | ((buf[off + 1] & 0xff) << 16)
            | ((buf[off + 2] & 0xff) << 8)
            | (buf[off + 3] & 0xff);
    }

    private static void writeU32(byte[] buf, int off, long val) {
        buf[off] = (byte) ((val >>> 24) & 0xff);
        buf[off + 1] = (byte) ((val >>> 16) & 0xff);
        buf[off + 2] = (byte) ((val >>> 8) & 0xff);
        buf[off + 3] = (byte) (val & 0xff);
    }

    private static void writeS32(byte[] buf, int off, int val) {
        writeU32(buf, off, val & 0xffffffffL);
    }

    private static void addU32(byte[] buf, int off, long delta) {
        writeU32(buf, off, readU32(buf, off) + delta);
    }

    private static String detectMimeType(File file) {
        String ext = getExtension(file.getName());
        switch(ext) {
            case "mp3": return "audio/mpeg";
            case "flac": return "audio/flac";
            case "ogg":
            case "oga": return "audio/ogg";
            case "opus": return "audio/opus";
            case "m4a":
            case "m4b": return "audio/mp4";
            case "aac": return "audio/aac";
            case "wav": return "audio/wav";
            case "wma": return "audio/x-ms-wma";
            case "jpg":
            case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "webp": return "image/webp";
            case "gif": return "image/gif";
            case "bmp": return "image/bmp";
            case "heic": return "image/heic";
            case "heif": return "image/heif";
            case "svg": return "image/svg+xml";
            case "mp4":
            case "m4v": return "video/mp4";
            case "mov": return "video/quicktime";
            case "webm": return "video/webm";
            case "mkv": return "video/x-matroska";
            case "3gp": return "video/3gpp";
            case "avi": return "video/x-msvideo";
            case "pdf": return "application/pdf";
            case "txt": return "text/plain";
            case "json": return "application/json";
            default: return "application/octet-stream";
        }
    }

    private static String getExtension(String name) {
        int dot = name.lastIndexOf('.');
        if(dot < 0 || dot + 1 >= name.length()) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}