#include "elf_loader.h"

#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define MAX_NATIVE_SLOTS 512
#define JNI_SLOT_COUNT 234

typedef struct {
    const struct JNINativeInterface_ *functions;
    JNIEnv *real_env;
} WrappedJNIEnv;

static JavaVM *g_real_jvm = NULL;
static jobject g_app_class_loader = NULL;
static jmethodID g_load_class_mid = NULL;
static jclass g_class_cls = NULL;
static jmethodID g_for_name_mid = NULL;

static struct JNINativeInterface_ g_wrapped_jni_table;
static struct JNIInvokeInterface_ g_wrapped_vm_table;
static const struct JNIInvokeInterface_ *g_wrapped_vm_ptr = &g_wrapped_vm_table;
static int g_tables_init = 0;

static jclass (JNICALL *g_orig_find_class)(JNIEnv *, const char *) = NULL;
static jmethodID (JNICALL *g_orig_get_method_id)(JNIEnv *, jclass, const char *, const char *) = NULL;
static jmethodID (JNICALL *g_orig_get_static_method_id)(JNIEnv *, jclass, const char *, const char *) = NULL;
static jint (JNICALL *g_orig_register_natives)(JNIEnv *, jclass, const JNINativeMethod *, jint) = NULL;
static jint (JNICALL *g_orig_get_env)(JavaVM *, void **, jint) = NULL;
static jint (JNICALL *g_orig_attach_current_thread)(JavaVM *, void **, void *) = NULL;
static jint (JNICALL *g_orig_attach_current_thread_as_daemon)(JavaVM *, void **, void *) = NULL;

void *g_mapk_native_targets[MAX_NATIVE_SLOTS];
static int g_next_native_slot = 0;
static ElfModule *g_onloaded_mods[128];
static int g_onloaded_count = 0;
static pthread_mutex_t g_bridge_lock = PTHREAD_MUTEX_INITIALIZER;

static _Thread_local WrappedJNIEnv tls_wenv;

extern char mapk_jni_tramp_start[];
extern char mapk_inbound_slots[];

JNIEnv *mapk_wrap_env(JNIEnv *real_env) {
    tls_wenv.functions = &g_wrapped_jni_table;
    tls_wenv.real_env = real_env;
    return (JNIEnv *)&tls_wenv;
}

__asm__(
    ".text\n"
    ".p2align 4\n"
    ".globl _mapk_jni_tramp_start\n"
    "_mapk_jni_tramp_start:\n"
    ".set jni_idx, 0\n"
    ".rept 240\n"
    "  ldr x0, [x0, #8]\n"
    "  ldr x16, [x0]\n"
    "  ldr x16, [x16, #(jni_idx * 8)]\n"
    "  br x16\n"
    "  .set jni_idx, jni_idx + 1\n"
    ".endr\n"
    "\n"
    ".p2align 2\n"
    "_mapk_inbound_common:\n"
    "  stp x29, x30, [sp, #-160]!\n"
    "  stp x1, x2, [sp, #16]\n"
    "  stp x3, x4, [sp, #32]\n"
    "  stp x5, x6, [sp, #48]\n"
    "  str x7,     [sp, #64]\n"
    "  stp d0, d1, [sp, #80]\n"
    "  stp d2, d3, [sp, #96]\n"
    "  stp d4, d5, [sp, #112]\n"
    "  stp d6, d7, [sp, #128]\n"
    "  str x16,    [sp, #144]\n"
    "  bl _mapk_wrap_env\n"
    "  ldr x16,    [sp, #144]\n"
    "  adrp x17, _g_mapk_native_targets@PAGE\n"
    "  add x17, x17, _g_mapk_native_targets@PAGEOFF\n"
    "  ldr x16, [x17, x16, lsl #3]\n"
    "  ldp x1, x2, [sp, #16]\n"
    "  ldp x3, x4, [sp, #32]\n"
    "  ldp x5, x6, [sp, #48]\n"
    "  ldr x7,     [sp, #64]\n"
    "  ldp d0, d1, [sp, #80]\n"
    "  ldp d2, d3, [sp, #96]\n"
    "  ldp d4, d5, [sp, #112]\n"
    "  ldp d6, d7, [sp, #128]\n"
    "  ldp x29, x30, [sp], #160\n"
    "  br x16\n"
    "\n"
    ".p2align 3\n"
    ".globl _mapk_inbound_slots\n"
    "_mapk_inbound_slots:\n"
    ".set slot_idx, 0\n"
    ".rept 512\n"
    "  mov x16, #slot_idx\n"
    "  b _mapk_inbound_common\n"
    "  .set slot_idx, slot_idx + 1\n"
    ".endr\n"
);

