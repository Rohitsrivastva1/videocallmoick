package com.nexusapps.videocallmoick.call

import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.mediasoup.droid.Consumer
import org.mediasoup.droid.Producer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Periodic SEND/RECV quality logs: resolution, fps, bitrate, codec.
 * Tag filter in Logcat: `VideoQuality`
 */
class VideoQualityLogger {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var runnable: Runnable? = null

    private var videoProducer: Producer? = null
    private val videoConsumers = ConcurrentHashMap<String, Consumer>()

    private val localFrame = FrameProbe("local")
    private val remoteFrame = FrameProbe("remote")
    private val screenFrame = FrameProbe("screen")

    private var lastOutboundBytes = AtomicLong(-1)
    private var lastOutboundTs = AtomicLong(0)
    private val lastInboundBytes = ConcurrentHashMap<String, Long>()
    private val lastInboundTs = ConcurrentHashMap<String, Long>()
    private var lastLoggedSendWidth = AtomicInteger(0)

    val localSink: VideoSink get() = localFrame
    val remoteSink: VideoSink get() = remoteFrame
    val screenSink: VideoSink get() = screenFrame

    fun attachLocalTrack(track: VideoTrack?) {
        track?.addSink(localFrame)
    }

    fun detachLocalTrack(track: VideoTrack?) {
        try {
            track?.removeSink(localFrame)
        } catch (_: Exception) {
        }
    }

    fun setVideoProducer(producer: Producer?) {
        videoProducer = producer
    }

    fun addVideoConsumer(consumerId: String, consumer: Consumer, isScreen: Boolean) {
        videoConsumers[consumerId] = consumer
        val track = consumer.track as? VideoTrack ?: return
        if (isScreen) track.addSink(screenFrame) else track.addSink(remoteFrame)
    }

    fun removeVideoConsumer(consumerId: String, isScreen: Boolean) {
        val consumer = videoConsumers.remove(consumerId) ?: return
        try {
            val track = consumer.track as? VideoTrack
            if (isScreen) track?.removeSink(screenFrame) else track?.removeSink(remoteFrame)
        } catch (_: Exception) {
        }
        lastInboundBytes.remove(consumerId)
        lastInboundTs.remove(consumerId)
    }

    fun start(intervalMs: Long = 3_000L) {
        stop()
        val tick = object : Runnable {
            override fun run() {
                logOnce()
                mainHandler.postDelayed(this, intervalMs)
            }
        }
        runnable = tick
        mainHandler.postDelayed(tick, intervalMs)
        Log.i(TAG, "quality monitor started (every ${intervalMs}ms)")
    }

    fun stop() {
        runnable?.let { mainHandler.removeCallbacks(it) }
        runnable = null
    }

    fun logConfiguredSend(width: Int, height: Int, fps: Int, minKbps: Int, startKbps: Int, maxKbps: Int, codec: String) {
        Log.i(
            TAG,
            "SEND target: ${width}x${height} @ ${fps}fps | bitrate ${minKbps}-${maxKbps} kbps (start $startKbps) | codec=$codec"
        )
    }

    private fun logOnce() {
        logSend()
        logRecv()
    }

