#import <Cocoa/Cocoa.h>
#import <Security/Authorization.h>
#import <Security/AuthorizationTags.h>
#import <UniformTypeIdentifiers/UniformTypeIdentifiers.h>
#import <stdio.h>

static NSString * const kPrefOutputDestination = @"OutputDestination";
static NSString * const kPrefOpenAfterConvert = @"OpenAfterConvert";
static NSString * const kDestApplications = @"applications";
static NSString * const kDestAlongside = @"alongside";

@interface MapkFlippedView : NSView
@end

@implementation MapkFlippedView

- (BOOL)isFlipped {
    return YES;
}

@end

@interface MapkCardView : NSView
@end

@implementation MapkCardView

- (BOOL)isFlipped {
    return YES;
}

- (void)drawRect:(NSRect)dirtyRect {
    [super drawRect:dirtyRect];
    NSRect rect = NSInsetRect(self.bounds, 0.5, 0.5);
    NSBezierPath *path = [NSBezierPath bezierPathWithRoundedRect:rect xRadius:14 yRadius:14];
    NSColor *fillCol = [NSColor colorWithName:nil dynamicProvider:^NSColor *(NSAppearance *appearance) {
        NSAppearanceName best = [appearance bestMatchFromAppearancesWithNames:@[
            NSAppearanceNameAqua, NSAppearanceNameDarkAqua
        ]];
        if([best isEqualToString:NSAppearanceNameDarkAqua]) {
            return [NSColor colorWithWhite:1.0 alpha:0.06];
        }
        return [NSColor colorWithWhite:1.0 alpha:0.55];
    }];
    [fillCol setFill];
    [path fill];
    [[NSColor.separatorColor colorWithAlphaComponent:0.55] setStroke];
    [path setLineWidth:1.0];
    [path stroke];
}

@end

@interface MapkDropView : NSView <NSDraggingDestination>
@property (nonatomic, copy) void (^onDropUrls)(NSArray<NSURL *> *urls);
@property (nonatomic, copy) void (^onDragHoverChanged)(BOOL active);
@end

@implementation MapkDropView

- (instancetype)initWithFrame:(NSRect)frameRect {
    self = [super initWithFrame:frameRect];
    if(self) {
        [self registerForDraggedTypes:@[NSPasteboardTypeFileURL]];
    }
    return self;
}

- (BOOL)isFlipped {
    return YES;
}

- (NSArray<NSURL *> *)apkUrlsFromPasteboard:(NSPasteboard *)pb {
    NSDictionary *opts = @{NSPasteboardURLReadingFileURLsOnlyKey: @YES};
    NSArray<NSURL *> *urls = [pb readObjectsForClasses:@[[NSURL class]] options:opts];
    NSMutableArray<NSURL *> *apks = [NSMutableArray array];
    for(NSURL *u in urls) {
        if([[u.pathExtension lowercaseString] isEqualToString:@"apk"]) {
            [apks addObject:u];
        }
    }
    return apks;
}

- (NSDragOperation)draggingEntered:(id<NSDraggingInfo>)sender {
    NSArray<NSURL *> *apks = [self apkUrlsFromPasteboard:[sender draggingPasteboard]];
    if(apks.count < 1) {
        return NSDragOperationNone;
    }
    if(self.onDragHoverChanged != nil) {
        self.onDragHoverChanged(YES);
    }
    return NSDragOperationCopy;
}

- (void)draggingExited:(id<NSDraggingInfo>)sender {
    (void)sender;
    if(self.onDragHoverChanged != nil) {
        self.onDragHoverChanged(NO);
    }
}

- (BOOL)performDragOperation:(id<NSDraggingInfo>)sender {
    if(self.onDragHoverChanged != nil) {
        self.onDragHoverChanged(NO);
    }
    NSArray<NSURL *> *apks = [self apkUrlsFromPasteboard:[sender draggingPasteboard]];
    if(apks.count < 1) {
        return NO;
    }
    if(self.onDropUrls != nil) {
        self.onDropUrls(apks);
    }
    return YES;
}

@end

@interface MapkDropZoneView : NSView
@property (nonatomic, copy) void (^onClick)(void);
@property (nonatomic, assign) BOOL hovered;
@property (nonatomic, assign) BOOL dragActive;
@property (nonatomic, strong) NSTrackingArea *tracking;
@end

@implementation MapkDropZoneView

- (BOOL)isFlipped {
    return YES;
}

- (void)updateTrackingAreas {
    [super updateTrackingAreas];
    if(_tracking != nil) {
        [self removeTrackingArea:_tracking];
    }
    NSTrackingAreaOptions opts = NSTrackingMouseEnteredAndExited
        | NSTrackingActiveAlways
        | NSTrackingInVisibleRect;
    _tracking = [[NSTrackingArea alloc] initWithRect:self.bounds options:opts owner:self userInfo:nil];
    [self addTrackingArea:_tracking];
}

- (void)resetCursorRects {
    [self addCursorRect:self.bounds cursor:[NSCursor pointingHandCursor]];
}

- (void)mouseEntered:(NSEvent *)event {
    (void)event;
    _hovered = YES;
    [self setNeedsDisplay:YES];
}

- (void)mouseExited:(NSEvent *)event {
    (void)event;
    _hovered = NO;
    [self setNeedsDisplay:YES];
}

- (void)mouseUp:(NSEvent *)event {
    NSPoint pt = [self convertPoint:event.locationInWindow fromView:nil];
    if(NSPointInRect(pt, self.bounds) && self.onClick != nil) {
        self.onClick();
    }
}

- (void)drawRect:(NSRect)dirtyRect {
    [super drawRect:dirtyRect];
    NSRect inset = NSInsetRect(self.bounds, 1.5, 1.5);
    NSBezierPath *path = [NSBezierPath bezierPathWithRoundedRect:inset xRadius:14 yRadius:14];
    BOOL active = (_hovered || _dragActive);
    if(active) {
        CGFloat fillAlpha = _dragActive ? 0.10 : 0.05;
        [[NSColor.controlAccentColor colorWithAlphaComponent:fillAlpha] setFill];
    } else {
        NSColor *idleFill = [NSColor colorWithName:nil dynamicProvider:^NSColor *(NSAppearance *appearance) {
            NSAppearanceName best = [appearance bestMatchFromAppearancesWithNames:@[
                NSAppearanceNameAqua, NSAppearanceNameDarkAqua
            ]];
            if([best isEqualToString:NSAppearanceNameDarkAqua]) {
                return [NSColor colorWithWhite:1.0 alpha:0.04];
            }
            return [NSColor colorWithWhite:1.0 alpha:0.35];
        }];
        [idleFill setFill];
    }
    [path fill];

    NSColor *strokeCol = active
        ? [NSColor.controlAccentColor colorWithAlphaComponent:0.85]
        : [NSColor.tertiaryLabelColor colorWithAlphaComponent:0.50];
    [strokeCol setStroke];
    CGFloat dash[2] = {5.0, 4.0};
    [path setLineDash:dash count:2 phase:0.0];
    [path setLineWidth:1.25];
    [path stroke];
}

@end

static NSString *resolveDefaultApplicationsDir(void) {
    NSFileManager *fm = [NSFileManager defaultManager];
    if([fm isWritableFileAtPath:@"/Applications"]) {
        return @"/Applications";
    }
    return [@"~/Applications" stringByExpandingTildeInPath];
}

static NSString *resolveHostRuntimeRoot(void) {
    NSFileManager *fm = [NSFileManager defaultManager];
    NSBundle *bundle = [NSBundle mainBundle];
    NSString *bundled = [[bundle resourcePath] stringByAppendingPathComponent:@"runtime"];
    if([fm fileExistsAtPath:[bundled stringByAppendingPathComponent:@"mapk"]]) {
        return bundled;
    }
    NSDictionary *info = [bundle infoDictionary];
    NSString *configured = info[@"MapkProjectRoot"];
    if(configured != nil && configured.length > 0
            && [fm fileExistsAtPath:[configured stringByAppendingPathComponent:@"mapk"]]) {
        return configured;
    }
    return nil;
}

static NSString *const kCliLinkDir = @"/usr/local/bin";
static NSString *const kCliLinkPath = @"/usr/local/bin/mapk";

static NSString *resolveEmbeddedCliPath(void) {
    NSString *runtimeRoot = resolveHostRuntimeRoot();
    if(runtimeRoot == nil || runtimeRoot.length < 1) {
        return nil;
    }
    NSString *cliPath = [[runtimeRoot stringByAppendingPathComponent:@"mapk"] stringByStandardizingPath];
    if(![[NSFileManager defaultManager] isExecutableFileAtPath:cliPath]) {
        return nil;
    }
    return cliPath;
}

static BOOL isCliInstalledAtPath(NSString *linkPath, NSString *targetPath) {
    if(linkPath == nil || targetPath == nil) {
        return NO;
    }
    NSString *dest = [[NSFileManager defaultManager] destinationOfSymbolicLinkAtPath:linkPath error:nil];
    if(dest == nil) {
        return NO;
    }
    if(![dest isAbsolutePath]) {
        dest = [[linkPath stringByDeletingLastPathComponent] stringByAppendingPathComponent:dest];
    }
    return [[dest stringByStandardizingPath] isEqualToString:[targetPath stringByStandardizingPath]];
}

