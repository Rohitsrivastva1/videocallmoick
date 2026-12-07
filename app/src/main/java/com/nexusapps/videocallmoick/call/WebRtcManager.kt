package com.nexusapps.videocallmoick.call

import android.content.Context
import android.graphics.Matrix
import android.media.AudioManager
import android.util.Log
import org.json.JSONObject
import org.mediasoup.droid.Consumer
import org.mediasoup.droid.Device
import org.mediasoup.droid.MediasoupClient
import org.mediasoup.droid.PeerConnection
import org.mediasoup.droid.Producer
import org.mediasoup.droid.RecvTransport
import org.mediasoup.droid.SendTransport
import org.mediasoup.droid.Transport
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.EglBase
import org.webrtc.JavaI420Buffer
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnectionFactory
import org.webrtc.Priority
import org.webrtc.RendererCommon
import org.webrtc.RtpParameters
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.TextureBufferImpl
import org.webrtc.VideoFrame
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.YuvHelper
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.ArrayDeque
import java.util.concurrent.Executors
import kotlin.math.abs

class WebRtcManager(
    private val appContext: Context,
    private val localRenderer: SurfaceViewRenderer,
    private val remoteRenderer: SurfaceViewRenderer,
    private val screenShareRenderer: SurfaceViewRenderer,
    private val callbacks: Callbacks
) {

    interface Callbacks {
        fun emitConnectTransport(transportId: String, dtlsParameters: String)
        fun produceBlocking(
            transportId: String,
            kind: String,
            rtpParameters: String,
            appData: String,
            roomId: String
        ): String?

        fun emitCreateTransport(direction: String)
        fun emitConsume(transportId: String, producerId: String, rtpCapabilities: String)
        fun emitResumeConsumer(consumerId: String)
        fun emitCameraStatus(cameraOn: Boolean)
        fun emitMicStatus(micOn: Boolean)
        fun onScreenShareMode(enabled: Boolean)
        fun onRemoteCameraOff(name: String)
        fun onRemoteCameraOn()
    }

    private val produceExecutor = Executors.newSingleThreadExecutor()
    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var device: Device? = null
    private var pcOptions: PeerConnection.Options? = null

    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var audioSource: AudioSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var localAudioTrack: AudioTrack? = null

    private var sendTransport: SendTransport? = null
    private var recvTransport: RecvTransport? = null
    private var videoProducer: Producer? = null
    private var audioProducer: Producer? = null

    private var roomId: String = ""
    private var selfId: String = ""
    private var recvRequested = false
    private var consuming = false

    private val producerAppData = mutableMapOf<String, JSONObject?>()
    private val pendingProducers = ArrayDeque<String>()
    private val pendingSeen = mutableSetOf<String>()
    private val consumers = mutableMapOf<String, Consumer>()
    private var screenConsumerId: String? = null

    private var micOn = true
    private var cameraOn = true
    private var speakerOn = true

    /** Reused for I420 fallback only — avoid allocating every frame (that alone causes blur/drops). */
    private var i420Scratch: JavaI420Buffer? = null
    private val qualityLogger = VideoQualityLogger()
    private var captureWidth = TARGET_CAPTURE_WIDTH
    private var captureHeight = TARGET_CAPTURE_HEIGHT
    private var videoMinBitrateBps = VIDEO_MIN_BITRATE_BPS
    private var videoMaxBitrateBps = VIDEO_MAX_BITRATE_BPS
    private var videoMinBitrateKbps = VIDEO_MIN_BITRATE_KBPS
    private var videoStartBitrateKbps = VIDEO_START_BITRATE_KBPS
    private var videoMaxBitrateKbps = VIDEO_MAX_BITRATE_KBPS

    fun initialize() {
        // Load WebRTC native + apply field trials FIRST.
        // Do NOT call initializeFieldTrials() before native load — UnsatisfiedLinkError crash.
        // Do NOT let MediasoupClient.initialize() run first or trials are skipped → 180x320 drop.
        val fieldTrials =
            "WebRTC-Video-QualityScaling/Disabled/" +
                "WebRTC-VP8QualityScaler/Disabled/" +
                "WebRTC-PixelLimitResource/Disabled/" +
                "WebRTC-BalancedDegradationSettings/Disabled/" +
                "WebRTC-CpuVideoAdaptor/Disabled/" +
                "WebRTC-ForceSimulatedOveruseIntervalMs/Disabled/"
        // MediaSFU's AAR ships WebRTC JNI inside libmediasoupclient_so.so.
        // The default name, jingle_peerconnection_so, is not in the APK.
        val nativeLibrary = "mediasoupclient_so"
        try {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .setNativeLibraryName(nativeLibrary)
                    .setFieldTrials(fieldTrials)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
            )
            Log.i(TAG, "WebRTC initialized with quality-scaling disabled")
        } catch (t: Throwable) {
            Log.e(TAG, "PeerConnectionFactory.initialize failed", t)
            // Fallback without custom trials so the call can still start.
            try {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(appContext)
                        .setNativeLibraryName(nativeLibrary)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions()
                )
            } catch (t2: Throwable) {
                Log.e(TAG, "PeerConnectionFactory fallback init failed", t2)
                throw t2
            }
        }

        MediasoupClient.initialize(appContext)

        eglBase = EglBase.create()
        val egl = eglBase!!

        val adm = JavaAudioDeviceModule.builder(appContext)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()

        val encoderFactory = PreferH264VideoEncoderFactory(egl.eglBaseContext)
        val decoderFactory = DefaultVideoDecoderFactory(egl.eglBaseContext)

        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
        adm.release()

        device = Device()
        pcOptions = PeerConnection.Options().also { it.setFactory(factory) }

        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        am.isSpeakerphoneOn = true

        localRenderer.init(egl.eglBaseContext, null)
        localRenderer.setMirror(true)
        localRenderer.setZOrderMediaOverlay(true)
        localRenderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        localRenderer.setEnableHardwareScaler(true)

        remoteRenderer.init(egl.eglBaseContext, null)
        remoteRenderer.setMirror(false)
        remoteRenderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        remoteRenderer.setEnableHardwareScaler(true)

        screenShareRenderer.init(egl.eglBaseContext, null)
        screenShareRenderer.setMirror(false)
        screenShareRenderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        screenShareRenderer.setEnableHardwareScaler(false)
        screenShareRenderer.visibility = android.view.View.GONE

        startLocalMedia()
    }

    private fun startLocalMedia() {
        val f = factory ?: return
        val egl = eglBase ?: return

        audioSource = f.createAudioSource(MediaConstraints())
        localAudioTrack = f.createAudioTrack("BSNL_AUDIO", audioSource).also {
            it.setEnabled(true)
        }

        videoSource = f.createVideoSource(false)
        // Prefer maintaining resolution under load (avoid 720x1280 → 180x320 collapse).
        videoSource?.setIsScreencast(true)

        surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", egl.eglBaseContext)
        val selected = createCapturerWithBestSize()
        videoCapturer = selected.first
        val capturer = videoCapturer ?: return
        captureWidth = TARGET_CAPTURE_WIDTH
        captureHeight = TARGET_CAPTURE_HEIGHT
        if (selected.second >= 1280 && selected.third >= 720) {
            captureWidth = TARGET_CAPTURE_WIDTH
            captureHeight = TARGET_CAPTURE_HEIGHT
        } else {
            captureWidth = selected.second.coerceAtLeast(640)
            captureHeight = selected.third.coerceAtLeast(360)
        }
        applyBitrateForCapture(captureWidth, captureHeight)
        Log.i(
            TAG,
            "capture ${captureWidth}x${captureHeight}@${CAPTURE_FPS} " +
                "bitrate=${videoMinBitrateKbps}-${videoMaxBitrateKbps}kbps " +
                "(camera offered ${selected.second}x${selected.third})"
        )

        // Lock BOTH max orientations to full HD-ish pixel count so adapter cannot request 180x320.
        val maxPixels = captureWidth * captureHeight
        videoSource?.adaptOutputFormat(
            VideoSource.AspectRatio(captureWidth, captureHeight),
            maxPixels,
            VideoSource.AspectRatio(captureHeight, captureWidth),
            maxPixels,
            CAPTURE_FPS
        )

        val helper = surfaceTextureHelper ?: return
        val source = videoSource ?: return

        capturer.initialize(helper, appContext, object : org.webrtc.CapturerObserver {
            override fun onCapturerStarted(success: Boolean) {
                Log.i(TAG, "capturer started success=$success")
                source.capturerObserver.onCapturerStarted(success)
            }

            override fun onCapturerStopped() {
                source.capturerObserver.onCapturerStopped()
            }

            override fun onFrameCaptured(frame: VideoFrame) {
                // GPU rotate (low CPU). I420-every-frame caused CPU overuse → 180x320.
                val rotated = rotateToZeroGpu(frame)
                try {
                    source.capturerObserver.onFrameCaptured(rotated)
                } finally {
                    rotated.release()
                }
            }
        })
        capturer.startCapture(captureWidth, captureHeight, CAPTURE_FPS)

        localVideoTrack = f.createVideoTrack("BSNL_VIDEO", source).also {
            it.setEnabled(true)
            it.addSink(localRenderer)
            qualityLogger.attachLocalTrack(it)
        }
    }

    private fun applyBitrateForCapture(width: Int, height: Int) {
        videoMinBitrateBps = VIDEO_MIN_BITRATE_BPS
        videoMaxBitrateBps = VIDEO_MAX_BITRATE_BPS
        videoMinBitrateKbps = VIDEO_MIN_BITRATE_KBPS
        videoStartBitrateKbps = VIDEO_START_BITRATE_KBPS
        videoMaxBitrateKbps = VIDEO_MAX_BITRATE_KBPS
        Log.i(TAG, "bitrate ladder for ${width}x${height}: $videoMinBitrateKbps-$videoMaxBitrateKbps kbps")
    }

    /**
     * Bake orientation into the texture (rotation=0) on the GPU path so the HW encoder stays sharp
     * and CPU overuse detector does not crush resolution to 180x320.
     */
    private fun rotateToZeroGpu(frame: VideoFrame): VideoFrame {
        val rotation = ((frame.rotation % 360) + 360) % 360
        if (rotation == 0) {
            frame.retain()
            return frame
        }
        val buffer = frame.buffer
        if (buffer is TextureBufferImpl) {
            val matrix = Matrix()
            matrix.preTranslate(0.5f, 0.5f)
            matrix.preRotate(rotation.toFloat())
            matrix.preTranslate(-0.5f, -0.5f)
            val swapped = rotation == 90 || rotation == 270
            val outW = if (swapped) buffer.height else buffer.width
            val outH = if (swapped) buffer.width else buffer.height
            val rotatedTex = buffer.applyTransformMatrix(matrix, outW, outH)
            return VideoFrame(rotatedTex, 0, frame.timestampNs)
        }
        return rotateToZeroI420Fallback(frame, rotation)
    }

    private fun rotateToZeroI420Fallback(frame: VideoFrame, rotation: Int): VideoFrame {
        val src = frame.buffer.toI420() ?: run {
            frame.retain()
            return frame
        }
        try {
            val width = src.width
            val height = src.height
            val swapped = rotation == 90 || rotation == 270
            val outW = if (swapped) height else width
            val outH = if (swapped) width else height
            var dst = i420Scratch
            if (dst == null || dst.width != outW || dst.height != outH) {
                dst?.release()
                dst = JavaI420Buffer.allocate(outW, outH)
                i420Scratch = dst
            }
            dst.retain()
            YuvHelper.I420Rotate(
                src.dataY, src.strideY,
                src.dataU, src.strideU,
                src.dataV, src.strideV,
                dst.dataY, dst.strideY,
                dst.dataU, dst.strideU,
                dst.dataV, dst.strideV,
                width, height, rotation
            )
            return VideoFrame(dst, 0, frame.timestampNs)
        } finally {
            src.release()
        }
    }

    /** Returns capturer + chosen width/height. Prefer exact 1280x720 (sharp FE→web). */
    private fun createCapturerWithBestSize(): Triple<CameraVideoCapturer?, Int, Int> {
        val enumerator = Camera2Enumerator(appContext)
        val front = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
        val back = enumerator.deviceNames.firstOrNull { enumerator.isBackFacing(it) }
        val name = front ?: back
            ?: return Triple(null, TARGET_CAPTURE_WIDTH, TARGET_CAPTURE_HEIGHT)

        val formats = enumerator.getSupportedFormats(name).orEmpty()
        val (w, h) = pickBestCaptureSize(formats)
        Log.i(TAG, "camera=$name formats=${formats.size} picked=${w}x${h}")
        val capturer = enumerator.createCapturer(name, null)
        return Triple(capturer, w, h)
    }

    private fun pickBestCaptureSize(
        formats: List<org.webrtc.CameraEnumerationAndroid.CaptureFormat>
    ): Pair<Int, Int> {
        if (formats.isEmpty()) return TARGET_CAPTURE_WIDTH to TARGET_CAPTURE_HEIGHT
        // Exact 720p first — better than soft upscaled low-res or overloaded 1080p on weak encoders.
        val preferred = listOf(
            1280 to 720,
            1920 to 1080,
            960 to 540,
            640 to 360
        )
        for (target in preferred) {
            val exact = formats.firstOrNull { it.width == target.first && it.height == target.second }
            if (exact != null) return exact.width to exact.height
        }
        val targetPixels = TARGET_CAPTURE_WIDTH * TARGET_CAPTURE_HEIGHT
        val best = formats.minByOrNull { fmt ->
            abs(fmt.width * fmt.height - targetPixels)
        }
        return if (best != null) best.width to best.height
        else TARGET_CAPTURE_WIDTH to TARGET_CAPTURE_HEIGHT
    }

    fun onJoined(roomId: String, selfId: String, routerRtpCapabilities: String) {
        this.roomId = roomId
        this.selfId = selfId
        try {
            device?.load(routerRtpCapabilities, pcOptions)
            callbacks.emitCreateTransport("send")
        } catch (e: Exception) {
            Log.e(TAG, "device.load failed", e)
        }
    }

    fun onTransportCreated(direction: String, options: JSONObject) {
        val id = options.optString("id")
        val ice = options.opt("iceParameters").toStringValue()
        val cands = options.opt("iceCandidates").toStringValue()
        val dtls = options.opt("dtlsParameters").toStringValue()
        try {
            if (direction == "send") {
                createSendTransport(id, ice, cands, dtls)
            } else if (direction == "recv") {
                createRecvTransport(id, ice, cands, dtls)
            }
        } catch (e: Exception) {
            Log.e(TAG, "create transport $direction failed", e)
        }
    }

    private fun createSendTransport(
        id: String,
        ice: String,
        cands: String,
        dtls: String
    ) {
        val d = device ?: return
        sendTransport = d.createSendTransport(
            object : SendTransport.Listener {
                override fun onConnect(transport: Transport, dtlsParameters: String) {
                    callbacks.emitConnectTransport(transport.id, dtlsParameters)
                }

                override fun onConnectionStateChange(transport: Transport, connectionState: String) {
                    Log.d(TAG, "send transport state=$connectionState")
                }

                override fun onProduce(
                    transport: Transport,
                    kind: String,
                    rtpParameters: String,
                    appData: String
                ): String {
                    // Blocking call — produceLocalTracks runs off the socket thread.
                    // Empty producerId makes a broken local producer (audio-only symptom on web).
                    val producerId = callbacks.produceBlocking(
                        transport.id, kind, rtpParameters, appData, roomId
                    )
                    if (producerId.isNullOrBlank()) {
                        Log.e(TAG, "onProduce timeout/empty producerId kind=$kind")
                        throw IllegalStateException("meeting-produced timeout for $kind")
                    }
                    Log.i(TAG, "onProduce ok kind=$kind producerId=$producerId")
                    return producerId
                }

                override fun onProduceData(
                    transport: Transport,
                    sctpStreamParameters: String,
                    label: String,
                    protocol: String,
                    appData: String
                ): String = ""
            },
            id, ice, cands, dtls, null, pcOptions, null
        )
        produceLocalTracks()
    }

    private fun produceLocalTracks() {
        produceExecutor.execute {
            // Video and audio independently — video failure must not skip audio (or leave web audio-only
            // without us retrying video).
            try {
                produceVideo()
            } catch (e: Exception) {
                Log.e(TAG, "produceVideo failed", e)
            }
            try {
                produceAudio()
            } catch (e: Exception) {
                Log.e(TAG, "produceAudio failed", e)
            }
        }
    }

    private fun produceVideo() {
        val transport = sendTransport ?: run {
            Log.e(TAG, "produceVideo: sendTransport null")
            return
        }
        val track = localVideoTrack ?: run {
            Log.e(TAG, "produceVideo: localVideoTrack null")
            return
        }
        if (!track.enabled()) {
            track.setEnabled(true)
            Log.w(TAG, "produceVideo: track was disabled — re-enabled")
        }

        qualityLogger.logConfiguredSend(
            width = captureWidth,
            height = captureHeight,
            fps = CAPTURE_FPS,
            minKbps = videoMinBitrateKbps,
            startKbps = videoStartBitrateKbps,
            maxKbps = videoMaxBitrateKbps,
            codec = "auto(prefer H264 via encoder factory)"
        )

        // Attempt 1: quality encodings + bitrate options, codec=null (server/device negotiate).
        // Forcing a hand-built H264 codec JSON previously broke produce → web got audio only.
        val richEncoding = RtpParameters.Encoding(null, true, 1.0).apply {
            maxBitrateBps = videoMaxBitrateBps
            minBitrateBps = videoMinBitrateBps
            maxFramerate = CAPTURE_FPS
            bitratePriority = 4.0
            networkPriority = Priority.HIGH
        }
        val codecOptions =
            """{"videoGoogleStartBitrate":$videoStartBitrateKbps,"videoGoogleMinBitrate":$videoMinBitrateKbps,"videoGoogleMaxBitrate":$videoMaxBitrateKbps}"""

        // Only high-bitrate attempts — low-bitrate fallbacks were what made the web portal look like that screenshot.
        videoProducer = tryProduceVideo(
            transport, track,
            encodings = listOf(richEncoding),
            codecOptions = codecOptions,
            label = "high-bitrate-720p"
        ) ?: tryProduceVideo(
            transport, track,
            encodings = listOf(
                RtpParameters.Encoding(null, true, 1.0).apply {
                    maxBitrateBps = 3_000_000
                    minBitrateBps = 1_500_000
                    maxFramerate = 30
                }
            ),
            codecOptions = """{"videoGoogleStartBitrate":2500,"videoGoogleMinBitrate":1500,"videoGoogleMaxBitrate":3000}""",
            label = "mid-bitrate"
        )

        if (videoProducer == null) {
            Log.e(TAG, "produceVideo: all attempts failed — web will see audio only")
            return
        }

        Log.i(
            TAG,
            "produceVideo OK id=${videoProducer?.id} paused=${videoProducer?.isPaused} " +
                "trackEnabled=${track.enabled()} capture=${captureWidth}x${captureHeight}"
        )
        qualityLogger.setVideoProducer(videoProducer)
        qualityLogger.start(3_000L)
        callbacks.emitCameraStatus(true)
    }

    private fun tryProduceVideo(
        transport: SendTransport,
        track: VideoTrack,
        encodings: List<RtpParameters.Encoding>?,
        codecOptions: String?,
        label: String
    ): Producer? {
        return try {
            Log.i(TAG, "produceVideo attempt=$label")
            transport.produce(
                Producer.Listener { p -> Log.w(TAG, "video producer transport closed ${p.id}") },
                track,
                encodings,
                codecOptions,
                /* codec= */ null,
                """{"source":"camera"}"""
            ).also {
                Log.i(TAG, "produceVideo attempt=$label SUCCESS producerId=${it.id}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "produceVideo attempt=$label FAILED: ${e.message}", e)
            null
        }
    }

    private fun produceAudio() {
        val transport = sendTransport ?: return
        val track = localAudioTrack ?: return
        if (!track.enabled()) track.setEnabled(true)
        audioProducer = transport.produce(
            Producer.Listener { },
            track,
            null,
            null,
            null,
            null
        )
        Log.i(TAG, "produceAudio OK id=${audioProducer?.id}")
        callbacks.emitMicStatus(true)
    }

    private fun createRecvTransport(
        id: String,
        ice: String,
        cands: String,
        dtls: String
    ) {
        val d = device ?: return
        recvTransport = d.createRecvTransport(
            object : RecvTransport.Listener {
                override fun onConnect(transport: Transport, dtlsParameters: String) {
                    callbacks.emitConnectTransport(transport.id, dtlsParameters)
                }

                override fun onConnectionStateChange(transport: Transport, connectionState: String) {
                    Log.d(TAG, "recv transport state=$connectionState")
                }
            },
            id, ice, cands, dtls, null, pcOptions, null
        )
        consumeNext()
    }

    fun onNewProducer(
        producerId: String,
        participantId: String,
        kind: String,
        appData: JSONObject?
    ) {
        if (participantId == selfId) return
        if (kind != "audio" && kind != "video") return
        producerAppData[producerId] = appData
        if (pendingSeen.add(producerId)) {
            pendingProducers.add(producerId)
        }
        if (recvTransport == null) {
            if (!recvRequested) {
                recvRequested = true
                callbacks.emitCreateTransport("recv")
            }
            return
        }
        consumeNext()
    }

    fun consumeNext() {
        if (consuming) return
        val transport = recvTransport ?: return
        val producerId = pendingProducers.pollFirst() ?: return
        consuming = true
        try {
            val caps = device?.rtpCapabilities ?: return
            callbacks.emitConsume(transport.id, producerId, caps)
        } catch (e: Exception) {
            Log.e(TAG, "consumeNext emit failed", e)
            consuming = false
        }
    }

    fun onConsumed(
        consumerId: String,
        producerId: String,
        kind: String,
        rtpParameters: String
    ) {
        val transport = recvTransport ?: run {
            consuming = false
            return
        }
        val appData = producerAppData[producerId]?.toString()
        try {
            val consumer = transport.consume(
                Consumer.Listener { },
                consumerId,
                producerId,
                kind,
                rtpParameters,
                appData
            )
            consumers[consumerId] = consumer
            consumer.resume()
            callbacks.emitResumeConsumer(consumerId)

            val track = consumer.track
            when {
                kind == "video" && appData?.contains("screen") == true -> {
                    screenConsumerId = consumerId
                    (track as? VideoTrack)?.addSink(screenShareRenderer)
                    qualityLogger.addVideoConsumer(consumerId, consumer, isScreen = true)
                    Log.i(VideoQualityLogger.TAG, "RECV subscribed screen consumerId=$consumerId")
                    callbacks.onScreenShareMode(true)
                }
                kind == "video" -> {
                    (track as? VideoTrack)?.addSink(remoteRenderer)
                    qualityLogger.addVideoConsumer(consumerId, consumer, isScreen = false)
                    Log.i(VideoQualityLogger.TAG, "RECV subscribed camera consumerId=$consumerId")
                    callbacks.onRemoteCameraOn()
                }
                kind == "audio" -> {
                    track?.setEnabled(true)
                    val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    am.isSpeakerphoneOn = speakerOn
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "onConsumed failed", e)
            consuming = false
            consumeNext()
        }
    }

    fun onConsumerResumed() {
        consuming = false
        consumeNext()
    }

    fun onProducerClosed(producerId: String) {
        val source = producerAppData[producerId]?.optString("source")
        val entry = consumers.entries.firstOrNull { it.value.producerId == producerId }
        if (entry != null) {
            try {
                val track = entry.value.track
                if (track is VideoTrack) {
                    val isScreen = source == "screen" || entry.key == screenConsumerId
                    qualityLogger.removeVideoConsumer(entry.key, isScreen = isScreen)
                    if (isScreen) {
                        track.removeSink(screenShareRenderer)
                        screenConsumerId = null
                        callbacks.onScreenShareMode(false)
                    } else {
                        track.removeSink(remoteRenderer)
                    }
                }
                entry.value.close()
            } catch (_: Exception) {
            }
            consumers.remove(entry.key)
        }
        producerAppData.remove(producerId)
    }

    fun onRemoteCameraStatus(participantId: String, participantName: String, cameraOn: Boolean) {
        if (participantId == selfId) return
        if (!cameraOn) {
            callbacks.onRemoteCameraOff(participantName)
        } else {
            callbacks.onRemoteCameraOn()
        }
    }

    fun toggleMic(): Boolean {
        micOn = !micOn
        localAudioTrack?.setEnabled(micOn)
        try {
            if (micOn) audioProducer?.resume() else audioProducer?.pause()
        } catch (_: Exception) {
        }
        callbacks.emitMicStatus(micOn)
        return micOn
    }

    fun forceMuteMic() {
        micOn = false
        localAudioTrack?.setEnabled(false)
        try {
            audioProducer?.pause()
        } catch (_: Exception) {
        }
        callbacks.emitMicStatus(false)
    }

    fun toggleCamera(): Boolean {
        cameraOn = !cameraOn
        localVideoTrack?.setEnabled(cameraOn)
        try {
            if (cameraOn) videoProducer?.resume() else videoProducer?.pause()
        } catch (_: Exception) {
        }
        callbacks.emitCameraStatus(cameraOn)
        return cameraOn
    }

    fun switchCamera() {
        try {
            videoCapturer?.switchCamera(null)
        } catch (e: Exception) {
            Log.e(TAG, "switchCamera", e)
        }
    }

    fun toggleSpeaker(): Boolean {
        speakerOn = !speakerOn
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.isSpeakerphoneOn = speakerOn
        return speakerOn
    }

    fun isMicOn(): Boolean = micOn
    fun isCameraOn(): Boolean = cameraOn

    fun dispose() {
        qualityLogger.stop()
        qualityLogger.setVideoProducer(null)
        qualityLogger.detachLocalTrack(localVideoTrack)
        try {
            produceExecutor.shutdownNow()
        } catch (_: Exception) {
        }
        try {
            i420Scratch?.release()
        } catch (_: Exception) {
        }
        i420Scratch = null
        try {
            localVideoTrack?.removeSink(localRenderer)
        } catch (_: Exception) {
        }
        try {
            videoCapturer?.stopCapture()
        } catch (_: Exception) {
        }
        try {
            videoCapturer?.dispose()
        } catch (_: Exception) {
        }
        try {
            surfaceTextureHelper?.dispose()
        } catch (_: Exception) {
        }
        try {
            videoProducer?.close()
        } catch (_: Exception) {
        }
        try {
            audioProducer?.close()
        } catch (_: Exception) {
        }
        consumers.values.forEach {
            try {
                it.close()
            } catch (_: Exception) {
            }
        }
        consumers.clear()
        try {
            sendTransport?.close()
            sendTransport?.dispose()
        } catch (_: Exception) {
        }
        try {
            recvTransport?.close()
            recvTransport?.dispose()
        } catch (_: Exception) {
        }
        try {
            localVideoTrack?.dispose()
        } catch (_: Exception) {
        }
        try {
            localAudioTrack?.dispose()
        } catch (_: Exception) {
        }
        try {
            videoSource?.dispose()
        } catch (_: Exception) {
        }
        try {
            audioSource?.dispose()
        } catch (_: Exception) {
        }
        try {
            localRenderer.release()
        } catch (_: Exception) {
        }
        try {
            remoteRenderer.release()
        } catch (_: Exception) {
        }
        try {
            screenShareRenderer.release()
        } catch (_: Exception) {
        }
        try {
            device?.dispose()
        } catch (_: Exception) {
        }
        try {
            factory?.dispose()
        } catch (_: Exception) {
        }
        try {
            eglBase?.release()
        } catch (_: Exception) {
        }
        device = null
        factory = null
        eglBase = null
    }

    private fun Any?.toStringValue(): String = when (this) {
        is JSONObject -> toString()
        is org.json.JSONArray -> toString()
        is String -> this
        null -> "{}"
        else -> toString()
    }

    companion object {
        private const val TAG = "Mediasoup"
        /** Sharp FE→web target. Avoid soft 1080p software encode on emulator/weak HW. */
        private const val TARGET_CAPTURE_WIDTH = 1280
        private const val TARGET_CAPTURE_HEIGHT = 720
        private const val CAPTURE_FPS = 30

        private const val VIDEO_MIN_BITRATE_BPS = 2_500_000
        private const val VIDEO_MAX_BITRATE_BPS = 5_000_000
        private const val VIDEO_MIN_BITRATE_KBPS = 2500
        private const val VIDEO_START_BITRATE_KBPS = 3500
        private const val VIDEO_MAX_BITRATE_KBPS = 5000
    }
}