static void *alloc_inbound_trampoline(void *target) {
    if(target == NULL) {
        return NULL;
    }
    pthread_mutex_lock(&g_bridge_lock);
    for(int i = 0; i < g_next_native_slot; i++) {
        if(g_mapk_native_targets[i] == target) {
            pthread_mutex_unlock(&g_bridge_lock);
            return (void *)(mapk_inbound_slots + i * 8);
        }
    }
    if(g_next_native_slot >= MAX_NATIVE_SLOTS) {
        pthread_mutex_unlock(&g_bridge_lock);
        return target;
    }
    int slot = g_next_native_slot++;
    g_mapk_native_targets[slot] = target;
    pthread_mutex_unlock(&g_bridge_lock);
    return (void *)(mapk_inbound_slots + slot * 8);
}

static JNIEnv *unwrap_jni_env(JNIEnv *env_in) {
    if(env_in == NULL) {
        return NULL;
    }
    if(*((const void **)env_in) == &g_wrapped_jni_table) {
        return ((WrappedJNIEnv *)env_in)->real_env;
    }
    return env_in;
}

void *mapk_unwrap_jni_env_ptr(void *env_in) {
    return (void *)unwrap_jni_env((JNIEnv *)env_in);
}

void *mapk_get_real_jvm_ptr(void) {
    return (void *)g_real_jvm;
}

//method signature cache for bridging linux-arm64 variadic JNI calls to Call*MethodA
#define MAX_MID_CACHE 4096
typedef struct {
    jmethodID mid;
    char *sig;
} mid_sig_entry;

static mid_sig_entry g_mid_cache[MAX_MID_CACHE];
static int g_mid_cache_count = 0;

static void record_method_sig(jmethodID mid, const char *sig) {
    if(mid == NULL || sig == NULL) {
        return;
    }
    pthread_mutex_lock(&g_bridge_lock);
    for(int i = 0; i < g_mid_cache_count; i++) {
        if(g_mid_cache[i].mid == mid) {
            pthread_mutex_unlock(&g_bridge_lock);
            return;
        }
    }
    if(g_mid_cache_count < MAX_MID_CACHE) {
        g_mid_cache[g_mid_cache_count].mid = mid;
        g_mid_cache[g_mid_cache_count].sig = strdup(sig);
        g_mid_cache_count++;
    }
    pthread_mutex_unlock(&g_bridge_lock);
}

static const char *lookup_method_sig(jmethodID mid) {
    pthread_mutex_lock(&g_bridge_lock);
    const char *res = NULL;
    for(int i = 0; i < g_mid_cache_count; i++) {
        if(g_mid_cache[i].mid == mid) {
            res = g_mid_cache[i].sig;
            break;
        }
    }
    pthread_mutex_unlock(&g_bridge_lock);
    return res;
}

typedef struct {
    void *__stack;
    void *__gr_top;
    void *__vr_top;
    int __gr_offs;
    int __vr_offs;
} jni_linux_va_list;

typedef struct {
    double val;
    double pad;
} jni_vr_slot;

static uint64_t jni_lva_gp(jni_linux_va_list *ap) {
    if(ap->__gr_offs < 0) {
        uint64_t v = *(uint64_t *)((char *)ap->__gr_top + ap->__gr_offs);
        ap->__gr_offs += 8;
        return v;
    }
    uint64_t v = *(uint64_t *)ap->__stack;
    ap->__stack = (char *)ap->__stack + 8;
    return v;
}

static double jni_lva_fp(jni_linux_va_list *ap) {
    if(ap->__vr_offs < 0) {
        double v = *(double *)((char *)ap->__vr_top + ap->__vr_offs);
        ap->__vr_offs += 16;
        return v;
    }
    double v = *(double *)ap->__stack;
    ap->__stack = (char *)ap->__stack + 8;
    return v;
}

