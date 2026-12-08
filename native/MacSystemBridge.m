#import <AVFoundation/AVFoundation.h>
#import <Cocoa/Cocoa.h>
#import <Contacts/Contacts.h>
#import <CoreBluetooth/CoreBluetooth.h>
#import <CoreLocation/CoreLocation.h>
#import <EventKit/EventKit.h>
#import <Photos/Photos.h>
#import <PhotosUI/PhotosUI.h>
#import <UniformTypeIdentifiers/UniformTypeIdentifiers.h>
#import <UserNotifications/UserNotifications.h>
#import <iTunesLibrary/iTunesLibrary.h>
#import <jni.h>
#include <fcntl.h>
#include <sys/clonefile.h>
#include <unistd.h>

static const jint STATUS_GRANTED = 0;
static const jint STATUS_NOT_DETERMINED = 1;
static const jint STATUS_DENIED = 2;
static const jint STATUS_UNAVAILABLE = 3;

static JavaVM *g_sysJvm = NULL;
static jclass g_sysClass = NULL;
static jmethodID g_onPermissionResult = NULL;
static jmethodID g_onNotificationAction = NULL;
static jmethodID g_onNotificationDismissed = NULL;
static jmethodID g_onAppearanceChanged = NULL;
static jmethodID g_onPickerResult = NULL;
static jmethodID g_onConfirmResult = NULL;

static NSMutableDictionary<NSString *, NSNumber *> *g_sessionGrants = nil;
static NSMutableDictionary<NSNumber *, id> *g_activeRequesters = nil;
static NSMutableDictionary<NSNumber *, id> *g_activePickers = nil;
static NSMutableDictionary<NSString *, UNNotificationCategory *> *g_notifCategories = nil;
static id<UNUserNotificationCenterDelegate> g_notifDelegate = nil;
static id g_appearanceObserver = nil;
static ITLibrary *g_musicLibrary = nil;
static NSObject *g_musicLock = nil;

static void ensureSysInit(JNIEnv *env, jclass cls) {
    if(g_sysJvm == NULL) {
        (*env)->GetJavaVM(env, &g_sysJvm);
    }
    if(g_sysClass == NULL && cls != NULL) {
        g_sysClass = (*env)->NewGlobalRef(env, cls);
        g_onPermissionResult = (*env)->GetStaticMethodID(env, g_sysClass, "onPermissionResult", "(JZ)V");
        g_onNotificationAction = (*env)->GetStaticMethodID(env, g_sysClass, "onNotificationAction", "(Ljava/lang/String;I)V");
        g_onNotificationDismissed = (*env)->GetStaticMethodID(env, g_sysClass, "onNotificationDismissed", "(Ljava/lang/String;)V");
        g_onAppearanceChanged = (*env)->GetStaticMethodID(env, g_sysClass, "onAppearanceChanged", "(Z)V");
        g_onPickerResult = (*env)->GetStaticMethodID(env, g_sysClass, "onPickerResult", "(J[Ljava/lang/String;)V");
        g_onConfirmResult = (*env)->GetStaticMethodID(env, g_sysClass, "onConfirmResult", "(JZ)V");
    }
}

static JNIEnv *getSysEnv(BOOL *didAttach) {
    *didAttach = NO;
    if(g_sysJvm == NULL) {
        return NULL;
    }
    JNIEnv *env = NULL;
    jint status = (*g_sysJvm)->GetEnv(g_sysJvm, (void **)&env, JNI_VERSION_1_8);
    if(status == JNI_EDETACHED) {
        if((*g_sysJvm)->AttachCurrentThreadAsDaemon(g_sysJvm, (void **)&env, NULL) == 0) {
            *didAttach = YES;
        } else {
            env = NULL;
        }
    }
    return env;
}

static void releaseSysEnv(BOOL didAttach) {
    if(didAttach && ![NSThread isMainThread] && g_sysJvm != NULL) {
        (*g_sysJvm)->DetachCurrentThread(g_sysJvm);
    }
}

static NSString *nsStr(JNIEnv *env, jstring jstr) {
    if(jstr == NULL) {
        return nil;
    }
    const char *utf = (*env)->GetStringUTFChars(env, jstr, NULL);
    if(utf == NULL) {
        return nil;
    }
    NSString *str = [NSString stringWithUTF8String:utf];
    (*env)->ReleaseStringUTFChars(env, jstr, utf);
    return str;
}

static jstring jStr(JNIEnv *env, NSString *str) {
    if(str == nil) {
        return NULL;
    }
    return (*env)->NewStringUTF(env, [str UTF8String]);
}

static BOOL isBundledApp(void) {
    NSBundle *bundle = [NSBundle mainBundle];
    NSString *bundleId = [bundle bundleIdentifier];
    NSString *pkgType = [bundle objectForInfoDictionaryKey:@"CFBundlePackageType"];
    return bundleId != nil
        && [bundleId length] > 0
        && [[[bundle bundleURL] pathExtension] isEqualToString:@"app"]
        && [@"APPL" isEqualToString:pkgType];
}

static BOOL hasUsageDescription(NSString *key) {
    if(key == nil) {
        return NO;
    }
    return [[NSBundle mainBundle] objectForInfoDictionaryKey:key] != nil;
}

static void invokePermissionCallback(jlong reqId, BOOL granted) {
    BOOL attached = NO;
    JNIEnv *env = getSysEnv(&attached);
    if(env != NULL && g_sysClass != NULL && g_onPermissionResult != NULL) {
        (*env)->CallStaticVoidMethod(env, g_sysClass, g_onPermissionResult, reqId, granted ? JNI_TRUE : JNI_FALSE);
    }
    releaseSysEnv(attached);
}

static void invokeConfirmCallback(jlong reqId, BOOL confirmed) {
    BOOL attached = NO;
    JNIEnv *env = getSysEnv(&attached);
    if(env != NULL && g_sysClass != NULL && g_onConfirmResult != NULL) {
        (*env)->CallStaticVoidMethod(env, g_sysClass, g_onConfirmResult, reqId, confirmed ? JNI_TRUE : JNI_FALSE);
    }
    releaseSysEnv(attached);
}

static void invokeNotifActionCallback(NSString *notifId, jint actionIndex) {
    BOOL attached = NO;
    JNIEnv *env = getSysEnv(&attached);
    if(env != NULL && g_sysClass != NULL && g_onNotificationAction != NULL) {
        jstring jId = jStr(env, notifId ?: @"");
        (*env)->CallStaticVoidMethod(env, g_sysClass, g_onNotificationAction, jId, actionIndex);
        if(jId) {
            (*env)->DeleteLocalRef(env, jId);
        }
    }
    releaseSysEnv(attached);
}

static void invokeNotifDismissedCallback(NSString *notifId) {
    BOOL attached = NO;
    JNIEnv *env = getSysEnv(&attached);
    if(env != NULL && g_sysClass != NULL && g_onNotificationDismissed != NULL) {
        jstring jId = jStr(env, notifId ?: @"");
        (*env)->CallStaticVoidMethod(env, g_sysClass, g_onNotificationDismissed, jId);
        if(jId) {
            (*env)->DeleteLocalRef(env, jId);
        }
    }
    releaseSysEnv(attached);
}

static void invokePickerCallback(jlong reqId, NSArray<NSString *> *paths) {
    BOOL attached = NO;
    JNIEnv *env = getSysEnv(&attached);
    if(env != NULL && g_sysClass != NULL && g_onPickerResult != NULL) {
        jclass strClass = (*env)->FindClass(env, "java/lang/String");
        if(strClass != NULL) {
            jsize count = (jsize)(paths != nil ? [paths count] : 0);
            jobjectArray arr = (*env)->NewObjectArray(env, count, strClass, NULL);
            if(arr != NULL) {
                for(jsize i = 0; i < count; i++) {
                    jstring s = jStr(env, paths[(NSUInteger)i]);
                    if(s != NULL) {
                        (*env)->SetObjectArrayElement(env, arr, i, s);
                        (*env)->DeleteLocalRef(env, s);
                    }
                }
                (*env)->CallStaticVoidMethod(env, g_sysClass, g_onPickerResult, reqId, arr);
                (*env)->DeleteLocalRef(env, arr);
            }
            (*env)->DeleteLocalRef(env, strClass);
        }
    }
    releaseSysEnv(attached);
}

