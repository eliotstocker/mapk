package mapk.layoutlib;

import com.android.resources.ResourceType;
import mapk.apk.BinaryXmlParser;
import mapk.apk.ResourceTable;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class ResourceValueFormatter {
    private static final float[] RADIX_MULTS = {
        1.0f,
        1.0f / (1 << 7),
        1.0f / (1 << 15),
        1.0f / (1 << 23)
    };
    private static final String[] DIM_UNITS = {"px", "dp", "sp", "pt", "in", "mm"};

    private ResourceValueFormatter() {
    }

    public static String formatValue(int valueType, int valueData, String stringValue,
            ResourceTable frameworkTable, ResourceTable appTable, boolean isFrameworkContext) {
        switch(valueType) {
            case BinaryXmlParser.TYPE_STRING:
                return stringValue != null ? stringValue : "";
            case BinaryXmlParser.TYPE_NULL:
                return valueData == 1 ? "@empty" : "@null";
            case BinaryXmlParser.TYPE_REFERENCE:
                if(valueData == 0) {
                    return "@null";
                }
                return formatResourceRef(valueData, "@", frameworkTable, appTable);
            case BinaryXmlParser.TYPE_ATTRIBUTE:
                if(valueData == 0) {
                    return "@null";
                }
                return formatResourceRef(valueData, "?", frameworkTable, appTable);
            case BinaryXmlParser.TYPE_FLOAT:
                return formatFloat(Float.intBitsToFloat(valueData));
            case BinaryXmlParser.TYPE_DIMENSION: {
                float val = decodeComplexFloat(valueData);
                int unit = valueData & 0x0F;
                String suffix = unit >= 0 && unit < DIM_UNITS.length ? DIM_UNITS[unit] : "dp";
                return formatFloat(val) + suffix;
            }
            case BinaryXmlParser.TYPE_FRACTION: {
                float val = decodeComplexFloat(valueData) * 100.0f;
                int unit = valueData & 0x0F;
                return formatFloat(val) + (unit == 1 ? "%p" : "%");
            }
            case BinaryXmlParser.TYPE_INT_BOOLEAN:
                return valueData != 0 ? "true" : "false";
            case BinaryXmlParser.TYPE_INT_DEC:
                return Integer.toString(valueData);
            case BinaryXmlParser.TYPE_INT_HEX:
                return valueData < 0 ? Integer.toString(valueData) : ("0x" + Integer.toHexString(valueData));
            default:
                if(valueType >= BinaryXmlParser.TYPE_FIRST_COLOR_INT
                        && valueType <= BinaryXmlParser.TYPE_LAST_COLOR_INT) {
                    return String.format(Locale.ROOT, "#%08x", valueData);
                }
                return stringValue != null ? stringValue : Integer.toString(valueData);
        }
    }

    public static String formatResourceRef(int resId, String prefix,
            ResourceTable frameworkTable, ResourceTable appTable) {
        if((resId >>> 24) == 0x01) {
            String name = frameworkTable != null ? frameworkTable.getResourceName(resId) : null;
            if(name != null) {
                return prefix + "android:" + name;
            }
            return "@null";
        }
        String name = appTable != null ? appTable.getResourceName(resId) : null;
        if(name != null) {
            return prefix + name;
        }
        return "@null";
    }

    public static String formatFilePath(String path, boolean isFramework) {
        if(path != null && path.startsWith("res/")) {
            return isFramework ? ("framework:" + path) : path;
        }
        return path;
    }

    public static Map<String, Map<String, Integer>> buildEnumValueMap(ResourceTable frameworkTable) {
        Map<String, Map<String, Integer>> map = new HashMap<>();
        if(frameworkTable == null) {
            return map;
        }
        for(ResourceTable.StyleBag bag : frameworkTable.getAllBags().values()) {
            if(!"attr".equals(bag.typeName) || bag.entryName == null) {
                continue;
            }
            for(Map.Entry<Integer, ResourceTable.StyleValue> item : bag.items.entrySet()) {
                int keyId = item.getKey();
                if((keyId & 0xFFFFFF00) == 0x01000000) {
                    continue;
                }
                String fullName = frameworkTable.getResourceName(keyId);
                if(fullName == null) {
                    continue;
                }
                int slash = fullName.indexOf('/');
                String enumName = slash >= 0 ? fullName.substring(slash + 1) : fullName;
                map.computeIfAbsent(bag.entryName, k -> new HashMap<>())
                    .put(enumName, item.getValue().valueData);
            }
        }
        return map;
    }

    public static ResourceType toResourceType(String typeName) {
        if(typeName == null || typeName.length() < 1) {
            return null;
        }
        ResourceType type = ResourceType.fromClassName(typeName);
        if(type != null) {
            return type;
        }
        return ResourceType.fromFolderName(typeName);
    }

    private static float decodeComplexFloat(int data) {
        float mantissa = (float) (data >> 8);
        int radix = (data >> 4) & 0x03;
        return mantissa * RADIX_MULTS[radix];
    }

    private static String formatFloat(float val) {
        if(Math.abs(val - Math.round(val)) < 1e-4f && Math.abs(val) < 1e7f) {
            return Integer.toString(Math.round(val));
        }
        String formatted = String.format(Locale.ROOT, "%.4f", val);
        int end = formatted.length();
        while(end > 0 && formatted.charAt(end - 1) == '0') {
            end--;
        }
        if(end > 0 && formatted.charAt(end - 1) == '.') {
            end--;
        }
        return formatted.substring(0, end);
    }
}