static BOOL runPrivilegedShellCommand(NSString *prompt, NSString *shellCmd, NSString *arg1,
        NSString **outError, BOOL *outCanceled) {
    if(outError != NULL) {
        *outError = nil;
    }
    if(outCanceled != NULL) {
        *outCanceled = NO;
    }

    AuthorizationRef authRef = NULL;
    OSStatus status = AuthorizationCreate(NULL, kAuthorizationEmptyEnvironment,
        kAuthorizationFlagDefaults, &authRef);
    if(status != errAuthorizationSuccess || authRef == NULL) {
        if(outError != NULL) {
            *outError = [NSString stringWithFormat:@"AuthorizationCreate failed (%d)", (int)status];
        }
        return NO;
    }

    AuthorizationItem right = { kAuthorizationRightExecute, 0, NULL, 0 };
    AuthorizationRights rights = { 1, &right };

    const char *promptUtf8 = (prompt != nil && prompt.length > 0) ? [prompt UTF8String] : NULL;
    AuthorizationItem envItem = {
        kAuthorizationEnvironmentPrompt,
        promptUtf8 != NULL ? strlen(promptUtf8) : 0,
        (void *)promptUtf8,
        0
    };
    AuthorizationEnvironment env = { promptUtf8 != NULL ? 1U : 0U, promptUtf8 != NULL ? &envItem : NULL };

    //triggers native macOS Touch ID / Apple Watch / password prompt with mAPK's app identity
    AuthorizationFlags flags = kAuthorizationFlagDefaults
        | kAuthorizationFlagInteractionAllowed
        | kAuthorizationFlagPreAuthorize
        | kAuthorizationFlagExtendRights;
    status = AuthorizationCopyRights(authRef, &rights, &env, flags, NULL);
    if(status == errAuthorizationCanceled) {
        AuthorizationFree(authRef, kAuthorizationFlagDefaults);
        if(outCanceled != NULL) {
            *outCanceled = YES;
        }
        return NO;
    }
    if(status != errAuthorizationSuccess) {
        AuthorizationFree(authRef, kAuthorizationFlagDefaults);
        if(outError != NULL) {
            *outError = [NSString stringWithFormat:@"Administrator authorization failed (%d)", (int)status];
        }
        return NO;
    }

    char *cmdDup = strdup([shellCmd UTF8String]);
    char *arg1Dup = (arg1 != nil) ? strdup([arg1 UTF8String]) : NULL;
    char *argv[5];
    argv[0] = (char *)"-c";
    argv[1] = cmdDup;
    argv[2] = (char *)"mapk";
    argv[3] = arg1Dup;
    argv[4] = NULL;

    FILE *commPipe = NULL;
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wdeprecated-declarations"
    status = AuthorizationExecuteWithPrivileges(authRef, "/bin/sh",
        kAuthorizationFlagDefaults, argv, &commPipe);
#pragma clang diagnostic pop

    free(cmdDup);
    free(arg1Dup);

    NSMutableString *output = [NSMutableString string];
    if(commPipe != NULL) {
        char buf[512];
        while(fgets(buf, sizeof(buf), commPipe) != NULL) {
            [output appendString:[NSString stringWithUTF8String:buf]];
        }
        fclose(commPipe);
    }

    AuthorizationFree(authRef, kAuthorizationFlagDefaults);

    if(status != errAuthorizationSuccess) {
        if(outError != NULL) {
            *outError = [NSString stringWithFormat:@"Privileged command failed (%d)", (int)status];
        }
        return NO;
    }
    if([output containsString:@"__MAPK_OK__"]) {
        return YES;
    }
    if(outError != NULL) {
        NSString *trimmed = [output stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
        *outError = (trimmed.length > 0) ? trimmed : @"Command did not complete successfully";
    }
    return NO;
}

static NSString *resolveHostJavaHome(NSString *runtimeRoot) {
    NSFileManager *fm = [NSFileManager defaultManager];
    if(runtimeRoot != nil && runtimeRoot.length > 0) {
        NSString *jre = [runtimeRoot stringByAppendingPathComponent:@"libs/jre"];
        if([fm isExecutableFileAtPath:[jre stringByAppendingPathComponent:@"bin/java"]]) {
            return jre;
        }
        NSString *jdk = [runtimeRoot stringByAppendingPathComponent:@"libs/jdk/Contents/Home"];
        if([fm isExecutableFileAtPath:[jdk stringByAppendingPathComponent:@"bin/java"]]) {
            return jdk;
        }
    }
    NSString *configured = [[NSBundle mainBundle] infoDictionary][@"MapkJavaHome"];
    if(configured != nil && configured.length > 0
            && [fm isExecutableFileAtPath:[configured stringByAppendingPathComponent:@"bin/java"]]) {
        return configured;
    }
    return nil;
}

static NSString *resolveLicensesDir(NSString *runtimeRoot) {
    NSFileManager *fm = [NSFileManager defaultManager];
    NSString *bundled = [[[NSBundle mainBundle] resourcePath]
        stringByAppendingPathComponent:@"THIRD_PARTY_LICENSES"];
    if([fm fileExistsAtPath:[bundled stringByAppendingPathComponent:@"manifest.json"]]) {
        return bundled;
    }
    if(runtimeRoot != nil && runtimeRoot.length > 0) {
        NSString *fromBuild = [runtimeRoot stringByAppendingPathComponent:@"build/licenses"];
        if([fm fileExistsAtPath:[fromBuild stringByAppendingPathComponent:@"manifest.json"]]) {
            return fromBuild;
        }
    }
    NSString *cwdBuild = [[[NSFileManager defaultManager] currentDirectoryPath]
        stringByAppendingPathComponent:@"build/licenses"];
    if([fm fileExistsAtPath:[cwdBuild stringByAppendingPathComponent:@"manifest.json"]]) {
        return cwdBuild;
    }
    return nil;
}

@interface MapkLicensesController : NSObject <NSTableViewDataSource, NSTableViewDelegate>
@property (nonatomic, strong) NSWindow *window;
@property (nonatomic, strong) NSTableView *tableView;
@property (nonatomic, strong) NSTextField *nameLabel;
@property (nonatomic, strong) NSTextField *versionLabel;
@property (nonatomic, strong) NSTextField *licenseLabel;
@property (nonatomic, strong) NSTextField *notesLabel;
@property (nonatomic, strong) NSButton *openUrlBtn;
@property (nonatomic, strong) NSButton *revealBtn;
@property (nonatomic, strong) NSTextView *licenseTextView;
@property (nonatomic, strong) NSString *licensesDir;
@property (nonatomic, strong) NSArray<NSDictionary *> *components;
@property (nonatomic, copy) NSString *selectedUrl;
@end

@implementation MapkLicensesController

- (void)loadManifest {
    self.licensesDir = resolveLicensesDir(resolveHostRuntimeRoot());
    if(self.licensesDir == nil) {
        self.components = @[];
        return;
    }
    NSString *manifestPath = [self.licensesDir stringByAppendingPathComponent:@"manifest.json"];
    NSData *data = [NSData dataWithContentsOfFile:manifestPath];
    if(data == nil) {
        self.components = @[];
        return;
    }
    NSError *err = nil;
    id parsed = [NSJSONSerialization JSONObjectWithData:data options:0 error:&err];
    if([parsed isKindOfClass:[NSDictionary class]]) {
        NSArray *list = parsed[@"components"];
        if([list isKindOfClass:[NSArray class]]) {
            self.components = list;
            return;
        }
    }
    self.components = @[];
}

- (void)ensureWindow {
    if(_window != nil) {
        return;
    }
    [self loadManifest];

    NSRect frame = NSMakeRect(0, 0, 880, 580);
    NSWindowStyleMask style = NSWindowStyleMaskTitled
        | NSWindowStyleMaskClosable
        | NSWindowStyleMaskMiniaturizable
        | NSWindowStyleMaskResizable;
    _window = [[NSWindow alloc] initWithContentRect:frame
                                          styleMask:style
                                            backing:NSBackingStoreBuffered
                                              defer:NO];
    _window.title = @"Open Source Licenses";
    _window.minSize = NSMakeSize(680, 440);
    _window.releasedWhenClosed = NO;

    NSSplitView *split = [[NSSplitView alloc] initWithFrame:frame];
    split.vertical = YES;
    split.dividerStyle = NSSplitViewDividerStyleThin;
    split.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
    _window.contentView = split;

    //left sidebar: component list
    NSVisualEffectView *sidebarWrap = [[NSVisualEffectView alloc] initWithFrame:NSMakeRect(0, 0, 268, 580)];
    sidebarWrap.material = NSVisualEffectMaterialSidebar;
    sidebarWrap.blendingMode = NSVisualEffectBlendingModeBehindWindow;
    sidebarWrap.state = NSVisualEffectStateFollowsWindowActiveState;
    sidebarWrap.autoresizingMask = NSViewHeightSizable;

    NSScrollView *listScroll = [[NSScrollView alloc] initWithFrame:sidebarWrap.bounds];
    listScroll.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
    listScroll.hasVerticalScroller = YES;
    listScroll.drawsBackground = NO;
    listScroll.borderType = NSNoBorder;

    _tableView = [[NSTableView alloc] initWithFrame:listScroll.bounds];
    _tableView.headerView = nil;
    _tableView.rowHeight = 46;
    _tableView.backgroundColor = [NSColor clearColor];
    _tableView.style = NSTableViewStyleSourceList;
    _tableView.dataSource = self;
    _tableView.delegate = self;
    NSTableColumn *col = [[NSTableColumn alloc] initWithIdentifier:@"Component"];
    col.resizingMask = NSTableColumnAutoresizingMask;
    col.width = 252;
    [_tableView addTableColumn:col];
    listScroll.documentView = _tableView;
    [sidebarWrap addSubview:listScroll];
    [split addSubview:sidebarWrap];

    //right detail pane
    NSVisualEffectView *detailWrap = [[NSVisualEffectView alloc] initWithFrame:NSMakeRect(0, 0, 611, 580)];
    detailWrap.material = NSVisualEffectMaterialWindowBackground;
    detailWrap.blendingMode = NSVisualEffectBlendingModeBehindWindow;
    detailWrap.state = NSVisualEffectStateFollowsWindowActiveState;
    detailWrap.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;

    NSStackView *detailStack = [[NSStackView alloc] init];
    detailStack.orientation = NSUserInterfaceLayoutOrientationVertical;
    detailStack.alignment = NSLayoutAttributeLeading;
    detailStack.spacing = 0;
    detailStack.translatesAutoresizingMaskIntoConstraints = NO;
    [detailWrap addSubview:detailStack];

    //detail header
    NSView *headerBox = [[NSView alloc] init];
    headerBox.translatesAutoresizingMaskIntoConstraints = NO;
    NSStackView *headerStack = [[NSStackView alloc] init];
    headerStack.orientation = NSUserInterfaceLayoutOrientationVertical;
    headerStack.alignment = NSLayoutAttributeLeading;
    headerStack.spacing = 6;
    headerStack.edgeInsets = NSEdgeInsetsMake(16, 18, 14, 18);
    headerStack.translatesAutoresizingMaskIntoConstraints = NO;
    [headerBox addSubview:headerStack];

    NSStackView *titleRow = [[NSStackView alloc] init];
    titleRow.orientation = NSUserInterfaceLayoutOrientationHorizontal;
    titleRow.alignment = NSLayoutAttributeFirstBaseline;
    titleRow.spacing = 8;
    titleRow.translatesAutoresizingMaskIntoConstraints = NO;
    _nameLabel = [NSTextField labelWithString:@"No licenses loaded"];
    _nameLabel.font = [NSFont systemFontOfSize:16 weight:NSFontWeightSemibold];
    _nameLabel.textColor = NSColor.labelColor;
    _nameLabel.lineBreakMode = NSLineBreakByTruncatingTail;
    _versionLabel = [NSTextField labelWithString:@""];
    _versionLabel.font = [NSFont monospacedSystemFontOfSize:11.5 weight:NSFontWeightRegular];
    _versionLabel.textColor = NSColor.secondaryLabelColor;
    [titleRow addArrangedSubview:_nameLabel];
    [titleRow addArrangedSubview:_versionLabel];
    [headerStack addArrangedSubview:titleRow];

    _licenseLabel = [NSTextField labelWithString:@""];
    _licenseLabel.font = [NSFont systemFontOfSize:12.5 weight:NSFontWeightMedium];
    _licenseLabel.textColor = NSColor.controlAccentColor;
    [headerStack addArrangedSubview:_licenseLabel];

    _notesLabel = [NSTextField wrappingLabelWithString:@""];
    _notesLabel.font = [NSFont systemFontOfSize:12];
    _notesLabel.textColor = NSColor.secondaryLabelColor;
    _notesLabel.preferredMaxLayoutWidth = 570;
    [headerStack addArrangedSubview:_notesLabel];

    NSStackView *btnRow = [[NSStackView alloc] init];
    btnRow.orientation = NSUserInterfaceLayoutOrientationHorizontal;
    btnRow.spacing = 8;
    btnRow.translatesAutoresizingMaskIntoConstraints = NO;
    _openUrlBtn = [NSButton buttonWithTitle:@"Open Project / Source" target:self action:@selector(onOpenUrl:)];
    _openUrlBtn.controlSize = NSControlSizeSmall;
    _revealBtn = [NSButton buttonWithTitle:@"Reveal Licenses Folder" target:self action:@selector(onRevealFolder:)];
    _revealBtn.controlSize = NSControlSizeSmall;
    [btnRow addArrangedSubview:_openUrlBtn];
    [btnRow addArrangedSubview:_revealBtn];
    [headerStack addArrangedSubview:btnRow];

    [NSLayoutConstraint activateConstraints:@[
        [headerStack.topAnchor constraintEqualToAnchor:headerBox.topAnchor],
        [headerStack.leadingAnchor constraintEqualToAnchor:headerBox.leadingAnchor],
        [headerStack.trailingAnchor constraintEqualToAnchor:headerBox.trailingAnchor],
        [headerStack.bottomAnchor constraintEqualToAnchor:headerBox.bottomAnchor],
    ]];

    NSBox *sep = [[NSBox alloc] init];
    sep.boxType = NSBoxSeparator;
    sep.translatesAutoresizingMaskIntoConstraints = NO;

    NSScrollView *textScroll = [[NSScrollView alloc] init];
    textScroll.translatesAutoresizingMaskIntoConstraints = NO;
    textScroll.hasVerticalScroller = YES;
    textScroll.hasHorizontalScroller = NO;
    textScroll.borderType = NSNoBorder;
    textScroll.drawsBackground = YES;
    textScroll.backgroundColor = NSColor.textBackgroundColor;

    _licenseTextView = [[NSTextView alloc] initWithFrame:NSMakeRect(0, 0, 595, 400)];
    _licenseTextView.editable = NO;
    _licenseTextView.selectable = YES;
    _licenseTextView.richText = NO;
    _licenseTextView.usesFindBar = YES;
    _licenseTextView.textContainerInset = NSMakeSize(16, 14);
    _licenseTextView.font = [NSFont monospacedSystemFontOfSize:11 weight:NSFontWeightRegular];
    _licenseTextView.textColor = NSColor.textColor;
    _licenseTextView.backgroundColor = NSColor.textBackgroundColor;
    _licenseTextView.minSize = NSMakeSize(0, 0);
    _licenseTextView.maxSize = NSMakeSize(FLT_MAX, FLT_MAX);
    _licenseTextView.verticallyResizable = YES;
    _licenseTextView.horizontallyResizable = NO;
    _licenseTextView.autoresizingMask = NSViewWidthSizable;
    _licenseTextView.textContainer.widthTracksTextView = YES;
    _licenseTextView.textContainer.containerSize = NSMakeSize(595, FLT_MAX);
    textScroll.documentView = _licenseTextView;

    [detailStack addArrangedSubview:headerBox];
    [detailStack addArrangedSubview:sep];
    [detailStack addArrangedSubview:textScroll];

    [NSLayoutConstraint activateConstraints:@[
        [detailStack.topAnchor constraintEqualToAnchor:detailWrap.topAnchor],
        [detailStack.leadingAnchor constraintEqualToAnchor:detailWrap.leadingAnchor],
        [detailStack.trailingAnchor constraintEqualToAnchor:detailWrap.trailingAnchor],
        [detailStack.bottomAnchor constraintEqualToAnchor:detailWrap.bottomAnchor],
        [headerBox.widthAnchor constraintEqualToAnchor:detailStack.widthAnchor],
        [sep.widthAnchor constraintEqualToAnchor:detailStack.widthAnchor],
        [sep.heightAnchor constraintEqualToConstant:1],
        [textScroll.widthAnchor constraintEqualToAnchor:detailStack.widthAnchor],
    ]];
    [textScroll setContentHuggingPriority:NSLayoutPriorityDefaultLow forOrientation:NSLayoutConstraintOrientationVertical];
    [headerBox setContentHuggingPriority:NSLayoutPriorityRequired forOrientation:NSLayoutConstraintOrientationVertical];

    [split addSubview:detailWrap];
    [split setPosition:268 ofDividerAtIndex:0];

    [_tableView reloadData];
    if(self.components.count > 0) {
        [_tableView selectRowIndexes:[NSIndexSet indexSetWithIndex:0] byExtendingSelection:NO];
        [self showComponentAtIndex:0];
    } else {
        _openUrlBtn.enabled = NO;
        _revealBtn.enabled = (self.licensesDir != nil);
        _licenseTextView.string = @"No bundled third-party license manifest was found. Run ./build.sh to generate build/licenses.";
    }
    [_window center];
}

- (void)show {
    [self ensureWindow];
    [_window makeKeyAndOrderFront:nil];
    [NSApp activateIgnoringOtherApps:YES];
}

- (void)showComponentAtIndex:(NSInteger)row {
    if(row < 0 || (NSUInteger)row >= self.components.count) {
        return;
    }
    NSDictionary *comp = self.components[(NSUInteger)row];
    NSString *name = comp[@"name"] ?: @"Component";
    NSString *version = comp[@"version"] ?: @"";
    NSString *license = comp[@"license"] ?: @"";
    NSString *notes = comp[@"notes"] ?: @"";
    NSString *url = comp[@"url"] ?: @"";
    NSString *sourceUrl = comp[@"sourceUrl"] ?: @"";

    _nameLabel.stringValue = name;
    _versionLabel.stringValue = version.length > 0 ? version : @"";
    _licenseLabel.stringValue = license;
    _notesLabel.stringValue = notes;
    self.selectedUrl = url.length > 0 ? url : sourceUrl;
    _openUrlBtn.enabled = (self.selectedUrl.length > 0);
    _revealBtn.enabled = (self.licensesDir != nil);

    NSMutableString *body = [NSMutableString string];
    if(sourceUrl.length > 0) {
        [body appendFormat:@"Source: %@\n\n", sourceUrl];
    }
    NSArray *files = comp[@"files"];
    if([files isKindOfClass:[NSArray class]] && files.count > 0 && self.licensesDir != nil) {
        for(NSUInteger i = 0; i < files.count; i++) {
            NSString *rel = files[i];
            if(![rel isKindOfClass:[NSString class]]) {
                continue;
            }
            NSString *fullPath = [self.licensesDir stringByAppendingPathComponent:rel];
            NSError *readErr = nil;
            NSString *text = [NSString stringWithContentsOfFile:fullPath encoding:NSUTF8StringEncoding error:&readErr];
            if(text == nil) {
                continue;
            }
            if(files.count > 1) {
                [body appendFormat:@"============================================================\n%@\n============================================================\n\n", rel];
            }
            [body appendString:text];
            if(![text hasSuffix:@"\n"]) {
                [body appendString:@"\n"];
            }
            [body appendString:@"\n"];
        }
    }
    if(body.length < 1) {
        [body appendString:@"License text unavailable."];
    }
    _licenseTextView.string = body;
    [_licenseTextView scrollToBeginningOfDocument:nil];
}

- (void)onOpenUrl:(id)sender {
    (void)sender;
    if(self.selectedUrl.length < 1) {
        return;
    }
    NSURL *u = [NSURL URLWithString:self.selectedUrl];
    if(u != nil) {
        [[NSWorkspace sharedWorkspace] openURL:u];
    }
}

- (void)onRevealFolder:(id)sender {
    (void)sender;
    if(self.licensesDir == nil) {
        return;
    }
    NSURL *dirUrl = [NSURL fileURLWithPath:self.licensesDir];
    NSString *notice = [self.licensesDir stringByAppendingPathComponent:@"NOTICE.txt"];
    if([[NSFileManager defaultManager] fileExistsAtPath:notice]) {
        [[NSWorkspace sharedWorkspace] activateFileViewerSelectingURLs:@[[NSURL fileURLWithPath:notice]]];
    } else {
        [[NSWorkspace sharedWorkspace] openURL:dirUrl];
    }
}

- (NSInteger)numberOfRowsInTableView:(NSTableView *)tableView {
    (void)tableView;
    return (NSInteger)self.components.count;
}

- (NSView *)tableView:(NSTableView *)tableView viewForTableColumn:(NSTableColumn *)tableColumn row:(NSInteger)row {
    (void)tableColumn;
    NSTableCellView *cell = [tableView makeViewWithIdentifier:@"LicenseRow" owner:self];
    if(cell == nil) {
        cell = [[NSTableCellView alloc] initWithFrame:NSMakeRect(0, 0, 240, 46)];
        cell.identifier = @"LicenseRow";

        NSTextField *title = [NSTextField labelWithString:@""];
        title.tag = 101;
        title.font = [NSFont systemFontOfSize:12.5 weight:NSFontWeightMedium];
        title.textColor = NSColor.labelColor;
        title.lineBreakMode = NSLineBreakByTruncatingTail;
        title.frame = NSMakeRect(8, 22, 224, 18);
        title.autoresizingMask = NSViewWidthSizable;
        [cell addSubview:title];

        NSTextField *sub = [NSTextField labelWithString:@""];
        sub.tag = 102;
        sub.font = [NSFont systemFontOfSize:10.5];
        sub.textColor = NSColor.secondaryLabelColor;
        sub.lineBreakMode = NSLineBreakByTruncatingTail;
        sub.frame = NSMakeRect(8, 5, 224, 15);
        sub.autoresizingMask = NSViewWidthSizable;
        [cell addSubview:sub];
    }
    NSDictionary *comp = self.components[(NSUInteger)row];
    NSTextField *title = [cell viewWithTag:101];
    NSTextField *sub = [cell viewWithTag:102];
    title.stringValue = comp[@"name"] ?: @"Component";
    sub.stringValue = comp[@"license"] ?: @"";
    return cell;
}

- (void)tableViewSelectionDidChange:(NSNotification *)notification {
    (void)notification;
    NSInteger row = _tableView.selectedRow;
    if(row >= 0) {
        [self showComponentAtIndex:row];
    }
}

@end

@interface MapkHostDelegate : NSObject <NSApplicationDelegate>
@property (nonatomic, strong) NSWindow *mainWindow;
@property (nonatomic, strong) MapkLicensesController *licensesController;
@property (nonatomic, strong) MapkDropZoneView *dropZone;
@property (nonatomic, strong) NSImageView *dropIconView;
@property (nonatomic, strong) NSProgressIndicator *mainSpinner;
@property (nonatomic, strong) NSTextField *dropTitleLabel;
@property (nonatomic, strong) NSTextField *dropSubLabel;

@property (nonatomic, strong) NSPopUpButton *destPopup;
@property (nonatomic, strong) NSSwitch *openAfterSwitch;
@property (nonatomic, strong) NSButton *defaultBtn;
@property (nonatomic, strong) NSImageView *defaultCheckIcon;
@property (nonatomic, strong) NSTextField *defaultEnabledLabel;

@property (nonatomic, strong) NSWindow *progressWindow;
@property (nonatomic, strong) NSProgressIndicator *progressSpinner;
@property (nonatomic, strong) NSTextField *progressTitleLabel;
@property (nonatomic, strong) NSTextField *progressDestLabel;

@property (nonatomic, strong) NSMutableArray<NSURL *> *queue;
@property (nonatomic, assign) BOOL launchedWithFiles;
@property (nonatomic, assign) BOOL isInstalling;
@property (nonatomic, assign) BOOL showingErrorAlert;
@end

@implementation MapkHostDelegate

- (instancetype)init {
    self = [super init];
    if(self) {
        _queue = [NSMutableArray array];
    }
    return self;
}

- (NSString *)destinationSetting {
    NSString *val = [[NSUserDefaults standardUserDefaults] stringForKey:kPrefOutputDestination];
    if([val isEqualToString:kDestAlongside]) {
        return kDestAlongside;
    }
    return kDestApplications;
}

- (BOOL)openAfterInstallSetting {
    return [[NSUserDefaults standardUserDefaults] boolForKey:kPrefOpenAfterConvert];
}

- (NSString *)resolveDestinationForApk:(NSURL *)apkURL {
    if([[self destinationSetting] isEqualToString:kDestAlongside] && apkURL != nil) {
        return [[apkURL URLByDeletingLastPathComponent] path];
    }
    return resolveDefaultApplicationsDir();
}

- (BOOL)isDefaultApkHandler {
    UTType *apkType = [UTType typeWithFilenameExtension:@"apk"];
    NSURL *selfUrl = [[[NSBundle mainBundle] bundleURL] URLByResolvingSymlinksInPath];
    if(apkType == nil || selfUrl == nil) {
        return NO;
    }
    NSURL *cur = [[[NSWorkspace sharedWorkspace] URLForApplicationToOpenContentType:apkType]
        URLByResolvingSymlinksInPath];
    if(cur == nil) {
        return NO;
    }
    return [cur.path isEqualToString:selfUrl.path];
}

- (NSImage *)makeTemplateLogoImage {
    NSImage *logo = [[NSBundle mainBundle] imageForResource:@"LogoTemplate"];
    if(logo != nil) {
        NSImage *copy = [logo copy];
        copy.template = YES;
        return copy;
    }
    return NSApp.applicationIconImage;
}

- (NSColor *)adaptiveLogoTintColor {
    return [NSColor colorWithName:nil dynamicProvider:^NSColor *(NSAppearance *appearance) {
        NSAppearanceName best = [appearance bestMatchFromAppearancesWithNames:@[
            NSAppearanceNameAqua, NSAppearanceNameDarkAqua
        ]];
        if([best isEqualToString:NSAppearanceNameDarkAqua]) {
            return [NSColor colorWithSRGBRed:0.902 green:0.910 blue:0.925 alpha:1.0];
        }
        return [NSColor colorWithSRGBRed:0.173 green:0.184 blue:0.212 alpha:1.0];
    }];
}

- (NSImage *)sfSymbol:(NSString *)name pointSize:(CGFloat)pt weight:(NSFontWeight)weight {
    NSImage *img = [NSImage imageWithSystemSymbolName:name accessibilityDescription:nil];
    if(img == nil) {
        return nil;
    }
    NSImageSymbolConfiguration *cfg = [NSImageSymbolConfiguration configurationWithPointSize:pt weight:weight];
    return [img imageWithSymbolConfiguration:cfg];
}

- (void)buildMainMenu {
    NSMenu *bar = [[NSMenu alloc] init];
    [NSApp setMainMenu:bar];

    NSMenuItem *appItem = [[NSMenuItem alloc] init];
    [bar addItem:appItem];
    NSMenu *appMenu = [[NSMenu alloc] initWithTitle:@"mAPK"];
    [appMenu addItemWithTitle:@"About mAPK" action:@selector(orderFrontStandardAboutPanel:) keyEquivalent:@""];
    [appMenu addItemWithTitle:@"Open Source Licenses..." action:@selector(onShowLicenses:) keyEquivalent:@""];
    [appMenu addItem:[NSMenuItem separatorItem]];
    [appMenu addItemWithTitle:@"Install CLI Tools..." action:@selector(onInstallCliTools:) keyEquivalent:@""];
    [appMenu addItem:[NSMenuItem separatorItem]];
    [appMenu addItemWithTitle:@"Quit mAPK" action:@selector(terminate:) keyEquivalent:@"q"];
    [appItem setSubmenu:appMenu];

    NSMenuItem *fileItem = [[NSMenuItem alloc] init];
    [bar addItem:fileItem];
    NSMenu *fileMenu = [[NSMenu alloc] initWithTitle:@"File"];
    [fileMenu addItemWithTitle:@"Install APK..." action:@selector(onChooseApk:) keyEquivalent:@"o"];
    [fileMenu addItemWithTitle:@"Close Window" action:@selector(performClose:) keyEquivalent:@"w"];
    [fileItem setSubmenu:fileMenu];

    NSMenuItem *editItem = [[NSMenuItem alloc] init];
    [bar addItem:editItem];
    NSMenu *editMenu = [[NSMenu alloc] initWithTitle:@"Edit"];
    [editMenu addItemWithTitle:@"Copy" action:@selector(copy:) keyEquivalent:@"c"];
    [editMenu addItemWithTitle:@"Select All" action:@selector(selectAll:) keyEquivalent:@"a"];
    [editItem setSubmenu:editMenu];

    NSMenuItem *helpItem = [[NSMenuItem alloc] init];
    [bar addItem:helpItem];
    NSMenu *helpMenu = [[NSMenu alloc] initWithTitle:@"Help"];
    [helpMenu addItemWithTitle:@"Open Source Licenses..." action:@selector(onShowLicenses:) keyEquivalent:@""];
    [helpItem setSubmenu:helpMenu];
    [NSApp setHelpMenu:helpMenu];
}

- (void)onShowLicenses:(id)sender {
    (void)sender;
    if(_licensesController == nil) {
        _licensesController = [[MapkLicensesController alloc] init];
    }
    [_licensesController show];
}

- (BOOL)validateMenuItem:(NSMenuItem *)item {
    if(item.action == @selector(onInstallCliTools:)) {
        NSString *cliPath = resolveEmbeddedCliPath();
        item.state = (cliPath != nil && isCliInstalledAtPath(kCliLinkPath, cliPath))
            ? NSControlStateValueOn
            : NSControlStateValueOff;
        return (cliPath != nil);
    }
    return YES;
}

- (void)onInstallCliTools:(id)sender {
    (void)sender;
    NSString *cliPath = resolveEmbeddedCliPath();
    if(cliPath == nil) {
        NSAlert *alert = [[NSAlert alloc] init];
        alert.alertStyle = NSAlertStyleWarning;
        alert.messageText = @"CLI tool not found";
        alert.informativeText = @"Could not locate the bundled mAPK CLI inside this app.";
        [alert runModal];
        return;
    }

    NSFileManager *fm = [NSFileManager defaultManager];
    if(isCliInstalledAtPath(kCliLinkPath, cliPath)) {
        NSAlert *alert = [[NSAlert alloc] init];
        alert.alertStyle = NSAlertStyleInformational;
        alert.messageText = @"CLI Tools Already Installed";
        alert.informativeText = [NSString stringWithFormat:@"mapk is already linked at %@.", kCliLinkPath];
        [alert addButtonWithTitle:@"OK"];
        [alert addButtonWithTitle:@"Remove Symlink"];
        if([alert runModal] != NSAlertSecondButtonReturn) {
            return;
        }
        dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
            NSError *rmErr = nil;
            BOOL ok = [[NSFileManager defaultManager] removeItemAtPath:kCliLinkPath error:&rmErr];
            NSString *errMsg = nil;
            BOOL canceled = NO;
            if(!ok) {
                ok = runPrivilegedShellCommand(
                    @"mAPK wants to remove the 'mapk' CLI symlink from /usr/local/bin.\n\n",
                    @"rm -f /usr/local/bin/mapk 2>&1 && echo __MAPK_OK__",
                    nil, &errMsg, &canceled);
            }
            dispatch_async(dispatch_get_main_queue(), ^{
                if(canceled) {
                    return;
                }
                NSAlert *res = [[NSAlert alloc] init];
                if(ok) {
                    res.alertStyle = NSAlertStyleInformational;
                    res.messageText = @"CLI Tools Removed";
                    res.informativeText = [NSString stringWithFormat:@"Removed %@.", kCliLinkPath];
                } else {
                    res.alertStyle = NSAlertStyleWarning;
                    res.messageText = @"Could not remove CLI tools";
                    res.informativeText = errMsg ?: rmErr.localizedDescription ?: @"Unknown error";
                }
                [res runModal];
            });
        });
        return;
    }

    if([fm attributesOfItemAtPath:kCliLinkPath error:nil] != nil) {
        NSAlert *confirm = [[NSAlert alloc] init];
        confirm.alertStyle = NSAlertStyleWarning;
        confirm.messageText = @"Replace Existing Command?";
        confirm.informativeText = [NSString stringWithFormat:
            @"%@ already exists. Replace it with a symlink to the bundled mAPK CLI?", kCliLinkPath];
        [confirm addButtonWithTitle:@"Replace"];
        [confirm addButtonWithTitle:@"Cancel"];
        if([confirm runModal] != NSAlertFirstButtonReturn) {
            return;
        }
    }

    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        NSFileManager *bgFm = [NSFileManager defaultManager];
        NSError *fsErr = nil;
        BOOL ok = YES;
        if(![bgFm fileExistsAtPath:kCliLinkDir]) {
            ok = [bgFm createDirectoryAtPath:kCliLinkDir
                 withIntermediateDirectories:YES
                                  attributes:nil
                                       error:&fsErr];
        }
        if(ok && [bgFm attributesOfItemAtPath:kCliLinkPath error:nil] != nil) {
            ok = [bgFm removeItemAtPath:kCliLinkPath error:&fsErr];
        }
        if(ok) {
            ok = [bgFm createSymbolicLinkAtPath:kCliLinkPath
                            withDestinationPath:cliPath
                                          error:&fsErr];
        }

        NSString *errMsg = nil;
        BOOL canceled = NO;
        if(!ok) {
            ok = runPrivilegedShellCommand(
                @"mAPK wants to install the 'mapk' CLI symlink in /usr/local/bin.\n\n",
                @"mkdir -p /usr/local/bin && ln -sf \"$1\" /usr/local/bin/mapk 2>&1 && echo __MAPK_OK__",
                cliPath, &errMsg, &canceled);
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            if(canceled) {
                return;
            }
            NSAlert *res = [[NSAlert alloc] init];
            if(ok) {
                res.alertStyle = NSAlertStyleInformational;
                res.messageText = @"CLI Tools Installed";
                res.informativeText = [NSString stringWithFormat:
                    @"Linked %@ to the bundled mAPK CLI.\n\nYou can now run 'mapk' from Terminal.",
                    kCliLinkPath];
            } else {
                res.alertStyle = NSAlertStyleWarning;
                res.messageText = @"Could not install CLI tools";
                res.informativeText = errMsg ?: fsErr.localizedDescription ?: @"Unknown error";
            }
            [res runModal];
        });
    });
}