static int unpack_jvalues(const char *sig, jni_linux_va_list *ap, jvalue *out, int max_args) {
    if(sig == NULL || sig[0] != '(') {
        return 0;
    }
    jni_linux_va_list local = *ap;
    const char *p = sig + 1;
    int idx = 0;
    while(*p != '\0' && *p != ')' && idx < max_args) {
        char c = *p++;
        if(c == 'F') {
            out[idx++].f = (jfloat)jni_lva_fp(&local);
        } else if(c == 'D') {
            out[idx++].d = (jdouble)jni_lva_fp(&local);
        } else if(c == 'J') {
            out[idx++].j = (jlong)jni_lva_gp(&local);
        } else if(c == 'Z') {
            out[idx++].z = (jboolean)(jni_lva_gp(&local) != 0);
        } else if(c == 'B') {
            out[idx++].b = (jbyte)jni_lva_gp(&local);
        } else if(c == 'C') {
            out[idx++].c = (jchar)jni_lva_gp(&local);
        } else if(c == 'S') {
            out[idx++].s = (jshort)jni_lva_gp(&local);
        } else if(c == 'I') {
            out[idx++].i = (jint)jni_lva_gp(&local);
        } else if(c == 'L') {
            out[idx++].l = (jobject)(uintptr_t)jni_lva_gp(&local);
            while(*p != '\0' && *p != ';') {
                p++;
            }
            if(*p == ';') {
                p++;
            }
        } else if(c == '[') {
            out[idx++].l = (jobject)(uintptr_t)jni_lva_gp(&local);
            while(*p == '[') {
                p++;
            }
            if(*p == 'L') {
                while(*p != '\0' && *p != ';') {
                    p++;
                }
                if(*p == ';') {
                    p++;
                }
            } else if(*p != '\0') {
                p++;
            }
        }
    }
    return idx;
}

static jclass JNICALL wrapped_find_class(JNIEnv *env_in, const char *name) {
    JNIEnv *env = unwrap_jni_env(env_in);
    jclass cls = g_orig_find_class(env, name);
    if(cls != NULL || name == NULL || g_app_class_loader == NULL
            || g_for_name_mid == NULL || g_class_cls == NULL) {
        return cls;
    }
    (*env)->ExceptionClear(env);
    size_t len = strlen(name);
    char *dot_name = (char *)malloc(len + 1);
    if(dot_name == NULL) {
        return NULL;
    }
    for(size_t i = 0; i <= len; i++) {
        dot_name[i] = (name[i] == '/') ? '.' : name[i];
    }
    jstring jname = (*env)->NewStringUTF(env, dot_name);
    free(dot_name);
    if(jname == NULL) {
        return NULL;
    }
    jclass loaded = (jclass)(*env)->CallStaticObjectMethod(
        env, g_class_cls, g_for_name_mid, jname, JNI_FALSE, g_app_class_loader);
    (*env)->DeleteLocalRef(env, jname);
    return loaded;
}

static jmethodID JNICALL wrapped_get_method_id(JNIEnv *env_in, jclass cls, const char *name, const char *sig) {
    JNIEnv *env = unwrap_jni_env(env_in);
    jmethodID mid = g_orig_get_method_id(env, cls, name, sig);
    record_method_sig(mid, sig);
    return mid;
}

static jmethodID JNICALL wrapped_get_static_method_id(JNIEnv *env_in, jclass cls, const char *name, const char *sig) {
    JNIEnv *env = unwrap_jni_env(env_in);
    jmethodID mid = g_orig_get_static_method_id(env, cls, name, sig);
    record_method_sig(mid, sig);
    return mid;
}

static jint JNICALL wrapped_register_natives(JNIEnv *env_in, jclass cls, const JNINativeMethod *methods, jint nMethods) {
    JNIEnv *env = unwrap_jni_env(env_in);
    if(methods == NULL || nMethods < 1) {
        return g_orig_register_natives(env, cls, methods, nMethods);
    }
    JNINativeMethod *wrapped = (JNINativeMethod *)calloc((size_t)nMethods, sizeof(JNINativeMethod));
    for(jint i = 0; i < nMethods; i++) {
        wrapped[i].name = methods[i].name;
        wrapped[i].signature = methods[i].signature;
        wrapped[i].fnPtr = alloc_inbound_trampoline(methods[i].fnPtr);
    }
    jint rc = g_orig_register_natives(env, cls, wrapped, nMethods);
    free(wrapped);
    return rc;
}

