#include "elf_loader.h"

#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef void *EGLDisplay;
typedef void *EGLConfig;
typedef void *EGLSurface;
typedef void *EGLContext;
typedef unsigned int EGLBoolean;
typedef unsigned int EGLenum;
typedef int32_t EGLint;

#define MAPK_EGL_FALSE 0U
#define MAPK_EGL_TRUE 1U
#define MAPK_EGL_DEFAULT_DISPLAY ((void *)0)
#define MAPK_EGL_NO_CONTEXT ((EGLContext)0)
#define MAPK_EGL_NO_DISPLAY ((EGLDisplay)0)
#define MAPK_EGL_NO_SURFACE ((EGLSurface)0)

#define MAPK_EGL_BUFFER_SIZE 0x3020
#define MAPK_EGL_ALPHA_SIZE 0x3021
#define MAPK_EGL_BLUE_SIZE 0x3022
#define MAPK_EGL_GREEN_SIZE 0x3023
#define MAPK_EGL_RED_SIZE 0x3024
#define MAPK_EGL_DEPTH_SIZE 0x3025
#define MAPK_EGL_STENCIL_SIZE 0x3026
#define MAPK_EGL_NATIVE_VISUAL_ID 0x302E
#define MAPK_EGL_SURFACE_TYPE 0x3033
#define MAPK_EGL_NONE 0x3038
#define MAPK_EGL_RENDERABLE_TYPE 0x3040
#define MAPK_EGL_HEIGHT 0x3056
#define MAPK_EGL_WIDTH 0x3057
#define MAPK_EGL_CONTEXT_CLIENT_VERSION 0x3098
#define MAPK_EGL_PBUFFER_BIT 0x0001
#define MAPK_EGL_WINDOW_BIT 0x0004
#define MAPK_EGL_OPENGL_ES2_BIT 0x0004
#define MAPK_EGL_OPENGL_ES3_BIT 0x0040
#define MAPK_EGL_OPENGL_ES_API 0x30A0
#define MAPK_EGL_PLATFORM_SURFACELESS_MESA 0x31DD
#define MAPK_EGL_RECORDABLE_ANDROID 0x3142
#define MAPK_EGL_FRAMEBUFFER_TARGET_ANDROID 0x3147

#define MAPK_GL_PACK_ALIGNMENT 0x0D05
#define MAPK_GL_RGBA 0x1908
#define MAPK_GL_UNSIGNED_BYTE 0x1401

typedef struct {
    jobject surface_ref;
    int width;
    int height;
    int format;
    int ref_count;
} MapkNativeWindow;

#define MAX_EGL_SURFACES 32
typedef struct {
    int in_use;
    EGLSurface surface;
    EGLDisplay dpy;
    EGLConfig config;
    MapkNativeWindow *win;
    int width;
    int height;
    uint8_t *rgba_buf;
    int32_t *argb_buf;
    size_t buf_pixels;
    jintArray java_bufs[2];
    int java_buf_idx;
    int java_buf_len;
} MapkEglSurface;

static pthread_mutex_t g_gl_lock = PTHREAD_MUTEX_INITIALIZER;
static void *g_egl_lib = NULL;
static void *g_gles_lib = NULL;
static int g_gl_init_attempted = 0;

static jclass g_reg_cls = NULL;
static jmethodID g_mid_get_width = NULL;
static jmethodID g_mid_get_height = NULL;
static jmethodID g_mid_deliver_frame = NULL;

static MapkEglSurface g_egl_surfaces[MAX_EGL_SURFACES];