- (NSTextField *)makeLabel:(NSString *)text
                      font:(NSFont *)font
                     color:(NSColor *)color
                     align:(NSTextAlignment)align
                     frame:(NSRect)frame {
    NSTextField *lbl = [NSTextField labelWithString:text];
    lbl.frame = frame;
    if(font != nil) {
        lbl.font = font;
    }
    if(color != nil) {
        lbl.textColor = color;
    }
    lbl.alignment = align;
    lbl.lineBreakMode = NSLineBreakByTruncatingMiddle;
    return lbl;
}

- (void)setHeroState:(NSInteger)state title:(NSString *)title subtitle:(NSString *)subtitle {
    if(_dropZone == nil) {
        return;
    }
    if(state == 1) {
        _dropIconView.hidden = YES;
        [_mainSpinner startAnimation:nil];
        _dropTitleLabel.stringValue = title ?: @"Installing...";
        _dropSubLabel.stringValue = subtitle ?: @"";
        return;
    }
    [_mainSpinner stopAnimation:nil];
    _dropIconView.hidden = NO;
    if(state == 2) {
        _dropIconView.image = [self sfSymbol:@"checkmark.circle.fill" pointSize:22 weight:NSFontWeightMedium];
        _dropIconView.contentTintColor = NSColor.systemGreenColor;
        _dropTitleLabel.stringValue = title ?: @"Installed";
        _dropSubLabel.stringValue = subtitle ?: @"Drop another APK or click to browse";
    } else {
        _dropIconView.image = [self sfSymbol:@"square.and.arrow.down" pointSize:22 weight:NSFontWeightMedium];
        _dropIconView.contentTintColor = NSColor.secondaryLabelColor;
        _dropTitleLabel.stringValue = @"Drop an APK to Install";
        _dropSubLabel.stringValue = @"or click to choose an Android package";
    }
}

