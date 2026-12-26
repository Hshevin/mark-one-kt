#pragma once
#import <Foundation/Foundation.h>

// Foundation declares this method in a category. Kotlin can override the protocol declaration.
@protocol KitTabObserver <NSObject>
- (void)observeValueForKeyPath:(NSString *)path ofObject:(id)object
                        change:(NSDictionary *)change context:(void *)context;
@end
