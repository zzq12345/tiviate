/* AVS+ software-decoder bridge (plus DRA audio below) to a minimal static
 * FFmpeg (tools/build-avs-ffmpeg.sh: cavs patched for AVS+, libdra),
 * linked into libavssoftbridge.so by CMake when the Actions-built prefix is
 * present (-DAVS_FFMPEG_DIR). Without it this compiles to stubs reporting
 * "unavailable", so local/phone builds are unaffected. AVS2/AVS3 software
 * decoding is cancelled (2026-12-24): kind != 0 is refused here too, so no
 * caller can route those kinds to software. */
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#ifndef WINDOW_FORMAT_YV12
#define WINDOW_FORMAT_YV12 0x32315659
#endif
#ifndef WINDOW_FORMAT_BGRA_8888
#define WINDOW_FORMAT_BGRA_8888 5
#endif

#ifdef HAVE_AVS_FFMPEG
#include <libavcodec/avcodec.h>
#include <libavutil/frame.h>
#include <libavutil/error.h>
#include <libavutil/imgutils.h>
#include <libswscale/swscale.h>
#include <libswresample/swresample.h>
#include <libavutil/opt.h>
#include <libavutil/channel_layout.h>

typedef struct Frame {
    long long pts;
    int width, height;
    unsigned char *y, *u, *v; /* tightly packed YUV420P, 8-bit */
    struct Frame *next;
} Frame;

typedef struct AudioFrame {
    int sample_rate, channels, bytes;
    unsigned char *pcm; /* interleaved S16 */
    struct AudioFrame *next;
} AudioFrame;

typedef struct {
    const AVCodec *codec; /* kept so a wedged context can be rebuilt */
    AVCodecContext *ctx;
    AVPacket *pkt;
    AVFrame *frm, *out;
    struct SwsContext *sws;
    Frame *head, *tail;
    int queued;
    long long next_pts; /* for frames the decoder stamps AV_NOPTS_VALUE */
    /* DRA audio (libdra): decoded PCM waiting for the renderer. */
    struct SwrContext *swr;
    int swr_rate, swr_channels, swr_format;
    AudioFrame *ahead, *atail;
} Bridge;

static void free_frame(Frame *f) {
    if (!f) return;
    free(f->y); free(f->u); free(f->v); free(f);
}
static void clear_queue(Bridge *b) {
    while (b->head) { Frame *n = b->head->next; free_frame(b->head); b->head = n; }
    b->tail = NULL;
    b->queued = 0;
}

/* Convert one decoded frame (any AVS pixel format: yuv420p, yuv420p10le,
 * interlaced field pictures already paired by the AU reader) to 8-bit
 * YUV420P and queue it. */