    private fun logSend() {
        val frame = localFrame.snapshot()
        val producer = videoProducer
        if (producer == null) {
            Log.i(TAG, "SEND: (no video producer yet) localFrame=${frame.label()}")
            return
        }
        try {
            val statsJson = producer.stats
            val parsed = parseOutbound(statsJson)
            val now = System.currentTimeMillis()
            val bitrateKbps = estimateBitrateKbps(
                bytes = parsed.bytesSent,
                now = now,
                lastBytes = lastOutboundBytes,
                lastTs = lastOutboundTs
            )
            val soft = parsed.width > 0 && (parsed.width * parsed.height) < (640 * 480)
            val prevW = lastLoggedSendWidth.getAndSet(parsed.width)
            if (prevW >= 640 && parsed.width in 1..479) {
                Log.e(
                    TAG,
                    "SEND RESOLUTION COLLAPSED ${prevW}px → ${parsed.width}x${parsed.height}. " +
                        "WebRTC quality-scaler/CPU adapt still active or overloaded."
                )
            }
            Log.i(
                TAG,
                "SEND: ${parsed.width}x${parsed.height} @ ${parsed.fps}fps | " +
                    "~${bitrateKbps} kbps | codec=${parsed.codec} | " +
                    "framesSent=${parsed.framesSent} | localProbe=${frame.label()} | " +
                    "paused=${producer.isPaused}" +
                    if (soft) " | WARNING low-res (web will look blurry)" else ""
            )
        } catch (e: Exception) {
            Log.w(TAG, "SEND stats failed: ${e.message} | localProbe=${localFrame.snapshot().label()}")
        }
    }

    private fun logRecv() {
        if (videoConsumers.isEmpty()) {
            Log.i(TAG, "RECV: (no remote video consumers) remoteProbe=${remoteFrame.snapshot().label()}")
            return
        }
        videoConsumers.forEach { (id, consumer) ->
            val isScreen = consumer.appData.contains("screen")
            val probe = if (isScreen) screenFrame.snapshot() else remoteFrame.snapshot()
            try {
                val statsJson = consumer.stats
                val parsed = parseInbound(statsJson)
                val now = System.currentTimeMillis()
                val lastB = AtomicLong(lastInboundBytes[id] ?: -1L)
                val lastT = AtomicLong(lastInboundTs[id] ?: 0L)
                val bitrateKbps = estimateBitrateKbps(parsed.bytesReceived, now, lastB, lastT)
                lastInboundBytes[id] = lastB.get()
                lastInboundTs[id] = lastT.get()
                Log.i(
                    TAG,
                    "RECV[$id]: ${parsed.width}x${parsed.height} @ ${parsed.fps}fps | " +
                        "~${bitrateKbps} kbps | codec=${parsed.codec} | " +
                        "framesReceived=${parsed.framesReceived} | probe=${probe.label()} | " +
                        "kind=${consumer.kind} paused=${consumer.isPaused}"
                )
            } catch (e: Exception) {
                Log.w(TAG, "RECV[$id] stats failed: ${e.message} | probe=${probe.label()}")
            }
        }
    }

    private fun estimateBitrateKbps(
        bytes: Long,
        now: Long,
        lastBytes: AtomicLong,
        lastTs: AtomicLong
    ): Int {
        val prevB = lastBytes.get()
        val prevT = lastTs.get()
        lastBytes.set(bytes)
        lastTs.set(now)
        if (prevB < 0 || prevT <= 0 || bytes < prevB || now <= prevT) return -1
        val bits = (bytes - prevB) * 8.0
        val seconds = (now - prevT) / 1000.0
        if (seconds <= 0) return -1
        return (bits / seconds / 1000.0).toInt()
    }

    private data class StreamStats(
        val width: Int,
        val height: Int,
        val fps: Double,
        val bytesSent: Long = -1,
        val bytesReceived: Long = -1,
        val framesSent: Long = -1,
        val framesReceived: Long = -1,
        val codec: String
    )

    private fun parseOutbound(raw: String): StreamStats {
        val (reports, codecs) = splitReports(raw)
        var width = 0
        var height = 0
        var fps = 0.0
        var bytes = -1L
        var frames = -1L
        var codecId: String? = null
        for (i in 0 until reports.length()) {
            val o = reports.optJSONObject(i) ?: continue
            val type = o.optString("type")
            if (type != "outbound-rtp" && type != "remote-inbound-rtp") continue
            if (o.has("kind") && o.optString("kind") != "video") continue
            if (o.has("mediaType") && o.optString("mediaType") != "video") continue
            if (type == "outbound-rtp") {
                width = o.optInt("frameWidth", width)
                height = o.optInt("frameHeight", height)
                fps = o.optDouble("framesPerSecond", fps)
                bytes = o.optLong("bytesSent", bytes)
                frames = o.optLong("framesSent", frames)
                if (o.has("codecId")) codecId = o.optString("codecId")
            }
        }
        return StreamStats(width, height, fps, bytesSent = bytes, framesSent = frames, codec = resolveCodec(codecs, codecId))
    }

