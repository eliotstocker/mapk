package mapk.layoutlib;

import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import mapk.runtime.MacSystemBridge;

public final class PosixParcelFileDescriptor extends ParcelFileDescriptor {
    private static final Map<FileDescriptor, File> FD_TO_FILE =
        Collections.synchronizedMap(new WeakHashMap<>());
    private final File file;
    private final int mode;
    private int posixFd;
    private boolean closed;
    private RandomAccessFile lazyRaf;

    private PosixParcelFileDescriptor(File file, int mode, int posixFd) {
        //pass null wrapper to bypass ART-only FileDescriptor.getOwnerId$
        super((ParcelFileDescriptor) null);
        this.file = file;
        this.mode = mode;
        this.posixFd = posixFd;
    }

    public static ParcelFileDescriptor open(File file, int mode) throws FileNotFoundException {
        if(file == null) {
            throw new FileNotFoundException("Null file");
        }
        int fd = MacSystemBridge.openPosixFd(file.getAbsolutePath(), mode);
        if(fd < 0) {
            throw new FileNotFoundException("Failed opening " + file.getAbsolutePath());
        }
        return new PosixParcelFileDescriptor(file, mode, fd);
    }

    @Override
    public ParcelFileDescriptor dup() throws IOException {
        if(closed || posixFd < 0) {
            throw new IOException("Already closed");
        }
        int dupFd = MacSystemBridge.dupPosixFd(posixFd);
        if(dupFd < 0) {
            throw new IOException("Failed to dup fd " + posixFd);
        }
        return new PosixParcelFileDescriptor(file, mode, dupFd);
    }

    @Override
    public int detachFd() {
        if(closed || posixFd < 0) {
            throw new IllegalStateException("Already closed");
        }
        int out = posixFd;
        posixFd = -1;
        closed = true;
        return out;
    }

    @Override
    public int getFd() {
        if(closed || posixFd < 0) {
            throw new IllegalStateException("Already closed");
        }
        return posixFd;
    }

    @Override
    public FileDescriptor getFileDescriptor() {
        try {
            if(lazyRaf == null) {
                boolean rw = (mode & (MODE_WRITE_ONLY | MODE_READ_WRITE)) != 0;
                lazyRaf = new RandomAccessFile(file, rw ? "rw" : "r");
            }
            FileDescriptor fd = lazyRaf.getFD();
            FD_TO_FILE.put(fd, file);
            return fd;
        } catch(IOException e) {
            throw new RuntimeException(e);
        }
    }

    public static File lookupFile(FileDescriptor fd) {
        return fd != null ? FD_TO_FILE.get(fd) : null;
    }

    public static void registerFile(FileDescriptor fd, File file) {
        if(fd != null && file != null) {
            FD_TO_FILE.put(fd, file);
        }
    }

    @Override
    public long getStatSize() {
        return file.isFile() ? file.length() : -1L;
    }

    @Override
    public boolean canDetectErrors() {
        return false;
    }

    @Override
    public void checkError() throws IOException {
    }

    @Override
    public void close() throws IOException {
        if(!closed) {
            closed = true;
            if(posixFd >= 0) {
                MacSystemBridge.closePosixFd(posixFd);
                posixFd = -1;
            }
            if(lazyRaf != null) {
                lazyRaf.close();
                lazyRaf = null;
            }
        }
    }
}
