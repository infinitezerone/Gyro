#include <dlfcn.h>
#include <errno.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/dict.h>
#include <libavutil/error.h>
#include <libavutil/frame.h>
#include <libavutil/mathematics.h>
#include <libavutil/mem.h>
#include <libavutil/opt.h>
#include <libavutil/samplefmt.h>
#include <libswresample/swresample.h>

#define GYRO_TARGET_SAMPLE_RATE 16000
#define GYRO_AVIO_BUF_SIZE 32768

typedef struct {
    int loaded;
    char init_err[256];

    unsigned (*avformat_version)(void);
    unsigned (*avcodec_version)(void);
    unsigned (*avutil_version)(void);
    unsigned (*swresample_version)(void);

    AVFormatContext *(*avformat_alloc_context)(void);
    int (*avformat_open_input)(AVFormatContext **ps, const char *url, const AVInputFormat *fmt, AVDictionary **options);
    int (*avformat_find_stream_info)(AVFormatContext *ic, AVDictionary **options);
    int (*av_find_best_stream)(AVFormatContext *ic, enum AVMediaType type, int wanted_stream_nb, int related_stream, const AVCodec **decoder_ret, int flags);
    int (*av_read_frame)(AVFormatContext *s, AVPacket *pkt);
    int (*av_seek_frame)(AVFormatContext *s, int stream_index, int64_t timestamp, int flags);
    void (*avformat_close_input)(AVFormatContext **s);
    void (*avformat_free_context)(AVFormatContext *s);

    AVIOContext *(*avio_alloc_context)(
        unsigned char *buffer,
        int buffer_size,
        int write_flag,
        void *opaque,
        int (*read_packet)(void *opaque, uint8_t *buf, int buf_size),
        int (*write_packet)(void *opaque, const uint8_t *buf, int buf_size),
        int64_t (*seek)(void *opaque, int64_t offset, int whence));
    void (*avio_context_free)(AVIOContext **s);

    const AVCodec *(*avcodec_find_decoder)(enum AVCodecID id);
    const AVCodec *(*avcodec_find_decoder_by_name)(const char *name);
    AVCodecParameters *(*avcodec_parameters_alloc)(void);
    int (*avcodec_parameters_copy)(AVCodecParameters *dst, const AVCodecParameters *src);
    void (*avcodec_parameters_free)(AVCodecParameters **par);
    AVCodecContext *(*avcodec_alloc_context3)(const AVCodec *codec);
    int (*avcodec_parameters_to_context)(AVCodecContext *codec, const AVCodecParameters *par);
    int (*avcodec_open2)(AVCodecContext *avctx, const AVCodec *codec, AVDictionary **options);
    int (*avcodec_send_packet)(AVCodecContext *avctx, const AVPacket *avpkt);
    int (*avcodec_receive_frame)(AVCodecContext *avctx, AVFrame *frame);
    void (*avcodec_flush_buffers)(AVCodecContext *avctx);
    void (*avcodec_free_context)(AVCodecContext **avctx);

    AVPacket *(*av_packet_alloc)(void);
    void (*av_packet_free)(AVPacket **pkt);
    void (*av_packet_unref)(AVPacket *pkt);

    AVFrame *(*av_frame_alloc)(void);
    void (*av_frame_free)(AVFrame **frame);
    void (*av_frame_unref)(AVFrame *frame);

    int (*av_dict_set)(AVDictionary **pm, const char *key, const char *value, int flags);
    void (*av_dict_free)(AVDictionary **m);

    void *(*av_malloc)(size_t size);
    void (*av_free)(void *ptr);
    int (*av_strerror)(int errnum, char *errbuf, size_t errbuf_size);
    int64_t (*av_rescale_q)(int64_t a, AVRational bq, AVRational cq);
    void (*av_channel_layout_default)(AVChannelLayout *ch_layout, int nb_channels);
    void (*av_channel_layout_uninit)(AVChannelLayout *channel_layout);
    int (*av_channel_layout_copy)(AVChannelLayout *dst, const AVChannelLayout *src);
    int (*av_channel_layout_index_from_channel)(const AVChannelLayout *channel_layout, enum AVChannel channel);

    int (*swr_alloc_set_opts2)(
        struct SwrContext **ps,
        const AVChannelLayout *out_ch_layout,
        enum AVSampleFormat out_sample_fmt,
        int out_sample_rate,
        const AVChannelLayout *in_ch_layout,
        enum AVSampleFormat in_sample_fmt,
        int in_sample_rate,
        int log_offset,
        void *log_ctx);
    int (*swr_init)(struct SwrContext *s);
    int (*swr_convert)(struct SwrContext *s, uint8_t * const *out, int out_count, const uint8_t * const *in, int in_count);
    int (*swr_get_out_samples)(struct SwrContext *s, int in_samples);
    int (*swr_set_matrix)(struct SwrContext *s, const double *matrix, int stride);
    void (*swr_free)(struct SwrContext **s);
} FfmpegApi;

