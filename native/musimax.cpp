// The bridge between MusiMax and its bundled FFmpeg.
//
// probe() reads everything the library needs to know about a file: format, length, tags and
// chapters. cover() returns the embedded artwork. The decoder functions turn any supported file
// into PCM that can be read from any position: on Android for the formats it can't play itself, on
// the desktop for everything.
//
// Every function that takes a file descriptor owns it, and closes it whatever happens.

#include <jni.h>

#include <algorithm>
#include <cerrno>
#include <cstdint>
#include <cstring>
#include <string>
#include <type_traits>
#include <vector>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/log.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
}

#include "files.h"

namespace {

constexpr int kIoBuffer = 64 * 1024;

// ---- File access -------------------------------------------------------------------------------

struct FdSource {
    int fd = -1;
    int64_t pos = 0;
    int64_t size = 0;
};

int ioRead(void *opaque, uint8_t *buf, int len) {
    auto *s = static_cast<FdSource *>(opaque);
    ssize_t n = readAt(s->fd, buf, static_cast<size_t>(len), s->pos);
    if (n < 0) return AVERROR(errno);
    if (n == 0) return AVERROR_EOF;
    s->pos += n;
    return static_cast<int>(n);
}

int64_t ioSeek(void *opaque, int64_t offset, int whence) {
    auto *s = static_cast<FdSource *>(opaque);
    switch (whence & ~AVSEEK_FORCE) {
        case AVSEEK_SIZE: return s->size;
        case SEEK_SET: break;
        case SEEK_CUR: offset += s->pos; break;
        case SEEK_END: offset += s->size; break;
        default: return AVERROR(EINVAL);
    }
    if (offset < 0) return AVERROR(EINVAL);
    s->pos = offset;
    return offset;
}

/** An opened media file with its audio stream picked out. */
class MediaFile {
public:
    AVFormatContext *fmt = nullptr;
    AVStream *audio = nullptr;

    explicit MediaFile(int fd) { src_.fd = fd; }

    ~MediaFile() {
        closeFormat();
        if (src_.fd >= 0) closeFile(src_.fd);
    }

    MediaFile(const MediaFile &) = delete;
    MediaFile &operator=(const MediaFile &) = delete;

    bool open() {
        closeFormat();
        src_.size = sizeOf(src_.fd);
        if (src_.size <= 0) return false;
        src_.pos = 0;

        auto *buffer = static_cast<uint8_t *>(av_malloc(kIoBuffer));
        if (!buffer) return false;
        io_ = avio_alloc_context(buffer, kIoBuffer, 0, &src_, ioRead, nullptr, ioSeek);
        if (!io_) {
            av_free(buffer);
            return false;
        }
        fmt = avformat_alloc_context();
        if (!fmt) return false;
        fmt->pb = io_;
        fmt->flags |= AVFMT_FLAG_CUSTOM_IO;
        // On failure this frees fmt and sets it to null.
        if (avformat_open_input(&fmt, nullptr, nullptr, nullptr) < 0) return false;
        // Pictures and video are never decoded, so don't spend time analysing them.
        for (unsigned i = 0; i < fmt->nb_streams; i++) {
            if (fmt->streams[i]->codecpar->codec_type != AVMEDIA_TYPE_AUDIO) {
                fmt->streams[i]->discard = AVDISCARD_ALL;
            }
        }
        if (avformat_find_stream_info(fmt, nullptr) < 0) return false;
        int index = av_find_best_stream(fmt, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
        if (index < 0) return false;
        audio = fmt->streams[index];
        return true;
    }

    /** Length of the audio in milliseconds, or 0 when unknown. */
    int64_t durationMs() const {
        if (audio->duration > 0) return av_rescale_q(audio->duration, audio->time_base, {1, 1000});
        if (fmt->duration > 0) return av_rescale(fmt->duration, 1000, AV_TIME_BASE);
        return 0;
    }

    int64_t size() const { return src_.size; }

private:
    FdSource src_;
    AVIOContext *io_ = nullptr;

    void closeFormat() {
        audio = nullptr;
        if (fmt) avformat_close_input(&fmt);
        if (io_) {
            av_freep(&io_->buffer);
            avio_context_free(&io_);
        }
    }
};

// ---- Probing -----------------------------------------------------------------------------------

/** Key/value pairs as length-prefixed bytes; tags aren't always valid UTF-8, so Kotlin decodes. */
class PairWriter {
public:
    void add(const std::string &key, const std::string &value) {
        put(key);
        put(value);
    }
    void add(const std::string &key, int64_t value) { add(key, std::to_string(value)); }

