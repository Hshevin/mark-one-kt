#pragma once
#ifdef __cplusplus
extern "C" {
#endif
// name is a 512-byte adapter output for profiling only. Null disables
// profiling. Null means success. No input pointers survive a call.
const char *mk3_open(void **out, int count, int *samples, int vendor,
                     char *name);
void mk3_close(void *handle);
void mk3_share_mesh(void *handle, int part, int source);
void mk3_share_map(void *handle, int part, int slot, int source, int index);
const char *mk3_mesh(void *handle, int part, const float *vertices, int n,
                     const int *indices, int length);
const char *mk3_map(void *handle, int part, int slot, int w, int h,
                    const void *pixels, int wrapU, int wrapV, int linear);
const char *mk3_begin(void *handle, int w, int h, const float *clear);
const char *mk3_draw(void *handle, int part, const float *uniforms, int cull,
                     int blend, int wire);
const char *mk3_read(void *handle, void *pixels, int stride, double *timing);
#ifdef __cplusplus
}
#endif
