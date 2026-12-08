package android.util;

import mapk.apk.BinaryXmlParser;
import mapk.apk.ResourceTable;

public interface AttributeSet {
    int getAttributeCount();
    String getAttributeName(int index);
    String getAttributeValue(int index);
    String getAttributeValue(String namespace, String name);
    int getAttributeResourceValue(String namespace, String attribute, int defaultValue);
    int getAttributeIntValue(String namespace, String attribute, int defaultValue);
    boolean getAttributeBooleanValue(String namespace, String attribute, boolean defaultValue);
    float getAttributeFloatValue(String namespace, String attribute, float defaultValue);

    final class BinaryAttributeSet implements AttributeSet {
        private final BinaryXmlParser.XmlNode node;
        private final ResourceTable table;

        public BinaryAttributeSet(BinaryXmlParser.XmlNode node, ResourceTable table) {
            this.node = node;
            this.table = table;
        }

        public BinaryXmlParser.XmlNode getXmlNode() {
            return node;
        }

        public BinaryXmlParser.XmlAttribute findAttribute(String name) {
            return node != null ? node.getAttribute(name) : null;
        }

        @Override
        public int getAttributeCount() {
            return node != null ? node.attributes.size() : 0;
        }

        @Override
        public String getAttributeName(int index) {
            return node.attributes.get(index).name;
        }

        @Override
        public String getAttributeValue(int index) {
            BinaryXmlParser.XmlAttribute attr = node.attributes.get(index);
            return node.getAttributeString(attr.name, table);
        }

        @Override
        public String getAttributeValue(String namespace, String name) {
            return node != null ? node.getAttributeString(name, table) : null;
        }

        @Override
        public int getAttributeResourceValue(String namespace, String attribute, int defaultValue) {
            BinaryXmlParser.XmlAttribute attr = findAttribute(attribute);
            if(attr != null && attr.valueType == BinaryXmlParser.TYPE_REFERENCE) {
                return attr.valueData;
            }
            return defaultValue;
        }

        @Override
        public int getAttributeIntValue(String namespace, String attribute, int defaultValue) {
            BinaryXmlParser.XmlAttribute attr = findAttribute(attribute);
            if(attr == null) {
                return defaultValue;
            }
            if(attr.valueType == BinaryXmlParser.TYPE_INT_DEC || attr.valueType == BinaryXmlParser.TYPE_INT_HEX) {
                return attr.valueData;
            }
            String s = node.getAttributeString(attribute, table);
            if(s != null) {
                try {
                    return Integer.decode(s);
                } catch(NumberFormatException e) {
                    return defaultValue;
                }
            }
            return defaultValue;
        }

        @Override
        public boolean getAttributeBooleanValue(String namespace, String attribute, boolean defaultValue) {
            BinaryXmlParser.XmlAttribute attr = findAttribute(attribute);
            if(attr == null) {
                return defaultValue;
            }
            if(attr.valueType == BinaryXmlParser.TYPE_INT_BOOLEAN) {
                return attr.valueData != 0;
            }
            String s = node.getAttributeString(attribute, table);
            return s != null ? Boolean.parseBoolean(s) : defaultValue;
        }

        @Override
        public float getAttributeFloatValue(String namespace, String attribute, float defaultValue) {
            BinaryXmlParser.XmlAttribute attr = findAttribute(attribute);
            if(attr == null) {
                return defaultValue;
            }
            if(attr.valueType == BinaryXmlParser.TYPE_FLOAT) {
                return Float.intBitsToFloat(attr.valueData);
            }
            String s = node.getAttributeString(attribute, table);
            if(s != null) {
                try {
                    return Float.parseFloat(s);
                } catch(NumberFormatException e) {
                    return defaultValue;
                }
            }
            return defaultValue;
        }
    }
}
