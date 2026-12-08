package mapk.apk;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class ResourceTable {
    private static final int RES_STRING_POOL_TYPE = 0x0001;
    private static final int RES_TABLE_TYPE = 0x0002;
    private static final int RES_TABLE_PACKAGE_TYPE = 0x0200;
    private static final int RES_TABLE_TYPE_TYPE = 0x0201;

    private static final int FLAG_COMPLEX = 0x0001;
    private static final int FLAG_SPARSE = 0x01;
    private static final int FLAG_OFFSET16 = 0x02;
    private static final int ENTRY_FLAG_COMPACT = 0x0008;

    public static final class ResConfig {
        public final int sdkVersion;
        public final int orientation;
        public final int density;
        public final int screenSize;
        public final int layoutDir;
        public final int uiModeType;
        public final int nightQual;
        public final int smallestWidthDp;
        public final int screenWidthDp;
        public final int screenHeightDp;
        public final boolean hasLocale;
        public final int otherNonZero;

        ResConfig(int sdkVersion, int orientation, int density, int screenSize, int layoutDir,
                int uiModeType, int nightQual, int smallestWidthDp, int screenWidthDp,
                int screenHeightDp, boolean hasLocale, int otherNonZero) {
            this.sdkVersion = sdkVersion;
            this.orientation = orientation;
            this.density = density;
            this.screenSize = screenSize;
            this.layoutDir = layoutDir;
            this.uiModeType = uiModeType;
            this.nightQual = nightQual;
            this.smallestWidthDp = smallestWidthDp;
            this.screenWidthDp = screenWidthDp;
            this.screenHeightDp = screenHeightDp;
            this.hasLocale = hasLocale;
            this.otherNonZero = otherNonZero;
        }
    }

    public static final class ResEntry {
        public final int resId;
        public final String typeName;
        public final String entryName;
        public final int valueType;
        public final int valueData;
        public final String stringValue;
        public final int density;
        public final boolean isNight;
        public final boolean isNotNight;
        final ResConfig config;

        ResEntry(int resId, String typeName, String entryName, int valueType, int valueData,
                String stringValue, ResConfig config) {
            this.resId = resId;
            this.typeName = typeName;
            this.entryName = entryName;
            this.valueType = valueType;
            this.valueData = valueData;
            this.stringValue = stringValue;
            this.density = config.density;
            this.isNight = config.nightQual == 0x20;
            this.isNotNight = config.nightQual == 0x10;
            this.config = config;
        }
    }

    public static final class StyleValue {
        public final int valueType;
        public final int valueData;
        public final String stringValue;

        StyleValue(int valueType, int valueData, String stringValue) {
            this.valueType = valueType;
            this.valueData = valueData;
            this.stringValue = stringValue;
        }
    }

    public static final class StyleBag {
        public final int resId;
        public final String typeName;
        public final String entryName;
        public final int parentId;
        public final Map<Integer, StyleValue> items;
        final ResConfig config;

        StyleBag(int resId, String typeName, String entryName, int parentId,
                Map<Integer, StyleValue> items, ResConfig config) {
            this.resId = resId;
            this.typeName = typeName;
            this.entryName = entryName;
            this.parentId = parentId;
            this.items = items;
            this.config = config;
        }
    }

    private final Map<Integer, List<ResEntry>> allEntries = new HashMap<>();
    private final Map<Integer, List<StyleBag>> allStyles = new HashMap<>();
    private final Map<Integer, ResEntry> resolvedEntries = new ConcurrentHashMap<>();
    private final Map<Integer, StyleBag> resolvedStyles = new ConcurrentHashMap<>();
    private final Map<String, Integer> nameToId = new HashMap<>();
    private final Map<Integer, String> idToName = new HashMap<>();
    private StringPool globalStrings;
    private volatile boolean nightMode;
    private volatile int screenWidthDp;
    private volatile int screenHeightDp;
    private volatile int smallestScreenWidthDp;
    private volatile int orientation;
    private volatile int screenSize;
    private volatile boolean isTv;
    private volatile int targetDensityDpi;

    public void setNightMode(boolean nightMode) {
        if(this.nightMode != nightMode) {
            this.nightMode = nightMode;
            resolvedEntries.clear();
            resolvedStyles.clear();
        }
    }

    public boolean isNightMode() {
        return nightMode;
    }

    public void setDisplayConfig(int widthDp, int heightDp, boolean isTv) {
        int w = Math.max(0, widthDp);
        int h = Math.max(0, heightDp);
        int sw = (w > 0 && h > 0) ? Math.min(w, h) : 0;
        int orient = (w > 0 && h > 0) ? (w > h ? 2 : 1) : 0;
        int scrSize = sw > 0 ? (sw >= 720 ? 4 : (sw >= 600 ? 3 : 2)) : 0;
        if(this.screenWidthDp == w && this.screenHeightDp == h
                && this.smallestScreenWidthDp == sw && this.orientation == orient
                && this.screenSize == scrSize && this.isTv == isTv) {
            return;
        }
        this.screenWidthDp = w;
        this.screenHeightDp = h;
        this.smallestScreenWidthDp = sw;
        this.orientation = orient;
        this.screenSize = scrSize;
        this.isTv = isTv;
        resolvedEntries.clear();
        resolvedStyles.clear();
    }

    public void setTargetDensityDpi(int dpi) {
        int clamped = Math.max(0, dpi);
        if(this.targetDensityDpi == clamped) {
            return;
        }
        this.targetDensityDpi = clamped;
        resolvedEntries.clear();
    }

    public static ResourceTable empty() {
        return new ResourceTable();
    }

    public static ResourceTable parse(byte[] data) {
        ResourceTable table = new ResourceTable();
        if(data == null || data.length < 12) {
            return table;
        }
        ByteBuffer buf = StringPool.wrapLittleEndian(data);
        int rootType = buf.getShort(0) & 0xFFFF;
        if(rootType != RES_TABLE_TYPE) {
            return table;
        }

        int rootHeaderSize = buf.getShort(2) & 0xFFFF;
        int rootSize = Math.min(buf.getInt(4), data.length);
        int pos = rootHeaderSize;

        while(pos + 8 <= rootSize) {
            int chunkType = buf.getShort(pos) & 0xFFFF;
            int chunkSize = buf.getInt(pos + 4);
            if(chunkSize < 8 || pos + chunkSize > rootSize) {
                break;
            }

            if(chunkType == RES_STRING_POOL_TYPE && table.globalStrings == null) {
                table.globalStrings = StringPool.parse(buf, pos);
            } else if(chunkType == RES_TABLE_PACKAGE_TYPE) {
                table.parsePackage(buf, pos, pos + chunkSize);
            }
            pos += chunkSize;
        }
        return table;
    }

    private void parsePackage(ByteBuffer buf, int pkgStart, int pkgEnd) {
        int pkgHeaderSize = buf.getShort(pkgStart + 2) & 0xFFFF;
        int pkgId = buf.getInt(pkgStart + 8);
        int typeStringsOffset = buf.getInt(pkgStart + 268);
        int keyStringsOffset = buf.getInt(pkgStart + 276);

        StringPool typeStrings = typeStringsOffset > 0 && pkgStart + typeStringsOffset < pkgEnd
            ? StringPool.parse(buf, pkgStart + typeStringsOffset)
            : null;
        StringPool keyStrings = keyStringsOffset > 0 && pkgStart + keyStringsOffset < pkgEnd
            ? StringPool.parse(buf, pkgStart + keyStringsOffset)
            : null;

        int pos = pkgStart + pkgHeaderSize;
        while(pos + 8 <= pkgEnd) {
            int chunkType = buf.getShort(pos) & 0xFFFF;
            int chunkHeaderSize = buf.getShort(pos + 2) & 0xFFFF;
            int chunkSize = buf.getInt(pos + 4);
            if(chunkSize < 8 || pos + chunkSize > pkgEnd) {
                break;
            }
            if(chunkType == RES_TABLE_TYPE_TYPE) {
                parseTypeChunk(buf, pos, chunkHeaderSize, pos + chunkSize, pkgId, typeStrings, keyStrings);
            }
            pos += chunkSize;
        }
    }

    private void parseTypeChunk(ByteBuffer buf, int typeStart, int headerSize, int typeEnd,
            int pkgId, StringPool typeStrings, StringPool keyStrings) {
        int typeId = buf.get(typeStart + 8) & 0xFF;
        int flags = buf.get(typeStart + 9) & 0xFF;
        int entryCount = buf.getInt(typeStart + 12);
        int entriesStart = buf.getInt(typeStart + 16);
        ResConfig resConfig = parseResConfig(buf, typeStart, headerSize);

        String typeName = typeStrings != null ? typeStrings.get(typeId - 1) : null;
        if(typeName == null) {
            typeName = "type" + typeId;
        }

        boolean sparse = (flags & FLAG_SPARSE) != 0;
        boolean offset16 = (flags & FLAG_OFFSET16) != 0;
        int offsetsBase = typeStart + headerSize;
        int entriesBase = typeStart + entriesStart;

        for(int i = 0; i < entryCount; i++) {
            int entryIdx;
            int entryOffset;
            if(sparse) {
                int slot = offsetsBase + i * 4;
                if(slot + 4 > typeEnd) {
                    break;
                }
                entryIdx = buf.getShort(slot) & 0xFFFF;
                entryOffset = (buf.getShort(slot + 2) & 0xFFFF) * 4;
            } else if(offset16) {
                int slot = offsetsBase + i * 2;
                if(slot + 2 > typeEnd) {
                    break;
                }
                int rawOff = buf.getShort(slot) & 0xFFFF;
                if(rawOff == 0xFFFF) {
                    continue;
                }
                entryIdx = i;
                entryOffset = rawOff * 4;
            } else {
                int slot = offsetsBase + i * 4;
                if(slot + 4 > typeEnd) {
                    break;
                }
                entryIdx = i;
                entryOffset = buf.getInt(slot);
                if(entryOffset == -1) {
                    continue;
                }
            }

            int entryPos = entriesBase + entryOffset;
            if(entryPos < entriesBase || entryPos + 8 > typeEnd) {
                continue;
            }
            int entryFlags = buf.getShort(entryPos + 2) & 0xFFFF;
            if((entryFlags & ENTRY_FLAG_COMPACT) != 0) {
                int keyIdx = buf.getShort(entryPos) & 0xFFFF;
                int valType = (entryFlags >> 8) & 0xFF;
                int valData = buf.getInt(entryPos + 4);
                String entryName = keyStrings != null ? keyStrings.get(keyIdx) : null;
                int resId = (pkgId << 24) | (typeId << 16) | entryIdx;
                if(entryName != null) {
                    String qualified = typeName + "/" + entryName;
                    nameToId.putIfAbsent(qualified, resId);
                    idToName.putIfAbsent(resId, qualified);
                }
                String strVal = (valType == BinaryXmlParser.TYPE_STRING && globalStrings != null)
                    ? globalStrings.get(valData)
                    : null;
                ResEntry candidate = new ResEntry(resId, typeName, entryName, valType, valData,
                    strVal, resConfig);
                allEntries.computeIfAbsent(resId, k -> new ArrayList<>()).add(candidate);
                continue;
            }

            int keyIdx = buf.getInt(entryPos + 4);
            String entryName = keyStrings != null ? keyStrings.get(keyIdx) : null;
            int resId = (pkgId << 24) | (typeId << 16) | entryIdx;

            if(entryName != null) {
                String qualified = typeName + "/" + entryName;
                nameToId.putIfAbsent(qualified, resId);
                idToName.putIfAbsent(resId, qualified);
            }

            if((entryFlags & FLAG_COMPLEX) != 0) {
                if(entryPos + 16 > typeEnd) {
                    continue;
                }
                int parentId = buf.getInt(entryPos + 8);
                int count = buf.getInt(entryPos + 12);
                Map<Integer, StyleValue> bagItems = new LinkedHashMap<>();
                for(int m = 0; m < count; m++) {
                    int itemPos = entryPos + 16 + m * 12;
                    if(itemPos + 12 > typeEnd) {
                        break;
                    }
                    int attrId = buf.getInt(itemPos);
                    int mValType = buf.get(itemPos + 7) & 0xFF;
                    int mValData = buf.getInt(itemPos + 8);
                    String mStrVal = (mValType == BinaryXmlParser.TYPE_STRING && globalStrings != null)
                        ? globalStrings.get(mValData)
                        : null;
                    int mapKey = "array".equals(typeName) ? m : attrId;
                    bagItems.put(mapKey, new StyleValue(mValType, mValData, mStrVal));
                }
                StyleBag candidateBag = new StyleBag(resId, typeName, entryName, parentId, bagItems,
                    resConfig);
                allStyles.computeIfAbsent(resId, k -> new ArrayList<>()).add(candidateBag);
                continue;
            }
            if(entryPos + 16 > typeEnd) {
                continue;
            }
            int valType = buf.get(entryPos + 11) & 0xFF;
            int valData = buf.getInt(entryPos + 12);
            String strVal = (valType == BinaryXmlParser.TYPE_STRING && globalStrings != null)
                ? globalStrings.get(valData)
                : null;

            ResEntry candidate = new ResEntry(resId, typeName, entryName, valType, valData,
                strVal, resConfig);
            allEntries.computeIfAbsent(resId, k -> new ArrayList<>()).add(candidate);
        }
    }

    private static ResConfig parseResConfig(ByteBuffer buf, int typeStart, int headerSize) {
        if(headerSize < 24) {
            return new ResConfig(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false, 0);
        }
        int configSize = buf.getInt(typeStart + 20);
        int absLimit = typeStart + Math.min(headerSize, 20 + configSize);
        int cfg = typeStart + 20;
        int orientation = (absLimit >= cfg + 13) ? (buf.get(cfg + 12) & 0xFF) : 0;
        int density = (absLimit >= cfg + 16) ? (buf.getShort(cfg + 14) & 0xFFFF) : 0;
        int sdkVersion = (absLimit >= cfg + 26) ? (buf.getShort(cfg + 24) & 0xFFFF) : 0;
        int sl = (absLimit >= cfg + 29) ? (buf.get(cfg + 28) & 0xFF) : 0;
        int screenSize = sl & 0x0F;
        int screenLong = sl & 0x30;
        int layoutDir = sl & 0xC0;
        int ui = (absLimit >= cfg + 30) ? (buf.get(cfg + 29) & 0xFF) : 0;
        int uiModeType = ui & 0x0F;
        int nightQual = ui & 0x30;
        int smallestWidthDp = (absLimit >= cfg + 32) ? (buf.getShort(cfg + 30) & 0xFFFF) : 0;
        int screenWidthDp = (absLimit >= cfg + 34) ? (buf.getShort(cfg + 32) & 0xFFFF) : 0;
        int screenHeightDp = (absLimit >= cfg + 36) ? (buf.getShort(cfg + 34) & 0xFFFF) : 0;

        boolean hasLocale = false;
        for(int off = 8; off < 12 && cfg + off < absLimit; off++) {
            if(buf.get(cfg + off) != 0) {
                hasLocale = true;
                break;
            }
        }
        if(!hasLocale) {
            for(int off = 36; off < 48 && cfg + off < absLimit; off++) {
                if(buf.get(cfg + off) != 0) {
                    hasLocale = true;
                    break;
                }
            }
        }

        int otherNonZero = screenLong != 0 ? 1 : 0;
        for(int off = 4; cfg + off < absLimit; off++) {
            if((off >= 8 && off < 16) || (off >= 24 && off < 26) || (off >= 28 && off < 48)) {
                continue;
            }
            if(buf.get(cfg + off) != 0) {
                otherNonZero++;
            }
        }
        return new ResConfig(sdkVersion, orientation, density, screenSize, layoutDir,
            uiModeType, nightQual, smallestWidthDp, screenWidthDp, screenHeightDp,
            hasLocale, otherNonZero);
    }

    private static boolean isConfigEligible(ResConfig c, int activeSdk, int activeW, int activeH,
            int activeSw, int activeOrient, int activeScrSize, boolean activeTv) {
        if(c.sdkVersion > activeSdk) {
            return false;
        }
        if(c.layoutDir == 0x80) {
            return false;
        }
        int wantUiType = activeTv ? 4 : 1;
        if(c.uiModeType != 0 && c.uiModeType != wantUiType) {
            return false;
        }
        if(c.orientation != 0 && (activeOrient == 0 || c.orientation != activeOrient)) {
            return false;
        }
        if(c.screenSize != 0 && (activeScrSize == 0 || c.screenSize > activeScrSize)) {
            return false;
        }
        if(c.smallestWidthDp > 0 && (activeSw == 0 || c.smallestWidthDp > activeSw)) {
            return false;
        }
        if(c.screenWidthDp > 0 && (activeW == 0 || c.screenWidthDp > activeW)) {
            return false;
        }
        if(c.screenHeightDp > 0 && (activeH == 0 || c.screenHeightDp > activeH)) {
            return false;
        }
        return true;
    }

    private static int compareConfig(ResConfig a, ResConfig b, int activeSdk, boolean wantNight,
            int activeW, int activeH, int activeSw, int activeOrient, int activeScrSize,
            boolean activeTv, boolean isDrawable) {
        boolean eligA = isConfigEligible(a, activeSdk, activeW, activeH, activeSw, activeOrient, activeScrSize, activeTv);
        boolean eligB = isConfigEligible(b, activeSdk, activeW, activeH, activeSw, activeOrient, activeScrSize, activeTv);
        if(eligA != eligB) {
            return eligA ? -1 : 1;
        }
        if(!eligA) {
            return Integer.compare(a.sdkVersion, b.sdkVersion);
        }
        if(a.hasLocale != b.hasLocale) {
            return !a.hasLocale ? -1 : 1;
        }
        if(a.otherNonZero != b.otherNonZero) {
            return Integer.compare(a.otherNonZero, b.otherNonZero);
        }
        if(a.smallestWidthDp != b.smallestWidthDp) {
            return Integer.compare(b.smallestWidthDp, a.smallestWidthDp);
        }
        if(a.screenWidthDp != b.screenWidthDp) {
            return Integer.compare(b.screenWidthDp, a.screenWidthDp);
        }
        if(a.screenHeightDp != b.screenHeightDp) {
            return Integer.compare(b.screenHeightDp, a.screenHeightDp);
        }
        if(a.screenSize != b.screenSize) {
            return Integer.compare(b.screenSize, a.screenSize);
        }
        if(a.orientation != b.orientation) {
            return Integer.compare(b.orientation, a.orientation);
        }
        if(a.uiModeType != b.uiModeType) {
            return Integer.compare(b.uiModeType, a.uiModeType);
        }
        int nr = Integer.compare(nightQualRank(a.nightQual, wantNight), nightQualRank(b.nightQual, wantNight));
        if(nr != 0) {
            return nr;
        }
        if(isDrawable && a.density != b.density) {
            return Integer.compare(densityRank(b.density), densityRank(a.density));
        }
        if(a.sdkVersion != b.sdkVersion) {
            return Integer.compare(b.sdkVersion, a.sdkVersion);
        }
        if(!isDrawable && (a.density == 0) != (b.density == 0)) {
            return a.density == 0 ? -1 : 1;
        }
        return 0;
    }

    private static int nightQualRank(int nightQual, boolean wantNight) {
        if(wantNight) {
            if(nightQual == 0x20) {
                return 0;
            }
            return nightQual == 0x10 ? 2 : 1;
        }
        if(nightQual == 0x10) {
            return 0;
        }
        return nightQual == 0x20 ? 2 : 1;
    }

    private ResEntry selectBestEntry(List<ResEntry> list, int activeSdk, boolean wantNight,
            int w, int h, int sw, int orient, int scrSize, boolean tv) {
        if(list == null || list.isEmpty()) {
            return null;
        }
        ResEntry best = list.get(0);
        boolean isDrawable = "drawable".equals(best.typeName) || "mipmap".equals(best.typeName);
        for(int i = 1; i < list.size(); i++) {
            ResEntry cand = list.get(i);
            if(compareConfig(cand.config, best.config, activeSdk, wantNight,
                    w, h, sw, orient, scrSize, tv, isDrawable) < 0) {
                best = cand;
            }
        }
        return best;
    }

    public boolean hasLayoutChange(int oldW, int oldH, int newW, int newH, boolean tv) {
        int activeSdk = Integer.getInteger("mapk.sdk", 37);
        boolean wantNight = nightMode;
        int oldSw = (oldW > 0 && oldH > 0) ? Math.min(oldW, oldH) : 0;
        int oldOrient = (oldW > 0 && oldH > 0) ? (oldW > oldH ? 2 : 1) : 0;
        int oldScrSize = oldSw > 0 ? (oldSw >= 720 ? 4 : (oldSw >= 600 ? 3 : 2)) : 0;
        int newSw = (newW > 0 && newH > 0) ? Math.min(newW, newH) : 0;
        int newOrient = (newW > 0 && newH > 0) ? (newW > newH ? 2 : 1) : 0;
        int newScrSize = newSw > 0 ? (newSw >= 720 ? 4 : (newSw >= 600 ? 3 : 2)) : 0;
        for(List<ResEntry> list : allEntries.values()) {
            if(list.size() < 2 || !"layout".equals(list.get(0).typeName)) {
                continue;
            }
            ResEntry oldBest = selectBestEntry(list, activeSdk, wantNight,
                oldW, oldH, oldSw, oldOrient, oldScrSize, tv);
            ResEntry newBest = selectBestEntry(list, activeSdk, wantNight,
                newW, newH, newSw, newOrient, newScrSize, tv);
            String oldVal = oldBest != null ? oldBest.stringValue : null;
            String newVal = newBest != null ? newBest.stringValue : null;
            if(!Objects.equals(oldVal, newVal)) {
                return true;
            }
        }
        return false;
    }

    public ResEntry getEntry(int resId) {
        ResEntry entry = getRawEntry(resId);
        int depth = 0;
        while(entry != null && entry.valueType == BinaryXmlParser.TYPE_REFERENCE && depth < 10) {
            if(entry.valueData == 0 || entry.valueData == resId) {
                break;
            }
            ResEntry next = getRawEntry(entry.valueData);
            if(next == null) {
                break;
            }
            entry = next;
            depth++;
        }
        if(entry != null && ("drawable".equals(entry.typeName) || "mipmap".equals(entry.typeName))
                && isRasterPath(entry.stringValue)) {
            List<ResEntry> sorted = getResourceEntriesSorted(resId);
            int rasterCount = 0;
            ResEntry bestRaster = null;
            for(ResEntry candidate : sorted) {
                if(nightRank(candidate, nightMode) < 2 && isRasterPath(candidate.stringValue)) {
                    rasterCount++;
                    if(bestRaster == null) {
                        bestRaster = candidate;
                    }
                }
            }
            if(rasterCount > 1 && bestRaster != null) {
                if(targetDensityDpi > 0) {
                    ResEntry matched = selectBestDensityRaster(sorted, targetDensityDpi);
                    if(matched != null) {
                        return matched;
                    }
                }
                return bestRaster;
            }
        }
        return entry;
    }

    private ResEntry selectBestDensityRaster(List<ResEntry> sorted, int targetDpi) {
        ResEntry bestExact = null;
        ResEntry bestHigher = null;
        int bestHigherDpi = Integer.MAX_VALUE;
        ResEntry bestLower = null;
        int bestLowerDpi = -1;
        ResEntry nodpiFallback = null;
        for(ResEntry candidate : sorted) {
            if(nightRank(candidate, nightMode) >= 2 || !isRasterPath(candidate.stringValue)) {
                continue;
            }
            if(candidate.density == 65534) {
                if(nodpiFallback == null) {
                    nodpiFallback = candidate;
                }
                continue;
            }
            int candDpi = candidate.density == 0 ? 160 : (candidate.density == 65535 ? targetDpi : candidate.density);
            if(candDpi == targetDpi) {
                if(bestExact == null) {
                    bestExact = candidate;
                }
            } else if(candDpi > targetDpi) {
                if(candDpi < bestHigherDpi) {
                    bestHigherDpi = candDpi;
                    bestHigher = candidate;
                }
            } else if(candDpi > bestLowerDpi) {
                bestLowerDpi = candDpi;
                bestLower = candidate;
            }
        }
        if(bestExact != null) {
            return bestExact;
        }
        if(bestHigher != null) {
            return bestHigher;
        }
        if(bestLower != null) {
            return bestLower;
        }
        return nodpiFallback;
    }

    public List<ResEntry> getEntries(int resId) {
        int curId = resId;
        Set<Integer> visited = new HashSet<>();
        int depth = 0;
        while(depth < 10 && visited.add(curId)) {
            ResEntry best = getRawEntry(curId);
            if(best != null && best.valueType == BinaryXmlParser.TYPE_REFERENCE
                    && best.valueData != 0 && best.valueData != curId && allEntries.containsKey(best.valueData)) {
                curId = best.valueData;
                depth++;
                continue;
            }
            break;
        }
        List<ResEntry> list = allEntries.get(curId);
        return list != null ? Collections.unmodifiableList(list) : Collections.emptyList();
    }

    public static int densityRank(int density) {
        if(density == 65534) {
            return 400;
        }
        if(density == 65535) {
            return 50;
        }
        if(density == 0) {
            return 100;
        }
        return density;
    }

    public List<ResEntry> getResourceEntriesSorted(int resId) {
        List<ResEntry> raw = getEntries(resId);
        if(raw.isEmpty()) {
            return Collections.emptyList();
        }
        Map<String, ResEntry> byPath = new LinkedHashMap<>();
        for(ResEntry entry : raw) {
            if(entry.stringValue == null || !entry.stringValue.startsWith("res/")) {
                continue;
            }
            ResEntry prev = byPath.get(entry.stringValue);
            if(prev == null || compareResourceEntry(entry, prev) < 0) {
                byPath.put(entry.stringValue, entry);
            }
        }
        List<ResEntry> result = new ArrayList<>(byPath.values());
        result.sort(this::compareResourceEntry);
        return result;
    }

    private static int nightRank(ResEntry entry, boolean wantNight) {
        if(wantNight) {
            if(entry.isNight) {
                return 0;
            }
            return entry.isNotNight ? 2 : 1;
        }
        if(entry.isNotNight) {
            return 0;
        }
        return entry.isNight ? 2 : 1;
    }

    private int compareResourceEntry(ResEntry a, ResEntry b) {
        int activeSdk = Integer.getInteger("mapk.sdk", 37);
        boolean eligA = isConfigEligible(a.config, activeSdk, screenWidthDp, screenHeightDp,
            smallestScreenWidthDp, orientation, screenSize, isTv);
        boolean eligB = isConfigEligible(b.config, activeSdk, screenWidthDp, screenHeightDp,
            smallestScreenWidthDp, orientation, screenSize, isTv);
        if(eligA != eligB) {
            return eligA ? -1 : 1;
        }
        int nr = Integer.compare(nightRank(a, nightMode), nightRank(b, nightMode));
        if(nr != 0) {
            return nr;
        }
        int dr = Integer.compare(densityRank(b.density), densityRank(a.density));
        if(dr != 0) {
            return dr;
        }
        return compareConfig(a.config, b.config, activeSdk, nightMode,
            screenWidthDp, screenHeightDp, smallestScreenWidthDp, orientation, screenSize, isTv, true);
    }

    private static boolean isRasterPath(String path) {
        if(path == null) {
            return false;
        }
        String lower = path.toLowerCase();
        return lower.endsWith(".png") || lower.endsWith(".jpg")
            || lower.endsWith(".jpeg") || lower.endsWith(".webp");
    }

    public String getString(int resId) {
        ResEntry entry = getEntry(resId);
        if(entry == null) {
            return null;
        }
        if(entry.stringValue != null) {
            return entry.stringValue;
        }
        if(entry.valueType == BinaryXmlParser.TYPE_INT_DEC) {
            return Integer.toString(entry.valueData);
        }
        if(entry.valueType == BinaryXmlParser.TYPE_INT_BOOLEAN) {
            return entry.valueData != 0 ? "true" : "false";
        }
        return null;
    }

    public String getResourcePath(int resId) {
        ResEntry entry = getEntry(resId);
        if(entry == null || entry.stringValue == null) {
            return null;
        }
        if(entry.stringValue.startsWith("res/")) {
            return entry.stringValue;
        }
        return null;
    }

    public Integer getColor(int resId) {
        ResEntry entry = getEntry(resId);
        if(entry == null) {
            return null;
        }
        if(entry.valueType >= BinaryXmlParser.TYPE_FIRST_COLOR_INT
                && entry.valueType <= BinaryXmlParser.TYPE_LAST_COLOR_INT) {
            return entry.valueData;
        }
        return null;
    }

    public Integer getDimensionPx(int resId, float density) {
        ResEntry entry = getEntry(resId);
        if(entry == null || entry.valueType != BinaryXmlParser.TYPE_DIMENSION) {
            return null;
        }
        return decodeDimensionPx(entry.valueData, density);
    }

    public static int decodeDimensionPx(int data, float density) {
        int unit = data & 0x0F;
        float mantissa = (data >> 8);
        int radix = (data >> 4) & 0x03;
        float[] radixMult = {1.0f, 1.0f / (1 << 7), 1.0f / (1 << 15), 1.0f / (1 << 23)};
        float val = mantissa * radixMult[radix];
        switch(unit) {
            case 0:
                //px
                return Math.round(val);
            case 1:
            case 2:
                //dp or sp
                return Math.round(val * density);
            default:
                return Math.round(val * density);
        }
    }

    public StyleBag getStyle(int resId) {
        StyleBag cached = resolvedStyles.get(resId);
        if(cached != null) {
            return cached;
        }
        List<StyleBag> list = allStyles.get(resId);
        if(list == null || list.isEmpty()) {
            return null;
        }
        int activeSdk = Integer.getInteger("mapk.sdk", 37);
        StyleBag best = list.get(0);
        for(int i = 1; i < list.size(); i++) {
            StyleBag cand = list.get(i);
            if(compareConfig(cand.config, best.config, activeSdk, nightMode,
                    screenWidthDp, screenHeightDp, smallestScreenWidthDp, orientation, screenSize, isTv, false) < 0) {
                best = cand;
            }
        }
        resolvedStyles.put(resId, best);
        return best;
    }

    public StyleValue resolveStyleAttr(int styleId, int attrId) {
        int curId = styleId;
        int depth = 0;
        while(curId != 0 && depth < 6) {
            StyleBag bag = getStyle(curId);
            if(bag == null) {
                break;
            }
            StyleValue val = bag.items.get(attrId);
            if(val != null) {
                return val;
            }
            if(bag.parentId == curId) {
                break;
            }
            curId = bag.parentId;
            depth++;
        }
        return null;
    }

    public Integer resolveStyleColor(int styleId, int attrId) {
        StyleValue val = resolveStyleAttr(styleId, attrId);
        if(val == null) {
            return null;
        }
        if(val.valueType >= BinaryXmlParser.TYPE_FIRST_COLOR_INT
                && val.valueType <= BinaryXmlParser.TYPE_LAST_COLOR_INT) {
            return val.valueData;
        }
        if(val.valueType == BinaryXmlParser.TYPE_REFERENCE) {
            return getColor(val.valueData);
        }
        return null;
    }

    public Integer resolveStyleDimensionPx(int styleId, int attrId, float density) {
        StyleValue val = resolveStyleAttr(styleId, attrId);
        if(val == null) {
            return null;
        }
        if(val.valueType == BinaryXmlParser.TYPE_DIMENSION) {
            return decodeDimensionPx(val.valueData, density);
        }
        if(val.valueType == BinaryXmlParser.TYPE_REFERENCE) {
            return getDimensionPx(val.valueData, density);
        }
        return null;
    }

    public int getIdentifier(String name, String defType) {
        if(name == null) {
            return 0;
        }
        String key = name.contains("/") ? name : (defType + "/" + name);
        Integer id = nameToId.get(key);
        return id != null ? id : 0;
    }

    public String getResourceName(int resId) {
        return idToName.get(resId);
    }

    public ResEntry getRawEntry(int resId) {
        ResEntry cached = resolvedEntries.get(resId);
        if(cached != null) {
            return cached;
        }
        List<ResEntry> list = allEntries.get(resId);
        if(list == null || list.isEmpty()) {
            return null;
        }
        int activeSdk = Integer.getInteger("mapk.sdk", 37);
        ResEntry best = selectBestEntry(list, activeSdk, nightMode,
            screenWidthDp, screenHeightDp, smallestScreenWidthDp, orientation, screenSize, isTv);
        if(best != null) {
            resolvedEntries.put(resId, best);
        }
        return best;
    }

    public Map<Integer, StyleBag> getAllBags() {
        Map<Integer, StyleBag> out = new LinkedHashMap<>();
        for(Integer id : allStyles.keySet()) {
            StyleBag bag = getStyle(id);
            if(bag != null) {
                out.put(id, bag);
            }
        }
        return Collections.unmodifiableMap(out);
    }

    public int size() {
        return allEntries.size();
    }
}
