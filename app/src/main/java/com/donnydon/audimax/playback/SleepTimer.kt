package com.donnydon.audimax.playback

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.sqrt

sealed interface SleepState {
    data object Off : SleepState
    data class Countdown(val remainingMs: Long, val totalMs: Long) : SleepState
    /** Stops when this many chapters have ended, the current one included. */
    data class Chapters(val left: Int) : SleepState
}

/**
 * The sleep timer. It counts only while audio plays, and fades out before stopping. For a
 * couple of minutes after it stops, a shake ("snooze") resumes with a fresh timer.
 *
 * Lives on the main thread.
 */
@UnstableApi
class SleepTimer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: () -> AppSettings,
) {
    private val _state = MutableStateFlow<SleepState>(SleepState.Off)
    val state: StateFlow<SleepState> = _state.asStateFlow()

    /** True for a while after the timer stopped playback, when a shake still snoozes. */
    private val _canSnooze = MutableStateFlow(false)
    val canSnooze: StateFlow<Boolean> = _canSnooze.asStateFlow()

    private var player: BookPlayer? = null
    private var onAsleep: ((positionMs: Long) -> Unit)? = null
    private var job: Job? = null
    private var snoozeJob: Job? = null
    private var lastUsed: SleepState = SleepState.Off

    /** When the listener turned the timer off; it then doesn't start by itself for this night. */
    private var declinedAt = 0L

    private val shake = ShakeDetector(context) { onShake() }
    private val wakeLock = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "audimax:snooze")
        .apply { setReferenceCounted(false) }

    fun attach(player: BookPlayer, onAsleep: (positionMs: Long) -> Unit) {
        this.player = player
        this.onAsleep = onAsleep
    }

    fun detach() {
        stop()
        player = null
        onAsleep = null
    }

    fun start(minutes: Int) = begin(SleepState.Countdown(minutes * 60_000L, minutes * 60_000L))

    fun startChapters(count: Int) = begin(SleepState.Chapters(count))

    fun extend(minutes: Int) {
        val s = _state.value
        if (s is SleepState.Countdown) {
            val remaining = s.remainingMs + minutes * 60_000L
            _state.value = SleepState.Countdown(remaining, maxOf(remaining, s.totalMs))
            player?.volume = 1f
        } else {
            start(minutes)
        }
    }

    /** The listener turns the timer off. */
    fun cancel() {
        if (_state.value != SleepState.Off) declinedAt = SystemClock.elapsedRealtime()
        stop()
    }

    /** There is nothing left to time: the book ended or the player closed. */
    fun stop() {
        stopTimer()
        endSnooze()
    }

    /** Off, or on with the listener's usual duration. For the widget and notification. */
    fun toggle() {
        if (_state.value == SleepState.Off) start(settings().sleepMinutes) else cancel()
    }

    /** Playback resumes after the timer stopped it, with the same timer again. */
    fun snooze() {
        if (!_canSnooze.value) return
        val again = lastUsed
        endSnooze()
        if (again != SleepState.Off) begin(again)
        player?.play()
    }

    /** Playback started: in the evening the timer can start by itself. */
    fun onPlaybackStarted() {
        endSnooze()
        val s = settings()
        val declined = declinedAt > 0 && SystemClock.elapsedRealtime() - declinedAt < DECLINE_MS
        if (s.autoSleep && _state.value == SleepState.Off && !declined && isNight(s)) start(s.sleepMinutes)
    }

    /** A chapter ended during playback. [boundaryMs] is where the next one starts. */
    fun onChapterEnded(boundaryMs: Long) {
        val s = _state.value as? SleepState.Chapters ?: return
        if (s.left > 1) _state.value = SleepState.Chapters(s.left - 1) else fallAsleep(boundaryMs, rewind = false)
    }

    private fun begin(s: SleepState) {
        endSnooze()
        job?.cancel()
        player?.volume = 1f
        lastUsed = s
        declinedAt = 0
        _state.value = s
        if (settings().sleepShake) shake.start()
        if (s is SleepState.Countdown) job = scope.launch { count() }
    }

    private suspend fun CoroutineScope.count() {
        var last = SystemClock.elapsedRealtime()
        while (isActive) {
            delay(TICK_MS)
            val now = SystemClock.elapsedRealtime()
            val passed = now - last
            last = now
            val s = _state.value as? SleepState.Countdown ?: break
            val p = player
            if (p == null || !p.isPlaying) continue
            val remaining = s.remainingMs - passed
            if (remaining <= 0) {
                fallAsleep(p.bookPositionMs, rewind = true)
                break
            }
            _state.value = s.copy(remainingMs = remaining)
            p.volume = if (remaining < FADE_MS) (remaining.toFloat() / FADE_MS).coerceIn(0.03f, 1f) else 1f
        }
    }

    private fun fallAsleep(positionMs: Long, rewind: Boolean) {
        val p = player ?: return
        p.pause()
        onAsleep?.invoke(positionMs)
        val back = if (rewind) settings().sleepRewindSec * 1000L else 0
        p.seekBook(positionMs - back)
        stopTimer()
        if (settings().sleepShake) openSnooze()
    }

    private fun stopTimer() {
        job?.cancel()
        job = null
        shake.stop()
        player?.volume = 1f
        _state.value = SleepState.Off
    }

    @SuppressLint("WakelockTimeout") // It has one; lint misses the constant.
    private fun openSnooze() {
        _canSnooze.value = true
        shake.start()
        // Without this the phone could doze off and miss the shake.
        wakeLock.acquire(SNOOZE_WINDOW_MS)
        snoozeJob = scope.launch {
            delay(SNOOZE_WINDOW_MS)
            endSnooze()
        }
    }

    private fun endSnooze() {
        if (!_canSnooze.value) return
        _canSnooze.value = false
        snoozeJob?.cancel()
        snoozeJob = null
        if (_state.value == SleepState.Off) shake.stop()
        if (wakeLock.isHeld) wakeLock.release()
    }

    private fun onShake() {
        when (val s = _state.value) {
            is SleepState.Countdown -> begin(SleepState.Countdown(s.totalMs, s.totalMs))
            is SleepState.Chapters -> Unit
            SleepState.Off -> snooze()
        }
    }

    companion object {
        private const val TICK_MS = 500L
        private const val FADE_MS = 20_000L
        private const val SNOOZE_WINDOW_MS = 2 * 60_000L
        private const val DECLINE_MS = 6 * 3_600_000L

        private fun isNight(s: AppSettings): Boolean {
            val c = Calendar.getInstance()
            return inWindow(c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), s.autoSleepFrom, s.autoSleepTo)
        }

        /** Whether a time lies in a window that may pass midnight. All in minutes of the day. */
        fun inWindow(now: Int, from: Int, to: Int): Boolean =
            if (from <= to) now in from until to else now >= from || now < to
    }
}

/** Reports a deliberate shake: two strong movements within a second. */
private class ShakeDetector(context: Context, private val onShake: () -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var running = false
    private var firstAt = 0L
    private var reportedAt = 0L

    fun start() {
        if (running || sensor == null) return
        running = manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        if (running) manager.unregisterListener(this)
        running = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        val force = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
        if (force < FORCE) return
        val now = SystemClock.elapsedRealtime()
        if (now - reportedAt < 2_000) return
        if (now - firstAt in 120..1_000) {
            reportedAt = now
            firstAt = 0
            onShake()
        } else if (now - firstAt > 1_000) {
            firstAt = now
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        const val FORCE = 1.9f
    }
}