- (void)ensureMainWindow {
    if(_mainWindow != nil) {
        return;
    }
    CGFloat winW = 380;
    CGFloat winH = 332;
    NSRect winRect = NSMakeRect(0, 0, winW, winH);
    NSWindowStyleMask style = NSWindowStyleMaskTitled
        | NSWindowStyleMaskClosable
        | NSWindowStyleMaskMiniaturizable
        | NSWindowStyleMaskFullSizeContentView;
    _mainWindow = [[NSWindow alloc] initWithContentRect:winRect styleMask:style backing:NSBackingStoreBuffered defer:NO];
    _mainWindow.title = @"mAPK";
    _mainWindow.titlebarAppearsTransparent = YES;
    _mainWindow.titleVisibility = NSWindowTitleHidden;
    _mainWindow.movableByWindowBackground = YES;
    _mainWindow.opaque = NO;
    _mainWindow.backgroundColor = [NSColor clearColor];
    _mainWindow.releasedWhenClosed = NO;

    NSVisualEffectView *backdrop = [[NSVisualEffectView alloc] initWithFrame:winRect];
    backdrop.material = NSVisualEffectMaterialPopover;
    backdrop.blendingMode = NSVisualEffectBlendingModeBehindWindow;
    backdrop.state = NSVisualEffectStateFollowsWindowActiveState;
    backdrop.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
    _mainWindow.contentView = backdrop;

    MapkDropView *content = [[MapkDropView alloc] initWithFrame:backdrop.bounds];
    content.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
    __weak typeof(self) weakSelf = self;
    content.onDropUrls = ^(NSArray<NSURL *> *urls) {
        [weakSelf enqueueUrls:urls];
    };
    content.onDragHoverChanged = ^(BOOL active) {
        if(weakSelf.dropZone != nil) {
            weakSelf.dropZone.dragActive = active;
            [weakSelf.dropZone setNeedsDisplay:YES];
        }
    };
    [backdrop addSubview:content];

    //compact centered titlebar badge (24x17 head mark + 6px gap + title)
    NSFont *titleFont = [NSFont systemFontOfSize:14 weight:NSFontWeightSemibold];
    NSTextField *headerTitle = [self makeLabel:@"mAPK"
                                          font:titleFont
                                         color:NSColor.labelColor
                                         align:NSTextAlignmentLeft
                                         frame:NSZeroRect];
    [headerTitle sizeToFit];
    CGFloat textW = ceil(headerTitle.frame.size.width);
    CGFloat logoW = 24;
    CGFloat logoH = 17;
    CGFloat gap = 6;
    CGFloat totalW = logoW + gap + textW;
    CGFloat startX = floor((winW - totalW) * 0.5);

    NSImageView *headerLogo = [[NSImageView alloc] initWithFrame:NSMakeRect(startX, 12, logoW, logoH)];
    headerLogo.image = [self makeTemplateLogoImage];
    headerLogo.imageScaling = NSImageScaleProportionallyUpOrDown;
    headerLogo.contentTintColor = [self adaptiveLogoTintColor];
    [content addSubview:headerLogo];

    headerTitle.frame = NSMakeRect(startX + logoW + gap, 12, textW, 19);
    [content addSubview:headerTitle];

    //interactive drop / click hero zone
    _dropZone = [[MapkDropZoneView alloc] initWithFrame:NSMakeRect(18, 50, 344, 118)];
    _dropZone.onClick = ^{
        [weakSelf onChooseApk:nil];
    };
    [content addSubview:_dropZone];

    _dropIconView = [[NSImageView alloc] initWithFrame:NSMakeRect((344 - 30) / 2, 24, 30, 30)];
    _dropIconView.imageScaling = NSImageScaleProportionallyDown;
    [_dropZone addSubview:_dropIconView];

    _mainSpinner = [[NSProgressIndicator alloc] initWithFrame:NSMakeRect((344 - 24) / 2, 27, 24, 24)];
    _mainSpinner.style = NSProgressIndicatorStyleSpinning;
    _mainSpinner.controlSize = NSControlSizeRegular;
    _mainSpinner.displayedWhenStopped = NO;
    [_dropZone addSubview:_mainSpinner];

    _dropTitleLabel = [self makeLabel:@""
                                 font:[NSFont systemFontOfSize:13.5 weight:NSFontWeightSemibold]
                                color:NSColor.labelColor
                                align:NSTextAlignmentCenter
                                frame:NSMakeRect(20, 62, 304, 19)];
    [_dropZone addSubview:_dropTitleLabel];

    _dropSubLabel = [self makeLabel:@""
                               font:[NSFont systemFontOfSize:11.5]
                              color:NSColor.secondaryLabelColor
                              align:NSTextAlignmentCenter
                              frame:NSMakeRect(20, 83, 304, 16)];
    [_dropZone addSubview:_dropSubLabel];
    [self setHeroState:0 title:nil subtitle:nil];

    //grouped settings card (3 x 44px rows)
    MapkCardView *settingsInner = [[MapkCardView alloc] initWithFrame:NSMakeRect(18, 182, 344, 132)];
    [content addSubview:settingsInner];

    //row 1: Install to
    [settingsInner addSubview:[self makeLabel:@"Install to"
                                         font:[NSFont systemFontOfSize:13]
                                        color:NSColor.labelColor
                                        align:NSTextAlignmentLeft
                                        frame:NSMakeRect(16, 13, 150, 18)]];

    _destPopup = [[NSPopUpButton alloc] initWithFrame:NSMakeRect(178, 9, 150, 26) pullsDown:NO];
    [_destPopup addItemWithTitle:@"Applications"];
    [_destPopup addItemWithTitle:@"Next to APK"];
    _destPopup.toolTip = resolveDefaultApplicationsDir();
    _destPopup.target = self;
    _destPopup.action = @selector(onDestinationChanged:);
    [settingsInner addSubview:_destPopup];

    NSBox *sep1 = [[NSBox alloc] initWithFrame:NSMakeRect(14, 44, 316, 1)];
    sep1.boxType = NSBoxSeparator;
    [settingsInner addSubview:sep1];

    //row 2: Open after installing
    [settingsInner addSubview:[self makeLabel:@"Open after installing"
                                         font:[NSFont systemFontOfSize:13]
                                        color:NSColor.labelColor
                                        align:NSTextAlignmentLeft
                                        frame:NSMakeRect(16, 57, 220, 18)]];

    _openAfterSwitch = [[NSSwitch alloc] init];
    _openAfterSwitch.controlSize = NSControlSizeSmall;
    NSSize swSize = [_openAfterSwitch fittingSize];
    _openAfterSwitch.frame = NSMakeRect(344 - 16 - swSize.width,
        44 + floor((44 - swSize.height) * 0.5), swSize.width, swSize.height);
    _openAfterSwitch.target = self;
    _openAfterSwitch.action = @selector(onOpenAfterChanged:);
    [settingsInner addSubview:_openAfterSwitch];

    NSBox *sep2 = [[NSBox alloc] initWithFrame:NSMakeRect(14, 88, 316, 1)];
    sep2.boxType = NSBoxSeparator;
    [settingsInner addSubview:sep2];

    //row 3: Default for .apk
    [settingsInner addSubview:[self makeLabel:@"Default for .apk"
                                         font:[NSFont systemFontOfSize:13]
                                        color:NSColor.labelColor
                                        align:NSTextAlignmentLeft
                                        frame:NSMakeRect(16, 101, 160, 18)]];

    _defaultBtn = [NSButton buttonWithTitle:@"Set Default" target:self action:@selector(onSetDefault:)];
    _defaultBtn.controlSize = NSControlSizeSmall;
    if(@available(macOS 26.0, *)) {
#if defined(__MAC_26_0) && __MAC_OS_X_VERSION_MAX_ALLOWED >= __MAC_26_0
        _defaultBtn.bezelStyle = NSBezelStyleGlass;
#else
        //NSBezelStyleGlass = 16 in macOS 26 SDK
        _defaultBtn.bezelStyle = (NSBezelStyle)16;
#endif
    }
    NSSize btnSize = [_defaultBtn fittingSize];
    CGFloat btnW = MAX(88, btnSize.width + 8);
    _defaultBtn.frame = NSMakeRect(344 - 16 - btnW,
        88 + floor((44 - btnSize.height) * 0.5), btnW, btnSize.height);
    [settingsInner addSubview:_defaultBtn];

    _defaultEnabledLabel = [self makeLabel:@"Enabled"
                                      font:[NSFont systemFontOfSize:12.5]
                                     color:NSColor.secondaryLabelColor
                                     align:NSTextAlignmentRight
                                     frame:NSMakeRect(272, 102, 56, 16)];
    [settingsInner addSubview:_defaultEnabledLabel];

    _defaultCheckIcon = [[NSImageView alloc] initWithFrame:NSMakeRect(256, 102, 15, 15)];
    _defaultCheckIcon.image = [self sfSymbol:@"checkmark.circle.fill" pointSize:12.5 weight:NSFontWeightMedium];
    _defaultCheckIcon.contentTintColor = NSColor.secondaryLabelColor;
    [settingsInner addSubview:_defaultCheckIcon];

    [self syncControlsFromDefaults];
    [_mainWindow center];
}

