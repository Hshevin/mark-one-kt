#include "model.h"
#define GL_GLEXT_PROTOTYPES
#define EGL_NO_X11
#include <EGL/egl.h>
#include <GL/glcorearb.h>
#include <stdlib.h>
#include <stdio.h>
#include <pthread.h>
#include <time.h>

static const char vs[] =
#include "glsl.h"
#include "vertex.h"
#include "glslEnd.h"
    ;
static const char fs[] =
#include "glslFragment.h"
#include "surface.h"
    "}\nvoid "
    "main(){pixel=shade(worldPos,worldNormal,worldTangent,tint,coord,gl_"
    "FrontFacing);}";

typedef struct {
  GLuint vao, maps[5];
  int count;
} Part;
typedef struct {
  EGLDisplay display;
  EGLSurface surface;
  EGLContext context;
  EGLDisplay oldDisplay;
  EGLSurface oldRead, oldDraw;
  EGLContext oldContext;
  EGLenum oldApi;
  int active;
  GLuint program, white, fbo, output, attachments[3];
  GLuint elapsed;
  GLint uniforms;
  int w, h, samples;
  Part parts[];
} Renderer;

// EGL displays are shared. Keep one initialization while any renderer is alive.
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static EGLDisplay display;
static int users, nativeDisplay;
static EGLDisplay acquire(void) {
  pthread_mutex_lock(&lock);
  if (!users) {
    // EGL_PLATFORM_SURFACELESS_MESA, with native display fallback.
    nativeDisplay = 0;
    display = eglGetPlatformDisplay(0x31DD, EGL_DEFAULT_DISPLAY, NULL);
    if (!display || !eglInitialize(display, NULL, NULL)) {
      nativeDisplay = 1;
      display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
      if (!display || !eglInitialize(display, NULL, NULL))
        display = EGL_NO_DISPLAY;
    }
  }
  EGLDisplay d = display;
  if (d)
    users++;
  pthread_mutex_unlock(&lock);
  return d;
}
static void leave(Renderer *r) {
  if (!r->active)
    return;
  eglMakeCurrent(r->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
  eglBindAPI(r->oldApi);
  if (r->oldContext)
    eglMakeCurrent(r->oldDisplay, r->oldDraw, r->oldRead, r->oldContext);
  r->active = 0;
}
static int enter(Renderer *r) {
  r->oldApi = eglQueryAPI();
  r->oldDisplay = eglGetCurrentDisplay();
  r->oldContext = eglGetCurrentContext();
  r->oldRead = eglGetCurrentSurface(EGL_READ);
  r->oldDraw = eglGetCurrentSurface(EGL_DRAW);
  if (!eglBindAPI(EGL_OPENGL_API) ||
      !eglMakeCurrent(r->display, r->surface, r->surface, r->context)) {
    eglBindAPI(r->oldApi);
    return 0;
  }
  r->active = 1;
  return 1;
}
void mk3_close(void *handle) {
  Renderer *r = handle;
  leave(r);
  // This context owns all GL objects, without sharing with any host context.
  if (r->context)
    eglDestroyContext(r->display, r->context);
  if (r->surface)
    eglDestroySurface(r->display, r->surface);
  if (r->display) {
    pthread_mutex_lock(&lock);
    if (!--users) {
      // The default display can also belong to GTK or another host.
      if (!nativeDisplay)
        eglTerminate(display);
      display = EGL_NO_DISPLAY;
    }
    pthread_mutex_unlock(&lock);
  }
  free(r);
}
static const char *status(void) {
  switch (glGetError()) {
  case GL_NO_ERROR:
    return NULL;
  case GL_OUT_OF_MEMORY:
    return "OpenGL out of memory";
  case 0x0507:
    return "OpenGL context lost";
  default:
    return "OpenGL command failed";
  }
}
static int attach(GLuint program, GLenum type, const char *source) {
  GLuint shader = glCreateShader(type);
  if (!shader)
    return 0;
  glShaderSource(shader, 1, &source, NULL);
  glCompileShader(shader);
  GLint ok = 0;
  glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
  if (ok)
    glAttachShader(program, shader);
  else {
    char log[1024] = {0};
    glGetShaderInfoLog(shader, sizeof(log), NULL, log);
    fprintf(stderr, "%s\n", log);
  }
  glDeleteShader(shader);
  return ok;
}
static void attachment(GLuint name, int w, int h, int samples, GLenum format,
                       GLenum slot) {
  glBindRenderbuffer(GL_RENDERBUFFER, name);
  glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples == 1 ? 0 : samples,
                                   format, w, h);
  glFramebufferRenderbuffer(GL_FRAMEBUFFER, slot, GL_RENDERBUFFER, name);
}
// GL_MAX_SAMPLES alone does not promise this color/depth combination.
static int supportsFour(Renderer *r) {
  GLint max = 0, color = 0, depth = 0;
  glGetIntegerv(GL_MAX_SAMPLES, &max);
  if (max < 4)
    return 0;
  glBindFramebuffer(GL_FRAMEBUFFER, r->fbo);
  attachment(r->attachments[0], 1, 1, 4, GL_RGBA8, GL_COLOR_ATTACHMENT0);
  glGetRenderbufferParameteriv(GL_RENDERBUFFER, GL_RENDERBUFFER_SAMPLES,
                               &color);
  attachment(r->attachments[1], 1, 1, 4, GL_DEPTH_COMPONENT24,
             GL_DEPTH_ATTACHMENT);
  glGetRenderbufferParameteriv(GL_RENDERBUFFER, GL_RENDERBUFFER_SAMPLES,
                               &depth);
  return color == 4 && depth == 4 &&
         glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
}
static const char *setup(Renderer *r) {
  r->display = acquire();
  if (!r->display)
    return "EGL display unavailable";
  EGLint attrs[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE,
                    EGL_OPENGL_BIT, EGL_NONE};
  EGLConfig config;
  EGLint n = 0;
  if (!eglChooseConfig(r->display, attrs, &config, 1, &n) || !n)
    return "EGL pbuffer unavailable";
  EGLint size[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
  r->surface = eglCreatePbufferSurface(r->display, config, size);
  EGLint version[] = {EGL_CONTEXT_MAJOR_VERSION,
                      3,
                      EGL_CONTEXT_MINOR_VERSION,
                      3,
                      EGL_CONTEXT_OPENGL_PROFILE_MASK,
                      EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT,
                      EGL_NONE};
  EGLenum api = eglQueryAPI();
  if (!r->surface || !eglBindAPI(EGL_OPENGL_API))
    return "EGL desktop OpenGL unavailable";
  r->context = eglCreateContext(r->display, config, EGL_NO_CONTEXT, version);
  eglBindAPI(api);
  if (!r->context || !enter(r))
    return "EGL OpenGL 3.3 context unavailable";
  r->program = glCreateProgram();
  if (!r->program || !attach(r->program, GL_VERTEX_SHADER, vs) ||
      !attach(r->program, GL_FRAGMENT_SHADER, fs))
    return "GLSL compilation failed";
  glLinkProgram(r->program);
  GLint ok = 0;
  glGetProgramiv(r->program, GL_LINK_STATUS, &ok);
  if (!ok)
    return "GLSL link failed";
  glUseProgram(r->program);
  r->uniforms = glGetUniformLocation(r->program, "q[0]");
  GLint units[] = {0, 1, 2, 3, 4};
  glUniform1iv(glGetUniformLocation(r->program, "maps[0]"), 5, units);
  glGenTextures(1, &r->white);
  glBindTexture(GL_TEXTURE_2D, r->white);
  unsigned white = ~0u;
  glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE,
               &white);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
  glEnable(GL_DEPTH_TEST);
  glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
  glDisable(GL_DITHER);
  glGenFramebuffers(1, &r->fbo);
  glGenFramebuffers(1, &r->output);
  glGenRenderbuffers(3, r->attachments);
  const char *failure = status();
  if (failure)
    return failure;
  r->samples = supportsFour(r) ? 4 : 1;
  GLenum error = glGetError();
  if (error == GL_INVALID_OPERATION || error == GL_INVALID_VALUE)
    r->samples = 1;
  else if (error == GL_OUT_OF_MEMORY)
    return "OpenGL out of memory";
  else if (error != GL_NO_ERROR)
    return "OpenGL sampling probe failed";
  return status();
}
const char *mk3_open(void **out, int count, int *samples, int vendor,
                     char *name) {
  Renderer *r = calloc(1, sizeof(Renderer) + count * sizeof(Part));
  if (!r)
    return "EGL allocation failed";
  const char *error = setup(r);
  if (error) {
    mk3_close(r);
    return error;
  }
  (void)vendor;
  if (name) {
    snprintf(name, 512, "%s", (const char *)glGetString(GL_RENDERER));
    glGenQueries(1, &r->elapsed);
  }
  leave(r);
  for (int i = 0; i < count; i++)
    for (int j = 0; j < 5; j++)
      r->parts[i].maps[j] = r->white;
  *out = r;
  *samples = r->samples;
  return NULL;
}
void mk3_share_mesh(void *handle, int part, int source) {
  Part *parts = ((Renderer *)handle)->parts;
  parts[part].vao = parts[source].vao;
  parts[part].count = parts[source].count;
}
void mk3_share_map(void *handle, int part, int slot, int source, int index) {
  Part *parts = ((Renderer *)handle)->parts;
  parts[part].maps[slot] = parts[source].maps[index];
}
const char *mk3_mesh(void *handle, int part, const float *v, int n,
                     const int *idx, int length) {
  Renderer *r = handle;
  if (!enter(r))
    return "EGL context lost";
  Part *m = &r->parts[part];
  m->count = length;
  glGenVertexArrays(1, &m->vao);
  glBindVertexArray(m->vao);
  GLuint buffers[2];
  glGenBuffers(2, buffers);
  glBindBuffer(GL_ARRAY_BUFFER, buffers[0]);
  glBufferData(GL_ARRAY_BUFFER, n * 64, v, GL_STATIC_DRAW);
  glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, buffers[1]);
  glBufferData(GL_ELEMENT_ARRAY_BUFFER, length * 4, idx, GL_STATIC_DRAW);
  int sizes[] = {3, 3, 4, 2, 4};
  size_t offset = 0;
  for (int i = 0; i < 5; i++) {
    glEnableVertexAttribArray(i);
    glVertexAttribPointer(i, sizes[i], GL_FLOAT, GL_FALSE, 64, (void *)offset);
    offset += sizes[i] * 4;
  }
  const char *error = status();
  leave(r);
  return error;
}
const char *mk3_map(void *handle, int part, int slot, int w, int h,
                    const void *pixels, int u, int v, int linear) {
  Renderer *r = handle;
  if (!enter(r))
    return "EGL context lost";
  GLuint *tex = &r->parts[part].maps[slot];
  glGenTextures(1, tex);
  glBindTexture(GL_TEXTURE_2D, *tex);
  glTexImage2D(GL_TEXTURE_2D, 0,
               slot == 0 || slot == 3 ? GL_SRGB8_ALPHA8 : GL_RGBA8, w, h, 0,
               GL_RGBA, GL_UNSIGNED_BYTE, pixels);
  glGenerateMipmap(GL_TEXTURE_2D);
  GLint modes[] = {GL_REPEAT, GL_CLAMP_TO_EDGE, GL_MIRRORED_REPEAT};
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, modes[u]);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, modes[v]);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER,
                  linear ? GL_LINEAR_MIPMAP_LINEAR : GL_NEAREST_MIPMAP_NEAREST);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER,
                  linear ? GL_LINEAR : GL_NEAREST);
  const char *error = status();
  leave(r);
  return error;
}
const char *mk3_begin(void *handle, int w, int h, const float *clear) {
  Renderer *r = handle;
  if (!enter(r))
    return "EGL context lost";
  glBindFramebuffer(GL_FRAMEBUFFER, r->fbo);
  if (r->w != w || r->h != h) {
    attachment(r->attachments[0], w, h, r->samples, GL_RGBA8,
               GL_COLOR_ATTACHMENT0);
    attachment(r->attachments[1], w, h, r->samples, GL_DEPTH_COMPONENT24,
               GL_DEPTH_ATTACHMENT);
    const char *e = status();
    if (e)
      return e;
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
      return "OpenGL target incomplete";
    if (r->samples > 1) {
      glBindFramebuffer(GL_FRAMEBUFFER, r->output);
      attachment(r->attachments[2], w, h, 1, GL_RGBA8, GL_COLOR_ATTACHMENT0);
      if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
        return "OpenGL resolve target incomplete";
      glBindFramebuffer(GL_FRAMEBUFFER, r->fbo);
    }
    r->w = w;
    r->h = h;
    glViewport(0, 0, w, h);
  }
  if (r->elapsed)
    glBeginQuery(GL_TIME_ELAPSED, r->elapsed);
  glDepthMask(GL_TRUE);
  glClearColor(clear[0], clear[1], clear[2], clear[3]);
  glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
  return status();
}
const char *mk3_draw(void *handle, int part, const float *q, int cull,
                     int blend, int wire) {
  Renderer *r = handle;
  Part *m = &r->parts[part];
  glFrontFace(q[35] > 0 ? GL_CW : GL_CCW);
  if (cull)
    glEnable(GL_CULL_FACE);
  else
    glDisable(GL_CULL_FACE);
  if (blend)
    glEnable(GL_BLEND);
  else
    glDisable(GL_BLEND);
  glDepthMask(!blend);
  glPolygonMode(GL_FRONT_AND_BACK, wire ? GL_LINE : GL_FILL);
  glUniform4fv(r->uniforms, 13, q);
  glBindVertexArray(m->vao);
  for (int i = 0; i < 5; i++) {
    glActiveTexture(GL_TEXTURE0 + i);
    glBindTexture(GL_TEXTURE_2D, m->maps[i]);
  }
  glDrawElements(GL_TRIANGLES, m->count, GL_UNSIGNED_INT, NULL);
  return status();
}
const char *mk3_read(void *handle, void *pixels, int stride, double *timing) {
  Renderer *r = handle;
  if (r->samples > 1) {
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, r->output);
    glBlitFramebuffer(0, 0, r->w, r->h, 0, 0, r->w, r->h, GL_COLOR_BUFFER_BIT,
                      GL_NEAREST);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, r->output);
  }
  struct timespec start, end;
  if (r->elapsed) {
    GLuint64 ns = 0;
    glEndQuery(GL_TIME_ELAPSED);
    glGetQueryObjectui64v(r->elapsed, GL_QUERY_RESULT, &ns);
    timing[0] = ns * 1e-6;
    clock_gettime(CLOCK_MONOTONIC, &start);
  }
  glPixelStorei(GL_PACK_ROW_LENGTH, stride / 4);
  glReadPixels(0, 0, r->w, r->h, GL_BGRA, GL_UNSIGNED_BYTE, pixels);
  if (r->elapsed) {
    clock_gettime(CLOCK_MONOTONIC, &end);
    timing[1] = (end.tv_sec - start.tv_sec) * 1000. +
                (end.tv_nsec - start.tv_nsec) * 1e-6;
  }
  const char *error = status();
  leave(r);
  return error;
}
