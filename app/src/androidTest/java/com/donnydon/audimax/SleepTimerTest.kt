package com.donnydon.audimax

import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.donnydon.audimax.data.settings.AppSettings
import com.donnydon.audimax.playback.SleepState
import com.donnydon.audimax.playback.SleepTimer
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** When the timer may start by itself. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class SleepTimerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun atNight(check: (SleepTimer) -> Unit) = instrumentation.runOnMainSync {
        val scope = MainScope()
        val allDay = AppSettings(autoSleep = true, autoSleepFrom = 0, autoSleepTo = 24 * 60, sleepShake = false)
        val timer = SleepTimer(instrumentation.targetContext, scope) { allDay }
        timer.onPlaybackStarted()
        assertTrue("starts by itself", timer.state.value is SleepState.Countdown)
        check(timer)
        scope.cancel()
    }

    @Test fun startsAgainAfterABookEnded() = atNight { timer ->
        timer.stop()
        assertEquals(SleepState.Off, timer.state.value)
        timer.onPlaybackStarted()
        assertTrue(timer.state.value is SleepState.Countdown)
    }

    @Test fun startsAgainAfterThePlayerClosed() = atNight { timer ->
        timer.detach()
        timer.onPlaybackStarted()
        assertTrue(timer.state.value is SleepState.Countdown)
    }

    @Test fun staysOffWhenTheListenerTurnedItOff() = atNight { timer ->
        timer.cancel()
        // The player closing later doesn't change what the listener wanted.
        timer.detach()
        timer.onPlaybackStarted()
        assertEquals(SleepState.Off, timer.state.value)
    }
}