    void addTags(const AVDictionary *dict) {
        const AVDictionaryEntry *e = nullptr;
        while ((e = av_dict_iterate(dict, e))) add(std::string("tag:") + e->key, e->value);
    }

    jbyteArray toJava(JNIEnv *env) const {
        auto n = static_cast<jsize>(bytes_.size());
        jbyteArray out = env->NewByteArray(n);
        if (out) env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte *>(bytes_.data()));
        return out;
    }

private:
    std::vector<uint8_t> bytes_;

    void put(const std::string &s) {
        auto n = static_cast<uint32_t>(s.size());
        for (int shift = 24; shift >= 0; shift -= 8) bytes_.push_back(static_cast<uint8_t>(n >> shift));
        bytes_.insert(bytes_.end(), s.begin(), s.end());
    }
};

/** Bitrate index of an MPEG audio frame header, or -1 if this isn't one. */
int mpegBitrateIndex(const AVPacket *p) {
    if (p->size < 4 || p->data[0] != 0xFF || (p->data[1] & 0xE0) != 0xE0) return -1;
    return p->data[2] >> 4;
}

/** Samples the start and a few places further in, and reports whether the bitrate changes. */
bool isVariableBitrate(MediaFile &f) {
    AVPacket *pkt = av_packet_alloc();
    int first = -1;
    bool variable = false;
    for (int spot = 0; spot < 4 && !variable; spot++) {
        if (spot > 0 && av_seek_frame(f.fmt, -1, f.size() * spot / 4, AVSEEK_FLAG_BYTE) < 0) break;
        for (int i = 0; i < 150 && !variable;) {
            if (av_read_frame(f.fmt, pkt) < 0) break;
            if (pkt->stream_index == f.audio->index) {
                i++;
                int index = mpegBitrateIndex(pkt);
                if (index > 0) {
                    if (first < 0) first = index;
                    variable = index != first;
                }
            }
            av_packet_unref(pkt);
        }
    }
    av_packet_free(&pkt);
    return variable;
}

/** Adds up every packet. Reads the whole file, so only for files whose length is a guess. */
int64_t countedDurationMs(MediaFile &f) {
    if (!f.open()) return 0;
    AVPacket *pkt = av_packet_alloc();
    int64_t total = 0;
    while (av_read_frame(f.fmt, pkt) >= 0) {
        if (pkt->stream_index == f.audio->index) total += pkt->duration;
        av_packet_unref(pkt);
    }
    av_packet_free(&pkt);
    return av_rescale_q(total, f.audio->time_base, {1, 1000});
}

bool isProtected(const AVStream *s) {
    uint32_t tag = s->codecpar->codec_tag;
    return tag == MKTAG('a', 'a', 'v', 'd') || tag == MKTAG('d', 'r', 'm', 's') || tag == MKTAG('e', 'n', 'c', 'a');
}

jbyteArray cover(JNIEnv *env, int fd) {
    MediaFile f(fd);
    if (!f.open()) return nullptr;
    const AVPacket *best = nullptr;
    for (unsigned i = 0; i < f.fmt->nb_streams; i++) {
        const AVStream *s = f.fmt->streams[i];
        if ((s->disposition & AV_DISPOSITION_ATTACHED_PIC) && s->attached_pic.size > 0 &&
            (!best || s->attached_pic.size > best->size)) {
            best = &s->attached_pic;
        }
    }
    if (!best) return nullptr;
    jbyteArray out = env->NewByteArray(best->size);
    if (out) env->SetByteArrayRegion(out, 0, best->size, reinterpret_cast<const jbyte *>(best->data));
    return out;
}

// ---- Decoding ----------------------------------------------------------------------------------

/** Decodes a file to interleaved PCM, 16-bit or float, mono or stereo, at the file's own sample rate. */
class Decoder {
public:
    Decoder(int fd, bool asFloat) : file_(fd), format_(asFloat ? AV_SAMPLE_FMT_FLT : AV_SAMPLE_FMT_S16) {}

