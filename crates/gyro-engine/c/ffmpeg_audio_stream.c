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
#include <libavutil/pixfmt.h>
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
    int (*avcodec_decode_subtitle2)(AVCodecContext *avctx, AVSubtitle *sub, int *got_sub_ptr, const AVPacket *avpkt);
    void (*avsubtitle_free)(AVSubtitle *sub);

    AVPacket *(*av_packet_alloc)(void);
    void (*av_packet_free)(AVPacket **pkt);
    void (*av_packet_unref)(AVPacket *pkt);

    AVFrame *(*av_frame_alloc)(void);
    void (*av_frame_free)(AVFrame **frame);
    void (*av_frame_unref)(AVFrame *frame);

    int (*av_dict_set)(AVDictionary **pm, const char *key, const char *value, int flags);
    AVDictionaryEntry *(*av_dict_get)(const AVDictionary *m, const char *key, const AVDictionaryEntry *prev, int flags);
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
    LOAD_SYM(avcodec, avcodec_decode_subtitle2);
    LOAD_SYM(avcodec, avsubtitle_free);
    LOAD_SYM(avcodec, av_packet_alloc);
    LOAD_SYM(avcodec, av_packet_free);
    LOAD_SYM(avcodec, av_packet_unref);

    LOAD_SYM(avutil, av_frame_alloc);
    LOAD_SYM(avutil, av_frame_free);
    LOAD_SYM(avutil, av_frame_unref);
    LOAD_SYM(avutil, av_dict_set);
    LOAD_SYM(avutil, av_dict_get);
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

/* ---------- Native FFmpeg Single-Frame Thumbnail Extractor ---------- */

struct SwsContext;
#define GYRO_SWS_BILINEAR 2

typedef struct {
    int loaded;
    struct SwsContext *(*sws_getContext)(
        int srcW, int srcH, enum AVPixelFormat srcFormat,
        int dstW, int dstH, enum AVPixelFormat dstFormat,
        int flags, void *srcFilter, void *dstFilter, const double *param);
    int (*sws_scale)(
        struct SwsContext *c,
        const uint8_t *const srcSlice[], const int srcStride[],
        int srcSliceY, int srcSliceH,
        uint8_t *const dst[], const int dstStride[]);
    void (*sws_freeContext)(struct SwsContext *swsContext);
} SwsApi;

static SwsApi g_sws;
static pthread_once_t g_sws_once = PTHREAD_ONCE_INIT;

static void init_sws_api(void) {
    void *sws = dlopen("libswscale.so", RTLD_NOW | RTLD_LOCAL);
    if (!sws) return;
    g_sws.sws_getContext = dlsym(sws, "sws_getContext");
    g_sws.sws_scale = dlsym(sws, "sws_scale");
    g_sws.sws_freeContext = dlsym(sws, "sws_freeContext");
    if (g_sws.sws_getContext && g_sws.sws_scale && g_sws.sws_freeContext) {
        g_sws.loaded = 1;
    }
}

static void fit_even_dimensions(int src_w, int src_h, int max_w, int max_h, int *dst_w, int *dst_h) {
    double scale = 1.0;
    if (src_w > max_w || src_h > max_h) {
        double sx = (double)max_w / (double)src_w;
        double sy = (double)max_h / (double)src_h;
        scale = sx < sy ? sx : sy;
    }
    int w = ((int)(src_w * scale)) & ~1;
    int h = ((int)(src_h * scale)) & ~1;
    *dst_w = w < 2 ? 2 : w;
    *dst_h = h < 2 ? 2 : h;
}

static int is_mostly_black_rgba(const uint8_t *rgba, int w, int h) {
    if (!rgba || w <= 0 || h <= 0) return 1;
    int step_x = w > 16 ? w / 16 : 1;
    int step_y = h > 9 ? h / 9 : 1;
    uint64_t sum = 0;
    uint64_t count = 0;
    for (int y = 0; y < h; y += step_y) {
        const uint8_t *row = rgba + (size_t)y * (size_t)w * 4u;
        for (int x = 0; x < w; x += step_x) {
            const uint8_t *p = row + (size_t)x * 4u;
            sum += (uint64_t)p[0] + (uint64_t)p[1] + (uint64_t)p[2];
            count += 3u;
        }
    }
    return count == 0 || (sum / count) < 16u;
}

