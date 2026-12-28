package com.donnydon.audimax.audio

import android.content.Context
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.DataInputStream

/** The bundled FFmpeg: reads tags and chapters, and decodes formats Android can't play. */
object NativeAudio {
    init {
        System.loadLibrary("audimax")
    }

    /** Reads a file's format, tags and chapters, or null if it holds no audio we understand. */
    fun probe(context: Context, uri: Uri): ProbeResult? {
        val fd = context.contentResolver.openFileDescriptor(uri, "r")?.detachFd() ?: return null
        return nativeProbe(fd)?.let { ProbeResult.parse(it) }
    }

    /** The artwork embedded in a file, as the original JPEG/PNG bytes. */
    fun cover(context: Context, uri: Uri): ByteArray? {
        val fd = context.contentResolver.openFileDescriptor(uri, "r")?.detachFd() ?: return null
        return nativeCover(fd)
    }

    /** Pairs of time (microseconds) and byte position through an MP3 file. Reads all of it. */
    fun mp3Index(context: Context, uri: Uri): LongArray? {
        val fd = context.contentResolver.openFileDescriptor(uri, "r")?.detachFd() ?: return null
        return nativeMp3Index(fd)
    }

    fun openDecoder(context: Context, uri: Uri): PcmDecoder? {
        val fd = context.contentResolver.openFileDescriptor(uri, "r")?.detachFd() ?: return null
        val handle = nativeOpen(fd)
        return if (handle == 0L) null else PcmDecoder(handle)
    }

    /** Decodes a file to 16-bit PCM. Not thread-safe; close when done. */
    class PcmDecoder internal constructor(private var handle: Long) : AutoCloseable {
        val sampleRate = nativeSampleRate(handle)
        val channels = nativeChannels(handle)
        val durationMs = nativeDurationMs(handle)
        val frameBytes = channels * 2

        fun seek(sample: Long): Boolean = nativeSeek(handle, sample)

        /** Returns bytes read, 0 at the end, or -1 if nothing in the file could be decoded. */
        fun read(buffer: ByteArray, offset: Int, length: Int): Int = nativeRead(handle, buffer, offset, length)

        override fun close() {
            if (handle != 0L) nativeClose(handle)
            handle = 0
        }
    }

    // Each of these takes ownership of the file descriptor.
    private external fun nativeProbe(fd: Int): ByteArray?
    private external fun nativeCover(fd: Int): ByteArray?
    private external fun nativeMp3Index(fd: Int): LongArray?
    private external fun nativeOpen(fd: Int): Long

    private external fun nativeSampleRate(handle: Long): Int
    private external fun nativeChannels(handle: Long): Int
    private external fun nativeDurationMs(handle: Long): Long
    private external fun nativeSeek(handle: Long, sample: Long): Boolean
    private external fun nativeRead(handle: Long, buffer: ByteArray, offset: Int, length: Int): Int
    private external fun nativeClose(handle: Long)
}

data class RawChapter(val startMs: Long, val endMs: Long, val title: String)

/** What the native probe found out about one file. Tag names are lower case. */
data class ProbeResult(
    val format: String,
    val codec: String,
    val profile: Int,
    val durationMs: Long,
    val sampleRate: Int,
    val channels: Int,
    val variableBitrate: Boolean,
    val drmProtected: Boolean,
    val decodable: Boolean,
    val hasCover: Boolean,
    val tags: Map<String, String>,
    val chapters: List<RawChapter>,
) {
    companion object {
        fun parse(bytes: ByteArray): ProbeResult {
            val input = DataInputStream(ByteArrayInputStream(bytes))
            val fields = HashMap<String, String>()
            val tags = LinkedHashMap<String, String>()
            val chapters = ArrayList<RawChapter>()
            while (input.available() > 0) {
                val key = input.readText()
                val value = input.readText()
                when {
                    key.startsWith("tag:") -> {
                        val name = key.removePrefix("tag:").trim().lowercase()
                        if (value.isNotBlank()) tags[name] = value.trim()
                    }
                    key == "chapter" -> {
                        val (start, end, title) = value.split('|', limit = 3)
                        chapters += RawChapter(start.toLong(), end.toLong(), title.trim())
                    }
                    else -> fields[key] = value
                }
            }
            return ProbeResult(
                format = fields["format"].orEmpty(),
                codec = fields["codec"].orEmpty(),
                profile = fields["profile"]?.toIntOrNull() ?: -1,
                durationMs = fields["durationMs"]?.toLongOrNull() ?: 0,
                sampleRate = fields["sampleRate"]?.toIntOrNull() ?: 0,
                channels = fields["channels"]?.toIntOrNull() ?: 0,
                variableBitrate = fields["vbr"] == "1",
                drmProtected = fields["protected"] == "1",
                decodable = fields["decodable"] == "1",
                hasCover = fields["cover"] == "1",
                tags = tags,
                chapters = chapters,
            )
        }

        private fun DataInputStream.readText(): String {
            val data = ByteArray(readInt())
            readFully(data)
            return decodeText(data)
        }

        /** Old tags are often in the local Windows code page rather than UTF-8. */
        internal fun decodeText(data: ByteArray): String {
            val utf8 = String(data, Charsets.UTF_8)
            return if ('\uFFFD' in utf8) String(data, charset("windows-1252")) else utf8
        }
    }
}
