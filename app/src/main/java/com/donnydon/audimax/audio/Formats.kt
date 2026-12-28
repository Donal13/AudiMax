package com.donnydon.audimax.audio

/** Which decoder plays a file. */
enum class Engine {
    /** Android's own decoders, through Media3. */
    NATIVE,

    /** The bundled FFmpeg. */
    FFMPEG,
}

object Formats {
    /** File types the library scan picks up. */
    val AUDIO_EXTENSIONS: Set<String> = setOf(
        "mp3", "mp2", "mp1", "mpga", "m4b", "m4a", "m4p", "mp4", "aac", "adts", "3gp", "3ga", "caf",
        "ogg", "oga", "opus", "spx", "flac", "wav", "wave", "w64", "rf64", "aif", "aiff", "aifc", "au", "snd",
        "wma", "asf", "xwma", "mka", "webm", "ape", "wv", "mpc", "mp+", "mpp", "tta", "tak", "shn", "alac",
        "ac3", "eac3", "ec3", "dts", "dtshd", "thd", "amr", "awb", "ra", "rm", "ram", "oma", "aa3", "qcp",
        "dsf", "dff", "voc", "aa", "aax", "aaxc",
    )

    val IMAGE_EXTENSIONS: Set<String> = setOf("jpg", "jpeg", "png", "webp")

    /**
     * Containers and codecs, by FFmpeg's names, that every supported Android version plays well
     * and seeks accurately. Anything else goes to FFmpeg, as does a file Android trips over.
     *
     * Raw AAC is left out on purpose: without an index Android can only guess where to seek.
     */
    private val nativePairs: Map<String, Set<String>> = mapOf(
        "mp3" to setOf("mp3"),
        "mov" to setOf("aac", "mp3", "flac", "opus"),
        "ogg" to setOf("vorbis", "opus", "flac"),
        "flac" to setOf("flac"),
        "wav" to setOf("pcm_s16le", "pcm_u8", "pcm_s24le", "pcm_f32le"),
        "matroska" to setOf("aac", "mp3", "vorbis", "opus", "flac"),
    )

    fun engineFor(probe: ProbeResult): Engine {
        // FFmpeg names some demuxers as lists, such as "mov,mp4,m4a,3gp,3g2,mj2".
        val container = probe.format.substringBefore(',')
        val native = probe.codec in nativePairs[container].orEmpty() && probe.channels in 1..2
        return if (native) Engine.NATIVE else Engine.FFMPEG
    }

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    /** A short name for people, such as "M4B" or "WMA". */
    fun label(fileName: String): String = extension(fileName).uppercase()
}
