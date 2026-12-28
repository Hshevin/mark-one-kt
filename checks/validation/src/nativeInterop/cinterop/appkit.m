#import <AppKit/AppKit.h>
#include <sys/resource.h>
#include "events.h"

long long probe_peak_bytes(void) {
    struct rusage usage;
    return getrusage(RUSAGE_SELF, &usage) ? -1 : usage.ru_maxrss;
}

int probe_event(int event, double x, double y, double scale) {
    NSWindow *window = nil;
    for (NSWindow *w in NSApp.windows)
        if (w.visible && [w.title isEqualToString:@"MarkI validation"]) window = w;
    if (!window) return 0;
    NSView *view = window.contentView;
    NSPoint p = [view convertPoint:NSMakePoint(x, y) toView:nil];
    NSTimeInterval now = NSProcessInfo.processInfo.systemUptime;
    if (event == PROBE_TEXT) {
        if (![window.firstResponder isKindOfClass:NSTextView.class]) return 0;
        [(NSTextView *)window.firstResponder insertText:@"probe" replacementRange:NSMakeRange(NSNotFound, 0)];
    } else if (event == PROBE_WHEEL) {
        // A CGEvent-backed NSEvent has no attached window. Its location must be in base coordinates.
        CGEventRef wheel = CGEventCreateScrollWheelEvent(NULL, kCGScrollEventUnitLine, 1, -1);
        if (!wheel) return 0;
        CGEventSetLocation(wheel, CGPointMake(p.x, NSMaxY(NSScreen.screens.firstObject.frame) - p.y));
        [view scrollWheel:[NSEvent eventWithCGEvent:wheel]];
        CFRelease(wheel);
    } else if (event == PROBE_DOWN || event == PROBE_UP) {
        // NSWindow may suppress a non-key window's activation click during repeated launches.
        // Address the application's own responder directly, as for the local scroll event.
        NSEvent *mouse = [NSEvent mouseEventWithType:event == PROBE_DOWN ? NSEventTypeLeftMouseDown : NSEventTypeLeftMouseUp
            location:p modifierFlags:0 timestamp:now windowNumber:window.windowNumber context:nil
            eventNumber:0 clickCount:1 pressure:1.0];
        if (event == PROBE_DOWN) [view mouseDown:mouse];
        else [view mouseUp:mouse];
    } else {
        unsigned short code = event == PROBE_F6 ? 97 : event == PROBE_TAB ? 48 : event == PROBE_SPACE ? 49 : 53;
        NSString *text = event == PROBE_F6 ? @"\uF709" : event == PROBE_TAB ? @"\t" : event == PROBE_SPACE ? @" " : @"\033";
        for (int up = 0; up < 2; up++) {
            NSEvent *key = [NSEvent keyEventWithType:up ? NSEventTypeKeyUp : NSEventTypeKeyDown
                location:p modifierFlags:0 timestamp:now windowNumber:window.windowNumber context:nil
                characters:text charactersIgnoringModifiers:text isARepeat:NO keyCode:code];
            NSResponder *recipient = [window.firstResponder isKindOfClass:NSTextView.class] ? window.firstResponder : view;
            if (up) [recipient keyUp:key];
            else [recipient keyDown:key];
        }
    }
    return 1;
}

long long probe_cpu_ns(void) {
    struct rusage u;
    if (getrusage(RUSAGE_SELF, &u)) return -1;
    return (u.ru_utime.tv_sec + u.ru_stime.tv_sec) * 1000000000LL +
           (u.ru_utime.tv_usec + u.ru_stime.tv_usec) * 1000LL;
}

#include <mach/mach.h>
long long probe_resident_bytes(void) {
    mach_task_basic_info_data_t info;
    mach_msg_type_number_t count = MACH_TASK_BASIC_INFO_COUNT;
    if (task_info(mach_task_self(), MACH_TASK_BASIC_INFO, (task_info_t)&info, &count) != KERN_SUCCESS) return -1;
    return (long long)info.resident_size;
}
