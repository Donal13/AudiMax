package com.donnydon.audimax

import com.donnydon.audimax.playback.Mp4Index
import com.donnydon.audimax.playback.RandomFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.nio.ByteBuffer
import kotlin.random.Random

class Mp4IndexTest {
    private class Bytes(private val data: ByteArray) : RandomFile {
        var bytesRead = 0L
        override val size get() = data.size.toLong()
        override fun read(position: Long, into: ByteArray, count: Int) {
            if (position < 0 || position + count > data.size) throw EOFException()
            data.copyInto(into, 0, position.toInt(), position.toInt() + count)
            bytesRead += count
        }
        override fun close() = Unit
    }

    private val config = byteArrayOf(0x12, 0x10)

    private fun ints(vararg v: Int): ByteArray = ByteBuffer.allocate(v.size * 4).apply { v.forEach(::putInt) }.array()
    private fun box(type: String, vararg parts: ByteArray): ByteArray {
        val size = 8 + parts.sumOf { it.size }
        return parts.fold(ints(size) + type.toByteArray(Charsets.ISO_8859_1)) { a, b -> a + b }
    }

    private class Frame(val position: Long, val size: Int, val time: Long)

    /** Writes the tables for made-up frames, in chunks with gaps between them. */
    private inner class Film(
        chunkSizes: List<Int>,
        random: Random = Random(1),
        val timescale: Int = 1000,
        warmUp: Int? = null,
        wide: Boolean = false,
        objectType: Int = 0x40,
        length: (Int) -> Int = { 20 },
        extraTrack: String = "text",
    ) {
        val frames = ArrayList<Frame>()
        val file: Bytes

        init {
            val offsets = ArrayList<Long>()
            var position = 5_000L
            var time = 0L
            for (n in chunkSizes) {
                position += random.nextInt(300)
                offsets += position
                repeat(n) {
                    val size = 1 + random.nextInt(700)
                    frames += Frame(position, size, time)
                    position += size
                    time += length(frames.size - 1)
                }
            }
            val lengths = frames.indices.map(length)
            val stts = ArrayList<Int>()
            for (l in lengths) if (stts.isNotEmpty() && stts.last() == l) stts[stts.size - 2]++ else { stts += 1; stts += l }
            val stsc = ArrayList<Int>()
            chunkSizes.forEachIndexed { i, n -> if (i == 0 || chunkSizes[i - 1] != n) stsc += listOf(i + 1, n, 1) }

            val esds = box(
                "esds", ints(0), byteArrayOf(3, 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 25, 0, 1, 0, 4, 17, objectType.toByte()),
                ByteArray(12), byteArrayOf(5, config.size.toByte()), config,
            )
            val table = box(
                "stbl",
                box("stsd", ints(0, 1), box("mp4a", ByteArray(28), esds)),
                box("stts", ints(0, stts.size / 2, *stts.toIntArray())),
                box("stsc", ints(0, stsc.size / 3, *stsc.toIntArray())),
                box("stsz", ints(0, 0, frames.size, *frames.map { it.size }.toIntArray())),
                if (wide) box("co64", ints(0, offsets.size), ByteBuffer.allocate(offsets.size * 8).apply { offsets.forEach(::putLong) }.array())
                else box("stco", ints(0, offsets.size, *offsets.map { it.toInt() }.toIntArray())),
            )
            val edit = warmUp?.let { box("edts", box("elst", ints(0, 1, 1000, it, 65536))) } ?: ByteArray(0)
            fun track(kind: String, tables: ByteArray, edits: ByteArray = ByteArray(0)) = box(
                "trak", box("tkhd", ByteArray(84)), edits,
                box("mdia", box("mdhd", ints(0, 0, 0, timescale, 0, 0)), box("hdlr", ints(0, 0), kind.toByteArray(), ByteArray(13)), box("minf", tables)),
            )
            val moov = box("moov", box("mvhd", ByteArray(100)), track(extraTrack, box("stbl")), track("soun", table, edit))
            val start = box("ftyp", ByteArray(12))
            val data = ByteBuffer.allocate(position.toInt() - start.size).putInt(position.toInt() - start.size).put("mdat".toByteArray()).array()
            file = Bytes(start + data + moov)
        }

        val index by lazy { Mp4Index.open(file) }
    }

    private fun check(film: Film, warmUp: Long = 0) {
        val index = film.index!!
        assertArrayEquals(config, index.audioConfig)
        assertEquals(film.frames.size, index.frameCount)
        fun us(time: Long) = (time - warmUp) * 1_000_000 / film.timescale

        val all = index.Cursor()
        for (f in film.frames) {
            assertEquals(f.position, all.position)
            assertEquals(f.size, all.size)
            assertEquals(us(f.time), all.timeUs)
            all.next()
        }
        assertTrue(all.atEnd)

        // From any place, in any order, a cursor lands on the frame that is playing then.
        val cursor = index.Cursor()
        val random = Random(2)
        repeat(300) {
            val at = random.nextLong(index.durationUs + 50_000)
            cursor.seekTo(at)
            val expected = film.frames.last { us(it.time) <= at }
            assertEquals(expected.position, cursor.position)
            assertEquals(expected.size, cursor.size)
            val (time, chunk) = index.seekPoint(at)
            assertEquals(maxOf(us(expected.time), 0), time)
            assertTrue(chunk <= expected.position)
            if (!cursor.atEnd) cursor.next()
        }
    }

    @Test fun evenChunks() = check(Film(List(50) { 20 }))

    @Test fun unevenChunks() {
        val random = Random(3)
        check(Film(List(400) { if (it % 7 < 3) 5 else 1 + random.nextInt(40) }, wide = true))
    }

    @Test fun oneHugeChunk() = check(Film(listOf(30_000)))

    @Test fun framesOfDifferentLengths() = check(Film(List(60) { 9 }, length = { if (it % 50 == 0) 7 else 20 }))

    @Test fun skipsTheWarmUp() = check(Film(List(30) { 10 }, warmUp = 45), warmUp = 45)

    @Test fun readsOnlyWhatItNeeds() {
        val film = Film(List(5_000) { 20 })
        val index = film.index!!
        film.file.bytesRead = 0
        index.seekPoint(index.durationUs / 2)
        assertEquals(0L, film.file.bytesRead)
        index.Cursor().seekTo(index.durationUs / 2)
        assertTrue("${film.file.bytesRead}", film.file.bytesRead <= 32 * 1024)
    }

    @Test fun leavesOtherFilesAlone() {
        assertNotNull(Film(listOf(3)).index)
        assertNull("MP3 in MP4", Film(listOf(3), objectType = 0x6b).index)
        assertNull("real edits", Film(listOf(3), warmUp = 5_000).index)
        assertNull("two sound tracks", Film(listOf(3), extraTrack = "soun").index)
        assertNull(Mp4Index.open(Bytes(ByteArray(0))))
        assertNull(Mp4Index.open(Bytes(ByteArray(5_000) { it.toByte() })))
    }
}
