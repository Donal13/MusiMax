// Sound output for the desktop, on miniaudio: one stream that stays open while songs come and go,
// so they join without a gap. Everything is stereo float at the device's own rate; what isn't is
// resampled by FFmpeg, and the resampler lives on from song to song as well.
//
// One thread writes. The device's thread takes the sound from a ring buffer and only ever touches
// atomics, so it never waits for anything.

#include <jni.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdlib>
#include <string>
#include <thread>
#include <vector>

extern "C" {
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
}

#define MA_NO_ENCODING
#define MA_NO_DECODING
#define MA_NO_GENERATION
#define MA_NO_RESOURCE_MANAGER
#define MA_NO_NODE_GRAPH
#define MA_NO_ENGINE
#define MA_ENABLE_ONLY_SPECIFIC_BACKENDS
#define MA_ENABLE_WASAPI
#define MA_ENABLE_PULSEAUDIO
#define MA_ENABLE_ALSA
#define MA_ENABLE_NULL
#define MINIAUDIO_IMPLEMENTATION
#include "miniaudio.h"

namespace {

constexpr int kChannels = 2;
constexpr float kFadeSeconds = 0.008f;

bool openContext(ma_context &context, bool silent) {
    ma_context_config config = ma_context_config_init();
    config.pulse.pApplicationName = "MusiMax";
    ma_backend real[] = {ma_backend_wasapi, ma_backend_pulseaudio, ma_backend_alsa};
    ma_backend none[] = {ma_backend_null};
    return (silent ? ma_context_init(none, 1, &config, &context) : ma_context_init(real, 3, &config, &context)) == MA_SUCCESS;
}

class Output {
public:
    /** [name] picks a device; empty follows the system's default. [silent] plays to nowhere, and keeps what it played. */
    bool open(const std::string &name, bool silent, int silentRate) {
        if (!openContext(context_, silent)) return false;
        hasContext_ = true;
        ma_device_config config = ma_device_config_init(ma_device_type_playback);
        config.playback.format = ma_format_f32;
        config.playback.channels = kChannels;
        // Stereo stays on the two front speakers.
        config.playback.channelMixMode = ma_channel_mix_mode_simple;
        config.sampleRate = silent ? static_cast<ma_uint32>(silentRate) : 0;
        config.periodSizeInMilliseconds = 20;
        config.periods = 3;
        config.noPreSilencedOutputBuffer = MA_TRUE;
        config.noClip = MA_FALSE;
        config.pulse.pStreamNamePlayback = "Music";
        config.dataCallback = [](ma_device *d, void *out, const void *, ma_uint32 frames) {
            static_cast<Output *>(d->pUserData)->render(static_cast<float *>(out), frames);
        };
        config.pUserData = this;
        ma_device_id id;
        if (!name.empty()) {
            ma_device_info *all = nullptr;
            ma_uint32 count = 0;
            if (ma_context_get_devices(&context_, &all, &count, nullptr, nullptr) != MA_SUCCESS) return false;
            auto *found = std::find_if(all, all + count, [&](const ma_device_info &d) { return name == d.name; });
            if (found == all + count) return false;
            id = found->id;
            config.playback.pDeviceID = &id;
        }
        capturing_ = silent;
        if (ma_device_init(&context_, &config, &device_) != MA_SUCCESS) return false;
        hasDevice_ = true;
        rate_ = static_cast<int>(device_.sampleRate);
        fadeStep_ = 1.0f / (kFadeSeconds * static_cast<float>(rate_));
        ring_.resize(static_cast<size_t>(rate_ / 4) * kChannels);  // A quarter of a second.
        return rate_ > 0;
    }

    ~Output() {
        // Only stopping wakes the device's thread, which would wait forever for a PulseAudio device that has gone.
        if (hasDevice_ && context_.backend == ma_backend_pulseaudio) ma_device_stop(&device_);
        if (hasDevice_) ma_device_uninit(&device_);
        if (hasContext_) ma_context_uninit(&context_);
        swr_free(&swr_);
    }

    int rate() const { return rate_; }
    int64_t played() const { return static_cast<int64_t>(read_.load(std::memory_order_acquire)); }
    int64_t written() const { return static_cast<int64_t>(write_.load(std::memory_order_relaxed)); }
    int space() const { return static_cast<int>(capacity() - (written() - played())); }
    int underruns() const { return underruns_.load(); }
    bool running() const { return ma_device_get_state(&device_) == ma_device_state_started; }