static EGLDisplay (*mesa_eglGetDisplay)(void *display_id) = NULL;
static EGLDisplay (*mesa_eglGetPlatformDisplay)(EGLenum platform, void *native_display, const intptr_t *attrib_list) = NULL;
static EGLBoolean (*mesa_eglInitialize)(EGLDisplay dpy, EGLint *major, EGLint *minor) = NULL;
static EGLBoolean (*mesa_eglTerminate)(EGLDisplay dpy) = NULL;
static EGLint (*mesa_eglGetError)(void) = NULL;
static EGLBoolean (*mesa_eglBindAPI)(EGLenum api) = NULL;
static EGLBoolean (*mesa_eglGetConfigs)(EGLDisplay dpy, EGLConfig *configs, EGLint config_size, EGLint *num_config) = NULL;
static EGLBoolean (*mesa_eglChooseConfig)(EGLDisplay dpy, const EGLint *attrib_list, EGLConfig *configs, EGLint config_size, EGLint *num_config) = NULL;
static EGLBoolean (*mesa_eglGetConfigAttrib)(EGLDisplay dpy, EGLConfig config, EGLint attribute, EGLint *value) = NULL;
static EGLSurface (*mesa_eglCreatePbufferSurface)(EGLDisplay dpy, EGLConfig config, const EGLint *attrib_list) = NULL;
static EGLBoolean (*mesa_eglDestroySurface)(EGLDisplay dpy, EGLSurface surface) = NULL;
static EGLBoolean (*mesa_eglQuerySurface)(EGLDisplay dpy, EGLSurface surface, EGLint attribute, EGLint *value) = NULL;
static EGLContext (*mesa_eglCreateContext)(EGLDisplay dpy, EGLConfig config, EGLContext share_context, const EGLint *attrib_list) = NULL;
static EGLBoolean (*mesa_eglDestroyContext)(EGLDisplay dpy, EGLContext ctx) = NULL;
static EGLBoolean (*mesa_eglMakeCurrent)(EGLDisplay dpy, EGLSurface draw, EGLSurface read, EGLContext ctx) = NULL;
static EGLDisplay (*mesa_eglGetCurrentDisplay)(void) = NULL;
static EGLSurface (*mesa_eglGetCurrentSurface)(EGLint readdraw) = NULL;
static EGLContext (*mesa_eglGetCurrentContext)(void) = NULL;
static EGLBoolean (*mesa_eglSwapBuffers)(EGLDisplay dpy, EGLSurface surface) = NULL;
static EGLBoolean (*mesa_eglSwapInterval)(EGLDisplay dpy, EGLint interval) = NULL;
static const char *(*mesa_eglQueryString)(EGLDisplay dpy, EGLint name) = NULL;
static void *(*mesa_eglGetProcAddress)(const char *procname) = NULL;

static void (*mesa_glFinish)(void) = NULL;
static void (*mesa_glGetIntegerv)(uint32_t pname, int32_t *data) = NULL;
static void (*mesa_glPixelStorei)(uint32_t pname, int32_t param) = NULL;
static void (*mesa_glReadPixels)(int32_t x, int32_t y, int32_t width, int32_t height, uint32_t format, uint32_t type, void *pixels) = NULL;

static void *dlopen_first(const char *const *paths) {
    for(int i = 0; paths[i] != NULL; i++) {
        void *h = dlopen(paths[i], RTLD_LAZY | RTLD_LOCAL);
        if(h != NULL) {
            return h;
        }
    }
    return NULL;
}

static int ensure_mesa_loaded(void) {
    pthread_mutex_lock(&g_gl_lock);
    if(!g_gl_init_attempted) {
        g_gl_init_attempted = 1;
        static const char *const egl_paths[] = {
            "/opt/homebrew/lib/libEGL.dylib",
            "/usr/local/lib/libEGL.dylib",
            "libEGL.dylib",
            NULL
        };
        static const char *const gles_paths[] = {
            "/opt/homebrew/lib/libGLESv2.dylib",
            "/usr/local/lib/libGLESv2.dylib",
            "libGLESv2.dylib",
            NULL
        };
        g_egl_lib = dlopen_first(egl_paths);
        g_gles_lib = dlopen_first(gles_paths);
        if(g_egl_lib != NULL) {
            mesa_eglGetDisplay = dlsym(g_egl_lib, "eglGetDisplay");
            mesa_eglGetPlatformDisplay = dlsym(g_egl_lib, "eglGetPlatformDisplay");
            mesa_eglInitialize = dlsym(g_egl_lib, "eglInitialize");
            mesa_eglTerminate = dlsym(g_egl_lib, "eglTerminate");
            mesa_eglGetError = dlsym(g_egl_lib, "eglGetError");
            mesa_eglBindAPI = dlsym(g_egl_lib, "eglBindAPI");
            mesa_eglGetConfigs = dlsym(g_egl_lib, "eglGetConfigs");
            mesa_eglChooseConfig = dlsym(g_egl_lib, "eglChooseConfig");
            mesa_eglGetConfigAttrib = dlsym(g_egl_lib, "eglGetConfigAttrib");
            mesa_eglCreatePbufferSurface = dlsym(g_egl_lib, "eglCreatePbufferSurface");
            mesa_eglDestroySurface = dlsym(g_egl_lib, "eglDestroySurface");
            mesa_eglQuerySurface = dlsym(g_egl_lib, "eglQuerySurface");
            mesa_eglCreateContext = dlsym(g_egl_lib, "eglCreateContext");
            mesa_eglDestroyContext = dlsym(g_egl_lib, "eglDestroyContext");
            mesa_eglMakeCurrent = dlsym(g_egl_lib, "eglMakeCurrent");
            mesa_eglGetCurrentDisplay = dlsym(g_egl_lib, "eglGetCurrentDisplay");
            mesa_eglGetCurrentSurface = dlsym(g_egl_lib, "eglGetCurrentSurface");
            mesa_eglGetCurrentContext = dlsym(g_egl_lib, "eglGetCurrentContext");
            mesa_eglSwapBuffers = dlsym(g_egl_lib, "eglSwapBuffers");
            mesa_eglSwapInterval = dlsym(g_egl_lib, "eglSwapInterval");
            mesa_eglQueryString = dlsym(g_egl_lib, "eglQueryString");
            mesa_eglGetProcAddress = dlsym(g_egl_lib, "eglGetProcAddress");
        }
        if(g_gles_lib != NULL) {
            mesa_glFinish = dlsym(g_gles_lib, "glFinish");
            mesa_glGetIntegerv = dlsym(g_gles_lib, "glGetIntegerv");
            mesa_glPixelStorei = dlsym(g_gles_lib, "glPixelStorei");
            mesa_glReadPixels = dlsym(g_gles_lib, "glReadPixels");
        }
        if(g_egl_lib == NULL || g_gles_lib == NULL) {
            fprintf(stderr, "[mapk-gl] Warning: Mesa EGL/GLESv2 libraries not found (egl=%p gles=%p)\n",
                g_egl_lib, g_gles_lib);
        }
    }
    int ok = (g_egl_lib != NULL && g_gles_lib != NULL);
    pthread_mutex_unlock(&g_gl_lock);
    return ok;
}