static int decode_candidate_video_frame(
    AVFormatContext *fmt,
    AVCodecContext *dec_ctx,
    int stream_idx,
    AVPacket *pkt,
    AVFrame *frame,
    int skip_count
) {
    int seen = 0;
    int packets_read = 0;
    while (packets_read < 240 && g_ff.av_read_frame(fmt, pkt) >= 0) {
        packets_read++;
        if (pkt->stream_index != stream_idx) {
            g_ff.av_packet_unref(pkt);
            continue;
        }
        int send_rc = g_ff.avcodec_send_packet(dec_ctx, pkt);
        g_ff.av_packet_unref(pkt);
        if (send_rc < 0 && send_rc != AVERROR(EAGAIN)) continue;

        while (g_ff.avcodec_receive_frame(dec_ctx, frame) == 0) {
            if (frame->width > 0 && frame->height > 0) {
                if (seen >= skip_count) return 0;
                seen++;
            }
            g_ff.av_frame_unref(frame);
        }
    }
    return -1;
}

typedef struct GyroFrameExtractor {
    AVFormatContext *fmt;
    AVCodecContext *dec_ctx;
    AVPacket *pkt;
    AVFrame *frame;
    int video_idx;
    int64_t duration_us;
    int64_t start_time_us;
    struct SwsContext *sws;
    int sws_src_w;
    int sws_src_h;
    int sws_src_fmt;
    int sws_dst_w;
    int sws_dst_h;
} GyroFrameExtractor;

static int scale_frame_to_rgba_cached(
    GyroFrameExtractor *ex,
    AVFrame *frame,
    int max_width,
    int max_height,
    uint8_t **out_rgba,
    int *out_width,
    int *out_height
) {
    int dst_w = 0;
    int dst_h = 0;
    fit_even_dimensions(frame->width, frame->height, max_width, max_height, &dst_w, &dst_h);
    size_t buf_size = (size_t)dst_w * (size_t)dst_h * 4u;
    uint8_t *rgba = (uint8_t *)malloc(buf_size);
    if (!rgba) return -1;

    struct SwsContext *sws = ex ? ex->sws : NULL;
    int reuse = ex && sws &&
        ex->sws_src_w == frame->width &&
        ex->sws_src_h == frame->height &&
        ex->sws_src_fmt == frame->format &&
        ex->sws_dst_w == dst_w &&
        ex->sws_dst_h == dst_h;
    if (!reuse) {
        if (ex && ex->sws) {
            g_sws.sws_freeContext(ex->sws);
            ex->sws = NULL;
        }
        sws = g_sws.sws_getContext(
            frame->width, frame->height, (enum AVPixelFormat)frame->format,
            dst_w, dst_h, AV_PIX_FMT_RGBA,
            GYRO_SWS_BILINEAR, NULL, NULL, NULL);
        if (!sws) {
            free(rgba);
            return -1;
        }
        if (ex) {
            ex->sws = sws;
            ex->sws_src_w = frame->width;
            ex->sws_src_h = frame->height;
            ex->sws_src_fmt = frame->format;
            ex->sws_dst_w = dst_w;
            ex->sws_dst_h = dst_h;
        }
    }

    uint8_t *dst_planes[4] = { rgba, NULL, NULL, NULL };
    int dst_strides[4] = { dst_w * 4, 0, 0, 0 };
    int scaled = g_sws.sws_scale(
        sws,
        (const uint8_t *const *)frame->data, frame->linesize,
        0, frame->height,
        dst_planes, dst_strides);
    if (!ex) {
        g_sws.sws_freeContext(sws);
    }
    if (scaled <= 0) {
        free(rgba);
        return -1;
    }

    *out_rgba = rgba;
    *out_width = dst_w;
    *out_height = dst_h;
    return 0;
}

void gyro_ff_frame_extractor_close(void *handle) {
    GyroFrameExtractor *ex = (GyroFrameExtractor *)handle;
    if (!ex) return;
    if (ex->sws && g_sws.loaded) g_sws.sws_freeContext(ex->sws);
    if (ex->frame && g_ff.loaded) g_ff.av_frame_free(&ex->frame);
    if (ex->pkt && g_ff.loaded) g_ff.av_packet_free(&ex->pkt);
    if (ex->dec_ctx && g_ff.loaded) g_ff.avcodec_free_context(&ex->dec_ctx);
    if (ex->fmt && g_ff.loaded) g_ff.avformat_close_input(&ex->fmt);
    free(ex);
}

