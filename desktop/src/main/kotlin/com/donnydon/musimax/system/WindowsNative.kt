package com.donnydon.musimax.system

import com.donnydon.musimax.audio.NativeLibrary

/** Windows' own functions, in windows.cpp. */
object WindowsNative {
    const val FOLDER = 0
    const val OPEN = 1
    const val SAVE = 2

    init {
        NativeLibrary.load()
    }

    /** Receives the media keys and what is clicked in Windows' media panel. Called on Windows' threads. */
    @Volatile var commands: ((kind: Int, value: Long) -> Unit)? = null

    @JvmStatic
    @Suppress("unused") // From C++.
    fun onCommand(kind: Int, value: Long) {
        commands?.invoke(kind, value)
    }

    @JvmStatic external fun nativeConnect(window: Long): Boolean
    @JvmStatic external fun nativeSong(title: String, artist: String, album: String, cover: String?)
    @JvmStatic external fun nativeState(status: Int, hasNext: Boolean, shuffle: Boolean, repeat: Int, positionMs: Long, durationMs: Long)

    @JvmStatic external fun nativeTitleBar(window: Long, dark: Boolean, color: Int)
    @JvmStatic external fun nativeRoundCorners(window: Long)
    @JvmStatic external fun nativeLetOthersToFront()
    @JvmStatic external fun nativePick(kind: Int, owner: Long, title: String, name: String, types: String, folder: String): String?
}