static void queue_decoded(Bridge *b) {
    AVFrame *src = b->frm;
    int w = src->width, h = src->height;
    if (w <= 0 || h <= 0) return;
    /* Fast path: cavs already outputs 8-bit YUV420P. Routing every SD
     * picture through swscale (same size, same format) plus a second
     * plane copy wasted a large share of a low-end box's CPU budget --
     * on an N1-class chip that is the difference between keeping up
     * with 720x576i25 and dropping frames. Copy the planes directly. */
    if (src->format == AV_PIX_FMT_YUV420P) {
        Frame *f = calloc(1, sizeof(Frame));
        if (!f) return;
        f->pts = src->pts;
        if (f->pts == AV_NOPTS_VALUE) f->pts = src->best_effort_timestamp;
        if (f->pts == AV_NOPTS_VALUE) f->pts = b->next_pts;
        b->next_pts = f->pts + 40000;
        f->width = w; f->height = h;
        int cw = (w + 1) / 2, ch = (h + 1) / 2;
        f->y = malloc((size_t) w * h); f->u = malloc((size_t) cw * ch); f->v = malloc((size_t) cw * ch);
        if (!f->y || !f->u || !f->v) { free_frame(f); return; }
        unsigned char *dst[3] = {f->y, f->u, f->v};
        int dw[3] = {w, cw, cw}, dh[3] = {h, ch, ch};
        for (int p = 0; p < 3; p++)
            for (int row = 0; row < dh[p]; row++)
                memcpy(dst[p] + (size_t) row * dw[p],
                       src->data[p] + (size_t) row * src->linesize[p], dw[p]);
        f->next = NULL;
        if (b->tail) b->tail->next = f; else b->head = f;
        b->tail = f;
        if (++b->queued > 120 && b->head) {
            Frame *old = b->head;
            b->head = old->next;
            if (!b->head) b->tail = NULL;
            free_frame(old);
            b->queued--;
        }
        return;
    }
    b->sws = sws_getCachedContext(b->sws, w, h, src->format, w, h,
                                  AV_PIX_FMT_YUV420P, SWS_BILINEAR, NULL, NULL, NULL);
    if (!b->sws) return;
    /* Keep the stream's own colour matrix through the 10->8-bit conversion: swscale
     * otherwise assumes BT.601, which shifted every HD/UHD AVS+ picture's colours.
     * The Kotlin side labels the output with the same primaries. */
    {
        int cs = SWS_CS_ITU709;
        if (src->colorspace == AVCOL_SPC_BT2020_NCL || src->colorspace == AVCOL_SPC_BT2020_CL)
            cs = SWS_CS_BT2020;
        else if (src->colorspace == AVCOL_SPC_BT470BG || src->colorspace == AVCOL_SPC_SMPTE170M)
            cs = SWS_CS_ITU601;
        int full = src->color_range == AVCOL_RANGE_JPEG ? 1 : 0;
        const int *coeff = sws_getCoefficients(cs);
        if (coeff)
            sws_setColorspaceDetails(b->sws, coeff, full, coeff, full, 0, 1 << 16, 1 << 16);
    }
    av_frame_unref(b->out);
    b->out->format = AV_PIX_FMT_YUV420P; b->out->width = w; b->out->height = h;
    if (av_frame_get_buffer(b->out, 32) < 0) return;
    if (sws_scale(b->sws, (const uint8_t *const *) src->data, src->linesize,
                  0, h, b->out->data, b->out->linesize) < 0) return;
    Frame *f = calloc(1, sizeof(Frame));
    if (!f) return;
    /* A decoder that stamps no PTS (AV_NOPTS_VALUE = INT64_MIN) must not wedge the
     * queue: the Kotlin side reads that value as "no frame". Fall back to the
     * best-effort stamp, then to a monotonic synthetic one. */
    f->pts = src->pts;
    if (f->pts == AV_NOPTS_VALUE) f->pts = src->best_effort_timestamp;
    if (f->pts == AV_NOPTS_VALUE) f->pts = b->next_pts;
    b->next_pts = f->pts + 40000;
    f->width = w; f->height = h;
    int cw = (w + 1) / 2, ch = (h + 1) / 2;
    f->y = malloc((size_t) w * h); f->u = malloc((size_t) cw * ch); f->v = malloc((size_t) cw * ch);
    if (!f->y || !f->u || !f->v) { free_frame(f); return; }
    unsigned char *dst[3] = {f->y, f->u, f->v};
    int dw[3] = {w, cw, cw}, dh[3] = {h, ch, ch};
    for (int p = 0; p < 3; p++)
        for (int row = 0; row < dh[p]; row++)
            memcpy(dst[p] + (size_t) row * dw[p],
                   b->out->data[p] + (size_t) row * b->out->linesize[p], dw[p]);
    f->next = NULL;
    if (b->tail) b->tail->next = f; else b->head = f;
    b->tail = f;
    /* Bound the queue: a stalled renderer must not turn decoded pictures into
     * unbounded native memory. Oldest frames go first. */
    if (++b->queued > 120 && b->head) {
        Frame *old = b->head;
        b->head = old->next;
        if (!b->head) b->tail = NULL;
        free_frame(old);
        b->queued--;
    }
}

static void clear_audio_queue(Bridge *b) {
    while (b->ahead) { AudioFrame *n = b->ahead->next; free(b->ahead->pcm); free(b->ahead); b->ahead = n; }
    b->atail = NULL;
}