static NSWindow *findActiveParentWindow(void) {
    NSWindow *key = [NSApp keyWindow];
    if(key != nil && [key isVisible]) {
        return key;
    }
    NSWindow *mainWin = [NSApp mainWindow];
    if(mainWin != nil && [mainWin isVisible]) {
        return mainWin;
    }
    for(NSWindow *w in [NSApp windows]) {
        if([w isVisible] && [w level] == NSNormalWindowLevel && [w canBecomeKeyWindow]) {
            return w;
        }
    }
    return nil;
}

static NSArray<UTType *> *utTypesFromMimeTypes(NSArray<NSString *> *mimeTypes) {
    if(mimeTypes == nil || [mimeTypes count] < 1) {
        return nil;
    }
    NSMutableArray<UTType *> *types = [NSMutableArray array];
    for(NSString *raw in mimeTypes) {
        if(raw == nil) {
            continue;
        }
        NSString *mime = [[raw stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]] lowercaseString];
        if([mime length] < 1 || [mime isEqualToString:@"*/*"]) {
            return nil;
        }
        if([mime isEqualToString:@"image/*"]) {
            [types addObject:UTTypeImage];
        } else if([mime isEqualToString:@"video/*"]) {
            [types addObject:UTTypeMovie];
            [types addObject:UTTypeVideo];
        } else if([mime isEqualToString:@"audio/*"]) {
            [types addObject:UTTypeAudio];
        } else if([mime isEqualToString:@"text/*"]) {
            [types addObject:UTTypeText];
        } else {
            UTType *t = [UTType typeWithMIMEType:mime];
            if(t != nil) {
                [types addObject:t];
            }
        }
    }
    return [types count] > 0 ? types : nil;
}

static void openFilePanelWithReqId(jlong reqId, NSArray<NSString *> *mimeTypes, BOOL allowMultiple, NSWindow *parentWindow) {
    NSOpenPanel *panel = [NSOpenPanel openPanel];
    [panel setCanChooseFiles:YES];
    [panel setCanChooseDirectories:NO];
    [panel setAllowsMultipleSelection:allowMultiple];
    [panel setResolvesAliases:YES];
    NSArray<UTType *> *allowed = utTypesFromMimeTypes(mimeTypes);
    if(allowed != nil) {
        [panel setAllowedContentTypes:allowed];
    }
    void (^completion)(NSModalResponse) = ^(NSModalResponse resp) {
        if(resp == NSModalResponseOK) {
            NSMutableArray<NSString *> *paths = [NSMutableArray array];
            for(NSURL *url in [panel URLs]) {
                NSString *p = [url path];
                if(p != nil && [p length] > 0) {
                    [paths addObject:p];
                }
            }
            invokePickerCallback(reqId, paths);
        } else {
            invokePickerCallback(reqId, @[]);
        }
    };
    [NSApp activateIgnoringOtherApps:YES];
    if(parentWindow != nil) {
        [panel beginSheetModalForWindow:parentWindow completionHandler:completion];
    } else {
        [panel beginWithCompletionHandler:completion];
    }
}

static NSString *stagePickedFileFromURL(NSURL *srcUrl, NSString *stagingDir) {
    if(srcUrl == nil || stagingDir == nil || [stagingDir length] < 1) {
        return nil;
    }
    NSFileManager *fm = [NSFileManager defaultManager];
    [fm createDirectoryAtPath:stagingDir withIntermediateDirectories:YES attributes:nil error:nil];
    NSString *baseName = [srcUrl lastPathComponent];
    if(baseName == nil || [baseName length] < 1) {
        baseName = @"picked";
    }
    baseName = [baseName stringByReplacingOccurrencesOfString:@"/" withString:@"_"];
    NSString *prefix = [[[NSUUID UUID] UUIDString] substringToIndex:8];
    NSString *ext = [[baseName pathExtension] lowercaseString];
    if([ext isEqualToString:@"heic"] || [ext isEqualToString:@"heif"]) {
        //convert HEIC/HEIF to JPEG so Android BitmapFactory decodes it reliably
        NSImage *img = [[NSImage alloc] initWithContentsOfURL:srcUrl];
        if(img != nil) {
            CGImageRef cgImg = [img CGImageForProposedRect:NULL context:nil hints:nil];
            if(cgImg != NULL) {
                NSBitmapImageRep *rep = [[NSBitmapImageRep alloc] initWithCGImage:cgImg];
                NSData *jpeg = [rep representationUsingType:NSBitmapImageFileTypeJPEG
                    properties:@{NSImageCompressionFactor: @0.92}];
                if(jpeg != nil && [jpeg length] > 0) {
                    NSString *stem = [baseName stringByDeletingPathExtension];
                    if([stem length] < 1) {
                        stem = @"photo";
                    }
                    NSString *dstPath = [stagingDir stringByAppendingPathComponent:
                        [NSString stringWithFormat:@"%@_%@.jpg", prefix, stem]];
                    if([jpeg writeToFile:dstPath atomically:YES]) {
                        return dstPath;
                    }
                }
            }
        }
    }
    NSString *dstPath = [stagingDir stringByAppendingPathComponent:
        [NSString stringWithFormat:@"%@_%@", prefix, baseName]];
    NSURL *dstUrl = [NSURL fileURLWithPath:dstPath];
    [fm removeItemAtURL:dstUrl error:nil];
    NSError *copyErr = nil;
    if([fm copyItemAtURL:srcUrl toURL:dstUrl error:&copyErr]) {
        return dstPath;
    }
    return nil;
}

API_AVAILABLE(macos(13.0))
@interface MapkPhotoPickerSession : NSObject <PHPickerViewControllerDelegate, NSWindowDelegate>
@property (nonatomic) jlong reqId;
@property (nonatomic, copy) NSArray<NSString *> *mimeTypes;
@property (nonatomic) BOOL allowMultiple;
@property (nonatomic) NSInteger maxCount;
@property (nonatomic) BOOL wantImages;
@property (nonatomic) BOOL wantVideos;
@property (nonatomic, copy) NSString *stagingDir;
@property (nonatomic, weak) NSWindow *parentWindow;
@property (nonatomic, strong) NSWindow *sheetWindow;
@property (nonatomic) BOOL finished;
@property (nonatomic) BOOL switchedToFiles;
@end

