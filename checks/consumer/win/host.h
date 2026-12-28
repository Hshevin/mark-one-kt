#pragma once
#ifdef __cplusplus
extern "C" {
#endif
void *host_open(double scale, int matrix);
void *host_target(void *host);
int host_unchanged(void *host);
int host_finish(void *host, void *output, int bytes);
void host_close(void *host);
#ifdef __cplusplus
}
#endif