/* Convert one decoded audio frame to interleaved S16 and queue it. libdra
 * already outputs S16; swresample covers any other layout a future decoder
 * in this bridge might produce. */
static void queue_audio(Bridge *b) {
    AVFrame *src = b->frm;
    int channels = src->ch_layout.nb_channels;
    if (channels <= 0 || src->nb_samples <= 0 || src->sample_rate <= 0) return;
    /* Recreate the resampler when the stream's rate/layout/format changes (a DRA
     * channel switching 5.1 to stereo, say): converting with the first frame's
     * parameters produced garbage PCM labelled with the new format. */
    if (b->swr && (b->swr_rate != src->sample_rate || b->swr_channels != channels ||
                   b->swr_format != src->format)) {
        swr_free(&b->swr);
    }
    if (!b->swr) {
        if (swr_alloc_set_opts2(&b->swr, &src->ch_layout, AV_SAMPLE_FMT_S16, src->sample_rate,
                                &src->ch_layout, src->format, src->sample_rate, 0, NULL) < 0) return;
        if (swr_init(b->swr) < 0) { swr_free(&b->swr); return; }
        b->swr_rate = src->sample_rate;
        b->swr_channels = channels;
        b->swr_format = src->format;
    }
    int out_samples = swr_get_out_samples(b->swr, src->nb_samples);
    if (out_samples <= 0) return;
    AudioFrame *f = calloc(1, sizeof(AudioFrame));
    if (!f) return;
    f->pcm = malloc((size_t) out_samples * channels * 2);
    if (!f->pcm) { free(f); return; }
    uint8_t *dst[1] = {f->pcm};
    int got = swr_convert(b->swr, dst, out_samples, (const uint8_t **) src->data, src->nb_samples);
    if (got <= 0) { free(f->pcm); free(f); return; }
    f->sample_rate = src->sample_rate; f->channels = channels;
    f->bytes = got * channels * 2;
    f->next = NULL;
    if (b->atail) b->atail->next = f; else b->ahead = f;
    b->atail = f;
}

static void drain_audio(Bridge *b) {
    while (avcodec_receive_frame(b->ctx, b->frm) == 0) {
        queue_audio(b);
        av_frame_unref(b->frm);
    }
}

static void drain(Bridge *b) {
    while (avcodec_receive_frame(b->ctx, b->frm) == 0) {
        queue_decoded(b);
        av_frame_unref(b->frm);
    }
}
#endif /* HAVE_AVS_FFMPEG */

JNIEXPORT jlong JNICALL
Java_app_tiviate_player_TvAvsSoft_nativeCreate(JNIEnv *env, jclass clazz, jint kind, jint threads) {
    (void) env; (void) clazz; (void) kind; (void) threads;
#ifdef HAVE_AVS_FFMPEG
    if (kind != 0) return 0; /* AVS+ only; AVS2/AVS3 are hardware-only */
    const char *name = "cavs";
    const AVCodec *codec = avcodec_find_decoder_by_name(name);
    if (!codec) return 0;
    Bridge *b = calloc(1, sizeof(Bridge));
    if (!b) return 0;
    b->codec = codec;
    b->ctx = avcodec_alloc_context3(codec);
    b->pkt = av_packet_alloc(); b->frm = av_frame_alloc(); b->out = av_frame_alloc();
    if (!b->ctx || !b->pkt || !b->frm || !b->out) goto fail;
    /* cavs declares AV_CODEC_CAP_OTHER_THREADS only: its internal
     * threadpool parallelises, FFmpeg frame/slice threading is not
     * supported by this legacy decode callback. Ask for one FFmpeg
     * thread and no threading type, whatever the caller passed. */
    (void) threads;
    b->ctx->thread_count = 1;
    b->ctx->thread_type = 0;
    if (avcodec_open2(b->ctx, codec, NULL) < 0) goto fail;
    return (jlong) (intptr_t) b;
fail:
    if (b->ctx) avcodec_free_context(&b->ctx);
    av_packet_free(&b->pkt); av_frame_free(&b->frm); av_frame_free(&b->out);
    free(b);
    return 0;
#else
    return 0;
#endif
}