@implementation MapkPhotoPickerSession
- (void)start {
    PHPickerConfiguration *cfg = [[PHPickerConfiguration alloc] init];
    cfg.preferredAssetRepresentationMode = PHPickerConfigurationAssetRepresentationModeCompatible;
    cfg.selectionLimit = self.allowMultiple ? (self.maxCount > 0 ? self.maxCount : 0) : 1;
    if(self.wantImages && !self.wantVideos) {
        cfg.filter = [PHPickerFilter imagesFilter];
    } else if(self.wantVideos && !self.wantImages) {
        cfg.filter = [PHPickerFilter videosFilter];
    } else if(self.wantImages && self.wantVideos) {
        cfg.filter = [PHPickerFilter anyFilterMatchingSubfilters:@[
            [PHPickerFilter imagesFilter],
            [PHPickerFilter videosFilter]
        ]];
    }

    PHPickerViewController *picker = [[PHPickerViewController alloc] initWithConfiguration:cfg];
    picker.delegate = self;

    NSViewController *container = [[NSViewController alloc] init];
    NSView *root = [[NSView alloc] initWithFrame:NSMakeRect(0, 0, 740, 540)];
    container.view = root;
    container.preferredContentSize = NSMakeSize(740, 540);
    [container addChildViewController:picker];

    NSView *header = [[NSView alloc] init];
    [header setTranslatesAutoresizingMaskIntoConstraints:NO];
    [root addSubview:header];

    NSTextField *titleLabel = [NSTextField labelWithString:@"Photos"];
    [titleLabel setFont:[NSFont systemFontOfSize:13 weight:NSFontWeightSemibold]];
    [titleLabel setTranslatesAutoresizingMaskIntoConstraints:NO];
    [header addSubview:titleLabel];

    NSButton *browseBtn = [NSButton buttonWithTitle:@"Browse Files..." target:self action:@selector(onBrowseFiles:)];
    [browseBtn setBezelStyle:NSBezelStyleRounded];
    [browseBtn setTranslatesAutoresizingMaskIntoConstraints:NO];
    [header addSubview:browseBtn];

    NSBox *sep = [[NSBox alloc] init];
    [sep setBoxType:NSBoxSeparator];
    [sep setTranslatesAutoresizingMaskIntoConstraints:NO];
    [root addSubview:sep];

    NSView *pickerView = picker.view;
    [pickerView setTranslatesAutoresizingMaskIntoConstraints:NO];
    [root addSubview:pickerView];

    [NSLayoutConstraint activateConstraints:@[
        [header.topAnchor constraintEqualToAnchor:root.topAnchor],
        [header.leadingAnchor constraintEqualToAnchor:root.leadingAnchor],
        [header.trailingAnchor constraintEqualToAnchor:root.trailingAnchor],
        [header.heightAnchor constraintEqualToConstant:38],

        [titleLabel.leadingAnchor constraintEqualToAnchor:header.leadingAnchor constant:14],
        [titleLabel.centerYAnchor constraintEqualToAnchor:header.centerYAnchor],

        [browseBtn.trailingAnchor constraintEqualToAnchor:header.trailingAnchor constant:-12],
        [browseBtn.centerYAnchor constraintEqualToAnchor:header.centerYAnchor],

        [sep.topAnchor constraintEqualToAnchor:header.bottomAnchor],
        [sep.leadingAnchor constraintEqualToAnchor:root.leadingAnchor],
        [sep.trailingAnchor constraintEqualToAnchor:root.trailingAnchor],
        [sep.heightAnchor constraintEqualToConstant:1],

        [pickerView.topAnchor constraintEqualToAnchor:sep.bottomAnchor],
        [pickerView.leadingAnchor constraintEqualToAnchor:root.leadingAnchor],
        [pickerView.trailingAnchor constraintEqualToAnchor:root.trailingAnchor],
        [pickerView.bottomAnchor constraintEqualToAnchor:root.bottomAnchor]
    ]];

    NSWindowStyleMask mask = NSWindowStyleMaskTitled | NSWindowStyleMaskClosable | NSWindowStyleMaskResizable;
    NSWindow *win = [[NSWindow alloc] initWithContentRect:NSMakeRect(0, 0, 740, 540)
        styleMask:mask backing:NSBackingStoreBuffered defer:NO];
    [win setMinSize:NSMakeSize(520, 400)];
    [win setContentViewController:container];
    [win setContentSize:NSMakeSize(740, 540)];
    [win setDelegate:self];
    [win setReleasedWhenClosed:NO];
    self.sheetWindow = win;

    [NSApp activateIgnoringOtherApps:YES];
    if(self.parentWindow != nil) {
        [self.parentWindow beginSheet:win completionHandler:^(NSModalResponse resp) {
            (void)resp;
            if(self.switchedToFiles) {
                [g_activePickers removeObjectForKey:@(self.reqId)];
                openFilePanelWithReqId(self.reqId, self.mimeTypes, self.allowMultiple, self.parentWindow);
            }
        }];
    } else {
        [win setTitle:@"Choose from Photos"];
        [win center];
        [win makeKeyAndOrderFront:nil];
    }
}

- (void)dismissWindow {
    NSWindow *win = self.sheetWindow;
    if(win == nil) {
        return;
    }
    self.sheetWindow = nil;
    [win setDelegate:nil];
    NSWindow *parent = self.parentWindow;
    if(parent != nil && [win sheetParent] != nil) {
        [parent endSheet:win];
    } else {
        [win close];
    }
}

- (void)onBrowseFiles:(id)sender {
    (void)sender;
    if(self.finished) {
        return;
    }
    self.switchedToFiles = YES;
    self.finished = YES;
    BOOL hasSheetParent = (self.parentWindow != nil && [self.sheetWindow sheetParent] != nil);
    [self dismissWindow];
    if(!hasSheetParent) {
        [g_activePickers removeObjectForKey:@(self.reqId)];
        openFilePanelWithReqId(self.reqId, self.mimeTypes, self.allowMultiple, self.parentWindow);
    }
}

- (void)picker:(PHPickerViewController *)picker didFinishPicking:(NSArray<PHPickerResult *> *)results {
    (void)picker;
    if(self.finished) {
        return;
    }
    self.finished = YES;
    [self dismissWindow];

    jlong reqId = self.reqId;
    if(results == nil || [results count] < 1) {
        [g_activePickers removeObjectForKey:@(reqId)];
        invokePickerCallback(reqId, @[]);
        return;
    }

    NSUInteger count = [results count];
    NSMutableArray *slots = [NSMutableArray arrayWithCapacity:count];
    for(NSUInteger i = 0; i < count; i++) {
        [slots addObject:[NSNull null]];
    }
    NSString *stagingDir = self.stagingDir;
    BOOL wantVideos = self.wantVideos;
    dispatch_group_t group = dispatch_group_create();

    for(NSUInteger i = 0; i < count; i++) {
        NSItemProvider *provider = results[i].itemProvider;
        NSString *typeId = nil;
        if(wantVideos && [provider hasItemConformingToTypeIdentifier:UTTypeMovie.identifier]) {
            typeId = [provider hasItemConformingToTypeIdentifier:UTTypeMPEG4Movie.identifier]
                ? UTTypeMPEG4Movie.identifier
                : UTTypeMovie.identifier;
        } else if([provider hasItemConformingToTypeIdentifier:UTTypeImage.identifier]) {
            if([provider hasItemConformingToTypeIdentifier:UTTypeJPEG.identifier]) {
                typeId = UTTypeJPEG.identifier;
            } else if([provider hasItemConformingToTypeIdentifier:UTTypePNG.identifier]) {
                typeId = UTTypePNG.identifier;
            } else {
                typeId = UTTypeImage.identifier;
            }
        } else if([provider hasItemConformingToTypeIdentifier:UTTypeMovie.identifier]) {
            typeId = [provider hasItemConformingToTypeIdentifier:UTTypeMPEG4Movie.identifier]
                ? UTTypeMPEG4Movie.identifier
                : UTTypeMovie.identifier;
        } else {
            typeId = provider.registeredTypeIdentifiers.firstObject ?: UTTypeItem.identifier;
        }

        dispatch_group_enter(group);
        [provider loadFileRepresentationForTypeIdentifier:typeId completionHandler:^(NSURL *url, NSError *error) {
            (void)error;
            if(url != nil) {
                //copy synchronously before returning because macOS deletes the temp url after handler returns
                NSString *staged = stagePickedFileFromURL(url, stagingDir);
                if(staged != nil) {
                    @synchronized(slots) {
                        slots[i] = staged;
                    }
                }
            }
            dispatch_group_leave(group);
        }];
    }

    dispatch_group_notify(group, dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        NSMutableArray<NSString *> *outPaths = [NSMutableArray arrayWithCapacity:count];
        for(id item in slots) {
            if([item isKindOfClass:[NSString class]]) {
                [outPaths addObject:(NSString *)item];
            }
        }
        invokePickerCallback(reqId, outPaths);
        dispatch_async(dispatch_get_main_queue(), ^{
            [g_activePickers removeObjectForKey:@(reqId)];
        });
    });
}

- (void)windowWillClose:(NSNotification *)notification {
    (void)notification;
    if(!self.finished && !self.switchedToFiles) {
        self.finished = YES;
        self.sheetWindow = nil;
        [g_activePickers removeObjectForKey:@(self.reqId)];
        invokePickerCallback(self.reqId, @[]);
    }
}
@end

static BOOL readSystemDarkMode(void) {
    CFPreferencesAppSynchronize(kCFPreferencesAnyApplication);
    CFPropertyListRef val = CFPreferencesCopyAppValue(
        CFSTR("AppleInterfaceStyle"), kCFPreferencesAnyApplication);
    BOOL dark = NO;
    if(val != NULL) {
        if(CFGetTypeID(val) == CFStringGetTypeID()) {
            dark = [(__bridge NSString *)val caseInsensitiveCompare:@"Dark"] == NSOrderedSame;
        }
        CFRelease(val);
    }
    return dark;
}