#define DEFINE_VAR_CALL_WRAPPER(fn_name, ret_type, target_a_fn, zero_ret) \
static ret_type JNICALL fn_name##_v(JNIEnv *env_in, jobject obj, jmethodID mid, jni_linux_va_list *ap) { \
    JNIEnv *env = unwrap_jni_env(env_in); \
    const char *sig = lookup_method_sig(mid); \
    jvalue jargs[32]; \
    memset(jargs, 0, sizeof(jargs)); \
    if(sig != NULL && ap != NULL) { \
        unpack_jvalues(sig, ap, jargs, 32); \
    } \
    return (*env)->target_a_fn(env, obj, mid, jargs); \
} \
static ret_type JNICALL fn_name(JNIEnv *env_in, jobject obj, jmethodID mid, \
        uint64_t x3, uint64_t x4, uint64_t x5, uint64_t x6, uint64_t x7, \
        uint64_t s0, uint64_t s1, uint64_t s2, \
        double d0, double d1, double d2, double d3, double d4, double d5, double d6, double d7) { \
    (void)zero_ret; \
    uint64_t gp[8] = {x3, x4, x5, x6, x7, s0, s1, s2}; \
    jni_vr_slot vr[8] = {{d0, 0}, {d1, 0}, {d2, 0}, {d3, 0}, {d4, 0}, {d5, 0}, {d6, 0}, {d7, 0}}; \
    jni_linux_va_list ap = {NULL, gp + 8, vr + 8, -64, -128}; \
    return fn_name##_v(env_in, obj, mid, &ap); \
}

#define DEFINE_VOID_VAR_CALL_WRAPPER(fn_name, target_a_fn) \
static void JNICALL fn_name##_v(JNIEnv *env_in, jobject obj, jmethodID mid, jni_linux_va_list *ap) { \
    JNIEnv *env = unwrap_jni_env(env_in); \
    const char *sig = lookup_method_sig(mid); \
    jvalue jargs[32]; \
    memset(jargs, 0, sizeof(jargs)); \
    if(sig != NULL && ap != NULL) { \
        unpack_jvalues(sig, ap, jargs, 32); \
    } \
    (*env)->target_a_fn(env, obj, mid, jargs); \
} \
static void JNICALL fn_name(JNIEnv *env_in, jobject obj, jmethodID mid, \
        uint64_t x3, uint64_t x4, uint64_t x5, uint64_t x6, uint64_t x7, \
        uint64_t s0, uint64_t s1, uint64_t s2, \
        double d0, double d1, double d2, double d3, double d4, double d5, double d6, double d7) { \
    uint64_t gp[8] = {x3, x4, x5, x6, x7, s0, s1, s2}; \
    jni_vr_slot vr[8] = {{d0, 0}, {d1, 0}, {d2, 0}, {d3, 0}, {d4, 0}, {d5, 0}, {d6, 0}, {d7, 0}}; \
    jni_linux_va_list ap = {NULL, gp + 8, vr + 8, -64, -128}; \
    fn_name##_v(env_in, obj, mid, &ap); \
}

DEFINE_VAR_CALL_WRAPPER(wrapped_new_object, jobject, NewObjectA, NULL)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_object_method, jobject, CallObjectMethodA, NULL)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_boolean_method, jboolean, CallBooleanMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_byte_method, jbyte, CallByteMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_char_method, jchar, CallCharMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_short_method, jshort, CallShortMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_int_method, jint, CallIntMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_long_method, jlong, CallLongMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_float_method, jfloat, CallFloatMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_double_method, jdouble, CallDoubleMethodA, 0)
DEFINE_VOID_VAR_CALL_WRAPPER(wrapped_call_void_method, CallVoidMethodA)

DEFINE_VAR_CALL_WRAPPER(wrapped_call_static_object_method, jobject, CallStaticObjectMethodA, NULL)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_static_boolean_method, jboolean, CallStaticBooleanMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_static_byte_method, jbyte, CallStaticByteMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_static_char_method, jchar, CallStaticCharMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_static_short_method, jshort, CallStaticShortMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_static_int_method, jint, CallStaticIntMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_static_long_method, jlong, CallStaticLongMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_static_float_method, jfloat, CallStaticFloatMethodA, 0)
DEFINE_VAR_CALL_WRAPPER(wrapped_call_static_double_method, jdouble, CallStaticDoubleMethodA, 0)
DEFINE_VOID_VAR_CALL_WRAPPER(wrapped_call_static_void_method, CallStaticVoidMethodA)

