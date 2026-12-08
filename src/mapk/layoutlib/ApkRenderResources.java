package mapk.layoutlib;

import com.android.ide.common.rendering.api.ArrayResourceValue;
import com.android.ide.common.rendering.api.ArrayResourceValueImpl;
import com.android.ide.common.rendering.api.AttrResourceValue;
import com.android.ide.common.rendering.api.AttrResourceValueImpl;
import com.android.ide.common.rendering.api.DensityBasedResourceValueImpl;
import com.android.ide.common.rendering.api.ILayoutLog;
import com.android.ide.common.rendering.api.PluralsResourceValue;
import com.android.ide.common.rendering.api.PluralsResourceValueImpl;
import com.android.ide.common.rendering.api.RenderResources;
import com.android.ide.common.rendering.api.ResourceNamespace;
import com.android.ide.common.rendering.api.ResourceReference;
import com.android.ide.common.rendering.api.ResourceValue;
import com.android.ide.common.rendering.api.ResourceValueImpl;
import com.android.ide.common.rendering.api.StyleItemResourceValue;
import com.android.ide.common.rendering.api.StyleItemResourceValueImpl;
import com.android.ide.common.rendering.api.StyleResourceValue;
import com.android.ide.common.rendering.api.StyleResourceValueImpl;
import com.android.resources.Density;
import com.android.resources.ResourceType;
import mapk.apk.BinaryXmlParser;
import mapk.apk.ResourceTable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ApkRenderResources extends RenderResources {
    private static final ResourceNamespace.Resolver DEFAULT_RESOLVER = new ResourceNamespace.Resolver() {
        @Override
        public String prefixToUri(String prefix) {
            if("android".equals(prefix)) {
                return ResourceNamespace.ANDROID.getXmlNamespaceUri();
            }
            if("app".equals(prefix)) {
                return ResourceNamespace.RES_AUTO.getXmlNamespaceUri();
            }
            return null;
        }

        @Override
        public String uriToPrefix(String uri) {
            if(ResourceNamespace.ANDROID.getXmlNamespaceUri().equals(uri)) {
                return "android";
            }
            if(ResourceNamespace.RES_AUTO.getXmlNamespaceUri().equals(uri)) {
                return "app";
            }
            return null;
        }
    };

    private final ResourceTable frameworkTable;
    private final ResourceTable appTable;
    private final int defaultThemeId;
    private StyleResourceValue defaultTheme;
    private final List<StyleResourceValue> appliedThemes = new ArrayList<>();
    private final Map<Integer, StyleResourceValueImpl> styleCache = new HashMap<>();
    private final Map<String, Integer> styleParentIds = new HashMap<>();
    private ILayoutLog log;

    ApkRenderResources(ResourceTable frameworkTable, ResourceTable appTable, int defaultThemeId) {
        this.frameworkTable = frameworkTable;
        this.appTable = appTable;
        this.defaultThemeId = defaultThemeId;
        this.defaultTheme = resolveDefaultTheme(defaultThemeId);
        this.appliedThemes.add(this.defaultTheme);
    }

    private StyleResourceValue resolveDefaultTheme(int themeId) {
        StyleResourceValue theme = themeId != 0 ? buildStyle(themeId) : null;
        String fallbackName = (frameworkTable != null && frameworkTable.isNightMode())
            ? "Theme.Material"
            : "Theme.Material.Light";
        if(theme == null && frameworkTable != null) {
            int fallbackId = frameworkTable.getIdentifier(fallbackName, "style");
            if(fallbackId != 0) {
                theme = buildStyle(fallbackId);
            }
        }
        if(theme == null) {
            theme = new StyleResourceValueImpl(ResourceNamespace.ANDROID, fallbackName, null, null);
        }
        return theme;
    }

    void reloadForNightMode(boolean darkMode) {
        if(frameworkTable != null) {
            frameworkTable.setNightMode(darkMode);
        }
        if(appTable != null) {
            appTable.setNightMode(darkMode);
        }
        refreshThemesAfterConfigChange();
    }

    void reloadForDisplayConfig(int widthDp, int heightDp, boolean isTv) {
        if(frameworkTable != null) {
            frameworkTable.setDisplayConfig(widthDp, heightDp, isTv);
        }
        if(appTable != null) {
            appTable.setDisplayConfig(widthDp, heightDp, isTv);
        }
        refreshThemesAfterConfigChange();
    }

    private void refreshThemesAfterConfigChange() {
        styleCache.clear();
        styleParentIds.clear();
        List<StyleResourceValue> previous = new ArrayList<>(appliedThemes);
        appliedThemes.clear();
        this.defaultTheme = resolveDefaultTheme(defaultThemeId);
        for(StyleResourceValue old : previous) {
            if(old == null || old.getName() == null) {
                continue;
            }
            StyleResourceValue refreshed = getStyle(ResourceReference.style(old.getNamespace(), old.getName()));
            if(refreshed != null) {
                appliedThemes.add(refreshed);
            }
        }
        if(appliedThemes.isEmpty()) {
            appliedThemes.add(this.defaultTheme);
        }
    }

    @Override
    public void setLogger(ILayoutLog log) {
        this.log = log;
    }

    @Override
    public StyleResourceValue getDefaultTheme() {
        return defaultTheme;
    }

    @Override
    public List<StyleResourceValue> getAllThemes() {
        return new ArrayList<>(appliedThemes);
    }

    @Override
    public void applyStyle(StyleResourceValue style, boolean useAsPrimary) {
        if(style == null) {
            return;
        }
        if(useAsPrimary) {
            appliedThemes.add(0, style);
        } else {
            appliedThemes.add(style);
        }
    }

    @Override
    public void clearStyles() {
        appliedThemes.clear();
        appliedThemes.add(defaultTheme);
    }

    @Override
    public void clearAllThemes() {
        appliedThemes.clear();
    }

    @Override
    public StyleResourceValue getStyle(ResourceReference ref) {
        if(ref == null || ref.getName() == null) {
            return null;
        }
        int resId = resolveStyleId(ref.isFramework(), ref.getName());
        return resId != 0 ? buildStyle(resId) : null;
    }

    @Override
    public StyleResourceValue getParent(StyleResourceValue style) {
        if(style == null) {
            return null;
        }
        Integer parentId = styleParentIds.get(styleKey(style));
        if(parentId != null && parentId != 0) {
            StyleResourceValue parent = buildStyle(parentId);
            if(parent != null) {
                return parent;
            }
        }
        String parentName = style.getParentStyleName();
        if(parentName != null && !parentName.isEmpty()) {
            boolean parentFw = style.isFramework();
            String clean = parentName;
            if(clean.startsWith("@style/")) {
                clean = clean.substring("@style/".length());
            } else if(clean.startsWith("@android:style/")) {
                clean = clean.substring("@android:style/".length());
                parentFw = true;
            } else if(clean.startsWith("android:")) {
                clean = clean.substring("android:".length());
                parentFw = true;
            }
            int resId = resolveStyleId(parentFw, clean);
            if(resId != 0) {
                return buildStyle(resId);
            }
        }
        String name = style.getName();
        if(name != null) {
            int dot = name.lastIndexOf('.');
            if(dot > 0) {
                String implicit = name.substring(0, dot);
                int resId = resolveStyleId(style.isFramework(), implicit);
                if(resId != 0) {
                    return buildStyle(resId);
                }
            }
        }
        return null;
    }

    @Override
    public ResourceValue findItemInStyle(StyleResourceValue style, ResourceReference attr) {
        if(style == null || attr == null || attr.getName() == null) {
            return null;
        }
        ResourceNamespace lookupNs = attr.isFramework() ? ResourceNamespace.ANDROID : ResourceNamespace.RES_AUTO;
        String attrName = attr.getName();
        StyleResourceValue cur = style;
        Set<String> visited = new HashSet<>();
        for(int depth = 0; depth < 64 && cur != null; depth++) {
            if(!visited.add(styleKey(cur))) {
                break;
            }
            StyleItemResourceValue item = cur.getItem(lookupNs, attrName);
            if(item != null) {
                return item;
            }
            cur = getParent(cur);
        }
        return null;
    }

    @Override
    public ResourceValue findItemInTheme(ResourceReference attr) {
        if(attr == null) {
            return null;
        }
        for(StyleResourceValue theme : appliedThemes) {
            ResourceValue found = findItemInStyle(theme, attr);
            if(found != null) {
                return found;
            }
        }
        return null;
    }

    @Override
    public ResourceValue getUnresolvedResource(ResourceReference ref) {
        if(ref == null || ref.getResourceType() == null || ref.getName() == null) {
            return null;
        }
        ResourceType type = ref.getResourceType();
        if(type == ResourceType.STYLE) {
            return getStyle(ref);
        }
        boolean isFw = ref.isFramework();
        ResourceTable table = isFw ? frameworkTable : appTable;
        if(table == null) {
            return null;
        }
        int resId = table.getIdentifier(ref.getName(), type.getName());
        if(resId == 0) {
            return null;
        }
        return buildResourceValue(resId, isFw, ref.getNamespace(), type, ref.getName());
    }

    @Override
    public ResourceValue getResolvedResource(ResourceReference ref) {
        ResourceValue val = getUnresolvedResource(ref);
        return val != null ? resolveResValue(val) : null;
    }

    private static boolean isCompositeValue(ResourceValue value) {
        return value instanceof ArrayResourceValue
            || value instanceof PluralsResourceValue
            || value instanceof StyleResourceValue
            || value instanceof AttrResourceValue;
    }

    @Override
    public ResourceValue dereference(ResourceValue value) {
        if(value == null || isCompositeValue(value)) {
            return value;
        }
        String raw = value.getValue();
        if(raw == null || raw.isEmpty() || REFERENCE_NULL.equals(raw) || REFERENCE_EMPTY.equals(raw)
                || REFERENCE_UNDEFINED.equals(raw)) {
            return value;
        }
        if(raw.startsWith("?")) {
            ResourceReference attrRef = parseThemeAttrRef(raw, value.isFramework());
            if(attrRef == null) {
                return null;
            }
            return findItemInTheme(attrRef);
        }
        if(raw.startsWith("@")) {
            ResourceReference targetRef = parseResourceRef(raw, value.isFramework());
            if(targetRef == null) {
                return null;
            }
            if(targetRef.getResourceType() == ResourceType.ID) {
                return value;
            }
            return getUnresolvedResource(targetRef);
        }
        return value;
    }

    @Override
    public ResourceValue resolveResValue(ResourceValue value) {
        if(value == null) {
            return null;
        }
        ResourceValue cur = value;
        for(int i = 0; i < 50 && cur != null; i++) {
            if(isCompositeValue(cur)) {
                return cur;
            }
            String v = cur.getValue();
            if(v == null || v.isEmpty() || REFERENCE_NULL.equals(v) || REFERENCE_EMPTY.equals(v)
                    || REFERENCE_UNDEFINED.equals(v)) {
                return cur;
            }
            if(!v.startsWith("@") && !v.startsWith("?")) {
                return cur;
            }
            ResourceValue next = dereference(cur);
            if(next == null) {
                return cur;
            }
            if(next == cur || next.equals(cur)) {
                return next;
            }
            cur = next;
        }
        return cur;
    }

    @Override
    public ResourceValue findResValue(String reference, boolean forceFrameworkOnly) {
        if(reference == null || reference.isEmpty()) {
            return null;
        }
        if(reference.startsWith("?")) {
            ResourceReference attrRef = parseThemeAttrRef(reference, forceFrameworkOnly);
            if(attrRef == null) {
                return null;
            }
            ResourceValue item = findItemInTheme(attrRef);
            return item != null ? resolveResValue(item) : null;
        }
        if(reference.startsWith("@")) {
            ResourceReference resRef = parseResourceRef(reference, forceFrameworkOnly);
            return resRef != null ? getResolvedResource(resRef) : null;
        }
        return null;
    }

    ResourceValue getResourceById(int resId) {
        if(resId == 0) {
            return null;
        }
        boolean isFw = (resId >>> 24) == 0x01;
        ResourceTable table = isFw ? frameworkTable : appTable;
        if(table == null) {
            return null;
        }
        String fullName = table.getResourceName(resId);
        if(fullName == null) {
            return null;
        }
        int slash = fullName.indexOf('/');
        if(slash < 1) {
            return null;
        }
        String typeName = fullName.substring(0, slash);
        String entryName = fullName.substring(slash + 1);
        ResourceType type = ResourceValueFormatter.toResourceType(typeName);
        if(type == null) {
            return null;
        }
        return buildResourceValue(resId, isFw, isFw ? ResourceNamespace.ANDROID : ResourceNamespace.RES_AUTO,
            type, entryName);
    }

    private StyleResourceValueImpl buildStyle(int styleId) {
        StyleResourceValueImpl cached = styleCache.get(styleId);
        if(cached != null) {
            return cached;
        }
        boolean isFw = (styleId >>> 24) == 0x01;
        ResourceTable table = isFw ? frameworkTable : appTable;
        if(table == null) {
            return null;
        }
        ResourceTable.StyleBag bag = table.getStyle(styleId);
        if(bag == null || bag.entryName == null) {
            return null;
        }
        ResourceNamespace styleNs = isFw ? ResourceNamespace.ANDROID : ResourceNamespace.RES_AUTO;
        String parentName = resolveParentName(bag.parentId, isFw);

        StyleResourceValueImpl style = new StyleResourceValueImpl(styleNs, bag.entryName, parentName, null);
        style.setNamespaceResolver(DEFAULT_RESOLVER);
        styleCache.put(styleId, style);
        styleParentIds.put(styleKey(style), bag.parentId);

        for(Map.Entry<Integer, ResourceTable.StyleValue> item : bag.items.entrySet()) {
            int attrId = item.getKey();
            boolean isAttrFw = (attrId >>> 24) == 0x01;
            ResourceTable attrTable = isAttrFw ? frameworkTable : appTable;
            String attrFullName = attrTable != null ? attrTable.getResourceName(attrId) : null;
            if(attrFullName == null) {
                continue;
            }
            int slash = attrFullName.indexOf('/');
            String attrName = slash >= 0 ? attrFullName.substring(slash + 1) : attrFullName;
            ResourceTable.StyleValue sv = item.getValue();
            String formattedVal;
            if(sv.valueType == BinaryXmlParser.TYPE_STRING && sv.stringValue != null && sv.stringValue.startsWith("res/")) {
                formattedVal = ResourceValueFormatter.formatFilePath(sv.stringValue, isFw);
            } else {
                formattedVal = ResourceValueFormatter.formatValue(
                    sv.valueType, sv.valueData, sv.stringValue, frameworkTable, appTable, isFw);
            }
            String itemAttrName = (isAttrFw && !isFw) ? ("android:" + attrName) : attrName;
            StyleItemResourceValueImpl styleItem = new StyleItemResourceValueImpl(styleNs, itemAttrName, formattedVal, null);
            styleItem.setNamespaceResolver(DEFAULT_RESOLVER);
            style.addItem(styleItem);
        }
        return style;
    }

    private ResourceValue buildResourceValue(int resId, boolean isFw, ResourceNamespace ns,
            ResourceType type, String name) {
        ResourceTable table = isFw ? frameworkTable : appTable;
        if(type == ResourceType.STYLE) {
            return buildStyle(resId);
        }
        ResourceTable.StyleBag bag = table.getStyle(resId);
        if(bag != null) {
            if(type == ResourceType.ARRAY) {
                ArrayResourceValueImpl arr = new ArrayResourceValueImpl(ns, name, null);
                arr.setNamespaceResolver(DEFAULT_RESOLVER);
                for(ResourceTable.StyleValue sv : bag.items.values()) {
                    String val = (sv.valueType == BinaryXmlParser.TYPE_STRING && sv.stringValue != null && sv.stringValue.startsWith("res/"))
                        ? ResourceValueFormatter.formatFilePath(sv.stringValue, isFw)
                        : ResourceValueFormatter.formatValue(sv.valueType, sv.valueData, sv.stringValue, frameworkTable, appTable, isFw);
                    arr.addElement(val);
                }
                return arr;
            }
            if(type == ResourceType.PLURALS) {
                PluralsResourceValueImpl plurals = new PluralsResourceValueImpl(ns, name, null, null);
                plurals.setNamespaceResolver(DEFAULT_RESOLVER);
                for(Map.Entry<Integer, ResourceTable.StyleValue> item : bag.items.entrySet()) {
                    String qty = pluralQuantityName(item.getKey());
                    if(qty != null) {
                        ResourceTable.StyleValue sv = item.getValue();
                        String val = ResourceValueFormatter.formatValue(
                            sv.valueType, sv.valueData, sv.stringValue, frameworkTable, appTable, isFw);
                        if(val != null) {
                            plurals.addPlural(qty, val);
                        }
                    }
                }
                return plurals;
            }
            if(type == ResourceType.ATTR) {
                AttrResourceValueImpl attr = new AttrResourceValueImpl(ns, name, null);
                attr.setNamespaceResolver(DEFAULT_RESOLVER);
                for(Map.Entry<Integer, ResourceTable.StyleValue> item : bag.items.entrySet()) {
                    int keyId = item.getKey();
                    if((keyId & 0xFFFFFF00) == 0x01000000) {
                        continue;
                    }
                    String full = table.getResourceName(keyId);
                    if(full != null) {
                        int slash = full.indexOf('/');
                        String enumName = slash >= 0 ? full.substring(slash + 1) : full;
                        attr.addValue(enumName, item.getValue().valueData, null);
                    }
                }
                return attr;
            }
        }
        ResourceTable.ResEntry chosen = (type == ResourceType.DRAWABLE || type == ResourceType.MIPMAP)
            ? table.getEntry(resId)
            : table.getRawEntry(resId);
        if(chosen == null) {
            return null;
        }
        if(chosen.stringValue != null && chosen.stringValue.startsWith("res/")) {
            String path = ResourceValueFormatter.formatFilePath(chosen.stringValue, isFw);
            if(chosen.density > 0) {
                Density d = mapDensity(chosen.density);
                DensityBasedResourceValueImpl dbVal = new DensityBasedResourceValueImpl(ns, type, name, path, d, null);
                dbVal.setNamespaceResolver(DEFAULT_RESOLVER);
                return dbVal;
            }
            ResourceValueImpl fileVal = new ResourceValueImpl(ns, type, name, path);
            fileVal.setNamespaceResolver(DEFAULT_RESOLVER);
            return fileVal;
        }
        String formatted;
        if(type == ResourceType.INTEGER && chosen.valueType >= BinaryXmlParser.TYPE_INT_DEC
                && chosen.valueType <= BinaryXmlParser.TYPE_LAST_COLOR_INT) {
            formatted = Integer.toString(chosen.valueData);
        } else {
            formatted = ResourceValueFormatter.formatValue(
                chosen.valueType, chosen.valueData, chosen.stringValue, frameworkTable, appTable, isFw);
        }
        ResourceValueImpl val = new ResourceValueImpl(ns, type, name, formatted);
        val.setNamespaceResolver(DEFAULT_RESOLVER);
        return val;
    }

    private String resolveParentName(int parentId, boolean childIsFramework) {
        if(parentId == 0) {
            return null;
        }
        boolean parentFw = (parentId >>> 24) == 0x01;
        ResourceTable parentTable = parentFw ? frameworkTable : appTable;
        String full = parentTable != null ? parentTable.getResourceName(parentId) : null;
        if(full == null) {
            return null;
        }
        int slash = full.indexOf('/');
        String name = slash >= 0 ? full.substring(slash + 1) : full;
        if(parentFw && !childIsFramework) {
            return "android:" + name;
        }
        return name;
    }

    private int resolveStyleId(boolean isFramework, String name) {
        if(name == null || name.isEmpty()) {
            return 0;
        }
        ResourceTable table = isFramework ? frameworkTable : appTable;
        if(table == null) {
            return 0;
        }
        int id = table.getIdentifier(name, "style");
        if(id == 0 && !isFramework && frameworkTable != null && name.startsWith("android:")) {
            id = frameworkTable.getIdentifier(name.substring("android:".length()), "style");
        }
        return id;
    }

    private ResourceReference parseThemeAttrRef(String raw, boolean defaultFramework) {
        String s = raw.substring(1);
        boolean isFw = defaultFramework;
        if(s.startsWith("*android:")) {
            isFw = true;
            s = s.substring("*android:".length());
        } else if(s.startsWith("android:")) {
            isFw = true;
            s = s.substring("android:".length());
        }
        if(s.startsWith("attr/")) {
            s = s.substring("attr/".length());
        } else if(s.startsWith("^attr-private/")) {
            s = s.substring("^attr-private/".length());
        }
        if(s.isEmpty()) {
            return null;
        }
        return ResourceReference.attr(isFw ? ResourceNamespace.ANDROID : ResourceNamespace.RES_AUTO, s);
    }

    private ResourceReference parseResourceRef(String raw, boolean defaultFramework) {
        if(REFERENCE_NULL.equals(raw) || REFERENCE_EMPTY.equals(raw) || REFERENCE_UNDEFINED.equals(raw)) {
            return null;
        }
        String s = raw.substring(1);
        if(s.startsWith("+")) {
            s = s.substring(1);
        }
        boolean isFw = false;
        if(s.startsWith("*android:")) {
            isFw = true;
            s = s.substring("*android:".length());
        } else if(s.startsWith("android:")) {
            isFw = true;
            s = s.substring("android:".length());
        } else if(!s.contains(":") && defaultFramework) {
            isFw = true;
        }
        int colon = s.indexOf(':');
        if(colon >= 0) {
            String prefix = s.substring(0, colon);
            if("android".equals(prefix)) {
                isFw = true;
            }
            s = s.substring(colon + 1);
        }
        int slash = s.indexOf('/');
        if(slash < 1 || slash + 1 >= s.length()) {
            return null;
        }
        String typeName = s.substring(0, slash);
        String entryName = s.substring(slash + 1);
        ResourceType type = ResourceValueFormatter.toResourceType(typeName);
        if(type == null) {
            return null;
        }
        return new ResourceReference(isFw ? ResourceNamespace.ANDROID : ResourceNamespace.RES_AUTO, type, entryName);
    }

    private static Density mapDensity(int dpi) {
        if(dpi == 65535) {
            return Density.NODPI;
        }
        if(dpi == 65534) {
            return Density.ANYDPI;
        }
        Density d = Density.getEnum(dpi);
        return d != null ? d : Density.create(dpi);
    }

    private static String styleKey(StyleResourceValue style) {
        return (style.isFramework() ? "android:" : "app:") + style.getName();
    }

    private static String pluralQuantityName(int attrId) {
        switch(attrId) {
            case 0x01000004: return "other";
            case 0x01000005: return "zero";
            case 0x01000006: return "one";
            case 0x01000007: return "two";
            case 0x01000008: return "few";
            case 0x01000009: return "many";
            default: return null;
        }
    }
}