void *gyro_ff_frame_extractor_open(
    const char *path,
    char *err_buf,
    size_t err_cap
) {
    if (!path || path[0] == '\0') {
        set_err(err_buf, err_cap, "invalid arguments");
        return NULL;
    }

    pthread_once(&g_ff_once, init_ffmpeg_api);
    if (!g_ff.loaded) {
        set_err(err_buf, err_cap, g_ff.init_err);
        return NULL;
    }
    pthread_once(&g_sws_once, init_sws_api);
    if (!g_sws.loaded) {
        set_err(err_buf, err_cap, "libswscale unavailable");
        return NULL;
    }

    GyroFrameExtractor *ex = (GyroFrameExtractor *)calloc(1, sizeof(GyroFrameExtractor));
    if (!ex) {
        set_err(err_buf, err_cap, "oom allocating frame extractor");
        return NULL;
    }
    ex->video_idx = -1;

    /* Restrict local frame extraction to local/encrypted/inline protocols only so a crafted
     * local playlist (.m3u8) can never trigger network requests through FFmpeg. */
    AVDictionary *open_opts = NULL;
    g_ff.av_dict_set(&open_opts, "protocol_whitelist", "file,crypto,data", 0);
    int open_rc = g_ff.avformat_open_input(&ex->fmt, path, NULL, &open_opts);
    g_ff.av_dict_free(&open_opts);
    if (open_rc < 0) {
        set_av_err(err_buf, err_cap, "avformat_open_input", open_rc);
        gyro_ff_frame_extractor_close(ex);
        return NULL;
    }
    int info_rc = g_ff.avformat_find_stream_info(ex->fmt, NULL);
    if (info_rc < 0) {
        set_av_err(err_buf, err_cap, "avformat_find_stream_info", info_rc);
        gyro_ff_frame_extractor_close(ex);
        return NULL;
    }

    const AVCodec *codec = NULL;
    int video_idx = g_ff.av_find_best_stream(ex->fmt, AVMEDIA_TYPE_VIDEO, -1, -1, &codec, 0);
    if (video_idx < 0 || !codec) {
        set_err(err_buf, err_cap, "no decodable video stream");
        gyro_ff_frame_extractor_close(ex);
        return NULL;
    }
    ex->video_idx = video_idx;

    /* Skip demuxing audio/subtitle streams (avoids reading unused HLS tracks). */
    for (unsigned int i = 0; i < ex->fmt->nb_streams; i++) {
        if ((int)i != video_idx) {
            ex->fmt->streams[i]->discard = AVDISCARD_ALL;
        }
    }

    ex->duration_us = (ex->fmt->duration > 0 && ex->fmt->duration != AV_NOPTS_VALUE)
        ? ex->fmt->duration
        : 0;
    ex->start_time_us = (ex->fmt->start_time != AV_NOPTS_VALUE && ex->fmt->start_time > 0)
        ? ex->fmt->start_time
        : 0;

    ex->dec_ctx = g_ff.avcodec_alloc_context3(codec);
    ex->pkt = g_ff.av_packet_alloc();
    ex->frame = g_ff.av_frame_alloc();
    if (!ex->dec_ctx || !ex->pkt || !ex->frame) {
        set_err(err_buf, err_cap, "oom allocating frame extractor");
        gyro_ff_frame_extractor_close(ex);
        return NULL;
    }

    if (g_ff.avcodec_parameters_to_context(ex->dec_ctx, ex->fmt->streams[video_idx]->codecpar) < 0) {
        set_err(err_buf, err_cap, "avcodec_parameters_to_context failed");
        gyro_ff_frame_extractor_close(ex);
        return NULL;
    }
    ex->dec_ctx->thread_count = 1;
    if (g_ff.avcodec_open2(ex->dec_ctx, codec, NULL) < 0) {
        set_err(err_buf, err_cap, "avcodec_open2 failed");
        gyro_ff_frame_extractor_close(ex);
        return NULL;
    }

    return ex;
}

static int seek_extractor_to_us(GyroFrameExtractor *ex, int64_t target_us) {
    if (g_ff.av_seek_frame(ex->fmt, -1, target_us, AVSEEK_FLAG_BACKWARD) >= 0) {
        g_ff.avcodec_flush_buffers(ex->dec_ctx);
        return 1;
    }
    AVStream *st = ex->fmt->streams[ex->video_idx];
    AVRational us_tb = { 1, AV_TIME_BASE };
    int64_t stream_ts = g_ff.av_rescale_q(target_us, us_tb, st->time_base);
    if (g_ff.av_seek_frame(ex->fmt, ex->video_idx, stream_ts, AVSEEK_FLAG_BACKWARD) >= 0) {
        g_ff.avcodec_flush_buffers(ex->dec_ctx);
        return 1;
    }
    return 0;
}

