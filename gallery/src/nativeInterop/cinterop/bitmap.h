#pragma once
#ifdef __cplusplus
extern "C" {
#endif

// A private bitmap owned by the gallery. No window or display capture.
void *gallery_bitmap(int width, int height, double scale);
void *gallery_context(void *bitmap);
int gallery_finish(void *bitmap, const char *path);

#ifdef __cplusplus
}
#endif