static jint JNICALL wrapped_get_env(JavaVM *vm, void **penv, jint version) {
    (void)vm;
    JNIEnv *real_env = NULL;
    jint rc = g_orig_get_env(g_real_jvm, (void **)&real_env, version);
    if(rc == JNI_OK && real_env != NULL && penv != NULL) {
        *penv = mapk_wrap_env(real_env);
    }
    return rc;
}

static jint JNICALL wrapped_attach_current_thread(JavaVM *vm, void **penv, void *args) {
    (void)vm;
    JNIEnv *real_env = NULL;
    jint rc = g_orig_attach_current_thread(g_real_jvm, (void **)&real_env, args);
    if(rc == JNI_OK && real_env != NULL && penv != NULL) {
        *penv = mapk_wrap_env(real_env);
    }
    return rc;
}

static jint JNICALL wrapped_attach_current_thread_as_daemon(JavaVM *vm, void **penv, void *args) {
    (void)vm;
    JNIEnv *real_env = NULL;
    jint rc = g_orig_attach_current_thread_as_daemon(g_real_jvm, (void **)&real_env, args);
    if(rc == JNI_OK && real_env != NULL && penv != NULL) {
        *penv = mapk_wrap_env(real_env);
    }
    return rc;
}

static void init_jni_wrappers(JNIEnv *env) {
    if(g_tables_init) {
        return;
    }
    (*env)->GetJavaVM(env, &g_real_jvm);
    memcpy(&g_wrapped_jni_table, *env, sizeof(g_wrapped_jni_table));
    void **slots = (void **)&g_wrapped_jni_table;
    for(int i = 4; i < JNI_SLOT_COUNT; i++) {
        slots[i] = (void *)(mapk_jni_tramp_start + i * 16);
    }

    g_orig_find_class = (*env)->FindClass;
    g_orig_get_method_id = (*env)->GetMethodID;
    g_orig_get_static_method_id = (*env)->GetStaticMethodID;
    g_orig_register_natives = (*env)->RegisterNatives;

    g_wrapped_jni_table.FindClass = wrapped_find_class;
    g_wrapped_jni_table.GetMethodID = wrapped_get_method_id;
    g_wrapped_jni_table.GetStaticMethodID = wrapped_get_static_method_id;
    g_wrapped_jni_table.RegisterNatives = wrapped_register_natives;

    g_wrapped_jni_table.NewObject = (void *)wrapped_new_object;
    g_wrapped_jni_table.NewObjectV = (void *)wrapped_new_object_v;
    g_wrapped_jni_table.CallObjectMethod = (void *)wrapped_call_object_method;
    g_wrapped_jni_table.CallObjectMethodV = (void *)wrapped_call_object_method_v;
    g_wrapped_jni_table.CallBooleanMethod = (void *)wrapped_call_boolean_method;
    g_wrapped_jni_table.CallBooleanMethodV = (void *)wrapped_call_boolean_method_v;
    g_wrapped_jni_table.CallByteMethod = (void *)wrapped_call_byte_method;
    g_wrapped_jni_table.CallByteMethodV = (void *)wrapped_call_byte_method_v;
    g_wrapped_jni_table.CallCharMethod = (void *)wrapped_call_char_method;
    g_wrapped_jni_table.CallCharMethodV = (void *)wrapped_call_char_method_v;
    g_wrapped_jni_table.CallShortMethod = (void *)wrapped_call_short_method;
    g_wrapped_jni_table.CallShortMethodV = (void *)wrapped_call_short_method_v;
    g_wrapped_jni_table.CallIntMethod = (void *)wrapped_call_int_method;
    g_wrapped_jni_table.CallIntMethodV = (void *)wrapped_call_int_method_v;
    g_wrapped_jni_table.CallLongMethod = (void *)wrapped_call_long_method;
    g_wrapped_jni_table.CallLongMethodV = (void *)wrapped_call_long_method_v;
    g_wrapped_jni_table.CallFloatMethod = (void *)wrapped_call_float_method;
    g_wrapped_jni_table.CallFloatMethodV = (void *)wrapped_call_float_method_v;
    g_wrapped_jni_table.CallDoubleMethod = (void *)wrapped_call_double_method;
    g_wrapped_jni_table.CallDoubleMethodV = (void *)wrapped_call_double_method_v;
    g_wrapped_jni_table.CallVoidMethod = (void *)wrapped_call_void_method;
    g_wrapped_jni_table.CallVoidMethodV = (void *)wrapped_call_void_method_v;

    g_wrapped_jni_table.CallStaticObjectMethod = (void *)wrapped_call_static_object_method;
    g_wrapped_jni_table.CallStaticObjectMethodV = (void *)wrapped_call_static_object_method_v;
    g_wrapped_jni_table.CallStaticBooleanMethod = (void *)wrapped_call_static_boolean_method;
    g_wrapped_jni_table.CallStaticBooleanMethodV = (void *)wrapped_call_static_boolean_method_v;
    g_wrapped_jni_table.CallStaticByteMethod = (void *)wrapped_call_static_byte_method;
    g_wrapped_jni_table.CallStaticByteMethodV = (void *)wrapped_call_static_byte_method_v;
    g_wrapped_jni_table.CallStaticCharMethod = (void *)wrapped_call_static_char_method;
    g_wrapped_jni_table.CallStaticCharMethodV = (void *)wrapped_call_static_char_method_v;
    g_wrapped_jni_table.CallStaticShortMethod = (void *)wrapped_call_static_short_method;
    g_wrapped_jni_table.CallStaticShortMethodV = (void *)wrapped_call_static_short_method_v;
    g_wrapped_jni_table.CallStaticIntMethod = (void *)wrapped_call_static_int_method;
    g_wrapped_jni_table.CallStaticIntMethodV = (void *)wrapped_call_static_int_method_v;
    g_wrapped_jni_table.CallStaticLongMethod = (void *)wrapped_call_static_long_method;
    g_wrapped_jni_table.CallStaticLongMethodV = (void *)wrapped_call_static_long_method_v;
    g_wrapped_jni_table.CallStaticFloatMethod = (void *)wrapped_call_static_float_method;
    g_wrapped_jni_table.CallStaticFloatMethodV = (void *)wrapped_call_static_float_method_v;
    g_wrapped_jni_table.CallStaticDoubleMethod = (void *)wrapped_call_static_double_method;
    g_wrapped_jni_table.CallStaticDoubleMethodV = (void *)wrapped_call_static_double_method_v;
    g_wrapped_jni_table.CallStaticVoidMethod = (void *)wrapped_call_static_void_method;
    g_wrapped_jni_table.CallStaticVoidMethodV = (void *)wrapped_call_static_void_method_v;

    memcpy(&g_wrapped_vm_table, *g_real_jvm, sizeof(g_wrapped_vm_table));
    g_orig_get_env = (*g_real_jvm)->GetEnv;
    g_orig_attach_current_thread = (*g_real_jvm)->AttachCurrentThread;
    g_orig_attach_current_thread_as_daemon = (*g_real_jvm)->AttachCurrentThreadAsDaemon;
    g_wrapped_vm_table.GetEnv = wrapped_get_env;
    g_wrapped_vm_table.AttachCurrentThread = wrapped_attach_current_thread;
    g_wrapped_vm_table.AttachCurrentThreadAsDaemon = wrapped_attach_current_thread_as_daemon;

    g_tables_init = 1;
}