    ~Decoder() {
        closeCodec();
        av_packet_free(&pkt_);
        av_frame_free(&frame_);
    }

    bool open() {
        pkt_ = av_packet_alloc();
        frame_ = av_frame_alloc();
        return pkt_ && frame_ && openStreams();
    }

    int rate() const { return rate_; }
    int channels() const { return channels_; }
    int frameBytes() const { return channels_ * av_get_bytes_per_sample(format_); }
    int64_t durationMs() const { return file_.durationMs(); }

    /** Length in samples where the file states it exactly, or 0. */
    int64_t exactLength() const {
        const AVStream *s = file_.audio;
        if (s->duration <= 0 || file_.fmt->duration_estimation_method == AVFMT_DURATION_FROM_BITRATE) return 0;
        return av_rescale_q(s->duration, s->time_base, {1, rate_});
    }

    /** Moves to a position counted in samples from the start of the audio. */
    bool seek(int64_t sample) {
        sample = std::max<int64_t>(sample, 0);
        if (!jump(sample, true)) return false;
        // Some old formats claim to have moved but then deliver nothing. Read those from the start.
        if (fresh_ || decodeMore()) return true;
        int64_t length = av_rescale(durationMs(), rate_, 1000);
        return length > 0 && sample >= length ? true : jump(sample, false);
    }

    /** Fills buf with PCM. Returns bytes written, 0 at the end, or -1 if nothing can be decoded. */
    int read(uint8_t *buf, int len) {
        int done = 0;
        while (done < len) {
            size_t available = pending_.size() - pendingAt_;
            if (available == 0) {
                if (eof_ || !decodeMore()) break;
                continue;
            }
            int n = static_cast<int>(std::min<size_t>(available, static_cast<size_t>(len - done)));
            memcpy(buf + done, pending_.data() + pendingAt_, static_cast<size_t>(n));
            pendingAt_ += static_cast<size_t>(n);
            done += n;
        }
        if (done == 0 && !everDecoded_) return -1;
        return done;
    }

private:
    /** Repositions the file so that decoding continues at or before [sample]. */
    bool jump(int64_t sample, bool useIndex) {
        pending_.clear();
        pendingAt_ = 0;
        const AVStream *s = file_.audio;
        // Start a little early: several codecs need a few packets before their output is right.
        int64_t from = std::max<int64_t>(sample - rate_ / 2, 0);
        int64_t ts = av_rescale_q(from, {1, rate_}, s->time_base);
        if (s->start_time != AV_NOPTS_VALUE) ts += s->start_time;
        if (sample == 0 && fresh_) {
            // Nothing read yet, so this is already the start.
        } else if (useIndex && from > 0 && av_seek_frame(file_.fmt, s->index, ts, AVSEEK_FLAG_BACKWARD) >= 0) {
            avcodec_flush_buffers(codec_);
            if (swr_) swr_free(&swr_);
            located_ = false;
            fresh_ = false;
        } else {
            // Formats that can't seek, and the very start: read again from the beginning.
            closeCodec();
            if (!openStreams()) return false;
        }
        target_ = sample;
        eof_ = false;
        draining_ = false;
        return true;
    }

    MediaFile file_;
    const AVSampleFormat format_;
    AVCodecContext *codec_ = nullptr;
    SwrContext *swr_ = nullptr;
    AVPacket *pkt_ = nullptr;
    AVFrame *frame_ = nullptr;

    int rate_ = 0;
    int channels_ = 0;
    // The input layout the resampler is set up for.
    int inRate_ = 0;
    int inFormat_ = -1;
    int inChannels_ = 0;

    std::vector<uint8_t> pending_;
    size_t pendingAt_ = 0;
    int64_t target_ = 0;     // First sample wanted after a seek.
    int64_t next_ = 0;       // Position of the next decoded sample.
    bool located_ = true;    // Whether next_ is known; after a seek the first frame tells.
    bool fresh_ = true;
    bool eof_ = false;
    bool draining_ = false;
    bool everDecoded_ = false;