- (void)syncControlsFromDefaults {
    BOOL alongside = [[self destinationSetting] isEqualToString:kDestAlongside];
    [_destPopup selectItemAtIndex:(alongside ? 1 : 0)];
    _openAfterSwitch.state = [self openAfterInstallSetting] ? NSControlStateValueOn : NSControlStateValueOff;

    BOOL isDef = [self isDefaultApkHandler];
    _defaultBtn.hidden = isDef;
    _defaultCheckIcon.hidden = !isDef;
    _defaultEnabledLabel.hidden = !isDef;
}

- (void)showMainWindow {
    [self ensureMainWindow];
    [self syncControlsFromDefaults];
    [_mainWindow makeKeyAndOrderFront:nil];
    [NSApp activateIgnoringOtherApps:YES];
}

- (void)showProgressWindowForFile:(NSString *)fileName dest:(NSString *)destDir {
    if(_progressWindow == nil) {
        NSRect r = NSMakeRect(0, 0, 340, 84);
        _progressWindow = [[NSWindow alloc] initWithContentRect:r
                                                      styleMask:NSWindowStyleMaskTitled | NSWindowStyleMaskFullSizeContentView
                                                        backing:NSBackingStoreBuffered
                                                          defer:NO];
        _progressWindow.title = @"mAPK";
        _progressWindow.titlebarAppearsTransparent = YES;
        _progressWindow.titleVisibility = NSWindowTitleHidden;
        _progressWindow.movableByWindowBackground = YES;
        _progressWindow.opaque = NO;
        _progressWindow.backgroundColor = [NSColor clearColor];
        _progressWindow.releasedWhenClosed = NO;

        NSVisualEffectView *backdrop = [[NSVisualEffectView alloc] initWithFrame:r];
        backdrop.material = NSVisualEffectMaterialPopover;
        backdrop.blendingMode = NSVisualEffectBlendingModeBehindWindow;
        backdrop.state = NSVisualEffectStateActive;
        backdrop.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
        _progressWindow.contentView = backdrop;

        MapkFlippedView *inner = [[MapkFlippedView alloc] initWithFrame:backdrop.bounds];
        inner.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
        [backdrop addSubview:inner];

        NSImageView *hudLogo = [[NSImageView alloc] initWithFrame:NSMakeRect(18, 31, 30, 21)];
        hudLogo.image = [self makeTemplateLogoImage];
        hudLogo.imageScaling = NSImageScaleProportionallyUpOrDown;
        hudLogo.contentTintColor = [self adaptiveLogoTintColor];
        [inner addSubview:hudLogo];

        _progressTitleLabel = [self makeLabel:@"Installing..."
                                         font:[NSFont systemFontOfSize:13 weight:NSFontWeightSemibold]
                                        color:NSColor.labelColor
                                        align:NSTextAlignmentLeft
                                        frame:NSMakeRect(56, 23, 232, 18)];
        [inner addSubview:_progressTitleLabel];

        _progressDestLabel = [self makeLabel:@""
                                        font:[NSFont systemFontOfSize:11]
                                       color:NSColor.secondaryLabelColor
                                       align:NSTextAlignmentLeft
                                       frame:NSMakeRect(56, 44, 232, 15)];
        [inner addSubview:_progressDestLabel];

        _progressSpinner = [[NSProgressIndicator alloc] initWithFrame:NSMakeRect(298, 34, 16, 16)];
        _progressSpinner.style = NSProgressIndicatorStyleSpinning;
        _progressSpinner.controlSize = NSControlSizeSmall;
        [inner addSubview:_progressSpinner];
        [_progressWindow center];
    }
    _progressTitleLabel.stringValue = [NSString stringWithFormat:@"Installing %@...", fileName];
    _progressDestLabel.stringValue = destDir;
    [_progressSpinner startAnimation:nil];
    [_progressWindow makeKeyAndOrderFront:nil];
    [NSApp activateIgnoringOtherApps:YES];
}