int gyro_ff_frame_extractor_decode_at(
    void *handle,
    int64_t time_ms,
    int max_width,
    int max_height,
    uint8_t **out_rgba,
    int *out_width,
    int *out_height,
    char *err_buf,
    size_t err_cap
) {
    GyroFrameExtractor *ex = (GyroFrameExtractor *)handle;
    if (!ex || !out_rgba || !out_width || !out_height) {
        set_err(err_buf, err_cap, "invalid arguments");
        return -1;
    }
    *out_rgba = NULL;
    *out_width = 0;
    *out_height = 0;

    int is_cover_mode = (time_ms < 0);
    int64_t target_us = 0;
    int should_seek = 0;
    if (is_cover_mode) {
        if (ex->duration_us > 0) {
            target_us = ex->start_time_us + ex->duration_us / 10;
            should_seek = 1;
        }
    } else {
        int64_t rel_us = (time_ms > INT64_MAX / 1000) ? INT64_MAX : time_ms * 1000;
        if (ex->duration_us > 0 && rel_us > ex->duration_us) {
            rel_us = ex->duration_us;
        }
        target_us = (rel_us > INT64_MAX - ex->start_time_us)
            ? INT64_MAX
            : ex->start_time_us + rel_us;
        should_seek = 1;
    }

    int sought = 0;
    if (should_seek) {
        sought = seek_extractor_to_us(ex, target_us);
    }

    g_ff.av_frame_unref(ex->frame);
    int dec_rc = decode_candidate_video_frame(ex->fmt, ex->dec_ctx, ex->video_idx, ex->pkt, ex->frame, 0);
    if (dec_rc != 0 && (is_cover_mode || time_ms == 0) && sought) {
        if (seek_extractor_to_us(ex, ex->start_time_us)) {
            dec_rc = decode_candidate_video_frame(ex->fmt, ex->dec_ctx, ex->video_idx, ex->pkt, ex->frame, 0);
        }
    }
    if (dec_rc != 0) {
        set_err(err_buf, err_cap, "no video frame decoded");
        return -1;
    }

    if (scale_frame_to_rgba_cached(ex, ex->frame, max_width, max_height, out_rgba, out_width, out_height) != 0) {
        g_ff.av_frame_unref(ex->frame);
        set_err(err_buf, err_cap, "scale_frame_to_rgba failed");
        return -1;
    }
    g_ff.av_frame_unref(ex->frame);

    /* For cover thumbnails, advance slightly if the first landed frame is mostly black. */
    if (is_cover_mode &&
        is_mostly_black_rgba(*out_rgba, *out_width, *out_height) &&
        decode_candidate_video_frame(ex->fmt, ex->dec_ctx, ex->video_idx, ex->pkt, ex->frame, 4) == 0) {
        uint8_t *alt_rgba = NULL;
        int alt_w = 0;
        int alt_h = 0;
        if (scale_frame_to_rgba_cached(ex, ex->frame, max_width, max_height, &alt_rgba, &alt_w, &alt_h) == 0) {
            free(*out_rgba);
            *out_rgba = alt_rgba;
            *out_width = alt_w;
            *out_height = alt_h;
        }
        g_ff.av_frame_unref(ex->frame);
    }

    return 0;
}

int gyro_ff_extract_video_frame(
    const char *path,
    int max_width,
    int max_height,
    uint8_t **out_rgba,
    int *out_width,
    int *out_height,
    char *err_buf,
    size_t err_cap
) {
    void *ex = gyro_ff_frame_extractor_open(path, err_buf, err_cap);
    if (!ex) return -1;
    int rc = gyro_ff_frame_extractor_decode_at(ex, -1, max_width, max_height, out_rgba, out_width, out_height, err_buf, err_cap);
    gyro_ff_frame_extractor_close(ex);
    return rc;
}

void gyro_ff_free_frame_buf(uint8_t *ptr) {
    free(ptr);
}


/* ---------- FFmpeg subtitle track -> SRT extraction ---------- */

static void srt_write_time(FILE *out, int64_t ms) {
    if (ms < 0) ms = 0;
    int h = (int)(ms / 3600000);
    ms %= 3600000;
    int m = (int)(ms / 60000);
    ms %= 60000;
    int sec = (int)(ms / 1000);
    int rem = (int)(ms % 1000);
    fprintf(out, "%02d:%02d:%02d,%03d", h, m, sec, rem);
}

