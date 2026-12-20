package com.dhmar.pdcampro

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.*
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.*
import android.widget.*
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity(), TextureView.SurfaceTextureListener {

    private lateinit var preview: TextureView
    private lateinit var status: TextView
    private lateinit var shutterButton: Button
    private lateinit var cameraManager: CameraManager

    private var cameraId = ""
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewRequest: CaptureRequest.Builder? = null
    private var imageReader: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null
    private var recordingFile: File? = null

    private var videoMode = false
    private var recording = false
    private var proMode = false
    private var frontCamera = false
    private var flashEnabled = false

    private var iso = 100
    private var exposureTime = 10_000_000L
    private var focusDistance = 0f
    private var whiteBalance = CaptureRequest.CONTROL_AWB_MODE_AUTO

    private var sensitivityRange = Range(100, 1600)
    private var exposureRange = Range(100_000L, 1_000_000_000L)
    private var minimumFocusDistance = 0f
    private var supportedAwb = intArrayOf()

    private var previewSize = Size(1280, 720)
    private var videoSize = Size(1280, 720)
    private var activePreviewSize = Size(1280, 720)
    private var sensorOrientation = 90

    private val cameraThread = HandlerThread("PD-Cam-Camera").apply { start() }
    private val cameraHandler = Handler(cameraThread.looper)

    private val permissionCode = 100
    private val blue = Color.rgb(48, 145, 255)
    private val backgroundColor = Color.rgb(8, 11, 16)
    private val panel = Color.rgb(20, 25, 34)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        cameraManager = getSystemService(CAMERA_SERVICE) as CameraManager
        buildInterface()
        AppUpdater(this).checkForUpdate()

        if (checkSelfPermission(Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            if (preview.isAvailable) openCamera()
        } else {
            requestPermissions(
                arrayOf(Manifest.permission.CAMERA),
                permissionCode
            )
        }
    }

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
        }

        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 10, 18, 10)
        }

        val title = text("PD CAM PRO", 18, Color.WHITE, true)
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))

        header.addView(button("UPDATE") {
            AppUpdater(this@MainActivity).checkForUpdate()
        })

        status = text("INITIALIZING", 10, blue, true)
        header.addView(status)
        root.addView(header)

        preview = TextureView(this).apply {
            surfaceTextureListener = this@MainActivity
        }

        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))

        val modeBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(12, 8, 12, 8)
            setBackgroundColor(panel)
        }

        modeBar.addView(button("PHOTO") {
            if (!recording) {
                videoMode = false
                shutterButton.text = "●"
                status.text = "PHOTO MODE"
            }
        }, weightParams())

        modeBar.addView(button("VIDEO") {
            if (!recording) {
                videoMode = true
                shutterButton.text = "●"
                status.text = "VIDEO MODE"
            }
        }, weightParams())

        root.addView(modeBar)

        val scroll = ScrollView(this)
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 6, 12, 6)
        }

        val quick = LinearLayout(this).apply {
            gravity = Gravity.CENTER
        }

        quick.addView(button("PRO OFF") {
            proMode = !proMode
            (it as Button).text = if (proMode) "PRO ON" else "PRO OFF"
            applyCameraSettings()
        }, weightParams())

        quick.addView(button("FLASH OFF") {
            flashEnabled = !flashEnabled
            (it as Button).text =
                if (flashEnabled) "FLASH ON" else "FLASH OFF"
            applyCameraSettings()
        }, weightParams())

        quick.addView(button("WB AUTO") {
            cycleWhiteBalance(it as Button)
        }, weightParams())

        quick.addView(button("FLIP") {
            switchCamera()
        }, weightParams())

        controls.addView(quick)

        controls.addView(text("ISO 100", 12, Color.WHITE, true))
        controls.addView(slider(100, 3200, 100) {
            iso = it
            applyCameraSettings()
        })

        controls.addView(text("SHUTTER SPEED", 12, Color.WHITE, true))
        controls.addView(slider(1, 1000, 100) {
            exposureTime = 1_000_000_000L / it.coerceAtLeast(1)
            applyCameraSettings()
        })

        controls.addView(text("MANUAL FOCUS", 12, Color.WHITE, true))
        controls.addView(slider(0, 100, 0) {
            focusDistance = minimumFocusDistance * it / 100f
            applyCameraSettings()
        })

        scroll.addView(controls)
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        val bottom = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(12, 8, 12, 14)
            setBackgroundColor(panel)
        }

        bottom.addView(button("GALLERY") {
            openGallery()
        }, weightParams())

        shutterButton = button("●") {
            if (videoMode) {
                if (recording) stopVideo() else startVideo()
            } else {
                takePhoto()
            }
        }

        shutterButton.textSize = 28f
        shutterButton.setTextColor(blue)

        bottom.addView(
            shutterButton,
            LinearLayout.LayoutParams(90, 62)
        )

        bottom.addView(button("INFO") {
            showInfo()
        }, weightParams())

        root.addView(bottom)
        setContentView(root)
    }

    private fun text(
        value: String,
        size: Int,
        color: Int,
        bold: Boolean
    ): TextView {
        return TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(5, 5, 5, 5)
        }
    }

    private fun button(
        value: String,
        action: (View) -> Unit
    ): Button {
        return Button(this).apply {
            text = value
            textSize = 10f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(panel)
            )
            setOnClickListener(action)
        }
    }

    private fun weightParams() =
        LinearLayout.LayoutParams(0, -2, 1f).apply {
            setMargins(3, 3, 3, 3)
        }

    private fun slider(
        minimum: Int,
        maximum: Int,
        initial: Int,
        changed: (Int) -> Unit
    ): SeekBar {
        return SeekBar(this).apply {
            max = maximum - minimum
            progress = initial - minimum
            progressTintList =
                android.content.res.ColorStateList.valueOf(blue)
            thumbTintList =
                android.content.res.ColorStateList.valueOf(blue)

            setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(
                        seekBar: SeekBar?,
                        progress: Int,
                        fromUser: Boolean
                    ) {
                        if (fromUser) changed(progress + minimum)
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                }
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == permissionCode &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            if (preview.isAvailable) openCamera()
        } else if (requestCode == permissionCode + 1) {
            status.text = "MICROPHONE PERMISSION REQUIRED"
        } else {
            status.text = "CAMERA PERMISSION DENIED"
        }
    }

    override fun onSurfaceTextureAvailable(
        surface: SurfaceTexture,
        width: Int,
        height: Int
    ) {
        if (checkSelfPermission(Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            openCamera()
        }
    }

    override fun onSurfaceTextureSizeChanged(
        surface: SurfaceTexture,
        width: Int,
        height: Int
    ) {
        configureTransform(width, height)
    }

    private fun configureTransform(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || !::preview.isInitialized) return

        val sourceWidth = activePreviewSize.width.toFloat()
        val sourceHeight = activePreviewSize.height.toFloat()
        if (sourceWidth <= 0f || sourceHeight <= 0f) return

        val displayDegrees = when (windowManager.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }

        val rotationDegrees = if (frontCamera) {
            (sensorOrientation + displayDegrees) % 360
        } else {
            (sensorOrientation - displayDegrees + 360) % 360
        }

        val radians = Math.toRadians(rotationDegrees.toDouble())
        val cos = kotlin.math.cos(radians).toFloat()
        val sin = kotlin.math.sin(radians).toFloat()

        val centerSourceX = sourceWidth / 2f
        val centerSourceY = sourceHeight / 2f

        val sourcePoints = floatArrayOf(
            0f, 0f,
            sourceWidth, 0f,
            0f, sourceHeight,
            sourceWidth, sourceHeight
        )

        val rotatedPoints = FloatArray(8)
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        for (i in 0 until 4) {
            val x = sourcePoints[i * 2] - centerSourceX
            val y = sourcePoints[i * 2 + 1] - centerSourceY

            var rotatedX = x * cos - y * sin
            val rotatedY = x * sin + y * cos

            if (frontCamera) {
                rotatedX = -rotatedX
            }

            rotatedPoints[i * 2] = rotatedX
            rotatedPoints[i * 2 + 1] = rotatedY

            minX = minOf(minX, rotatedX)
            maxX = maxOf(maxX, rotatedX)
            minY = minOf(minY, rotatedY)
            maxY = maxOf(maxY, rotatedY)
        }

        val rotatedWidth = maxX - minX
        val rotatedHeight = maxY - minY
        if (rotatedWidth <= 0f || rotatedHeight <= 0f) return

        val scale = maxOf(
            width.toFloat() / rotatedWidth,
            height.toFloat() / rotatedHeight
        )

        val offsetX = (width - rotatedWidth * scale) / 2f
        val offsetY = (height - rotatedHeight * scale) / 2f

        val destinationPoints = FloatArray(8)
        for (i in 0 until 4) {
            destinationPoints[i * 2] =
                (rotatedPoints[i * 2] - minX) * scale + offsetX
            destinationPoints[i * 2 + 1] =
                (rotatedPoints[i * 2 + 1] - minY) * scale + offsetY
        }

        val matrix = Matrix()
        if (matrix.setPolyToPoly(sourcePoints, 0, destinationPoints, 0, 4)) {
            preview.setTransform(matrix)
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        closeCamera()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    private fun openCamera() {
        try {
            val ids = cameraManager.cameraIdList

            val selected = ids.firstOrNull { id ->
                val facing = cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING)

                facing == if (frontCamera) {
                    CameraCharacteristics.LENS_FACING_FRONT
                } else {
                    CameraCharacteristics.LENS_FACING_BACK
                }
            } ?: ids.firstOrNull()

            if (selected == null) {
                status.text = "NO CAMERA FOUND"
                return
            }

            cameraId = selected

            val characteristics =
                cameraManager.getCameraCharacteristics(cameraId)

            sensorOrientation = characteristics.get(
                CameraCharacteristics.SENSOR_ORIENTATION
            ) ?: 90

            sensitivityRange =
                characteristics.get(
                    CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE
                ) ?: Range(100, 1600)

            exposureRange =
                characteristics.get(
                    CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE
                ) ?: Range(100_000L, 1_000_000_000L)

            minimumFocusDistance =
                characteristics.get(
                    CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE
                ) ?: 0f

            supportedAwb =
                characteristics.get(
                    CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES
                ) ?: intArrayOf(CaptureRequest.CONTROL_AWB_MODE_AUTO)

            val map = characteristics.get(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
            )

            val jpegSizes =
                map?.getOutputSizes(android.graphics.ImageFormat.JPEG)

            val jpegSize = jpegSizes
                ?.maxByOrNull { it.width.toLong() * it.height }
                ?: Size(1920, 1080)

            val textureSizes =
                map?.getOutputSizes(SurfaceTexture::class.java)

            previewSize = textureSizes
                ?.filter { it.width <= 1920 && it.height <= 1080 }
                ?.maxByOrNull { it.width.toLong() * it.height }
                ?: Size(1280, 720)
            activePreviewSize = previewSize

            val videoSizes =
                map?.getOutputSizes(MediaRecorder::class.java)

            videoSize = videoSizes
                ?.filter { it.width <= 1920 && it.height <= 1080 }
                ?.maxByOrNull { it.width.toLong() * it.height }
                ?: Size(1280, 720)

            imageReader?.close()

            imageReader = ImageReader.newInstance(
                jpegSize.width,
                jpegSize.height,
                android.graphics.ImageFormat.JPEG,
                2
            )

            imageReader?.setOnImageAvailableListener({ reader ->
                val image = reader.acquireNextImage()
                    ?: return@setOnImageAvailableListener

                try {
                    val buffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    savePhoto(bytes)
                } finally {
                    image.close()
                }
            }, cameraHandler)

            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        createPreviewSession()
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        cameraDevice = null
                        runOnUiThread {
                            status.text = "CAMERA ERROR $error"
                        }
                    }
                },
                cameraHandler
            )

        } catch (e: Exception) {
            status.text = "OPEN ERROR: ${e.message}"
        }
    }

    private fun createPreviewSession() {
        val device = cameraDevice ?: return
        val texture = preview.surfaceTexture ?: return
        val readerSurface = imageReader?.surface ?: return

        try {
            activePreviewSize = previewSize
            texture.setDefaultBufferSize(
                activePreviewSize.width,
                activePreviewSize.height
            )
            preview.post {
                configureTransform(preview.width, preview.height)
            }

            val previewSurface = Surface(texture)

            previewRequest = device.createCaptureRequest(
                CameraDevice.TEMPLATE_PREVIEW
            ).apply {
                addTarget(previewSurface)
                set(
                    CaptureRequest.CONTROL_MODE,
                    CaptureRequest.CONTROL_MODE_AUTO
                )
            }

            device.createCaptureSession(
                listOf(previewSurface, readerSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        captureSession = session
                        applyCameraSettings()

                        runOnUiThread {
                            status.text = "CAMERA READY"
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        runOnUiThread {
                            status.text = "SESSION CONFIG FAILED"
                        }
                    }
                },
                cameraHandler
            )

        } catch (e: Exception) {
            status.text = "PREVIEW ERROR: ${e.message}"
        }
    }

    private fun applyCameraSettings() {
        val builder = previewRequest ?: return
        val session = captureSession ?: return

        try {
            builder.set(
                CaptureRequest.CONTROL_AWB_MODE,
                whiteBalance
            )

            builder.set(
                CaptureRequest.CONTROL_AF_MODE,
                if (proMode && minimumFocusDistance > 0f) {
                    CaptureRequest.CONTROL_AF_MODE_OFF
                } else {
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                }
            )

            if (proMode) {
                builder.set(
                    CaptureRequest.CONTROL_AE_MODE,
                    CaptureRequest.CONTROL_AE_MODE_OFF
                )

                builder.set(
                    CaptureRequest.SENSOR_SENSITIVITY,
                    iso.coerceIn(
                        sensitivityRange.lower,
                        sensitivityRange.upper
                    )
                )

                builder.set(
                    CaptureRequest.SENSOR_EXPOSURE_TIME,
                    exposureTime.coerceIn(
                        exposureRange.lower,
                        exposureRange.upper
                    )
                )

                if (minimumFocusDistance > 0f) {
                    builder.set(
                        CaptureRequest.LENS_FOCUS_DISTANCE,
                        focusDistance.coerceIn(0f, minimumFocusDistance)
                    )
                }
            } else {
                builder.set(
                    CaptureRequest.CONTROL_AE_MODE,
                    if (flashEnabled) {
                        CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
                    } else {
                        CaptureRequest.CONTROL_AE_MODE_ON
                    }
                )
            }

            builder.set(
                CaptureRequest.FLASH_MODE,
                if (flashEnabled && proMode) {
                    CaptureRequest.FLASH_MODE_TORCH
                } else {
                    CaptureRequest.FLASH_MODE_OFF
                }
            )

            session.setRepeatingRequest(
                builder.build(),
                null,
                cameraHandler
            )

        } catch (e: Exception) {
            status.text = "SETTING ERROR"
        }
    }

    private fun takePhoto() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val reader = imageReader ?: return

        try {
            val capture = device.createCaptureRequest(
                CameraDevice.TEMPLATE_STILL_CAPTURE
            ).apply {
                addTarget(reader.surface)

                set(
                    CaptureRequest.CONTROL_MODE,
                    CaptureRequest.CONTROL_MODE_AUTO
                )

                set(
                    CaptureRequest.CONTROL_AWB_MODE,
                    whiteBalance
                )

                set(
                    CaptureRequest.JPEG_QUALITY,
                    95.toByte()
                )

                if (proMode) {
                    set(
                        CaptureRequest.CONTROL_AE_MODE,
                        CaptureRequest.CONTROL_AE_MODE_OFF
                    )

                    set(
                        CaptureRequest.SENSOR_SENSITIVITY,
                        iso.coerceIn(
                            sensitivityRange.lower,
                            sensitivityRange.upper
                        )
                    )

                    set(
                        CaptureRequest.SENSOR_EXPOSURE_TIME,
                        exposureTime.coerceIn(
                            exposureRange.lower,
                            exposureRange.upper
                        )
                    )
                } else {
                    set(
                        CaptureRequest.CONTROL_AE_MODE,
                        if (flashEnabled) {
                            CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
                        } else {
                            CaptureRequest.CONTROL_AE_MODE_ON
                        }
                    )
                }
            }

            session.capture(
                capture.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        runOnUiThread {
                            status.text = "PHOTO CAPTURED"
                        }
                        applyCameraSettings()
                    }

                    override fun onCaptureFailed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: CaptureFailure
                    ) {
                        runOnUiThread {
                            status.text = "PHOTO FAILED"
                        }
                    }
                },
                cameraHandler
            )

        } catch (e: Exception) {
            status.text = "CAPTURE ERROR: ${e.message}"
        }
    }

    private fun savePhoto(bytes: ByteArray) {
        try {
            val values = ContentValues().apply {
                put(
                    MediaStore.Images.Media.DISPLAY_NAME,
                    "PDCAM_${timestamp()}.jpg"
                )
                put(
                    MediaStore.Images.Media.MIME_TYPE,
                    "image/jpeg"
                )

                if (Build.VERSION.SDK_INT >= 29) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "DCIM/PD Cam PRO"
                    )
                }
            }

            val uri = contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw Exception("MediaStore insert failed")

            contentResolver.openOutputStream(uri)?.use {
                it.write(bytes)
            } ?: throw Exception("Output stream unavailable")

            runOnUiThread {
                status.text = "PHOTO SAVED"
            }

        } catch (e: Exception) {
            runOnUiThread {
                status.text = "SAVE ERROR: ${e.message}"
            }
        }
    }

    private fun startVideo() {
        if (recording) return

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.RECORD_AUDIO),
                permissionCode + 1
            )
            return
        }

        val device = cameraDevice ?: return

        try {
            closeSession()

            val file = File(
                cacheDir,
                "PDCAM_${timestamp()}.mp4"
            )

            recordingFile = file

            val recorder = if (Build.VERSION.SDK_INT >= 31) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            mediaRecorder = recorder

            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(file.absolutePath)
                setVideoEncodingBitRate(8_000_000)
                setVideoFrameRate(30)
                setVideoSize(videoSize.width, videoSize.height)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                prepare()
            }

            val texture = preview.surfaceTexture ?: return

            activePreviewSize = videoSize
            texture.setDefaultBufferSize(
                activePreviewSize.width,
                activePreviewSize.height
            )
            preview.post {
                configureTransform(preview.width, preview.height)
            }

            val previewSurface = Surface(texture)
            val recorderSurface = recorder.surface

            val request = device.createCaptureRequest(
                CameraDevice.TEMPLATE_RECORD
            ).apply {
                addTarget(previewSurface)
                addTarget(recorderSurface)

                set(
                    CaptureRequest.CONTROL_MODE,
                    CaptureRequest.CONTROL_MODE_AUTO
                )

                set(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                )
            }

            device.createCaptureSession(
                listOf(previewSurface, recorderSurface),
                object : CameraCaptureSession.StateCallback() {

                    override fun onConfigured(
                        session: CameraCaptureSession
                    ) {
                        captureSession = session

                        try {
                            session.setRepeatingRequest(
                                request.build(),
                                null,
                                cameraHandler
                            )

                            recorder.start()
                            recording = true

                            runOnUiThread {
                                shutterButton.text = "■"
                                status.text = "RECORDING"
                            }

                        } catch (e: Exception) {
                            recording = false
                            releaseRecorder()

                            runOnUiThread {
                                status.text = "RECORD ERROR: ${e.message}"
                            }

                            createPreviewSession()
                        }
                    }

                    override fun onConfigureFailed(
                        session: CameraCaptureSession
                    ) {
                        releaseRecorder()

                        runOnUiThread {
                            status.text = "VIDEO SESSION FAILED"
                        }

                        createPreviewSession()
                    }
                },
                cameraHandler
            )

        } catch (e: Exception) {
            recording = false
            releaseRecorder()
            status.text = "VIDEO ERROR: ${e.message}"
            createPreviewSession()
        }
    }

    private fun stopVideo() {
        if (!recording) return

        recording = false

        try {
            mediaRecorder?.stop()
            recordingFile?.let { saveVideo(it) }
            status.text = "VIDEO SAVED"
        } catch (e: Exception) {
            status.text = "VIDEO FAILED OR TOO SHORT"
        }

        releaseRecorder()
        shutterButton.text = "●"

        closeSession()
        createPreviewSession()
    }

    private fun saveVideo(file: File) {
        if (!file.exists() || file.length() == 0L) return

        try {
            val values = ContentValues().apply {
                put(
                    MediaStore.Video.Media.DISPLAY_NAME,
                    file.name
                )
                put(
                    MediaStore.Video.Media.MIME_TYPE,
                    "video/mp4"
                )

                if (Build.VERSION.SDK_INT >= 29) {
                    put(
                        MediaStore.Video.Media.RELATIVE_PATH,
                        "Movies/PD Cam PRO"
                    )
                    put(
                        MediaStore.Video.Media.IS_PENDING,
                        1
                    )
                }
            }

            val uri = contentResolver.insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw Exception("MediaStore insert failed")

            contentResolver.openOutputStream(uri)?.use { output ->
                FileInputStream(file).use { input ->
                    input.copyTo(output)
                }
            } ?: throw Exception("Output stream unavailable")

            if (Build.VERSION.SDK_INT >= 29) {
                val update = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }

                contentResolver.update(uri, update, null, null)
            }

            file.delete()

        } catch (e: Exception) {
            runOnUiThread {
                status.text = "VIDEO SAVE ERROR: ${e.message}"
            }
        }
    }

    private fun releaseRecorder() {
        try {
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (_: Exception) {
        }

        mediaRecorder = null
    }

    private fun closeSession() {
        try {
            captureSession?.stopRepeating()
            captureSession?.abortCaptures()
            captureSession?.close()
        } catch (_: Exception) {
        }

        captureSession = null
        previewRequest = null
    }

    private fun switchCamera() {
        if (recording) return

        frontCamera = !frontCamera
        closeCamera()

        if (preview.isAvailable) {
            openCamera()
        }
    }

    private fun closeCamera() {
        closeSession()

        try {
            cameraDevice?.close()
        } catch (_: Exception) {
        }

        cameraDevice = null

        try {
            imageReader?.close()
        } catch (_: Exception) {
        }

        imageReader = null
    }

    private fun cycleWhiteBalance(button: Button) {
        val modes = supportedAwb.filter {
            it != CaptureRequest.CONTROL_AWB_MODE_OFF
        }

        if (modes.isEmpty()) return

        val currentIndex = modes.indexOf(whiteBalance)

        whiteBalance = modes[
            (currentIndex + 1).mod(modes.size)
        ]

        button.text = when (whiteBalance) {
            CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT -> "WB DAY"
            CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT -> "WB CLOUD"
            CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT -> "WB FLUOR"
            CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT -> "WB TUNG"
            else -> "WB AUTO"
        }

        applyCameraSettings()
    }

    private fun openGallery() {
        try {
            val intent = android.content.Intent(
                android.content.Intent.ACTION_VIEW
            ).apply {
                setDataAndType(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    "image/*"
                )
                addFlags(
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                )
            }

            startActivity(intent)

        } catch (e: Exception) {
            status.text = "GALLERY NOT AVAILABLE"
        }
    }

    private fun showInfo() {
        android.app.AlertDialog.Builder(this)
            .setTitle("PD CAM PRO")
            .setMessage(
                """
                Camera Engine: Camera2 API

                ISO: ${sensitivityRange.lower} - ${sensitivityRange.upper}

                Shutter:
                ${exposureRange.lower} - ${exposureRange.upper} ns

                Focus:
                ${if (minimumFocusDistance > 0f) "Manual supported" else "Autofocus only"}

                Video:
                ${videoSize.width} x ${videoSize.height}
                30 FPS target

                Available controls depend on camera hardware.
                """.trimIndent()
            )
            .setPositiveButton("CLOSE", null)
            .show()
    }

    private fun timestamp(): String {
        return SimpleDateFormat(
            "yyyyMMdd_HHmmss",
            Locale.US
        ).format(Date())
    }

    override fun onDestroy() {
        closeCamera()
        releaseRecorder()
        cameraThread.quitSafely()
        super.onDestroy()
    }
}