- (void)hideProgressWindow {
    if(_progressWindow != nil) {
        [_progressSpinner stopAnimation:nil];
        [_progressWindow orderOut:nil];
    }
}

- (void)onDestinationChanged:(id)sender {
    (void)sender;
    NSString *val = (_destPopup.indexOfSelectedItem == 1) ? kDestAlongside : kDestApplications;
    [[NSUserDefaults standardUserDefaults] setObject:val forKey:kPrefOutputDestination];
}

- (void)onOpenAfterChanged:(id)sender {
    (void)sender;
    BOOL on = (_openAfterSwitch.state == NSControlStateValueOn);
    [[NSUserDefaults standardUserDefaults] setBool:on forKey:kPrefOpenAfterConvert];
}

- (void)onChooseApk:(id)sender {
    (void)sender;
    NSOpenPanel *panel = [NSOpenPanel openPanel];
    panel.canChooseFiles = YES;
    panel.canChooseDirectories = NO;
    panel.allowsMultipleSelection = YES;
    UTType *apkType = [UTType typeWithFilenameExtension:@"apk"];
    if(apkType != nil) {
        panel.allowedContentTypes = @[apkType];
    }
    [self ensureMainWindow];
    [panel beginSheetModalForWindow:_mainWindow completionHandler:^(NSModalResponse resp) {
        if(resp == NSModalResponseOK && panel.URLs.count > 0) {
            [self enqueueUrls:panel.URLs];
        }
    }];
}