static int parse_ass_time_ms(const char *s, int64_t *out_ms) {
    int h = 0, m = 0, sec = 0;
    if (!s || sscanf(s, "%d:%d:%d", &h, &m, &sec) != 3) return 0;
    int frac_ms = 0;
    const char *dot = strchr(s, '.');
    if (!dot) dot = strchr(s, ',');
    if (dot) {
        char frac[10] = {0};
        for (int i = 0; i < 6 && dot[1 + i] && dot[1 + i] >= '0' && dot[1 + i] <= '9'; i++) {
            frac[i] = dot[1 + i];
        }
        int len = (int)strlen(frac);
        int val = frac[0] ? atoi(frac) : 0;
        if (len == 1) val *= 100;
        else if (len == 2) val *= 10;
        else if (len > 3) {
            int div = 1;
            for (int i = 3; i < len; i++) div *= 10;
            val /= div;
        }
        frac_ms = val;
    }
    *out_ms = ((int64_t)h * 3600 + (int64_t)m * 60 + sec) * 1000 + frac_ms;
    return 1;
}

static void clean_subtitle_text(const char *src, char *dst, size_t cap) {
    if (!dst || cap == 0) return;
    dst[0] = '\0';
    if (!src) return;
    size_t w = 0;
    int in_tag = 0;
    for (size_t i = 0; src[i] && w + 1 < cap; i++) {
        unsigned char c = (unsigned char)src[i];
        if (c == '{') { in_tag = 1; continue; }
        if (c == '}') { in_tag = 0; continue; }
        if (in_tag) continue;
        if (c == '\\' && (src[i + 1] == 'N' || src[i + 1] == 'n')) {
            if (w > 0 && dst[w - 1] != ' ') dst[w++] = ' ';
            i++;
            continue;
        }
        if (c == '\r' || c == '\n' || c == '\t') {
            if (w > 0 && dst[w - 1] != ' ') dst[w++] = ' ';
            continue;
        }
        dst[w++] = (char)c;
    }
    while (w > 0 && dst[w - 1] == ' ') w--;
    dst[w] = '\0';
}

static int write_ass_dialogue_line(FILE *out, const char *line, int *index) {
    if (!line || strncmp(line, "Dialogue:", 9) != 0) return 0;
    const char *p = line + 9;
    while (*p == ' ' || *p == '\t') p++;
    const char *fields[10];
    int nf = 0;
    fields[nf++] = p;
    const char *cur = p;
    while (nf < 10 && (cur = strchr(cur, ',')) != NULL) {
        fields[nf++] = cur + 1;
        cur++;
    }
    if (nf < 10) return 0;
    int64_t start_ms = 0, end_ms = 0;
    if (!parse_ass_time_ms(fields[1], &start_ms)) return 0;
    if (!parse_ass_time_ms(fields[2], &end_ms)) return 0;
    char text[4096];
    clean_subtitle_text(fields[9], text, sizeof(text));
    if (!text[0]) return 0;
    if (end_ms <= start_ms) end_ms = start_ms + 2000;
    ++(*index);
    fprintf(out, "%d\n", *index);
    srt_write_time(out, start_ms);
    fprintf(out, " --> ");
    srt_write_time(out, end_ms);
    fprintf(out, "\n%s\n\n", text);
    return 1;
}

static int ends_with_ass_ci(const char *path) {
    if (!path) return 0;
    size_t len = strlen(path);
    if (len < 4) return 0;
    const char *ext = path + len - 4;
    return ext[0] == '.' &&
        (ext[1] == 'a' || ext[1] == 'A') &&
        (ext[2] == 's' || ext[2] == 'S') &&
        (ext[3] == 's' || ext[3] == 'S');
}

static void ass_write_time(FILE *out, int64_t ms) {
    if (ms < 0) ms = 0;
    int64_t total_cs = ms / 10;
    int cs = (int)(total_cs % 100);
    int64_t total_s = total_cs / 100;
    int s = (int)(total_s % 60);
    int64_t total_m = total_s / 60;
    int m = (int)(total_m % 60);
    int h = (int)(total_m / 60);
    fprintf(out, "%d:%02d:%02d.%02d", h, m, s, cs);
}