static JNIEnv *get_real_jni_env(void) {
    JavaVM *jvm = (JavaVM *)mapk_get_real_jvm_ptr();
    if(jvm == NULL) {
        return NULL;
    }
    JNIEnv *env = NULL;
    jint st = (*jvm)->GetEnv(jvm, (void **)&env, JNI_VERSION_1_8);
    if(st == JNI_EDETACHED) {
        if((*jvm)->AttachCurrentThreadAsDaemon(jvm, (void **)&env, NULL) != 0) {
            return NULL;
        }
    }
    return env;
}

static int ensure_jni_registry(JNIEnv *real_env) {
    if(real_env == NULL) {
        return 0;
    }
    pthread_mutex_lock(&g_gl_lock);
    if(g_reg_cls == NULL) {
        jclass local = (*real_env)->FindClass(real_env, "mapk/layoutlib/VideoSurfaceRegistry");
        if(local == NULL) {
            (*real_env)->ExceptionClear(real_env);
        } else {
            g_reg_cls = (jclass)(*real_env)->NewGlobalRef(real_env, local);
            (*real_env)->DeleteLocalRef(real_env, local);
            g_mid_get_width = (*real_env)->GetStaticMethodID(real_env, g_reg_cls, "getSurfaceWidth", "(Landroid/view/Surface;)I");
            g_mid_get_height = (*real_env)->GetStaticMethodID(real_env, g_reg_cls, "getSurfaceHeight", "(Landroid/view/Surface;)I");
            g_mid_deliver_frame = (*real_env)->GetStaticMethodID(real_env, g_reg_cls, "deliverFrame", "(Landroid/view/Surface;[III)V");
        }
    }
    int ok = (g_reg_cls != NULL && g_mid_deliver_frame != NULL);
    pthread_mutex_unlock(&g_gl_lock);
    return ok;
}

static void query_surface_dims(JNIEnv *real_env, jobject surface_ref, int *out_w, int *out_h) {
    if(real_env == NULL || surface_ref == NULL || !ensure_jni_registry(real_env)) {
        return;
    }
    if(g_mid_get_width != NULL) {
        int w = (int)(*real_env)->CallStaticIntMethod(real_env, g_reg_cls, g_mid_get_width, surface_ref);
        if(w > 0) {
            *out_w = w;
        }
    }
    if(g_mid_get_height != NULL) {
        int h = (int)(*real_env)->CallStaticIntMethod(real_env, g_reg_cls, g_mid_get_height, surface_ref);
        if(h > 0) {
            *out_h = h;
        }
    }
}

static MapkNativeWindow *shim_ANativeWindow_fromSurface(void *env_in, jobject surface) {
    if(surface == NULL) {
        return NULL;
    }
    JNIEnv *real_env = (JNIEnv *)mapk_unwrap_jni_env_ptr(env_in);
    if(real_env == NULL) {
        real_env = get_real_jni_env();
    }
    if(real_env == NULL) {
        return NULL;
    }
    ensure_jni_registry(real_env);
    MapkNativeWindow *win = (MapkNativeWindow *)calloc(1, sizeof(MapkNativeWindow));
    if(win == NULL) {
        return NULL;
    }
    win->surface_ref = (*real_env)->NewGlobalRef(real_env, surface);
    win->width = 400;
    win->height = 800;
    win->format = 1;
    win->ref_count = 1;
    query_surface_dims(real_env, win->surface_ref, &win->width, &win->height);
    return win;
}

static void shim_ANativeWindow_acquire(MapkNativeWindow *win) {
    if(win == NULL) {
        return;
    }
    pthread_mutex_lock(&g_gl_lock);
    win->ref_count++;
    pthread_mutex_unlock(&g_gl_lock);
}

