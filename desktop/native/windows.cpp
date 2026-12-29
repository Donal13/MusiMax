// What MusiMax asks of Windows itself: the media keys and the panel that shows what is playing
// (System Media Transport Controls), its own file dialogs, and a title bar in the app's colours.
//
// The WinRT interfaces are written out here, as far as they are used, because the compiler's
// headers don't have them. Their order and numbers are Windows' own and can't be changed.

#ifdef _WIN32

#include <jni.h>
#include <windows.h>

#include <dwmapi.h>
#include <inspectable.h>
#include <roapi.h>
#include <shcore.h>
#include <shlobj.h>
#include <shobjidl.h>
#include <systemmediatransportcontrolsinterop.h>
#include <winstring.h>

#include <atomic>
#include <string>
#include <vector>

namespace {

JavaVM *javaVm = nullptr;
jclass mediaClass = nullptr;
jmethodID onCommand = nullptr;

// ---- WinRT interfaces --------------------------------------------------------------------------

struct Time { INT64 ticks; };  // 100 nanoseconds each.
struct Token { INT64 value; };

struct IMusicProperties : IInspectable {
    virtual HRESULT STDMETHODCALLTYPE get_Title(HSTRING *) = 0;
    virtual HRESULT STDMETHODCALLTYPE put_Title(HSTRING) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_AlbumArtist(HSTRING *) = 0;
    virtual HRESULT STDMETHODCALLTYPE put_AlbumArtist(HSTRING) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_Artist(HSTRING *) = 0;
    virtual HRESULT STDMETHODCALLTYPE put_Artist(HSTRING) = 0;
};

struct IMusicProperties2 : IInspectable {
    virtual HRESULT STDMETHODCALLTYPE get_AlbumTitle(HSTRING *) = 0;
    virtual HRESULT STDMETHODCALLTYPE put_AlbumTitle(HSTRING) = 0;
};
constexpr GUID kMusicProperties2{0x00368462, 0x97d3, 0x44b9, {0xb0, 0x0f, 0x00, 0x8a, 0xfc, 0xef, 0xaf, 0x18}};

struct IUpdater : IInspectable {
    virtual HRESULT STDMETHODCALLTYPE get_Type(int *) = 0;
    virtual HRESULT STDMETHODCALLTYPE put_Type(int) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_AppMediaId(HSTRING *) = 0;
    virtual HRESULT STDMETHODCALLTYPE put_AppMediaId(HSTRING) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_Thumbnail(IInspectable **) = 0;
    virtual HRESULT STDMETHODCALLTYPE put_Thumbnail(IInspectable *) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_MusicProperties(IMusicProperties **) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_VideoProperties(IInspectable **) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_ImageProperties(IInspectable **) = 0;
    virtual HRESULT STDMETHODCALLTYPE CopyFromFileAsync(int, IInspectable *, IInspectable **) = 0;
    virtual HRESULT STDMETHODCALLTYPE ClearAll() = 0;
    virtual HRESULT STDMETHODCALLTYPE Update() = 0;
};

struct IControls : IInspectable {
    virtual HRESULT STDMETHODCALLTYPE get_PlaybackStatus(int *) = 0;
    virtual HRESULT STDMETHODCALLTYPE put_PlaybackStatus(int) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_DisplayUpdater(IUpdater **) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_SoundLevel(int *) = 0;
#define FLAG(name) \
    virtual HRESULT STDMETHODCALLTYPE get_##name(boolean *) = 0; \
    virtual HRESULT STDMETHODCALLTYPE put_##name(boolean) = 0;
    FLAG(IsEnabled)
    FLAG(IsPlayEnabled)
    FLAG(IsStopEnabled)
    FLAG(IsPauseEnabled)
    FLAG(IsRecordEnabled)
    FLAG(IsFastForwardEnabled)
    FLAG(IsRewindEnabled)
    FLAG(IsPreviousEnabled)
    FLAG(IsNextEnabled)
    FLAG(IsChannelUpEnabled)
    FLAG(IsChannelDownEnabled)
    virtual HRESULT STDMETHODCALLTYPE add_ButtonPressed(IUnknown *, Token *) = 0;
    virtual HRESULT STDMETHODCALLTYPE remove_ButtonPressed(Token) = 0;
    virtual HRESULT STDMETHODCALLTYPE add_PropertyChanged(IUnknown *, Token *) = 0;
    virtual HRESULT STDMETHODCALLTYPE remove_PropertyChanged(Token) = 0;
};
constexpr GUID kControls{0x99fa3ff4, 0x1742, 0x42a6, {0x90, 0x2e, 0x08, 0x7d, 0x41, 0xf9, 0x65, 0xec}};

struct ITimeline : IInspectable {
#define TIME(name) \
    virtual HRESULT STDMETHODCALLTYPE get_##name(Time *) = 0; \
    virtual HRESULT STDMETHODCALLTYPE put_##name(Time) = 0;
    TIME(StartTime)
    TIME(EndTime)
    TIME(MinSeekTime)
    TIME(MaxSeekTime)
    TIME(Position)
};
constexpr GUID kTimeline{0x5125316a, 0xc3a2, 0x475b, {0x85, 0x07, 0x93, 0x53, 0x4d, 0xc8, 0x8f, 0x15}};

struct IControls2 : IInspectable {
    virtual HRESULT STDMETHODCALLTYPE get_AutoRepeatMode(int *) = 0;
    virtual HRESULT STDMETHODCALLTYPE put_AutoRepeatMode(int) = 0;
    FLAG(ShuffleEnabled)
    virtual HRESULT STDMETHODCALLTYPE get_PlaybackRate(double *) = 0;
    virtual HRESULT STDMETHODCALLTYPE put_PlaybackRate(double) = 0;
    virtual HRESULT STDMETHODCALLTYPE UpdateTimelineProperties(ITimeline *) = 0;
#define EVENT(name) \
    virtual HRESULT STDMETHODCALLTYPE add_##name(IUnknown *, Token *) = 0; \
    virtual HRESULT STDMETHODCALLTYPE remove_##name(Token) = 0;
    EVENT(PlaybackPositionChangeRequested)
    EVENT(PlaybackRateChangeRequested)
    EVENT(ShuffleEnabledChangeRequested)
    EVENT(AutoRepeatModeChangeRequested)
};
constexpr GUID kControls2{0xea98d2f6, 0x7f3c, 0x4af2, {0xa5, 0x86, 0x72, 0x88, 0x98, 0x08, 0xef, 0xb1}};

struct IStreamReferences : IInspectable {
    virtual HRESULT STDMETHODCALLTYPE CreateFromFile(IInspectable *, IInspectable **) = 0;
    virtual HRESULT STDMETHODCALLTYPE CreateFromUri(IInspectable *, IInspectable **) = 0;
    virtual HRESULT STDMETHODCALLTYPE CreateFromStream(IUnknown *, IInspectable **) = 0;
};
constexpr GUID kStreamReferences{0x857309dc, 0x3fbf, 0x4e7d, {0x98, 0x6f, 0xef, 0x3b, 0x1a, 0x07, 0xa9, 0x64}};
constexpr GUID kRandomAccessStream{0x905a0fe1, 0xbc53, 0x11df, {0x8c, 0x49, 0x00, 0x1e, 0x4f, 0xc6, 0x86, 0xda}};

/** The arguments of all four events have one property, which is one value. */
struct IEventArgs : IInspectable {
    virtual HRESULT STDMETHODCALLTYPE get_Value(void *) = 0;
};

// The handlers' ids: TypedEventHandler<SystemMediaTransportControls, ...EventArgs>.
constexpr GUID kButtonHandler{0x0557e996, 0x7b23, 0x5bae, {0xaa, 0x81, 0xea, 0x0d, 0x67, 0x11, 0x43, 0xa4}};
constexpr GUID kPositionHandler{0x44e34f15, 0xbdc0, 0x50a7, {0xac, 0xe4, 0x39, 0xe9, 0x1f, 0xb7, 0x53, 0xf1}};
constexpr GUID kShuffleHandler{0x17ecea80, 0x27e4, 0x5dae, {0xab, 0xb4, 0xc8, 0x58, 0xad, 0x1c, 0x53, 0x07}};
constexpr GUID kRepeatHandler{0xa6214bde, 0x02d5, 0x55b3, {0xab, 0x0d, 0xc6, 0x03, 0x1b, 0xe7, 0x0d, 0xa1}};
constexpr GUID kAgileObject{0x94ea2b94, 0xe9cc, 0x49e0, {0xc0, 0xff, 0xee, 0x64, 0xca, 0x8f, 0x5b, 0x90}};

// ---- Helpers -----------------------------------------------------------------------------------

/** Releases a COM object at the end of its scope. */
template <typename T>
struct Ptr {
    T *p = nullptr;
    Ptr() = default;
    Ptr(const Ptr &) = delete;
    Ptr &operator=(const Ptr &) = delete;
    ~Ptr() { reset(); }
    void reset() {
        if (p) p->Release();
        p = nullptr;
    }
    T *operator->() const { return p; }
    explicit operator bool() const { return p != nullptr; }
    void **out() { return reinterpret_cast<void **>(&p); }
};

struct Text {
    HSTRING h = nullptr;
    explicit Text(const std::wstring &s) { WindowsCreateString(s.c_str(), static_cast<UINT32>(s.size()), &h); }
    Text(const Text &) = delete;
    ~Text() { WindowsDeleteString(h); }
};

std::wstring wide(JNIEnv *env, jstring s) {
    if (!s) return {};
    const jchar *chars = env->GetStringChars(s, nullptr);
    std::wstring out(reinterpret_cast<const wchar_t *>(chars), static_cast<size_t>(env->GetStringLength(s)));
    env->ReleaseStringChars(s, chars);
    return out;
}

jstring toJava(JNIEnv *env, const wchar_t *s) {
    return env->NewString(reinterpret_cast<const jchar *>(s), static_cast<jsize>(wcslen(s)));
}

// Commands as Kotlin knows them. Buttons are passed on with Windows' own numbers.
enum Command { kButton = 0, kSeek = 1, kShuffle = 2, kRepeat = 3 };

/** Tells Kotlin. Windows calls from threads of its own. */
void tell(Command command, jlong value) {
    JNIEnv *env = nullptr;
    bool attached = false;
    if (javaVm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (javaVm->AttachCurrentThreadAsDaemon(reinterpret_cast<void **>(&env), nullptr) != JNI_OK) return;
        attached = true;
    }
    env->CallStaticVoidMethod(mediaClass, onCommand, static_cast<jint>(command), value);
    if (env->ExceptionCheck()) env->ExceptionClear();
    if (attached) javaVm->DetachCurrentThread();
}

/** Windows calls Invoke by its place, the fourth, so nothing else virtual may come before it. */
struct IHandler : public IUnknown {
    virtual HRESULT STDMETHODCALLTYPE Invoke(IInspectable *, IEventArgs *args) = 0;
};

/** Receives one kind of event. */
class Handler final : public IHandler {
public:
    Handler(const GUID &id, Command command) : id_(id), command_(command) {}

    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void **out) override {
        if (iid == id_ || iid == IID_IUnknown || iid == kAgileObject) {
            *out = this;
            AddRef();
            return S_OK;
        }
        *out = nullptr;
        return E_NOINTERFACE;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return ++count_; }
    ULONG STDMETHODCALLTYPE Release() override {
        ULONG left = --count_;
        if (left == 0) delete this;
        return left;
    }
    HRESULT STDMETHODCALLTYPE Invoke(IInspectable *, IEventArgs *args) override {
        INT64 value = 0;  // Room for the largest; the smaller ones fill its low bytes.
        if (args && SUCCEEDED(args->get_Value(&value))) {
            tell(command_, command_ == kSeek ? value / 10'000 : value);
        }
        return S_OK;
    }

private:
    ~Handler() = default;

    const GUID id_;
    const Command command_;
    std::atomic<ULONG> count_{1};
};

// ---- Media controls ----------------------------------------------------------------------------

/** All calls come from one Kotlin thread. */
struct Media {
    Ptr<IControls> controls;
    Ptr<IControls2> controls2;
    Ptr<IUpdater> updater;
} *media = nullptr;

bool connect(HWND window) {
    RoInitialize(RO_INIT_MULTITHREADED);
    Text name(L"Windows.Media.SystemMediaTransportControls");
    Ptr<ISystemMediaTransportControlsInterop> interop;
    if (FAILED(RoGetActivationFactory(name.h, __uuidof(ISystemMediaTransportControlsInterop), interop.out()))) return false;
    auto *m = new Media();
    if (FAILED(interop->GetForWindow(window, kControls, m->controls.out())) ||
        FAILED(m->controls->QueryInterface(kControls2, m->controls2.out())) ||
        FAILED(m->controls->get_DisplayUpdater(&m->updater.p))) {
        delete m;
        return false;
    }
    media = m;
    m->controls->put_IsPlayEnabled(true);
    m->controls->put_IsPauseEnabled(true);
    m->controls->put_IsStopEnabled(true);
    auto listen = [](const GUID &id, Command command, auto add) {
        auto *handler = new Handler(id, command);
        Token token{};
        add(handler, &token);
        handler->Release();
    };
    listen(kButtonHandler, kButton, [&](IUnknown *h, Token *t) { m->controls->add_ButtonPressed(h, t); });
    listen(kPositionHandler, kSeek, [&](IUnknown *h, Token *t) { m->controls2->add_PlaybackPositionChangeRequested(h, t); });
    listen(kShuffleHandler, kShuffle, [&](IUnknown *h, Token *t) { m->controls2->add_ShuffleEnabledChangeRequested(h, t); });
    listen(kRepeatHandler, kRepeat, [&](IUnknown *h, Token *t) { m->controls2->add_AutoRepeatModeChangeRequested(h, t); });
    return true;
}

void showSong(const std::wstring &title, const std::wstring &artist, const std::wstring &album, const std::wstring &cover) {
    IUpdater *u = media->updater.p;
    u->ClearAll();
    u->put_Type(1);  // Music.
    Ptr<IMusicProperties> music;
    if (SUCCEEDED(u->get_MusicProperties(&music.p))) {
        music->put_Title(Text(title).h);
        music->put_Artist(Text(artist).h);
        Ptr<IMusicProperties2> more;
        if (SUCCEEDED(music->QueryInterface(kMusicProperties2, more.out()))) more->put_AlbumTitle(Text(album).h);
    }
    if (!cover.empty()) {
        Ptr<IUnknown> stream;
        Ptr<IStreamReferences> references;
        Ptr<IInspectable> picture;
        if (SUCCEEDED(CreateRandomAccessStreamOnFile(cover.c_str(), 0, kRandomAccessStream, stream.out())) &&
            SUCCEEDED(RoGetActivationFactory(Text(L"Windows.Storage.Streams.RandomAccessStreamReference").h, kStreamReferences, references.out())) &&
            SUCCEEDED(references->CreateFromStream(stream.p, &picture.p))) {
            u->put_Thumbnail(picture.p);
        }
    }
    u->Update();
}

void showTime(INT64 positionMs, INT64 durationMs) {
    Ptr<IInspectable> made;
    Ptr<ITimeline> t;
    if (FAILED(RoActivateInstance(Text(L"Windows.Media.SystemMediaTransportControlsTimelineProperties").h, &made.p)) ||
        FAILED(made->QueryInterface(kTimeline, t.out()))) {
        return;
    }
    Time end{durationMs * 10'000};
    t->put_StartTime({0});
    t->put_MinSeekTime({0});
    t->put_EndTime(end);
    t->put_MaxSeekTime(end);
    t->put_Position({positionMs * 10'000});
    media->controls2->UpdateTimelineProperties(t.p);
}

}  // namespace

#define JNI_FN(ret, name) \
    extern "C" JNIEXPORT ret JNICALL Java_com_donnydon_musimax_system_WindowsNative_##name

// ---- Media controls ----------------------------------------------------------------------------

JNI_FN(jboolean, nativeConnect)(JNIEnv *env, jclass self, jlong window) {
    env->GetJavaVM(&javaVm);
    mediaClass = static_cast<jclass>(env->NewGlobalRef(self));
    onCommand = env->GetStaticMethodID(self, "onCommand", "(IJ)V");
    return onCommand && connect(reinterpret_cast<HWND>(window));
}

JNI_FN(void, nativeSong)(JNIEnv *env, jclass, jstring title, jstring artist, jstring album, jstring cover) {
    if (media) showSong(wide(env, title), wide(env, artist), wide(env, album), wide(env, cover));
}

/** [status]: 3 playing, 4 paused, 0 nothing there. [repeat]: 0 off, 1 this song, 2 all. */
JNI_FN(void, nativeState)(JNIEnv *, jclass, jint status, jboolean hasNext, jboolean shuffle, jint repeat, jlong positionMs, jlong durationMs) {
    if (!media) return;
    media->controls->put_IsEnabled(status != 0);
    media->controls->put_PlaybackStatus(status);
    media->controls->put_IsNextEnabled(hasNext);
    media->controls->put_IsPreviousEnabled(status != 0);
    media->controls2->put_ShuffleEnabled(shuffle);
    media->controls2->put_AutoRepeatMode(repeat);
    showTime(positionMs, durationMs);
}

// ---- Window ------------------------------------------------------------------------------------

/** Colours the title bar, on Windows 11, or at least makes it dark, on Windows 10. [color] is 0xRRGGBB. */
JNI_FN(void, nativeTitleBar)(JNIEnv *, jclass, jlong window, jboolean dark, jint color) {
    auto w = reinterpret_cast<HWND>(window);
    BOOL isDark = dark;
    DwmSetWindowAttribute(w, 20 /* DWMWA_USE_IMMERSIVE_DARK_MODE */, &isDark, sizeof isDark);
    COLORREF c = RGB(color >> 16 & 0xFF, color >> 8 & 0xFF, color & 0xFF);
    DwmSetWindowAttribute(w, 35 /* DWMWA_CAPTION_COLOR */, &c, sizeof c);
}

/** Rounds the corners of a window without a title bar, on Windows 11. */
JNI_FN(void, nativeRoundCorners)(JNIEnv *, jclass, jlong window) {
    int round = 2;
    DwmSetWindowAttribute(reinterpret_cast<HWND>(window), 33 /* DWMWA_WINDOW_CORNER_PREFERENCE */, &round, sizeof round);
}

/** Lets the running MusiMax come to the front, which only the program just started may allow. */
JNI_FN(void, nativeLetOthersToFront)(JNIEnv *, jclass) { AllowSetForegroundWindow(ASFW_ANY); }

// ---- File dialogs ------------------------------------------------------------------------------

/**
 * Asks for a folder (0), a file to open (1) or a file to save (2). [types] is "MP3 files|*.mp3;*.mp2",
 * [folder] where to start when Windows doesn't remember. Returns the path, or null. Blocks until answered.
 */
JNI_FN(jstring, nativePick)(JNIEnv *env, jclass, jint kind, jlong owner, jstring title, jstring name, jstring types, jstring folder) {
    HRESULT com = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED | COINIT_DISABLE_OLE1DDE);
    jstring result = nullptr;
    {
        Ptr<IFileDialog> dialog;
        if (SUCCEEDED(CoCreateInstance(kind == 2 ? CLSID_FileSaveDialog : CLSID_FileOpenDialog, nullptr, CLSCTX_INPROC_SERVER, IID_IFileDialog, dialog.out()))) {
            FILEOPENDIALOGOPTIONS options = 0;
            dialog->GetOptions(&options);
            options |= FOS_FORCEFILESYSTEM | FOS_NOCHANGEDIR | (kind == 0 ? FOS_PICKFOLDERS : 0);
            dialog->SetOptions(options);
            dialog->SetTitle(wide(env, title).c_str());
            std::wstring type = wide(env, types);
            size_t bar = type.find(L'|');
            if (kind != 0 && bar != std::wstring::npos) {
                std::wstring label = type.substr(0, bar), pattern = type.substr(bar + 1);
                COMDLG_FILTERSPEC specs[] = {{label.c_str(), pattern.c_str()}, {L"All files", L"*.*"}};
                dialog->SetFileTypes(2, specs);
                size_t dot = pattern.find(L'.');
                std::wstring extension = pattern.substr(dot + 1, pattern.find(L';') - dot - 1);
                if (kind == 2) dialog->SetDefaultExtension(extension.c_str());
            }
            std::wstring file = wide(env, name), start = wide(env, folder);
            if (!file.empty()) dialog->SetFileName(file.c_str());
            Ptr<IShellItem> at;
            if (!start.empty() && SUCCEEDED(SHCreateItemFromParsingName(start.c_str(), nullptr, IID_IShellItem, at.out()))) dialog->SetDefaultFolder(at.p);
            Ptr<IShellItem> chosen;
            if (SUCCEEDED(dialog->Show(reinterpret_cast<HWND>(owner))) && SUCCEEDED(dialog->GetResult(&chosen.p))) {
                PWSTR path = nullptr;
                if (SUCCEEDED(chosen->GetDisplayName(SIGDN_FILESYSPATH, &path))) {
                    result = toJava(env, path);
                    CoTaskMemFree(path);
                }
            }
        }
    }
    if (SUCCEEDED(com)) CoUninitialize();
    return result;
}

#endif
