// The MilkDrop visuals: projectM draws them with OpenGL where nobody sees it, and the app shows the
// picture in its own window. So its controls can lie on top, and it needs no second window.
//
// This is a library of its own, loaded once the visuals are first opened. Everything has to happen
// on the thread that opened them, as OpenGL wants it.

#define GLEW_STATIC
#define PROJECTM_STATIC_DEFINE
#include <GL/glew.h>
#include <GL/wglew.h>

#include <jni.h>
#include <projectM-4/projectM.h>

#include <algorithm>
#include <chrono>
#include <cstring>
#include <string>
#include <vector>

namespace {

GLuint screen = 0;  // What projectM believes to be the window.
PFNGLBINDFRAMEBUFFERPROC bindFramebuffer = nullptr;

/** projectM always draws its result to the window, framebuffer 0. A hidden window has no pixels to draw to. */
void GLAPIENTRY bindOurs(GLenum target, GLuint framebuffer) { bindFramebuffer(target, framebuffer ? framebuffer : screen); }

class Visuals {
public:
    /** Null if all is well, or else what is missing. */
    const char *open(const std::string &textures) {
        WNDCLASSW type{};
        type.style = CS_OWNDC;
        type.lpfnWndProc = DefWindowProcW;
        type.hInstance = GetModuleHandleW(nullptr);
        type.lpszClassName = L"MusiMaxVisuals";
        RegisterClassW(&type);  // Fails the second time, as it's already there.
        window_ = CreateWindowExW(0, type.lpszClassName, L"", WS_POPUP, 0, 0, 1, 1, HWND_MESSAGE, nullptr, type.hInstance, nullptr);
        if (!window_) return "No window";
        device_ = GetDC(window_);
        PIXELFORMATDESCRIPTOR format{};
        format.nSize = sizeof format;
        format.nVersion = 1;
        format.dwFlags = PFD_DRAW_TO_WINDOW | PFD_SUPPORT_OPENGL | PFD_DOUBLEBUFFER;
        format.iPixelType = PFD_TYPE_RGBA;
        format.cColorBits = 32;
        if (!SetPixelFormat(device_, ChoosePixelFormat(device_, &format), &format)) return "No pixel format";

        // Only an old context can say how to make a new one.
        HGLRC old = wglCreateContext(device_);
        if (!old || !wglMakeCurrent(device_, old)) return "No OpenGL";
        auto create = reinterpret_cast<PFNWGLCREATECONTEXTATTRIBSARBPROC>(reinterpret_cast<void *>(wglGetProcAddress("wglCreateContextAttribsARB")));
        const int wanted[] = {WGL_CONTEXT_MAJOR_VERSION_ARB, 3, WGL_CONTEXT_MINOR_VERSION_ARB, 3,
                              WGL_CONTEXT_PROFILE_MASK_ARB, WGL_CONTEXT_CORE_PROFILE_BIT_ARB, 0};
        context_ = create ? create(device_, nullptr, wanted) : nullptr;
        wglMakeCurrent(nullptr, nullptr);
        wglDeleteContext(old);
        if (!context_ || !wglMakeCurrent(device_, context_)) return "No OpenGL 3.3";
        glewExperimental = GL_TRUE;
        if (glewInit() != GLEW_OK) return "No OpenGL functions";
        if (__glewBindFramebuffer != bindOurs) {
            bindFramebuffer = __glewBindFramebuffer;
            __glewBindFramebuffer = bindOurs;
        }

        glGenFramebuffers(1, &screen);
        glGenRenderbuffers(1, &pixels_);
        glGenBuffers(kDelay, buffers_);
        projectm_ = projectm_create();
        if (!projectm_) return "No projectM";
        projectm_set_preset_switch_failed_event_callback(projectm_, [](const char *, const char *why, void *self) {
            static_cast<Visuals *>(self)->failure_ = why && *why ? why : "?";
        }, this);
        const char *paths[] = {textures.c_str()};
        projectm_set_texture_search_paths(projectm_, paths, 1);
        // The app decides when to go on.
        projectm_set_preset_locked(projectm_, true);
        projectm_set_hard_cut_enabled(projectm_, false);
        projectm_set_mesh_size(projectm_, 64, 48);
        projectm_set_aspect_correction(projectm_, true);
        return nullptr;
    }

    ~Visuals() {
        if (projectm_) projectm_destroy(projectm_);
        if (context_) {
            glDeleteBuffers(kDelay, buffers_);
            glDeleteRenderbuffers(1, &pixels_);
            glDeleteFramebuffers(1, &screen);
            screen = 0;
            wglMakeCurrent(nullptr, nullptr);
            wglDeleteContext(context_);
        }
        if (window_) {
            ReleaseDC(window_, device_);
            DestroyWindow(window_);
        }
    }

    /** Empty if the preset works. If it doesn't, the one before stays. */
    std::string load(const std::string &preset, double blend, double seconds) {
        failure_.clear();
        projectm_set_preset_duration(projectm_, seconds);
        projectm_set_soft_cut_duration(projectm_, blend);
        projectm_load_preset_data(projectm_, preset.c_str(), blend > 0);
        return failure_;
    }