- (void)onSetDefault:(id)sender {
    (void)sender;
    UTType *apkType = [UTType typeWithFilenameExtension:@"apk"];
    NSURL *selfUrl = [[NSBundle mainBundle] bundleURL];
    if(apkType == nil || selfUrl == nil) {
        return;
    }
    [[NSWorkspace sharedWorkspace] setDefaultApplicationAtURL:selfUrl
                                            toOpenContentType:apkType
                                            completionHandler:^(NSError * _Nullable error) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [self syncControlsFromDefaults];
            if(error != nil) {
                NSAlert *alert = [[NSAlert alloc] init];
                alert.alertStyle = NSAlertStyleWarning;
                alert.messageText = @"Could not set default handler";
                alert.informativeText = error.localizedDescription;
                [alert runModal];
            }
        });
    }];
}

- (void)enqueueUrls:(NSArray<NSURL *> *)urls {
    for(NSURL *u in urls) {
        if([[u.pathExtension lowercaseString] isEqualToString:@"apk"]) {
            [_queue addObject:u];
        }
    }
    [self processNextInQueue];
}

- (void)application:(NSApplication *)application openURLs:(NSArray<NSURL *> *)urls {
    (void)application;
    _launchedWithFiles = YES;
    [self enqueueUrls:urls];
}

- (void)applicationDidFinishLaunching:(NSNotification *)notification {
    (void)notification;
    [self buildMainMenu];
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(150 * NSEC_PER_MSEC)), dispatch_get_main_queue(), ^{
        if(!self.launchedWithFiles) {
            [self showMainWindow];
        }
    });
}

- (BOOL)applicationShouldHandleReopen:(NSApplication *)sender hasVisibleWindows:(BOOL)flag {
    (void)sender;
    if(!flag) {
        [self showMainWindow];
    }
    return YES;
}