    /** Whether a started device still plays. miniaudio doesn't notice when PulseAudio or PipeWire takes one away. */
    bool alive() const {
        if (!running()) return false;
#ifdef MA_HAS_PULSEAUDIO
        if (context_.backend == ma_backend_pulseaudio) {
            auto state = reinterpret_cast<ma_pa_stream_get_state_proc>(context_.pulse.pa_stream_get_state);
            if (state(static_cast<const ma_pa_stream *>(device_.pulse.pStreamPlayback)) != MA_PA_STREAM_READY) return false;
        }
#endif
        return now() - asked_.load() < 3'000;
    }
    void setVolume(float v) { volume_.store(v); }

    /** Takes [frames] stereo frames at [rate]. The caller leaves room for them. Returns [written]. */
    int64_t write(const float *in, int frames, int rate) {
        if (rate == rate_) {
            finish();
            put(in, frames);
        } else {
            if (rate != inRate_) {
                finish();
                if (!setUpResampler(rate)) return written();
            }
            resample(in, frames);
        }
        return written();
    }

    /** Gives out what the resampler still holds. */
    int64_t finish() {
        if (swr_) {
            resample(nullptr, 0);
            swr_free(&swr_);
            inRate_ = 0;
        }
        return written();
    }

    bool start() {
        quiet_.store(false);
        stopping_.store(false);
        asked_.store(now());
        return running() || ma_device_start(&device_) == MA_SUCCESS;
    }

    /** Fades out, then lets go of the device: a stream that is merely silent keeps a computer awake. */
    void stop() {
        if (!running()) return;
        stopping_.store(true);
        waitFor([&] { return quiet_.load(); });
        ma_device_stop(&device_);
    }

    /** Drops everything not heard yet, after a short fade. [fadeIn] when what follows starts in the middle of a song. */
    int64_t flush(bool fadeIn) {
        swr_free(&swr_);
        inRate_ = 0;
        fadeIn_.store(fadeIn);
        if (running()) {
            flushing_.store(true);
            waitFor([&] { return !flushing_.load(); });
        }
        if (!running() || flushing_.exchange(false)) {
            // Nobody is reading, so this side may.
            read_.store(write_.load());
            envelope_ = fadeIn ? 0.0f : 1.0f;
        }
        return written();
    }

    const std::vector<float> &captured() const { return captured_; }

    /**
     * What is about to be heard, before the volume, for the visuals: [frames] at about 44 or 48 kHz.
     * Returns 0 in silence. From another thread; the worst that can happen is a few newer samples.
     */
    int peek(float *out, int frames) const {
        if (!running() || stopping_.load()) return 0;
        // The device takes its sound in pieces of some hundredths of a second, which would look jerky.
        const int64_t since = std::clamp<int64_t>(now() - asked_.load(), 0, 40);
        const int step = std::max(1, rate_ / 44100);
        const uint64_t need = static_cast<uint64_t>(frames) * static_cast<uint64_t>(step);
        const uint64_t read = read_.load(std::memory_order_acquire);
        const uint64_t written = write_.load(std::memory_order_acquire);
        if (written < read + need) return 0;
        const uint64_t from = std::min(read + static_cast<uint64_t>(since * rate_ / 1000), written - need);
        for (int i = 0; i < frames; i++) {
            float left = 0, right = 0;
            for (int k = 0; k < step; k++) {
                const size_t at = static_cast<size_t>((from + static_cast<uint64_t>(i) * step + k) % capacity()) * kChannels;
                left += ring_[at];
                right += ring_[at + 1];
            }
            out[i * 2] = left / static_cast<float>(step);
            out[i * 2 + 1] = right / static_cast<float>(step);
        }
        return frames;
    }

private:
    ma_context context_{};
    ma_device device_{};
    bool hasContext_ = false;
    bool hasDevice_ = false;
    int rate_ = 0;

    // Frames ever written and read. The ring holds those in between.
    std::vector<float> ring_;
    std::atomic<uint64_t> write_{0};
    std::atomic<uint64_t> read_{0};
    std::atomic<bool> flushing_{false};
    std::atomic<bool> fadeIn_{false};
    std::atomic<bool> stopping_{false};
    std::atomic<bool> quiet_{false};
    std::atomic<float> volume_{1.0f};
    std::atomic<int> underruns_{0};
    std::atomic<int64_t> asked_{0};  // When the device last wanted sound.

