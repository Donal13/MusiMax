// The few file functions the bridge needs, where Windows spells them differently.
#pragma once

#include <cerrno>
#include <cstdint>

#ifdef _WIN32

#include <fcntl.h>
#include <io.h>
#include <windows.h>

using ssize_t = SSIZE_T;

inline ssize_t readAt(int fd, void *buf, size_t len, int64_t pos) {
    OVERLAPPED at{};
    at.Offset = static_cast<DWORD>(pos);
    at.OffsetHigh = static_cast<DWORD>(pos >> 32);
    DWORD got = 0;
    if (ReadFile(reinterpret_cast<HANDLE>(_get_osfhandle(fd)), buf, static_cast<DWORD>(len), &got, &at)) return got;
    if (GetLastError() == ERROR_HANDLE_EOF) return 0;
    errno = EIO;
    return -1;
}

inline int64_t sizeOf(int fd) { return _filelengthi64(fd); }
inline void closeFile(int fd) { _close(fd); }
inline int duplicate(int fd) { return _dup(fd); }

/** Others may rename, replace or delete the file meanwhile, so a tag editor isn't held up by a playing song. */
inline int openFile(const wchar_t *path) {
    HANDLE h = CreateFileW(path, GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr,
                           OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (h == INVALID_HANDLE_VALUE) return -1;
    int fd = _open_osfhandle(reinterpret_cast<intptr_t>(h), _O_RDONLY | _O_BINARY);
    if (fd < 0) CloseHandle(h);
    return fd;
}

#else

#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

inline ssize_t readAt(int fd, void *buf, size_t len, int64_t pos) {
    ssize_t n;
    do {
        n = pread64(fd, buf, len, pos);
    } while (n < 0 && errno == EINTR);
    return n;
}

inline int64_t sizeOf(int fd) {
    struct stat64 st {};
    return fstat64(fd, &st) == 0 ? st.st_size : -1;
}
inline void closeFile(int fd) { close(fd); }
inline int duplicate(int fd) { return dup(fd); }
inline int openFile(const char *path) { return open(path, O_RDONLY | O_CLOEXEC); }

#endif
