package com.dhmar.pdcampro

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.media.MediaRecorder
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.view.*
import android.widget.*
import android.graphics.Color
import android.graphics.Typeface
import android.util.Range
import android.util.Size
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

class MainActivity : android.app.Activity(), TextureView.SurfaceTextureListener {
    private lateinit var preview: TextureView
    private lateinit var status: TextView
    private lateinit var modeText: TextView
    private lateinit var isoText: TextView
    private lateinit var shutterText: TextView
    private lateinit var focusText: TextView
    private lateinit var cameraManager: CameraManager
    private var cameraId = "0"
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewRequest: CaptureRequest.Builder? = null
    private var jpegReader: android.media.ImageReader? = null
    private var recorder: MediaRecorder? = null
    private var recording = false
    private var videoFile: File? = null
    private var sensorRange = Range(100, 1600)
    private var exposureRange = Range(100000L, 1000000000L)
    private var focusRange = 10f
    private var iso = 100
    private var exposureNs = 10000000L
    private var focusDistance = 0f
    private var manual = false
    private var videoMode = false
    private var front = false
    private var flash = false
    private var wb = CaptureRequest.CONTROL_AWB_MODE_AUTO
    private var previewSize = Size(1280, 720)
    private val handlerThread = HandlerThread("PDCamera").apply { start() }
    private val cameraHandler by lazy { Handler(handlerThread.looper) }
    private val permissionRequest = 77

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        cameraManager = getSystemService(CAMERA_SERVICE) as CameraManager
        buildUi()
        if (hasPermissions()) { if (preview.isAvailable) openCamera() else preview.surfaceTextureListener = this }
        else requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), permissionRequest)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(8,11,16)) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(18,12,18,8) }
        top.addView(label("PD CAM", 19, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
        status = label("READY", 11, 0xff55a7ff.toInt(), true); top.addView(status)
        root.addView(top)
        preview = TextureView(this).apply { surfaceTextureListener = this@MainActivity }
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        val modeRow = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(8,8,8,4) }
        modeText = label("PHOTO", 13, Color.WHITE, true)
        modeRow.addView(action("PHOTO") { videoMode = false; modeText.text = "PHOTO"; status.text = "PHOTO MODE" })
        modeRow.addView(action("VIDEO") { videoMode = true; modeText.text = "VIDEO"; status.text = "VIDEO MODE" })
        root.addView(modeRow)
        val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14,4,14,4) }
        val toggles = LinearLayout(this).apply { gravity = Gravity.CENTER }
        toggles.addView(action("PRO: OFF") { manual = !manual; (it as Button).text = if(manual) "PRO: ON" else "PRO: OFF"; applySettings() })
        toggles.addView(action("FLASH") { flash = !flash; applySettings(); status.text = if(flash) "FLASH ON" else "FLASH OFF" })
        toggles.addView(action("WB AUTO") { cycleWhiteBalance(it as Button) })
        toggles.addView(action("FLIP") { switchCamera() })
        controls.addView(toggles)
        isoText = label("ISO 100", 12, Color.WHITE, false); controls.addView(isoText)
        controls.addView(slider(100, 3200, iso) { iso = it; isoText.text = "ISO $iso"; applySettings() })
        shutterText = label("SHUTTER 1/100", 12, Color.WHITE, false); controls.addView(shutterText)
        controls.addView(slider(1, 1000, 100) { val denominator = it.coerceAtLeast(1); exposureNs = 1_000_000_000L / denominator; shutterText.text = "SHUTTER 1/$denominator"; applySettings() })
        focusText = label("FOCUS AUTO", 12, Color.WHITE, false); controls.addView(focusText)
        controls.addView(slider(0, 100, 0) { focusDistance = it / 100f * focusRange; focusText.text = "FOCUS ${it}%"; applySettings() })
        root.addView(controls)
        val bottom = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(8,8,8,18) }
        bottom.addView(action("GALLERY") { openGallery() })
        bottom.addView(action("●") { if (videoMode) toggleVideo() else takePhoto() }.apply { textSize = 24f; minWidth = 76; minHeight = 58 })
        bottom.addView(action("SETTINGS") { showInfo() })
        root.addView(bottom)
        setContentView(root)
    }

    private fun label(s:String, size:Int, color:Int, bold:Boolean) = TextView(this).apply { text=s; textSize=size.toFloat(); setTextColor(color); if(bold) typeface=Typeface.DEFAULT_BOLD; setPadding(6,5,6,5) }
    private fun action(s:String, click:(View)->Unit) = Button(this).apply { text=s; textSize=10f; isAllCaps=false; setTextColor(Color.WHITE); setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff202a37.toInt())); setOnClickListener(click); layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply { setMargins(3,2,3,2) } }
    private fun slider(minimum:Int, maximum:Int, initial:Int, change:(Int)->Unit) = SeekBar(this).apply { max=maximum-minimum; progress=initial-minimum; setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s:SeekBar?,p:Int,u:Boolean){ if(u) change(p+minimum) }; override fun onStartTrackingTouch(s:SeekBar?){}; override fun onStopTrackingTouch(s:SeekBar?){} }) }
    private fun hasPermissions() = checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode:Int, permissions:Array<out String>, results:IntArray) { super.onRequestPermissionsResult(requestCode,permissions,results); if(requestCode==permissionRequest && hasPermissions()){ if(preview.isAvailable) openCamera() } else if(requestCode==permissionRequest) { status.text="CAMERA PERMISSION REQUIRED" } }
    override fun onSurfaceTextureAvailable(surface:SurfaceTexture,w:Int,h:Int){ if(hasPermissions()) openCamera() }
    override fun onSurfaceTextureSizeChanged(surface:SurfaceTexture,w:Int,h:Int){ }
    override fun onSurfaceTextureDestroyed(surface:SurfaceTexture):Boolean { closeCamera(); return true }
    override fun onSurfaceTextureUpdated(surface:SurfaceTexture){}

    private fun openCamera() {
        try {
            val chosen = cameraManager.cameraIdList.firstOrNull { id -> cameraManager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)==if(front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK } ?: cameraManager.cameraIdList.first()
            cameraId=chosen
            val c=cameraManager.getCameraCharacteristics(cameraId)
            val caps=c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
            val manualCap=caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
            c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { sensorRange=it }
            c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { exposureRange=it }
            focusRange=c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            iso= sensorRange.lower; exposureNs=exposureRange.lower.coerceAtLeast(1000000L)
            status.text=if(manualCap) "CAMERA2 MANUAL READY" else "CAMERA2 AUTO ONLY"
            if(!manualCap) manual=false
            cameraManager.openCamera(cameraId, object:CameraDevice.StateCallback(){ override fun onOpened(camera:CameraDevice){ device=camera; startPreview() }; override fun onDisconnected(camera:CameraDevice){ camera.close(); device=null }; override fun onError(camera:CameraDevice,error:Int){ camera.close(); device=null; status.text="CAMERA ERROR $error" } }, cameraHandler)
        } catch(e:Exception){ status.text="OPEN FAILED: ${e.message}" }
    }

    private fun startPreview() {
        val texture=preview.surfaceTexture ?: return
        texture.setDefaultBufferSize(preview.width.coerceAtLeast(640), preview.height.coerceAtLeast(480))
        val surface=Surface(texture)
        try {
            previewRequest=device!!.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(surface); set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO) }
            device!!.createCaptureSession(listOf(surface), object:CameraCaptureSession.StateCallback(){ override fun onConfigured(s:CameraCaptureSession){ session=s; applySettings() }; override fun onConfigureFailed(s:CameraCaptureSession){ status.text="PREVIEW CONFIG FAILED" } }, cameraHandler)
        } catch(e:Exception){ status.text="PREVIEW ERROR: ${e.message}" }
    }

    private fun applySettings() {
        val b=previewRequest ?: return
        try {
            b.set(CaptureRequest.CONTROL_AWB_MODE,wb)
            b.set(CaptureRequest.FLASH_MODE, if(flash) CaptureRequest.FLASH_MODE_SINGLE else CaptureRequest.FLASH_MODE_OFF)
            if(manual) {
                b.set(CaptureRequest.CONTROL_AE_MODE,CaptureRequest.CONTROL_AE_MODE_OFF)
                b.set(CaptureRequest.SENSOR_SENSITIVITY,iso.coerceIn(sensorRange.lower,sensorRange.upper))
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,exposureNs.coerceIn(exposureRange.lower,exposureRange.upper))
                if(focusRange>0f){ b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_OFF); b.set(CaptureRequest.LENS_FOCUS_DISTANCE,focusDistance.coerceIn(0f,focusRange)) }
            } else {
                b.set(CaptureRequest.CONTROL_AE_MODE, if(flash) CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH else CaptureRequest.CONTROL_AE_MODE_ON)
                b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            session?.setRepeatingRequest(b.build(),null,cameraHandler)
        } catch(e:Exception){ status.text="SETTING NOT SUPPORTED" }
    }

    private fun takePhoto() {
        val d=device ?: return
        try {
            val sizes=cameraManager.getCameraCharacteristics(cameraId).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!.getOutputSizes(android.graphics.ImageFormat.JPEG)
            val size=sizes.maxByOrNull { it.width.toLong()*it.height } ?: Size(1920,1080)
            jpegReader?.close(); jpegReader=android.media.ImageReader.newInstance(size.width,size.height,android.graphics.ImageFormat.JPEG,2)
            jpegReader!!.setOnImageAvailableListener({ reader ->
                val image=reader.acquireNextImage() ?: return@setOnImageAvailableListener
                val buffer=image.planes[0].buffer; val bytes=ByteArray(buffer.remaining()); buffer.get(bytes); image.close()
                savePhoto(bytes)
            },cameraHandler)
            val surface=jpegReader!!.surface
            val capture=d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply { addTarget(surface); set(CaptureRequest.CONTROL_AWB_MODE,wb); set(CaptureRequest.JPEG_QUALITY,95.toByte())
                if(manual){ set(CaptureRequest.CONTROL_AE_MODE,CaptureRequest.CONTROL_AE_MODE_OFF); set(CaptureRequest.SENSOR_SENSITIVITY,iso.coerceIn(sensorRange.lower,sensorRange.upper)); set(CaptureRequest.SENSOR_EXPOSURE_TIME,exposureNs.coerceIn(exposureRange.lower,exposureRange.upper)) }
                if(flash) set(CaptureRequest.FLASH_MODE,CaptureRequest.FLASH_MODE_SINGLE)
            }
            session?.capture(capture.build(),object:CameraCaptureSession.CaptureCallback(){ override fun onCaptureCompleted(s:CameraCaptureSession,r:CaptureRequest,result:TotalCaptureResult){ status.text="PHOTO CAPTURED"; applySettings() } },cameraHandler)
        } catch(e:Exception){ status.text="PHOTO FAILED: ${e.message}" }
    }

    private fun savePhoto(bytes:ByteArray) {
        try {
            val values=ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME,"PDCAM_${stamp()}.jpg"); put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg"); if(Build.VERSION.SDK_INT>=29) put(MediaStore.Images.Media.RELATIVE_PATH,"DCIM/PD Cam PRO") }
            val uri=contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)!!
            contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }; runOnUiThread { status.text="SAVED TO GALLERY" }
        } catch(e:Exception){ runOnUiThread { status.text="SAVE FAILED" } }
    }

    private fun toggleVideo(){ if(recording) stopVideo() else startVideo() }
    private fun startVideo() {
        val d=device ?: return
        try {
            closeSessionOnly()
            val dir=getExternalFilesDir(Environment.DIRECTORY_MOVIES)!!; videoFile=File(dir,"PDCAM_${stamp()}.mp4")
            recorder=if(Build.VERSION.SDK_INT>=31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            recorder!!.apply { setAudioSource(MediaRecorder.AudioSource.MIC); setVideoSource(MediaRecorder.VideoSource.SURFACE); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); setOutputFile(videoFile!!.absolutePath); setVideoEncodingBitRate(12000000); setVideoFrameRate(30); setVideoSize(1920,1080); setVideoEncoder(MediaRecorder.VideoEncoder.H264); setAudioEncoder(MediaRecorder.AudioEncoder.AAC); prepare() }
            val texture=preview.surfaceTexture!!; texture.setDefaultBufferSize(1920,1080); val previewSurface=Surface(texture); val recordSurface=recorder!!.surface
            val request=d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply { addTarget(previewSurface); addTarget(recordSurface); set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO) }
            d.createCaptureSession(listOf(previewSurface,recordSurface),object:CameraCaptureSession.StateCallback(){ override fun onConfigured(s:CameraCaptureSession){ session=s; try { s.setRepeatingRequest(request.build(),null,cameraHandler); recorder!!.start(); recording=true; runOnUiThread { status.text="● RECORDING" } } catch(e:Exception){ runOnUiThread { status.text="RECORD FAILED" } } }; override fun onConfigureFailed(s:CameraCaptureSession){ status.text="VIDEO SESSION FAILED" } },cameraHandler)
        } catch(e:Exception){ status.text="VIDEO FAILED: ${e.message}"; releaseRecorder() }
    }
    private fun stopVideo(){ try { recorder?.stop(); status.text="VIDEO SAVED" } catch(_:Exception){ status.text="VIDEO TOO SHORT" }; recording=false; releaseRecorder(); startPreview() }
    private fun releaseRecorder(){ try{ recorder?.reset(); recorder?.release() }catch(_:Exception){}; recorder=null }
    private fun closeSessionOnly(){ try{ session?.close() }catch(_:Exception){}; session=null }
    private fun switchCamera(){ if(recording) stopVideo(); front=!front; closeCamera(); openCamera() }
    private fun closeCamera(){ closeSessionOnly(); try{ device?.close() }catch(_:Exception){}; device=null; try{ jpegReader?.close() }catch(_:Exception){}; jpegReader=null; if(recording){ recording=false; releaseRecorder() } }
    private fun cycleWhiteBalance(button:Button){ wb=when(wb){ CaptureRequest.CONTROL_AWB_MODE_AUTO->CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT; CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT->CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT; CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT->CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT; else->CaptureRequest.CONTROL_AWB_MODE_AUTO }; button.text=when(wb){ CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT->"WB DAY"; CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT->"WB CLOUD"; CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT->"WB FLUOR"; else->"WB AUTO" }; applySettings() }
    private fun openGallery(){ val intent=android.content.Intent(android.content.Intent.ACTION_VIEW,MediaStore.Images.Media.EXTERNAL_CONTENT_URI); intent.type="image/*"; try{ startActivity(intent) }catch(_:Exception){ status.text="GALLERY NOT FOUND" } }
    private fun showInfo(){ android.app.AlertDialog.Builder(this).setTitle("PD Cam PRO").setMessage("Camera2 manual controls depend on hardware support. ISO, shutter and focus require manual sensor capability. Video is saved in the app Movies folder. RAW, HDR processing, stabilization, histogram and focus peaking are not included in this first build.").setPositiveButton("OK",null).show() }
    private fun stamp()=SimpleDateFormat("yyyyMMdd_HHmmss",Locale.US).format(Date())
    override fun onDestroy(){ closeCamera(); handlerThread.quitSafely(); super.onDestroy() }
}