static void shim_ANativeWindow_release(MapkNativeWindow *win) {
    if(win == NULL) {
        return;
    }
    pthread_mutex_lock(&g_gl_lock);
    int left = --win->ref_count;
    pthread_mutex_unlock(&g_gl_lock);
    if(left <= 0) {
        if(win->surface_ref != NULL) {
            JNIEnv *real_env = get_real_jni_env();
            if(real_env != NULL) {
                (*real_env)->DeleteGlobalRef(real_env, win->surface_ref);
            }
            win->surface_ref = NULL;
        }
        free(win);
    }
}

static int32_t shim_ANativeWindow_setBuffersGeometry(MapkNativeWindow *win, int32_t width, int32_t height, int32_t format) {
    if(win == NULL) {
        return -22;
    }
    if(width > 0) {
        win->width = width;
    }
    if(height > 0) {
        win->height = height;
    }
    if(format > 0) {
        win->format = format;
    }
    return 0;
}

static int32_t shim_ANativeWindow_getWidth(MapkNativeWindow *win) {
    if(win == NULL) {
        return 0;
    }
    JNIEnv *real_env = get_real_jni_env();
    query_surface_dims(real_env, win->surface_ref, &win->width, &win->height);
    return win->width;
}

static int32_t shim_ANativeWindow_getHeight(MapkNativeWindow *win) {
    if(win == NULL) {
        return 0;
    }
    JNIEnv *real_env = get_real_jni_env();
    query_surface_dims(real_env, win->surface_ref, &win->width, &win->height);
    return win->height;
}

static int32_t shim_ANativeWindow_getFormat(MapkNativeWindow *win) {
    return win != NULL ? win->format : 1;
}

static EGLDisplay shim_eglGetDisplay(void *display_id) {
    (void)display_id;
    if(!ensure_mesa_loaded()) {
        return MAPK_EGL_NO_DISPLAY;
    }
    if(mesa_eglGetPlatformDisplay != NULL) {
        EGLDisplay dpy = mesa_eglGetPlatformDisplay(MAPK_EGL_PLATFORM_SURFACELESS_MESA, NULL, NULL);
        if(dpy != MAPK_EGL_NO_DISPLAY) {
            return dpy;
        }
    }
    return mesa_eglGetDisplay != NULL ? mesa_eglGetDisplay(MAPK_EGL_DEFAULT_DISPLAY) : MAPK_EGL_NO_DISPLAY;
}

static EGLBoolean shim_eglInitialize(EGLDisplay dpy, EGLint *major, EGLint *minor) {
    if(!ensure_mesa_loaded() || mesa_eglInitialize == NULL) {
        return MAPK_EGL_FALSE;
    }
    EGLBoolean ok = mesa_eglInitialize(dpy, major, minor);
    if(ok && mesa_eglBindAPI != NULL) {
        mesa_eglBindAPI(MAPK_EGL_OPENGL_ES_API);
    }
    return ok;
}

static EGLBoolean shim_eglTerminate(EGLDisplay dpy) {
    return (ensure_mesa_loaded() && mesa_eglTerminate != NULL) ? mesa_eglTerminate(dpy) : MAPK_EGL_TRUE;
}

static EGLint shim_eglGetError(void) {
    return (ensure_mesa_loaded() && mesa_eglGetError != NULL) ? mesa_eglGetError() : 0x3000;
}

static EGLBoolean shim_eglBindAPI(EGLenum api) {
    return (ensure_mesa_loaded() && mesa_eglBindAPI != NULL) ? mesa_eglBindAPI(api) : MAPK_EGL_FALSE;
}

static EGLBoolean shim_eglGetConfigs(EGLDisplay dpy, EGLConfig *configs, EGLint config_size, EGLint *num_config) {
    return (ensure_mesa_loaded() && mesa_eglGetConfigs != NULL)
        ? mesa_eglGetConfigs(dpy, configs, config_size, num_config) : MAPK_EGL_FALSE;
}

