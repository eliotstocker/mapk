#import <Cocoa/Cocoa.h>
#import <jni.h>
#include <math.h>

static JavaVM *g_chromeJvm = NULL;
static jclass g_chromeClass = NULL;
static jmethodID g_onBackClicked = NULL;
static jmethodID g_onTitlebarHeight = NULL;

static void ensureChromeInit(JNIEnv *env, jclass cls) {
    if(g_chromeJvm == NULL) {
        (*env)->GetJavaVM(env, &g_chromeJvm);
    }
    if(g_chromeClass == NULL && cls != NULL) {
        g_chromeClass = (*env)->NewGlobalRef(env, cls);
        g_onBackClicked = (*env)->GetStaticMethodID(env, g_chromeClass, "onBackClicked", "(J)V");
        g_onTitlebarHeight = (*env)->GetStaticMethodID(env, g_chromeClass, "onTitlebarHeight", "(JI)V");
    }
}

static JNIEnv *getChromeEnv(BOOL *didAttach) {
    *didAttach = NO;
    if(g_chromeJvm == NULL) {
        return NULL;
    }
    JNIEnv *env = NULL;
    jint status = (*g_chromeJvm)->GetEnv(g_chromeJvm, (void **)&env, JNI_VERSION_1_8);
    if(status == JNI_EDETACHED) {
        if((*g_chromeJvm)->AttachCurrentThreadAsDaemon(g_chromeJvm, (void **)&env, NULL) == 0) {
            *didAttach = YES;
        } else {
            env = NULL;
        }
    }
    return env;
}

static void releaseChromeEnv(BOOL didAttach) {
    if(didAttach && ![NSThread isMainThread] && g_chromeJvm != NULL) {
        (*g_chromeJvm)->DetachCurrentThread(g_chromeJvm);
    }
}

static NSString *chromeNsStr(JNIEnv *env, jstring jstr) {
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

static void invokeBackClicked(jlong windowId) {
    BOOL attached = NO;
    JNIEnv *env = getChromeEnv(&attached);
    if(env != NULL && g_chromeClass != NULL && g_onBackClicked != NULL) {
        (*env)->CallStaticVoidMethod(env, g_chromeClass, g_onBackClicked, windowId);
    }
    releaseChromeEnv(attached);
}

static void invokeTitlebarHeight(jlong windowId, jint heightPx) {
    BOOL attached = NO;
    JNIEnv *env = getChromeEnv(&attached);
    if(env != NULL && g_chromeClass != NULL && g_onTitlebarHeight != NULL) {
        (*env)->CallStaticVoidMethod(env, g_chromeClass, g_onTitlebarHeight, windowId, heightPx);
    }
    releaseChromeEnv(attached);
}

@interface MapkWindowChromeController : NSObject
@property (nonatomic, assign) jlong windowId;
@property (nonatomic, copy) NSString *windowTitle;
@property (nonatomic, weak) NSWindow *hostWindow;
@property (nonatomic, strong) NSTitlebarAccessoryViewController *backAccessory;
@property (nonatomic, strong) NSButton *backButton;
@property (nonatomic, assign) BOOL backEnabled;
@property (nonatomic, assign) BOOL detached;
@property (nonatomic, assign) int titlebarHeight;
@end

static NSMutableDictionary<NSNumber *, MapkWindowChromeController *> *g_chromes = nil;

@implementation MapkWindowChromeController

- (instancetype)initWithId:(jlong)windowId title:(NSString *)title {
    self = [super init];
    if(self) {
        _windowId = windowId;
        _windowTitle = [title copy] ?: @"";
        _titlebarHeight = 28;
    }
    return self;
}

- (NSWindow *)findHostWindow {
    NSArray<NSWindow *> *windows = [NSApp windows];
    for(NSWindow *win in windows) {
        if(_windowTitle.length > 0 && [win.title isEqualToString:_windowTitle]) {
            return win;
        }
    }
    for(NSWindow *win in windows) {
        if(win.isVisible && win.contentView != nil) {
            return win;
        }
    }
    return nil;
}

- (void)installOnWindow:(NSWindow *)win {
    _hostWindow = win;
    CGFloat rawH = win.frame.size.height - win.contentLayoutRect.size.height;
    int titlebarH = (rawH > 10.0 && rawH < 80.0) ? (int)llround(rawH) : 28;
    _titlebarHeight = titlebarH;

    NSTitlebarAccessoryViewController *acc = [[NSTitlebarAccessoryViewController alloc] init];
    acc.layoutAttribute = NSLayoutAttributeLeading;

    NSView *container = [[NSView alloc] initWithFrame:NSMakeRect(0, 0, 32, titlebarH)];
    NSButton *btn = [[NSButton alloc] initWithFrame:NSMakeRect(4, 0, 24, 22)];
    btn.translatesAutoresizingMaskIntoConstraints = NO;
    NSImage *chevron = [NSImage imageWithSystemSymbolName:@"chevron.left" accessibilityDescription:@"Back"];
    if(chevron != nil) {
        NSImageSymbolConfiguration *cfg = [NSImageSymbolConfiguration configurationWithPointSize:13 weight:NSFontWeightMedium];
        btn.image = [chevron imageWithSymbolConfiguration:cfg] ?: chevron;
        btn.imagePosition = NSImageOnly;
    } else {
        btn.title = @"‹";
        btn.imagePosition = NSNoImage;
    }
    btn.bezelStyle = NSBezelStyleAccessoryBarAction;
    btn.bordered = YES;
    btn.showsBorderOnlyWhileMouseInside = YES;
    btn.toolTip = @"Back";
    btn.enabled = _backEnabled;
    btn.target = self;
    btn.action = @selector(handleBackButton:);

    [container addSubview:btn];
    [NSLayoutConstraint activateConstraints:@[
        [btn.widthAnchor constraintEqualToConstant:24],
        [btn.heightAnchor constraintEqualToConstant:22],
        [btn.leadingAnchor constraintEqualToAnchor:container.leadingAnchor constant:4],
        [btn.centerYAnchor constraintEqualToAnchor:container.centerYAnchor]
    ]];

    acc.view = container;
    _backAccessory = acc;
    _backButton = btn;
    [win addTitlebarAccessoryViewController:acc];

    invokeTitlebarHeight(_windowId, titlebarH);
}

- (void)attachWithRetries:(int)remaining {
    if(_detached) {
        return;
    }
    NSWindow *win = [self findHostWindow];
    if(win != nil && win.contentView != nil) {
        [self installOnWindow:win];
        return;
    }
    if(remaining > 0) {
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(30 * NSEC_PER_MSEC)), dispatch_get_main_queue(), ^{
            [self attachWithRetries:remaining - 1];
        });
    }
}

