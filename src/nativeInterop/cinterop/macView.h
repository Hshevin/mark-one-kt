#pragma once
#import <Foundation/Foundation.h>

// Foundation declares this method in a category. Kotlin can override the protocol declaration.
@protocol KitTabObserver <NSObject>
- (void)observeValueForKeyPath:(NSString *)path ofObject:(id)object
                        change:(NSDictionary *)change context:(void *)context;
@end

// These accessibility entry points belong to an NSObject category, too.
@protocol KitAccessView <NSObject>
- (id _Nullable)accessibilityHitTest:(NSPoint)point;
- (id _Nullable)accessibilityFocusedUIElement;
- (id _Nullable)accessibilityAttributeValue:(NSString * _Nonnull)attribute;
@end

@protocol KitAccessElement <NSObject>
- (BOOL)accessibilityNotifiesWhenDestroyed;
- (NSArray<NSString *> * _Nonnull)accessibilityAttributeNames;
- (id _Nullable)accessibilityAttributeValue:(NSString * _Nonnull)attribute;
- (BOOL)accessibilityIsAttributeSettable:(NSString * _Nonnull)attribute;
- (void)accessibilitySetValue:(id _Nullable)value forAttribute:(NSString * _Nonnull)attribute;
- (NSArray<NSString *> * _Nonnull)accessibilityActionNames;
- (NSString * _Nullable)accessibilityActionDescription:(NSString * _Nonnull)action;
- (void)accessibilityPerformAction:(NSString * _Nonnull)action;
@end

typedef int (*KitMacPaginate)(void *owner, double width, double height, double x, double y, double w, double h);
typedef int (*KitMacPrintPage)(void *owner, void *context, int page);
typedef void (*KitMacPrintReady)(void *owner, void *settings, int accepted);