static EGLBoolean shim_eglChooseConfig(EGLDisplay dpy, const EGLint *attrib_list, EGLConfig *configs,
        EGLint config_size, EGLint *num_config) {
    if(!ensure_mesa_loaded() || mesa_eglChooseConfig == NULL) {
        if(num_config != NULL) {
            *num_config = 0;
        }
        return MAPK_EGL_FALSE;
    }
    EGLint filtered[64];
    int n = 0;
    int saw_surface_type = 0;
    if(attrib_list != NULL) {
        for(int i = 0; attrib_list[i] != MAPK_EGL_NONE && n < 60; i += 2) {
            EGLint k = attrib_list[i];
            EGLint v = attrib_list[i + 1];
            //drop Android-specific EGL attributes unknown to Mesa surfaceless
            if(k == MAPK_EGL_RECORDABLE_ANDROID || k == MAPK_EGL_FRAMEBUFFER_TARGET_ANDROID
                    || (k >= 0x3140 && k <= 0x314F)) {
                continue;
            }
            if(k == MAPK_EGL_SURFACE_TYPE) {
                saw_surface_type = 1;
                v = (v & ~MAPK_EGL_WINDOW_BIT) | MAPK_EGL_PBUFFER_BIT;
            }
            filtered[n++] = k;
            filtered[n++] = v;
        }
    }
    if(!saw_surface_type && n < 60) {
        filtered[n++] = MAPK_EGL_SURFACE_TYPE;
        filtered[n++] = MAPK_EGL_PBUFFER_BIT;
    }
    filtered[n] = MAPK_EGL_NONE;

    EGLBoolean ok = mesa_eglChooseConfig(dpy, filtered, configs, config_size, num_config);
    if((!ok || (num_config != NULL && *num_config == 0))) {
        static const EGLint fallback_attrs[] = {
            MAPK_EGL_RED_SIZE, 8,
            MAPK_EGL_GREEN_SIZE, 8,
            MAPK_EGL_BLUE_SIZE, 8,
            MAPK_EGL_ALPHA_SIZE, 8,
            MAPK_EGL_DEPTH_SIZE, 16,
            MAPK_EGL_STENCIL_SIZE, 8,
            MAPK_EGL_RENDERABLE_TYPE, MAPK_EGL_OPENGL_ES2_BIT,
            MAPK_EGL_SURFACE_TYPE, MAPK_EGL_PBUFFER_BIT,
            MAPK_EGL_NONE
        };
        ok = mesa_eglChooseConfig(dpy, fallback_attrs, configs, config_size, num_config);
    }
    return ok;
}

static EGLBoolean shim_eglGetConfigAttrib(EGLDisplay dpy, EGLConfig config, EGLint attribute, EGLint *value) {
    if(!ensure_mesa_loaded() || mesa_eglGetConfigAttrib == NULL) {
        return MAPK_EGL_FALSE;
    }
    EGLBoolean ok = mesa_eglGetConfigAttrib(dpy, config, attribute, value);
    if(ok && value != NULL) {
        if(attribute == MAPK_EGL_SURFACE_TYPE && (*value & MAPK_EGL_PBUFFER_BIT)) {
            *value |= MAPK_EGL_WINDOW_BIT;
        } else if(attribute == MAPK_EGL_NATIVE_VISUAL_ID && *value == 0) {
            *value = 1;
        }
    }
    return ok;
}

static EGLSurface shim_eglCreatePbufferSurface(EGLDisplay dpy, EGLConfig config, const EGLint *attrib_list) {
    if(!ensure_mesa_loaded() || mesa_eglCreatePbufferSurface == NULL) {
        return MAPK_EGL_NO_SURFACE;
    }
    return mesa_eglCreatePbufferSurface(dpy, config, attrib_list);
}

static EGLSurface shim_eglCreateWindowSurface(EGLDisplay dpy, EGLConfig config, void *native_window,
        const EGLint *attrib_list) {
    (void)attrib_list;
    if(!ensure_mesa_loaded() || mesa_eglCreatePbufferSurface == NULL) {
        return MAPK_EGL_NO_SURFACE;
    }
    MapkNativeWindow *win = (MapkNativeWindow *)native_window;
    int w = 400;
    int h = 800;
    if(win != NULL) {
        JNIEnv *real_env = get_real_jni_env();
        query_surface_dims(real_env, win->surface_ref, &win->width, &win->height);
        w = win->width > 0 ? win->width : 400;
        h = win->height > 0 ? win->height : 800;
    }
    EGLint pb_attrs[] = {
        MAPK_EGL_WIDTH, w,
        MAPK_EGL_HEIGHT, h,
        MAPK_EGL_NONE
    };
    EGLSurface surf = mesa_eglCreatePbufferSurface(dpy, config, pb_attrs);
    if(surf == MAPK_EGL_NO_SURFACE) {
        return MAPK_EGL_NO_SURFACE;
    }
    pthread_mutex_lock(&g_gl_lock);
    for(int i = 0; i < MAX_EGL_SURFACES; i++) {
        if(!g_egl_surfaces[i].in_use) {
            memset(&g_egl_surfaces[i], 0, sizeof(MapkEglSurface));
            g_egl_surfaces[i].in_use = 1;
            g_egl_surfaces[i].surface = surf;
            g_egl_surfaces[i].dpy = dpy;
            g_egl_surfaces[i].config = config;
            g_egl_surfaces[i].win = win;
            g_egl_surfaces[i].width = w;
            g_egl_surfaces[i].height = h;
            if(win != NULL) {
                win->ref_count++;
            }
            break;
        }
    }
    pthread_mutex_unlock(&g_gl_lock);
    return surf;
}

