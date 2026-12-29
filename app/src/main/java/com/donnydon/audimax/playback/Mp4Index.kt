package com.donnydon.audimax.playback

import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer

/** Reads a file at any place. Calls may come from several threads. */
interface RandomFile : Closeable {
    val size: Long

    /** Fills [count] bytes of [into] from [position], or throws EOFException. */
    fun read(position: Long, into: ByteArray, count: Int = into.size)
}

/**
 * Finds AAC frames in an MP4 file. Media3 and FFmpeg both keep a record of every frame in memory,
 * which for a sixty-hour book is ten million of them and more than Android allows an app. This
 * keeps only the tables that stay small, and looks frame sizes up in the file as they are needed.
 */
class Mp4Index private constructor(
    private val file: RandomFile,
    private val timescale: Long,
    /** Media time at which the book starts; the frames before it only warm up the decoder. */
    private val startTime: Long,
    /** The decoder's setup data, from the file. */
    val audioConfig: ByteArray,
    val frameCount: Int,
    private val durations: Runs,
    private val chunks: Chunks,
    private val chunkOffsets: LongArray,
    private val fixedSize: Int,
    private val sizesAt: Long,
) : Closeable by file {

    val durationUs: Long = toUs(durations.timeOf(frameCount))

    /** Runs of frames of equal length. */
    private class Runs(private val firstFrame: IntArray, private val firstTime: LongArray, private val length: IntArray) {
        fun timeOf(frame: Int): Long {
            val r = floor(firstFrame.binarySearch(frame), firstFrame.size)
            return firstTime[r] + (frame - firstFrame[r]).toLong() * length[r]
        }

        fun frameAt(time: Long): Int {
            val r = floor(firstTime.binarySearch(time), firstTime.size)
            val frame = firstFrame[r] + (time - firstTime[r]) / maxOf(length[r], 1)
            return frame.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        }
    }

    /** Runs of chunks that hold equally many frames. */
    private class Chunks(val firstChunk: IntArray, val firstFrame: IntArray, val perChunk: IntArray)

    private fun toUs(time: Long) = (time - startTime) * 1_000_000 / timescale

    private fun frameAt(timeUs: Long): Int =
        durations.frameAt(maxOf(timeUs, 0) * timescale / 1_000_000 + startTime).coerceIn(0, frameCount - 1)

    /** The time of the frame playing at [timeUs], and where the chunk with that frame starts. */
    fun seekPoint(timeUs: Long): Pair<Long, Long> {
        val frame = frameAt(timeUs)
        return maxOf(toUs(durations.timeOf(frame)), 0) to chunkOffsets[chunkOf(frame)]
    }

    private fun runOf(frame: Int) = floor(chunks.firstFrame.binarySearch(frame), chunks.firstFrame.size)

    private fun chunkOf(frame: Int): Int {
        val r = runOf(frame)
        return chunks.firstChunk[r] + (frame - chunks.firstFrame[r]) / chunks.perChunk[r]
    }

    /** Steps through the frames. For one thread. */
    inner class Cursor {
        var frame = 0
            private set
        var position = chunkOffsets[0]
            private set
        val size get() = sizeOf(frame)
        val timeUs get() = toUs(durations.timeOf(frame))
        val atEnd get() = frame >= frameCount

        private var chunk = 0
        private var chunkEnd = endOf(0, 0)

        // The frame sizes around the current one.
        private val block = ByteArray(BLOCK * 4)
        private var blockStart = -1
        private var blockCount = 0

        /** First frame after the chunk that holds a frame of run [run]. */
        private fun endOf(run: Int, frame: Int): Int {
            val per = chunks.perChunk[run]
            return chunks.firstFrame[run] + ((frame - chunks.firstFrame[run]) / per + 1) * per
        }

        private fun sizeOf(frame: Int): Int {
            if (fixedSize > 0) return fixedSize
            if (blockStart < 0 || frame !in blockStart until blockStart + blockCount) {
                blockCount = minOf(BLOCK, frameCount - frame)
                file.read(sizesAt + frame * 4L, block, blockCount * 4)
                blockStart = frame
            }
            val i = (frame - blockStart) * 4
            return ByteBuffer.wrap(block, i, 4).getInt()
        }

        fun seekTo(timeUs: Long) {
            val target = frameAt(timeUs)
            val run = runOf(target)
            chunk = chunkOf(target)
            chunkEnd = endOf(run, target)
            position = chunkOffsets[chunk]
            for (f in chunkEnd - chunks.perChunk[run] until target) position += sizeOf(f)
            frame = target
        }

        fun next() {
            position += size
            frame++
            if (frame < chunkEnd || atEnd) return
            chunk++
            chunkEnd = endOf(runOf(frame), frame)
            position = chunkOffsets[chunk]
        }
    }

    private class Box(val type: String, val start: Long, val end: Long)

    /** Collects the tables. Returns null from [open] for anything out of the ordinary. */
    private class Reader(private val file: RandomFile) {
        private fun bytes(at: Long, count: Int) = ByteBuffer.wrap(ByteArray(count).also { file.read(at, it) })

        private fun boxes(from: Long, to: Long): List<Box> {
            val found = ArrayList<Box>()
            var at = from
            while (at + 8 <= to) {
                if (found.size > MAX_BOXES) return found
                val head = bytes(at, 8)
                var size = head.getInt().toLong() and 0xffffffffL
                val type = String(head.array(), 4, 4, Charsets.ISO_8859_1)
                var headSize = 8
                if (size == 1L) {
                    if (at + 16 > to) break
                    size = bytes(at + 8, 8).getLong()
                    headSize = 16
                } else if (size == 0L) {
                    size = to - at
                }
                if (size < headSize || size > to - at) break
                found += Box(type, at + headSize, at + size)
                at += size
            }
            return found
        }

        private fun Box.children(skip: Int = 0) = boxes(start + skip, end)
        private operator fun List<Box>.get(type: String) = firstOrNull { it.type == type }

        /** A table's entry count and its entries, if there is a sensible number of them. */
        private fun Box.table(entrySize: Int, max: Int): ByteBuffer? {
            if (end - start < 8) return null
            val count = bytes(start + 4, 4).getInt()
            if (count !in 1..max || start + 8 + count.toLong() * entrySize > end) return null
            return bytes(start + 8, count * entrySize)
        }

        fun open(): Mp4Index? {
            val top = boxes(0, file.size)
            if (top.firstOrNull()?.type != "ftyp") return null
            val moov = top["moov"]?.children() ?: return null
            // A fragmented file has its tables elsewhere.
            if (moov["mvex"] != null) return null
            val sound = moov.filter { it.type == "trak" }.map { it.children() }.filter { trak ->
                val handler = trak["mdia"]?.children()?.get("hdlr") ?: return@filter false
                handler.end - handler.start >= 12 && String(bytes(handler.start + 8, 4).array(), Charsets.ISO_8859_1) == "soun"
            }
            val trak = sound.singleOrNull() ?: return null
            val mdia = trak["mdia"]!!.children()
            val stbl = mdia["minf"]?.children()?.get("stbl")?.children() ?: return null

            val header = mdia["mdhd"] ?: return null
            val wide = bytes(header.start, 1).get().toInt() == 1
            val timescale = bytes(header.start + if (wide) 20 else 12, 4).getInt().toLong()
            if (timescale !in 1..1_000_000) return null

            val config = audioConfig(stbl["stsd"] ?: return null) ?: return null
            val sizes = stbl["stsz"] ?: return null
            val sizeHead = bytes(sizes.start + 4, 8)
            val fixed = sizeHead.getInt()
            val frames = sizeHead.getInt()
            if (fixed < 0 || frames <= 0 || fixed == 0 && sizes.start + 12 + frames * 4L > sizes.end) return null

            val durations = durations(stbl["stts"] ?: return null, frames) ?: return null
            val offsets = offsets(stbl) ?: return null
            val chunks = chunks(stbl["stsc"] ?: return null, offsets.size, frames) ?: return null
            val start = startTime(trak["edts"]?.children()?.get("elst"), timescale) ?: return null
            return Mp4Index(file, timescale, start, config, frames, durations, chunks, offsets, fixed, sizes.start + 12)
        }

        private fun durations(stts: Box, frames: Int): Runs? {
            val t = stts.table(8, MAX_ENTRIES) ?: return null
            val n = t.capacity() / 8
            val firstFrame = IntArray(n)
            val firstTime = LongArray(n)
            val length = IntArray(n)
            var frame = 0L
            var time = 0L
            for (i in 0 until n) {
                val count = t.getInt()
                val each = t.getInt()
                if (count <= 0 || each < 0) return null
                firstFrame[i] = frame.toInt()
                firstTime[i] = time
                length[i] = each
                frame += count
                time += count.toLong() * each
                if (frame > Int.MAX_VALUE) return null
            }
            return if (frame == frames.toLong() && time > 0) Runs(firstFrame, firstTime, length) else null
        }

        private fun offsets(stbl: List<Box>): LongArray? {
            stbl["stco"]?.let { box ->
                val t = box.table(4, MAX_ENTRIES) ?: return null
                return LongArray(t.capacity() / 4) { t.getInt().toLong() and 0xffffffffL }
            }
            val t = stbl["co64"]?.table(8, MAX_ENTRIES) ?: return null
            return LongArray(t.capacity() / 8) { t.getLong() }
        }

        private fun chunks(stsc: Box, chunkCount: Int, frames: Int): Chunks? {
            val t = stsc.table(12, MAX_ENTRIES) ?: return null
            val n = t.capacity() / 12
            val firstChunk = IntArray(n)
            val perChunk = IntArray(n)
            for (i in 0 until n) {
                firstChunk[i] = t.getInt() - 1
                perChunk[i] = t.getInt()
                t.getInt()
                if (perChunk[i] <= 0 || firstChunk[i] !in 0 until chunkCount || i > 0 && firstChunk[i] <= firstChunk[i - 1]) return null
            }
            if (firstChunk[0] != 0) return null
            val firstFrame = IntArray(n)
            var frame = 0L
            for (i in 0 until n) {
                firstFrame[i] = frame.toInt()
                frame += (if (i + 1 < n) firstChunk[i + 1] - firstChunk[i] else chunkCount - firstChunk[i]).toLong() * perChunk[i]
                if (frame > Int.MAX_VALUE) return null
            }
            // The last chunk may be cut short, but there must be one for every frame.
            return if (frame >= frames && firstFrame.last() < frames) Chunks(firstChunk, firstFrame, perChunk) else null
        }

        /** Most files skip a moment of encoder warm-up. Real editing is left to Media3. */
        private fun startTime(elst: Box?, timescale: Long): Long? {
            if (elst == null) return 0
            val wide = bytes(elst.start, 1).get().toInt() == 1
            val t = elst.table(if (wide) 20 else 12, 16) ?: return null
            val starts = ArrayList<Long>()
            while (t.hasRemaining()) {
                if (wide) t.getLong() else t.getInt()
                starts += if (wide) t.getLong() else t.getInt().toLong()
                t.getInt()
            }
            return starts.singleOrNull()?.takeIf { it in 0..timescale }
        }

        /** The AudioSpecificConfig of plain AAC, or null for any other codec. */
        private fun audioConfig(stsd: Box): ByteArray? {
            if (bytes(stsd.start + 4, 4).getInt() != 1) return null
            val entry = stsd.children(skip = 8).firstOrNull()?.takeIf { it.type == "mp4a" && it.end - it.start >= 28 } ?: return null
            // Version 1 is QuickTime's, with 16 more bytes and sometimes a wrapper.
            val skip = when (bytes(entry.start + 8, 2).getShort().toInt()) {
                0 -> 28
                1 -> 44
                else -> return null
            }
            val inside = entry.children(skip)
            val esds = inside["esds"] ?: inside["wave"]?.children()?.get("esds") ?: return null
            if (esds.end - esds.start !in 5..4096) return null
            val b = bytes(esds.start + 4, (esds.end - esds.start - 4).toInt())

            fun descriptor(tag: Int): Int? {
                if (!b.hasRemaining() || b.get().toInt() != tag) return null
                var size = 0
                do {
                    val more = b.get().toInt()
                    size = size shl 7 or (more and 0x7f)
                } while (more and 0x80 != 0)
                return size
            }
            descriptor(3) ?: return null
            b.getShort()
            val flags = b.get().toInt()
            if (flags and 0x80 != 0) b.getShort()
            if (flags and 0x40 != 0) b.position(b.position() + 1 + (b.get(b.position()).toInt() and 0xff))
            if (flags and 0x20 != 0) b.getShort()
            descriptor(4) ?: return null
            if (b.get().toInt() != MPEG4_AUDIO) return null
            b.position(b.position() + 12)
            val size = descriptor(5) ?: return null
            if (size !in 2..64) return null
            val config = ByteArray(size).also(b::get)
            // Low complexity, or with the usual two extensions; the rest is rare and has its own rules.
            return config.takeIf { (it[0].toInt() and 0xff) shr 3 in setOf(2, 5, 29) }
        }
    }

    companion object {
        /** Frame sizes read from the file at a time. */
        private const val BLOCK = 8 * 1024
        private const val MAX_ENTRIES = 4_000_000
        private const val MAX_BOXES = 10_000
        private const val MPEG4_AUDIO = 0x40

        /** Turns binarySearch's answer into the entry at or before what was looked for. */
        private fun floor(found: Int, size: Int) = (if (found >= 0) found else -found - 2).coerceIn(0, size - 1)

        /** Returns null, and leaves the file open, when Media3's own reader should be used. */
        fun open(file: RandomFile): Mp4Index? = try {
            Reader(file).open()
        } catch (_: EOFException) {
            null
        } catch (_: java.nio.BufferUnderflowException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IOException) {
            null
        }
    }
}
