package android.os;

import java.io.File;

public class StatFs {
    private static final long BLOCK_SIZE = 4096L;
    private long totalBytes;
    private long freeBytes;
    private long availableBytes;

    public StatFs(String path) {
        restat(path);
    }

    public void restat(String path) {
        File target = (path != null && !path.isEmpty()) ? new File(path) : new File("/");
        while(target != null && !target.exists()) {
            target = target.getParentFile();
        }
        if(target == null) {
            target = new File("/");
        }
        totalBytes = Math.max(BLOCK_SIZE, target.getTotalSpace());
        freeBytes = Math.max(0L, target.getFreeSpace());
        availableBytes = Math.max(0L, target.getUsableSpace());
    }

    @Deprecated
    public int getBlockSize() {
        return (int) BLOCK_SIZE;
    }

    public long getBlockSizeLong() {
        return BLOCK_SIZE;
    }

    @Deprecated
    public int getBlockCount() {
        return (int) Math.min(Integer.MAX_VALUE, getBlockCountLong());
    }

    public long getBlockCountLong() {
        return totalBytes / BLOCK_SIZE;
    }

    @Deprecated
    public int getFreeBlocks() {
        return (int) Math.min(Integer.MAX_VALUE, getFreeBlocksLong());
    }

    public long getFreeBlocksLong() {
        return freeBytes / BLOCK_SIZE;
    }

    public long getFreeBytes() {
        return freeBytes;
    }

    @Deprecated
    public int getAvailableBlocks() {
        return (int) Math.min(Integer.MAX_VALUE, getAvailableBlocksLong());
    }

    public long getAvailableBlocksLong() {
        return availableBytes / BLOCK_SIZE;
    }

    public long getAvailableBytes() {
        return availableBytes;
    }

    public long getTotalBytes() {
        return totalBytes;
    }
}