static EGLBoolean shim_eglDestroySurface(EGLDisplay dpy, EGLSurface surface) {
    if(!ensure_mesa_loaded()) {
        return MAPK_EGL_FALSE;
    }
    MapkNativeWindow *rel_win = NULL;
    jintArray rel_bufs[2] = {NULL, NULL};
    uint8_t *rel_rgba = NULL;
    int32_t *rel_argb = NULL;
    pthread_mutex_lock(&g_gl_lock);
    for(int i = 0; i < MAX_EGL_SURFACES; i++) {
        if(g_egl_surfaces[i].in_use && g_egl_surfaces[i].surface == surface) {
            rel_win = g_egl_surfaces[i].win;
            rel_bufs[0] = g_egl_surfaces[i].java_bufs[0];
            rel_bufs[1] = g_egl_surfaces[i].java_bufs[1];
            rel_rgba = g_egl_surfaces[i].rgba_buf;
            rel_argb = g_egl_surfaces[i].argb_buf;
            memset(&g_egl_surfaces[i], 0, sizeof(MapkEglSurface));
            break;
        }
    }
    pthread_mutex_unlock(&g_gl_lock);

    if(rel_rgba != NULL) {
        free(rel_rgba);
    }
    if(rel_argb != NULL) {
        free(rel_argb);
    }
    JNIEnv *real_env = get_real_jni_env();
    if(real_env != NULL) {
        for(int b = 0; b < 2; b++) {
            if(rel_bufs[b] != NULL) {
                (*real_env)->DeleteGlobalRef(real_env, rel_bufs[b]);
            }
        }
    }
    if(rel_win != NULL) {
        shim_ANativeWindow_release(rel_win);
    }
    return mesa_eglDestroySurface != NULL ? mesa_eglDestroySurface(dpy, surface) : MAPK_EGL_TRUE;
}

static EGLBoolean shim_eglQuerySurface(EGLDisplay dpy, EGLSurface surface, EGLint attribute, EGLint *value) {
    if(!ensure_mesa_loaded() || mesa_eglQuerySurface == NULL) {
        return MAPK_EGL_FALSE;
    }
    if(value != NULL && (attribute == MAPK_EGL_WIDTH || attribute == MAPK_EGL_HEIGHT)) {
        pthread_mutex_lock(&g_gl_lock);
        for(int i = 0; i < MAX_EGL_SURFACES; i++) {
            if(g_egl_surfaces[i].in_use && g_egl_surfaces[i].surface == surface) {
                *value = (attribute == MAPK_EGL_WIDTH) ? g_egl_surfaces[i].width : g_egl_surfaces[i].height;
                pthread_mutex_unlock(&g_gl_lock);
                return MAPK_EGL_TRUE;
            }
        }
        pthread_mutex_unlock(&g_gl_lock);
    }
    return mesa_eglQuerySurface(dpy, surface, attribute, value);
}

static EGLContext shim_eglCreateContext(EGLDisplay dpy, EGLConfig config, EGLContext share_context,
        const EGLint *attrib_list) {
    if(!ensure_mesa_loaded() || mesa_eglCreateContext == NULL) {
        return MAPK_EGL_NO_CONTEXT;
    }
    return mesa_eglCreateContext(dpy, config, share_context, attrib_list);
}

static EGLBoolean shim_eglDestroyContext(EGLDisplay dpy, EGLContext ctx) {
    return (ensure_mesa_loaded() && mesa_eglDestroyContext != NULL) ? mesa_eglDestroyContext(dpy, ctx) : MAPK_EGL_TRUE;
}

static EGLBoolean shim_eglMakeCurrent(EGLDisplay dpy, EGLSurface draw, EGLSurface read, EGLContext ctx) {
    if(!ensure_mesa_loaded() || mesa_eglMakeCurrent == NULL) {
        return MAPK_EGL_FALSE;
    }
    return mesa_eglMakeCurrent(dpy, draw, read, ctx);
}

static EGLDisplay shim_eglGetCurrentDisplay(void) {
    return (ensure_mesa_loaded() && mesa_eglGetCurrentDisplay != NULL) ? mesa_eglGetCurrentDisplay() : MAPK_EGL_NO_DISPLAY;
}

static EGLSurface shim_eglGetCurrentSurface(EGLint readdraw) {
    return (ensure_mesa_loaded() && mesa_eglGetCurrentSurface != NULL) ? mesa_eglGetCurrentSurface(readdraw) : MAPK_EGL_NO_SURFACE;
}

static EGLContext shim_eglGetCurrentContext(void) {
    return (ensure_mesa_loaded() && mesa_eglGetCurrentContext != NULL) ? mesa_eglGetCurrentContext() : MAPK_EGL_NO_CONTEXT;
}

