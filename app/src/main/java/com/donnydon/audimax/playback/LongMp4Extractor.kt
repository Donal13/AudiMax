package com.donnydon.audimax.playback

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.AacUtil
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import java.io.EOFException
import java.io.IOException

/** Plays AAC from an MP4 file by its [Mp4Index], using very little memory however long the book is. */
@UnstableApi
class LongMp4Extractor private constructor(private val index: Mp4Index, private val format: Format) : Extractor {
    private val frames = index.Cursor()
    private lateinit var track: TrackOutput

    /** Bytes of the current frame that were already passed on. */
    private var written = 0

    override fun sniff(input: ExtractorInput) = true

    override fun init(output: ExtractorOutput) {
        track = output.track(0, C.TRACK_TYPE_AUDIO)
        track.format(format)
        output.endTracks()
        output.seekMap(object : SeekMap {
            override fun isSeekable() = true
            override fun getDurationUs() = index.durationUs

            // Points at the chunk. Finding the exact frame in it means reading, which waits for seek().
            override fun getSeekPoints(timeUs: Long) =
                SeekMap.SeekPoints(index.seekPoint(timeUs).let { (time, position) -> SeekPoint(time, position) })
        })
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (frames.atEnd) return Extractor.RESULT_END_OF_INPUT
        val size = frames.size
        val gap = frames.position + written - input.position
        if (gap !in 0..MAX_SKIP) {
            seekPosition.position = frames.position + written
            return Extractor.RESULT_SEEK
        }
        if (gap > 0) input.skipFully(gap.toInt())
        while (written < size) {
            val n = track.sampleData(input, size - written, true)
            // The file is shorter than its tables say. Play what there is.
            if (n == C.RESULT_END_OF_INPUT) return Extractor.RESULT_END_OF_INPUT
            written += n
        }
        track.sampleMetadata(frames.timeUs, C.BUFFER_FLAG_KEY_FRAME, size, 0, null)
        written = 0
        frames.next()
        return Extractor.RESULT_CONTINUE
    }

    override fun seek(position: Long, timeUs: Long) {
        written = 0
        try {
            frames.seekTo(timeUs)
        } catch (e: IOException) {
            throw IllegalStateException(e)
        }
    }

    override fun release() = index.close()

    /** Reads without moving a shared position, and without closing when the loader is interrupted. */
    private class ContentFile(private val descriptor: ParcelFileDescriptor) : RandomFile {
        override val size = descriptor.statSize

        override fun read(position: Long, into: ByteArray, count: Int) {
            var done = 0
            while (done < count) {
                val n = try {
                    Os.pread(descriptor.fileDescriptor, into, done, count - done, position + done)
                } catch (e: ErrnoException) {
                    throw IOException(e)
                }
                if (n <= 0) throw EOFException()
                done += n
            }
        }

        override fun close() = descriptor.close()
    }

    companion object {
        /** Gaps up to this size, such as pictures between the sound, are read over. */
        private const val MAX_SKIP = 256 * 1024L

        /** AAC frames can't be larger. */
        private const val MAX_FRAME = 8 * 1024

        /** Returns null for a file this can't play; Media3's own reader may. */
        fun open(context: Context, uri: Uri): LongMp4Extractor? {
            val file = context.contentResolver.openFileDescriptor(uri, "r")?.let(::ContentFile) ?: return null
            val index = Mp4Index.open(file)
            val config = index?.let {
                try {
                    AacUtil.parseAudioSpecificConfig(it.audioConfig)
                } catch (_: ParserException) {
                    null
                }
            }
            if (index == null || config == null) {
                file.close()
                return null
            }
            val format = Format.Builder()
                .setId("1")
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setCodecs(config.codecs)
                .setChannelCount(config.channelCount)
                .setSampleRate(config.sampleRateHz)
                .setInitializationData(listOf(index.audioConfig))
                .setMaxInputSize(MAX_FRAME)
                .build()
            return LongMp4Extractor(index, format)
        }
    }
}
