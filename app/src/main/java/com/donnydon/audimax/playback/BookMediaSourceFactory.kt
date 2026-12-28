package com.donnydon.audimax.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.wav.WavExtractor
import com.donnydon.audimax.audio.FfmpegDataSource

/** Picks the decoder for each file, and the way to seek in it. */
@UnstableApi
class BookMediaSourceFactory(private val context: Context) : MediaSource.Factory {
    private val files = DefaultDataSource.Factory(context)

    private val standard = ProgressiveMediaSource.Factory(
        files, DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true),
    )

    /** MP3s with a variable bitrate. Media3 asks for the extractor on its loading thread. */
    private val indexed = ProgressiveMediaSource.Factory(files, object : ExtractorsFactory {
        override fun createExtractors(): Array<Extractor> = DefaultExtractorsFactory().createExtractors()

        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
            Mp3Index.of(context, uri)?.let { arrayOf(IndexedMp3Extractor(it)) } ?: createExtractors()
    })

    private val ffmpeg = ProgressiveMediaSource.Factory(
        FfmpegDataSource.Factory(context), ExtractorsFactory { arrayOf(WavExtractor()) },
    )

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val config = mediaItem.localConfiguration
        val factory = when {
            FfmpegDataSource.isWrapped(config?.uri) -> ffmpeg
            (config?.tag as? PlayFile)?.vbr == true -> indexed
            else -> standard
        }
        return factory.createMediaSource(mediaItem)
    }

    override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_OTHER)

    // Local files need neither DRM nor retry rules.
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory = this
    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory = this
}
