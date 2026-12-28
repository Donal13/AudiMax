package com.donnydon.audimax.audio

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Presents any file FFmpeg can decode as one long WAV file. The player then handles it like a
 * plain recording, so seeking, speed, silence skipping and volume boost all work the same for
 * every format: a byte position in the "file" is a sample position in the audio.
 */
@UnstableApi
class FfmpegDataSource(private val context: Context) : BaseDataSource(/* isNetwork = */ false) {
    private var decoder: NativeAudio.PcmDecoder? = null
    private var uri: Uri? = null
    private var header = ByteArray(0)
    private var headerAt = 0
    private var skipBytes = 0
    private var ended = false
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val source = sourceOf(dataSpec.uri) ?: throw IOException("Not an FFmpeg address: ${dataSpec.uri}")
        val d = try {
            NativeAudio.openDecoder(context, source)
        } catch (e: SecurityException) {
            throw IOException("No access to $source", e)
        } ?: throw IOException("FFmpeg can't open $source")
        decoder = d

        // The library's length wins: for some formats only reading the whole file reveals it.
        val durationMs = maxOf(dataSpec.uri.getQueryParameter("ms")?.toLongOrNull() ?: 0, d.durationMs)
        header = wavHeader(d.sampleRate, d.channels, durationMs)
        val position = dataSpec.position
        if (position < header.size) {
            headerAt = position.toInt()
            skipBytes = 0
        } else {
            headerAt = header.size
            val into = position - header.size
            skipBytes = (into % d.frameBytes).toInt()
            if (!d.seek(into / d.frameBytes)) throw IOException("Can't seek in $source")
        }
        ended = false
        opened = true
        transferStarted(dataSpec)
        return dataSpec.length.takeIf { it != C.LENGTH_UNSET.toLong() } ?: C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (headerAt < header.size) {
            val n = minOf(length, header.size - headerAt)
            header.copyInto(buffer, offset, headerAt, headerAt + n)
            headerAt += n
            bytesTransferred(n)
            return n
        }
        if (ended) return C.RESULT_END_OF_INPUT
        val d = decoder ?: throw IOException("Closed")
        while (skipBytes > 0) {
            val n = d.read(ByteArray(skipBytes), 0, skipBytes)
            if (n <= 0) break
            skipBytes -= n
        }
        val n = d.read(buffer, offset, length)
        if (n < 0) throw IOException("FFmpeg couldn't decode any audio")
        if (n == 0) {
            ended = true
            return C.RESULT_END_OF_INPUT
        }
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        decoder?.close()
        decoder = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    class Factory(private val context: Context) : DataSource.Factory {
        override fun createDataSource(): DataSource = FfmpegDataSource(context)
    }

    companion object {
        private const val SCHEME = "audimax-pcm"

        fun wrap(source: Uri, durationMs: Long): Uri = Uri.Builder().scheme(SCHEME).authority("file")
            .appendQueryParameter("src", source.toString())
            .appendQueryParameter("ms", durationMs.toString())
            .build()

        fun isWrapped(uri: Uri?): Boolean = uri?.scheme == SCHEME

        private fun sourceOf(uri: Uri): Uri? =
            if (isWrapped(uri)) uri.getQueryParameter("src")?.let(Uri::parse) else null

        /**
         * An RF64 header: WAV with 64-bit sizes, since six hours of stereo passes WAV's 4 GB limit.
         * The length is an estimate for some formats, so a little is added; playback stops at the
         * real end either way.
         */
        internal fun wavHeader(sampleRate: Int, channels: Int, durationMs: Long): ByteArray {
            val frameBytes = channels * 2
            val dataSize = (durationMs + SLACK_MS) * sampleRate / 1000 * frameBytes
            val b = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            fun tag(s: String) = b.put(s.toByteArray(Charsets.US_ASCII))
            tag("RF64"); b.putInt(-1); tag("WAVE")
            tag("ds64"); b.putInt(28)
            b.putLong(HEADER_BYTES - 8 + dataSize)
            b.putLong(dataSize)
            b.putLong(dataSize / frameBytes)
            b.putInt(0)
            tag("fmt "); b.putInt(16)
            b.putShort(1); b.putShort(channels.toShort())
            b.putInt(sampleRate); b.putInt(sampleRate * frameBytes)
            b.putShort(frameBytes.toShort()); b.putShort(16)
            tag("data"); b.putInt(-1)
            return b.array()
        }

        private const val HEADER_BYTES = 12 + 36 + 24 + 8
        private const val SLACK_MS = 2_000L
    }
}