static void invokeAppearanceChanged(BOOL dark) {
    BOOL attached = NO;
    JNIEnv *env = getSysEnv(&attached);
    if(env != NULL && g_sysClass != NULL && g_onAppearanceChanged != NULL) {
        (*env)->CallStaticVoidMethod(env, g_sysClass, g_onAppearanceChanged, dark ? JNI_TRUE : JNI_FALSE);
    }
    releaseSysEnv(attached);
}

static jint checkSessionGrant(NSString *key, jint nativeStatus) {
    if(!isBundledApp() && nativeStatus == STATUS_NOT_DETERMINED && g_sessionGrants != nil) {
        NSNumber *saved = g_sessionGrants[key];
        if(saved != nil) {
            return [saved boolValue] ? STATUS_GRANTED : STATUS_DENIED;
        }
    }
    return nativeStatus;
}

static CLLocationManager *getSharedLocationManager(void) {
    static CLLocationManager *s_locManager = nil;
    if(s_locManager == nil) {
        if([NSThread isMainThread]) {
            s_locManager = [[CLLocationManager alloc] init];
        } else {
            dispatch_sync(dispatch_get_main_queue(), ^{
                if(s_locManager == nil) {
                    s_locManager = [[CLLocationManager alloc] init];
                }
            });
        }
    }
    return s_locManager;
}

static jint checkLocationNativeStatus(void) {
    CLLocationManager *mgr = getSharedLocationManager();
    CLAuthorizationStatus st = mgr.authorizationStatus;
    if(st == kCLAuthorizationStatusAuthorizedAlways || st == kCLAuthorizationStatusAuthorized) {
        return STATUS_GRANTED;
    }
    if(st == kCLAuthorizationStatusDenied || st == kCLAuthorizationStatusRestricted) {
        return STATUS_DENIED;
    }
    return STATUS_NOT_DETERMINED;
}

static jint checkPermissionStatus(NSString *key) {
    if(key == nil || [key length] < 1) {
        return STATUS_GRANTED;
    }
    if([key isEqualToString:@"notifications"]) {
        if(!isBundledApp()) {
            return STATUS_GRANTED;
        }
        __block jint result = STATUS_UNAVAILABLE;
        dispatch_semaphore_t sem = dispatch_semaphore_create(0);
        [[UNUserNotificationCenter currentNotificationCenter] getNotificationSettingsWithCompletionHandler:^(UNNotificationSettings *settings) {
            UNAuthorizationStatus st = settings.authorizationStatus;
            if(st == UNAuthorizationStatusAuthorized || st == UNAuthorizationStatusProvisional) {
                result = STATUS_GRANTED;
            } else if(st == UNAuthorizationStatusNotDetermined) {
                result = STATUS_NOT_DETERMINED;
            } else {
                result = STATUS_DENIED;
            }
            dispatch_semaphore_signal(sem);
        }];
        dispatch_time_t timeout = dispatch_time(DISPATCH_TIME_NOW, (int64_t)(2 * NSEC_PER_SEC));
        if(dispatch_semaphore_wait(sem, timeout) != 0) {
            return STATUS_UNAVAILABLE;
        }
        return result;
    }
    if([key isEqualToString:@"camera"]) {
        AVAuthorizationStatus st = [AVCaptureDevice authorizationStatusForMediaType:AVMediaTypeVideo];
        jint native = (st == AVAuthorizationStatusAuthorized) ? STATUS_GRANTED
            : ((st == AVAuthorizationStatusNotDetermined) ? STATUS_NOT_DETERMINED : STATUS_DENIED);
        return checkSessionGrant(key, native);
    }
    if([key isEqualToString:@"microphone"]) {
        AVAuthorizationStatus st = [AVCaptureDevice authorizationStatusForMediaType:AVMediaTypeAudio];
        jint native = (st == AVAuthorizationStatusAuthorized) ? STATUS_GRANTED
            : ((st == AVAuthorizationStatusNotDetermined) ? STATUS_NOT_DETERMINED : STATUS_DENIED);
        return checkSessionGrant(key, native);
    }
    if([key isEqualToString:@"location"]) {
        return checkSessionGrant(key, checkLocationNativeStatus());
    }
    if([key isEqualToString:@"contacts"]) {
        CNAuthorizationStatus st = [CNContactStore authorizationStatusForEntityType:CNEntityTypeContacts];
        jint native = (st == CNAuthorizationStatusAuthorized) ? STATUS_GRANTED
            : ((st == CNAuthorizationStatusNotDetermined) ? STATUS_NOT_DETERMINED : STATUS_DENIED);
        return checkSessionGrant(key, native);
    }
    if([key isEqualToString:@"calendar"]) {
        EKAuthorizationStatus st = [EKEventStore authorizationStatusForEntityType:EKEntityTypeEvent];
        jint native = STATUS_DENIED;
        if(@available(macOS 14.0, *)) {
            if(st == EKAuthorizationStatusFullAccess || st == EKAuthorizationStatusWriteOnly) {
                native = STATUS_GRANTED;
            } else if(st == EKAuthorizationStatusNotDetermined) {
                native = STATUS_NOT_DETERMINED;
            }
        } else {
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wdeprecated-declarations"
            if(st == EKAuthorizationStatusAuthorized) {
                native = STATUS_GRANTED;
            } else if(st == EKAuthorizationStatusNotDetermined) {
                native = STATUS_NOT_DETERMINED;
            }
#pragma clang diagnostic pop
        }
        return checkSessionGrant(key, native);
    }
    if([key isEqualToString:@"photos"]) {
        PHAuthorizationStatus st = [PHPhotoLibrary authorizationStatusForAccessLevel:PHAccessLevelReadWrite];
        jint native = (st == PHAuthorizationStatusAuthorized || st == PHAuthorizationStatusLimited) ? STATUS_GRANTED
            : ((st == PHAuthorizationStatusNotDetermined) ? STATUS_NOT_DETERMINED : STATUS_DENIED);
        return checkSessionGrant(key, native);
    }
    if([key isEqualToString:@"bluetooth"]) {
        CBManagerAuthorization st = [CBManager authorization];
        jint native = (st == CBManagerAuthorizationAllowedAlways) ? STATUS_GRANTED
            : ((st == CBManagerAuthorizationNotDetermined) ? STATUS_NOT_DETERMINED : STATUS_DENIED);
        return checkSessionGrant(key, native);
    }
    return STATUS_GRANTED;
}

static NSString *labelForPermissionKey(NSString *key) {
    if([key isEqualToString:@"camera"]) {
        return @"Camera";
    }
    if([key isEqualToString:@"microphone"]) {
        return @"Microphone";
    }
    if([key isEqualToString:@"location"]) {
        return @"Location";
    }
    if([key isEqualToString:@"contacts"]) {
        return @"Contacts";
    }
    if([key isEqualToString:@"calendar"]) {
        return @"Calendar";
    }
    if([key isEqualToString:@"photos"]) {
        return @"Photos";
    }
    if([key isEqualToString:@"bluetooth"]) {
        return @"Bluetooth";
    }
    if([key isEqualToString:@"notifications"]) {
        return @"Notifications";
    }
    return key;
}

static void showFallbackAlert(jlong reqId, NSString *key, NSString *appName) {
    NSString *displayApp = (appName != nil && [appName length] > 0) ? appName : @"This app";
    NSString *label = labelForPermissionKey(key);
    dispatch_async(dispatch_get_main_queue(), ^{
        if(g_sessionGrants == nil) {
            g_sessionGrants = [[NSMutableDictionary alloc] init];
        }
        NSAlert *alert = [[NSAlert alloc] init];
        alert.alertStyle = NSAlertStyleInformational;
        alert.messageText = [NSString stringWithFormat:@"\"%@\" Would Like to Access Your %@", displayApp, label];
        alert.informativeText = @"Install this app via mapk install to use macOS System Settings privacy controls.";
        [alert addButtonWithTitle:@"Allow"];
        [alert addButtonWithTitle:@"Don't Allow"];
        NSModalResponse resp = [alert runModal];
        BOOL allowed = (resp == NSAlertFirstButtonReturn);
        g_sessionGrants[key] = @(allowed);
        invokePermissionCallback(reqId, allowed);
    });
}

@interface MapkLocationRequester : NSObject <CLLocationManagerDelegate>
@property (nonatomic, assign) jlong reqId;
@property (nonatomic, strong) CLLocationManager *manager;
@property (nonatomic, assign) BOOL finished;
@end

