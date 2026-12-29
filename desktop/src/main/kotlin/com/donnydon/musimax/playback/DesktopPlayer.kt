package com.donnydon.musimax.playback

import com.donnydon.musimax.audio.ReplayGain
import com.donnydon.musimax.audio.SoundOut
import com.donnydon.musimax.audio.SoundProcessor
import com.donnydon.musimax.data.MusicRepository
import com.donnydon.musimax.data.db.MusicDatabase
import com.donnydon.musimax.data.db.QueueEntity
import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.data.library.Library
import com.donnydon.musimax.data.settings.AppSettings
import com.donnydon.musimax.data.settings.ResumePoint
import com.donnydon.musimax.data.settings.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** The player on Windows and Linux: what the listener wants, on top of [AudioEngine]. Works like the Android one. */
class DesktopPlayer(
    private val db: MusicDatabase,
    private val music: MusicRepository,
    private val settings: Settings,
    private val sound: SoundProcessor,
    private val scope: CoroutineScope,
    openOutput: (AppSettings) -> SoundOut?,
) : MusicPlayer {
    /** Everything below happens here, one thing at a time. */
    private val one: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)

    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()

    private var queue = PlayQueue()
    private var playing = false
    private var ended = false
    private var sleep: SleepState = SleepState.Off
    private var error: String? = null
    private var fade = 1f
    private var nextUid = 1L
    private var failures = 0
    private var ticker: Job? = null
    private var saveJob: Job? = null
    private var savedRows: Pair<List<QueueEntry>, List<QueueEntry>>? = null
    private val restored = CompletableDeferred<Unit>()

    // Listening to the current song, for the play counts.
    private var countedUid = -1L
    private var songSince = 0L
    private var listenedMs = 0L
    private var counted = false

    private val engine = AudioEngine(
        sound,
        levelOf = { t -> settings.state.value.let { ReplayGain.factor(t, it.gainMode, it.gainPreampDb, it.gainUntaggedDb) } },
        openOutput = { openOutput(settings.state.value) },
        events = object : AudioEngine.Events {
            override fun onSong(entry: QueueEntry) = later { nowPlays(entry) }
            override fun onEnd(last: QueueEntry) = later { ended(last) }
            override fun onUnplayable(entry: QueueEntry, missing: Boolean) = later { unplayable(entry, missing) }
            override fun onNoOutput() = later {
                error = "There is nothing to play the sound on"
                setPlaying(false)
            }
        },
    )

    init {
        scope.launch(one) {
            try {
                restore()
            } finally {
                restored.complete(Unit)
            }
        }
        scope.launch(one) {
            settings.state.filter { it.loaded }.collect {
                sound.settings = it.sound
                applyVolume()
            }
        }
        scope.launch(one) {
            settings.state.filter { it.loaded }.map { it.output }.distinctUntilChanged().drop(1).collect { engine.reopenOutput() }
        }
        scope.launch(one) { music.library.filterNotNull().collect(::refresh) }
    }

    /** For things the engine reports. */
    private fun later(block: suspend () -> Unit) {
        scope.launch(one) { block() }
    }

    /** For things the listener asks. */
    private fun run(block: suspend () -> Unit) {
        scope.launch(one) {
            restored.await()
            block()
        }
    }

    private suspend fun restore() {
        val rows = db.queue().all()
        val point = settings.resumePoint()
        val lib = music.loadedLibrary()
        queue = queue.copy(shuffle = point.shuffle, repeat = point.repeat)
        val kept = rows.filter { it.trackId in lib.byId }.map { it to newEntry(lib.byId.getValue(it.trackId)) }
        if (kept.isNotEmpty()) {
            val now = kept.firstOrNull { it.first.position == point.index }?.second
            val order = if (point.shuffle) kept.sortedBy { it.first.shufflePosition } else kept
            queue = queue.copy(added = kept.map { it.second }, playing = order.map { it.second })
                .let { q -> q.copy(index = q.playing.indexOf(now).coerceAtLeast(0)) }
            engine.load(queue.current!!, if (now != null) point.positionMs else 0, play = false)
        }
        savedRows = queue.added to queue.playing
        changed()
    }

    private fun newEntry(t: TrackEntity) = QueueEntry(nextUid++, t)

    /** After a scan, songs in the queue may have new tags or a new place on disk. */
    private fun refresh(lib: Library) {
        fun fresh(e: QueueEntry) = lib.byId[e.track.id]?.takeIf { it != e.track }?.let { e.copy(track = it) } ?: e
        if (queue.added.none { fresh(it) !== it }) return
        queue = queue.copy(added = queue.added.map(::fresh), playing = queue.playing.map(::fresh))
        changed()
    }

    // ---- State -------------------------------------------------------------------------------

    /** The queue, or how it goes on, has changed. */
    private fun changed() {
        val q = queue
        engine.setNext(if (sleep == SleepState.EndOfSong) { _ -> null } else { e -> q.after(e.uid) })
        publish()
        saveSoon()
    }

    private fun publish() {
        _state.value = PlayerState(queue.playing, queue.index, playing, engine.positionMs, queue.shuffle, queue.repeat, sleep, error)
    }

    private fun setPlaying(on: Boolean) {
        playing = on
        ticker?.cancel()
        if (on) ticker = scope.launch(one) { tick() } else saveSoon()
        publish()
    }

    private fun goTo(q: PlayQueue, positionMs: Long = 0, play: Boolean = true) {
        queue = q
        ended = false
        error = null
        countAfresh()
        val now = q.current ?: return
        engine.load(now, positionMs, play)
        changed()
        setPlaying(play)
    }

    private fun nowPlays(entry: QueueEntry) {
        // The queue may have changed since the engine reported this.
        val place = queue.playing.indexOfFirst { it.uid == entry.uid }
        if (place < 0) return
        queue = queue.at(place)
        countAfresh()
        publish()
        saveSoon()
    }

    private fun ended(last: QueueEntry) {
        if (queue.current?.uid != last.uid || !playing) return
        if (sleep == SleepState.EndOfSong) {
            setSleep(SleepState.Off)
            return if (queue.repeat != RepeatMode.ONE && queue.hasNext) goTo(queue.toNext(), play = false) else goTo(queue, play = false)
        }
        ended = true
        setPlaying(false)
    }

    private fun unplayable(entry: QueueEntry, missing: Boolean) {
        val place = queue.playing.indexOfFirst { it.uid == entry.uid }
        if (place < 0 || !playing) return
        val q = queue.at(place)
        val text = if (missing) "“${entry.track.title}” is no longer there" else "Can't play “${entry.track.title}”"
        // Go on with the next song, but not through a whole queue of broken ones.
        if (++failures < MAX_FAILURES && q.hasNext) goTo(q.toNext()) else goTo(q, play = false)
        error = text
        publish()
    }

    // ---- Commands ----------------------------------------------------------------------------

    val positionMs: Long get() = engine.positionMs

    /** What is being heard, for the visuals. */
    fun hear(samples: FloatArray, frames: Int): Int = engine.hear(samples, frames)

    override fun positions(): Flow<Long> = flow {
        while (true) {
            emit(positionMs)
            // Finer than this can't be seen on a slider, and each step draws the window anew.
            delay(200)
        }
    }

    override fun play(tracks: List<TrackEntity>, startIndex: Int, shuffle: Boolean?) = run { playNow(tracks, startIndex, shuffle) }

    private fun playNow(tracks: List<TrackEntity>, startIndex: Int, shuffle: Boolean?) {
        if (tracks.isEmpty()) return
        val shuffled = shuffle ?: queue.shuffle
        // A shuffled list starts with a song of its own, unless one was picked.
        val first = if (shuffled && startIndex < 0) Random.nextInt(tracks.size) else startIndex.coerceIn(tracks.indices)
        failures = 0
        goTo(queue.of(tracks.map(::newEntry), first, shuffled))
    }

    override fun playNext(tracks: List<TrackEntity>) = run { insert(tracks) { queue.insertNext(it) } }
    override fun addToQueue(tracks: List<TrackEntity>) = run { insert(tracks) { queue.append(it) } }

    private fun insert(tracks: List<TrackEntity>, into: (List<QueueEntry>) -> PlayQueue) {
        if (queue.playing.isEmpty()) return playNow(tracks, 0, false)
        queue = into(tracks.map(::newEntry))
        changed()
    }

    override fun toggle() = if (state.value.isPlaying) pause() else resume()

    fun pause() = run {
        engine.pause()
        setPlaying(false)
    }

    fun resume() = run {
        failures = 0
        error = null
        when {
            playing -> Unit
            // Pressing play with nothing queued plays everything.
            queue.playing.isEmpty() -> playNow(music.loadedLibrary().tracks, -1, true)
            ended -> goTo(queue.at(0))
            else -> {
                engine.play()
                setPlaying(true)
            }
        }
    }

    override fun next() = run {
        noteSkip()
        failures = 0
        if (queue.hasNext) goTo(queue.toNext(), play = playing) else {
            engine.pause()
            setPlaying(false)
        }
    }

    override fun previous() = run {
        failures = 0
        if (engine.positionMs > 3_000 || !queue.hasPrevious) seek(0) else goTo(queue.toPrevious(), play = playing)
    }

    override fun seekTo(positionMs: Long) = run { seek(positionMs) }

    private fun seek(ms: Long) {
        val track = queue.current?.track ?: return
        val to = if (track.durationMs > 0) ms.coerceIn(0, track.durationMs) else ms.coerceAtLeast(0)
        if (ended) return goTo(queue, to, play = false)
        engine.seekTo(to)
        publish()
        saveSoon()
    }

    override fun skipTo(index: Int) = run {
        if (index !in queue.playing.indices) return@run
        noteSkip()
        failures = 0
        goTo(queue.at(index))
    }

    override fun move(from: Int, to: Int) = run {
        queue = queue.moved(from, to)
        changed()
    }

    override fun remove(index: Int) = run {
        val before = queue.current
        val left = queue.without(index)
        when {
            left.playing.isEmpty() -> empty()
            left.current?.uid != before?.uid -> goTo(left, play = playing)
            else -> {
                queue = left
                changed()
            }
        }
    }

    override fun clear() = run { empty() }

    private fun empty() {
        queue = PlayQueue(shuffle = queue.shuffle, repeat = queue.repeat)
        ended = false
        engine.clear()
        changed()
        setPlaying(false)
    }

    override fun setShuffle(on: Boolean) = run {
        queue = queue.shuffled(on)
        changed()
    }

    override fun setRepeat(mode: RepeatMode) = run {
        queue = queue.copy(repeat = mode)
        changed()
    }

    // ---- Sleep timer -------------------------------------------------------------------------

    override fun startSleepTimer(minutes: Int) = run { setSleep(SleepState.Countdown(minutes * 60_000L)) }
    override fun sleepAfterSong() = run { setSleep(SleepState.EndOfSong) }
    override fun cancelSleepTimer() = run { setSleep(SleepState.Off) }

    private fun setSleep(s: SleepState) {
        sleep = s
        fade = 1f
        applyVolume()
        changed()
    }

    private fun applyVolume() {
        // Ears hear steps like these as even.
        engine.volume = settings.state.value.volume.let { it * it * it } * fade
    }

    private fun countDown(passedMs: Long) {
        val left = ((sleep as? SleepState.Countdown ?: return).remainingMs - passedMs)
        val finish = settings.state.value.sleepFinishSong
        when {
            left > 0 -> {
                sleep = SleepState.Countdown(left)
                fade = if (finish) 1f else (left / FADE_MS.toFloat()).coerceIn(0.03f, 1f)
                applyVolume()
                publish()
            }
            finish -> setSleep(SleepState.EndOfSong)
            else -> {
                engine.pause()
                setPlaying(false)
                setSleep(SleepState.Off)
            }
        }
    }

    // ---- While it plays ----------------------------------------------------------------------

    private suspend fun CoroutineScope.tick() {
        var last = System.nanoTime()
        var ticks = 0
        while (isActive) {
            delay(TICK_MS)
            val now = System.nanoTime()
            val passed = (now - last) / 1_000_000
            last = now
            // The first tick of a song began during the one before it.
            countListening(minOf(passed, (now - songSince) / 1_000_000))
            countDown(passed)
            if (++ticks % 10 == 0) {
                publish()
                saveSoon()
            }
        }
    }

    private fun countAfresh() {
        countedUid = -1
        songSince = System.nanoTime()
    }

    private fun countListening(ms: Long) {
        val entry = queue.current ?: return
        if (entry.uid != countedUid) {
            countedUid = entry.uid
            listenedMs = 0
            counted = false
        }
        failures = 0
        if (error != null) {
            error = null
            publish()
        }
        listenedMs += ms
        // A song counts as played after half of it, or four minutes of a long one.
        if (!counted && listenedMs >= minOf(entry.track.durationMs / 2, 240_000)) {
            counted = true
            music.countPlay(entry.track.id)
        }
    }

    private fun noteSkip() {
        val entry = queue.current ?: return
        if (entry.uid == countedUid && !counted && listenedMs > 1_000) music.countSkip(entry.track.id)
    }

    // ---- Saving ------------------------------------------------------------------------------

    private fun saveSoon() {
        if (!restored.isCompleted || saveJob?.isActive == true) return
        saveJob = scope.launch(one) {
            delay(1_000)
            save()
        }
    }

    private suspend fun save() {
        val q = queue
        val point = ResumePoint(q.added.indexOfFirst { it.uid == q.current?.uid }, engine.positionMs, q.shuffle, q.repeat)
        val saved = savedRows
        if (saved == null || saved.first !== q.added || saved.second !== q.playing) {
            val places = HashMap<Long, Int>()
            q.playing.forEachIndexed { i, e -> places[e.uid] = i }
            db.queue().replace(q.added.mapIndexed { i, e -> QueueEntity(i, e.track.id, places.getValue(e.uid)) })
            savedRows = q.added to q.playing
        }
        settings.setResumePoint(point)
    }

    /** Stops and remembers where it was. The player can't be used after this. */
    suspend fun shutDown() = withContext(one) {
        engine.pause()
        if (restored.isCompleted) save()
        withContext(Dispatchers.IO) { engine.close() }
    }

    private companion object {
        const val TICK_MS = 500L
        const val FADE_MS = 15_000L
        const val MAX_FAILURES = 5
    }
}
