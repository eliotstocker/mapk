package mapk.apk;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class ApkPackage implements Closeable {
    public final File apkFile;
    private final ZipFile zip;
    public final ResourceTable resources;
    public final ManifestInfo manifest;
    public final List<String> nativeLibs;
    public final List<String> dexEntries;

    private ApkPackage(File apkFile, ZipFile zip, ResourceTable resources,
            ManifestInfo manifest, List<String> nativeLibs, List<String> dexEntries) {
        this.apkFile = apkFile;
        this.zip = zip;
        this.resources = resources;
        this.manifest = manifest;
        this.nativeLibs = Collections.unmodifiableList(nativeLibs);
        this.dexEntries = Collections.unmodifiableList(dexEntries);
    }

    public static ApkPackage open(File apkFile) throws IOException {
        if(apkFile == null || !apkFile.isFile()) {
            throw new IOException("APK file not found: " + apkFile);
        }
        ZipFile zip = new ZipFile(apkFile);
        try {
            byte[] arscBytes = readEntryBytes(zip, "resources.arsc");
            ResourceTable table = arscBytes != null ? ResourceTable.parse(arscBytes) : ResourceTable.empty();

            byte[] manifestBytes = readEntryBytes(zip, "AndroidManifest.xml");
            if(manifestBytes == null) {
                throw new IOException("Missing AndroidManifest.xml in APK");
            }
            BinaryXmlParser.XmlNode manifestRoot = BinaryXmlParser.parse(manifestBytes);
            ManifestInfo manifest = ManifestInfo.parse(manifestRoot, table);

            List<String> nativeLibs = new ArrayList<>();
            List<String> dexEntries = new ArrayList<>();
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while(entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if(name.startsWith("lib/") && name.endsWith(".so")) {
                    nativeLibs.add(name);
                } else if(name.startsWith("classes") && name.endsWith(".dex") && !name.contains("/")) {
                    dexEntries.add(name);
                }
            }
            Collections.sort(dexEntries);
            Collections.sort(nativeLibs);
            return new ApkPackage(apkFile, zip, table, manifest, nativeLibs, dexEntries);
        } catch(IOException | RuntimeException e) {
            zip.close();
            throw e;
        }
    }

    public byte[] readEntry(String path) throws IOException {
        return readEntryBytes(zip, path);
    }

    public InputStream openEntry(String path) throws IOException {
        ZipEntry entry = zip.getEntry(path);
        if(entry == null) {
            throw new IOException("APK entry not found: " + path);
        }
        return zip.getInputStream(entry);
    }

    public boolean hasEntry(String path) {
        return zip.getEntry(path) != null;
    }

    public List<String> listEntries(String prefix) {
        String matchPrefix = prefix != null ? prefix : "";
        List<String> matches = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while(entries.hasMoreElements()) {
            String name = entries.nextElement().getName();
            if(name.startsWith(matchPrefix)) {
                matches.add(name);
            }
        }
        Collections.sort(matches);
        return matches;
    }

    private static byte[] readEntryBytes(ZipFile zip, String path) throws IOException {
        ZipEntry entry = zip.getEntry(path);
        if(entry == null) {
            return null;
        }
        try(InputStream in = zip.getInputStream(entry);
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while((n = in.read(buf)) > -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }
}