static int write_native_ass_line(
    FILE *out,
    const char *line,
    int64_t start_ms,
    int64_t end_ms,
    int *index
) {
    if (!line || !line[0]) return 0;
    if (strncmp(line, "Dialogue:", 9) == 0) {
        fprintf(out, "%s\n", line);
        ++(*index);
        return 1;
    }
    const char *c1 = strchr(line, ',');
    if (!c1) return 0;
    const char *layer_start = c1 + 1;
    const char *c2 = strchr(layer_start, ',');
    if (!c2) return 0;
    int layer_len = (int)(c2 - layer_start);
    const char *remainder = c2 + 1;
    if (end_ms <= start_ms) end_ms = start_ms + 2000;
    fprintf(out, "Dialogue: %.*s,", layer_len, layer_start);
    ass_write_time(out, start_ms);
    fputc(',', out);
    ass_write_time(out, end_ms);
    fputc(',', out);
    fprintf(out, "%s\n", remainder);
    ++(*index);
    return 1;
}

static int is_text_subtitle_codec(enum AVCodecID id) {
    switch (id) {
        case AV_CODEC_ID_TEXT:
        case AV_CODEC_ID_SSA:
        case AV_CODEC_ID_ASS:
        case AV_CODEC_ID_SUBRIP:
        case AV_CODEC_ID_SRT:
        case AV_CODEC_ID_WEBVTT:
        case AV_CODEC_ID_MOV_TEXT:
        case AV_CODEC_ID_HDMV_TEXT_SUBTITLE:
        case AV_CODEC_ID_MICRODVD:
        case AV_CODEC_ID_SUBVIEWER:
        case AV_CODEC_ID_SUBVIEWER1:
        case AV_CODEC_ID_SAMI:
        case AV_CODEC_ID_REALTEXT:
            return 1;
        default:
            return 0;
    }
}


static int contains_ass_drawing(const char *text) {
    if (!text) return 0;
    for (const char *p = text; *p; p++) {
        if (p[0] == '\\' && p[1] == 'p' && p[2] >= '1' && p[2] <= '9') return 1;
    }
    return 0;
}

/* FFmpeg's textual ASS rect uses a compact line without "Dialogue:" or timing:
 * ReadOrder,Layer,Style,Name,MarginL,MarginR,MarginV,Effect,Text */
static int write_ass_compact_line(
    FILE *out,
    const char *line,
    int64_t start_ms,
    int64_t end_ms,
    int *index
) {
    if (!line || !line[0]) return 0;
    const char *fields[9];
    int nf = 0;
    fields[nf++] = line;
    const char *cur = line;
    while (nf < 9 && (cur = strchr(cur, ',')) != NULL) {
        fields[nf++] = cur + 1;
        cur++;
    }
    if (nf < 9) return 0;
    if (contains_ass_drawing(fields[8])) return 0;
    char text[4096];
    clean_subtitle_text(fields[8], text, sizeof(text));
    if (!text[0]) return 0;
    if (end_ms <= start_ms) end_ms = start_ms + 2000;
    ++(*index);
    fprintf(out, "%d\n", *index);
    srt_write_time(out, start_ms);
    fprintf(out, " --> ");
    srt_write_time(out, end_ms);
    fprintf(out, "\n%s\n\n", text);
    return 1;
}

