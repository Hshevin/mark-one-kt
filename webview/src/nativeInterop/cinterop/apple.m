#import <AppKit/AppKit.h>
#import <WebKit/WebKit.h>
#include "web.h"

// The browser gets a fresh data store, delegates and content world on each visit.
API_AVAILABLE(macos(12.0))
@interface MarkIWeb : NSObject <WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler>
@property(nonatomic) void *owner;
@property(nonatomic) mw_event event;
@property(nonatomic, strong) WKWebView *view;
@property(nonatomic, copy) NSString *address;
@property(nonatomic, copy) NSString *document;
@property(nonatomic, copy) NSString *script;
@property(nonatomic) BOOL started;
@property(nonatomic) BOOL ready;
@property(nonatomic) BOOL failed;
@end

@implementation MarkIWeb
- (void)send:(int)kind text:(NSString *)text {
    if (!_owner || _failed) return;
    if (kind == MW_ERROR || kind == MW_UNAVAILABLE) _failed = YES;
    _event(_owner, kind, text.UTF8String);
}

- (BOOL)matches:(NSURL *)url {
    return _owner && !_failed && [url.absoluteString isEqualToString:_address];
}

- (void)startIn:(NSView *)parent {
    WKWebViewConfiguration *config = [WKWebViewConfiguration new];
    config.websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore;
    config.defaultWebpagePreferences.allowsContentJavaScript = NO;
    config.preferences.javaScriptCanOpenWindowsAutomatically = NO;
    config.mediaTypesRequiringUserActionForPlayback = WKAudiovisualMediaTypeAll;
    if (_script) {
        [config.userContentController addScriptMessageHandler:self
            contentWorld:WKContentWorld.defaultClientWorld name:@"marki"];
    }
    _view = [[WKWebView alloc] initWithFrame:NSMakeRect(0, 0, 1, 1) configuration:config];
    _view.navigationDelegate = self;
    _view.UIDelegate = self;
    _view.hidden = YES;
    [parent addSubview:_view];
    [_view addObserver:self forKeyPath:@"title" options:NSKeyValueObservingOptionNew context:NULL];

    // The network page may load just its top-level document. Frame policy is checked separately.
    NSString *block = @"{\"trigger\":{\"url-filter\":\".*\"},\"action\":{\"type\":\"block\"}}";
    NSString *main = @"{\"trigger\":{\"url-filter\":\"^https://\",\"resource-type\":[\"document\"]},"
                      "\"action\":{\"type\":\"ignore-previous-rules\"}}";
    NSString *rules = _document ? [NSString stringWithFormat:@"[%@]", block]
                                : [NSString stringWithFormat:@"[%@,%@]", block, main];
    __weak MarkIWeb *weak = self;
    [WKContentRuleListStore.defaultStore compileContentRuleListForIdentifier:
        (_document ? @"marki-local-1" : @"marki-network-1") encodedContentRuleList:rules
        completionHandler:^(WKContentRuleList *list, NSError *error) {
            MarkIWeb *session = weak;
            if (!session.owner) return;
            if (!list || error) {
                [session send:MW_UNAVAILABLE text:@"WebKit content rules unavailable"];
                return;
            }
            [session.view.configuration.userContentController addContentRuleList:list];
            NSURL *url = [NSURL URLWithString:session.address];
            if (!url) { [session send:MW_ERROR text:@"Invalid document address"]; return; }
            if (session.document) [session.view loadHTMLString:session.document baseURL:url];
            else [session.view loadRequest:[NSURLRequest requestWithURL:url]];
        }];
}

- (void)observeValueForKeyPath:(NSString *)key ofObject:(id)object change:(NSDictionary *)change context:(void *)context {
    if (object == _view && [_view.title length] <= 2048) [self send:MW_TITLE text:_view.title];
}