    // The device thread's own.
    float envelope_ = 1.0f;
    float fadeStep_ = 0.0f;
    float level_ = -1.0f;
    bool starved_ = true;

    SwrContext *swr_ = nullptr;
    int inRate_ = 0;
    std::vector<float> resampled_;

    bool capturing_ = false;
    std::vector<float> captured_;

    static int64_t now() {
        return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
    }

    uint64_t capacity() const { return ring_.size() / kChannels; }

    template <typename Done>
    void waitFor(Done done) {
        // A device that hangs must not take the player with it.
        for (int i = 0; i < 150 && !done() && running(); i++) std::this_thread::sleep_for(std::chrono::milliseconds(2));
    }

    void put(const float *in, int frames) {
        uint64_t w = write_.load(std::memory_order_relaxed);
        uint64_t room = capacity() - (w - read_.load(std::memory_order_acquire));
        uint64_t n = std::min<uint64_t>(static_cast<uint64_t>(std::max(frames, 0)), room);
        for (uint64_t i = 0; i < n; i++) {
            size_t at = static_cast<size_t>((w + i) % capacity()) * kChannels;
            ring_[at] = in[i * 2];
            ring_[at + 1] = in[i * 2 + 1];
        }
        write_.store(w + n, std::memory_order_release);
    }

    bool setUpResampler(int rate) {
        AVChannelLayout stereo = AV_CHANNEL_LAYOUT_STEREO;
        if (swr_alloc_set_opts2(&swr_, &stereo, AV_SAMPLE_FMT_FLT, rate_, &stereo, AV_SAMPLE_FMT_FLT, rate, 0, nullptr) < 0) return false;
        av_opt_set_int(swr_, "filter_size", 64, 0);
        av_opt_set_double(swr_, "cutoff", 0.98, 0);
        if (swr_init(swr_) < 0) {
            swr_free(&swr_);
            return false;
        }
        inRate_ = rate;
        return true;
    }

    void resample(const float *in, int frames) {
        int most = swr_get_out_samples(swr_, frames);
        if (most <= 0) return;
        resampled_.resize(static_cast<size_t>(most) * kChannels);
        auto *out = reinterpret_cast<uint8_t *>(resampled_.data());
        auto *from = reinterpret_cast<const uint8_t *>(in);
        put(resampled_.data(), swr_convert(swr_, &out, most, in ? &from : nullptr, frames));
    }

    void render(float *out, ma_uint32 frames) {
        asked_.store(now());
        uint64_t r = read_.load(std::memory_order_relaxed);
        const uint64_t w = write_.load(std::memory_order_acquire);
        const float volume = volume_.load();
        const float glide = 1.0f - std::exp(-1.0f / (0.01f * static_cast<float>(rate_)));
        if (level_ < 0) level_ = volume;
        bool stopping = stopping_.load();
        bool flushing = flushing_.load();
        for (ma_uint32 i = 0; i < frames; i++) {
            float left = 0;
            float right = 0;
            if (flushing && (envelope_ <= 0 || r >= w)) {
                r = w;
                envelope_ = fadeIn_.load() ? 0.0f : 1.0f;
                read_.store(r, std::memory_order_release);
                flushing = false;
                flushing_.store(false);
            }
            if (stopping && (envelope_ <= 0 || r >= w)) {
                quiet_.store(true);
            } else if (r < w) {
                size_t at = static_cast<size_t>(r % capacity()) * kChannels;
                level_ += (volume - level_) * glide;
                left = ring_[at] * level_ * envelope_;
                right = ring_[at + 1] * level_ * envelope_;
                r++;
                envelope_ = std::clamp(envelope_ + (stopping || flushing ? -fadeStep_ : fadeStep_), 0.0f, 1.0f);
                starved_ = false;
            } else if (!starved_) {
                starved_ = true;
                underruns_.fetch_add(1);
            }
            out[i * 2] = left;
            out[i * 2 + 1] = right;
        }
        read_.store(r, std::memory_order_release);
        if (capturing_) captured_.insert(captured_.end(), out, out + frames * kChannels);
    }
};

Output *output(jlong h) { return reinterpret_cast<Output *>(h); }

std::string text(JNIEnv *env, jbyteArray bytes) {
    std::string s(static_cast<size_t>(env->GetArrayLength(bytes)), 0);
    env->GetByteArrayRegion(bytes, 0, static_cast<jsize>(s.size()), reinterpret_cast<jbyte *>(s.data()));
    return s;
}

}  // namespace

