package org.xmlpull.v1.sax2;

import java.io.IOException;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.ContentHandler;
import org.xml.sax.DTDHandler;
import org.xml.sax.EntityResolver;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;
import org.xml.sax.SAXNotRecognizedException;
import org.xml.sax.SAXNotSupportedException;
import org.xml.sax.XMLReader;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

public class Driver implements XMLReader, Locator, Attributes {
    private final XMLReader delegate;

    public Driver() throws XmlPullParserException {
        try {
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setValidating(false);
            this.delegate = factory.newSAXParser().getXMLReader();
        } catch(Exception e) {
            throw new XmlPullParserException("Failed to create SAX XMLReader: " + e.getMessage(), null, e);
        }
    }

    public Driver(XmlPullParser pp) {
        try {
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setValidating(false);
            this.delegate = factory.newSAXParser().getXMLReader();
        } catch(Exception e) {
            throw new RuntimeException("Failed to create SAX XMLReader", e);
        }
    }

    @Override
    public boolean getFeature(String name) throws SAXNotRecognizedException, SAXNotSupportedException {
        return delegate.getFeature(name);
    }

    @Override
    public void setFeature(String name, boolean value) throws SAXNotRecognizedException, SAXNotSupportedException {
        delegate.setFeature(name, value);
    }

    @Override
    public Object getProperty(String name) throws SAXNotRecognizedException, SAXNotSupportedException {
        return delegate.getProperty(name);
    }

    @Override
    public void setProperty(String name, Object value) throws SAXNotRecognizedException, SAXNotSupportedException {
        delegate.setProperty(name, value);
    }

    @Override
    public void setEntityResolver(EntityResolver resolver) {
        delegate.setEntityResolver(resolver);
    }

    @Override
    public EntityResolver getEntityResolver() {
        return delegate.getEntityResolver();
    }

    @Override
    public void setDTDHandler(DTDHandler handler) {
        delegate.setDTDHandler(handler);
    }

    @Override
    public DTDHandler getDTDHandler() {
        return delegate.getDTDHandler();
    }

    @Override
    public void setContentHandler(ContentHandler handler) {
        delegate.setContentHandler(handler);
    }

    @Override
    public ContentHandler getContentHandler() {
        return delegate.getContentHandler();
    }

    @Override
    public void setErrorHandler(ErrorHandler handler) {
        delegate.setErrorHandler(handler);
    }

    @Override
    public ErrorHandler getErrorHandler() {
        return delegate.getErrorHandler();
    }

    @Override
    public void parse(InputSource input) throws IOException, SAXException {
        delegate.parse(input);
    }

    @Override
    public void parse(String systemId) throws IOException, SAXException {
        delegate.parse(systemId);
    }

    @Override
    public String getPublicId() {
        return null;
    }

    @Override
    public String getSystemId() {
        return null;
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
    public int getLength() {
        return 0;
    }

    @Override
    public String getURI(int index) {
        return null;
    }

    @Override
    public String getLocalName(int index) {
        return null;
    }

    @Override
    public String getQName(int index) {
        return null;
    }

    @Override
    public String getType(int index) {
        return null;
    }

    @Override
    public String getValue(int index) {
        return null;
    }

    @Override
    public int getIndex(String uri, String localName) {
        return -1;
    }

    @Override
    public int getIndex(String qName) {
        return -1;
    }

    @Override
    public String getType(String uri, String localName) {
        return null;
    }

    @Override
    public String getType(String qName) {
        return null;
    }

    @Override
    public String getValue(String uri, String localName) {
        return null;
    }

    @Override
    public String getValue(String qName) {
        return null;
    }
}
