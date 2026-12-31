#include "model.h"
#import <Metal/Metal.h>
#include <time.h>

static const char source[] =
#include "metal.h"
#include "vertex.h"
#include "metalFragment.h"
#include "surface.h"
    "}";

@interface MK3Part : NSObject {
@public
  id<MTLBuffer> vertices, indices;
  int count;
  id<MTLTexture> textures[5];
  id<MTLSamplerState> samplers[5];
}
@end
@implementation MK3Part
@end

@interface MK3Renderer : NSObject {
@public
  id<MTLDevice> device;
  id<MTLCommandQueue> queue;
  id<MTLRenderPipelineState> pipeline[2];
  id<MTLDepthStencilState> depthState[2];
  id<MTLTexture> color, depth, output, white;
  id<MTLSamplerState> sampler;
  NSMutableArray<MK3Part *> *parts;
  int samples;
  id<MTLCommandBuffer> commands;
  id<MTLRenderCommandEncoder> encoder;
  id<MTLBlitCommandEncoder> mipmaps;
}
@end
@implementation MK3Renderer
@end

static const char *setup(MK3Renderer *r) {
  id<MTLDevice> d = r->device = MTLCreateSystemDefaultDevice();
  if (!d || !(r->queue = [d newCommandQueue]))
    return "Metal device unavailable";
  r->samples = [d supportsTextureSampleCount:4] ? 4 : 1;
  NSError *err = nil;
  id<MTLLibrary> lib =
      [d newLibraryWithSource:[NSString stringWithUTF8String:source]
                      options:nil
                        error:&err];
  if (!lib) {
    NSLog(@"%@", err);
    return "Metal shader compilation failed";
  }
  MTLRenderPipelineDescriptor *p = [MTLRenderPipelineDescriptor new];
  p.vertexFunction = [lib newFunctionWithName:@"vs"];
  p.fragmentFunction = [lib newFunctionWithName:@"fs"];
  p.rasterSampleCount = r->samples;
  p.depthAttachmentPixelFormat = MTLPixelFormatDepth32Float;
  MTLRenderPipelineColorAttachmentDescriptor *a = p.colorAttachments[0];
  a.pixelFormat = MTLPixelFormatBGRA8Unorm;
  a.sourceRGBBlendFactor = a.sourceAlphaBlendFactor = MTLBlendFactorOne;
  a.destinationRGBBlendFactor = a.destinationAlphaBlendFactor =
      MTLBlendFactorOneMinusSourceAlpha;
  MTLDepthStencilDescriptor *z = [MTLDepthStencilDescriptor new];
  z.depthCompareFunction = MTLCompareFunctionLess;
  for (int i = 0; i < 2; i++) {
    a.blendingEnabled = i;
    z.depthWriteEnabled = !i;
    r->pipeline[i] = [d newRenderPipelineStateWithDescriptor:p error:&err];
    r->depthState[i] = [d newDepthStencilStateWithDescriptor:z];
    if (!r->pipeline[i] || !r->depthState[i]) {
      NSLog(@"%@", err);
      return "Metal pipeline allocation failed";
    }
  }
  r->white =
      [d newTextureWithDescriptor:
              [MTLTextureDescriptor
                  texture2DDescriptorWithPixelFormat:MTLPixelFormatRGBA8Unorm
                                               width:1
                                              height:1
                                           mipmapped:NO]];
  unsigned pixel = ~0u;
  [r->white replaceRegion:MTLRegionMake2D(0, 0, 1, 1)
              mipmapLevel:0
                withBytes:&pixel
              bytesPerRow:4];
  r->sampler = [d newSamplerStateWithDescriptor:[MTLSamplerDescriptor new]];
  return r->white && r->sampler ? NULL
                                : "Metal default texture allocation failed";
}
const char *mk3_open(void **out, int count, int *samples, int vendor,
                     char *name) {
  @autoreleasepool {
    MK3Renderer *r = [MK3Renderer new];
    const char *e = setup(r);
    if (e)
      return e;
    r->parts = [NSMutableArray arrayWithCapacity:count];
    for (int i = 0; i < count; i++) {
      MK3Part *m = [MK3Part new];
      for (int j = 0; j < 5; j++) {
        m->textures[j] = r->white;
        m->samplers[j] = r->sampler;
      }
      [r->parts addObject:m];
    }
    (void)vendor;
    if (name)
      snprintf(name, 512, "%s", r->device.name.UTF8String);
    *samples = r->samples;
    *out = (__bridge_retained void *)r;
    return NULL;
  }
}
void mk3_close(void *handle) {
  @autoreleasepool {
    MK3Renderer *r = (__bridge_transfer MK3Renderer *)handle;
    [r->mipmaps endEncoding];
    [r->encoder endEncoding];
  }
}
void mk3_share_mesh(void *handle, int part, int source) {
  MK3Renderer *r = (__bridge MK3Renderer *)handle;
  MK3Part *m = r->parts[part], *src = r->parts[source];
  m->vertices = src->vertices;
  m->indices = src->indices;
  m->count = src->count;
}
void mk3_share_map(void *handle, int part, int slot, int source, int index) {
  MK3Renderer *r = (__bridge MK3Renderer *)handle;
  MK3Part *m = r->parts[part], *src = r->parts[source];
  m->textures[slot] = src->textures[index];
  m->samplers[slot] = src->samplers[index];
}
const char *mk3_mesh(void *handle, int part, const float *v, int n,
                     const int *idx, int length) {
  @autoreleasepool {
    MK3Renderer *r = (__bridge MK3Renderer *)handle;
    MK3Part *m = r->parts[part];
    m->vertices = [r->device newBufferWithBytes:v
                                         length:n * 64
                                        options:MTLResourceStorageModeShared];
    m->indices = [r->device newBufferWithBytes:idx
                                        length:length * 4
                                       options:MTLResourceStorageModeShared];
    m->count = length;
    return m->vertices && m->indices ? NULL : "Metal mesh allocation failed";
  }
}
const char *mk3_map(void *handle, int part, int slot, int w, int h,
                    const void *pixels, int u, int v, int linear) {
  @autoreleasepool {
    MK3Renderer *r = (__bridge MK3Renderer *)handle;
    MK3Part *m = r->parts[part];
    MTLPixelFormat fmt = slot == 0 || slot == 3 ? MTLPixelFormatRGBA8Unorm_sRGB
                                                : MTLPixelFormatRGBA8Unorm;
    m->textures[slot] = [r->device
        newTextureWithDescriptor:[MTLTextureDescriptor
                                     texture2DDescriptorWithPixelFormat:fmt
                                                                  width:w
                                                                 height:h
                                                              mipmapped:YES]];
    [m->textures[slot] replaceRegion:MTLRegionMake2D(0, 0, w, h)
                         mipmapLevel:0
                           withBytes:pixels
                         bytesPerRow:4 * w];
    if (m->textures[slot].mipmapLevelCount > 1) {
      if (!r->mipmaps) {
        r->commands = [r->queue commandBuffer];
        r->mipmaps = [r->commands blitCommandEncoder];
        if (!r->mipmaps)
          return "Metal mipmap encoder unavailable";
      }
      [r->mipmaps generateMipmapsForTexture:m->textures[slot]];
    }
    MTLSamplerAddressMode modes[] = {MTLSamplerAddressModeRepeat,
                                     MTLSamplerAddressModeClampToEdge,
                                     MTLSamplerAddressModeMirrorRepeat};
    MTLSamplerDescriptor *s = [MTLSamplerDescriptor new];
    s.sAddressMode = modes[u];
    s.tAddressMode = modes[v];
    s.minFilter = s.magFilter =
        linear ? MTLSamplerMinMagFilterLinear : MTLSamplerMinMagFilterNearest;
    s.mipFilter =
        linear ? MTLSamplerMipFilterLinear : MTLSamplerMipFilterNearest;
    m->samplers[slot] = [r->device newSamplerStateWithDescriptor:s];
    return m->textures[slot] && m->samplers[slot]
               ? NULL
               : "Metal texture allocation failed";
  }
}
static id<MTLTexture> target(MK3Renderer *r, int w, int h, MTLPixelFormat fmt,
                             int samples, BOOL shared) {
  MTLTextureDescriptor *d =
      [MTLTextureDescriptor texture2DDescriptorWithPixelFormat:fmt
                                                         width:w
                                                        height:h
                                                     mipmapped:NO];
  d.usage = MTLTextureUsageRenderTarget;
  d.storageMode = shared ? MTLStorageModeShared : MTLStorageModePrivate;
  if (samples > 1) {
    d.textureType = MTLTextureType2DMultisample;
    d.sampleCount = samples;
  }
  return [r->device newTextureWithDescriptor:d];
}
const char *mk3_begin(void *handle, int w, int h, const float *clear) {
  @autoreleasepool {
    MK3Renderer *r = (__bridge MK3Renderer *)handle;
    if (r->mipmaps) {
      [r->mipmaps endEncoding];
      r->mipmaps = nil;
      [r->commands commit];
      [r->commands waitUntilCompleted];
      if (r->commands.status != MTLCommandBufferStatusCompleted)
        return r->commands.error.code == MTLCommandBufferErrorOutOfMemory
                   ? "Metal mipmap out of memory"
                   : "Metal mipmap generation failed";
      r->commands = nil;
    }
    if (r->output.width != w || r->output.height != h || !r->depth ||
        !r->color) {
      r->color = r->depth = r->output = nil;
      r->output = target(r, w, h, MTLPixelFormatBGRA8Unorm, 1, YES);
      r->color = r->samples == 1
                     ? r->output
                     : target(r, w, h, MTLPixelFormatBGRA8Unorm, 4, NO);
      r->depth = target(r, w, h, MTLPixelFormatDepth32Float, r->samples, NO);
      if (!r->color || !r->output || !r->depth)
        return "Metal render target allocation failed";
    }
    MTLRenderPassDescriptor *p = [MTLRenderPassDescriptor renderPassDescriptor];
    MTLRenderPassColorAttachmentDescriptor *a = p.colorAttachments[0];
    a.texture = r->color;
    a.loadAction = MTLLoadActionClear;
    a.clearColor = MTLClearColorMake(clear[0], clear[1], clear[2], clear[3]);
    a.storeAction = MTLStoreActionStore;
    if (r->samples > 1) {
      a.resolveTexture = r->output;
      a.storeAction = MTLStoreActionMultisampleResolve;
    }
    p.depthAttachment.texture = r->depth;
    p.depthAttachment.loadAction = MTLLoadActionClear;
    p.depthAttachment.clearDepth = 1;
    r->commands = [r->queue commandBuffer];
    r->encoder = [r->commands renderCommandEncoderWithDescriptor:p];
    return r->encoder ? NULL : "Metal command buffer unavailable";
  }
}
const char *mk3_draw(void *handle, int part, const float *q, int cull,
                     int blend, int wire) {
  @autoreleasepool {
    MK3Renderer *r = (__bridge MK3Renderer *)handle;
    MK3Part *m = r->parts[part];
    id<MTLRenderCommandEncoder> e = r->encoder;
    [e setRenderPipelineState:r->pipeline[blend]];
    [e setDepthStencilState:r->depthState[blend]];
    [e setFrontFacingWinding:q[35] < 0 ? MTLWindingClockwise
                                       : MTLWindingCounterClockwise];
    [e setCullMode:cull ? MTLCullModeBack : MTLCullModeNone];
    [e setTriangleFillMode:wire ? MTLTriangleFillModeLines
                                : MTLTriangleFillModeFill];
    [e setVertexBuffer:m->vertices offset:0 atIndex:0];
    [e setVertexBytes:q length:208 atIndex:1];
    [e setFragmentBytes:q length:208 atIndex:1];
    for (int i = 0; i < 5; i++) {
      [e setFragmentTexture:m->textures[i] atIndex:i];
      [e setFragmentSamplerState:m->samplers[i] atIndex:i];
    }
    [e drawIndexedPrimitives:MTLPrimitiveTypeTriangle
                  indexCount:m->count
                   indexType:MTLIndexTypeUInt32
                 indexBuffer:m->indices
           indexBufferOffset:0];
    return NULL;
  }
}
const char *mk3_read(void *handle, void *pixels, int stride, double *timing) {
  @autoreleasepool {
    MK3Renderer *r = (__bridge MK3Renderer *)handle;
    [r->encoder endEncoding];
    r->encoder = nil;
    id<MTLCommandBuffer> b = r->commands;
    r->commands = nil;
    [b commit];
    [b waitUntilCompleted];
    if (b.status != MTLCommandBufferStatusCompleted) {
      if (b.error.code == MTLCommandBufferErrorOutOfMemory)
        return "Metal GPU out of memory";
      return "Metal device or command failed; recreate renderer";
    }
    timing[0] = (b.GPUEndTime - b.GPUStartTime) * 1000;
    uint64_t start = clock_gettime_nsec_np(CLOCK_MONOTONIC);
    [r->output getBytes:pixels
            bytesPerRow:stride
             fromRegion:MTLRegionMake2D(0, 0, r->output.width, r->output.height)
            mipmapLevel:0];
    timing[1] = (clock_gettime_nsec_np(CLOCK_MONOTONIC) - start) * 1e-6;
    return NULL;
  }
}
