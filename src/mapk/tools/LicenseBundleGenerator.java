package mapk.tools;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class LicenseBundleGenerator {
    private static final String ASM_BSD_LICENSE =
        "ASM: a very small and fast Java bytecode manipulation framework\n"
        + "Copyright (c) 2000-2011 INRIA, France Telecom\n"
        + "All rights reserved.\n\n"
        + "Redistribution and use in source and binary forms, with or without\n"
        + "modification, are permitted provided that the following conditions\n"
        + "are met:\n"
        + "1. Redistributions of source code must retain the above copyright\n"
        + "   notice, this list of conditions and the following disclaimer.\n"
        + "2. Redistributions in binary form must reproduce the above copyright\n"
        + "   notice, this list of conditions and the following disclaimer in the\n"
        + "   documentation and/or other materials provided with the distribution.\n"
        + "3. Neither the name of the copyright holders nor the names of its\n"
        + "   contributors may be used to endorse or promote products derived from\n"
        + "   this software without specific prior written permission.\n\n"
        + "THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS \"AS IS\"\n"
        + "AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE\n"
        + "IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE\n"
        + "ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE\n"
        + "LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR\n"
        + "CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF\n"
        + "SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS\n"
        + "INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN\n"
        + "CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)\n"
        + "ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF\n"
        + "THE POSSIBILITY OF SUCH DAMAGE.\n";

    private static final String KXML2_LICENSE =
        "Copyright (c) 2002,2003, Stefan Haustein, Oberhausen, Rhld., Germany\n\n"
        + "Permission is hereby granted, free of charge, to any person obtaining a copy\n"
        + "of this software and associated documentation files (the \"Software\"), to deal\n"
        + "in the Software without restriction, including without limitation the rights\n"
        + "to use, copy, modify, merge, publish, distribute, sublicense, and/or sell\n"
        + "copies of the Software, and to permit persons to whom the Software is\n"
        + "furnished to do so, subject to the following conditions:\n\n"
        + "The above copyright notice and this permission notice shall be included in\n"
        + "all copies or substantial portions of the Software.\n\n"
        + "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR\n"
        + "IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,\n"
        + "FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE\n"
        + "AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER\n"
        + "LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,\n"
        + "OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN\n"
        + "THE SOFTWARE.\n";

    private static final String SIL_OFL_1_1 =
        "SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007\n\n"
        + "PREAMBLE\n"
        + "The goals of the Open Font License (OFL) are to stimulate worldwide\n"
        + "development of collaborative font projects, to support the font creation\n"
        + "efforts of academic and linguistic communities, and to provide a free and\n"
        + "open framework in which fonts may be shared and improved in partnership\n"
        + "with others.\n\n"
        + "The OFL allows the licensed fonts to be used, studied, modified and\n"
        + "redistributed freely as long as they are not sold by themselves. The\n"
        + "fonts, including any derivative works, can be bundled, embedded,\n"
        + "redistributed and/or sold with any software provided that any reserved\n"
        + "names are not used by derivative works. The fonts and derivatives,\n"
        + "however, cannot be released under any other type of license. The\n"
        + "requirement for fonts to remain under this license does not apply\n"
        + "to any document created using the fonts or their derivatives.\n\n"
        + "PERMISSION & CONDITIONS\n"
        + "Permission is hereby granted, free of charge, to any person obtaining\n"
        + "a copy of the Font Software, to use, study, copy, merge, embed, modify,\n"
        + "redistribute, and sell modified and unmodified copies of the Font\n"
        + "Software, subject to the following conditions:\n\n"
        + "1) Neither the Font Software nor any of its individual components,\n"
        + "in Original or Modified Versions, may be sold by itself.\n\n"
        + "2) Original or Modified Versions of the Font Software may be bundled,\n"
        + "redistributed and/or sold with any software, provided that each copy\n"
        + "contains the above copyright notice and this license. These can be\n"
        + "included either as stand-alone text files, human-readable headers or\n"
        + "in the appropriate machine-readable metadata fields within text or\n"
        + "binary files as long as those fields can be easily viewed by the user.\n\n"
        + "3) No Modified Version of the Font Software may use the Reserved Font\n"
        + "Name(s) unless explicit written permission is granted by the corresponding\n"
        + "Copyright Holder. This restriction only applies to the primary font name as\n"
        + "presented to the users.\n\n"
        + "4) The name(s) of the Copyright Holder(s) or the Author(s) of the Font\n"
        + "Software shall not be used to promote, endorse or advertise any\n"
        + "Modified Version, except to acknowledge the contribution(s) of the\n"
        + "Copyright Holder(s) and the Author(s) or with their explicit written\n"
        + "permission.\n\n"
        + "5) The Font Software, modified or unmodified, in part or in whole,\n"
        + "must be distributed entirely under this license, and must not be\n"
        + "distributed under any other license. The requirement for fonts to\n"
        + "remain under this license does not apply to any document created\n"
        + "using the Font Software.\n\n"
        + "TERMINATION\n"
        + "This license becomes null and void if any of the above conditions are\n"
        + "not met.\n\n"
        + "DISCLAIMER\n"
        + "THE FONT SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND,\n"
        + "EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO ANY WARRANTIES OF\n"
        + "MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT\n"
        + "OF COPYRIGHT, PATENT, TRADEMARK, OR OTHER RIGHT. IN NO EVENT SHALL THE\n"
        + "COPYRIGHT HOLDER BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,\n"
        + "INCLUDING ANY GENERAL, SPECIAL, INDIRECT, INCIDENTAL, SPECIAL, OR\n"
        + "CONSEQUENTIAL DAMAGES, WHETHER IN AN ACTION OF CONTRACT, TORT OR\n"
        + "OTHERWISE, ARISING FROM, OUT OF THE USE OR INABILITY TO USE THE FONT\n"
        + "SOFTWARE OR FROM OTHER DEALINGS IN THE FONT SOFTWARE.\n";

    private static final class Component {
        final String name;
        final String version;
        final String license;
        final String url;
        final String sourceUrl;
        final String notes;
        final List<String> files;

        Component(String name, String version, String license, String url, String sourceUrl,
                String notes, List<String> files) {
            this.name = name;
            this.version = version;
            this.license = license;
            this.url = url;
            this.sourceUrl = sourceUrl;
            this.notes = notes;
            this.files = files;
        }
    }

    private LicenseBundleGenerator() {
    }

    public static void main(String[] args) throws Exception {
        if(args.length < 2) {
            System.err.println("Usage: LicenseBundleGenerator <projectRoot> <outDir> [temurinRelease] [aospVer] [layoutlibVer]");
            System.exit(1);
        }
        File root = new File(args[0]);
        File outDir = new File(args[1]);
        String temurinRelease = args.length > 2 ? args[2] : "jdk-21.0.13.1+2";
        String aospVer = args.length > 3 ? args[3] : "17-robolectric-16653203";
        String layoutlibVer = args.length > 4 ? args[4] : "17.0.4";
        generate(root, outDir, temurinRelease, aospVer, layoutlibVer);
    }

    public static void generate(File root, File outDir, String temurinRelease,
            String aospVer, String layoutlibVer) throws IOException {
        deleteTree(outDir);
        outDir.mkdirs();

        //extract standard Apache 2.0 text from dex-translator or guava
        String apacheText = readZipText(new File(root, "libs/dex2jar/dex-translator-v2.4.jar"), "META-INF/LICENSE.txt");
        if(apacheText == null) {
            apacheText = readZipText(new File(root, "libs/layoutlib/guava-33.4.0-jre.jar"), "META-INF/LICENSE");
        }
        if(apacheText != null) {
            writeUtf8(new File(outDir, "apache-2.0.txt"), apacheText);
        }

        //OpenJDK (bundled JRE) legal notices
        File jreDir = new File(root, "libs/jre");
        if(!jreDir.isDirectory()) {
            jreDir = new File(root, "libs/jdk/Contents/Home");
        }
        String jdkVersion = readJdkVersion(jreDir, temurinRelease);
        String jdkSourceRepo = readJdkProperty(jreDir, "SOURCE_REPO", "https://github.com/adoptium/jdk21u.git");
        String encodedTag = temurinRelease.replace("+", "%2B");
        String temurinReleaseUrl = "https://github.com/adoptium/temurin21-binaries/releases/tag/" + encodedTag;
        String temurinSourceUrl = temurinReleaseUrl + " (" + jdkSourceRepo + ")";

        List<String> jdkFiles = new ArrayList<>();
        File jdkOutDir = new File(outDir, "openjdk");
        jdkOutDir.mkdirs();
        File jreLegalBase = new File(jreDir, "legal/java.base");
        copyIfExists(new File(jreLegalBase, "LICENSE"), new File(jdkOutDir, "LICENSE"), "openjdk/LICENSE", jdkFiles);
        copyIfExists(new File(jreLegalBase, "ASSEMBLY_EXCEPTION"),
            new File(jdkOutDir, "ASSEMBLY_EXCEPTION"), "openjdk/ASSEMBLY_EXCEPTION", jdkFiles);
        copyIfExists(new File(jreLegalBase, "ADDITIONAL_LICENSE_INFO"),
            new File(jdkOutDir, "ADDITIONAL_LICENSE_INFO"), "openjdk/ADDITIONAL_LICENSE_INFO", jdkFiles);
        String jreModuleNotices = collectJreModuleNotices(new File(jreDir, "legal"));
        if(jreModuleNotices.length() > 0) {
            writeUtf8(new File(jdkOutDir, "THIRD_PARTY_NOTICES.txt"), jreModuleNotices);
            jdkFiles.add("openjdk/THIRD_PARTY_NOTICES.txt");
        }

        //layoutlib native + ICU licenses
        List<String> layoutlibFiles = new ArrayList<>();
        File llOutDir = new File(outDir, "layoutlib");
        llOutDir.mkdirs();
        File llLicRoot = new File(root, "libs/layoutlib/runtime/licenses");
        copyIfExists(new File(llLicRoot, "mac/layoutlib_jni.dylib.txt"),
            new File(llOutDir, "layoutlib_jni.dylib.txt"), "layoutlib/layoutlib_jni.dylib.txt", layoutlibFiles);
        copyIfExists(new File(llLicRoot, "mac/libandroid_runtime.dylib.txt"),
            new File(llOutDir, "libandroid_runtime.dylib.txt"), "layoutlib/libandroid_runtime.dylib.txt", layoutlibFiles);
        copyIfExists(new File(llLicRoot, "icu/icudt78l.dat.txt"),
            new File(llOutDir, "icudt78l.dat.txt"), "layoutlib/icudt78l.dat.txt", layoutlibFiles);
        String llApiNotice = readZipText(new File(root, "libs/layoutlib/layoutlib-api-32.5.3.jar"), "NOTICE");
        if(llApiNotice != null) {
            writeUtf8(new File(llOutDir, "layoutlib-api-NOTICE.txt"), llApiNotice);
            layoutlibFiles.add("layoutlib/layoutlib-api-NOTICE.txt");
        }

        //dex2jar notice
        List<String> d2jFiles = new ArrayList<>();
        String d2jNotice = readZipText(new File(root, "libs/dex2jar/dex-translator-v2.4.jar"), "META-INF/NOTICE.txt");
        if(d2jNotice != null) {
            writeUtf8(new File(outDir, "dex2jar-notice.txt"), d2jNotice);
            d2jFiles.add("dex2jar-notice.txt");
        }
        if(apacheText != null) {
            d2jFiles.add("apache-2.0.txt");
        }

        //ASM, kXML 2, sqlite-jdbc, Noto fonts
        writeUtf8(new File(outDir, "asm-license.txt"), ASM_BSD_LICENSE);
        writeUtf8(new File(outDir, "kxml2-license.txt"), KXML2_LICENSE);
        writeUtf8(new File(outDir, "noto-fonts-ofl.txt"), SIL_OFL_1_1);

        List<String> sqliteFiles = new ArrayList<>();
        String sqliteLic = readZipText(new File(root, "libs/sqlite-jdbc.jar"),
            "META-INF/maven/org.xerial/sqlite-jdbc/LICENSE");
        String sqliteZentus = readZipText(new File(root, "libs/sqlite-jdbc.jar"),
            "META-INF/maven/org.xerial/sqlite-jdbc/LICENSE.zentus");
        if(sqliteLic != null) {
            writeUtf8(new File(outDir, "sqlite-jdbc-license.txt"), sqliteLic);
            sqliteFiles.add("sqlite-jdbc-license.txt");
        }
        if(sqliteZentus != null) {
            writeUtf8(new File(outDir, "sqlite-jdbc-zentus.txt"), sqliteZentus);
            sqliteFiles.add("sqlite-jdbc-zentus.txt");
        }
        if(sqliteFiles.size() < 1 && apacheText != null) {
            sqliteFiles.add("apache-2.0.txt");
        }

        List<String> aospFiles = apacheText != null ? Collections.singletonList("apache-2.0.txt") : Collections.emptyList();
        List<String> fontFiles = new ArrayList<>();
        fontFiles.add("noto-fonts-ofl.txt");
        if(apacheText != null) {
            fontFiles.add("apache-2.0.txt");
        }

        List<Component> components = Arrays.asList(
            new Component(
                "Eclipse Temurin OpenJDK 21",
                jdkVersion,
                "GPLv2 with Classpath Exception",
                temurinReleaseUrl,
                temurinSourceUrl,
                "Bundled as a jlink custom runtime image. Unmodified upstream Eclipse Temurin binaries; full corresponding source code is published at the Eclipse Adoptium release page and jdk21u repository linked above.",
                jdkFiles
            ),
            new Component(
                "Android Framework Resources & Stubs (AOSP)",
                aospVer,
                "Apache License 2.0",
                "https://source.android.com/",
                "https://repo1.maven.org/maven2/org/robolectric/android-all/" + aospVer + "/",
                "Derived from AOSP via org.robolectric:android-all (Apache 2.0). Framework resources (resources.arsc and res/) are packaged into libs/framework-res.jar, and stripped fallback API stubs are generated into build/android-stubs.jar at build time.",
                aospFiles
            ),
            new Component(
                "Android Layoutlib & Skia/HWUI Native Runtime",
                layoutlibVer,
                "Apache License 2.0 & Permissive Native Licenses",
                "https://android.googlesource.com/platform/frameworks/layoutlib/",
                "https://dl.google.com/dl/android/maven2/com/android/tools/layoutlib/",
                "Includes layoutlib, layoutlib-api, common, annotations, ICU data, and native macOS arm64 Skia/HWUI/FreeType/HarfBuzz libraries. Modified at build time by mAPK's LayoutlibPatcher (bytecode overrides in build/layoutlib-classes) for runtime execution.",
                layoutlibFiles
            ),
            new Component(
                "Android System Fonts (Noto & Roboto)",
                layoutlibVer,
                "SIL Open Font License 1.1 & Apache License 2.0",
                "https://fonts.google.com/noto",
                "https://dl.google.com/dl/android/maven2/com/android/tools/layoutlib/layoutlib-resources/",
                "System font families bundled from layoutlib-resources for faithful Android text rendering.",
                fontFiles
            ),
            new Component(
                "dex2jar",
                "v2.4",
                "Apache License 2.0",
                "https://github.com/pxb1988/dex2jar",
                "https://github.com/pxb1988/dex2jar/releases/tag/v2.4",
                "Translates Android DEX bytecode to JVM class files. Modified at build time by mAPK's LayoutlibPatcher (IR2JConverter primitive zero-comparison guard fix).",
                d2jFiles
            ),
            new Component(
                "OW2 ASM",
                "9.5",
                "BSD 3-Clause License",
                "https://asm.ow2.io/",
                "https://gitlab.ow2.org/asm/asm",
                "Bytecode analysis and StackMapTable frame recomputation for translated DEX classes.",
                Collections.singletonList("asm-license.txt")
            ),
            new Component(
                "SQLite JDBC (Xerial) & SQLite",
                "3.46.1.3",
                "Apache License 2.0 & Public Domain",
                "https://github.com/xerial/sqlite-jdbc",
                "https://github.com/xerial/sqlite-jdbc/releases/tag/3.46.1.3",
                "Provides Android SQLiteDatabase and AndroidX Room database backing.",
                sqliteFiles
            ),
            new Component(
                "Google Guava & FailureAccess",
                "33.4.0-jre / 1.0.2",
                "Apache License 2.0",
                "https://github.com/google/guava",
                "https://github.com/google/guava/releases/tag/v33.4.0",
                "Required runtime dependency of Android Layoutlib.",
                aospFiles
            ),
            new Component(
                "kXML 2",
                "2.3.0",
                "MIT License",
                "https://github.com/stefanhaustein/kxml2",
                "https://repo1.maven.org/maven2/net/sf/kxml/kxml2/2.3.0/",
                "XML pull parser runtime dependency of Android Layoutlib.",
                Collections.singletonList("kxml2-license.txt")
            )
        );

        writeManifestJson(new File(outDir, "manifest.json"), components);
        writeSummaryNotice(new File(outDir, "NOTICE.txt"), components);
        System.out.println("Generated third-party license bundle (" + components.size() + " components) -> " + outDir.getPath());
    }

    private static void writeManifestJson(File outFile, List<Component> components) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"components\": [\n");
        for(int i = 0; i < components.size(); i++) {
            Component c = components.get(i);
            sb.append("    {\n");
            sb.append("      \"name\": \"").append(escapeJson(c.name)).append("\",\n");
            sb.append("      \"version\": \"").append(escapeJson(c.version)).append("\",\n");
            sb.append("      \"license\": \"").append(escapeJson(c.license)).append("\",\n");
            sb.append("      \"url\": \"").append(escapeJson(c.url)).append("\",\n");
            sb.append("      \"sourceUrl\": \"").append(escapeJson(c.sourceUrl)).append("\",\n");
            sb.append("      \"notes\": \"").append(escapeJson(c.notes)).append("\",\n");
            sb.append("      \"files\": [");
            for(int j = 0; j < c.files.size(); j++) {
                if(j > 0) {
                    sb.append(", ");
                }
                sb.append("\"").append(escapeJson(c.files.get(j))).append("\"");
            }
            sb.append("]\n");
            sb.append("    }");
            if(i + 1 < components.size()) {
                sb.append(",");
            }
            sb.append("\n");
        }
        sb.append("  ]\n}\n");
        writeUtf8(outFile, sb.toString());
    }

    private static void writeSummaryNotice(File outFile, List<Component> components) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("mAPK Third-Party Open Source Software Notices\n");
        sb.append("=============================================\n\n");
        sb.append("mAPK bundles the following third-party open source components.\n");
        sb.append("Full license and notice texts are located alongside this file.\n\n");
        for(Component c : components) {
            sb.append("- ").append(c.name).append(" (").append(c.version).append(")\n");
            sb.append("  License: ").append(c.license).append("\n");
            sb.append("  Homepage: ").append(c.url).append("\n");
            if(c.sourceUrl != null && c.sourceUrl.length() > 0) {
                sb.append("  Source: ").append(c.sourceUrl).append("\n");
            }
            if(c.notes != null && c.notes.length() > 0) {
                sb.append("  Notes: ").append(c.notes).append("\n");
            }
            if(c.files.size() > 0) {
                sb.append("  License files: ").append(String.join(", ", c.files)).append("\n");
            }
            sb.append("\n");
        }
        writeUtf8(outFile, sb.toString());
    }

    private static String collectJreModuleNotices(File legalRoot) throws IOException {
        if(!legalRoot.isDirectory()) {
            return "";
        }
        File[] modules = legalRoot.listFiles(File::isDirectory);
        if(modules == null || modules.length < 1) {
            return "";
        }
        Arrays.sort(modules);
        StringBuilder sb = new StringBuilder();
        for(File mod : modules) {
            File[] files = mod.listFiles(File::isFile);
            if(files == null || files.length < 1) {
                continue;
            }
            Arrays.sort(files);
            for(File f : files) {
                String n = f.getName();
                if("LICENSE".equals(n) || "ASSEMBLY_EXCEPTION".equals(n) || "ADDITIONAL_LICENSE_INFO".equals(n)) {
                    continue;
                }
                sb.append("------------------------------------------------------------\n");
                sb.append("Module: ").append(mod.getName()).append(" / ").append(n).append("\n");
                sb.append("------------------------------------------------------------\n");
                sb.append(Files.readString(f.toPath(), StandardCharsets.UTF_8)).append("\n\n");
            }
        }
        return sb.toString();
    }

    private static String readJdkVersion(File jreDir, String fallback) {
        String ver = readJdkProperty(jreDir, "JAVA_RUNTIME_VERSION", null);
        if(ver != null && ver.length() > 0) {
            return ver;
        }
        return fallback;
    }

    private static String readJdkProperty(File jreDir, String key, String fallback) {
        File releaseFile = new File(jreDir, "release");
        if(!releaseFile.isFile()) {
            return fallback;
        }
        try(InputStream in = Files.newInputStream(releaseFile.toPath())) {
            Properties props = new Properties();
            props.load(in);
            String val = props.getProperty(key);
            if(val != null) {
                val = val.trim();
                if(val.length() >= 2 && val.startsWith("\"") && val.endsWith("\"")) {
                    val = val.substring(1, val.length() - 1);
                }
                if(val.length() > 0) {
                    return val;
                }
            }
        } catch(IOException ignored) {
        }
        return fallback;
    }

    private static void copyIfExists(File src, File dst, String relPath, List<String> record) throws IOException {
        if(!src.isFile()) {
            return;
        }
        dst.getParentFile().mkdirs();
        Files.copy(src.toPath(), dst.toPath());
        record.add(relPath);
    }

    private static String readZipText(File zipFile, String entryName) {
        if(!zipFile.isFile()) {
            return null;
        }
        try(ZipFile zf = new ZipFile(zipFile)) {
            ZipEntry e = zf.getEntry(entryName);
            if(e == null) {
                return null;
            }
            try(InputStream in = zf.getInputStream(e)) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch(IOException ignored) {
            return null;
        }
    }

    private static void writeUtf8(File outFile, String text) throws IOException {
        outFile.getParentFile().mkdirs();
        Files.writeString(outFile.toPath(), text, StandardCharsets.UTF_8);
    }

    private static void deleteTree(File dir) throws IOException {
        if(!dir.exists()) {
            return;
        }
        if(dir.isDirectory()) {
            File[] kids = dir.listFiles();
            if(kids != null) {
                for(File k : kids) {
                    deleteTree(k);
                }
            }
        }
        Files.deleteIfExists(dir.toPath());
    }

    private static String escapeJson(String s) {
        if(s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for(int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch(c) {
                case '\\':
                    sb.append("\\\\");
                    break;
                case '"':
                    sb.append("\\\"");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    sb.append(c);
                    break;
            }
        }
        return sb.toString();
    }
}
