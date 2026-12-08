package mapk.apk;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

public final class BinaryXmlParser {
    private static final int RES_STRING_POOL_TYPE = 0x0001;
    private static final int RES_XML_TYPE = 0x0003;
    private static final int RES_XML_START_ELEMENT_TYPE = 0x0102;
    private static final int RES_XML_END_ELEMENT_TYPE = 0x0103;
    private static final int RES_XML_RESOURCE_MAP_TYPE = 0x0180;

    public static final int TYPE_NULL = 0x00;
    public static final int TYPE_REFERENCE = 0x01;
    public static final int TYPE_ATTRIBUTE = 0x02;
    public static final int TYPE_STRING = 0x03;
    public static final int TYPE_FLOAT = 0x04;
    public static final int TYPE_DIMENSION = 0x05;
    public static final int TYPE_FRACTION = 0x06;
    public static final int TYPE_INT_DEC = 0x10;
    public static final int TYPE_INT_HEX = 0x11;
    public static final int TYPE_INT_BOOLEAN = 0x12;
    public static final int TYPE_FIRST_COLOR_INT = 0x1C;
    public static final int TYPE_LAST_COLOR_INT = 0x1F;

    public static final class XmlAttribute {
        public final String namespace;
        public final String name;
        public final int resourceId;
        public final String rawString;
        public final int valueType;
        public final int valueData;

        public XmlAttribute(String namespace, String name, int resourceId, String rawString, int valueType, int valueData) {
            this.namespace = namespace;
            this.name = name;
            this.resourceId = resourceId;
            this.rawString = rawString;
            this.valueType = valueType;
            this.valueData = valueData;
        }
    }

    public static final class XmlNode {
        public final String namespace;
        public final String tag;
        public final List<XmlAttribute> attributes = new ArrayList<>();
        public final List<XmlNode> children = new ArrayList<>();

        public XmlNode(String namespace, String tag) {
            this.namespace = namespace;
            this.tag = tag;
        }

        public XmlAttribute getAttribute(String name) {
            for(XmlAttribute attr : attributes) {
                if(name.equals(attr.name)) {
                    return attr;
                }
            }
            return null;
        }

        public String getAttributeString(String name, ResourceTable table) {
            XmlAttribute attr = getAttribute(name);
            if(attr == null) {
                return null;
            }
            if(attr.rawString != null) {
                return attr.rawString;
            }
            if(attr.valueType == TYPE_REFERENCE && table != null) {
                String resolved = table.getString(attr.valueData);
                if(resolved != null) {
                    return resolved;
                }
            }
            if(attr.valueType == TYPE_INT_BOOLEAN) {
                return attr.valueData != 0 ? "true" : "false";
            }
            if(attr.valueType == TYPE_INT_DEC) {
                return Integer.toString(attr.valueData);
            }
            if(attr.valueType == TYPE_INT_HEX) {
                return "0x" + Integer.toHexString(attr.valueData);
            }
            if(attr.valueType == TYPE_FLOAT) {
                return Float.toString(Float.intBitsToFloat(attr.valueData));
            }
            return null;
        }
    }

    public static XmlNode parse(byte[] data) {
        if(data == null || data.length < 8) {
            throw new IllegalArgumentException("Empty or invalid binary XML");
        }
        ByteBuffer buf = StringPool.wrapLittleEndian(data);
        int rootType = buf.getShort(0) & 0xFFFF;
        if(rootType != RES_XML_TYPE) {
            throw new IllegalArgumentException("Unexpected binary XML chunk type: 0x" + Integer.toHexString(rootType));
        }

        int rootHeaderSize = buf.getShort(2) & 0xFFFF;
        int rootSize = Math.min(buf.getInt(4), data.length);
        int pos = rootHeaderSize;

        StringPool pool = null;
        int[] resourceMap = new int[0];
        Deque<XmlNode> stack = new ArrayDeque<>();
        XmlNode rootNode = null;

        while(pos + 8 <= rootSize) {
            int chunkType = buf.getShort(pos) & 0xFFFF;
            int chunkHeaderSize = buf.getShort(pos + 2) & 0xFFFF;
            int chunkSize = buf.getInt(pos + 4);
            if(chunkSize < 8 || pos + chunkSize > rootSize) {
                break;
            }

            switch(chunkType) {
                case RES_STRING_POOL_TYPE:
                    pool = StringPool.parse(buf, pos);
                    break;
                case RES_XML_RESOURCE_MAP_TYPE: {
                    int count = (chunkSize - chunkHeaderSize) / 4;
                    resourceMap = new int[Math.max(0, count)];
                    for(int i = 0; i < count; i++) {
                        resourceMap[i] = buf.getInt(pos + chunkHeaderSize + i * 4);
                    }
                    break;
                }
                case RES_XML_START_ELEMENT_TYPE: {
                    int body = pos + chunkHeaderSize;
                    int nsIdx = buf.getInt(body);
                    int nameIdx = buf.getInt(body + 4);
                    int attrStart = buf.getShort(body + 8) & 0xFFFF;
                    int attrSize = buf.getShort(body + 10) & 0xFFFF;
                    int attrCount = buf.getShort(body + 12) & 0xFFFF;

                    String ns = pool != null ? pool.get(nsIdx) : null;
                    String tag = pool != null ? pool.get(nameIdx) : "";
                    XmlNode node = new XmlNode(ns, tag != null ? tag : "");

                    int attrsBase = body + attrStart;
                    for(int i = 0; i < attrCount; i++) {
                        int a = attrsBase + i * attrSize;
                        if(a + 20 > pos + chunkSize) {
                            break;
                        }
                        int aNsIdx = buf.getInt(a);
                        int aNameIdx = buf.getInt(a + 4);
                        int aRawIdx = buf.getInt(a + 8);
                        int valType = buf.get(a + 15) & 0xFF;
                        int valData = buf.getInt(a + 16);

                        String aNs = pool != null ? pool.get(aNsIdx) : null;
                        String aName = pool != null ? pool.get(aNameIdx) : null;
                        int resId = (aNameIdx >= 0 && aNameIdx < resourceMap.length) ? resourceMap[aNameIdx] : 0;
                        String raw = (aRawIdx >= 0 && pool != null) ? pool.get(aRawIdx) : null;
                        if(raw == null && valType == TYPE_STRING && pool != null) {
                            raw = pool.get(valData);
                        }
                        node.attributes.add(new XmlAttribute(aNs, aName, resId, raw, valType, valData));
                    }

                    if(!stack.isEmpty()) {
                        stack.peek().children.add(node);
                    } else {
                        rootNode = node;
                    }
                    stack.push(node);
                    break;
                }
                case RES_XML_END_ELEMENT_TYPE:
                    if(!stack.isEmpty()) {
                        stack.pop();
                    }
                    break;
                default:
                    //skip unknown chunks
                    break;
            }
            pos += chunkSize;
        }
        return rootNode;
    }
}
