/* AVS3 software-decoder bridge to libuavs3d (DIYP build, used with the owner's
 * permission; uavs3d itself is BSD-3-Clause, see uavs3d.h). Only the
 * armeabi-v7a build links the real library; other ABIs get stubs that report
 * "unavailable" so the renderer never claims the format there. */
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>

#ifdef HAVE_UAVS3D
#include "uavs3d.h"

typedef struct Frame {
    long long pts;
    int width, height;
    unsigned char *y, *u, *v; /* tightly packed YUV420, 8-bit */
    struct Frame *next;
} Frame;

typedef struct {
    void *dec;
    Frame *head, *tail;
} Bridge;

static void queue_frame(Bridge *b, Frame *f) {
    f->next = NULL;
    if (b->tail) b->tail->next = f; else b->head = f;
    b->tail = f;
}

static void free_frame(Frame *f) {
    if (!f) return;
    free(f->y); free(f->u); free(f->v); free(f);
}

static void clear_queue(Bridge *b) {
    while (b->head) { Frame *n = b->head->next; free_frame(b->head); b->head = n; }
    b->tail = NULL;
}

/* uavs3d output callback: copy the picture out (the library reuses its
 * buffers), converting 10-bit samples down to 8-bit for the YUV renderer. */
static void on_frame(uavs3d_io_frm_t *frm) {
    Bridge *b = (Bridge *) frm->priv;
    if (!b || !frm->buffer[0]) return;
    int w = frm->width[0], h = frm->height[0];
    if (w <= 0 || h <= 0) return;
    Frame *f = calloc(1, sizeof(Frame));
    if (!f) return;
    f->pts = frm->pts;
    f->width = w; f->height = h;
    int cw = (w + 1) / 2, ch = (h + 1) / 2;
    f->y = malloc((size_t) w * h);
    f->u = malloc((size_t) cw * ch);
    f->v = malloc((size_t) cw * ch);
    if (!f->y || !f->u || !f->v) { free_frame(f); return; }
    unsigned char *dst[3] = {f->y, f->u, f->v};
    int dw[3] = {w, cw, cw}, dh[3] = {h, ch, ch};
    for (int p = 0; p < 3; p++) {
        const unsigned char *src = frm->buffer[p];
        int stride = frm->stride[p];
        if (!src) { memset(dst[p], p == 0 ? 16 : 128, (size_t) dw[p] * dh[p]); continue; }
        if (frm->bit_depth > 8) {
            for (int row = 0; row < dh[p]; row++) {
                const unsigned short *s = (const unsigned short *) (src + (size_t) row * stride);
                unsigned char *d = dst[p] + (size_t) row * dw[p];
                for (int col = 0; col < dw[p]; col++) d[col] = (unsigned char) (s[col] >> 2);
            }
        } else {
            for (int row = 0; row < dh[p]; row++)
                memcpy(dst[p] + (size_t) row * dw[p], src + (size_t) row * stride, dw[p]);
        }
    }
    queue_frame(b, f);
}
#endif /* HAVE_UAVS3D */

JNIEXPORT jlong JNICALL
Java_app_tiviate_player_TvAvs3Soft_nativeCreate(JNIEnv *env, jclass clazz, jint threads) {
    (void) env; (void) clazz;
#ifdef HAVE_UAVS3D
    Bridge *b = calloc(1, sizeof(Bridge));
    if (!b) return 0;
    uavs3d_cfg_t cfg;
    memset(&cfg, 0, sizeof(cfg));
    cfg.frm_threads = threads > 0 ? threads : 2;
    int err = 0;
    b->dec = uavs3d_create(&cfg, on_frame, &err);
    if (!b->dec) { free(b); return 0; }
    return (jlong) (intptr_t) b;
#else
    (void) threads;
    return 0;
#endif
}

JNIEXPORT void JNICALL
Java_app_tiviate_player_TvAvs3Soft_nativeDecode(JNIEnv *env, jclass clazz, jlong handle,
                                                jbyteArray data, jlong pts_us) {
    (void) clazz;
#ifdef HAVE_UAVS3D
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b || !data) return;
    jsize len = (*env)->GetArrayLength(env, data);
    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return;
    uavs3d_io_frm_t frm;
    memset(&frm, 0, sizeof(frm));
    frm.priv = b;
    frm.bs = (unsigned char *) bytes;
    frm.bs_len = len;
    frm.pts = pts_us;
    uavs3d_decode(b->dec, &frm);
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
#else
    (void) env; (void) handle; (void) data; (void) pts_us;
#endif
}

JNIEXPORT void JNICALL
Java_app_tiviate_player_TvAvs3Soft_nativeFlush(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
#ifdef HAVE_UAVS3D
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (b) uavs3d_flush(b->dec, NULL);
#else
    (void) handle;
#endif
}

JNIEXPORT void JNICALL
Java_app_tiviate_player_TvAvs3Soft_nativeReset(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
#ifdef HAVE_UAVS3D
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (b) { clear_queue(b); uavs3d_reset(b->dec); }
#else
    (void) handle;
#endif
}

/* Fills meta[0..1] with the next frame's width/height; returns its pts or -1. */
JNIEXPORT jlong JNICALL
Java_app_tiviate_player_TvAvs3Soft_nativePeek(JNIEnv *env, jclass clazz, jlong handle,
                                              jintArray meta) {
    (void) clazz;
#ifdef HAVE_UAVS3D
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b || !b->head) return -1;
    jint m[2] = {b->head->width, b->head->height};
    (*env)->SetIntArrayRegion(env, meta, 0, 2, m);
    return b->head->pts;
#else
    (void) env; (void) handle; (void) meta;
    return -1;
#endif
}

/* Copies the next frame into the three direct YUV planes and dequeues it. */
JNIEXPORT jlong JNICALL
Java_app_tiviate_player_TvAvs3Soft_nativePoll(JNIEnv *env, jclass clazz, jlong handle,
                                              jobject y_plane, jobject u_plane, jobject v_plane) {
    (void) clazz;
#ifdef HAVE_UAVS3D
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b || !b->head) return -1;
    Frame *f = b->head;
    b->head = f->next;
    if (!b->head) b->tail = NULL;
    int cw = (f->width + 1) / 2, ch = (f->height + 1) / 2;
    void *dst[3] = {
        (*env)->GetDirectBufferAddress(env, y_plane),
        (*env)->GetDirectBufferAddress(env, u_plane),
        (*env)->GetDirectBufferAddress(env, v_plane),
    };
    unsigned char *src[3] = {f->y, f->u, f->v};
    size_t size[3] = {(size_t) f->width * f->height, (size_t) cw * ch, (size_t) cw * ch};
    for (int p = 0; p < 3; p++) {
        jlong cap = (*env)->GetDirectBufferCapacity(env, p == 0 ? y_plane : p == 1 ? u_plane : v_plane);
        if (dst[p] && cap >= (jlong) size[p]) memcpy(dst[p], src[p], size[p]);
    }
    long long pts = f->pts;
    free_frame(f);
    return pts;
#else
    (void) env; (void) handle; (void) y_plane; (void) u_plane; (void) v_plane;
    return -1;
#endif
}

JNIEXPORT void JNICALL
Java_app_tiviate_player_TvAvs3Soft_nativeDelete(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
#ifdef HAVE_UAVS3D
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b) return;
    clear_queue(b);
    uavs3d_delete(b->dec);
    free(b);
#else
    (void) handle;
#endif
}
