package com.donnydon.audimax

import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.donnydon.audimax.audio.Formats
import com.donnydon.audimax.audio.NativeAudio
import com.donnydon.audimax.playback.BookMediaSourceFactory
import com.donnydon.audimax.playback.LongMp4Extractor
import com.donnydon.audimax.playback.MediaItems
import com.donnydon.audimax.playback.PlayFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Plays every supported format and checks that seeking is exact. The files come from
 * tools/test-audio/make_audio.py: in second n they carry a tone of 400 + 10 n Hz, so the pitch
 * tells which second is really playing.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class FormatsTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    private fun files(dir: String): List<File> {
        // "-e file truehd" on the command line picks single files.
        val only = InstrumentationRegistry.getArguments().getString("file").orEmpty()
        val names = assets.list(dir).orEmpty().filter { only in it }
        assumeTrue("Run tools/test-audio/make_audio.py first", names.isNotEmpty())
        return names.map { name ->
            File(app.cacheDir, "$dir/$name").apply {
                parentFile!!.mkdirs()
                assets.open("$dir/$name").use { i -> outputStream().use { i.copyTo(it) } }
            }
        }
    }

    /** Speech codecs bend a pure tone; desktop FFmpeg shows the same pitches for these files. */
    private fun tolerance(f: File) = if (f.extension == "spx" || f.extension == "rm") 40 else 5

    private fun toneAt(ms: Long) = 400.0 + 10 * (ms / 1000 % 100)

    /** Pitch of 16-bit PCM, from how often the wave crosses zero upwards. */
    private fun pitch(pcm: ByteArray, bytes: Int, rate: Int, channels: Int): Double {
        val b = ByteBuffer.wrap(pcm, 0, bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = IntArray(b.remaining() / channels) { b.get(it * channels).toInt() }
        var first = -1.0
        var last = -1.0
        var cycles = -1
        // Only count a crossing after a real swing below zero, so noise in silence isn't a tone.
        val swing = samples.maxOfOrNull { abs(it) }?.div(4) ?: 0
        var armed = false
        for (i in 1 until samples.size) {
            if (samples[i] < -swing) armed = true
            if (armed && samples[i - 1] < 0 && samples[i] >= 0) {
                armed = false
                val at = i - samples[i].toDouble() / (samples[i] - samples[i - 1])
                if (first < 0) first = at
                last = at
                cycles++
            }
        }
        return if (cycles > 0) cycles * rate / (last - first) else 0.0
    }

    /** Checks files a few at a time and fails with everything that was wrong. */
    private fun checkAll(files: List<File>, check: (File, (String) -> Unit) -> Unit) {
        val problems = Collections.synchronizedList(ArrayList<String>())
        val pool = Executors.newFixedThreadPool(3)
        files.map { f ->
            pool.submit {
                val start = System.nanoTime()
                check(f) { problems += "${f.name}: $it" }
                android.util.Log.i("FormatsTest", "${f.name} took ${(System.nanoTime() - start) / 1_000_000} ms")
            }
        }.forEach { it.get() }
        pool.shutdown()
        assertEquals("", problems.sorted().joinToString("\n"))
    }

    @Test fun ffmpegDecodesAndSeeksEverything() =
        checkAll(files("formats").filter { it.name != "broken.mp3" }) { f, problem ->
            val uri = Uri.fromFile(f)
            val probe = NativeAudio.probe(app, uri)
            if (probe == null) {
                problem("not recognised")
                return@checkAll
            }
            if (abs(probe.durationMs - 100_000) > 700) problem("length ${probe.durationMs}")
            NativeAudio.openDecoder(app, uri)!!.use { d ->
                val buffer = ByteArray(d.sampleRate * d.frameBytes * 3 / 10)
                for (ms in longArrayOf(37_300, 82_300, 5_300, 0)) {
                    d.seek(ms * d.sampleRate / 1000)
                    var n = 0
                    while (n < buffer.size) {
                        val r = d.read(buffer, n, buffer.size - n)
                        if (r <= 0) break
                        n += r
                    }
                    val hz = pitch(buffer, n, d.sampleRate, d.channels)
                    if (abs(hz - toneAt(ms)) > tolerance(f)) problem("at $ms: $hz Hz instead of ${toneAt(ms)}")
                }
            }
        }

    @Test fun ffmpegReadsRarerSamples() =
        checkAll(files("samples")) { f, problem ->
            val uri = Uri.fromFile(f)
            val probe = NativeAudio.probe(app, uri)
            if (probe == null || !probe.decodable || probe.durationMs <= 0) {
                problem("$probe")
                return@checkAll
            }
            NativeAudio.openDecoder(app, uri)!!.use { d ->
                val out = ByteArray(64 * 1024)
                // Several samples are the first part of a longer file, so stay near the start.
                for (ms in longArrayOf(0, minOf(1_500, d.durationMs / 3))) {
                    d.seek(ms * d.sampleRate / 1000)
                    val n = d.read(out, 0, out.size)
                    if (n <= 0 || out.take(n).all { it.toInt() == 0 }) problem("at $ms: $n bytes")
                }
            }
        }

    @Test fun brokenFilesAreRefused() {
        assertNull(NativeAudio.probe(app, Uri.fromFile(files("formats").first { it.name == "broken.mp3" })))
    }

    /** The whole path a book takes, with the decoder the app would choose. */
    @Test fun playerSeeksExactlyInEveryFormat() =
        playerSeeks(files("formats").filter { it.name != "broken.mp3" }, 37_100, 82_100)

    /** Two hours at a variable bitrate, where the file's own seek table is far too coarse. */
    @Test fun playerSeeksExactlyInALongVariableMp3() =
        playerSeeks(files("long").filter { it.extension == "mp3" }, 1_234_100, 3_737_100, 7_150_100)

    /** Seven hours, which the app reads frame by frame from the file. */
    @Test fun playerSeeksExactlyInALongMp4() =
        playerSeeks(files("long").filter { it.extension == "m4b" }.onEach(::readsFrameByFrame), 100, 12_345_100, 25_137_100, 737_100)

    /** The same reader on short files, one of them with pictures and chapter names between the sound. */
    @Test fun longMp4ReaderSeeksExactly() =
        playerSeeks(
            files("formats").filter { it.name in setOf("aac.m4a", "chapters.m4b") }.onEach(::readsFrameByFrame),
            0, 37_100, 82_100, longFromMs = 0,
        )

    private fun readsFrameByFrame(f: File) =
        assertNotNull(f.name, LongMp4Extractor.open(app, Uri.fromFile(f))?.also { it.release() })

    private fun playerSeeks(files: List<File>, vararg positions: Long, longFromMs: Long? = null) =
        checkAll(files) { f, problem ->
            val probe = NativeAudio.probe(app, Uri.fromFile(f))!!
            val engine = Formats.engineFor(probe)
            val file = PlayFile(Uri.fromFile(f), 0, probe.durationMs, engine, probe.variableBitrate)
            for (ms in positions) {
                val (hz, error) = play(file, ms, longFromMs?.let { BookMediaSourceFactory(app, it) } ?: BookMediaSourceFactory(app))
                if (error != null) problem("($engine) at $ms: $error")
                else if (abs(hz - toneAt(ms)) > tolerance(f)) problem("($engine) at $ms: $hz Hz instead of ${toneAt(ms)}")
            }
        }

    private fun play(file: PlayFile, fromMs: Long, sources: BookMediaSourceFactory): Pair<Double, String?> {
        val thread = HandlerThread("player").apply { start() }
        val pcm = ByteArrayOutputStream()
        var rate = 0
        var channels = 0
        var error: String? = null
        val done = CountDownLatch(1)
        val tee = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
            override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
                // Releasing the player flushes too; keep what was heard.
                if (done.count == 0L || sampleRateHz <= 0) return
                rate = sampleRateHz
                channels = channelCount
                pcm.reset()
            }

            override fun handleBuffer(buffer: ByteBuffer) {
                val copy = ByteArray(buffer.remaining())
                buffer.duplicate().get(copy)
                if (pcm.size() < rate * channels * 2 * 8 / 10) pcm.write(copy) else done.countDown()
            }
        })
        val renderers = object : DefaultRenderersFactory(app) {
            override fun buildAudioSink(context: android.content.Context, pcmFloat: Boolean, params: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(tee)).build()
        }
        lateinit var player: ExoPlayer
        val handler = Handler(thread.looper)
        handler.post {
            player = ExoPlayer.Builder(app, renderers).setLooper(thread.looper).setMediaSourceFactory(sources).build()
            player.volume = 0f
            player.addListener(object : Player.Listener {
                override fun onPlayerError(e: PlaybackException) {
                    error = e.errorCodeName + " " + e.cause
                    done.countDown()
                }
            })
            player.setMediaItem(MediaItems.file(file), fromMs)
            player.prepare()
            player.play()
        }
        val finished = done.await(15, TimeUnit.SECONDS)
        val released = CountDownLatch(1)
        handler.post {
            player.release()
            released.countDown()
        }
        assertTrue(released.await(5, TimeUnit.SECONDS))
        thread.quitSafely()
        if (error == null && !finished) error = "nothing played"
        // Android starts very low bitrate MP3s with up to 0.4 s of silence, as the frames there
        // build on earlier ones. Listen from where the sound begins.
        val bytes = pcm.toByteArray()
        val frame = channels * 2
        val from = (bytes.indexOfFirst { abs(it.toInt()) > 20 }.coerceAtLeast(0) / maxOf(frame, 1)) * frame
        val heard = bytes.copyOfRange(from, minOf(bytes.size, from + rate * 3 / 10 * frame))
        return (if (rate > 0) pitch(heard, heard.size, rate, channels) else 0.0) to error
    }
}