    private fun parseInbound(raw: String): StreamStats {
        val (reports, codecs) = splitReports(raw)
        var width = 0
        var height = 0
        var fps = 0.0
        var bytes = -1L
        var frames = -1L
        var codecId: String? = null
        for (i in 0 until reports.length()) {
            val o = reports.optJSONObject(i) ?: continue
            val type = o.optString("type")
            if (type != "inbound-rtp" && type != "track") continue
            if (o.has("kind") && o.optString("kind") != "video") continue
            if (o.has("mediaType") && o.optString("mediaType") != "video") continue
            width = o.optInt("frameWidth", width)
            height = o.optInt("frameHeight", height)
            fps = o.optDouble("framesPerSecond", fps)
            if (o.has("bytesReceived")) bytes = o.optLong("bytesReceived", bytes)
            if (o.has("framesReceived")) frames = o.optLong("framesReceived", frames)
            if (o.has("codecId")) codecId = o.optString("codecId")
        }
        return StreamStats(
            width, height, fps,
            bytesReceived = bytes,
            framesReceived = frames,
            codec = resolveCodec(codecs, codecId)
        )
    }

    private fun splitReports(raw: String): Pair<JSONArray, Map<String, String>> {
        val codecs = mutableMapOf<String, String>()
        val arr = when {
            raw.trim().startsWith("[") -> JSONArray(raw)
            raw.trim().startsWith("{") -> {
                val obj = JSONObject(raw)
                when {
                    obj.has("stats") && obj.opt("stats") is JSONArray -> obj.getJSONArray("stats")
                    obj.has("values") && obj.opt("values") is JSONArray -> obj.getJSONArray("values")
                    else -> {
                        // Map-shaped report: flatten values
                        val out = JSONArray()
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = obj.opt(k)
                            if (v is JSONObject) out.put(v)
                        }
                        out
                    }
                }
            }
            else -> JSONArray()
        }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("type") == "codec") {
                val id = o.optString("id")
                val mime = o.optString("mimeType").ifBlank { o.optString("mime_type") }
                if (id.isNotBlank() && mime.isNotBlank()) codecs[id] = mime
            }
        }
        return arr to codecs
    }

    private fun resolveCodec(codecs: Map<String, String>, codecId: String?): String {
        if (codecId.isNullOrBlank()) return "?"
        return codecs[codecId] ?: codecId
    }

    private class FrameProbe(private val name: String) : VideoSink {
        private val width = AtomicInteger(0)
        private val height = AtomicInteger(0)
        private val frames = AtomicLong(0)
        private val lastTs = AtomicLong(0)
        private val fpsEstimate = AtomicReference("0")

        override fun onFrame(frame: VideoFrame) {
            width.set(frame.rotatedWidth)
            height.set(frame.rotatedHeight)
            val count = frames.incrementAndGet()
            val now = System.currentTimeMillis()
            val prev = lastTs.getAndSet(now)
            if (prev > 0 && now > prev && count % 30L == 0L) {
                // rough instantaneous from last gap is noisy; leave probe as resolution tracker
            }
            fpsEstimate.set("live")
        }

        fun snapshot(): ProbeSnap = ProbeSnap(name, width.get(), height.get(), frames.get())
    }

    private data class ProbeSnap(val name: String, val w: Int, val h: Int, val frames: Long) {
        fun label(): String = if (frames == 0L) "$name:no-frames" else "$name:${w}x${h} frames=$frames"
    }

    companion object {
        const val TAG = "VideoQuality"
    }
}