- (void)processNextInQueue {
    if(_isInstalling) {
        return;
    }
    if(_queue.count < 1) {
        [self hideProgressWindow];
        if(_launchedWithFiles && (_mainWindow == nil || ![_mainWindow isVisible]) && !_showingErrorAlert) {
            [NSApp terminate:nil];
        }
        return;
    }

    NSURL *apkURL = _queue[0];
    [_queue removeObjectAtIndex:0];
    _isInstalling = YES;

    NSString *destDir = [self resolveDestinationForApk:apkURL];
    NSString *fileName = apkURL.lastPathComponent ?: @"app.apk";
    BOOL openAfter = [self openAfterInstallSetting];

    if(_mainWindow != nil && [_mainWindow isVisible]) {
        [self setHeroState:1 title:[NSString stringWithFormat:@"Installing %@...", fileName] subtitle:destDir];
    } else {
        [self showProgressWindowForFile:fileName dest:destDir];
    }

    dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT, 0), ^{
        NSString *projectRoot = resolveHostRuntimeRoot();
        NSString *javaHome = resolveHostJavaHome(projectRoot);

        NSString *createdAppPath = nil;
        NSString *errText = nil;
        int exitCode = 1;

        if(projectRoot == nil || projectRoot.length < 1) {
            errText = @"Missing bundled runtime in mAPK.app/Contents/Resources/runtime and MapkProjectRoot in Info.plist.";
        } else {
            NSString *cliPath = [projectRoot stringByAppendingPathComponent:@"mapk"];
            NSTask *task = [[NSTask alloc] init];
            task.executableURL = [NSURL fileURLWithPath:cliPath];
            task.arguments = @[@"install", apkURL.path, @"--out", destDir];

            NSMutableDictionary *env = [NSMutableDictionary dictionaryWithDictionary:
                [[NSProcessInfo processInfo] environment]];
            NSString *origPath = env[@"PATH"] ?: @"/usr/bin:/bin:/usr/sbin:/sbin";
            env[@"PATH"] = [@"/opt/homebrew/bin:/usr/local/bin:" stringByAppendingString:origPath];
            if(javaHome != nil && javaHome.length > 0) {
                env[@"MAPK_JAVA_HOME"] = javaHome;
            }
            task.environment = env;

            NSPipe *outPipe = [NSPipe pipe];
            NSPipe *errPipe = [NSPipe pipe];
            task.standardOutput = outPipe;
            task.standardError = errPipe;

            NSError *launchErr = nil;
            if([task launchAndReturnError:&launchErr]) {
                __block NSData *outData = nil;
                __block NSData *errData = nil;
                dispatch_group_t grp = dispatch_group_create();
                dispatch_group_async(grp, dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT, 0), ^{
                    outData = [[outPipe fileHandleForReading] readDataToEndOfFile];
                });
                dispatch_group_async(grp, dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT, 0), ^{
                    errData = [[errPipe fileHandleForReading] readDataToEndOfFile];
                });
                dispatch_group_wait(grp, DISPATCH_TIME_FOREVER);
                [task waitUntilExit];
                exitCode = task.terminationStatus;

                NSString *outStr = outData ? [[NSString alloc] initWithData:outData encoding:NSUTF8StringEncoding] : @"";
                NSString *errStr = errData ? [[NSString alloc] initWithData:errData encoding:NSUTF8StringEncoding] : @"";
                for(NSString *line in [outStr componentsSeparatedByCharactersInSet:[NSCharacterSet newlineCharacterSet]]) {
                    NSString *trimmed = [line stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceCharacterSet]];
                    if([trimmed hasPrefix:@"macOS App:"]) {
                        NSString *val = [trimmed substringFromIndex:[@"macOS App:" length]];
                        createdAppPath = [val stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceCharacterSet]];
                    }
                }
                if(exitCode != 0) {
                    errText = errStr.length > 0 ? errStr : (outStr.length > 0 ? outStr : @"Installation failed.");
                }
            } else {
                errText = launchErr ? launchErr.localizedDescription : @"Failed to launch mapk CLI.";
            }
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            self.isInstalling = NO;
            BOOL ok = (exitCode == 0 && createdAppPath != nil
                && [[NSFileManager defaultManager] fileExistsAtPath:createdAppPath]);
            if(ok) {
                NSURL *appURL = [NSURL fileURLWithPath:createdAppPath];
                [self setHeroState:2
                             title:[NSString stringWithFormat:@"Installed %@", appURL.lastPathComponent]
                          subtitle:@"Drop another APK or click to browse"];
                if(openAfter) {
                    [[NSWorkspace sharedWorkspace] openApplicationAtURL:appURL
                                                          configuration:[NSWorkspaceOpenConfiguration configuration]
                                                      completionHandler:nil];
                } else {
                    [[NSWorkspace sharedWorkspace] activateFileViewerSelectingURLs:@[appURL]];
                }
            } else {
                [self setHeroState:0 title:nil subtitle:nil];
                [self hideProgressWindow];
                self.showingErrorAlert = YES;
                NSAlert *alert = [[NSAlert alloc] init];
                alert.alertStyle = NSAlertStyleCritical;
                alert.messageText = [NSString stringWithFormat:@"Failed to install %@", fileName];
                alert.informativeText = errText ?: @"Unknown error";
                [alert runModal];
                self.showingErrorAlert = NO;
            }
            [self processNextInQueue];
        });
    });
}

@end

static int runCheckConfig(void) {
    NSString *projectRoot = resolveHostRuntimeRoot();
    NSString *javaHome = resolveHostJavaHome(projectRoot) ?: @"";
    NSString *licensesDir = resolveLicensesDir(projectRoot) ?: @"";
    if(projectRoot == nil || projectRoot.length < 1) {
        fprintf(stderr, "Missing bundled runtime and MapkProjectRoot in Info.plist\n");
        return 1;
    }
    NSString *destPref = [[NSUserDefaults standardUserDefaults] stringForKey:kPrefOutputDestination];
    if(![destPref isEqualToString:kDestAlongside]) {
        destPref = resolveDefaultApplicationsDir();
    }
    BOOL openAfter = [[NSUserDefaults standardUserDefaults] boolForKey:kPrefOpenAfterConvert];
    printf("projectRoot=%s\n", [projectRoot UTF8String]);
    printf("javaHome=%s\n", [javaHome UTF8String]);
    printf("licensesDir=%s\n", [licensesDir UTF8String]);
    printf("defaultDest=%s\n", [destPref UTF8String]);
    printf("openAfterConvert=%s\n", openAfter ? "true" : "false");
    return 0;
}

static int snapshotWindowToPng(NSWindow *window, const char *outPath) {
    [window layoutIfNeeded];
    NSView *root = window.contentView;
    NSRect b = root.bounds;
    NSBitmapImageRep *rep = [[NSBitmapImageRep alloc]
        initWithBitmapDataPlanes:NULL
                      pixelsWide:(NSInteger)(b.size.width * 2)
                      pixelsHigh:(NSInteger)(b.size.height * 2)
                   bitsPerSample:8
                 samplesPerPixel:4
                        hasAlpha:YES
                        isPlanar:NO
                  colorSpaceName:NSCalibratedRGBColorSpace
                     bytesPerRow:0
                    bitsPerPixel:0];
    rep.size = b.size;
    [root cacheDisplayInRect:b toBitmapImageRep:rep];

    NSData *png = [rep representationUsingType:NSBitmapImageFileTypePNG properties:@{}];
    if(png == nil) {
        fprintf(stderr, "Failed to encode snapshot PNG\n");
        return 1;
    }
    NSString *path = [NSString stringWithUTF8String:outPath];
    if(![png writeToFile:path atomically:YES]) {
        fprintf(stderr, "Failed to write %s\n", outPath);
        return 1;
    }
    return 0;
}

static int runSnapshot(const char *outPath) {
    NSApplication *app = [NSApplication sharedApplication];
    [app setActivationPolicy:NSApplicationActivationPolicyProhibited];
    MapkHostDelegate *delegate = [[MapkHostDelegate alloc] init];
    app.delegate = delegate;
    [delegate ensureMainWindow];
    [delegate syncControlsFromDefaults];
    return snapshotWindowToPng(delegate.mainWindow, outPath);
}

static int runSnapshotLicenses(const char *outPath) {
    NSApplication *app = [NSApplication sharedApplication];
    [app setActivationPolicy:NSApplicationActivationPolicyProhibited];
    MapkLicensesController *ctrl = [[MapkLicensesController alloc] init];
    [ctrl ensureWindow];
    return snapshotWindowToPng(ctrl.window, outPath);
}

int main(int argc, const char *argv[]) {
    @autoreleasepool {
        for(int i = 1; i < argc; i++) {
            if(strcmp(argv[i], "--check-config") == 0) {
                return runCheckConfig();
            }
            if(strcmp(argv[i], "--snapshot") == 0 && i + 1 < argc) {
                return runSnapshot(argv[i + 1]);
            }
            if(strcmp(argv[i], "--snapshot-licenses") == 0 && i + 1 < argc) {
                return runSnapshotLicenses(argv[i + 1]);
            }
        }
        NSApplication *app = [NSApplication sharedApplication];
        [app setActivationPolicy:NSApplicationActivationPolicyRegular];
        MapkHostDelegate *delegate = [[MapkHostDelegate alloc] init];
        app.delegate = delegate;
        [app run];
    }
    return 0;
}