#define JNI_FN(ret, name) \
    extern "C" JNIEXPORT ret JNICALL Java_com_donnydon_musimax_audio_NativeOutput_##name

/** The names of the output devices, one per line, in UTF-8. */
JNI_FN(jbyteArray, nativeDevices)(JNIEnv *env, jobject) {
    std::string names;
    ma_context context;
    if (openContext(context, false)) {
        ma_device_info *all = nullptr;
        ma_uint32 count = 0;
        if (ma_context_get_devices(&context, &all, &count, nullptr, nullptr) == MA_SUCCESS) {
            for (ma_uint32 i = 0; i < count; i++) names += std::string(all[i].name) + "\n";
        }
        ma_context_uninit(&context);
    }
    auto n = static_cast<jsize>(names.size());
    jbyteArray out = env->NewByteArray(n);
    if (out) env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte *>(names.data()));
    return out;
}

/** Ends the process without running the libraries' exit handlers. */
JNI_FN(void, nativeLeave)(JNIEnv *, jobject) { std::_Exit(0); }

JNI_FN(jlong, nativeOpen)(JNIEnv *env, jobject, jbyteArray name, jboolean silent, jint silentRate) {
    auto *o = new Output();
    if (!o->open(text(env, name), silent, silentRate)) {
        delete o;
        return 0;
    }
    return reinterpret_cast<jlong>(o);
}

JNI_FN(jint, nativeRate)(JNIEnv *, jobject, jlong h) { return output(h)->rate(); }
JNI_FN(jlong, nativePlayed)(JNIEnv *, jobject, jlong h) { return output(h)->played(); }
JNI_FN(jint, nativeSpace)(JNIEnv *, jobject, jlong h) { return output(h)->space(); }
JNI_FN(jint, nativeUnderruns)(JNIEnv *, jobject, jlong h) { return output(h)->underruns(); }
JNI_FN(jboolean, nativeRunning)(JNIEnv *, jobject, jlong h) { return output(h)->alive(); }
JNI_FN(void, nativeVolume)(JNIEnv *, jobject, jlong h, jfloat v) { output(h)->setVolume(v); }
JNI_FN(jboolean, nativeStart)(JNIEnv *, jobject, jlong h) { return output(h)->start(); }
JNI_FN(void, nativeStop)(JNIEnv *, jobject, jlong h) { output(h)->stop(); }
JNI_FN(jlong, nativeFlush)(JNIEnv *, jobject, jlong h, jboolean fadeIn) { return output(h)->flush(fadeIn); }
JNI_FN(jlong, nativeFinish)(JNIEnv *, jobject, jlong h) { return output(h)->finish(); }

JNI_FN(jlong, nativeWrite)(JNIEnv *env, jobject, jlong h, jfloatArray samples, jint frames, jint rate) {
    thread_local std::vector<float> scratch;
    scratch.resize(static_cast<size_t>(frames) * kChannels);
    env->GetFloatArrayRegion(samples, 0, frames * kChannels, scratch.data());
    return output(h)->write(scratch.data(), frames, rate);
}

JNI_FN(jint, nativePeek)(JNIEnv *env, jobject, jlong h, jfloatArray samples, jint frames) {
    float buffer[1024 * kChannels];
    const int n = output(h)->peek(buffer, std::min(frames, 1024));
    env->SetFloatArrayRegion(samples, 0, n * kChannels, buffer);
    return n;
}

/** Everything a silent output has played. Only once it is stopped. */
JNI_FN(jfloatArray, nativeCaptured)(JNIEnv *env, jobject, jlong h) {
    const auto &c = output(h)->captured();
    auto n = static_cast<jsize>(c.size());
    jfloatArray out = env->NewFloatArray(n);
    if (out) env->SetFloatArrayRegion(out, 0, n, c.data());
    return out;
}

JNI_FN(void, nativeClose)(JNIEnv *, jobject, jlong h) { delete output(h); }
