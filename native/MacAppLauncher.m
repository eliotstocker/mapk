#import <Foundation/Foundation.h>
#import <dlfcn.h>
#import <jni.h>
#import <stdio.h>
#import <stdlib.h>
#import <string.h>

typedef int (*JLI_Launch_t)(
    int argc, char **argv,
    int jargc, const char **jargv,
    int appclassc, const char **appclassv,
    const char *fullversion,
    const char *dotversion,
    const char *pname,
    const char *lname,
    jboolean javaargs,
    jboolean cpwildcard,
    jboolean javaw,
    jint ergo
);

static BOOL g_argsPrepared = NO;
static JLI_Launch_t g_jliLaunch = NULL;

static NSString *runJavaHomeCmd(const char *cmd) {
    FILE *fp = popen(cmd, "r");
    if(fp == NULL) {
        return nil;
    }
    char buf[1024];
    NSMutableString *out = [NSMutableString string];
    while(fgets(buf, sizeof(buf), fp) != NULL) {
        [out appendString:[NSString stringWithUTF8String:buf]];
    }
    pclose(fp);
    NSString *trimmed = [out stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
    return [trimmed length] > 0 ? trimmed : nil;
}

static NSString *resolveProjectRoot(NSBundle *bundle, NSString *configured) {
    NSFileManager *fm = [NSFileManager defaultManager];
    NSString *bundledRuntime = [[bundle resourcePath] stringByAppendingPathComponent:@"runtime"];
    if([fm fileExistsAtPath:[bundledRuntime stringByAppendingPathComponent:@"build/layoutlib-classes"]]) {
        return bundledRuntime;
    }
    if(configured != nil && [configured length] > 0
            && [fm fileExistsAtPath:[configured stringByAppendingPathComponent:@"build/layoutlib-classes"]]) {
        return configured;
    }
    NSArray<NSString *> *hostRuntimeCandidates = @[
        @"/Applications/mAPK.app/Contents/Resources/runtime",
        [@"~/Applications/mAPK.app/Contents/Resources/runtime" stringByExpandingTildeInPath]
    ];
    for(NSString *cand in hostRuntimeCandidates) {
        if([fm fileExistsAtPath:[cand stringByAppendingPathComponent:@"build/layoutlib-classes"]]) {
            return cand;
        }
    }
    return configured;
}

static NSString *resolveJavaHome(NSString *projectRoot, NSString *configured) {
    NSFileManager *fm = [NSFileManager defaultManager];
    NSMutableArray<NSString *> *preferred = [NSMutableArray array];
    if(projectRoot != nil && [projectRoot length] > 0) {
        [preferred addObject:[projectRoot stringByAppendingPathComponent:@"libs/jre"]];
        [preferred addObject:[projectRoot stringByAppendingPathComponent:@"libs/jdk/Contents/Home"]];
    }
    if(configured != nil && [configured length] > 0) {
        [preferred addObject:configured];
    }
    [preferred addObject:@"/Applications/mAPK.app/Contents/Resources/runtime/libs/jre"];
    [preferred addObject:[@"~/Applications/mAPK.app/Contents/Resources/runtime/libs/jre" stringByExpandingTildeInPath]];
    for(NSString *cand in preferred) {
        NSString *jli = [cand stringByAppendingPathComponent:@"lib/libjli.dylib"];
        if([fm fileExistsAtPath:jli]) {
            return cand;
        }
    }
    NSString *jh21 = runJavaHomeCmd("/usr/libexec/java_home -v 21 --failfast 2>/dev/null");
    if(jh21 != nil && [fm fileExistsAtPath:[jh21 stringByAppendingPathComponent:@"lib/libjli.dylib"]]) {
        return jh21;
    }
    NSArray<NSString *> *brewHomes = @[
        @"/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home",
        @"/usr/local/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
    ];
    for(NSString *cand in brewHomes) {
        if([fm fileExistsAtPath:[cand stringByAppendingPathComponent:@"lib/libjli.dylib"]]) {
            return cand;
        }
    }
    NSString *jh17 = runJavaHomeCmd("/usr/libexec/java_home -v 17 2>/dev/null");
    if(jh17 != nil && [fm fileExistsAtPath:[jh17 stringByAppendingPathComponent:@"lib/libjli.dylib"]]) {
        return jh17;
    }
    return nil;
}

int main(int argc, char *argv[]) {
    @autoreleasepool {
        if(g_argsPrepared && g_jliLaunch != NULL) {
            return g_jliLaunch(
                argc, argv,
                0, NULL,
                0, NULL,
                "21", "21",
                "mapk", "mapk",
                JNI_FALSE, JNI_TRUE, JNI_FALSE, 0
            );
        }
        NSBundle *bundle = [NSBundle mainBundle];
        NSDictionary *info = [bundle infoDictionary];
        NSString *projectRoot = resolveProjectRoot(bundle, info[@"MapkProjectRoot"]);
        NSString *apkPath = info[@"MapkApkPath"];
        NSString *javaHome = resolveJavaHome(projectRoot, info[@"MapkJavaHome"]);
        NSString *displayName = info[@"CFBundleDisplayName"] ?: info[@"CFBundleName"] ?: @"mAPK";

        if(projectRoot == nil || [projectRoot length] < 1 || apkPath == nil || [apkPath length] < 1) {
            fprintf(stderr, "Missing MapkProjectRoot or MapkApkPath in Info.plist\n");
            return 1;
        }
        if(javaHome == nil) {
            fprintf(stderr, "Unable to locate Java 21 or 17 runtime\n");
            return 1;
        }

        NSString *jliPath = [javaHome stringByAppendingPathComponent:@"lib/libjli.dylib"];
        void *jliHandle = dlopen([jliPath UTF8String], RTLD_NOW | RTLD_GLOBAL);
        if(jliHandle == NULL) {
            fprintf(stderr, "Failed to load %s: %s\n", [jliPath UTF8String], dlerror());
            return 1;
        }

        JLI_Launch_t jliLaunch = (JLI_Launch_t)dlsym(jliHandle, "JLI_Launch");
        if(jliLaunch == NULL) {
            fprintf(stderr, "Failed to resolve JLI_Launch: %s\n", dlerror());
            return 1;
        }

        BOOL verifyMode = NO;
        NSMutableArray<NSString *> *extraArgs = [NSMutableArray array];
        for(int i = 1; i < argc; i++) {
            NSString *arg = [NSString stringWithUTF8String:argv[i]];
            if([arg hasPrefix:@"-psn_"]) {
                continue;
            }
            if([arg isEqualToString:@"--verify"]) {
                verifyMode = YES;
                continue;
            }
            [extraArgs addObject:arg];
        }

        NSString *nativeLibDir = [projectRoot stringByAppendingPathComponent:@"native"];
        NSString *layoutlibClassesDir = [projectRoot stringByAppendingPathComponent:@"build/layoutlib-classes"];
        NSString *layoutlibGlob = [projectRoot stringByAppendingPathComponent:@"libs/layoutlib/*"];
        NSString *classesDir = [projectRoot stringByAppendingPathComponent:@"build/classes"];
        NSString *stubsJar = [projectRoot stringByAppendingPathComponent:@"build/android-stubs.jar"];
        NSString *dex2jarGlob = [projectRoot stringByAppendingPathComponent:@"libs/dex2jar/*"];
        NSString *sqliteJar = [projectRoot stringByAppendingPathComponent:@"libs/sqlite-jdbc.jar"];
        NSString *classpath = [NSString stringWithFormat:@"%@:%@:%@:%@:%@:%@",
            layoutlibClassesDir, layoutlibGlob, classesDir, stubsJar, dex2jarGlob, sqliteJar];

        NSMutableArray<NSString *> *jvmArgs = [NSMutableArray array];
        [jvmArgs addObject:[NSString stringWithUTF8String:argv[0]]];
        [jvmArgs addObject:@"-Dsun.java2d.metal=true"];
        [jvmArgs addObject:@"-Dapple.laf.useScreenMenuBar=true"];
        [jvmArgs addObject:@"-Dapple.awt.application.appearance=system"];
        [jvmArgs addObject:[NSString stringWithFormat:@"-Djava.library.path=%@", nativeLibDir]];
        [jvmArgs addObject:@"--add-opens=java.base/java.lang=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.lang.reflect=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.math=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.util=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.util.concurrent=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.util.concurrent.locks=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.io=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.nio=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.nio.charset=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.time=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.net=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.text=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.security=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.util.regex=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.util.zip=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.base/java.util.function=ALL-UNNAMED"];
        [jvmArgs addObject:@"--add-opens=java.sql/java.sql=ALL-UNNAMED"];
        if(verifyMode) {
            [jvmArgs addObject:@"-Djava.awt.headless=true"];
        } else {
            [jvmArgs addObject:[NSString stringWithFormat:@"-Xdock:name=%@", displayName]];
            NSString *iconPath = [[bundle resourcePath] stringByAppendingPathComponent:@"AppIcon.icns"];
            if([[NSFileManager defaultManager] fileExistsAtPath:iconPath]) {
                [jvmArgs addObject:[NSString stringWithFormat:@"-Xdock:icon=%@", iconPath]];
            }
        }

        [jvmArgs addObject:@"-cp"];
        [jvmArgs addObject:classpath];
        [jvmArgs addObject:@"mapk.layoutlib.LayoutlibMain"];
        [jvmArgs addObject:(verifyMode ? @"verify" : @"run")];
        [jvmArgs addObject:apkPath];
        [jvmArgs addObjectsFromArray:extraArgs];

        int launchArgc = (int)[jvmArgs count];
        char **launchArgv = (char **)calloc((size_t)launchArgc + 1, sizeof(char *));
        for(int i = 0; i < launchArgc; i++) {
            launchArgv[i] = strdup([jvmArgs[(NSUInteger)i] UTF8String]);
        }

        g_jliLaunch = jliLaunch;
        g_argsPrepared = YES;
        int rc = jliLaunch(
            launchArgc, launchArgv,
            0, NULL,
            0, NULL,
            "21", "21",
            "mapk", "mapk",
            JNI_FALSE, JNI_TRUE, JNI_FALSE, 0
        );

        for(int i = 0; i < launchArgc; i++) {
            free(launchArgv[i]);
        }
        free(launchArgv);
        return rc;
    }
}