static EGLBoolean shim_eglSwapInterval(EGLDisplay dpy, EGLint interval) {
    if(!ensure_mesa_loaded()) {
        return MAPK_EGL_FALSE;
    }
    return mesa_eglSwapInterval != NULL ? mesa_eglSwapInterval(dpy, interval) : MAPK_EGL_TRUE;
}

static const char *shim_eglQueryString(EGLDisplay dpy, EGLint name) {
    return (ensure_mesa_loaded() && mesa_eglQueryString != NULL) ? mesa_eglQueryString(dpy, name) : NULL;
}

static EGLBoolean shim_eglSwapBuffers(EGLDisplay dpy, EGLSurface surface) {
    if(!ensure_mesa_loaded()) {
        return MAPK_EGL_FALSE;
    }
    int slot = -1;
    int w = 0;
    int h = 0;
    MapkNativeWindow *win = NULL;
    pthread_mutex_lock(&g_gl_lock);
    for(int i = 0; i < MAX_EGL_SURFACES; i++) {
        if(g_egl_surfaces[i].in_use && g_egl_surfaces[i].surface == surface) {
            slot = i;
            w = g_egl_surfaces[i].width;
            h = g_egl_surfaces[i].height;
            win = g_egl_surfaces[i].win;
            break;
        }
    }
    pthread_mutex_unlock(&g_gl_lock);

    if(slot < 0) {
        return mesa_eglSwapBuffers != NULL ? mesa_eglSwapBuffers(dpy, surface) : MAPK_EGL_TRUE;
    }
    if(w < 1 || h < 1 || win == NULL || win->surface_ref == NULL
            || mesa_glReadPixels == NULL || mesa_glPixelStorei == NULL) {
        return MAPK_EGL_TRUE;
    }

    size_t npixels = (size_t)w * (size_t)h;
    MapkEglSurface *es = &g_egl_surfaces[slot];
    if(es->buf_pixels < npixels) {
        uint8_t *new_rgba = (uint8_t *)realloc(es->rgba_buf, npixels * 4);
        int32_t *new_argb = (int32_t *)realloc(es->argb_buf, npixels * sizeof(int32_t));
        if(new_rgba == NULL || new_argb == NULL) {
            return MAPK_EGL_TRUE;
        }
        es->rgba_buf = new_rgba;
        es->argb_buf = new_argb;
        es->buf_pixels = npixels;
    }

    int32_t prev_align = 4;
    if(mesa_glGetIntegerv != NULL) {
        mesa_glGetIntegerv(MAPK_GL_PACK_ALIGNMENT, &prev_align);
    }
    mesa_glPixelStorei(MAPK_GL_PACK_ALIGNMENT, 4);
    if(mesa_glFinish != NULL) {
        mesa_glFinish();
    }
    mesa_glReadPixels(0, 0, w, h, MAPK_GL_RGBA, MAPK_GL_UNSIGNED_BYTE, es->rgba_buf);
    mesa_glPixelStorei(MAPK_GL_PACK_ALIGNMENT, prev_align);

    //glReadPixels returns bottom-up RGBA; flip vertically to top-down ARGB for BufferedImage/Bitmap
    size_t row_bytes = (size_t)w * 4;
    for(int y = 0; y < h; y++) {
        const uint8_t *src = es->rgba_buf + (size_t)(h - 1 - y) * row_bytes;
        int32_t *dst = es->argb_buf + (size_t)y * (size_t)w;
        for(int x = 0; x < w; x++) {
            uint32_t r = src[x * 4 + 0];
            uint32_t g = src[x * 4 + 1];
            uint32_t b = src[x * 4 + 2];
            dst[x] = (int32_t)(0xFF000000U | (r << 16) | (g << 8) | b);
        }
    }

    JNIEnv *real_env = get_real_jni_env();
    if(real_env == NULL || !ensure_jni_registry(real_env)) {
        return MAPK_EGL_TRUE;
    }
    if(es->java_buf_len != (int)npixels) {
        for(int b = 0; b < 2; b++) {
            if(es->java_bufs[b] != NULL) {
                (*real_env)->DeleteGlobalRef(real_env, es->java_bufs[b]);
                es->java_bufs[b] = NULL;
            }
        }
        es->java_buf_len = (int)npixels;
    }
    int idx = es->java_buf_idx;
    if(es->java_bufs[idx] == NULL) {
        jintArray local_arr = (*real_env)->NewIntArray(real_env, (jsize)npixels);
        if(local_arr == NULL) {
            return MAPK_EGL_TRUE;
        }
        es->java_bufs[idx] = (jintArray)(*real_env)->NewGlobalRef(real_env, local_arr);
        (*real_env)->DeleteLocalRef(real_env, local_arr);
    }
    jintArray jarr = es->java_bufs[idx];
    es->java_buf_idx ^= 1;
    (*real_env)->SetIntArrayRegion(real_env, jarr, 0, (jsize)npixels, (const jint *)es->argb_buf);
    (*real_env)->CallStaticVoidMethod(real_env, g_reg_cls, g_mid_deliver_frame,
        win->surface_ref, jarr, (jint)w, (jint)h);
    return MAPK_EGL_TRUE;
}

