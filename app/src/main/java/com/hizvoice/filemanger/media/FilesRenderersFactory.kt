package com.hizvoice.filemanger.media

import android.content.Context
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory

/**
 * V1.5.7 AC3 fix. The FFmpeg software decoders (NextLib
 * 1.8.0-0.9.0, paired with Media3 1.8.0, GPL-3.0) have shipped
 * since V1.0.6 as extension renderers at normal priority — but
 * "normal priority" means the platform MediaCodec renderer wins
 * whenever it merely CLAIMS a format. On camellia the platform
 * stack claims AC3/EAC3/DTS-family audio and then fails to
 * initialise/decode it, so the whole item errored and was
 * skipped; the FFmpeg renderer behind it was never tried.
 * (NextLib README: EXTENSION_RENDERER_MODE_ON "allows FFmpeg
 * when platform renderers cannot support a format" and "does
 * not automatically recover from runtime decoder failures".)
 *
 * Fix, surgical rather than PREFER-everything (software video
 * decode would burn battery on every MP4):
 * - The MediaCodec selector reports NO platform decoder for
 *   AC3 / EAC3 / EAC3-JOC / DTS / DTS-HD / DTS-Express / TrueHD,
 *   so track selection falls through to the FFmpeg audio
 *   renderer for exactly those codecs. AAC/MP3/H.264/HEVC stay
 *   on hardware.
 * - The audio sink downmixes >2-channel PCM to stereo
 *   (ChannelMixingAudioProcessor, matrices for 1–8 channels).
 *   A 5.1 AC3 track otherwise asks AudioTrack for a 5.1 channel
 *   mask the phone speaker route may refuse, failing sink
 *   configuration and erroring the whole item even with a
 *   working decoder.
 * - Decoder fallback is enabled so a platform decoder that
 *   fails to initialise falls back to the next platform decoder
 *   instead of erroring the item outright.
 */
@UnstableApi
class FilesRenderersFactory(context: Context) :
    NextRenderersFactory(context) {

    init {
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
        setEnableDecoderFallback(true)
        setMediaCodecSelector(FfmpegAudioCodecSelector)
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink =
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(
                enableAudioTrackPlaybackParams
            )
            .setAudioProcessors(
                arrayOf<AudioProcessor>(stereoDownmixProcessor())
            )
            .build()

    companion object {
        /**
         * Audio codecs the platform stack must not claim: FFmpeg
         * (NextLib FfmpegLibrary.getCodecName) decodes all of
         * these in software — ac3, eac3, dca (DTS/DTS-HD),
         * truehd.
         */
        val FFMPEG_AUDIO_MIME_TYPES: Set<String> = setOf(
            MimeTypes.AUDIO_AC3,
            MimeTypes.AUDIO_E_AC3,
            MimeTypes.AUDIO_E_AC3_JOC,
            MimeTypes.AUDIO_DTS,
            MimeTypes.AUDIO_DTS_HD,
            MimeTypes.AUDIO_DTS_EXPRESS,
            MimeTypes.AUDIO_TRUEHD
        )

        /**
         * Channel-mixing processor with a matrix for every
         * channel count 1–8 (an unhandled count would throw in
         * sink configuration): identity for mono/stereo,
         * constant-power downmix to stereo for 3–6 channels
         * (5.1 AC3/EAC3/DTS), hand-built downmix for 7–8
         * channels (7.1 TrueHD/DTS-HD; Media3 ships no default
         * matrix past 6 inputs). Coefficients are non-negative
         * per ChannelMixingMatrix's contract; front channels
         * dominate, centre feeds both sides, surrounds fold in
         * quietly.
         */
        fun stereoDownmixProcessor(): ChannelMixingAudioProcessor {
            val processor = ChannelMixingAudioProcessor()
            processor.putChannelMixingMatrix(
                ChannelMixingMatrix.createForConstantGain(1, 1)
            )
            processor.putChannelMixingMatrix(
                ChannelMixingMatrix.createForConstantGain(2, 2)
            )
            for (channels in 3..6) {
                processor.putChannelMixingMatrix(
                    ChannelMixingMatrix.createForConstantPower(
                        channels, 2
                    )
                )
            }
            // 7 channels (6.1) and 8 channels (7.1): row per
            // input channel, [left, right] coefficients.
            processor.putChannelMixingMatrix(
                ChannelMixingMatrix(
                    7, 2,
                    floatArrayOf(
                        0.7f, 0f,     // front left
                        0f, 0.7f,     // front right
                        0.5f, 0.5f,   // centre
                        0.3f, 0.3f,   // LFE / back centre
                        0.35f, 0f,    // back/side left
                        0f, 0.35f,    // back/side right
                        0.25f, 0.25f  // extra surround
                    )
                )
            )
            processor.putChannelMixingMatrix(
                ChannelMixingMatrix(
                    8, 2,
                    floatArrayOf(
                        0.7f, 0f,     // front left
                        0f, 0.7f,     // front right
                        0.5f, 0.5f,   // centre
                        0.3f, 0.3f,   // LFE
                        0.35f, 0f,    // side left
                        0f, 0.35f,    // side right
                        0.3f, 0f,     // back left
                        0f, 0.3f      // back right
                    )
                )
            )
            return processor
        }
    }
}

/**
 * MediaCodec selector that hides the platform decoders for the
 * FFmpeg-covered audio codecs (see [FilesRenderersFactory]) and
 * defers to the platform default for everything else.
 */
@UnstableApi
private object FfmpegAudioCodecSelector : MediaCodecSelector {
    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean
    ) = if (mimeType in FilesRenderersFactory.FFMPEG_AUDIO_MIME_TYPES) {
        emptyList()
    } else {
        MediaCodecSelector.DEFAULT.getDecoderInfos(
            mimeType, requiresSecureDecoder, requiresTunnelingDecoder
        )
    }
}
