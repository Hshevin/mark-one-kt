#pragma once
#import <AppKit/AppKit.h>
#import <ApplicationServices/ApplicationServices.h>

// AppKit calls these methods on the UI thread, only during a synchronous NSPrintOperation.
// Keep the document in Kotlin. The view only borrows its callback for the duration of the job.
@interface MarkIPrintView : NSView
@property(nonatomic) void *owner;
@property(nonatomic) KitMacPrintPage draw;
@property(nonatomic) NSInteger count;
@property(nonatomic) NSSize paper;
@property(nonatomic) BOOL stopped;
@end

@implementation MarkIPrintView
- (BOOL)isFlipped { return YES; }
- (BOOL)knowsPageRange:(NSRangePointer)range {
    if (range) *range = NSMakeRange(1, self.count);
    return YES;
}
- (NSRect)rectForPage:(NSInteger)page {
    return NSMakeRect(0, (page - 1) * self.paper.height, self.paper.width, self.paper.height);
}
- (NSPoint)locationOfPrintRect:(NSRect)rect { return NSZeroPoint; }
- (void)drawRect:(NSRect)rect {
    NSPrintOperation *operation = NSPrintOperation.currentOperation;
    NSInteger page = operation.currentPage;
    if (self.stopped || !self.owner) return;
    CGContextRef cr = NSGraphicsContext.currentContext.CGContext;
    BOOL ok = cr && page >= 1 && page <= self.count;
    if (ok) {
        CGContextSaveGState(cr);
        CGContextTranslateCTM(cr, 0, [self rectForPage:page].origin.y);
        ok = self.draw(self.owner, cr, (int)page);
        CGContextRestoreGState(cr);
    }
    if (!ok) {
        self.stopped = YES;
        operation.printInfo.jobDisposition = NSPrintCancelJob;
        PMSessionSetError((PMPrintSession)operation.printInfo.PMPrintSession, kPMCancel);
    }
}
@end

// An isolated PDF destination exercises the same Core Graphics page callback. It never
// creates an NSPrintOperation, selects a device, or falls back to the system spooler.
static int marki_mac_print_file(void *owner, NSURL *url, NSSize paper, KitMacPaginate paginate, KitMacPrintPage draw) {
    CGRect box = CGRectMake(0, 0, paper.width, paper.height);
    int count = paginate(owner, box.size.width, box.size.height, 18, 18, box.size.width - 36, box.size.height - 36);
    if (count <= 0) return -1;
    CGContextRef cr = CGPDFContextCreateWithURL((__bridge CFURLRef)url, &box, NULL);
    if (!cr) return -1;
    BOOL ok = YES;
    @try {
        for (int index = 0; index < count && ok; ++index) @autoreleasepool {
            CGPDFContextBeginPage(cr, NULL);
            CGContextSaveGState(cr);
            CGContextTranslateCTM(cr, 0, paper.height);
            CGContextScaleCTM(cr, 1, -1);
            [NSGraphicsContext saveGraphicsState];
            @try {
                [NSGraphicsContext setCurrentContext:[NSGraphicsContext graphicsContextWithCGContext:cr flipped:YES]];
                ok = draw(owner, cr, index + 1);
            } @finally {
                [NSGraphicsContext restoreGraphicsState];
                CGContextRestoreGState(cr);
                CGPDFContextEndPage(cr);
            }
        }
    } @finally {
        CGPDFContextClose(cr);
        CGContextRelease(cr);
    }
    return ok ? 1 : -1;
}

static int marki_mac_print_job(void *owner, NSString *title, double width, double height, int landscape,
                               KitMacPaginate paginate, KitMacPrintPage draw, NSString *output) {
    @autoreleasepool {
        NSSize paper = NSMakeSize(width > 0 ? width : 612, height > 0 ? height : 792);
        if (output) {
            if (landscape == 1) paper = NSMakeSize(paper.height, paper.width);
            return marki_mac_print_file(owner, [NSURL fileURLWithPath:output], paper, paginate, draw);
        }
        if (NSPrintOperation.currentOperation) return -1;
        // Use a private settings object. An explicit panel response distinguishes Cancel from
        // failure to start an operation, and final paper geometry is available for pagination.
        NSPrintInfo *info = [[NSPrintInfo alloc] initWithDictionary:@{}];
        MarkIPrintView *view = nil;
        @try {
            if (width > 0) info.paperSize = paper;
            if (landscape >= 0)
                info.orientation = landscape ? NSPaperOrientationLandscape : NSPaperOrientationPortrait;
            NSPrintPanel *panel = [NSPrintPanel printPanel];
            panel.options |= NSPrintPanelShowsPageRange | NSPrintPanelShowsOrientation | NSPrintPanelShowsPaperSize;
            if ([panel runModalWithPrintInfo:info] != NSModalResponseOK) return 0;
            if ([info.jobDisposition isEqualToString:NSPrintCancelJob]) return 0;
            paper = info.paperSize;
            NSRect area = info.imageablePageBounds;
            int count = paginate(owner, paper.width, paper.height, area.origin.x, paper.height - NSMaxY(area),
                                 area.size.width, area.size.height);
            if (count < 1) return -1;
            info.leftMargin = info.rightMargin = info.topMargin = info.bottomMargin = 0;
            info.horizontalPagination = info.verticalPagination = NSPrintingPaginationModeClip;
            info.horizontallyCentered = info.verticallyCentered = NO;
            view = [[MarkIPrintView alloc] initWithFrame:NSMakeRect(0, 0, paper.width, paper.height * count)];
            view.owner = owner;
            view.draw = draw;
            view.paper = paper;
            view.count = count;
            NSPrintOperation *operation = [NSPrintOperation printOperationWithView:view printInfo:info];
            operation.jobTitle = title;
            operation.showsPrintPanel = NO;
            operation.canSpawnSeparateThread = NO;
            BOOL ok = [operation runOperation];
            if (view.stopped || [operation.printInfo.jobDisposition isEqualToString:NSPrintCancelJob]) return 0;
            return ok ? 1 : -1;
        } @finally {
            view.owner = NULL;
#if !__has_feature(objc_arc)
            [view release];
            [info release];
#endif
        }
    }
}