static FfmpegApi g_ff;
static pthread_once_t g_ff_once = PTHREAD_ONCE_INIT;

static void set_err(char *err_buf, size_t err_cap, const char *msg) {
    if (err_buf && err_cap > 0) {
        snprintf(err_buf, err_cap, "%s", msg ? msg : "unknown error");
    }
}

static void set_av_err(char *err_buf, size_t err_cap, const char *prefix, int code) {
    char av_msg[128] = {0};
    if (g_ff.av_strerror) {
        g_ff.av_strerror(code, av_msg, sizeof(av_msg));
    } else {
        snprintf(av_msg, sizeof(av_msg), "err=%d", code);
    }
    if (err_buf && err_cap > 0) {
        snprintf(err_buf, err_cap, "%s: %s (%d)", prefix, av_msg, code);
    }
}

#define LOAD_SYM(lib, field)                                                       \
    do {                                                                           \
        g_ff.field = dlsym((lib), #field);                                         \
        if (!g_ff.field) {                                                         \
            snprintf(g_ff.init_err, sizeof(g_ff.init_err),                         \
                     "missing FFmpeg symbol: %s", #field);                         \
            return;                                                                \
        }                                                                          \
    } while (0)

static void init_ffmpeg_api(void) {
    void *avutil = dlopen("libavutil.so", RTLD_NOW | RTLD_LOCAL);
    void *swr = dlopen("libswresample.so", RTLD_NOW | RTLD_LOCAL);
    void *avcodec = dlopen("libavcodec.so", RTLD_NOW | RTLD_LOCAL);
    void *avformat = dlopen("libavformat.so", RTLD_NOW | RTLD_LOCAL);
    if (!avutil || !swr || !avcodec || !avformat) {
        snprintf(g_ff.init_err, sizeof(g_ff.init_err),
                 "dlopen FFmpeg failed: %s", dlerror());
        return;
    }

    LOAD_SYM(avformat, avformat_version);
    LOAD_SYM(avcodec, avcodec_version);
    LOAD_SYM(avutil, avutil_version);
    LOAD_SYM(swr, swresample_version);

    if ((g_ff.avformat_version() >> 16) != LIBAVFORMAT_VERSION_MAJOR ||
        (g_ff.avcodec_version() >> 16) != LIBAVCODEC_VERSION_MAJOR ||
        (g_ff.avutil_version() >> 16) != LIBAVUTIL_VERSION_MAJOR ||
        (g_ff.swresample_version() >> 16) != LIBSWRESAMPLE_VERSION_MAJOR) {
        snprintf(g_ff.init_err, sizeof(g_ff.init_err),
                 "FFmpeg ABI mismatch: runtime=(%u,%u,%u,%u) headers=(%u,%u,%u,%u)",
                 g_ff.avformat_version() >> 16,
                 g_ff.avcodec_version() >> 16,
                 g_ff.avutil_version() >> 16,
                 g_ff.swresample_version() >> 16,
                 (unsigned)LIBAVFORMAT_VERSION_MAJOR,
                 (unsigned)LIBAVCODEC_VERSION_MAJOR,
                 (unsigned)LIBAVUTIL_VERSION_MAJOR,
                 (unsigned)LIBSWRESAMPLE_VERSION_MAJOR);
        return;
    }

    LOAD_SYM(avformat, avformat_alloc_context);
    LOAD_SYM(avformat, avformat_open_input);
    LOAD_SYM(avformat, avformat_find_stream_info);
    LOAD_SYM(avformat, av_find_best_stream);
    LOAD_SYM(avformat, av_read_frame);
    LOAD_SYM(avformat, av_seek_frame);
    LOAD_SYM(avformat, avformat_close_input);
    LOAD_SYM(avformat, avformat_free_context);
    LOAD_SYM(avformat, avio_alloc_context);
    LOAD_SYM(avformat, avio_context_free);

    LOAD_SYM(avcodec, avcodec_find_decoder);
    LOAD_SYM(avcodec, avcodec_alloc_context3);
    LOAD_SYM(avcodec, avcodec_parameters_to_context);
    LOAD_SYM(avcodec, avcodec_open2);
    LOAD_SYM(avcodec, avcodec_send_packet);
    LOAD_SYM(avcodec, avcodec_receive_frame);
    LOAD_SYM(avcodec, avcodec_flush_buffers);
    LOAD_SYM(avcodec, avcodec_free_context);
    LOAD_SYM(avcodec, av_packet_alloc);
    LOAD_SYM(avcodec, av_packet_free);
    LOAD_SYM(avcodec, av_packet_unref);

    LOAD_SYM(avutil, av_frame_alloc);
    LOAD_SYM(avutil, av_frame_free);
    LOAD_SYM(avutil, av_frame_unref);
    LOAD_SYM(avutil, av_dict_set);
    LOAD_SYM(avutil, av_dict_free);
    LOAD_SYM(avutil, av_malloc);
    LOAD_SYM(avutil, av_free);
    LOAD_SYM(avutil, av_strerror);
    LOAD_SYM(avutil, av_rescale_q);
    LOAD_SYM(avutil, av_channel_layout_default);
    LOAD_SYM(avutil, av_channel_layout_uninit);
    LOAD_SYM(avutil, av_channel_layout_copy);

    LOAD_SYM(swr, swr_alloc_set_opts2);
    LOAD_SYM(swr, swr_init);
    LOAD_SYM(swr, swr_convert);
    LOAD_SYM(swr, swr_get_out_samples);
    LOAD_SYM(swr, swr_free);

    g_ff.av_channel_layout_index_from_channel = dlsym(avutil, "av_channel_layout_index_from_channel");
    g_ff.swr_set_matrix = dlsym(swr, "swr_set_matrix");
    g_ff.avcodec_find_decoder_by_name = dlsym(avcodec, "avcodec_find_decoder_by_name");
    g_ff.avcodec_parameters_alloc = dlsym(avcodec, "avcodec_parameters_alloc");
    g_ff.avcodec_parameters_copy = dlsym(avcodec, "avcodec_parameters_copy");
    g_ff.avcodec_parameters_free = dlsym(avcodec, "avcodec_parameters_free");

    g_ff.loaded = 1;
}

static void apply_dialogue_downmix_matrix(
    struct SwrContext *swr_ctx,
    const AVChannelLayout *in_layout
) {
    if (!swr_ctx || !in_layout || !g_ff.av_channel_layout_index_from_channel || !g_ff.swr_set_matrix) {
        return;
    }
    int nb = in_layout->nb_channels;
    if (nb < 3 || nb > 16) return;

    int fc_idx = g_ff.av_channel_layout_index_from_channel(in_layout, AV_CHAN_FRONT_CENTER);
    if (fc_idx < 0 || fc_idx >= nb) return;

    double weights[16];
    for (int i = 0; i < nb; i++) {
        weights[i] = 0.15;
    }
    weights[fc_idx] = 1.0;

    int fl = g_ff.av_channel_layout_index_from_channel(in_layout, AV_CHAN_FRONT_LEFT);
    if (fl >= 0 && fl < nb) weights[fl] = 0.35;

    int fr = g_ff.av_channel_layout_index_from_channel(in_layout, AV_CHAN_FRONT_RIGHT);
    if (fr >= 0 && fr < nb) weights[fr] = 0.35;

    int lfe = g_ff.av_channel_layout_index_from_channel(in_layout, AV_CHAN_LOW_FREQUENCY);
    if (lfe >= 0 && lfe < nb) weights[lfe] = 0.0;

    int lfe2 = g_ff.av_channel_layout_index_from_channel(in_layout, AV_CHAN_LOW_FREQUENCY_2);
    if (lfe2 >= 0 && lfe2 < nb) weights[lfe2] = 0.0;

    double sum = 0.0;
    for (int i = 0; i < nb; i++) {
        sum += weights[i];
    }
    if (sum > 0.0) {
        for (int i = 0; i < nb; i++) {
            weights[i] /= sum;
        }
    }
    (void)g_ff.swr_set_matrix(swr_ctx, weights, nb);
}

/* ---------- Demuxer Audio Packet Tap Codec Helpers ---------- */

void *gyro_tap_clone_codecpar(const void *src_ptr) {
    pthread_once(&g_ff_once, init_ffmpeg_api);
    if (!g_ff.loaded || !src_ptr || !g_ff.avcodec_parameters_alloc ||
        !g_ff.avcodec_parameters_copy || !g_ff.avcodec_parameters_free) {
        return NULL;
    }
    const AVCodecParameters *src = (const AVCodecParameters *)src_ptr;
    AVCodecParameters *dst = g_ff.avcodec_parameters_alloc();
    if (!dst) {
        return NULL;
    }
    if (g_ff.avcodec_parameters_copy(dst, src) < 0) {
        g_ff.avcodec_parameters_free(&dst);
        return NULL;
    }
    return dst;
}

void gyro_tap_free_codecpar(void *par_ptr) {
    if (!par_ptr || !g_ff.avcodec_parameters_free) {
        return;
    }
    AVCodecParameters *par = (AVCodecParameters *)par_ptr;
    g_ff.avcodec_parameters_free(&par);
}

typedef struct GyroTapDecoder {
    AVCodecContext *dec_ctx;
    struct SwrContext *swr_ctx;
    AVPacket *pkt;
    AVFrame *frame;

    enum AVSampleFormat swr_in_fmt;
    int swr_in_rate;
    int swr_in_channels;

    int16_t *pcm_buf;
    int pcm_cap;
    int pcm_len;
    int pcm_head;
    int64_t pcm_start_ms;
    int64_t next_expected_ms;

    uint8_t *pkt_scratch;
    size_t pkt_scratch_cap;
} GyroTapDecoder;

static int tap_ensure_pcm_capacity(GyroTapDecoder *d, int needed_samples) {
    if (d->pcm_head > 0) {
        int remaining = d->pcm_len - d->pcm_head;
        if (remaining > 0) {
            memmove(d->pcm_buf, d->pcm_buf + d->pcm_head, (size_t)remaining * sizeof(int16_t));
        }
        d->pcm_len = remaining;
        d->pcm_head = 0;
    }
    if (d->pcm_len + needed_samples <= d->pcm_cap) return 0;
    int new_cap = d->pcm_cap > 0 ? d->pcm_cap : 16384;
    while (new_cap < d->pcm_len + needed_samples) {
        new_cap *= 2;
    }
    int16_t *next = (int16_t *)realloc(d->pcm_buf, (size_t)new_cap * sizeof(int16_t));
    if (!next) return AVERROR(ENOMEM);
    d->pcm_buf = next;
    d->pcm_cap = new_cap;
    return 0;
}

static int tap_ensure_swr(GyroTapDecoder *d, const AVFrame *frame, char *err_buf, size_t err_cap) {
    enum AVSampleFormat fmt = (enum AVSampleFormat)frame->format;
    int rate = frame->sample_rate > 0 ? frame->sample_rate : GYRO_TARGET_SAMPLE_RATE;
    int ch = frame->ch_layout.nb_channels > 0 ? frame->ch_layout.nb_channels : 2;
    if (d->swr_ctx && d->swr_in_fmt == fmt && d->swr_in_rate == rate && d->swr_in_channels == ch) {
        return 0;
    }
    if (d->swr_ctx) {
        g_ff.swr_free(&d->swr_ctx);
    }
    AVChannelLayout in_layout = {0};
    if (frame->ch_layout.nb_channels > 0) {
        g_ff.av_channel_layout_copy(&in_layout, &frame->ch_layout);
    } else {
        g_ff.av_channel_layout_default(&in_layout, ch);
    }
    AVChannelLayout out_layout = AV_CHANNEL_LAYOUT_MONO;
    int rc = g_ff.swr_alloc_set_opts2(
        &d->swr_ctx,
        &out_layout,
        AV_SAMPLE_FMT_S16,
        GYRO_TARGET_SAMPLE_RATE,
        &in_layout,
        fmt,
        rate,
        0,
        NULL);
    if (rc < 0 || !d->swr_ctx) {
        g_ff.av_channel_layout_uninit(&in_layout);
        set_av_err(err_buf, err_cap, "tap swr_alloc_set_opts2", rc);
        return -1;
    }
    apply_dialogue_downmix_matrix(d->swr_ctx, &in_layout);
    g_ff.av_channel_layout_uninit(&in_layout);
    rc = g_ff.swr_init(d->swr_ctx);
    if (rc < 0) {
        g_ff.swr_free(&d->swr_ctx);
        set_av_err(err_buf, err_cap, "tap swr_init", rc);
        return -1;
    }
    d->swr_in_fmt = fmt;
    d->swr_in_rate = rate;
    d->swr_in_channels = ch;
    return 0;
}

static void tap_append_resampled(
    GyroTapDecoder *d,
    const uint8_t * const *in_data,
    int in_samples,
    int64_t frame_pts_ms
) {
    if (!d->swr_ctx) return;
    int max_out = g_ff.swr_get_out_samples(d->swr_ctx, in_samples);
    if (max_out <= 0) return;
    if (tap_ensure_pcm_capacity(d, max_out) < 0) return;
    uint8_t *out_ptr = (uint8_t *)(d->pcm_buf + d->pcm_len);
    int converted = g_ff.swr_convert(d->swr_ctx, &out_ptr, max_out, in_data, in_samples);
    if (converted <= 0) return;
    if (d->pcm_len == d->pcm_head) {
        d->pcm_start_ms = frame_pts_ms;
    }
    d->pcm_len += converted;
    d->next_expected_ms = d->pcm_start_ms +
        ((int64_t)(d->pcm_len - d->pcm_head) * 1000LL) / GYRO_TARGET_SAMPLE_RATE;
}

static int tap_drain_pcm_internal(
    GyroTapDecoder *d,
    int16_t *out_buf,
    int max_samples,
    int64_t *out_start_ms,
    int64_t *out_end_ms
) {
    int avail = d->pcm_len - d->pcm_head;
    if (avail <= 0) return 0;
    int to_copy = avail < max_samples ? avail : max_samples;
    memcpy(out_buf, d->pcm_buf + d->pcm_head, (size_t)to_copy * sizeof(int16_t));
    int64_t start_ms = d->pcm_start_ms;
    int64_t dur_ms = ((int64_t)to_copy * 1000LL) / GYRO_TARGET_SAMPLE_RATE;
    if (out_start_ms) *out_start_ms = start_ms;
    if (out_end_ms) *out_end_ms = start_ms + (dur_ms > 0 ? dur_ms : 1);
    d->pcm_head += to_copy;
    d->pcm_start_ms += dur_ms;
    if (d->pcm_head >= d->pcm_len) {
        d->pcm_head = 0;
        d->pcm_len = 0;
    }
    return to_copy;
}

void gyro_tap_dec_destroy(void *dec_ptr) {
    GyroTapDecoder *d = (GyroTapDecoder *)dec_ptr;
    if (!d) return;
    if (d->pkt) g_ff.av_packet_free(&d->pkt);
    if (d->frame) g_ff.av_frame_free(&d->frame);
    if (d->swr_ctx) g_ff.swr_free(&d->swr_ctx);
    if (d->dec_ctx) g_ff.avcodec_free_context(&d->dec_ctx);
    if (d->pkt_scratch) g_ff.av_free(d->pkt_scratch);
    free(d->pcm_buf);
    free(d);
}

void *gyro_tap_dec_create(
    int codec_id,
    const char *codec_name,
    const void *lav_codecpar_ptr,
    const uint8_t *extradata,
    int extradata_size,
    int sample_rate,
    int channels,
    int block_align,
    char *err_buf,
    size_t err_cap
) {
    pthread_once(&g_ff_once, init_ffmpeg_api);
    if (!g_ff.loaded) {
        set_err(err_buf, err_cap, g_ff.init_err);
        return NULL;
    }

    const AVCodecParameters *par = (const AVCodecParameters *)lav_codecpar_ptr;
    enum AVCodecID resolved_id = (codec_id > 0)
        ? (enum AVCodecID)codec_id
        : (par ? par->codec_id : AV_CODEC_ID_NONE);

    const AVCodec *codec = NULL;
    if (resolved_id != AV_CODEC_ID_NONE) {
        codec = g_ff.avcodec_find_decoder(resolved_id);
    }
    if (!codec && codec_name && codec_name[0] != '\0' && g_ff.avcodec_find_decoder_by_name) {
        codec = g_ff.avcodec_find_decoder_by_name(codec_name);
    }
    if (!codec) {
        set_err(err_buf, err_cap, "tap audio decoder not found");
        return NULL;
    }

    GyroTapDecoder *d = (GyroTapDecoder *)calloc(1, sizeof(GyroTapDecoder));
    if (!d) {
        set_err(err_buf, err_cap, "oom allocating tap decoder");
        return NULL;
    }
    d->swr_in_fmt = AV_SAMPLE_FMT_NONE;
    d->dec_ctx = g_ff.avcodec_alloc_context3(codec);
    d->pkt = g_ff.av_packet_alloc();
    d->frame = g_ff.av_frame_alloc();
    if (!d->dec_ctx || !d->pkt || !d->frame) {
        set_err(err_buf, err_cap, "failed to allocate tap decoder contexts");
        gyro_tap_dec_destroy(d);
        return NULL;
    }

    if (par) {
        int rc = g_ff.avcodec_parameters_to_context(d->dec_ctx, par);
        if (rc < 0) {
            set_av_err(err_buf, err_cap, "tap avcodec_parameters_to_context", rc);
            gyro_tap_dec_destroy(d);
            return NULL;
        }
    } else {
        if (sample_rate > 0) {
            d->dec_ctx->sample_rate = sample_rate;
        }
        if (channels > 0) {
            g_ff.av_channel_layout_default(&d->dec_ctx->ch_layout, channels);
        }
        if (block_align > 0) {
            d->dec_ctx->block_align = block_align;
        }
        if (extradata && extradata_size > 0) {
            uint8_t *copy = (uint8_t *)g_ff.av_malloc(
                (size_t)extradata_size + AV_INPUT_BUFFER_PADDING_SIZE);
            if (!copy) {
                set_err(err_buf, err_cap, "oom allocating tap extradata");
                gyro_tap_dec_destroy(d);
                return NULL;
            }
            memcpy(copy, extradata, (size_t)extradata_size);
            memset(copy + extradata_size, 0, AV_INPUT_BUFFER_PADDING_SIZE);
            d->dec_ctx->extradata = copy;
            d->dec_ctx->extradata_size = extradata_size;
        }
    }

    d->dec_ctx->pkt_timebase = (AVRational){1, 1000000};
    int rc = g_ff.avcodec_open2(d->dec_ctx, codec, NULL);
    if (rc < 0) {
        set_av_err(err_buf, err_cap, "tap avcodec_open2", rc);
        gyro_tap_dec_destroy(d);
        return NULL;
    }
    return d;
}

int gyro_tap_dec_drain_pcm(
    void *dec_ptr,
    int16_t *out_buf,
    int max_samples,
    int64_t *out_start_ms,
    int64_t *out_end_ms
) {
    GyroTapDecoder *d = (GyroTapDecoder *)dec_ptr;
    if (!d || !out_buf || max_samples <= 0) return 0;
    return tap_drain_pcm_internal(d, out_buf, max_samples, out_start_ms, out_end_ms);
}

int gyro_tap_dec_decode(
    void *dec_ptr,
    const uint8_t *data,
    size_t size,
    double pts_sec,
    double duration_sec,
    int16_t *out_buf,
    int max_samples,
    int64_t *out_start_ms,
    int64_t *out_end_ms,
    char *err_buf,
    size_t err_cap
) {
    GyroTapDecoder *d = (GyroTapDecoder *)dec_ptr;
    if (!d || !out_buf || max_samples <= 0) {
        set_err(err_buf, err_cap, "invalid tap decode args");
        return -1;
    }

    if (data && size > 0) {
        size_t needed = size + AV_INPUT_BUFFER_PADDING_SIZE;
        if (needed > d->pkt_scratch_cap) {
            size_t new_cap = needed < 4096 ? 4096 : needed;
            uint8_t *next_buf = (uint8_t *)g_ff.av_malloc(new_cap);
            if (!next_buf) {
                set_err(err_buf, err_cap, "oom allocating tap packet");
                return -1;
            }
            if (d->pkt_scratch) {
                g_ff.av_free(d->pkt_scratch);
            }
            d->pkt_scratch = next_buf;
            d->pkt_scratch_cap = new_cap;
        }
        memcpy(d->pkt_scratch, data, size);
        memset(d->pkt_scratch + size, 0, AV_INPUT_BUFFER_PADDING_SIZE);
        g_ff.av_packet_unref(d->pkt);
        d->pkt->data = d->pkt_scratch;
        d->pkt->size = (int)size;
        d->pkt->pts = (pts_sec == pts_sec && pts_sec >= 0.0)
            ? (int64_t)(pts_sec * 1000000.0)
            : AV_NOPTS_VALUE;
        d->pkt->dts = d->pkt->pts;
        d->pkt->duration = (duration_sec == duration_sec && duration_sec > 0.0)
            ? (int64_t)(duration_sec * 1000000.0)
            : 0;

        int send_rc = g_ff.avcodec_send_packet(d->dec_ctx, d->pkt);
        /* pkt_scratch is owned by GyroTapDecoder and reused across packets. */
        d->pkt->data = NULL;
        d->pkt->size = 0;
        if (send_rc < 0 && send_rc != AVERROR(EAGAIN)) {
            set_av_err(err_buf, err_cap, "tap avcodec_send_packet", send_rc);
            return -1;
        }
    } else {
        (void)g_ff.avcodec_send_packet(d->dec_ctx, NULL);
    }

    AVRational us_tb = {1, 1000000};
    AVRational ms_tb = {1, 1000};
    for (;;) {
        int recv_rc = g_ff.avcodec_receive_frame(d->dec_ctx, d->frame);
        if (recv_rc == 0) {
            if (tap_ensure_swr(d, d->frame, err_buf, err_cap) < 0) {
                g_ff.av_frame_unref(d->frame);
                return -1;
            }
            int64_t pts = d->frame->best_effort_timestamp;
            int64_t pts_ms = (pts != AV_NOPTS_VALUE)
                ? g_ff.av_rescale_q(pts, us_tb, ms_tb)
                : d->next_expected_ms;
            if (pts_ms < 0) pts_ms = 0;
            tap_append_resampled(
                d, (const uint8_t * const *)d->frame->extended_data, d->frame->nb_samples, pts_ms);
            g_ff.av_frame_unref(d->frame);
            continue;
        }
        if (recv_rc == AVERROR_EOF) {
            tap_append_resampled(d, NULL, 0, d->next_expected_ms);
            break;
        }
        if (recv_rc == AVERROR(EAGAIN)) {
            break;
        }
        set_av_err(err_buf, err_cap, "tap avcodec_receive_frame", recv_rc);
        return -1;
    }

    return tap_drain_pcm_internal(d, out_buf, max_samples, out_start_ms, out_end_ms);
}

void gyro_tap_dec_flush(void *dec_ptr) {
    GyroTapDecoder *d = (GyroTapDecoder *)dec_ptr;
    if (!d) return;
    if (d->dec_ctx) {
        g_ff.avcodec_flush_buffers(d->dec_ctx);
    }
    if (d->swr_ctx) {
        g_ff.swr_init(d->swr_ctx);
    }
    d->pcm_head = 0;
    d->pcm_len = 0;
    d->pcm_start_ms = 0;
    d->next_expected_ms = 0;
}