- (void)applyBackEnabled:(BOOL)enabled {
    _backEnabled = enabled;
    if(_backButton != nil) {
        _backButton.enabled = enabled;
    }
}

- (void)handleBackButton:(id)sender {
    (void)sender;
    if(!_detached) {
        invokeBackClicked(_windowId);
    }
}

- (void)detach {
    _detached = YES;
    if(_hostWindow != nil && _backAccessory != nil) {
        NSUInteger idx = [_hostWindow.titlebarAccessoryViewControllers indexOfObjectIdenticalTo:_backAccessory];
        if(idx != NSNotFound) {
            [_hostWindow removeTitlebarAccessoryViewControllerAtIndex:idx];
        }
    }
    _backAccessory = nil;
    _backButton = nil;
    _hostWindow = nil;
}

@end

JNIEXPORT void JNICALL Java_mapk_runtime_MacWindowChrome_nativeAttach
  (JNIEnv *env, jclass cls, jlong windowId, jstring jTitle) {
    ensureChromeInit(env, cls);
    NSString *title = chromeNsStr(env, jTitle);
    dispatch_async(dispatch_get_main_queue(), ^{
        if(g_chromes == nil) {
            g_chromes = [[NSMutableDictionary alloc] init];
        }
        MapkWindowChromeController *ctrl = [[MapkWindowChromeController alloc] initWithId:windowId title:title];
        g_chromes[@(windowId)] = ctrl;
        [ctrl attachWithRetries:10];
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWindowChrome_nativeSetBackEnabled
  (JNIEnv *env, jclass cls, jlong windowId, jboolean enabled) {
    ensureChromeInit(env, cls);
    BOOL flag = enabled ? YES : NO;
    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWindowChromeController *ctrl = g_chromes[@(windowId)];
        if(ctrl != nil) {
            [ctrl applyBackEnabled:flag];
        }
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWindowChrome_nativeDetach
  (JNIEnv *env, jclass cls, jlong windowId) {
    ensureChromeInit(env, cls);
    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWindowChromeController *ctrl = g_chromes[@(windowId)];
        if(ctrl != nil) {
            [ctrl detach];
            [g_chromes removeObjectForKey:@(windowId)];
        }
    });
}