int gyro_ff_extract_subtitle_to_srt(
    const char *input,
    int subtitle_ordinal,
    const char *out_path,
    char *err_buf,
    size_t err_cap
) {
    if (!input || !out_path) {
        set_err(err_buf, err_cap, "null subtitle extraction arguments");
        return -1;
    }
    init_ffmpeg_api();
    if (!g_ff.loaded) {
        set_err(err_buf, err_cap, g_ff.init_err);
        return -1;
    }
    AVFormatContext *fmt = NULL;
    int rc = g_ff.avformat_open_input(&fmt, input, NULL, NULL);
    if (rc < 0 || !fmt) {
        set_av_err(err_buf, err_cap, "open input failed", rc);
        return -1;
    }
    rc = g_ff.avformat_find_stream_info(fmt, NULL);
    if (rc < 0) {
        set_av_err(err_buf, err_cap, "find stream info failed", rc);
        g_ff.avformat_close_input(&fmt);
        return -1;
    }

    int target = -1;
    int text_count = 0;
    for (unsigned i = 0; i < fmt->nb_streams; i++) {
        AVStream *st = fmt->streams[i];
        if (!st || !st->codecpar) continue;
        if (st->codecpar->codec_type == AVMEDIA_TYPE_SUBTITLE) {
        }
        if (st->codecpar->codec_type != AVMEDIA_TYPE_SUBTITLE) continue;
        if (!is_text_subtitle_codec(st->codecpar->codec_id)) continue;
        if (!g_ff.avcodec_find_decoder(st->codecpar->codec_id)) continue;
        if (subtitle_ordinal < 0 || text_count == subtitle_ordinal) {
            target = (int)i;
            break;
        }
        text_count++;
    }
    if (target < 0) {
        set_err(err_buf, err_cap, "no matching text subtitle stream");
        g_ff.avformat_close_input(&fmt);
        return -1;
    }

    AVStream *st = fmt->streams[target];
    const AVCodec *decoder = g_ff.avcodec_find_decoder(st->codecpar->codec_id);
    AVCodecContext *dec_ctx = g_ff.avcodec_alloc_context3(decoder);
    if (!dec_ctx) {
        set_err(err_buf, err_cap, "alloc subtitle decoder failed");
        g_ff.avformat_close_input(&fmt);
        return -1;
    }
    g_ff.avcodec_parameters_to_context(dec_ctx, st->codecpar);
    dec_ctx->pkt_timebase = st->time_base;
    rc = g_ff.avcodec_open2(dec_ctx, decoder, NULL);
    if (rc < 0) {
        set_av_err(err_buf, err_cap, "open subtitle decoder failed", rc);
        g_ff.avcodec_free_context(&dec_ctx);
        g_ff.avformat_close_input(&fmt);
        return -1;
    }

    FILE *out = fopen(out_path, "wb");
    if (!out) {
        set_err(err_buf, err_cap, "cannot open srt output file");
        g_ff.avcodec_free_context(&dec_ctx);
        g_ff.avformat_close_input(&fmt);
        return -1;
    }

    int native_ass = ends_with_ass_ci(out_path) &&
        dec_ctx->subtitle_header != NULL &&
        dec_ctx->subtitle_header_size > 0;
    if (native_ass) {
        fwrite(dec_ctx->subtitle_header, 1, (size_t)dec_ctx->subtitle_header_size, out);
        if (dec_ctx->subtitle_header[dec_ctx->subtitle_header_size - 1] != '\n') {
            fputc('\n', out);
        }
        if (!strstr((const char *)dec_ctx->subtitle_header, "[Events]")) {
            fprintf(out, "\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n");
        }
    }

    AVPacket *pkt = g_ff.av_packet_alloc();
    int index = 0;
    while (pkt && g_ff.av_read_frame(fmt, pkt) >= 0) {
        if (pkt->stream_index != target) {
            g_ff.av_packet_unref(pkt);
            continue;
        }
        AVSubtitle sub;
        memset(&sub, 0, sizeof(sub));
        int got = 0;
        g_ff.avcodec_decode_subtitle2(dec_ctx, &sub, &got, pkt);
        if (got) {
            int64_t base_ms = 0;
            if (sub.pts != AV_NOPTS_VALUE) {
                base_ms = sub.pts / 1000;
            } else if (pkt->pts != AV_NOPTS_VALUE) {
                AVRational ms_q = {1, 1000};
                base_ms = g_ff.av_rescale_q(pkt->pts, st->time_base, ms_q);
            }
            int64_t rect_start_ms = base_ms + (int64_t)sub.start_display_time;
            int64_t rect_end_ms = base_ms + (int64_t)sub.end_display_time;
            if (rect_end_ms <= rect_start_ms) rect_end_ms = rect_start_ms + 2000;
            for (unsigned r = 0; r < sub.num_rects; r++) {
                AVSubtitleRect *rect = sub.rects[r];
                if (!rect) continue;
                int wrote = 0;
                if (rect->ass && rect->ass[0]) {
                    char line[4096];
                    const char *s = rect->ass;
                    while (*s && index < 200000) {
                        size_t n = 0;
                        while (s[n] && s[n] != '\n' && s[n] != '\r' && n + 1 < sizeof(line)) {
                            line[n] = s[n];
                            n++;
                        }
                        line[n] = '\0';
                        while (*s && *s != '\n' && *s != '\r') s++;
                        while (*s == '\n' || *s == '\r') s++;
                        if (native_ass) {
                            if (write_native_ass_line(out, line, rect_start_ms, rect_end_ms, &index)) wrote = 1;
                        } else {
                            if (write_ass_dialogue_line(out, line, &index)) wrote = 1;
                            else if (write_ass_compact_line(out, line, rect_start_ms, rect_end_ms, &index)) wrote = 1;
                        }
                    }
                }
                if (!wrote && rect->text && rect->text[0] && !contains_ass_drawing(rect->text)) {
                    char text[4096];
                    clean_subtitle_text(rect->text, text, sizeof(text));
                    if (text[0]) {
                        ++index;
                        fprintf(out, "%d\n", index);
                        srt_write_time(out, rect_start_ms);
                        fprintf(out, " --> ");
                        srt_write_time(out, rect_end_ms);
                        fprintf(out, "\n%s\n\n", text);
                    }
                }
            }
            g_ff.avsubtitle_free(&sub);
        }
        g_ff.av_packet_unref(pkt);
    }
    if (pkt) g_ff.av_packet_free(&pkt);
    fclose(out);
    g_ff.avcodec_free_context(&dec_ctx);
    g_ff.avformat_close_input(&fmt);
    if (index <= 0) {
        set_err(err_buf, err_cap, "no subtitle events decoded");
        return 0;
    }
    return index;
}

