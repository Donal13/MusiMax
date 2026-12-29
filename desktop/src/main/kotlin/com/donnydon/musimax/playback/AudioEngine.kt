package com.donnydon.musimax.playback

import com.donnydon.musimax.audio.NativeAudio
import com.donnydon.musimax.audio.SoundOut
import com.donnydon.musimax.audio.SoundProcessor
import com.donnydon.musimax.data.db.TrackEntity
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.locks.LockSupport
import kotlin.concurrent.thread

/**
 * Turns the queue into sound on a thread of its own: decodes, applies equalizer and levelling,
 * and writes to one stream that runs on from song to song, so songs join without a gap.
 *
 * What is written is heard a quarter of a second later. [marks] remembers which song starts where
 * in the stream, so everything reported is about the sound that is heard.
 */
class AudioEngine(
    private val sound: SoundProcessor,
    /** The volume factor that evens out a song. */
    private val levelOf: (TrackEntity) -> Float,
    private val openOutput: () -> SoundOut?,
    private val events: Events,
) : AutoCloseable {
    /** Called on the engine's thread, so hand it over and return. */
    interface Events {
        /** This song is heard now, having followed the one before by itself. */
        fun onSong(entry: QueueEntry)

        /** The last song has ended and nothing follows. */
        fun onEnd(last: QueueEntry)
        fun onUnplayable(entry: QueueEntry, missing: Boolean)
        fun onNoOutput()
    }

    /** What plays after a song. A snapshot, so the thread can ask at any moment. */
    @Volatile private var after: (QueueEntry) -> QueueEntry? = { null }

    @Volatile var positionMs = 0L
        private set

    /** What is being heard. See [SoundOut.peek]. */
    fun hear(samples: FloatArray, frames: Int): Int = out?.peek(samples, frames) ?: 0

    /** Between 0 and 1. */
    @Volatile var volume = 1f

    private class Song(val entry: QueueEntry, val decoder: NativeAudio.Decoder) {
        val rate = decoder.sampleRate
        val start = entry.track.startMs * rate / 1000
        val end = if (entry.track.endMs > 0) entry.track.endMs * rate / 1000 else Long.MAX_VALUE
        var at = start

        fun seek(ms: Long): Boolean {
            at = (start + ms * rate / 1000).coerceAtMost(end)
            return decoder.seek(at)
        }
    }

    /** A song waiting to be played. Its file isn't opened before that. */
    private var parked: Pair<QueueEntry, Long>? = null

    private class Mark(val place: Long, val entry: QueueEntry, val positionMs: Long)

    private val commands = ConcurrentLinkedQueue<() -> Unit>()
    @Volatile private var out: SoundOut? = null
    private var playing = false
    private var closed = false

    /** The song being decoded, which can be ahead of the one being heard. */
    private var song: Song? = null

    /** From the song that is heard to the one being decoded. */
    private val marks = ArrayDeque<Mark>()

    /** Where the sound ends, once all of it is written; and the song that failed there, if one did. */
    private var endsAt = -1L
    private var failed: QueueEntry? = null

    private val opener: ExecutorService = Executors.newSingleThreadExecutor { thread(start = false, isDaemon = true, name = "Open next song", block = it::run) }
    private var ready: Pair<QueueEntry, CompletableFuture<Song?>>? = null

    private var buffer = FloatArray(0)
    private var soundRate = 0

    private val worker = thread(name = "Music", isDaemon = true, priority = Thread.MAX_PRIORITY, block = ::run)

    // ---- Commands, from any thread -----------------------------------------------------------

    private fun post(block: () -> Unit) {
        commands += block
        LockSupport.unpark(worker)
    }

    /** Goes to a song. Without [play] it only gets ready. */
    fun load(entry: QueueEntry, positionMs: Long, play: Boolean) {
        this.positionMs = positionMs
        post {
            playing = play
            if (play) return@post begin(entry, positionMs)
            out?.stop()
            forget()
            parked = entry to positionMs
        }
    }

    fun play() = post {
        playing = true
        val waiting = parked
        // Headphones that were away when the output was opened may be back.
        if (out?.standsIn == true) {
            out?.close()
            out = null
            if (waiting == null) marks.firstOrNull()?.let { return@post begin(it.entry, positionMs) }
        }
        if (waiting != null) return@post begin(waiting.first, waiting.second)
        // Something to play before the device asks for it.
        write()
        start()
    }

    fun pause() = post {
        playing = false
        out?.stop()
        follow()
    }

    fun seekTo(ms: Long) {
        positionMs = ms
        post {
            val waiting = parked
            if (waiting != null) parked = waiting.first to ms else marks.firstOrNull()?.let { begin(it.entry, ms) }
        }
    }

    /** Silence, and nothing to go on with. */
    fun clear() = post {
        playing = false
        out?.stop()
        out?.flush(false)
        forget()
        positionMs = 0
    }

    /** The queue has changed. If that makes other songs follow than have already been written, they are taken back. */
    fun setNext(after: (QueueEntry) -> QueueEntry?) {
        this.after = after
        post {
            val heard = marks.firstOrNull() ?: return@post
            val asPlanned = (0 until marks.size - 1).all { after(marks[it].entry)?.uid == marks[it + 1].entry.uid }
            val last = after(marks.last().entry)
            when {
                !asPlanned -> begin(heard.entry, position())
                // The end was already decided on, but now something else comes there.
                endsAt >= 0 && last?.uid != failed?.uid -> goOn(marks.last().entry)
            }
        }
    }

    /** Opens the output anew, for another device. */
    fun reopenOutput() = post { if (out != null) replaceOutput() }

    override fun close() {
        post { closed = true }
        worker.join(2_000)
        opener.shutdown()
    }

    // ---- The thread --------------------------------------------------------------------------

    private fun run() {
        while (!closed) {
            while (true) (commands.poll() ?: break).invoke()
            if (closed) break
            if (playing) {
                if (out?.running == false) lost()
                write()
                follow()
            }
            // Four times within what is written ahead is plenty, and lets the processor sleep.
            LockSupport.parkNanos(this, if (playing) 50_000_000L else 60_000_000_000L)
        }
        out?.stop()
        forget()
        out?.close()
    }

    private fun begin(entry: QueueEntry, ms: Long) {
        if (!start(silently = true)) return
        val o = out!!
        val place = o.flush(fadeIn = ms > 0)
        val same = song?.takeIf { it.entry.uid == entry.uid && it.entry.track == entry.track }
        if (same == null) song?.decoder?.close()
        song = null
        marks.clear()
        parked = null
        endsAt = -1
        failed = null
        marks += Mark(place, entry, ms)
        positionMs = ms
        val opened = same ?: take(entry)
        if (opened == null || !opened.seek(ms)) {
            opened?.decoder?.close()
            playing = false
            o.stop()
            return events.onUnplayable(entry, missing(entry))
        }
        song = opened
        if (playing) {
            write()
            start()
        }
    }

    /** Starts the device, or only makes sure there is one. */
    private fun start(silently: Boolean = false): Boolean {
        if (out == null) out = openOutput()?.also { it.volume = volume }
        val o = out
        if (o != null && (silently || o.start())) return true
        if (o != null && replaceOutput()) return true
        playing = false
        events.onNoOutput()
        return false
    }

    /** The device has gone. Usually there is another. */
    private fun lost() {
        if (!replaceOutput()) {
            playing = false
            events.onNoOutput()
        }
    }

    private fun replaceOutput(): Boolean {
        val at = position()
        out?.close()
        out = openOutput()?.also { it.volume = volume } ?: return false
        val heard = marks.firstOrNull() ?: return true
        if (playing && !out!!.start()) return false
        begin(heard.entry, at)
        return true
    }

    private fun forget() {
        song?.decoder?.close()
        song = null
        marks.clear()
        parked = null
        endsAt = -1
        failed = null
        ready?.second?.thenAccept { it?.decoder?.close() }
        ready = null
    }

    /** Fills the output as far as it goes. */
    private fun write() {
        val o = out ?: return
        if (o.volume != volume) o.volume = volume
        while (commands.isEmpty() && o.space > o.rate / 20) {
            val s = song ?: return
            val frames = s.rate / 50
            if (buffer.size < frames * 2) buffer = FloatArray(frames * 2)
            val wanted = minOf(frames.toLong(), s.end - s.at).toInt()
            val n = if (wanted > 0) s.decoder.read(buffer, wanted) else 0
            if (n <= 0) {
                s.decoder.close()
                song = null
                if (n < 0) end(s.entry) else goOn(s.entry)
                continue
            }
            s.at += n
            if (s.decoder.channels == 1) for (i in n - 1 downTo 0) {
                buffer[i * 2 + 1] = buffer[i]
                buffer[i * 2] = buffer[i]
            }
            if (s.rate != soundRate) {
                sound.configure(s.rate, 2)
                soundRate = s.rate
            }
            sound.gain = levelOf(s.entry.track)
            if (!sound.isIdle) sound.process(buffer, n)
            o.write(buffer, n, s.rate)
            prepare(s)
        }
    }

    /** The sound written so far continues with the song after [last], or ends. */
    private fun goOn(last: QueueEntry) {
        endsAt = -1
        val next = after(last) ?: return end(null)
        val s = take(next)
        if (s == null || !s.seek(0)) {
            s?.decoder?.close()
            return end(next)
        }
        song = s
        // Counted where the last sample ends up, although the resampler still holds a few.
        marks += Mark(out!!.write(buffer, 0, s.rate), next, 0)
    }

    private fun end(because: QueueEntry?) {
        failed = because
        endsAt = out!!.finish()
    }

    /** Opens the next song well before it is needed: its drive may have to wake up first. */
    private fun prepare(s: Song) {
        val end = if (s.end < Long.MAX_VALUE) s.end else s.start + s.entry.track.durationMs * s.rate / 1000
        if (end - s.at > s.rate * AHEAD_SECONDS) return
        val next = after(s.entry) ?: return
        if (ready?.first?.uid == next.uid) return
        ready?.second?.thenAccept { it?.decoder?.close() }
        ready = next to CompletableFuture.supplyAsync({ open(next) }, opener)
    }

    private fun take(entry: QueueEntry): Song? {
        val r = ready
        if (r?.first?.uid != entry.uid || r.first.track != entry.track) return open(entry)
        ready = null
        return runCatching { r.second.join() }.getOrNull()
    }

    private fun open(entry: QueueEntry): Song? {
        val decoder = runCatching { NativeAudio.openDecoder(entry.track.uri) }.getOrNull() ?: return null
        return Song(entry, decoder)
    }

    private fun missing(entry: QueueEntry) = !File(entry.track.uri).isFile

    private fun position(): Long {
        val mark = marks.firstOrNull() ?: return positionMs
        val o = out ?: return positionMs
        val ms = mark.positionMs + (o.played - mark.place).coerceAtLeast(0) * 1000 / o.rate
        return if (mark.entry.track.durationMs > 0) ms.coerceAtMost(mark.entry.track.durationMs) else ms
    }

    /** Reports what has been heard since last time. */
    private fun follow() {
        val o = out ?: return
        val played = o.played
        while (marks.size > 1 && marks[1].place <= played) {
            marks.removeFirst()
            events.onSong(marks.first().entry)
        }
        positionMs = position()
        if (endsAt in 0..played) {
            endsAt = -1
            playing = false
            o.stop()
            val broken = failed
            failed = null
            if (broken != null) events.onUnplayable(broken, missing(broken)) else marks.lastOrNull()?.let { events.onEnd(it.entry) }
        }
    }

    private companion object {
        const val AHEAD_SECONDS = 20L
    }
}