#ifdef HAVE_AVS_FFMPEG
/* Send one packet, draining on EAGAIN. Returns the send result. */
static int send_with_drain(Bridge *b) {
    for (int tries = 0; tries < 8; tries++) {
        int ret = avcodec_send_packet(b->ctx, b->pkt);
        if (ret != AVERROR(EAGAIN)) return ret;
        drain(b);
    }
    return AVERROR(EAGAIN);
}

/* Rebuild the codec context in place (same codec, fresh state). */
static int rebuild_context(Bridge *b) {
    AVCodecContext *ctx = avcodec_alloc_context3(b->codec);
    if (!ctx) return AVERROR(ENOMEM);
    ctx->thread_count = 1;
    ctx->thread_type = 0;
    if (avcodec_open2(ctx, b->codec, NULL) < 0) {
        avcodec_free_context(&ctx);
        return AVERROR(EINVAL);
    }
    avcodec_free_context(&b->ctx);
    b->ctx = ctx;
    clear_queue(b);
    return 0;
}
#endif

JNIEXPORT jint JNICALL
Java_app_tiviate_player_TvAvsSoft_nativeDecode(JNIEnv *env, jclass clazz, jlong handle,
                                               jbyteArray data, jlong ptsUs) {
    (void) clazz;
#ifdef HAVE_AVS_FFMPEG
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b || !data) return AVERROR(EINVAL);
    jsize len = (*env)->GetArrayLength(env, data);
    if (av_new_packet(b->pkt, len + AV_INPUT_BUFFER_PADDING_SIZE) < 0) return AVERROR(ENOMEM);
    (*env)->GetByteArrayRegion(env, data, 0, len, (jbyte *) b->pkt->data);
    memset(b->pkt->data + len, 0, AV_INPUT_BUFFER_PADDING_SIZE);
    b->pkt->size = len; b->pkt->pts = ptsUs; b->pkt->dts = ptsUs;
    int ret = send_with_drain(b);
    if (ret < 0 && ret != AVERROR(EAGAIN)) {
        /* The patched cavs decoder wedges on some inputs -- a width or
         * height change returns AVERROR_PATCHWELCOME for every keyframe
         * AU, and the old bridge silently dropped each one: sound and a
         * black screen with no error anywhere. Flush and retry the same
         * picture once; if the context is still refusing, rebuild it
         * fresh and retry, so a keyframe AU (sequence header included)
         * starts a clean decoder instead of erroring forever. */
        avcodec_flush_buffers(b->ctx);
        ret = send_with_drain(b);
        if (ret < 0 && ret != AVERROR(EAGAIN) && rebuild_context(b) == 0) {
            ret = send_with_drain(b);
        }
    }
    drain(b);
    av_packet_unref(b->pkt);
    return ret < 0 ? ret : 0;
#else
    (void) env; (void) handle; (void) data; (void) ptsUs;
    return -1;
#endif
}

JNIEXPORT void JNICALL
Java_app_tiviate_player_TvAvsSoft_nativeFlush(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
#ifdef HAVE_AVS_FFMPEG
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b) return;
    if (avcodec_send_packet(b->ctx, NULL) == 0) drain(b);
#else
    (void) handle;
#endif
}

JNIEXPORT void JNICALL
Java_app_tiviate_player_TvAvsSoft_nativeReset(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
#ifdef HAVE_AVS_FFMPEG
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b) return;
    avcodec_flush_buffers(b->ctx);
    clear_queue(b);
#else
    (void) handle;
#endif
}

