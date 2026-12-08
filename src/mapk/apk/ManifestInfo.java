package mapk.apk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ManifestInfo {
    public static final class ActivityInfo {
        public final String name;
        public final String label;
        public final int iconResId;
        public final int roundIconResId;
        public final int themeResId;
        public final boolean isLauncher;
        public final Boolean resizeableActivity;
        public final int configChanges;

        public ActivityInfo(String name, String label, int iconResId,
                int roundIconResId, int themeResId, boolean isLauncher,
                Boolean resizeableActivity, int configChanges) {
            this.name = name;
            this.label = label;
            this.iconResId = iconResId;
            this.roundIconResId = roundIconResId;
            this.themeResId = themeResId;
            this.isLauncher = isLauncher;
            this.resizeableActivity = resizeableActivity;
            this.configChanges = configChanges;
        }
    }

    public static final class ProviderInfo {
        public final String name;
        public final String authorities;
        public final int initOrder;
        public final boolean enabled;
        public final boolean exported;
        public final boolean grantUriPermissions;
        public final Map<String, Object> metaData;

        public ProviderInfo(String name, String authorities, int initOrder,
                boolean enabled, boolean exported, boolean grantUriPermissions, Map<String, Object> metaData) {
            this.name = name;
            this.authorities = authorities;
            this.initOrder = initOrder;
            this.enabled = enabled;
            this.exported = exported;
            this.grantUriPermissions = grantUriPermissions;
            this.metaData = Collections.unmodifiableMap(metaData);
        }
    }

    public final String packageName;
    public final String label;
    public final String versionName;
    public final int versionCode;
    public final int minSdkVersion;
    public final int targetSdkVersion;
    public final String launcherActivity;
    public final String applicationName;
    public final List<String> activities;
    public final int iconResId;
    public final int roundIconResId;
    public final int logoResId;
    public final int themeResId;
    public final List<String> permissions;
    public final List<String> services;
    public final List<String> receivers;
    public final List<ProviderInfo> providers;
    public final Map<String, ProviderInfo> providerInfos;
    public final Map<String, ActivityInfo> activityInfos;
    public final Map<String, Set<String>> serviceActions;
    public final boolean supportsRtl;
    public final Boolean applicationResizeable;
    public final boolean isTvApp;

    private ManifestInfo(String packageName, String label, String versionName, int versionCode,
            int minSdkVersion, int targetSdkVersion, String launcherActivity, String applicationName,
            List<String> activities, int iconResId, int roundIconResId, int logoResId, int themeResId,
            List<String> permissions, List<String> services, List<String> receivers,
            List<ProviderInfo> providers, Map<String, ActivityInfo> activityInfos, Map<String, Set<String>> serviceActions,
            boolean supportsRtl, Boolean applicationResizeable, boolean isTvApp) {
        this.packageName = packageName;
        this.label = label;
        this.versionName = versionName;
        this.versionCode = versionCode;
        this.minSdkVersion = minSdkVersion;
        this.targetSdkVersion = targetSdkVersion;
        this.launcherActivity = launcherActivity;
        this.applicationName = applicationName;
        this.activities = Collections.unmodifiableList(activities);
        this.iconResId = iconResId;
        this.roundIconResId = roundIconResId;
        this.logoResId = logoResId;
        this.themeResId = themeResId;
        this.permissions = Collections.unmodifiableList(permissions);
        this.services = Collections.unmodifiableList(services);
        this.receivers = Collections.unmodifiableList(receivers);
        this.providers = Collections.unmodifiableList(providers);
        Map<String, ProviderInfo> byProviderName = new LinkedHashMap<>();
        for(ProviderInfo p : providers) {
            if(p.name != null) {
                byProviderName.put(p.name, p);
            }
        }
        this.providerInfos = Collections.unmodifiableMap(byProviderName);
        this.activityInfos = Collections.unmodifiableMap(activityInfos);
        Map<String, Set<String>> frozenActions = new LinkedHashMap<>();
        for(Map.Entry<String, Set<String>> entry : serviceActions.entrySet()) {
            frozenActions.put(entry.getKey(), Collections.unmodifiableSet(entry.getValue()));
        }
        this.serviceActions = Collections.unmodifiableMap(frozenActions);
        this.supportsRtl = supportsRtl;
        this.applicationResizeable = applicationResizeable;
        this.isTvApp = isTvApp;
    }

    public static ManifestInfo parse(BinaryXmlParser.XmlNode root, ResourceTable table) {
        if(root == null || !"manifest".equals(root.tag)) {
            throw new IllegalArgumentException("Missing <manifest> root in AndroidManifest.xml");
        }
        String pkg = root.getAttributeString("package", table);
        if(pkg == null || pkg.isEmpty()) {
            pkg = "unknown.package";
        }
        String versionName = root.getAttributeString("versionName", table);
        if(versionName == null) {
            versionName = "1.0";
        }
        int versionCode = getAttributeInt(root, "versionCode", table, 0);
        int minSdkVersion = 0;
        int targetSdkVersion = 0;

        String appLabel = pkg;
        boolean hasExplicitAppLabel = false;
        int iconResId = 0;
        int roundIconResId = 0;
        int logoResId = 0;
        int themeResId = 0;
        boolean supportsRtl = false;
        Boolean applicationResizeable = null;
        boolean hasLeanbackFeature = false;
        boolean hasStandardLauncher = false;
        String launcherActivity = null;
        String leanbackLauncherActivity = null;
        String applicationName = null;
        List<String> activities = new ArrayList<>();
        List<String> permissions = new ArrayList<>();
        List<String> services = new ArrayList<>();
        List<String> receivers = new ArrayList<>();
        List<ProviderInfo> providers = new ArrayList<>();
        Map<String, ActivityInfo> activityInfos = new LinkedHashMap<>();
        Map<String, Set<String>> serviceActions = new LinkedHashMap<>();

        for(BinaryXmlParser.XmlNode child : root.children) {
            if("uses-sdk".equals(child.tag)) {
                minSdkVersion = getAttributeInt(child, "minSdkVersion", table, minSdkVersion);
                targetSdkVersion = getAttributeInt(child, "targetSdkVersion", table, targetSdkVersion);
                continue;
            }
            if("uses-feature".equals(child.tag)) {
                String feat = child.getAttributeString("name", table);
                if("android.software.leanback".equals(feat)) {
                    hasLeanbackFeature = true;
                }
                continue;
            }
            if("uses-permission".equals(child.tag) || "uses-permission-sdk-23".equals(child.tag)) {
                String perm = child.getAttributeString("name", table);
                if(perm != null && !perm.isEmpty() && !permissions.contains(perm)) {
                    permissions.add(perm);
                }
                continue;
            }
            if(!"application".equals(child.tag)) {
                continue;
            }
            String resolvedLabel = child.getAttributeString("label", table);
            if(resolvedLabel != null && !resolvedLabel.isEmpty()) {
                appLabel = resolvedLabel;
                hasExplicitAppLabel = true;
            }
            iconResId = getAttributeRef(child, "icon");
            roundIconResId = getAttributeRef(child, "roundIcon");
            logoResId = getAttributeRef(child, "logo");
            themeResId = getAttributeRef(child, "theme");
            supportsRtl = getAttributeBool(child, "supportsRtl", table, false);
            applicationResizeable = getAttributeNullableBool(child, "resizeableActivity", table);
            String rawAppName = child.getAttributeString("name", table);
            if(rawAppName != null && !rawAppName.isEmpty()) {
                applicationName = resolveClassName(pkg, rawAppName);
            }

            for(BinaryXmlParser.XmlNode appChild : child.children) {
                if("service".equals(appChild.tag)) {
                    String svcName = resolveClassName(pkg, appChild.getAttributeString("name", table));
                    if(svcName != null && !services.contains(svcName)) {
                        services.add(svcName);
                    }
                    if(svcName != null && appChild.children != null) {
                        for(BinaryXmlParser.XmlNode f : appChild.children) {
                            if(!"intent-filter".equals(f.tag) || f.children == null) {
                                continue;
                            }
                            for(BinaryXmlParser.XmlNode a : f.children) {
                                if(!"action".equals(a.tag)) {
                                    continue;
                                }
                                String act = a.getAttributeString("name", table);
                                if(act != null && !act.isEmpty()) {
                                    serviceActions.computeIfAbsent(svcName, k -> new LinkedHashSet<>()).add(act);
                                }
                            }
                        }
                    }
                    continue;
                }
                if("receiver".equals(appChild.tag)) {
                    String rcvName = resolveClassName(pkg, appChild.getAttributeString("name", table));
                    if(rcvName != null && !receivers.contains(rcvName)) {
                        receivers.add(rcvName);
                    }
                    continue;
                }
                if("provider".equals(appChild.tag)) {
                    String provName = resolveClassName(pkg, appChild.getAttributeString("name", table));
                    if(provName != null) {
                        String authorities = appChild.getAttributeString("authorities", table);
                        int initOrder = getAttributeInt(appChild, "initOrder", table, 0);
                        boolean enabled = getAttributeBool(appChild, "enabled", table, true);
                        boolean exported = getAttributeBool(appChild, "exported", table, false);
                        boolean grantUriPermissions = getAttributeBool(appChild, "grantUriPermissions", table, false);
                        Map<String, Object> meta = new LinkedHashMap<>();
                        if(appChild.children != null) {
                            for(BinaryXmlParser.XmlNode mc : appChild.children) {
                                if(!"meta-data".equals(mc.tag)) {
                                    continue;
                                }
                                String mName = mc.getAttributeString("name", table);
                                if(mName == null || mName.isEmpty()) {
                                    continue;
                                }
                                BinaryXmlParser.XmlAttribute resAttr = mc.getAttribute("resource");
                                if(resAttr != null && resAttr.valueType == BinaryXmlParser.TYPE_REFERENCE) {
                                    meta.put(mName, Integer.valueOf(resAttr.valueData));
                                    continue;
                                }
                                BinaryXmlParser.XmlAttribute valAttr = mc.getAttribute("value");
                                if(valAttr != null) {
                                    if(valAttr.valueType == BinaryXmlParser.TYPE_INT_BOOLEAN) {
                                        meta.put(mName, Boolean.valueOf(valAttr.valueData != 0));
                                    } else if(valAttr.valueType == BinaryXmlParser.TYPE_INT_DEC
                                            || valAttr.valueType == BinaryXmlParser.TYPE_INT_HEX) {
                                        meta.put(mName, Integer.valueOf(valAttr.valueData));
                                    } else if(valAttr.valueType == BinaryXmlParser.TYPE_FLOAT) {
                                        meta.put(mName, Float.valueOf(Float.intBitsToFloat(valAttr.valueData)));
                                    } else {
                                        String mVal = mc.getAttributeString("value", table);
                                        if(mVal != null) {
                                            meta.put(mName, mVal);
                                        }
                                    }
                                }
                            }
                        }
                        providers.add(new ProviderInfo(provName, authorities, initOrder, enabled, exported,
                            grantUriPermissions, meta));
                    }
                    continue;
                }
                boolean isAlias = "activity-alias".equals(appChild.tag);
                if(!"activity".equals(appChild.tag) && !isAlias) {
                    continue;
                }
                String rawName = isAlias
                    ? appChild.getAttributeString("targetActivity", table)
                    : appChild.getAttributeString("name", table);
                if(rawName == null) {
                    rawName = isAlias
                        ? appChild.getAttributeString("name", table)
                        : appChild.getAttributeString("targetActivity", table);
                }
                String fullName = resolveClassName(pkg, rawName);
                if(fullName == null) {
                    continue;
                }
                if(!activities.contains(fullName)) {
                    activities.add(fullName);
                }
                boolean isStandardLauncher = hasIntentCategory(appChild, table, "android.intent.category.LAUNCHER");
                boolean isLeanbackLauncher = hasIntentCategory(appChild, table, "android.intent.category.LEANBACK_LAUNCHER");
                boolean isLauncher = isStandardLauncher || isLeanbackLauncher;
                if(isStandardLauncher) {
                    hasStandardLauncher = true;
                    if(launcherActivity == null) {
                        launcherActivity = fullName;
                    }
                }
                if(isLeanbackLauncher && leanbackLauncherActivity == null) {
                    leanbackLauncherActivity = fullName;
                }
                String actLabel = appChild.getAttributeString("label", table);
                if(actLabel != null && actLabel.isEmpty()) {
                    actLabel = null;
                }
                int actIcon = getAttributeRef(appChild, "icon");
                int actRoundIcon = getAttributeRef(appChild, "roundIcon");
                int actTheme = getAttributeRef(appChild, "theme");
                Boolean actResizeable = getAttributeNullableBool(appChild, "resizeableActivity", table);
                int actConfigChanges = getAttributeInt(appChild, "configChanges", table, 0);

                ActivityInfo prev = activityInfos.get(fullName);
                if(prev != null) {
                    if(!isAlias || isLauncher) {
                        activityInfos.put(fullName, new ActivityInfo(
                            fullName,
                            actLabel != null ? actLabel : prev.label,
                            actIcon != 0 ? actIcon : prev.iconResId,
                            actRoundIcon != 0 ? actRoundIcon : prev.roundIconResId,
                            actTheme != 0 ? actTheme : prev.themeResId,
                            prev.isLauncher || isLauncher,
                            actResizeable != null ? actResizeable : prev.resizeableActivity,
                            actConfigChanges != 0 ? actConfigChanges : prev.configChanges
                        ));
                    }
                } else {
                    activityInfos.put(fullName, new ActivityInfo(
                        fullName, actLabel, actIcon, actRoundIcon, actTheme, isLauncher,
                        actResizeable, actConfigChanges
                    ));
                }
            }
        }

        if(launcherActivity == null && leanbackLauncherActivity != null) {
            launcherActivity = leanbackLauncherActivity;
        }
        if(launcherActivity == null && activities.size() > 0) {
            launcherActivity = activities.get(0);
        }
        boolean isTvApp = leanbackLauncherActivity != null && (!hasStandardLauncher || hasLeanbackFeature);
        if(!hasExplicitAppLabel && launcherActivity != null) {
            ActivityInfo launcherInfo = activityInfos.get(launcherActivity);
            if(launcherInfo != null && launcherInfo.label != null && !launcherInfo.label.isEmpty()) {
                appLabel = launcherInfo.label;
            }
        }

        return new ManifestInfo(pkg, appLabel, versionName, versionCode, minSdkVersion, targetSdkVersion,
            launcherActivity, applicationName, activities, iconResId, roundIconResId, logoResId, themeResId,
            permissions, services, receivers, providers, activityInfos, serviceActions, supportsRtl, applicationResizeable, isTvApp);
    }

    public boolean isActivityResizable(String activityClassName) {
        String target = activityClassName != null ? activityClassName : launcherActivity;
        ActivityInfo info = getActivityInfo(target);
        if(info != null && info.resizeableActivity != null) {
            return info.resizeableActivity;
        }
        if(applicationResizeable != null) {
            return applicationResizeable;
        }
        return targetSdkVersion >= 24;
    }

    public boolean isLauncherResizable() {
        return isActivityResizable(launcherActivity);
    }

    public int getActivityConfigChanges(String activityClassName) {
        ActivityInfo info = getActivityInfo(activityClassName != null ? activityClassName : launcherActivity);
        return info != null ? info.configChanges : 0;
    }

    public ActivityInfo getActivityInfo(String className) {
        return className != null ? activityInfos.get(className) : null;
    }

    public ProviderInfo getProviderInfo(String className) {
        return className != null ? providerInfos.get(className) : null;
    }

    public String getEffectiveLabel(String activityClassName) {
        ActivityInfo info = getActivityInfo(activityClassName);
        if(info != null && info.label != null && !info.label.isEmpty()) {
            return info.label;
        }
        return label;
    }

    public int getEffectiveThemeResId(String activityClassName) {
        ActivityInfo info = getActivityInfo(activityClassName);
        if(info != null && info.themeResId != 0) {
            return info.themeResId;
        }
        return themeResId;
    }

    public int[] getIconCandidateResIds() {
        Set<Integer> ids = new LinkedHashSet<>();
        ActivityInfo launcher = getActivityInfo(launcherActivity);
        if(launcher != null && launcher.iconResId != 0) {
            ids.add(launcher.iconResId);
        }
        if(iconResId != 0) {
            ids.add(iconResId);
        }
        if(launcher != null && launcher.roundIconResId != 0) {
            ids.add(launcher.roundIconResId);
        }
        if(roundIconResId != 0) {
            ids.add(roundIconResId);
        }
        if(logoResId != 0) {
            ids.add(logoResId);
        }
        int[] out = new int[ids.size()];
        int idx = 0;
        for(Integer id : ids) {
            out[idx++] = id;
        }
        return out;
    }

    private static int getAttributeRef(BinaryXmlParser.XmlNode node, String attrName) {
        BinaryXmlParser.XmlAttribute attr = node.getAttribute(attrName);
        if(attr != null && attr.valueType == BinaryXmlParser.TYPE_REFERENCE) {
            return attr.valueData;
        }
        return 0;
    }

    private static int getAttributeInt(BinaryXmlParser.XmlNode node, String attrName, ResourceTable table, int defVal) {
        BinaryXmlParser.XmlAttribute attr = node.getAttribute(attrName);
        if(attr == null) {
            return defVal;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_INT_DEC || attr.valueType == BinaryXmlParser.TYPE_INT_HEX) {
            return attr.valueData;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_REFERENCE && table != null) {
            ResourceTable.ResEntry entry = table.getEntry(attr.valueData);
            if(entry != null && (entry.valueType == BinaryXmlParser.TYPE_INT_DEC
                    || entry.valueType == BinaryXmlParser.TYPE_INT_HEX)) {
                return entry.valueData;
            }
        }
        String raw = attr.rawString;
        if(raw != null) {
            try {
                return Integer.parseInt(raw.trim());
            } catch(NumberFormatException ignored) {
                //fall back to default
            }
        }
        return defVal;
    }

    private static Boolean getAttributeNullableBool(BinaryXmlParser.XmlNode node, String attrName,
            ResourceTable table) {
        BinaryXmlParser.XmlAttribute attr = node.getAttribute(attrName);
        if(attr == null) {
            return null;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_INT_BOOLEAN
                || attr.valueType == BinaryXmlParser.TYPE_INT_DEC
                || attr.valueType == BinaryXmlParser.TYPE_INT_HEX) {
            return attr.valueData != 0;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_REFERENCE && table != null) {
            ResourceTable.ResEntry entry = table.getRawEntry(attr.valueData);
            if(entry != null && (entry.valueType == BinaryXmlParser.TYPE_INT_BOOLEAN
                    || entry.valueType == BinaryXmlParser.TYPE_INT_DEC
                    || entry.valueType == BinaryXmlParser.TYPE_INT_HEX)) {
                return entry.valueData != 0;
            }
        }
        if(attr.rawString != null) {
            String trimmed = attr.rawString.trim();
            if("true".equalsIgnoreCase(trimmed)) {
                return Boolean.TRUE;
            }
            if("false".equalsIgnoreCase(trimmed)) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    private static boolean getAttributeBool(BinaryXmlParser.XmlNode node, String attrName,
            ResourceTable table, boolean defVal) {
        Boolean parsed = getAttributeNullableBool(node, attrName, table);
        return parsed != null ? parsed : defVal;
    }

    private static boolean hasIntentCategory(BinaryXmlParser.XmlNode activityNode,
            ResourceTable table, String targetCategory) {
        for(BinaryXmlParser.XmlNode child : activityNode.children) {
            if(!"intent-filter".equals(child.tag)) {
                continue;
            }
            boolean hasMain = false;
            boolean hasTargetCategory = false;
            for(BinaryXmlParser.XmlNode filterChild : child.children) {
                String val = filterChild.getAttributeString("name", table);
                if("action".equals(filterChild.tag) && "android.intent.action.MAIN".equals(val)) {
                    hasMain = true;
                } else if("category".equals(filterChild.tag) && targetCategory.equals(val)) {
                    hasTargetCategory = true;
                }
            }
            if(hasMain && hasTargetCategory) {
                return true;
            }
        }
        return false;
    }

    public static String resolveClassName(String pkg, String name) {
        if(name == null || name.isEmpty()) {
            return null;
        }
        if(name.startsWith(".")) {
            return pkg + name;
        }
        if(!name.contains(".")) {
            return pkg + "." + name;
        }
        return name;
    }
}