- (void)webView:(WKWebView *)view decidePolicyForNavigationAction:(WKNavigationAction *)action
 decisionHandler:(void (^)(WKNavigationActionPolicy))decide {
    NSURL *url = action.request.URL;
    BOOL main = action.targetFrame.isMainFrame && !action.shouldPerformDownload;
    if (main && !_started && [self matches:url]) {
        _started = YES;
        decide(WKNavigationActionPolicyAllow);
        return;
    }
    decide(WKNavigationActionPolicyCancel);
    if (!_ready && main) [self send:MW_ERROR text:@"Navigation or redirect denied"];
    else if (!_document && main && action.sourceFrame.isMainFrame &&
             action.navigationType == WKNavigationTypeLinkActivated && url.absoluteString.length <= MW_MAX_URL)
        [self send:MW_NAVIGATE text:url.absoluteString];
}

- (void)webView:(WKWebView *)view decidePolicyForNavigationResponse:(WKNavigationResponse *)answer
 decisionHandler:(void (^)(WKNavigationResponsePolicy))decide {
    NSURLResponse *response = answer.response;
    BOOL ok = answer.isForMainFrame && answer.canShowMIMEType && [self matches:response.URL];
    if ([response isKindOfClass:NSHTTPURLResponse.class]) {
        NSHTTPURLResponse *http = (NSHTTPURLResponse *)response;
        NSString *disposition = [http valueForHTTPHeaderField:@"Content-Disposition"].lowercaseString;
        ok = ok && http.statusCode >= 200 && http.statusCode < 300 &&
            ![disposition containsString:@"attachment"] &&
            ([response.MIMEType isEqualToString:@"text/html"] || [response.MIMEType isEqualToString:@"text/plain"]);
    }
    decide(ok ? WKNavigationResponsePolicyAllow : WKNavigationResponsePolicyCancel);
    if (!ok && answer.isForMainFrame) [self send:MW_ERROR text:@"Unexpected document response"];
}

- (void)webView:(WKWebView *)view didFinishNavigation:(WKNavigation *)navigation {
    if (!_started || _ready || ![self matches:view.URL]) {
        [self send:MW_ERROR text:@"Document origin changed"];
        return;
    }
    [self send:MW_TITLE text:view.title.length <= 2048 ? view.title : nil];
    if (!_script) {
        _ready = YES;
        [self send:MW_READY text:nil];
        return;
    }
    __weak MarkIWeb *weak = self;
    [view evaluateJavaScript:_script inFrame:nil inContentWorld:WKContentWorld.defaultClientWorld
        completionHandler:^(id value, NSError *error) {
            MarkIWeb *session = weak;
            if (![session matches:session.view.URL]) return;
            if (error || ![value isEqual:@YES]) {
                [session send:MW_ERROR text:@"Local application script failed"];
                return;
            }
            session.ready = YES;
            [session send:MW_READY text:nil];
        }];
}

- (void)userContentController:(WKUserContentController *)controller didReceiveScriptMessage:(WKScriptMessage *)message {
    WKSecurityOrigin *origin = message.frameInfo.securityOrigin;
    if (!_script || message.webView != _view || !message.frameInfo.isMainFrame ||
        ![self matches:_view.URL] || ![origin.protocol isEqualToString:@"https"] ||
        ![origin.host isEqualToString:_view.URL.host] || (origin.port != 0 && origin.port != 443) ||
        ![message.body isKindOfClass:NSString.class]) return;
    NSString *text = message.body;
    if (text.length <= MW_MAX_WIRE && text.length == [text lengthOfBytesUsingEncoding:NSUTF8StringEncoding] &&
        text.length == strlen(text.UTF8String)) [self send:MW_MESSAGE text:text];
}

- (void)webView:(WKWebView *)view didFailNavigation:(WKNavigation *)nav withError:(NSError *)error {
    [self send:MW_ERROR text:@"WebKit navigation failed"];
}
- (void)webView:(WKWebView *)view didFailProvisionalNavigation:(WKNavigation *)nav withError:(NSError *)error {
    if (!_ready || error.code != NSURLErrorCancelled) [self send:MW_ERROR text:@"WebKit load failed"];
}
- (void)webViewWebContentProcessDidTerminate:(WKWebView *)view {
    [self send:MW_ERROR text:@"WebKit process terminated"];
}
- (WKWebView *)webView:(WKWebView *)view createWebViewWithConfiguration:(WKWebViewConfiguration *)configuration
    forNavigationAction:(WKNavigationAction *)action windowFeatures:(WKWindowFeatures *)features { return nil; }