JNIEXPORT jlong JNICALL
Java_app_tiviate_player_TvAvsSoft_nativePeek(JNIEnv *env, jclass clazz, jlong handle, jintArray meta) {
    (void) clazz;
#ifdef HAVE_AVS_FFMPEG
    Bridge *b = (Bridge *) (intptr_t) handle;
    /* INT64_MIN is the "no frame queued" sentinel; a frame's own PTS may be negative. */
    if (!b || !b->head) return (jlong) INT64_MIN;
    jint dims[2] = {b->head->width, b->head->height};
    (*env)->SetIntArrayRegion(env, meta, 0, 2, dims);
    return b->head->pts;
#else
    (void) env; (void) handle; (void) meta;
    return (jlong) INT64_MIN;
#endif
}

JNIEXPORT jlong JNICALL
Java_app_tiviate_player_TvAvsSoft_nativePoll(JNIEnv *env, jclass clazz, jlong handle,
                                             jobject yPlane, jobject uPlane, jobject vPlane) {
    (void) clazz;
#ifdef HAVE_AVS_FFMPEG
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b || !b->head) return (jlong) INT64_MIN;
    Frame *f = b->head;
    b->head = f->next; if (!b->head) b->tail = NULL;
    if (b->queued > 0) b->queued--;
    jobject planes[3] = {yPlane, uPlane, vPlane};
    unsigned char *src[3] = {f->y, f->u, f->v};
    int cw = (f->width + 1) / 2, ch = (f->height + 1) / 2;
    size_t sizes[3] = {(size_t) f->width * f->height, (size_t) cw * ch, (size_t) cw * ch};
    for (int p = 0; p < 3; p++) {
        void *dst = (*env)->GetDirectBufferAddress(env, planes[p]);
        jlong cap = (*env)->GetDirectBufferCapacity(env, planes[p]);
        if (dst && cap >= (jlong) sizes[p]) memcpy(dst, src[p], sizes[p]);
    }
    long long pts = f->pts;
    free_frame(f);
    return pts;
#else
    (void) env; (void) handle; (void) yPlane; (void) uPlane; (void) vPlane;
    return (jlong) INT64_MIN;
#endif
}

JNIEXPORT void JNICALL
Java_app_tiviate_player_TvAvsSoft_nativeDelete(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
#ifdef HAVE_AVS_FFMPEG
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b) return;
    clear_queue(b);
    if (b->sws) sws_freeContext(b->sws);
    avcodec_free_context(&b->ctx);
    av_packet_free(&b->pkt); av_frame_free(&b->frm); av_frame_free(&b->out);
    free(b);
#else
    (void) handle;
#endif
}

/* ---- DRA audio (TvDraSoft): FFmpeg libdra from the same community patch
 * as AVS+. Without the prefix these are stubs and the renderer never
 * claims DRA, exactly like the video bridge above. ---- */

JNIEXPORT jlong JNICALL
Java_app_tiviate_player_TvDraSoft_nativeCreate(JNIEnv *env, jclass clazz) {
    (void) env; (void) clazz;
#ifdef HAVE_AVS_FFMPEG
    const AVCodec *codec = avcodec_find_decoder_by_name("libdra");
    if (!codec) return 0;
    Bridge *b = calloc(1, sizeof(Bridge));
    if (!b) return 0;
    b->ctx = avcodec_alloc_context3(codec);
    b->pkt = av_packet_alloc(); b->frm = av_frame_alloc(); b->out = av_frame_alloc();
    if (!b->ctx || !b->pkt || !b->frm || !b->out) goto fail;
    b->ctx->thread_count = 1;
    if (avcodec_open2(b->ctx, codec, NULL) < 0) goto fail;
    return (jlong) (intptr_t) b;
fail:
    if (b->ctx) avcodec_free_context(&b->ctx);
    av_packet_free(&b->pkt); av_frame_free(&b->frm); av_frame_free(&b->out);
    free(b);
    return 0;
#else
    return 0;
#endif
}