    bool openStreams() {
        if (!file_.open()) return false;
        const AVCodecParameters *par = file_.audio->codecpar;
        const AVCodec *dec = avcodec_find_decoder(par->codec_id);
        if (!dec) return false;
        codec_ = avcodec_alloc_context3(dec);
        if (!codec_ || avcodec_parameters_to_context(codec_, par) < 0) return false;
        codec_->pkt_timebase = file_.audio->time_base;
        codec_->thread_count = 1;
        if (avcodec_open2(codec_, dec, nullptr) < 0) return false;
        if (rate_ == 0) {
            rate_ = codec_->sample_rate > 0 ? codec_->sample_rate : par->sample_rate;
            // DSD "samples" arrive at rates no phone plays; everything else is left alone.
            if (rate_ > 192000) rate_ = 48000;
            channels_ = std::min(std::max(codec_->ch_layout.nb_channels, 1), 2);
        }
        if (rate_ <= 0) return false;
        for (unsigned i = 0; i < file_.fmt->nb_streams; i++) {
            if (file_.fmt->streams[i] != file_.audio) file_.fmt->streams[i]->discard = AVDISCARD_ALL;
        }
        next_ = 0;
        located_ = true;
        fresh_ = true;
        return true;
    }

    void closeCodec() {
        if (swr_) swr_free(&swr_);
        if (codec_) avcodec_free_context(&codec_);
        inFormat_ = -1;
    }

    /** Decodes until there is output or the file ends. */
    bool decodeMore() {
        pending_.clear();
        pendingAt_ = 0;
        fresh_ = false;
        while (pending_.empty()) {
            int r = avcodec_receive_frame(codec_, frame_);
            if (r == 0) {
                emit();
                av_frame_unref(frame_);
                continue;
            }
            if (r == AVERROR_EOF || (draining_ && r != AVERROR(EAGAIN))) {
                eof_ = true;
                return false;
            }
            if (!feed()) {
                eof_ = true;
                return false;
            }
        }
        return true;
    }

    /** Sends the next packet to the decoder. Damaged packets are skipped, not fatal. */
    bool feed() {
        if (draining_) return false;
        int failures = 0;
        while (true) {
            int r = av_read_frame(file_.fmt, pkt_);
            if (r < 0) {
                if (r != AVERROR_EOF && r != AVERROR(EIO) && ++failures < 50) continue;
                draining_ = true;
                return avcodec_send_packet(codec_, nullptr) >= 0;
            }
            bool ours = pkt_->stream_index == file_.audio->index;
            if (ours) avcodec_send_packet(codec_, pkt_);
            av_packet_unref(pkt_);
            if (ours) return true;
        }
    }

    bool setUpResampler() {
        if (swr_ && inRate_ == frame_->sample_rate && inFormat_ == frame_->format &&
            inChannels_ == frame_->ch_layout.nb_channels) {
            return true;
        }
        if (swr_) swr_free(&swr_);
        AVChannelLayout in{};
        AVChannelLayout out{};
        if (frame_->ch_layout.order == AV_CHANNEL_ORDER_UNSPEC) {
            av_channel_layout_default(&in, frame_->ch_layout.nb_channels);
        } else {
            av_channel_layout_copy(&in, &frame_->ch_layout);
        }
        av_channel_layout_default(&out, channels_);
        int r = swr_alloc_set_opts2(&swr_, &out, format_, rate_, &in,
                                    static_cast<AVSampleFormat>(frame_->format), frame_->sample_rate, 0, nullptr);
        av_channel_layout_uninit(&in);
        av_channel_layout_uninit(&out);
        if (r < 0 || swr_init(swr_) < 0) {
            swr_free(&swr_);
            return false;
        }
        inRate_ = frame_->sample_rate;
        inFormat_ = frame_->format;
        inChannels_ = frame_->ch_layout.nb_channels;
        return true;
    }

