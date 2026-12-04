package com.nexusapps.videocallmoick.call

import org.webrtc.EglBase
import org.webrtc.HardwareVideoEncoderFactory
import org.webrtc.SoftwareVideoEncoderFactory
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoEncoder
import org.webrtc.VideoEncoderFactory

/**
 * Prefer hardware H.264 (high profile when available) over VP8/VP9 software paths.
 * Web portals typically decode H.264 more cleanly at the same bitrate.
 */
class PreferH264VideoEncoderFactory(
    eglContext: EglBase.Context?
) : VideoEncoderFactory {

    private val hardware = HardwareVideoEncoderFactory(
        eglContext,
        /* enableIntelVp8Encoder= */ true,
        /* enableH264HighProfile= */ true
    )
    private val software = SoftwareVideoEncoderFactory()

    override fun createEncoder(videoCodecInfo: VideoCodecInfo): VideoEncoder? {
        return hardware.createEncoder(videoCodecInfo) ?: software.createEncoder(videoCodecInfo)
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
        val merged = LinkedHashMap<String, VideoCodecInfo>()
        fun key(info: VideoCodecInfo): String =
            info.name.uppercase() + "|" + (info.params?.toSortedMap()?.toString() ?: "")

        // Hardware first so H264 HW wins ties.
        hardware.supportedCodecs.forEach { merged[key(it)] = it }
        software.supportedCodecs.forEach { merged.putIfAbsent(key(it), it) }

        return merged.values
            .sortedWith(
                compareBy<VideoCodecInfo> { codecRank(it) }
                    .thenByDescending { it.name.equals("H264", true) && isHighProfile(it) }
            )
            .toTypedArray()
    }

    private fun codecRank(info: VideoCodecInfo): Int = when {
        info.name.equals("H264", ignoreCase = true) -> 0
        info.name.equals("VP8", ignoreCase = true) -> 1
        info.name.equals("VP9", ignoreCase = true) -> 2
        else -> 3
    }

    private fun isHighProfile(info: VideoCodecInfo): Boolean {
        val profile = info.params?.get(VideoCodecInfo.H264_FMTP_PROFILE_LEVEL_ID).orEmpty()
        return profile.startsWith("640c", ignoreCase = true) ||
            profile.equals(VideoCodecInfo.H264_CONSTRAINED_HIGH_3_1, ignoreCase = true)
    }
}