JNIEXPORT jint JNICALL
Java_app_tiviate_player_TvDraSoft_nativeDecode(JNIEnv *env, jclass clazz, jlong handle,
                                               jbyteArray data, jlong ptsUs, jobject out,
                                               jintArray meta) {
    (void) clazz;
#ifdef HAVE_AVS_FFMPEG
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b) return 0;
    if (data) {
        jsize len = (*env)->GetArrayLength(env, data);
        if (av_new_packet(b->pkt, len + AV_INPUT_BUFFER_PADDING_SIZE) == 0) {
            (*env)->GetByteArrayRegion(env, data, 0, len, (jbyte *) b->pkt->data);
            memset(b->pkt->data + len, 0, AV_INPUT_BUFFER_PADDING_SIZE);
            b->pkt->size = len; b->pkt->pts = ptsUs; b->pkt->dts = ptsUs;
            /* libdra's decode callback may first return a frame buffered from
             * the previous packet without consuming this one; drain and
             * resend instead of dropping the frame. */
            for (int tries = 0; tries < 8; tries++) {
                int ret = avcodec_send_packet(b->ctx, b->pkt);
                if (ret == 0) break;
                if (ret != AVERROR(EAGAIN)) break;
                drain_audio(b);
            }
            av_packet_unref(b->pkt);
        }
    } else {
        avcodec_send_packet(b->ctx, NULL); /* flush */
    }
    drain_audio(b);
    if (!b->ahead) return 0;
    AudioFrame *f = b->ahead;
    b->ahead = f->next; if (!b->ahead) b->atail = NULL;
    void *dst = (*env)->GetDirectBufferAddress(env, out);
    jlong cap = (*env)->GetDirectBufferCapacity(env, out);
    int bytes = f->bytes;
    if (!dst || cap < bytes) bytes = 0;
    else memcpy(dst, f->pcm, bytes);
    jint m[2] = {f->sample_rate, f->channels};
    (*env)->SetIntArrayRegion(env, meta, 0, 2, m);
    free(f->pcm); free(f);
    return bytes;
#else
    (void) env; (void) handle; (void) data; (void) ptsUs; (void) out; (void) meta;
    return 0;
#endif
}

JNIEXPORT void JNICALL
Java_app_tiviate_player_TvDraSoft_nativeReset(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
#ifdef HAVE_AVS_FFMPEG
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b) return;
    avcodec_flush_buffers(b->ctx);
    clear_audio_queue(b);
#else
    (void) handle;
#endif
}

JNIEXPORT void JNICALL
Java_app_tiviate_player_TvDraSoft_nativeDelete(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
#ifdef HAVE_AVS_FFMPEG
    Bridge *b = (Bridge *) (intptr_t) handle;
    if (!b) return;
    clear_audio_queue(b);
    if (b->swr) swr_free(&b->swr);
    avcodec_free_context(&b->ctx);
    av_packet_free(&b->pkt); av_frame_free(&b->frm); av_frame_free(&b->out);
    free(b);
#else
    (void) handle;
#endif
}

/* ---- Rendering a decoded YUV420P frame into the player's Surface ----
 * PlayerView here is a plain SurfaceView, so DecoderVideoRenderer runs in
 * SURFACE_YUV mode and hands every frame to renderOutputBufferToSurface.
 * That was a no-op on the Kotlin side: pictures were decoded, timed and
 * swallowed -- black screen with sound on every AVS+ channel carried by
 * the software decoder. Write the frame into the ANativeWindow as YV12
 * (the display compositor converts to RGB, like libvpx's native path);
 * if the window only offers an RGB format, convert BT.601 limited range
 * in place. Compiled in stub builds too: rendering needs no FFmpeg. */

static int clamp255(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }

/* Copy one plane, nearest-neighbour scaling when sizes differ. */
static void copy_plane(unsigned char *dst, int dst_stride, int dst_w, int dst_h,
                       const unsigned char *src, int src_stride, int src_w, int src_h) {
    for (int row = 0; row < dst_h; row++) {
        const unsigned char *s = src + (size_t) (row * src_h / dst_h) * src_stride;
        unsigned char *d = dst + (size_t) row * dst_stride;
        if (dst_w == src_w) {
            memcpy(d, s, dst_w);
        } else {
            for (int col = 0; col < dst_w; col++) d[col] = s[col * src_w / dst_w];
        }
    }
}