    /** Converts the decoded frame and appends the part at or after the seek target. */
    void emit() {
        if (frame_->nb_samples <= 0 || frame_->sample_rate <= 0 || !setUpResampler()) return;
        const int frameBytes = this->frameBytes();

        if (!located_) {
            int64_t ts = frame_->best_effort_timestamp;
            if (ts != AV_NOPTS_VALUE) {
                const AVStream *s = file_.audio;
                if (s->start_time != AV_NOPTS_VALUE) ts -= s->start_time;
                next_ = av_rescale_q(ts, s->time_base, {1, rate_});
            } else {
                next_ = target_;
            }
            located_ = true;
        }

        int capacity = swr_get_out_samples(swr_, frame_->nb_samples);
        if (capacity <= 0) return;
        std::vector<uint8_t> pcm(static_cast<size_t>(capacity) * frameBytes);
        uint8_t *planes[1] = {pcm.data()};
        int got = swr_convert(swr_, planes, capacity, const_cast<const uint8_t **>(frame_->extended_data),
                              frame_->nb_samples);
        if (got <= 0) return;
        everDecoded_ = true;

        int64_t skip = std::max<int64_t>(target_ - next_, 0);
        if (next_ > target_ && target_ > 0) {
            // The file only let us land after the target: fill the gap so time stays right.
            int64_t gap = std::min<int64_t>(next_ - target_, static_cast<int64_t>(rate_) * 10);
            pending_.insert(pending_.end(), static_cast<size_t>(gap) * frameBytes, 0);
        }
        next_ += got;
        if (skip < got) {
            pending_.insert(pending_.end(), pcm.begin() + skip * frameBytes,
                            pcm.begin() + static_cast<int64_t>(got) * frameBytes);
            target_ = 0;  // Reached: from here on everything is wanted.
        }
    }
};

/** The last resort for a file that says nothing about its length: decode all of it. */
int64_t decodedDurationMs(int fd) {
    Decoder d(duplicate(fd), false);
    if (!d.open()) return 0;
    std::vector<uint8_t> pcm(64 * 1024);
    int64_t bytes = 0;
    int n;
    while ((n = d.read(pcm.data(), static_cast<int>(pcm.size()))) > 0) bytes += n;
    return bytes / d.frameBytes() * 1000 / d.rate();
}

jbyteArray probe(JNIEnv *env, int fd) {
    MediaFile f(fd);
    if (!f.open()) return nullptr;

    PairWriter out;
    const AVCodecParameters *par = f.audio->codecpar;
    std::string format = f.fmt->iformat->name;
    out.add("format", format);
    out.add("codec", avcodec_get_name(par->codec_id));
    out.add("profile", par->profile);
    out.add("sampleRate", par->sample_rate);
    out.add("channels", par->ch_layout.nb_channels);
    out.add("bitrate", par->bit_rate > 0 ? par->bit_rate : f.fmt->bit_rate);
    out.add("bitDepth", par->bits_per_raw_sample > 0 ? par->bits_per_raw_sample : par->bits_per_coded_sample);
    out.add("protected", isProtected(f.audio) ? 1 : 0);
    out.add("decodable", avcodec_find_decoder(par->codec_id) ? 1 : 0);

    // Container tags win over stream tags, so they are written last (later pairs replace earlier).
    out.addTags(f.audio->metadata);
    out.addTags(f.fmt->metadata);

    for (unsigned i = 0; i < f.fmt->nb_chapters; i++) {
        const AVChapter *c = f.fmt->chapters[i];
        const AVDictionaryEntry *title = av_dict_get(c->metadata, "title", nullptr, 0);
        out.add("chapter",
                std::to_string(av_rescale_q(c->start, c->time_base, {1, 1000})) + "|" +
                std::to_string(av_rescale_q(c->end, c->time_base, {1, 1000})) + "|" +
                (title ? title->value : ""));
    }

    bool cover = false;
    for (unsigned i = 0; i < f.fmt->nb_streams; i++) {
        cover |= (f.fmt->streams[i]->disposition & AV_DISPOSITION_ATTACHED_PIC) != 0;
    }
    out.add("cover", cover ? 1 : 0);

    // Everything below may move the read position or reopen the file, so it comes last.
    int64_t duration = f.durationMs();
    bool guessed = f.fmt->duration_estimation_method == AVFMT_DURATION_FROM_BITRATE;
    bool variable = format == "mp3" && isVariableBitrate(f);
    out.add("vbr", variable ? 1 : 0);
    if (duration <= 0 || (guessed && (variable || format == "aac" || format == "loas" || format == "amr"))) {
        int64_t counted = countedDurationMs(f);
        if (counted > 0) duration = counted;
    }
    if (duration <= 0) duration = decodedDurationMs(fd);
    out.add("durationMs", duration);
    return out.toJava(env);
}

Decoder *decoder(jlong handle) { return reinterpret_cast<Decoder *>(handle); }

}  // namespace

