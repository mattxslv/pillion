#import "JpgeBridge.h"
#include <vector>
#include "jpge/jpge.h"

NSData * _Nullable WPJpegEncode(CGImageRef image, int quality) {
    if (image == NULL || quality < 1 || quality > 100) return nil;
    const size_t w = CGImageGetWidth(image), h = CGImageGetHeight(image);
    if (w == 0 || h == 0 || w > 4096 || h > 4096) return nil;
    // RGBX pixels (alpha byte ignored by the encoder's 4-channel path).
    std::vector<uint8_t> px(w * h * 4);
    CGColorSpaceRef cs = CGColorSpaceCreateDeviceRGB();
    CGContextRef ctx = CGBitmapContextCreate(px.data(), w, h, 8, w * 4, cs,
                                             kCGImageAlphaNoneSkipLast | kCGBitmapByteOrder32Big);
    CGColorSpaceRelease(cs);
    if (ctx == NULL) return nil;
    CGContextDrawImage(ctx, CGRectMake(0, 0, w, h), image);
    CGContextRelease(ctx);
    jpge::params p;
    p.m_quality = quality;
    p.m_subsampling = jpge::H2V2;
    p.m_two_pass_flag = true;          // optimised Huffman tables
    int size = (int)(w * h * 3 + 2048);
    std::vector<uint8_t> out((size_t)size);
    if (!jpge::compress_image_to_jpeg_file_in_memory(out.data(), size, (int)w, (int)h, 4, px.data(), p)) return nil;
    return [NSData dataWithBytes:out.data() length:(NSUInteger)size];
}
