package mapk.layoutlib;

import com.android.ide.common.rendering.api.ActionBarCallback;
import com.android.ide.common.rendering.api.AdapterBinding;
import com.android.ide.common.rendering.api.ILayoutPullParser;
import com.android.ide.common.rendering.api.LayoutlibCallback;
import com.android.ide.common.rendering.api.ResourceNamespace;
import com.android.ide.common.rendering.api.ResourceReference;
import com.android.ide.common.rendering.api.ResourceValue;
import com.android.resources.ResourceType;
import mapk.apk.BinaryXmlParser;
import mapk.apk.ResourceTable;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipFile;
import org.kxml2.io.KXmlParser;
import org.xmlpull.v1.XmlPullParser;

final class ApkLayoutlibCallback extends LayoutlibCallback {
    private final ZipFile frameworkZip;
    private final ZipFile apkZip;
    private final ResourceTable frameworkTable;
    private final ResourceTable appTable;
    private final String appPackageName;
    private final ClassLoader appClassLoader;

    private final Map<ResourceReference, Integer> dynamicIds = new HashMap<>();
    private final Map<Integer, ResourceReference> reverseDynamicIds = new HashMap<>();
    private int nextDynamicId = 0x7fff0001;

    ApkLayoutlibCallback(ZipFile frameworkZip, ZipFile apkZip,
            ResourceTable frameworkTable, ResourceTable appTable,
            String appPackageName, ClassLoader appClassLoader) {
        this.frameworkZip = frameworkZip;
        this.apkZip = apkZip;
        this.frameworkTable = frameworkTable;
        this.appTable = appTable;
        this.appPackageName = appPackageName != null ? appPackageName : "mapk.app";
        this.appClassLoader = appClassLoader != null ? appClassLoader : ApkLayoutlibCallback.class.getClassLoader();
    }

    @Override
    public Object loadView(String name, Class[] constructorSignature, Object[] constructorArgs) throws Exception {
        Class<?> cls = findClass(name);
        Constructor<?> ctor = cls.getDeclaredConstructor(constructorSignature);
        ctor.setAccessible(true);
        return ctor.newInstance(constructorArgs);
    }

    @Override
    public Class<?> findClass(String name) throws ClassNotFoundException {
        try {
            return appClassLoader.loadClass(name);
        } catch(ClassNotFoundException e) {
            return Class.forName(name);
        }
    }

    @Override
    public ResourceReference resolveResourceId(int id) {
        ResourceReference dynamic = reverseDynamicIds.get(id);
        if(dynamic != null) {
            return dynamic;
        }
        boolean isFw = (id >>> 24) == 0x01;
        ResourceTable table = isFw ? frameworkTable : appTable;
        if(table == null) {
            return null;
        }
        String full = table.getResourceName(id);
        if(full == null) {
            return null;
        }
        int slash = full.indexOf('/');
        if(slash < 1) {
            return null;
        }
        String typeName = full.substring(0, slash);
        String entryName = full.substring(slash + 1);
        ResourceType type = ResourceValueFormatter.toResourceType(typeName);
        if(type == null) {
            return null;
        }
        return new ResourceReference(isFw ? ResourceNamespace.ANDROID : ResourceNamespace.RES_AUTO, type, entryName);
    }

    @Override
    public int getOrGenerateResourceId(ResourceReference ref) {
        if(ref == null || ref.getResourceType() == null || ref.getName() == null) {
            return 0;
        }
        ResourceTable table = ref.isFramework() ? frameworkTable : appTable;
        if(table != null) {
            int existing = table.getIdentifier(ref.getName(), ref.getResourceType().getName());
            if(existing != 0) {
                return existing;
            }
        }
        ResourceType type = ref.getResourceType();
        if(type != ResourceType.ID && type != ResourceType.ATTR) {
            return 0;
        }
        Integer id = dynamicIds.get(ref);
        if(id != null) {
            return id;
        }
        int allocated = nextDynamicId++;
        dynamicIds.put(ref, allocated);
        reverseDynamicIds.put(allocated, ref);
        return allocated;
    }

    @Override
    public ILayoutPullParser getParser(ResourceValue layoutResource) {
        if(layoutResource == null || layoutResource.getValue() == null) {
            return null;
        }
        String path = layoutResource.getValue();
        try {
            byte[] bytes = ApkAssetRepository.readBytesForPath(frameworkZip, apkZip, path);
            if(bytes == null || !isBinaryXml(bytes)) {
                return null;
            }
            BinaryXmlParser.XmlNode root = BinaryXmlParser.parse(bytes);
            ResourceNamespace ns = layoutResource.isFramework()
                ? ResourceNamespace.ANDROID
                : ResourceNamespace.RES_AUTO;
            return new BinaryXmlPullParser(root, ns, frameworkTable, appTable);
        } catch(IOException | RuntimeException e) {
            return null;
        }
    }

    @Override
    public AdapterBinding getAdapterBinding(Object viewObject, Map<String, String> attributes) {
        return null;
    }

    @Override
    public ActionBarCallback getActionBarCallback() {
        return new ActionBarCallback();
    }

    @Override
    public String getApplicationId() {
        return appPackageName;
    }

    @Override
    public String getResourcePackage() {
        return appPackageName;
    }

    @Override
    public boolean hasAndroidXAppCompat() {
        return appTable != null && appTable.getIdentifier("Theme.AppCompat", "style") != 0;
    }

    @Override
    public boolean isResourceNamespacingRequired() {
        return false;
    }

    @Override
    public XmlPullParser createXmlParserForPsiFile(String file) {
        return createXmlParserForFile(file);
    }

    @Override
    public XmlPullParser createXmlParserForFile(String file) {
        if(file == null || file.length() < 1) {
            return null;
        }
        try {
            byte[] bytes = ApkAssetRepository.readBytesForPath(frameworkZip, apkZip, file);
            if(bytes == null) {
                return null;
            }
            if(isBinaryXml(bytes)) {
                boolean isFw = file.startsWith("framework:");
                BinaryXmlParser.XmlNode root = BinaryXmlParser.parse(bytes);
                return new BinaryXmlPullParser(
                    root,
                    isFw ? ResourceNamespace.ANDROID : ResourceNamespace.RES_AUTO,
                    frameworkTable,
                    appTable);
            }
            KXmlParser parser = new KXmlParser();
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
            parser.setInput(new ByteArrayInputStream(bytes), "UTF-8");
            return parser;
        } catch(Exception e) {
            return null;
        }
    }

    @Override
    public XmlPullParser createXmlParser() {
        KXmlParser parser = new KXmlParser();
        try {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
        } catch(Exception ignored) {
        }
        return parser;
    }

    private static boolean isBinaryXml(byte[] bytes) {
        return bytes.length >= 4 && bytes[0] == 0x03 && bytes[1] == 0x00;
    }
}