    /**
     * Draws the next picture to [sound], and copies one drawn a moment ago to [out], rows from the
     * bottom up: waiting for the newest would hold up everything. Returns for how many milliseconds
     * the graphics card kept it waiting all the same, or -1 if there is no picture yet.
     */
    float frame(int width, int height, const float *sound, int samples, void *out) {
        MSG message;
        while (PeekMessageW(&message, window_, 0, 0, PM_REMOVE)) DispatchMessageW(&message);
        if (width != width_ || height != height_) resize(width, height);
        if (samples > 0) projectm_pcm_add_float(projectm_, sound, static_cast<unsigned>(samples), PROJECTM_STEREO);
        bindFramebuffer(GL_FRAMEBUFFER, screen);
        projectm_opengl_render_frame(projectm_);

        bindFramebuffer(GL_READ_FRAMEBUFFER, screen);
        glReadBuffer(GL_COLOR_ATTACHMENT0);
        glPixelStorei(GL_PACK_ALIGNMENT, 4);
        glBindBuffer(GL_PIXEL_PACK_BUFFER, buffers_[drawn_ % kDelay]);
        glReadPixels(0, 0, width_, height_, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, nullptr);
        drawn_++;
        float waited = -1;
        if (drawn_ >= kDelay) {
            glBindBuffer(GL_PIXEL_PACK_BUFFER, buffers_[drawn_ % kDelay]);
            const size_t size = static_cast<size_t>(width_) * height_ * 4;
            const auto before = std::chrono::steady_clock::now();
            if (const void *from = glMapBufferRange(GL_PIXEL_PACK_BUFFER, 0, static_cast<GLsizeiptr>(size), GL_MAP_READ_BIT)) {
                waited = std::chrono::duration<float, std::milli>(std::chrono::steady_clock::now() - before).count();
                std::memcpy(out, from, size);
                glUnmapBuffer(GL_PIXEL_PACK_BUFFER);
            }
        }
        glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
        glFlush();
        return waited;
    }

private:
    static constexpr int kDelay = 2;

    HWND window_ = nullptr;
    HDC device_ = nullptr;
    HGLRC context_ = nullptr;
    projectm_handle projectm_ = nullptr;
    std::string failure_;
    GLuint pixels_ = 0;
    GLuint buffers_[kDelay]{};
    int width_ = 0;
    int height_ = 0;
    int drawn_ = 0;  // Since the size last changed.

    void resize(int width, int height) {
        width_ = width;
        height_ = height;
        drawn_ = 0;
        glBindRenderbuffer(GL_RENDERBUFFER, pixels_);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, width, height);
        bindFramebuffer(GL_FRAMEBUFFER, screen);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, pixels_);
        for (GLuint b : buffers_) {
            glBindBuffer(GL_PIXEL_PACK_BUFFER, b);
            glBufferData(GL_PIXEL_PACK_BUFFER, static_cast<GLsizeiptr>(width) * height * 4, nullptr, GL_STREAM_READ);
        }
        glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
        projectm_set_window_size(projectm_, static_cast<size_t>(width), static_cast<size_t>(height));
    }
};

std::string text(JNIEnv *env, jbyteArray bytes) {
    std::string s(static_cast<size_t>(env->GetArrayLength(bytes)), '\0');
    env->GetByteArrayRegion(bytes, 0, static_cast<jsize>(s.size()), reinterpret_cast<jbyte *>(s.data()));
    return s;
}

jbyteArray bytes(JNIEnv *env, const std::string &s) {
    auto n = static_cast<jsize>(s.size());
    jbyteArray out = env->NewByteArray(n);
    if (out) env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte *>(s.data()));
    return out;
}

}  // namespace

#define JNI_FN(type, name) extern "C" JNIEXPORT type JNICALL Java_com_donnydon_musimax_visuals_NativeVisuals_##name

/** Throws if this computer can't do it. */
JNI_FN(jlong, nativeOpen)(JNIEnv *env, jobject, jbyteArray textures) {
    auto *v = new Visuals();
    if (const char *missing = v->open(text(env, textures))) {
        delete v;
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), missing);
        return 0;
    }
    return reinterpret_cast<jlong>(v);
}

/** What the graphics card calls itself. */
JNI_FN(jbyteArray, nativeCard)(JNIEnv *env, jobject) {
    auto *name = reinterpret_cast<const char *>(glGetString(GL_RENDERER));
    return bytes(env, name ? name : "");
}

JNI_FN(jbyteArray, nativeLoad)(JNIEnv *env, jobject, jlong h, jbyteArray preset, jdouble blend, jdouble seconds) {
    return bytes(env, reinterpret_cast<Visuals *>(h)->load(text(env, preset), blend, seconds));
}

JNI_FN(jfloat, nativeFrame)(JNIEnv *env, jobject, jlong h, jint width, jint height, jfloatArray sound, jint samples, jlong out) {
    float buffer[2 * 1024];
    samples = std::min(samples, 1024);
    env->GetFloatArrayRegion(sound, 0, samples * 2, buffer);
    return reinterpret_cast<Visuals *>(h)->frame(width, height, buffer, samples, reinterpret_cast<void *>(out));
}

/** Someone is watching: the screen stays on for now. */
JNI_FN(void, nativeAwake)(JNIEnv *, jobject) { SetThreadExecutionState(ES_DISPLAY_REQUIRED | ES_SYSTEM_REQUIRED); }

JNI_FN(void, nativeClose)(JNIEnv *, jobject, jlong h) { delete reinterpret_cast<Visuals *>(h); }