JNIEXPORT jlong JNICALL Java_mapk_runtime_NativeLibLoader_nativeLoadElf(
        JNIEnv *env, jclass cls, jstring jSoPath, jstring jSearchDir, jobject appClassLoader) {
    (void)cls;
    pthread_mutex_lock(&g_bridge_lock);
    init_jni_wrappers(env);
    if(appClassLoader != NULL) {
        if(g_app_class_loader != NULL) {
            (*env)->DeleteGlobalRef(env, g_app_class_loader);
        }
        g_app_class_loader = (*env)->NewGlobalRef(env, appClassLoader);
        if(g_load_class_mid == NULL) {
            jclass clCls = (*env)->FindClass(env, "java/lang/ClassLoader");
            if(clCls != NULL) {
                g_load_class_mid = (*env)->GetMethodID(env, clCls, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;");
            }
        }
        if(g_for_name_mid == NULL) {
            jclass classCls = (*env)->FindClass(env, "java/lang/Class");
            if(classCls != NULL) {
                g_class_cls = (jclass)(*env)->NewGlobalRef(env, classCls);
                g_for_name_mid = (*env)->GetStaticMethodID(
                    env, classCls, "forName", "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;");
            }
        }
    }
    pthread_mutex_unlock(&g_bridge_lock);

    const char *soPath = (*env)->GetStringUTFChars(env, jSoPath, NULL);
    const char *searchDir = jSearchDir ? (*env)->GetStringUTFChars(env, jSearchDir, NULL) : NULL;
    char err[512] = {0};
    ElfModule *mod = elf_load(soPath, searchDir, err, sizeof(err));
    (*env)->ReleaseStringUTFChars(env, jSoPath, soPath);
    if(searchDir != NULL) {
        (*env)->ReleaseStringUTFChars(env, jSearchDir, searchDir);
    }

    if(mod == NULL) {
        jclass ule = (*env)->FindClass(env, "java/lang/UnsatisfiedLinkError");
        if(ule != NULL) {
            (*env)->ThrowNew(env, ule, err[0] ? err : "Failed to load ELF library");
        }
        return 0;
    }

    int already_onloaded = 0;
    pthread_mutex_lock(&g_bridge_lock);
    for(int i = 0; i < g_onloaded_count; i++) {
        if(g_onloaded_mods[i] == mod) {
            already_onloaded = 1;
            break;
        }
    }
    if(!already_onloaded && g_onloaded_count < 128) {
        g_onloaded_mods[g_onloaded_count++] = mod;
    }
    pthread_mutex_unlock(&g_bridge_lock);

    if(!already_onloaded) {
        typedef jint (*jni_onload_fn)(JavaVM *, void *);
        jni_onload_fn onLoad = (jni_onload_fn)elf_lookup_symbol(mod, "JNI_OnLoad");
        if(onLoad != NULL) {
            onLoad((JavaVM *)&g_wrapped_vm_ptr, NULL);
        }
    }
    return (jlong)(uintptr_t)mod;
}

JNIEXPORT jobjectArray JNICALL Java_mapk_runtime_NativeLibLoader_nativeListJavaExports(
        JNIEnv *env, jclass cls, jlong handle) {
    (void)cls;
    ElfModule *mod = (ElfModule *)(uintptr_t)handle;
    ElfExport exports[1024];
    int count = elf_collect_java_exports(mod, exports, 1024);

    jclass strCls = (*env)->FindClass(env, "java/lang/String");
    jobjectArray arr = (*env)->NewObjectArray(env, count, strCls, NULL);
    for(int i = 0; i < count; i++) {
        char buf[1024];
        snprintf(buf, sizeof(buf), "%s=%llx", exports[i].name, (unsigned long long)(uintptr_t)exports[i].addr);
        jstring s = (*env)->NewStringUTF(env, buf);
        (*env)->SetObjectArrayElement(env, arr, i, s);
        (*env)->DeleteLocalRef(env, s);
    }
    return arr;
}

JNIEXPORT jboolean JNICALL Java_mapk_runtime_NativeLibLoader_nativeRegisterNative(
        JNIEnv *env, jclass cls, jclass targetCls, jstring jMethodName, jstring jJniSig, jlong fnPtr) {
    (void)cls;
    if(targetCls == NULL || jMethodName == NULL || jJniSig == NULL || fnPtr == 0) {
        return JNI_FALSE;
    }
    const char *methodName = (*env)->GetStringUTFChars(env, jMethodName, NULL);
    const char *jniSig = (*env)->GetStringUTFChars(env, jJniSig, NULL);

    JNINativeMethod nm;
    nm.name = (char *)methodName;
    nm.signature = (char *)jniSig;
    nm.fnPtr = alloc_inbound_trampoline((void *)(uintptr_t)fnPtr);

    jint rc = (*env)->RegisterNatives(env, targetCls, &nm, 1);
    if(rc != 0) {
        (*env)->ExceptionClear(env);
    }

    (*env)->ReleaseStringUTFChars(env, jMethodName, methodName);
    (*env)->ReleaseStringUTFChars(env, jJniSig, jniSig);
    return rc == 0 ? JNI_TRUE : JNI_FALSE;
}