@implementation MapkLocationRequester

- (instancetype)initWithReqId:(jlong)reqId {
    self = [super init];
    if(self) {
        _reqId = reqId;
        _finished = NO;
        _manager = [[CLLocationManager alloc] init];
        _manager.delegate = self;
    }
    return self;
}

- (void)start {
    [_manager requestWhenInUseAuthorization];
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(60 * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        [self finishWithStatus:self.manager.authorizationStatus];
    });
}

- (void)locationManagerDidChangeAuthorization:(CLLocationManager *)manager {
    CLAuthorizationStatus st = manager.authorizationStatus;
    if(st == kCLAuthorizationStatusNotDetermined) {
        return;
    }
    [self finishWithStatus:st];
}

- (void)finishWithStatus:(CLAuthorizationStatus)st {
    if(_finished) {
        return;
    }
    _finished = YES;
    _manager.delegate = nil;
    [g_activeRequesters removeObjectForKey:@(_reqId)];
    BOOL granted = (st == kCLAuthorizationStatusAuthorizedAlways || st == kCLAuthorizationStatusAuthorized);
    invokePermissionCallback(_reqId, granted);
}

@end

@interface MapkBluetoothRequester : NSObject <CBCentralManagerDelegate>
@property (nonatomic, assign) jlong reqId;
@property (nonatomic, strong) CBCentralManager *central;
@property (nonatomic, assign) BOOL finished;
@end

@implementation MapkBluetoothRequester

- (instancetype)initWithReqId:(jlong)reqId {
    self = [super init];
    if(self) {
        _reqId = reqId;
        _finished = NO;
        _central = [[CBCentralManager alloc] initWithDelegate:self
                                                       queue:dispatch_get_main_queue()
                                                     options:@{CBCentralManagerOptionShowPowerAlertKey: @NO}];
    }
    return self;
}

- (void)start {
    CBManagerAuthorization st = [CBManager authorization];
    if(st != CBManagerAuthorizationNotDetermined) {
        [self finishWithAuth:st];
        return;
    }
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(60 * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        [self finishWithAuth:[CBManager authorization]];
    });
}

- (void)centralManagerDidUpdateState:(CBCentralManager *)central {
    CBManagerAuthorization st = [CBManager authorization];
    if(st == CBManagerAuthorizationNotDetermined) {
        return;
    }
    [self finishWithAuth:st];
}

- (void)finishWithAuth:(CBManagerAuthorization)st {
    if(_finished) {
        return;
    }
    _finished = YES;
    _central.delegate = nil;
    [g_activeRequesters removeObjectForKey:@(_reqId)];
    invokePermissionCallback(_reqId, st == CBManagerAuthorizationAllowedAlways);
}

@end

@interface MapkNotificationDelegate : NSObject <UNUserNotificationCenterDelegate>
@end

@implementation MapkNotificationDelegate

- (void)userNotificationCenter:(UNUserNotificationCenter *)center
       willPresentNotification:(UNNotification *)notification
         withCompletionHandler:(void (^)(UNNotificationPresentationOptions options))completionHandler {
    UNNotificationPresentationOptions opts = UNNotificationPresentationOptionBanner | UNNotificationPresentationOptionList;
    if(notification.request.content.sound != nil) {
        opts |= UNNotificationPresentationOptionSound;
    }
    completionHandler(opts);
}

- (void)userNotificationCenter:(UNUserNotificationCenter *)center
didReceiveNotificationResponse:(UNNotificationResponse *)response
         withCompletionHandler:(void (^)(void))completionHandler {
    NSString *notifId = response.notification.request.identifier ?: @"";
    NSString *actionId = response.actionIdentifier ?: @"";
    if([actionId isEqualToString:UNNotificationDefaultActionIdentifier]) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [NSApp activateIgnoringOtherApps:YES];
        });
        invokeNotifActionCallback(notifId, -1);
    } else if([actionId isEqualToString:UNNotificationDismissActionIdentifier]) {
        invokeNotifDismissedCallback(notifId);
    } else if([actionId hasPrefix:@"action_"]) {
        jint idx = (jint)[[actionId substringFromIndex:7] intValue];
        invokeNotifActionCallback(notifId, idx);
    }
    completionHandler();
}

@end

static void ensureNotificationDelegate(void) {
    if(!isBundledApp()) {
        return;
    }
    if(g_notifDelegate == nil) {
        g_notifDelegate = [[MapkNotificationDelegate alloc] init];
        [UNUserNotificationCenter currentNotificationCenter].delegate = g_notifDelegate;
    }
}

