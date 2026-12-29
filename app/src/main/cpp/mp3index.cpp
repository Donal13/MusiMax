// Finds where every second of an MP3 file starts.
//
// MP3 has no index. Files with a variable bitrate carry at best a table of 100 rounded points,
// which in a twenty-hour book can be minutes off. Walking the frame headers gives exact times.

#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <cerrno>
#include <cstdint>
#include <cstring>
#include <vector>

namespace {

class Reader {
public:
    explicit Reader(int fd) : fd_(fd), buffer_(256 * 1024) {}
    ~Reader() { close(fd_); }
    Reader(const Reader &) = delete;
    Reader &operator=(const Reader &) = delete;

    /** [len] bytes at [pos], or null past the end of the file. */
    const uint8_t *at(int64_t pos, size_t len) {
        if (pos < start_ || pos + static_cast<int64_t>(len) > start_ + static_cast<int64_t>(filled_)) {
            start_ = pos;
            filled_ = 0;
            while (filled_ < buffer_.size()) {
                ssize_t n = pread64(fd_, buffer_.data() + filled_, buffer_.size() - filled_,
                                    pos + static_cast<int64_t>(filled_));
                if (n < 0 && errno == EINTR) continue;
                if (n <= 0) break;
                filled_ += static_cast<size_t>(n);
            }
            if (filled_ < len) return nullptr;
        }
        return buffer_.data() + (pos - start_);
    }

private:
    int fd_;
    std::vector<uint8_t> buffer_;
    int64_t start_ = 0;
    size_t filled_ = 0;
};

struct Frame {
    int size = 0;     // 0 when this isn't a layer III frame.
    int samples = 0;
    int rate = 0;
    bool mpeg1 = false;
    bool mono = false;
};

Frame parse(const uint8_t *h) {
    static const int kRates[3] = {44100, 48000, 32000};
    static const int kBits1[15] = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
    static const int kBits2[15] = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};
    Frame f;
    if (!h || h[0] != 0xFF || (h[1] & 0xE0) != 0xE0) return f;
    int version = (h[1] >> 3) & 3;  // 0: MPEG 2.5, 2: MPEG 2, 3: MPEG 1
    int layer = (h[1] >> 1) & 3;    // 1: layer III
    int bits = h[2] >> 4;
    int rate = (h[2] >> 2) & 3;
    if (version == 1 || layer != 1 || bits == 0 || bits == 15 || rate == 3) return f;
    f.mpeg1 = version == 3;
    f.mono = (h[3] >> 6) == 3;
    f.rate = kRates[rate] >> (version == 3 ? 0 : version == 2 ? 1 : 2);
    f.samples = f.mpeg1 ? 1152 : 576;
    int kbps = f.mpeg1 ? kBits1[bits] : kBits2[bits];
    f.size = f.samples / 8 * kbps * 1000 / f.rate + ((h[2] >> 1) & 1);
    return f;
}

/** The frame at [pos], if [count] frames of the same kind follow each other from there. */
Frame confirmed(Reader &r, int64_t pos, int rate, int count) {
    Frame first = parse(r.at(pos, 4));
    if (first.size == 0 || (rate != 0 && first.rate != rate)) return {};
    int64_t next = pos + first.size;
    for (int i = 1; i < count; i++) {
        Frame f = parse(r.at(next, 4));
        if (f.size == 0 || f.rate != first.rate) return {};
        next += f.size;
    }
    return first;
}

/** Whether a frame holds encoder information instead of sound. */
bool isInfoFrame(Reader &r, int64_t pos, const Frame &f) {
    const uint8_t *d = r.at(pos, static_cast<size_t>(f.size));
    if (!d) return false;
    int xing = f.mpeg1 ? (f.mono ? 21 : 36) : (f.mono ? 13 : 21);
    auto has = [&](int at, const char *tag) { return at + 4 <= f.size && memcmp(d + at, tag, 4) == 0; };
    return has(xing, "Xing") || has(xing, "Info") || has(36, "VBRI");
}

/** Pairs of time in microseconds and byte position, about one a second; the last is the end. */
std::vector<jlong> index(int fd) {
    Reader r(fd);
    int64_t pos = 0;
    while (const uint8_t *h = r.at(pos, 10)) {
        if (memcmp(h, "ID3", 3) != 0) break;
        int64_t size = (h[6] & 0x7F) << 21 | (h[7] & 0x7F) << 14 | (h[8] & 0x7F) << 7 | (h[9] & 0x7F);
        pos += 10 + size + ((h[5] & 0x10) ? 10 : 0);
    }

    std::vector<jlong> points;
    int64_t samples = 0;
    int64_t nextPoint = 0;
    int rate = 0;
    bool synced = false;
    int searched = 0;
    while (true) {
        Frame f;
        if (synced) {
            f = parse(r.at(pos, 4));
            if (f.size == 0 || f.rate != rate) {
                synced = false;
                continue;
            }
        } else {
            if (!r.at(pos, 4)) break;
            f = confirmed(r, pos, rate, rate == 0 ? 4 : 2);
            if (f.size == 0) {
                pos++;
                // Not an MP3 file after all.
                if (rate == 0 && ++searched > 1024 * 1024) return {};
                continue;
            }
            synced = true;
            if (rate == 0) {
                rate = f.rate;
                if (isInfoFrame(r, pos, f)) {
                    pos += f.size;
                    continue;
                }
            }
        }
        if (samples >= nextPoint) {
            points.push_back(samples * 1000000 / rate);
            points.push_back(pos);
            nextPoint = samples + rate;
        }
        samples += f.samples;
        pos += f.size;
    }
    if (points.empty()) return {};
    points.push_back(samples * 1000000 / rate);
    points.push_back(pos);
    return points;
}

}  // namespace

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_donnydon_musimax_audio_NativeAudio_nativeMp3Index(JNIEnv *env, jobject, jint fd) {
    std::vector<jlong> points = index(fd);
    if (points.empty()) return nullptr;
    auto n = static_cast<jsize>(points.size());
    jlongArray out = env->NewLongArray(n);
    if (out) env->SetLongArrayRegion(out, 0, n, points.data());
    return out;
}
