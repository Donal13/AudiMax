package com.donnydon.audimax.playback

import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow

/** What the playback service is doing, shared in-process with the UI and widgets. */
data class NowPlayingState(
    val book: PlayableBook? = null,
    /** True while the listener wants audio, including while it buffers. */
    val isPlaying: Boolean = false,
    /** Position in the whole book, refreshed every few seconds. The UI polls for more. */
    val positionMs: Long = 0,
    val speed: Float = 1f,
    /** Where a large jump started, to offer a way back. */
    val jumpedFromMs: Long? = null,
    val error: String? = null,
) {
    val bookId get() = book?.id ?: -1
}

@UnstableApi
class NowPlaying {
    val state = MutableStateFlow(NowPlayingState())

    /** The live player while the service runs. Main thread only. */
    var player: BookPlayer? = null
}