JNIEXPORT jboolean JNICALL Java_mapk_runtime_MacSystemBridge_nativeIsBundledApp
  (JNIEnv *env, jclass cls) {
    ensureSysInit(env, cls);
    return isBundledApp() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacSystemBridge_nativeInitNotifications
  (JNIEnv *env, jclass cls) {
    ensureSysInit(env, cls);
    if(!isBundledApp()) {
        return;
    }
    dispatch_async(dispatch_get_main_queue(), ^{
        ensureNotificationDelegate();
    });
}

JNIEXPORT jint JNICALL Java_mapk_runtime_MacSystemBridge_nativeCheckPermission
  (JNIEnv *env, jclass cls, jstring jKey) {
    ensureSysInit(env, cls);
    NSString *key = nsStr(env, jKey);
    return checkPermissionStatus(key);
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacSystemBridge_nativeRequestPermission
  (JNIEnv *env, jclass cls, jlong reqId, jstring jKey, jstring jAppName) {
    ensureSysInit(env, cls);
    NSString *key = nsStr(env, jKey);
    NSString *appName = nsStr(env, jAppName);
    if(key == nil || [key length] < 1) {
        invokePermissionCallback(reqId, YES);
        return;
    }

    jint current = checkPermissionStatus(key);
    if(current == STATUS_GRANTED) {
        invokePermissionCallback(reqId, YES);
        return;
    }
    if(current == STATUS_DENIED) {
        invokePermissionCallback(reqId, NO);
        return;
    }

    if([key isEqualToString:@"notifications"]) {
        if(!isBundledApp()) {
            invokePermissionCallback(reqId, YES);
            return;
        }
        ensureNotificationDelegate();
        UNAuthorizationOptions opts = UNAuthorizationOptionAlert | UNAuthorizationOptionSound | UNAuthorizationOptionBadge;
        [[UNUserNotificationCenter currentNotificationCenter] requestAuthorizationWithOptions:opts completionHandler:^(BOOL granted, NSError * _Nullable error) {
            invokePermissionCallback(reqId, granted);
        }];
        return;
    }

    if([key isEqualToString:@"camera"]) {
        if(isBundledApp() && !hasUsageDescription(@"NSCameraUsageDescription")) {
            showFallbackAlert(reqId, key, appName);
            return;
        }
        [AVCaptureDevice requestAccessForMediaType:AVMediaTypeVideo completionHandler:^(BOOL granted) {
            invokePermissionCallback(reqId, granted);
        }];
        return;
    }

    if([key isEqualToString:@"microphone"]) {
        if(isBundledApp() && !hasUsageDescription(@"NSMicrophoneUsageDescription")) {
            showFallbackAlert(reqId, key, appName);
            return;
        }
        [AVCaptureDevice requestAccessForMediaType:AVMediaTypeAudio completionHandler:^(BOOL granted) {
            invokePermissionCallback(reqId, granted);
        }];
        return;
    }

    if([key isEqualToString:@"contacts"]) {
        if(!isBundledApp() || !hasUsageDescription(@"NSContactsUsageDescription")) {
            showFallbackAlert(reqId, key, appName);
            return;
        }
        CNContactStore *store = [[CNContactStore alloc] init];
        [store requestAccessForEntityType:CNEntityTypeContacts completionHandler:^(BOOL granted, NSError * _Nullable error) {
            invokePermissionCallback(reqId, granted);
        }];
        return;
    }

    if([key isEqualToString:@"calendar"]) {
        BOOL hasDesc = hasUsageDescription(@"NSCalendarsFullAccessUsageDescription")
            || hasUsageDescription(@"NSCalendarsUsageDescription");
        if(!isBundledApp() || !hasDesc) {
            showFallbackAlert(reqId, key, appName);
            return;
        }
        EKEventStore *store = [[EKEventStore alloc] init];
        if(@available(macOS 14.0, *)) {
            [store requestFullAccessToEventsWithCompletion:^(BOOL granted, NSError * _Nullable error) {
                invokePermissionCallback(reqId, granted);
            }];
        } else {
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wdeprecated-declarations"
            [store requestAccessToEntityType:EKEntityTypeEvent completion:^(BOOL granted, NSError * _Nullable error) {
                invokePermissionCallback(reqId, granted);
            }];
#pragma clang diagnostic pop
        }
        return;
    }

    if([key isEqualToString:@"photos"]) {
        if(!isBundledApp() || !hasUsageDescription(@"NSPhotoLibraryUsageDescription")) {
            showFallbackAlert(reqId, key, appName);
            return;
        }
        [PHPhotoLibrary requestAuthorizationForAccessLevel:PHAccessLevelReadWrite handler:^(PHAuthorizationStatus status) {
            invokePermissionCallback(reqId, status == PHAuthorizationStatusAuthorized || status == PHAuthorizationStatusLimited);
        }];
        return;
    }

    if([key isEqualToString:@"location"]) {
        BOOL hasDesc = hasUsageDescription(@"NSLocationWhenInUseUsageDescription")
            || hasUsageDescription(@"NSLocationUsageDescription");
        if(!isBundledApp() || !hasDesc) {
            showFallbackAlert(reqId, key, appName);
            return;
        }
        dispatch_async(dispatch_get_main_queue(), ^{
            if(g_activeRequesters == nil) {
                g_activeRequesters = [[NSMutableDictionary alloc] init];
            }
            MapkLocationRequester *req = [[MapkLocationRequester alloc] initWithReqId:reqId];
            g_activeRequesters[@(reqId)] = req;
            [req start];
        });
        return;
    }

    if([key isEqualToString:@"bluetooth"]) {
        if(!isBundledApp() || !hasUsageDescription(@"NSBluetoothAlwaysUsageDescription")) {
            showFallbackAlert(reqId, key, appName);
            return;
        }
        dispatch_async(dispatch_get_main_queue(), ^{
            if(g_activeRequesters == nil) {
                g_activeRequesters = [[NSMutableDictionary alloc] init];
            }
            MapkBluetoothRequester *req = [[MapkBluetoothRequester alloc] initWithReqId:reqId];
            g_activeRequesters[@(reqId)] = req;
            [req start];
        });
        return;
    }

    invokePermissionCallback(reqId, YES);
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacSystemBridge_nativeShowNotification
  (JNIEnv *env, jclass cls, jstring jId, jstring jTitle, jstring jSubtitle, jstring jBody,
   jboolean jSilent, jobjectArray jActionLabels) {
    ensureSysInit(env, cls);
    if(!isBundledApp()) {
        return;
    }
    NSString *notifId = nsStr(env, jId) ?: @"default";
    NSString *title = nsStr(env, jTitle) ?: @"";
    NSString *subtitle = nsStr(env, jSubtitle) ?: @"";
    NSString *body = nsStr(env, jBody) ?: @"";
    BOOL silent = (jSilent == JNI_TRUE);

    jsize actionCount = jActionLabels != NULL ? (*env)->GetArrayLength(env, jActionLabels) : 0;
    NSMutableArray<NSString *> *actionLabels = [NSMutableArray arrayWithCapacity:(NSUInteger)actionCount];
    for(jsize i = 0; i < actionCount; i++) {
        jstring jLbl = (jstring)(*env)->GetObjectArrayElement(env, jActionLabels, i);
        NSString *lbl = nsStr(env, jLbl);
        if(lbl != nil && [lbl length] > 0) {
            [actionLabels addObject:lbl];
        }
        if(jLbl) {
            (*env)->DeleteLocalRef(env, jLbl);
        }
    }

    dispatch_async(dispatch_get_main_queue(), ^{
        ensureNotificationDelegate();
        UNUserNotificationCenter *center = [UNUserNotificationCenter currentNotificationCenter];
        UNMutableNotificationContent *content = [[UNMutableNotificationContent alloc] init];
        content.title = title;
        if([subtitle length] > 0) {
            content.subtitle = subtitle;
        }
        content.body = body;
        content.sound = silent ? nil : [UNNotificationSound defaultSound];

        if([actionLabels count] > 0) {
            NSMutableArray<UNNotificationAction *> *actions = [NSMutableArray arrayWithCapacity:[actionLabels count]];
            for(NSUInteger i = 0; i < [actionLabels count]; i++) {
                NSString *actId = [NSString stringWithFormat:@"action_%lu", (unsigned long)i];
                UNNotificationAction *act = [UNNotificationAction actionWithIdentifier:actId
                                                                                 title:actionLabels[i]
                                                                               options:UNNotificationActionOptionForeground];
                [actions addObject:act];
            }
            NSString *catId = [@"cat_" stringByAppendingString:notifId];
            UNNotificationCategory *cat = [UNNotificationCategory categoryWithIdentifier:catId
                                                                                 actions:actions
                                                                       intentIdentifiers:@[]
                                                                                 options:UNNotificationCategoryOptionCustomDismissAction];
            if(g_notifCategories == nil) {
                g_notifCategories = [[NSMutableDictionary alloc] init];
            }
            g_notifCategories[catId] = cat;
            [center setNotificationCategories:[NSSet setWithArray:[g_notifCategories allValues]]];
            content.categoryIdentifier = catId;
        }

        UNNotificationRequest *req = [UNNotificationRequest requestWithIdentifier:notifId content:content trigger:nil];
        [center getNotificationSettingsWithCompletionHandler:^(UNNotificationSettings *settings) {
            if(settings.authorizationStatus == UNAuthorizationStatusNotDetermined) {
                UNAuthorizationOptions opts = UNAuthorizationOptionAlert | UNAuthorizationOptionSound | UNAuthorizationOptionBadge;
                [center requestAuthorizationWithOptions:opts completionHandler:^(BOOL granted, NSError * _Nullable error) {
                    if(granted) {
                        [center addNotificationRequest:req withCompletionHandler:^(NSError * _Nullable addErr) {
                            if(addErr != nil) {
                                NSLog(@"[mAPK] Notification error for %@: %@", notifId, addErr);
                            }
                        }];
                    }
                }];
            } else if(settings.authorizationStatus == UNAuthorizationStatusAuthorized
                    || settings.authorizationStatus == UNAuthorizationStatusProvisional) {
                [center addNotificationRequest:req withCompletionHandler:^(NSError * _Nullable addErr) {
                    if(addErr != nil) {
                        NSLog(@"[mAPK] Notification error for %@: %@", notifId, addErr);
                    }
                }];
            }
        }];
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacSystemBridge_nativeCancelNotification
  (JNIEnv *env, jclass cls, jstring jId) {
    ensureSysInit(env, cls);
    if(!isBundledApp()) {
        return;
    }
    NSString *notifId = nsStr(env, jId);
    if(notifId == nil || [notifId length] < 1) {
        return;
    }
    dispatch_async(dispatch_get_main_queue(), ^{
        if(g_notifCategories != nil) {
            NSString *catId = [@"cat_" stringByAppendingString:notifId];
            if(g_notifCategories[catId] != nil) {
                [g_notifCategories removeObjectForKey:catId];
                [[UNUserNotificationCenter currentNotificationCenter]
                    setNotificationCategories:[NSSet setWithArray:[g_notifCategories allValues]]];
            }
        }
        UNUserNotificationCenter *center = [UNUserNotificationCenter currentNotificationCenter];
        [center removeDeliveredNotificationsWithIdentifiers:@[notifId]];
        [center removePendingNotificationRequestsWithIdentifiers:@[notifId]];
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacSystemBridge_nativeCancelAllNotifications
  (JNIEnv *env, jclass cls) {
    ensureSysInit(env, cls);
    if(!isBundledApp()) {
        return;
    }
    dispatch_async(dispatch_get_main_queue(), ^{
        if(g_notifCategories != nil) {
            [g_notifCategories removeAllObjects];
            [[UNUserNotificationCenter currentNotificationCenter] setNotificationCategories:[NSSet set]];
        }
        UNUserNotificationCenter *center = [UNUserNotificationCenter currentNotificationCenter];
        [center removeAllDeliveredNotifications];
        [center removeAllPendingNotificationRequests];
    });
}

static ITLibrary *ensureMusicLibrary(BOOL reload) {
    static dispatch_once_t onceToken;
    dispatch_once(&onceToken, ^{
        g_musicLock = [[NSObject alloc] init];
    });
    @synchronized(g_musicLock) {
        if(g_musicLibrary == nil) {
            NSError *err = nil;
            g_musicLibrary = [ITLibrary libraryWithAPIVersion:@"1.0" error:&err];
            if(err != nil) {
                g_musicLibrary = nil;
                return nil;
            }
        } else if(reload) {
            [g_musicLibrary reloadData];
        }
        return g_musicLibrary;
    }
}

static jint mapAppleMusicKind(ITLibMediaItemMediaKind kind) {
    switch(kind) {
        case ITLibMediaItemMediaKindSong:
            return 1;
        case ITLibMediaItemMediaKindPodcast:
            return 2;
        case ITLibMediaItemMediaKindAudiobook:
            return 3;
        default:
            return 0;
    }
}

JNIEXPORT jobjectArray JNICALL Java_mapk_runtime_MacSystemBridge_nativeQueryAppleMusicTracks
  (JNIEnv *env, jclass cls) {
    ensureSysInit(env, cls);
    @autoreleasepool {
        ITLibrary *lib = ensureMusicLibrary(YES);
        if(lib == nil) {
            return NULL;
        }
        NSFileManager *fm = [NSFileManager defaultManager];
        NSMutableArray<ITLibMediaItem *> *matches = [NSMutableArray array];
        NSMutableArray<NSNumber *> *kinds = [NSMutableArray array];
        for(ITLibMediaItem *item in lib.allMediaItems) {
            if(item.isDRMProtected || item.locationType != ITLibMediaItemLocationTypeFile || item.location == nil) {
                continue;
            }
            if(![item.location isFileURL]) {
                continue;
            }
            jint kind = mapAppleMusicKind(item.mediaKind);
            if(kind < 1) {
                continue;
            }
            NSString *path = item.location.path;
            if(path == nil || [path length] < 1 || ![fm fileExistsAtPath:path]) {
                continue;
            }
            [matches addObject:item];
            [kinds addObject:@(kind)];
        }

        jclass strCls = (*env)->FindClass(env, "java/lang/String");
        jclass strArrCls = (*env)->FindClass(env, "[Ljava/lang/String;");
        if(strCls == NULL || strArrCls == NULL) {
            return NULL;
        }
        jobjectArray outer = (*env)->NewObjectArray(env, (jsize)[matches count], strArrCls, NULL);
        if(outer == NULL) {
            return NULL;
        }

        for(NSUInteger idx = 0; idx < [matches count]; idx++) {
            ITLibMediaItem *item = matches[idx];
            ITLibAlbum *album = item.album;
            ITLibArtist *artist = item.artist;
            NSDate *added = item.addedDate;
            NSDate *modified = item.modifiedDate;
            long long itemId = item.persistentID != nil ? [item.persistentID longLongValue] : 0LL;
            long long albumId = (album != nil && album.persistentID != nil) ? [album.persistentID longLongValue] : 0LL;
            long long artistId = (artist != nil && artist.persistentID != nil) ? [artist.persistentID longLongValue] : 0LL;
            long long addedSec = added != nil ? (long long)[added timeIntervalSince1970] : 0LL;
            long long modifiedSec = modified != nil ? (long long)[modified timeIntervalSince1970] : 0LL;

            NSArray<NSString *> *vals = @[
                [NSString stringWithFormat:@"%lld", itemId],
                item.location.path ?: @"",
                item.title ?: @"",
                (artist != nil && artist.name != nil) ? artist.name : @"",
                (album != nil && album.title != nil) ? album.title : @"",
                (album != nil && album.albumArtist != nil) ? album.albumArtist : @"",
                [NSString stringWithFormat:@"%lld", albumId],
                [NSString stringWithFormat:@"%lld", artistId],
                item.genre ?: @"",
                item.composer ?: @"",
                [NSString stringWithFormat:@"%llu", (unsigned long long)item.totalTime],
                [NSString stringWithFormat:@"%lu", (unsigned long)item.trackNumber],
                [NSString stringWithFormat:@"%lu", (unsigned long)(album != nil ? album.discNumber : 0)],
                [NSString stringWithFormat:@"%lu", (unsigned long)item.year],
                [NSString stringWithFormat:@"%llu", item.fileSize],
                [NSString stringWithFormat:@"%lld", addedSec],
                [NSString stringWithFormat:@"%lld", modifiedSec],
                [NSString stringWithFormat:@"%d", [kinds[idx] intValue]],
                item.hasArtworkAvailable ? @"1" : @"0"
            ];

            jobjectArray row = (*env)->NewObjectArray(env, (jsize)[vals count], strCls, NULL);
            if(row == NULL) {
                return NULL;
            }
            for(NSUInteger c = 0; c < [vals count]; c++) {
                jstring jVal = jStr(env, vals[c]);
                (*env)->SetObjectArrayElement(env, row, (jsize)c, jVal);
                if(jVal != NULL) {
                    (*env)->DeleteLocalRef(env, jVal);
                }
            }
            (*env)->SetObjectArrayElement(env, outer, (jsize)idx, row);
            (*env)->DeleteLocalRef(env, row);
        }
        return outer;
    }
}

JNIEXPORT jbyteArray JNICALL Java_mapk_runtime_MacSystemBridge_nativeReadAppleMusicArtwork
  (JNIEnv *env, jclass cls, jlong jPersistentId) {
    ensureSysInit(env, cls);
    @autoreleasepool {
        ITLibrary *lib = ensureMusicLibrary(NO);
        if(lib == nil) {
            return NULL;
        }
        for(ITLibMediaItem *item in lib.allMediaItems) {
            if(item.persistentID != nil && [item.persistentID longLongValue] == (long long)jPersistentId) {
                NSData *data = item.artwork != nil ? item.artwork.imageData : nil;
                if(data == nil || [data length] < 1) {
                    return NULL;
                }
                jbyteArray out = (*env)->NewByteArray(env, (jsize)[data length]);
                if(out != NULL) {
                    (*env)->SetByteArrayRegion(env, out, 0, (jsize)[data length], (const jbyte *)[data bytes]);
                }
                return out;
            }
        }
        return NULL;
    }
}

JNIEXPORT jboolean JNICALL Java_mapk_runtime_MacSystemBridge_nativeCloneFile
  (JNIEnv *env, jclass cls, jstring jSrc, jstring jDst) {
    ensureSysInit(env, cls);
    @autoreleasepool {
        NSString *src = nsStr(env, jSrc);
        NSString *dst = nsStr(env, jDst);
        if(src == nil || dst == nil || [src length] < 1 || [dst length] < 1) {
            return JNI_FALSE;
        }
        const char *cSrc = [src fileSystemRepresentation];
        const char *cDst = [dst fileSystemRepresentation];
        unlink(cDst);
        int rc = clonefile(cSrc, cDst, 0);
        return rc == 0 ? JNI_TRUE : JNI_FALSE;
    }
}

JNIEXPORT jint JNICALL Java_mapk_runtime_MacSystemBridge_nativeOpenFd
  (JNIEnv *env, jclass cls, jstring jPath, jint pfdMode) {
    ensureSysInit(env, cls);
    @autoreleasepool {
        NSString *path = nsStr(env, jPath);
        if(path == nil || [path length] < 1) {
            return -1;
        }
        int acc = (int) pfdMode & 0x30000000;
        int flags = O_CLOEXEC;
        if(acc == 0x30000000) {
            flags |= O_RDWR;
        } else if(acc == 0x20000000) {
            flags |= O_WRONLY;
        } else {
            flags |= O_RDONLY;
        }
        if((pfdMode & 0x08000000) != 0) {
            flags |= O_CREAT;
        }
        if((pfdMode & 0x04000000) != 0) {
            flags |= O_TRUNC;
        }
        if((pfdMode & 0x02000000) != 0) {
            flags |= O_APPEND;
        }
        return (jint) open([path fileSystemRepresentation], flags, 0644);
    }
}

JNIEXPORT jint JNICALL Java_mapk_runtime_MacSystemBridge_nativeDupFd
  (JNIEnv *env, jclass cls, jint fd) {
    ensureSysInit(env, cls);
    if(fd < 0) {
        return -1;
    }
    return (jint) fcntl((int) fd, F_DUPFD_CLOEXEC, 0);
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacSystemBridge_nativeCloseFd
  (JNIEnv *env, jclass cls, jint fd) {
    ensureSysInit(env, cls);
    if(fd >= 0) {
        close((int) fd);
    }
}

JNIEXPORT jboolean JNICALL Java_mapk_runtime_MacSystemBridge_nativeIsDarkMode
  (JNIEnv *env, jclass cls) {
    ensureSysInit(env, cls);
    @autoreleasepool {
        return readSystemDarkMode() ? JNI_TRUE : JNI_FALSE;
    }
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacSystemBridge_nativeStartAppearanceObserver
  (JNIEnv *env, jclass cls) {
    ensureSysInit(env, cls);
    dispatch_async(dispatch_get_main_queue(), ^{
        if(g_appearanceObserver == nil) {
            g_appearanceObserver = [[NSDistributedNotificationCenter defaultCenter]
                addObserverForName:@"AppleInterfaceThemeChangedNotification"
                object:nil
                queue:[NSOperationQueue mainQueue]
                usingBlock:^(NSNotification *note) {
                    (void)note;
                    invokeAppearanceChanged(readSystemDarkMode());
                }];
        }
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacSystemBridge_nativePickFiles
  (JNIEnv *env, jclass cls, jlong reqId, jstring jMode, jobjectArray jMimeTypes,
   jboolean jAllowMultiple, jint jMaxCount, jstring jStagingDir) {
    ensureSysInit(env, cls);
    @autoreleasepool {
        NSString *mode = nsStr(env, jMode) ?: @"files";
        NSString *stagingDir = nsStr(env, jStagingDir) ?: @"";
        BOOL allowMultiple = (jAllowMultiple == JNI_TRUE);
        NSInteger maxCount = (NSInteger) jMaxCount;

        jsize mimeCount = jMimeTypes != NULL ? (*env)->GetArrayLength(env, jMimeTypes) : 0;
        NSMutableArray<NSString *> *mimeTypes = [NSMutableArray arrayWithCapacity:(NSUInteger)mimeCount];
        for(jsize i = 0; i < mimeCount; i++) {
            jstring jMime = (jstring)(*env)->GetObjectArrayElement(env, jMimeTypes, i);
            NSString *m = nsStr(env, jMime);
            if(m != nil && [m length] > 0) {
                [mimeTypes addObject:m];
            }
            if(jMime) {
                (*env)->DeleteLocalRef(env, jMime);
            }
        }

        BOOL hasImageMime = NO;
        BOOL hasVideoMime = NO;
        BOOL hasWildcard = NO;
        for(NSString *raw in mimeTypes) {
            NSString *lower = [raw lowercaseString];
            if([lower isEqualToString:@"*/*"]) {
                hasWildcard = YES;
            } else if([lower hasPrefix:@"image/"]) {
                hasImageMime = YES;
            } else if([lower hasPrefix:@"video/"]) {
                hasVideoMime = YES;
            }
        }
        BOOL wantImages = hasWildcard || (!hasImageMime && !hasVideoMime) || hasImageMime;
        BOOL wantVideos = hasWildcard || (!hasImageMime && !hasVideoMime) || hasVideoMime;

        dispatch_async(dispatch_get_main_queue(), ^{
            NSWindow *parent = findActiveParentWindow();
            if([mode isEqualToString:@"photos"]) {
                if(@available(macOS 13.0, *)) {
                    if(g_activePickers == nil) {
                        g_activePickers = [[NSMutableDictionary alloc] init];
                    }
                    MapkPhotoPickerSession *session = [[MapkPhotoPickerSession alloc] init];
                    session.reqId = reqId;
                    session.mimeTypes = mimeTypes;
                    session.allowMultiple = allowMultiple;
                    session.maxCount = maxCount;
                    session.wantImages = wantImages;
                    session.wantVideos = wantVideos;
                    session.stagingDir = stagingDir;
                    session.parentWindow = parent;
                    g_activePickers[@(reqId)] = session;
                    [session start];
                    return;
                }
            }
            openFilePanelWithReqId(reqId, mimeTypes, allowMultiple, parent);
        });
    }
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacSystemBridge_nativeShowConfirmDialog
  (JNIEnv *env, jclass cls, jlong reqId, jstring jTitle, jstring jMessage,
   jstring jConfirmLabel, jstring jCancelLabel, jbyteArray jIconPng) {
    ensureSysInit(env, cls);
    @autoreleasepool {
        NSString *title = nsStr(env, jTitle) ?: @"Confirm";
        NSString *message = nsStr(env, jMessage) ?: @"";
        NSString *confirmLabel = nsStr(env, jConfirmLabel) ?: @"Install";
        NSString *cancelLabel = nsStr(env, jCancelLabel) ?: @"Cancel";

        NSData *iconData = nil;
        if(jIconPng != NULL) {
            jsize len = (*env)->GetArrayLength(env, jIconPng);
            if(len > 0) {
                jbyte *bytes = (*env)->GetByteArrayElements(env, jIconPng, NULL);
                if(bytes != NULL) {
                    iconData = [NSData dataWithBytes:bytes length:(NSUInteger)len];
                    (*env)->ReleaseByteArrayElements(env, jIconPng, bytes, JNI_ABORT);
                }
            }
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            NSAlert *alert = [[NSAlert alloc] init];
            alert.alertStyle = NSAlertStyleInformational;
            alert.messageText = title;
            alert.informativeText = message;
            if(iconData != nil && [iconData length] > 0) {
                NSImage *img = [[NSImage alloc] initWithData:iconData];
                if(img != nil) {
                    alert.icon = img;
                }
            }
            [alert addButtonWithTitle:confirmLabel];
            [alert addButtonWithTitle:cancelLabel];

            NSWindow *parent = findActiveParentWindow();
            if(parent != nil) {
                [alert beginSheetModalForWindow:parent completionHandler:^(NSModalResponse resp) {
                    invokeConfirmCallback(reqId, resp == NSAlertFirstButtonReturn);
                }];
            } else {
                NSModalResponse resp = [alert runModal];
                invokeConfirmCallback(reqId, resp == NSAlertFirstButtonReturn);
            }
        });
    }
}

JNIEXPORT jdoubleArray JNICALL Java_mapk_runtime_MacSystemBridge_nativeGetLastLocation
  (JNIEnv *env, jclass cls) {
    ensureSysInit(env, cls);
    @autoreleasepool {
        if(checkLocationNativeStatus() != STATUS_GRANTED) {
            return NULL;
        }
        CLLocationManager *mgr = getSharedLocationManager();
        CLLocation *loc = mgr.location;
        if(loc == nil) {
            return NULL;
        }
        jdouble vals[6];
        vals[0] = (jdouble)loc.coordinate.latitude;
        vals[1] = (jdouble)loc.coordinate.longitude;
        vals[2] = (jdouble)loc.altitude;
        vals[3] = (jdouble)loc.horizontalAccuracy;
        vals[4] = (jdouble)(loc.speed >= 0.0 ? loc.speed : 0.0);
        vals[5] = (jdouble)([loc.timestamp timeIntervalSince1970] * 1000.0);
        jdoubleArray arr = (*env)->NewDoubleArray(env, 6);
        if(arr != NULL) {
            (*env)->SetDoubleArrayRegion(env, arr, 0, 6, vals);
        }
        return arr;
    }
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacSystemBridge_nativeSetLocationUpdatesEnabled
  (JNIEnv *env, jclass cls, jboolean enabled) {
    ensureSysInit(env, cls);
    @autoreleasepool {
        if(checkLocationNativeStatus() != STATUS_GRANTED) {
            return;
        }
        BOOL enable = (enabled == JNI_TRUE);
        dispatch_async(dispatch_get_main_queue(), ^{
            CLLocationManager *mgr = getSharedLocationManager();
            if(enable) {
                [mgr startUpdatingLocation];
            } else {
                [mgr stopUpdatingLocation];
            }
        });
    }
}