typedef struct {
    const char *name;
    void *addr;
} gl_shim_entry;

static void *shim_eglGetProcAddress(const char *procname);

static const gl_shim_entry g_egl_shims[] = {
    {"eglGetDisplay", (void *)shim_eglGetDisplay},
    {"eglInitialize", (void *)shim_eglInitialize},
    {"eglTerminate", (void *)shim_eglTerminate},
    {"eglGetError", (void *)shim_eglGetError},
    {"eglBindAPI", (void *)shim_eglBindAPI},
    {"eglGetConfigs", (void *)shim_eglGetConfigs},
    {"eglChooseConfig", (void *)shim_eglChooseConfig},
    {"eglGetConfigAttrib", (void *)shim_eglGetConfigAttrib},
    {"eglCreatePbufferSurface", (void *)shim_eglCreatePbufferSurface},
    {"eglCreateWindowSurface", (void *)shim_eglCreateWindowSurface},
    {"eglDestroySurface", (void *)shim_eglDestroySurface},
    {"eglQuerySurface", (void *)shim_eglQuerySurface},
    {"eglCreateContext", (void *)shim_eglCreateContext},
    {"eglDestroyContext", (void *)shim_eglDestroyContext},
    {"eglMakeCurrent", (void *)shim_eglMakeCurrent},
    {"eglGetCurrentDisplay", (void *)shim_eglGetCurrentDisplay},
    {"eglGetCurrentSurface", (void *)shim_eglGetCurrentSurface},
    {"eglGetCurrentContext", (void *)shim_eglGetCurrentContext},
    {"eglSwapBuffers", (void *)shim_eglSwapBuffers},
    {"eglSwapInterval", (void *)shim_eglSwapInterval},
    {"eglQueryString", (void *)shim_eglQueryString},
    {"eglGetProcAddress", (void *)shim_eglGetProcAddress},
    {NULL, NULL}
};

static const gl_shim_entry g_anw_shims[] = {
    {"ANativeWindow_fromSurface", (void *)shim_ANativeWindow_fromSurface},
    {"ANativeWindow_acquire", (void *)shim_ANativeWindow_acquire},
    {"ANativeWindow_release", (void *)shim_ANativeWindow_release},
    {"ANativeWindow_setBuffersGeometry", (void *)shim_ANativeWindow_setBuffersGeometry},
    {"ANativeWindow_getWidth", (void *)shim_ANativeWindow_getWidth},
    {"ANativeWindow_getHeight", (void *)shim_ANativeWindow_getHeight},
    {"ANativeWindow_getFormat", (void *)shim_ANativeWindow_getFormat},
    {NULL, NULL}
};

static void *shim_eglGetProcAddress(const char *procname) {
    if(procname == NULL || !ensure_mesa_loaded()) {
        return NULL;
    }
    for(int i = 0; g_egl_shims[i].name != NULL; i++) {
        if(strcmp(g_egl_shims[i].name, procname) == 0) {
            return g_egl_shims[i].addr;
        }
    }
    if(g_gles_lib != NULL) {
        void *s = dlsym(g_gles_lib, procname);
        if(s != NULL) {
            return s;
        }
    }
    if(mesa_eglGetProcAddress != NULL) {
        void *s = mesa_eglGetProcAddress(procname);
        if(s != NULL) {
            return s;
        }
    }
    if(g_egl_lib != NULL) {
        return dlsym(g_egl_lib, procname);
    }
    return NULL;
}

void *bionic_resolve_gl_symbol(const char *name) {
    if(name == NULL) {
        return NULL;
    }
    for(int i = 0; g_anw_shims[i].name != NULL; i++) {
        if(strcmp(g_anw_shims[i].name, name) == 0) {
            return g_anw_shims[i].addr;
        }
    }
    if(strncmp(name, "egl", 3) == 0) {
        if(!ensure_mesa_loaded()) {
            return NULL;
        }
        for(int i = 0; g_egl_shims[i].name != NULL; i++) {
            if(strcmp(g_egl_shims[i].name, name) == 0) {
                return g_egl_shims[i].addr;
            }
        }
        return g_egl_lib != NULL ? dlsym(g_egl_lib, name) : NULL;
    }
    if(strncmp(name, "gl", 2) == 0 && name[2] >= 'A' && name[2] <= 'Z') {
        if(!ensure_mesa_loaded()) {
            return NULL;
        }
        return g_gles_lib != NULL ? dlsym(g_gles_lib, name) : NULL;
    }
    return NULL;
}
