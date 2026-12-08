package mapk.layoutlib;

import com.android.ide.common.rendering.api.ILayoutPullParser;
import com.android.ide.common.rendering.api.ResourceNamespace;
import mapk.apk.BinaryXmlParser;
import mapk.apk.ResourceTable;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import org.xmlpull.v1.XmlPullParserException;

final class BinaryXmlPullParser implements ILayoutPullParser {
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final String AUTO_NS = "http://schemas.android.com/apk/res-auto";
    private static final String RES_NS_PREFIX = "http://schemas.android.com/apk/res/";

    private static final class Event {
        final int type;
        final BinaryXmlParser.XmlNode node;
        final int depth;

        Event(int type, BinaryXmlParser.XmlNode node, int depth) {
            this.type = type;
            this.node = node;
            this.depth = depth;
        }
    }

    private final List<Event> events = new ArrayList<>();
    private final ResourceNamespace layoutNamespace;
    private final ResourceTable frameworkTable;
    private final ResourceTable appTable;
    private int cursor = 0;

    BinaryXmlPullParser(BinaryXmlParser.XmlNode root, ResourceNamespace layoutNamespace,
            ResourceTable frameworkTable, ResourceTable appTable) {
        this.layoutNamespace = layoutNamespace != null ? layoutNamespace : ResourceNamespace.RES_AUTO;
        this.frameworkTable = frameworkTable;
        this.appTable = appTable;
        events.add(new Event(START_DOCUMENT, null, 0));
        if(root != null) {
            flatten(root, 1);
        }
        events.add(new Event(END_DOCUMENT, null, 0));
    }

    static BinaryXmlPullParser createDummyFrameLayout(ResourceTable frameworkTable, ResourceTable appTable) {
        BinaryXmlParser.XmlNode root = new BinaryXmlParser.XmlNode(null, "FrameLayout");
        root.attributes.add(new BinaryXmlParser.XmlAttribute(
            ANDROID_NS, "layout_width", 0x010100f4, null, BinaryXmlParser.TYPE_INT_DEC, -1));
        root.attributes.add(new BinaryXmlParser.XmlAttribute(
            ANDROID_NS, "layout_height", 0x010100f5, null, BinaryXmlParser.TYPE_INT_DEC, -1));
        return new BinaryXmlPullParser(root, ResourceNamespace.RES_AUTO, frameworkTable, appTable);
    }

    private void flatten(BinaryXmlParser.XmlNode node, int depth) {
        events.add(new Event(START_TAG, node, depth));
        for(BinaryXmlParser.XmlNode child : node.children) {
            flatten(child, depth + 1);
        }
        events.add(new Event(END_TAG, node, depth));
    }

    private Event current() {
        return events.get(cursor);
    }

    @Override
    public Object getViewCookie() {
        Event ev = current();
        return ev.node;
    }

    @Override
    public ResourceNamespace getLayoutNamespace() {
        return layoutNamespace;
    }

    @Override
    public void setFeature(String name, boolean state) throws XmlPullParserException {
        if(FEATURE_PROCESS_NAMESPACES.equals(name) && state) {
            return;
        }
        if(!state) {
            return;
        }
        throw new XmlPullParserException("Unsupported feature: " + name);
    }

    @Override
    public boolean getFeature(String name) {
        return FEATURE_PROCESS_NAMESPACES.equals(name);
    }

    @Override
    public void setProperty(String name, Object value) throws XmlPullParserException {
        throw new XmlPullParserException("Unsupported property: " + name);
    }

    @Override
    public Object getProperty(String name) {
        return null;
    }

    @Override
    public void setInput(Reader in) throws XmlPullParserException {
        throw new XmlPullParserException("BinaryXmlPullParser does not accept Reader input");
    }

    @Override
    public void setInput(InputStream inputStream, String inputEncoding) throws XmlPullParserException {
        throw new XmlPullParserException("BinaryXmlPullParser does not accept InputStream input");
    }

    @Override
    public String getInputEncoding() {
        return "UTF-8";
    }

    @Override
    public void defineEntityReplacementText(String entityName, String replacementText) throws XmlPullParserException {
        throw new XmlPullParserException("Unsupported entity replacement");
    }

    @Override
    public int getNamespaceCount(int depth) {
        return depth >= 1 ? 2 : 0;
    }

    @Override
    public String getNamespacePrefix(int pos) {
        if(pos == 0) {
            return "android";
        }
        if(pos == 1) {
            return "app";
        }
        return null;
    }

    @Override
    public String getNamespaceUri(int pos) {
        if(pos == 0) {
            return ANDROID_NS;
        }
        if(pos == 1) {
            return AUTO_NS;
        }
        return null;
    }

    @Override
    public String getNamespace(String prefix) {
        if("android".equals(prefix)) {
            return ANDROID_NS;
        }
        if("app".equals(prefix)) {
            return AUTO_NS;
        }
        return null;
    }

    @Override
    public int getDepth() {
        return current().depth;
    }