#define JNI_FN(ret, name) \
    extern "C" JNIEXPORT ret JNICALL Java_com_donnydon_musimax_audio_NativeAudio_##name

JNIEXPORT jint JNI_OnLoad(JavaVM *, void *) {
    av_log_set_level(AV_LOG_QUIET);
    return JNI_VERSION_1_6;
}

JNI_FN(jbyteArray, nativeProbe)(JNIEnv *env, jobject, jint fd) { return probe(env, fd); }

JNI_FN(jbyteArray, nativeCover)(JNIEnv *env, jobject, jint fd) { return cover(env, fd); }

JNI_FN(jlong, nativeOpen)(JNIEnv *, jobject, jint fd, jboolean asFloat) {
    auto *d = new Decoder(fd, asFloat);
    if (!d->open()) {
        delete d;
        return 0;
    }
    return reinterpret_cast<jlong>(d);
}

JNI_FN(jint, nativeSampleRate)(JNIEnv *, jobject, jlong h) { return decoder(h)->rate(); }
JNI_FN(jint, nativeChannels)(JNIEnv *, jobject, jlong h) { return decoder(h)->channels(); }
JNI_FN(jlong, nativeDurationMs)(JNIEnv *, jobject, jlong h) { return decoder(h)->durationMs(); }
JNI_FN(jlong, nativeExactLength)(JNIEnv *, jobject, jlong h) { return decoder(h)->exactLength(); }
JNI_FN(jboolean, nativeSeek)(JNIEnv *, jobject, jlong h, jlong sample) { return decoder(h)->seek(sample); }

JNI_FN(jint, nativeRead)(JNIEnv *env, jobject, jlong h, jbyteArray buffer, jint offset, jint length) {
    if (length <= 0) return 0;
    // Decode into our own memory: holding the Java array would block the garbage collector.
    thread_local std::vector<uint8_t> scratch;
    int want = std::min(length, 64 * 1024);
    scratch.resize(static_cast<size_t>(want));
    int n = decoder(h)->read(scratch.data(), want);
    if (n > 0) env->SetByteArrayRegion(buffer, offset, n, reinterpret_cast<const jbyte *>(scratch.data()));
    return n;
}

#ifndef __ANDROID__

/** Opens a file by its name, UTF-16 on Windows and UTF-8 elsewhere, ending in a zero. */
JNI_FN(jint, nativeOpenFile)(JNIEnv *env, jobject, jbyteArray name) {
    jbyte *path = env->GetByteArrayElements(name, nullptr);
    if (!path) return -1;
    int fd = openFile(reinterpret_cast<std::conditional_t<sizeof(wchar_t) == 2, const wchar_t *, const char *>>(path));
    env->ReleaseByteArrayElements(name, path, JNI_ABORT);
    return fd;
}

/** Fills [buffer] with samples of a decoder opened for floats. Returns the number of frames, 0 at the end, or -1. */
JNI_FN(jint, nativeReadFloats)(JNIEnv *env, jobject, jlong h, jfloatArray buffer, jint frames) {
    thread_local std::vector<uint8_t> scratch;
    const int frameBytes = decoder(h)->frameBytes();
    scratch.resize(static_cast<size_t>(frames) * frameBytes);
    int n = decoder(h)->read(scratch.data(), static_cast<int>(scratch.size()));
    if (n <= 0) return n;
    env->SetFloatArrayRegion(buffer, 0, n / static_cast<int>(sizeof(float)), reinterpret_cast<const jfloat *>(scratch.data()));
    return n / frameBytes;
}

#endif

JNI_FN(void, nativeClose)(JNIEnv *, jobject, jlong h) { delete decoder(h); }
