#import <Cocoa/Cocoa.h>
#import <QuartzCore/QuartzCore.h>
#import <WebKit/WebKit.h>
#import <jni.h>
#include <stdlib.h>
#include <string.h>

static JavaVM *g_jvm = NULL;
static jclass g_bridgeClass = NULL;
static jmethodID g_onPageStarted = NULL;
static jmethodID g_onPageFinished = NULL;
static jmethodID g_onJsBridgeCall = NULL;
static jmethodID g_onEvalResult = NULL;

static JNIEnv *getEnv(BOOL *didAttach) {
    *didAttach = NO;
    if(g_jvm == NULL) {
        return NULL;
    }
    JNIEnv *env = NULL;
    jint status = (*g_jvm)->GetEnv(g_jvm, (void **)&env, JNI_VERSION_1_8);
    if(status == JNI_EDETACHED) {
        if((*g_jvm)->AttachCurrentThreadAsDaemon(g_jvm, (void **)&env, NULL) == 0) {
            *didAttach = YES;
        } else {
            env = NULL;
        }
    }
    return env;
}

static NSString *nsStringFromJString(JNIEnv *env, jstring jstr) {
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

static jstring jstringFromNSString(JNIEnv *env, NSString *str) {
    if(str == nil) {
        return NULL;
    }
    return (*env)->NewStringUTF(env, [str UTF8String]);
}

@interface MapkWebOverlayView : NSView {
    uint32_t *_pixels;
    int _imgWidth;
    int _imgHeight;
    NSRect _logicalRect;
    BOOL _active;
}
- (void)updateWithPixels:(uint32_t *)ownedPixels width:(int)w height:(int)h premultiplied:(BOOL)premult logicalRect:(NSRect)rect;
- (void)clearOverlay;
- (uint8_t)alphaAtSuperviewPoint:(NSPoint)pt;
- (void)applyFrame;
@end

static NSMutableDictionary<NSValue *, MapkWebOverlayView *> *g_overlays = nil;

static NSWindow *findWindowByTitle(NSString *title) {
    NSArray<NSWindow *> *windows = [NSApp windows];
    for(NSWindow *win in windows) {
        if(title.length > 0 && [win.title isEqualToString:title]) {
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

static MapkWebOverlayView *overlayForWindow(NSWindow *win) {
    if(win == nil || g_overlays == nil) {
        return nil;
    }
    return g_overlays[[NSValue valueWithPointer:(__bridge const void *)win]];
}

@implementation MapkWebOverlayView

- (instancetype)initWithFrame:(NSRect)frameRect {
    self = [super initWithFrame:frameRect];
    if(self) {
        self.wantsLayer = YES;
        self.layer.opaque = NO;
        self.layer.contentsGravity = kCAGravityResize;
        self.autoresizingMask = NSViewNotSizable;
    }
    return self;
}

- (void)dealloc {
    if(_pixels != NULL) {
        free(_pixels);
        _pixels = NULL;
    }
}

- (NSView *)hitTest:(NSPoint)point {
    (void)point;
    return nil;
}

- (void)applyFrame {
    NSView *content = self.superview;
    if(content == nil) {
        return;
    }
    CGFloat x = _logicalRect.origin.x;
    CGFloat y = _logicalRect.origin.y;
    CGFloat w = MAX(1.0, _logicalRect.size.width);
    CGFloat h = MAX(1.0, _logicalRect.size.height);
    CGFloat finalY = content.isFlipped ? y : (content.bounds.size.height - y - h);
    self.frame = NSMakeRect(x, finalY, w, h);
}

- (void)updateWithPixels:(uint32_t *)ownedPixels width:(int)w height:(int)h premultiplied:(BOOL)premult logicalRect:(NSRect)rect {
    if(_pixels != NULL) {
        free(_pixels);
    }
    _pixels = ownedPixels;
    _imgWidth = w;
    _imgHeight = h;
    _logicalRect = rect;
    _active = YES;

    size_t byteCount = (size_t)w * (size_t)h * 4;
    NSData *data = [NSData dataWithBytes:ownedPixels length:byteCount];
    CGDataProviderRef provider = CGDataProviderCreateWithCFData((__bridge CFDataRef)data);
    CGColorSpaceRef cs = CGColorSpaceCreateDeviceRGB();
    CGBitmapInfo info = kCGBitmapByteOrder32Little | (premult ? kCGImageAlphaPremultipliedFirst : kCGImageAlphaFirst);
    CGImageRef cgImg = CGImageCreate(
        (size_t)w, (size_t)h, 8, 32, (size_t)w * 4,
        cs, info, provider, NULL, false, kCGRenderingIntentDefault);
    CGColorSpaceRelease(cs);
    CGDataProviderRelease(provider);

    [self applyFrame];
    self.layer.contents = cgImg != NULL ? (__bridge id)cgImg : nil;
    if(cgImg != NULL) {
        CGImageRelease(cgImg);
    }
    self.hidden = NO;
}

- (void)clearOverlay {
    if(_pixels != NULL) {
        free(_pixels);
        _pixels = NULL;
    }
    _imgWidth = 0;
    _imgHeight = 0;
    _active = NO;
    self.layer.contents = nil;
    self.hidden = YES;
}

- (uint8_t)alphaAtSuperviewPoint:(NSPoint)pt {
    if(!_active || _pixels == NULL || _imgWidth < 1 || _imgHeight < 1 || self.superview == nil) {
        return 0;
    }
    double w = _logicalRect.size.width;
    double h = _logicalRect.size.height;
    if(w < 1.0 || h < 1.0) {
        return 0;
    }
    double lx = pt.x - _logicalRect.origin.x;
    double topY = self.superview.isFlipped ? pt.y : (self.superview.bounds.size.height - pt.y);
    double ly = topY - _logicalRect.origin.y;
    int px = (int)((lx / w) * _imgWidth);
    int py = (int)((ly / h) * _imgHeight);
    if(px < 0 || py < 0 || px >= _imgWidth || py >= _imgHeight) {
        return 0;
    }
    uint32_t argb = _pixels[(size_t)py * (size_t)_imgWidth + (size_t)px];
    return (uint8_t)((argb >> 24) & 0xFFU);
}

@end

@interface MapkWKWebView : WKWebView
@end

@implementation MapkWKWebView

- (NSView *)hitTest:(NSPoint)point {
    if(self.isHidden || !NSPointInRect(point, self.frame)) {
        return nil;
    }
    MapkWebOverlayView *overlay = overlayForWindow(self.window);
    if(overlay != nil && [overlay alphaAtSuperviewPoint:point] > 32) {
        return nil;
    }
    return [super hitTest:point];
}

@end

@interface MapkWebHost : NSObject <WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler>
@property (nonatomic, assign) jlong viewId;
@property (nonatomic, copy) NSString *windowTitle;
@property (nonatomic, assign) NSRect logicalRect;
@property (nonatomic, assign) BOOL desiredVisible;
@property (nonatomic, strong) MapkWKWebView *webView;
@property (nonatomic, strong) WKUserContentController *controller;
- (void)ensureAttached;
@end

static NSMutableDictionary<NSNumber *, MapkWebHost *> *g_hosts = nil;

@implementation MapkWebHost

- (instancetype)initWithId:(jlong)viewId title:(NSString *)title rect:(NSRect)rect {
    self = [super init];
    if(self) {
        _viewId = viewId;
        _windowTitle = [title copy];
        _logicalRect = rect;
        _desiredVisible = YES;
        _controller = [[WKUserContentController alloc] init];
        [_controller addScriptMessageHandler:self name:@"mapkBridge"];

        WKWebViewConfiguration *cfg = [[WKWebViewConfiguration alloc] init];
        cfg.userContentController = _controller;

        _webView = [[MapkWKWebView alloc] initWithFrame:NSMakeRect(0, 0, MAX(1, rect.size.width), MAX(1, rect.size.height))
                                      configuration:cfg];
        _webView.navigationDelegate = self;
        _webView.UIDelegate = self;
        _webView.autoresizingMask = NSViewNotSizable;
    }
    return self;
}

- (NSWindow *)findHostWindow {
    return findWindowByTitle(_windowTitle);
}

- (void)applyFrameToContentView:(NSView *)content {
    if(content == nil) {
        return;
    }
    CGFloat x = _logicalRect.origin.x;
    CGFloat y = _logicalRect.origin.y;
    CGFloat w = MAX(1.0, _logicalRect.size.width);
    CGFloat h = MAX(1.0, _logicalRect.size.height);
    CGFloat finalY = content.isFlipped ? y : (content.bounds.size.height - y - h);
    _webView.frame = NSMakeRect(x, finalY, w, h);
    _webView.hidden = !_desiredVisible;
}

- (void)ensureAttached {
    if(_webView.superview != nil) {
        [self applyFrameToContentView:_webView.superview];
        return;
    }
    NSWindow *win = [self findHostWindow];
    if(win != nil && win.contentView != nil) {
        [win.contentView addSubview:_webView positioned:NSWindowAbove relativeTo:nil];
        [self applyFrameToContentView:win.contentView];
        MapkWebOverlayView *overlay = overlayForWindow(win);
        if(overlay != nil) {
            [win.contentView addSubview:overlay positioned:NSWindowAbove relativeTo:nil];
            [overlay applyFrame];
        }
    }
}

- (void)webView:(WKWebView *)webView didStartProvisionalNavigation:(WKNavigation *)navigation {
    BOOL attached = NO;
    JNIEnv *env = getEnv(&attached);
    if(env == NULL || g_bridgeClass == NULL || g_onPageStarted == NULL) {
        return;
    }
    NSString *url = webView.URL.absoluteString ?: @"";
    jstring jurl = jstringFromNSString(env, url);
    (*env)->CallStaticVoidMethod(env, g_bridgeClass, g_onPageStarted, _viewId, jurl);
    if(jurl) {
        (*env)->DeleteLocalRef(env, jurl);
    }
}

- (void)webView:(WKWebView *)webView didFinishNavigation:(WKNavigation *)navigation {
    BOOL attached = NO;
    JNIEnv *env = getEnv(&attached);
    if(env == NULL || g_bridgeClass == NULL || g_onPageFinished == NULL) {
        return;
    }
    NSString *url = webView.URL.absoluteString ?: @"";
    jstring jurl = jstringFromNSString(env, url);
    (*env)->CallStaticVoidMethod(env, g_bridgeClass, g_onPageFinished, _viewId, jurl);
    if(jurl) {
        (*env)->DeleteLocalRef(env, jurl);
    }
}

- (void)userContentController:(WKUserContentController *)userContentController
      didReceiveScriptMessage:(WKScriptMessage *)message {
    if(![message.body isKindOfClass:[NSDictionary class]]) {
        return;
    }
    NSDictionary *dict = (NSDictionary *)message.body;
    NSString *iface = [dict[@"iface"] isKindOfClass:[NSString class]] ? dict[@"iface"] : @"";
    NSString *method = [dict[@"method"] isKindOfClass:[NSString class]] ? dict[@"method"] : @"";
    NSString *argsJson = [dict[@"args"] isKindOfClass:[NSString class]] ? dict[@"args"] : @"[]";

    BOOL attached = NO;
    JNIEnv *env = getEnv(&attached);
    if(env == NULL || g_bridgeClass == NULL || g_onJsBridgeCall == NULL) {
        return;
    }
    jstring jIface = jstringFromNSString(env, iface);
    jstring jMethod = jstringFromNSString(env, method);
    jstring jArgs = jstringFromNSString(env, argsJson);
    jstring res = (jstring)(*env)->CallStaticObjectMethod(env, g_bridgeClass, g_onJsBridgeCall, _viewId, jIface, jMethod, jArgs);
    if(jIface) {
        (*env)->DeleteLocalRef(env, jIface);
    }
    if(jMethod) {
        (*env)->DeleteLocalRef(env, jMethod);
    }
    if(jArgs) {
        (*env)->DeleteLocalRef(env, jArgs);
    }
    if(res) {
        (*env)->DeleteLocalRef(env, res);
    }
}

- (void)webView:(WKWebView *)webView
runJavaScriptTextInputPanelWithPrompt:(NSString *)prompt
    defaultText:(NSString *)defaultText
    initiatedByFrame:(WKFrameInfo *)frame
    completionHandler:(void (^)(NSString * _Nullable result))completionHandler {
    NSString *prefix = @"__mapk_sync__:";
    if(prompt != nil && [prompt hasPrefix:prefix]) {
        NSString *jsonStr = [prompt substringFromIndex:prefix.length];
        NSData *data = [jsonStr dataUsingEncoding:NSUTF8StringEncoding];
        NSDictionary *dict = data ? [NSJSONSerialization JSONObjectWithData:data options:0 error:nil] : nil;
        NSString *iface = [dict[@"iface"] isKindOfClass:[NSString class]] ? dict[@"iface"] : @"";
        NSString *method = [dict[@"method"] isKindOfClass:[NSString class]] ? dict[@"method"] : @"";
        NSString *argsJson = [dict[@"args"] isKindOfClass:[NSString class]] ? dict[@"args"] : @"[]";

        BOOL attached = NO;
        JNIEnv *env = getEnv(&attached);
        NSString *retVal = @"";
        if(env != NULL && g_bridgeClass != NULL && g_onJsBridgeCall != NULL) {
            jstring jIface = jstringFromNSString(env, iface);
            jstring jMethod = jstringFromNSString(env, method);
            jstring jArgs = jstringFromNSString(env, argsJson);
            jstring jRes = (jstring)(*env)->CallStaticObjectMethod(env, g_bridgeClass, g_onJsBridgeCall, _viewId, jIface, jMethod, jArgs);
            if(jRes != NULL) {
                retVal = nsStringFromJString(env, jRes) ?: @"";
                (*env)->DeleteLocalRef(env, jRes);
            }
            if(jIface) {
                (*env)->DeleteLocalRef(env, jIface);
            }
            if(jMethod) {
                (*env)->DeleteLocalRef(env, jMethod);
            }
            if(jArgs) {
                (*env)->DeleteLocalRef(env, jArgs);
            }
        }
        completionHandler(retVal);
        return;
    }
    completionHandler(defaultText);
}

@end

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    g_jvm = vm;
    JNIEnv *env = NULL;
    if((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_8) != JNI_OK) {
        return JNI_VERSION_1_8;
    }
    jclass localCls = (*env)->FindClass(env, "mapk/runtime/MacWebView");
    if(localCls != NULL) {
        g_bridgeClass = (*env)->NewGlobalRef(env, localCls);
        (*env)->DeleteLocalRef(env, localCls);
        g_onPageStarted = (*env)->GetStaticMethodID(env, g_bridgeClass, "onPageStarted", "(JLjava/lang/String;)V");
        g_onPageFinished = (*env)->GetStaticMethodID(env, g_bridgeClass, "onPageFinished", "(JLjava/lang/String;)V");
        g_onJsBridgeCall = (*env)->GetStaticMethodID(env, g_bridgeClass, "onJsBridgeCall",
            "(JLjava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
        g_onEvalResult = (*env)->GetStaticMethodID(env, g_bridgeClass, "onEvalResult", "(JJLjava/lang/String;)V");
    }
    return JNI_VERSION_1_8;
}

static MapkWebHost *getHost(jlong viewId) {
    if(g_hosts == nil) {
        return nil;
    }
    return g_hosts[@(viewId)];
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeCreate
  (JNIEnv *env, jclass cls, jlong viewId, jstring jTitle, jdouble x, jdouble y, jdouble w, jdouble h) {
    NSString *title = nsStringFromJString(env, jTitle) ?: @"";
    NSRect rect = NSMakeRect(x, y, w, h);
    dispatch_async(dispatch_get_main_queue(), ^{
        if(g_hosts == nil) {
            g_hosts = [[NSMutableDictionary alloc] init];
        }
        MapkWebHost *host = [[MapkWebHost alloc] initWithId:viewId title:title rect:rect];
        g_hosts[@(viewId)] = host;
        [host ensureAttached];
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeSetFrame
  (JNIEnv *env, jclass cls, jlong viewId, jdouble x, jdouble y, jdouble w, jdouble h) {
    NSRect rect = NSMakeRect(x, y, w, h);
    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWebHost *host = getHost(viewId);
        if(host == nil) {
            return;
        }
        host.logicalRect = rect;
        [host ensureAttached];
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeSetVisible
  (JNIEnv *env, jclass cls, jlong viewId, jboolean visible) {
    BOOL vis = visible == JNI_TRUE;
    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWebHost *host = getHost(viewId);
        if(host == nil) {
            return;
        }
        host.desiredVisible = vis;
        [host ensureAttached];
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeLoadUrl
  (JNIEnv *env, jclass cls, jlong viewId, jstring jUrl) {
    NSString *urlStr = nsStringFromJString(env, jUrl);
    if(urlStr == nil) {
        return;
    }
    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWebHost *host = getHost(viewId);
        if(host == nil) {
            return;
        }
        [host ensureAttached];
        NSURL *url = [NSURL URLWithString:urlStr];
        if(url != nil) {
            [host.webView loadRequest:[NSURLRequest requestWithURL:url]];
        }
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeLoadHtml
  (JNIEnv *env, jclass cls, jlong viewId, jstring jHtml, jstring jBase) {
    NSString *html = nsStringFromJString(env, jHtml);
    NSString *base = nsStringFromJString(env, jBase) ?: @"about:blank";
    if(html == nil) {
        return;
    }
    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWebHost *host = getHost(viewId);
        if(host == nil) {
            return;
        }
        [host ensureAttached];
        [host.webView loadHTMLString:html baseURL:[NSURL URLWithString:base]];
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeEvalJs
  (JNIEnv *env, jclass cls, jlong viewId, jlong reqId, jstring jScript) {
    NSString *script = nsStringFromJString(env, jScript);
    if(script == nil) {
        return;
    }
    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWebHost *host = getHost(viewId);
        if(host == nil) {
            return;
        }
        [host.webView evaluateJavaScript:script completionHandler:^(id _Nullable result, NSError * _Nullable error) {
            BOOL attached = NO;
            JNIEnv *cbEnv = getEnv(&attached);
            if(cbEnv == NULL || g_bridgeClass == NULL || g_onEvalResult == NULL) {
                return;
            }
            NSString *resStr = result ? [NSString stringWithFormat:@"%@", result] : @"null";
            jstring jRes = jstringFromNSString(cbEnv, resStr);
            (*cbEnv)->CallStaticVoidMethod(cbEnv, g_bridgeClass, g_onEvalResult, viewId, reqId, jRes);
            if(jRes) {
                (*cbEnv)->DeleteLocalRef(cbEnv, jRes);
            }
        }];
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeGoBack
  (JNIEnv *env, jclass cls, jlong viewId) {
    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWebHost *host = getHost(viewId);
        if(host != nil && host.webView.canGoBack) {
            [host.webView goBack];
        }
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeGoForward
  (JNIEnv *env, jclass cls, jlong viewId) {
    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWebHost *host = getHost(viewId);
        if(host != nil && host.webView.canGoForward) {
            [host.webView goForward];
        }
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeReload
  (JNIEnv *env, jclass cls, jlong viewId) {
    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWebHost *host = getHost(viewId);
        if(host != nil) {
            [host.webView reload];
        }
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeRegisterJsInterface
  (JNIEnv *env, jclass cls, jlong viewId, jstring jName, jobjectArray jMethods) {
    NSString *ifaceName = nsStringFromJString(env, jName);
    if(ifaceName == nil) {
        return;
    }
    jsize count = jMethods != NULL ? (*env)->GetArrayLength(env, jMethods) : 0;
    NSMutableArray<NSString *> *methods = [NSMutableArray arrayWithCapacity:(NSUInteger)count];
    for(jsize i = 0; i < count; i++) {
        jstring jm = (jstring)(*env)->GetObjectArrayElement(env, jMethods, i);
        NSString *ms = nsStringFromJString(env, jm);
        if(ms != nil) {
            [methods addObject:ms];
        }
        if(jm) {
            (*env)->DeleteLocalRef(env, jm);
        }
    }

    NSMutableString *js = [NSMutableString stringWithFormat:@"window['%@']=window['%@']||{};", ifaceName, ifaceName];
    for(NSString *m in methods) {
        [js appendFormat:
            @"window['%@']['%@']=function(){"
            @"var a=Array.prototype.slice.call(arguments);"
            @"return prompt('__mapk_sync__:'+JSON.stringify({iface:'%@',method:'%@',args:JSON.stringify(a)}))||'';"
            @"};",
            ifaceName, m, ifaceName, m];
    }

    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWebHost *host = getHost(viewId);
        if(host == nil) {
            return;
        }
        WKUserScript *script = [[WKUserScript alloc] initWithSource:js
                                                      injectionTime:WKUserScriptInjectionTimeAtDocumentStart
                                                   forMainFrameOnly:YES];
        [host.controller addUserScript:script];
        [host.webView evaluateJavaScript:js completionHandler:nil];
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeDestroy
  (JNIEnv *env, jclass cls, jlong viewId) {
    dispatch_async(dispatch_get_main_queue(), ^{
        MapkWebHost *host = getHost(viewId);
        if(host == nil) {
            return;
        }
        NSWindow *win = host.webView.window;
        [host.controller removeScriptMessageHandlerForName:@"mapkBridge"];
        [host.webView removeFromSuperview];
        [g_hosts removeObjectForKey:@(viewId)];
        if(g_hosts.count == 0 && win != nil) {
            MapkWebOverlayView *overlay = overlayForWindow(win);
            if(overlay != nil) {
                [overlay clearOverlay];
                [overlay removeFromSuperview];
                [g_overlays removeObjectForKey:[NSValue valueWithPointer:(__bridge const void *)win]];
            }
        }
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeUpdateOverlay
  (JNIEnv *env, jclass cls, jstring jTitle, jdouble offsetX, jdouble offsetY,
   jintArray jPixels, jint width, jint height, jboolean premult) {
    (void)cls;
    if(jPixels == NULL || width < 1 || height < 1) {
        return;
    }
    jsize count = width * height;
    if((*env)->GetArrayLength(env, jPixels) < count) {
        return;
    }
    uint32_t *copyBuf = (uint32_t *)malloc((size_t)count * sizeof(uint32_t));
    if(copyBuf == NULL) {
        return;
    }
    (*env)->GetIntArrayRegion(env, jPixels, 0, count, (jint *)copyBuf);
    NSString *title = nsStringFromJString(env, jTitle) ?: @"";
    BOOL isPremult = premult == JNI_TRUE;
    NSRect rect = NSMakeRect(offsetX, offsetY, (double)width, (double)height);
    dispatch_async(dispatch_get_main_queue(), ^{
        NSWindow *win = findWindowByTitle(title);
        if(win == nil || win.contentView == nil) {
            free(copyBuf);
            return;
        }
        if(g_overlays == nil) {
            g_overlays = [[NSMutableDictionary alloc] init];
        }
        NSValue *key = [NSValue valueWithPointer:(__bridge const void *)win];
        MapkWebOverlayView *overlay = g_overlays[key];
        if(overlay == nil) {
            overlay = [[MapkWebOverlayView alloc] initWithFrame:NSZeroRect];
            g_overlays[key] = overlay;
        }
        [win.contentView addSubview:overlay positioned:NSWindowAbove relativeTo:nil];
        [overlay updateWithPixels:copyBuf width:width height:height premultiplied:isPremult logicalRect:rect];
    });
}

JNIEXPORT void JNICALL Java_mapk_runtime_MacWebView_nativeClearOverlay
  (JNIEnv *env, jclass cls, jstring jTitle) {
    (void)cls;
    NSString *title = nsStringFromJString(env, jTitle) ?: @"";
    dispatch_async(dispatch_get_main_queue(), ^{
        NSWindow *win = findWindowByTitle(title);
        if(win == nil) {
            return;
        }
        MapkWebOverlayView *overlay = overlayForWindow(win);
        if(overlay != nil) {
            [overlay clearOverlay];
        }
    });
}