static const char *text_subtitle_codec_name(enum AVCodecID id) {
    switch (id) {
        case AV_CODEC_ID_ASS: return "ass";
        case AV_CODEC_ID_SSA: return "ssa";
        case AV_CODEC_ID_SUBRIP:
        case AV_CODEC_ID_SRT: return "srt";
        case AV_CODEC_ID_WEBVTT: return "vtt";
        case AV_CODEC_ID_MOV_TEXT: return "mov_text";
        default: return "text";
    }
}

static void sanitize_tsv_field(const char *src, char *dst, size_t cap) {
    if (!dst || cap == 0) return;
    if (!src) {
        dst[0] = '\0';
        return;
    }
    size_t j = 0;
    for (size_t i = 0; src[i] != '\0' && j + 1 < cap; i++) {
        char ch = src[i];
        dst[j++] = (ch == '\t' || ch == '\r' || ch == '\n') ? ' ' : ch;
    }
    dst[j] = '\0';
}

int gyro_ff_list_text_subtitles(
    const char *input,
    char *out_buf,
    size_t out_cap,
    char *err_buf,
    size_t err_cap
) {
    if (!input || !out_buf || out_cap == 0) {
        set_err(err_buf, err_cap, "null subtitle list arguments");
        return -1;
    }
    out_buf[0] = '\0';
    init_ffmpeg_api();
    if (!g_ff.loaded) {
        set_err(err_buf, err_cap, g_ff.init_err);
        return -1;
    }
    AVFormatContext *fmt = NULL;
    int rc = g_ff.avformat_open_input(&fmt, input, NULL, NULL);
    if (rc < 0 || !fmt) {
        set_av_err(err_buf, err_cap, "open input failed", rc);
        return -1;
    }
    rc = g_ff.avformat_find_stream_info(fmt, NULL);
    if (rc < 0) {
        set_av_err(err_buf, err_cap, "find stream info failed", rc);
        g_ff.avformat_close_input(&fmt);
        return -1;
    }

    int text_count = 0;
    size_t offset = 0;
    for (unsigned i = 0; i < fmt->nb_streams; i++) {
        AVStream *st = fmt->streams[i];
        if (!st || !st->codecpar) continue;
        if (st->codecpar->codec_type != AVMEDIA_TYPE_SUBTITLE) continue;
        if (!is_text_subtitle_codec(st->codecpar->codec_id)) continue;
        if (!g_ff.avcodec_find_decoder(st->codecpar->codec_id)) continue;

        const char *codec = text_subtitle_codec_name(st->codecpar->codec_id);
        AVDictionaryEntry *lang_entry = g_ff.av_dict_get(st->metadata, "language", NULL, 0);
        AVDictionaryEntry *title_entry = g_ff.av_dict_get(st->metadata, "title", NULL, 0);
        char lang[64];
        char title[256];
        sanitize_tsv_field(lang_entry ? lang_entry->value : NULL, lang, sizeof(lang));
        sanitize_tsv_field(title_entry ? title_entry->value : NULL, title, sizeof(title));

        int written = snprintf(
            out_buf + offset,
            out_cap - offset,
            "%d\t%s\t%s\t%s\n",
            text_count,
            codec,
            lang,
            title
        );
        if (written > 0 && (size_t)written < out_cap - offset) {
            offset += (size_t)written;
        }
        text_count++;
    }
    g_ff.avformat_close_input(&fmt);
    return text_count;
}
