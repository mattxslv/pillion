#import <Foundation/Foundation.h>
#import <CoreGraphics/CoreGraphics.h>

NS_ASSUME_NONNULL_BEGIN

/// Baseline 4:2:0 JPEG of `image` with per-image optimised Huffman tables (jpge, two passes), libjpeg-style
/// `quality` 1...100. No metadata. nil on failure (the caller falls back to ImageIO).
FOUNDATION_EXPORT NSData * _Nullable WPJpegEncode(CGImageRef image, int quality);   // extern "C": Swift links it by its C name

NS_ASSUME_NONNULL_END