    @Override
    public String getPositionDescription() {
        Event ev = current();
        String name = ev.node != null ? ev.node.tag : "";
        return "BinaryXML event=" + ev.type + " depth=" + ev.depth + " tag=" + name;
    }

    @Override
    public int getLineNumber() {
        return -1;
    }

    @Override
    public int getColumnNumber() {
        return -1;
    }

    @Override
    public boolean isWhitespace() {
        return true;
    }

    @Override
    public String getText() {
        return "";
    }

    @Override
    public char[] getTextCharacters(int[] holderForStartAndLength) {
        holderForStartAndLength[0] = 0;
        holderForStartAndLength[1] = 0;
        return new char[0];
    }

    @Override
    public String getNamespace() {
        Event ev = current();
        if(ev.type != START_TAG && ev.type != END_TAG) {
            return null;
        }
        return ev.node.namespace != null ? ev.node.namespace : "";
    }

    @Override
    public String getName() {
        Event ev = current();
        if(ev.type != START_TAG && ev.type != END_TAG) {
            return null;
        }
        return ev.node.tag;
    }

    @Override
    public String getPrefix() {
        return null;
    }

    @Override
    public boolean isEmptyElementTag() {
        Event ev = current();
        return ev.type == START_TAG && ev.node.children.isEmpty();
    }

    @Override
    public int getAttributeCount() {
        Event ev = current();
        if(ev.type != START_TAG) {
            return -1;
        }
        return ev.node.attributes.size();
    }

    @Override
    public String getAttributeNamespace(int index) {
        BinaryXmlParser.XmlAttribute attr = current().node.attributes.get(index);
        if(attr.namespace == null || attr.namespace.isEmpty()) {
            return "";
        }
        if(ANDROID_NS.equals(attr.namespace)) {
            return ANDROID_NS;
        }
        if(AUTO_NS.equals(attr.namespace) || attr.namespace.startsWith(RES_NS_PREFIX)) {
            return AUTO_NS;
        }
        return attr.namespace;
    }

    @Override
    public String getAttributeName(int index) {
        BinaryXmlParser.XmlAttribute attr = current().node.attributes.get(index);
        return attr.name != null ? attr.name : "";
    }

    @Override
    public String getAttributePrefix(int index) {
        String ns = getAttributeNamespace(index);
        if(ANDROID_NS.equals(ns)) {
            return "android";
        }
        if(AUTO_NS.equals(ns)) {
            return "app";
        }
        return null;
    }

    @Override
    public String getAttributeType(int index) {
        return "CDATA";
    }

    @Override
    public boolean isAttributeDefault(int index) {
        return false;
    }

    @Override
    public String getAttributeValue(int index) {
        BinaryXmlParser.XmlAttribute attr = current().node.attributes.get(index);
        if(attr.valueType == BinaryXmlParser.TYPE_STRING && attr.rawString != null) {
            return attr.rawString;
        }
        boolean isFw = ResourceNamespace.ANDROID.equals(layoutNamespace);
        return ResourceValueFormatter.formatValue(
            attr.valueType, attr.valueData, attr.rawString, frameworkTable, appTable, isFw);
    }

    @Override
    public String getAttributeValue(String namespace, String name) {
        Event ev = current();
        if(ev.type != START_TAG || name == null) {
            return null;
        }
        List<BinaryXmlParser.XmlAttribute> attrs = ev.node.attributes;
        for(int i = 0; i < attrs.size(); i++) {
            if(!name.equals(getAttributeName(i))) {
                continue;
            }
            if(namespace == null || namespace.equals(getAttributeNamespace(i))) {
                return getAttributeValue(i);
            }
        }
        return null;
    }

    @Override
    public int getEventType() {
        return current().type;
    }

    @Override
    public int next() throws XmlPullParserException, IOException {
        if(cursor + 1 < events.size()) {
            cursor++;
        }
        return current().type;
    }

    @Override
    public int nextToken() throws XmlPullParserException, IOException {
        return next();
    }

    @Override
    public void require(int type, String namespace, String name) throws XmlPullParserException, IOException {
        if(type != getEventType()
                || (namespace != null && !namespace.equals(getNamespace()))
                || (name != null && !name.equals(getName()))) {
            throw new XmlPullParserException("Unexpected XML state: " + getPositionDescription());
        }
    }

    @Override
    public String nextText() throws XmlPullParserException, IOException {
        if(getEventType() != START_TAG) {
            throw new XmlPullParserException("nextText requires START_TAG");
        }
        int eventType = next();
        if(eventType == END_TAG) {
            return "";
        }
        throw new XmlPullParserException("Unexpected event in nextText: " + eventType);
    }

    @Override
    public int nextTag() throws XmlPullParserException, IOException {
        int eventType = next();
        if(eventType != START_TAG && eventType != END_TAG) {
            throw new XmlPullParserException("Expected START_TAG or END_TAG, got " + eventType);
        }
        return eventType;
    }
}