JNIEXPORT jboolean JNICALL
Java_app_tiviate_player_TvAvsSoft_nativeRenderToSurface(
        JNIEnv *env, jclass clazz, jobject surface,
        jobject yPlane, jobject uPlane, jobject vPlane,
        jint width, jint height, jint yStride, jint uvStride) {
    (void) clazz;
    if (!surface || width <= 0 || height <= 0) return JNI_FALSE;
    const unsigned char *y = (*env)->GetDirectBufferAddress(env, yPlane);
    const unsigned char *u = (*env)->GetDirectBufferAddress(env, uPlane);
    const unsigned char *v = (*env)->GetDirectBufferAddress(env, vPlane);
    if (!y || !u || !v) return JNI_FALSE;
    if (yStride < width) yStride = width;
    int cw = (width + 1) / 2, ch = (height + 1) / 2;
    if (uvStride < cw) uvStride = cw;

    ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
    if (!window) return JNI_FALSE;
    /* Buffers at the stream's own size in YV12; the compositor scales to
     * the view and converts colour. Same geometry every frame is a no-op
     * in the window system, so asking each time is cheap and keeps a
     * channel switch to a different size correct. */
    ANativeWindow_setBuffersGeometry(window, width, height, WINDOW_FORMAT_YV12);
    ANativeWindow_Buffer buf;
    memset(&buf, 0, sizeof(buf));
    if (ANativeWindow_lock(window, &buf, NULL) != 0 || !buf.bits) {
        ANativeWindow_release(window);
        return JNI_FALSE;
    }
    int ok = 0;
    if (buf.format == WINDOW_FORMAT_YV12) {
        unsigned char *bits = (unsigned char *) buf.bits;
        int cstride = (buf.stride / 2 + 15) & ~15; /* YV12 chroma stride is 16-aligned */
        unsigned char *v_dst = bits + (size_t) buf.stride * buf.height;
        unsigned char *u_dst = v_dst + (size_t) cstride * (buf.height / 2);
        copy_plane(bits, buf.stride, buf.width, buf.height, y, yStride, width, height);
        /* YV12 plane order is Y, V, U. */
        copy_plane(v_dst, cstride, buf.width / 2, buf.height / 2, v, uvStride, cw, ch);
        copy_plane(u_dst, cstride, buf.width / 2, buf.height / 2, u, uvStride, cw, ch);
        ok = 1;
    } else if (buf.format == WINDOW_FORMAT_RGBA_8888 || buf.format == WINDOW_FORMAT_RGBX_8888 ||
               buf.format == WINDOW_FORMAT_BGRA_8888) {
        int bgra = buf.format == WINDOW_FORMAT_BGRA_8888;
        for (int row = 0; row < buf.height; row++) {
            int srow = row * height / buf.height;
            const unsigned char *yrow = y + (size_t) srow * yStride;
            const unsigned char *urow = u + (size_t) (srow / 2) * uvStride;
            const unsigned char *vrow = v + (size_t) (srow / 2) * uvStride;
            unsigned char *d = (unsigned char *) buf.bits + (size_t) row * buf.stride * 4;
            for (int col = 0; col < buf.width; col++) {
                int scol = col * width / buf.width;
                int yy = (yrow[scol] - 16) * 76309;
                int uu = urow[scol / 2] - 128;
                int vv = vrow[scol / 2] - 128;
                int r = clamp255((yy + 104597 * vv) >> 16);
                int g = clamp255((yy - 25675 * uu - 53279 * vv) >> 16);
                int b = clamp255((yy + 132201 * uu) >> 16);
                d[col * 4 + (bgra ? 2 : 0)] = (unsigned char) r;
                d[col * 4 + 1] = (unsigned char) g;
                d[col * 4 + (bgra ? 0 : 2)] = (unsigned char) b;
                d[col * 4 + 3] = 255;
            }
        }
        ok = 1;
    }
    ANativeWindow_unlockAndPost(window);
    ANativeWindow_release(window);
    return ok ? JNI_TRUE : JNI_FALSE;
}