- (void)webView:(WKWebView *)view runOpenPanelWithParameters:(WKOpenPanelParameters *)parameters
    initiatedByFrame:(WKFrameInfo *)frame completionHandler:(void (^)(NSArray<NSURL *> *))reply { reply(nil); }
- (void)webView:(WKWebView *)view requestMediaCapturePermissionForOrigin:(WKSecurityOrigin *)origin
    initiatedByFrame:(WKFrameInfo *)frame type:(WKMediaCaptureType)type
    decisionHandler:(void (^)(WKPermissionDecision))reply { reply(WKPermissionDecisionDeny); }
- (void)webView:(WKWebView *)view requestGeolocationPermissionForOrigin:(WKSecurityOrigin *)origin
    initiatedByFrame:(WKFrameInfo *)frame decisionHandler:(void (^)(WKPermissionDecision))reply {
    reply(WKPermissionDecisionDeny);
}
- (void)webView:(WKWebView *)view navigationAction:(WKNavigationAction *)action didBecomeDownload:(WKDownload *)download {
    [download cancel:nil];
}
- (void)webView:(WKWebView *)view navigationResponse:(WKNavigationResponse *)response didBecomeDownload:(WKDownload *)download {
    [download cancel:nil];
}

- (void)detach {
    _owner = NULL;
    _event = NULL;
    [_view removeObserver:self forKeyPath:@"title"];
    if (_script) [_view.configuration.userContentController removeScriptMessageHandlerForName:@"marki"
        contentWorld:WKContentWorld.defaultClientWorld];
    _view.navigationDelegate = nil;
    _view.UIDelegate = nil;
    [_view stopLoading];
    [_view removeFromSuperview];
    _view = nil;
}
@end

void *mw_create(void *parent, void *owner, mw_event callback, const char *address,
                const char *document, const char *script) {
    if (@available(macOS 12.0, *)) {
        if (script && !document) return NULL;
        MarkIWeb *session = [MarkIWeb new];
        session.owner = owner;
        session.event = callback;
        session.address = @(address);
        if (document) session.document = @(document);
        if (script) session.script = @(script);
        [session startIn:(__bridge NSView *)parent];
        return (__bridge_retained void *)session;
    }
    return NULL;
}

void mw_place(void *handle, double width, double height, double density, const char *name) {
    (void)density;
    if (@available(macOS 12.0, *)) {
        WKWebView *view = ((__bridge MarkIWeb *)handle).view;
        view.frame = NSMakeRect(0, 0, width, height);
        view.accessibilityLabel = @(name);
    }
}
void mw_show(void *handle, int visible) {
    if (@available(macOS 12.0, *)) ((__bridge MarkIWeb *)handle).view.hidden = !visible;
}
int mw_focus(void *handle) {
    if (@available(macOS 12.0, *)) {
        WKWebView *view = ((__bridge MarkIWeb *)handle).view;
        return !view.hidden && [view.window makeFirstResponder:view];
    }
    return 0;
}
int mw_post(void *handle, const char *invocation) {
    if (@available(macOS 12.0, *)) {
        MarkIWeb *session = (__bridge MarkIWeb *)handle;
        if (session.ready && session.script && [session matches:session.view.URL]) {
            [session.view evaluateJavaScript:@(invocation) inFrame:nil inContentWorld:WKContentWorld.defaultClientWorld
                completionHandler:nil];
            return 1;
        }
    }
    return 0;
}
void mw_close(void *handle) {
    if (@available(macOS 12.0, *)) [(__bridge_transfer MarkIWeb *)handle detach];
}
