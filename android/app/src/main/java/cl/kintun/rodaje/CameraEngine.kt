package cl.kintun.rodaje

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.hardware.camera2.CaptureRequest
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraEffect
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import androidx.camera.camera2.interop.Camera2Interop
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.pow
import kotlin.math.sqrt

/** What the person chose, kept between sessions. */
class Settings(ctx: Context) {
    private val p = ctx.getSharedPreferences("rodaje", Context.MODE_PRIVATE)
    var look by mutableStateOf(p.getString("look", "kodak") ?: "kodak")
    var mix by mutableFloatStateOf(p.getFloat("mix", 1f))
    var grain by mutableFloatStateOf(p.getFloat("grain", 0.22f))
    var hal by mutableFloatStateOf(p.getFloat("hal", 0.28f))
    var vig by mutableFloatStateOf(p.getFloat("vig", 0.3f))
    var aspect by mutableStateOf(p.getString("aspect", "2.39") ?: "2.39")
    var aspectV by mutableStateOf(p.getString("aspectV", "9:16") ?: "9:16")
    var orientLock by mutableStateOf(p.getBoolean("orientLock", false))
    var fps by mutableIntStateOf(p.getInt("fps", 24))
    var res by mutableStateOf(p.getString("res", "4k") ?: "4k")
    var guides by mutableStateOf(p.getBoolean("guides", true))
    var front by mutableStateOf(p.getBoolean("front", false))
    var shutter180 by mutableStateOf(false)
    var iso by mutableIntStateOf(p.getInt("iso", 200))
    var manualFocus by mutableStateOf(false)
    var focus by mutableFloatStateOf(0f)
    var stab by mutableStateOf(p.getBoolean("stab", true))
    var lens by mutableStateOf(p.getString("lens", "") ?: "")
    var wb by mutableStateOf(p.getString("wb", "auto") ?: "auto")
    var wbLock by mutableStateOf(false)
    var temp by mutableFloatStateOf(p.getFloat("temp", 0f))
    var tint by mutableFloatStateOf(p.getFloat("tint", 0f))

    /** Fine tuning of white balance on top of the camera's own, as RGB gains for the shader. */
    fun wbGains(): FloatArray {
        val k = 1f / 2.2f
        return floatArrayOf((1f + temp * 0.2f).coerceAtLeast(0.05f).pow(k), (1f - tint * 0.12f).coerceAtLeast(0.05f).pow(k), (1f - temp * 0.2f).coerceAtLeast(0.05f).pow(k))
    }

    fun save() {
        p.edit().putString("look", look).putFloat("mix", mix).putFloat("grain", grain).putFloat("hal", hal).putFloat("vig", vig)
            .putString("aspect", aspect).putInt("fps", fps).putString("res", res).putBoolean("guides", guides)
            .putBoolean("front", front).putInt("iso", iso).putBoolean("stab", stab).putString("lens", lens).putString("aspectV", aspectV).putBoolean("orientLock", orientLock).putString("wb", wb).putFloat("temp", temp).putFloat("tint", tint).apply()
    }
}

/** A back camera the phone lets apps use, with its 35 mm equivalent focal length. */
class LensInfo(val id: String, val mm: Int, val label: String)

@Suppress("UnsafeOptInUsageError")
class CameraEngine(private val act: ComponentActivity) {
    val processor = LookProcessor()
    private val effect = object : CameraEffect(
        CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE,
        processor.executor,
        processor,
        Consumer<Throwable> { e -> Log.e(TAG, "effect", e) },
    ) {}

    var ready by mutableStateOf(false)
    var isRecording by mutableStateOf(false)
    var recNanos by mutableLongStateOf(0L)
    var lastUri by mutableStateOf<Uri?>(null)
    var message by mutableStateOf<String?>(null)
    var msgId by mutableIntStateOf(0)
    var zoom by mutableFloatStateOf(1f)
    var zoomMin by mutableFloatStateOf(1f)
    var zoomMax by mutableFloatStateOf(1f)
    var evSupported by mutableStateOf(false)
    var evIdx by mutableIntStateOf(0)
    var evMin by mutableIntStateOf(0)
    var evMax by mutableIntStateOf(0)
    var evStep by mutableFloatStateOf(0.33f)
    var hasFlash by mutableStateOf(false)
    var torch by mutableStateOf(false)
    var manualSensor by mutableStateOf(false)
    var isoMin by mutableIntStateOf(100)
    var isoMax by mutableIntStateOf(1600)
    var minFocus by mutableFloatStateOf(0f)
    var fpsActual by mutableIntStateOf(30)
    var qualityLabel by mutableStateOf("")
    var effectOn by mutableStateOf(true)
    /** What stabilization the camera offers: empty, "Digital del teléfono" or "Óptica del lente". */
    var stabKind by mutableStateOf("")
    var lenses by mutableStateOf<List<LensInfo>>(emptyList())
    var lensId by mutableStateOf("")
    /** 35 mm equivalent focal length of the bound lens at 1x. */
    var lensMm by mutableFloatStateOf(0f)
    /** White balance presets this camera offers, besides automatic. */
    var wbModes by mutableStateOf<List<String>>(emptyList())
    var wbLockOk by mutableStateOf(false)
    /** True when the camera says a zoomed frame comes from the full 108 MP sensor (in-sensor zoom), false if it is a digital crop, null if it doesn't say. */
    var sensorCrop by mutableStateOf<Boolean?>(null)
    @Volatile private var lastCrop: Boolean? = null
    @Volatile private var hiResSensor = false
    private val captureCb = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            if (Build.VERSION.SDK_INT < 33 || !hiResSensor) return
            val binned = result.get(CaptureResult.SENSOR_RAW_BINNING_FACTOR_USED) ?: return
            val crop = !binned
            if (crop != lastCrop) { lastCrop = crop; act.runOnUiThread { sensorCrop = crop } }
        }
    }
    private var awbAvailable = intArrayOf(CameraMetadata.CONTROL_AWB_MODE_AUTO)

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var fpsRanges: List<Range<Int>> = emptyList()
    private var expRange: Range<Long>? = null
    private var evAcc = 0f
    private var eisMode: Int? = null
    private var sensorDeg = 90
    private var isFront = false
    private var orientLocked = false
    private var oisOn = false

    /** Display rotation the camera should be bound for. Changing it rebinds, so a vertical or horizontal take gets the full frame. */
    var dispRot by mutableIntStateOf(rotation())
        private set

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            val r = rotation()
            if (!isRecording) videoCapture?.targetRotation = r
            preview?.targetRotation = r
            updateRelRot()
            if (!isRecording) dispRot = r
        }
    }

    init {
        (act.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
    }

    fun post(msg: String) { message = msg; msgId++ }

    private fun displayDeg(): Int = when (rotation()) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }

    private fun updateRelRot() {
        val d = displayDeg()
        processor.relRot = if (isFront) (sensorDeg + d) % 360 else (sensorDeg - d + 360) % 360
    }

    /** Free rotation, or always landscape. While recording the orientation stays as it was when REC was pressed. */
    fun setOrientationLock(lock: Boolean) {
        orientLocked = lock
        if (!isRecording) act.requestedOrientation = if (lock) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR
    }

    @Suppress("DEPRECATION")
    private fun rotation(): Int = act.windowManager.defaultDisplay?.rotation ?: Surface.ROTATION_90

    fun bind(pv: PreviewView, s: Settings) {
        if (isRecording) return
        val f = ProcessCameraProvider.getInstance(act)
        f.addListener({
            try { provider = f.get(); rebind(pv, s) } catch (e: Exception) { Log.e(TAG, "provider", e); post("No se pudo abrir la cámara") }
        }, ContextCompat.getMainExecutor(act))
    }

    private fun rebind(pv: PreviewView, s: Settings) {
        val prov = provider ?: return
        ready = false
        val sameCam = camera != null && isFront == s.front && (s.front || lensId == s.lens || s.lens.isEmpty())
        val keep = Triple(zoom, evIdx, torch)
        prov.unbindAll()
        val rot = rotation()
        Log.i(TAG, "bind rotation=$rot")
        val pb = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY).build())
            .setTargetRotation(rot)
        Camera2Interop.Extender(pb).setSessionCaptureCallback(captureCb)
        lastCrop = null; sensorCrop = null
        val pre = pb.build()
        pre.setSurfaceProvider(pv.surfaceProvider)
        val qs = if (s.res == "4k") QualitySelector.from(Quality.UHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD))
        else QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD))
        val rec = Recorder.Builder().setQualitySelector(qs).build()
        val vc = VideoCapture.Builder(rec).setTargetRotation(rot).build()
        val backs = try { prov.availableCameraInfos.filter { it.lensFacing == CameraSelector.LENS_FACING_BACK } } catch (e: Exception) { emptyList() }
        lenses = backs.map { val mm = eqFocal(it); LensInfo(Camera2CameraInfo.from(it).cameraId, mm.roundToInt(), lensLabel(mm)) }
            .distinctBy { it.id }.sortedBy { it.mm }
        val want = lenses.firstOrNull { it.id == s.lens } ?: lenses.filter { it.mm > 0 }.minByOrNull { abs(it.mm - 26) } ?: lenses.firstOrNull()
        val sel = if (s.front) CameraSelector.DEFAULT_FRONT_CAMERA
        else if (want != null) CameraSelector.Builder().addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == want.id } }.build()
        else CameraSelector.DEFAULT_BACK_CAMERA
        val cam: Camera = try {
            effectOn = true
            prov.bindToLifecycle(act, sel, UseCaseGroup.Builder().addUseCase(pre).addUseCase(vc).addEffect(effect).build())
        } catch (e: Exception) {
            Log.e(TAG, "bind with effect", e)
            try {
                prov.unbindAll()
                effectOn = false
                post("Esta cámara no permite looks en vivo; graba sin color")
                prov.bindToLifecycle(act, sel, UseCaseGroup.Builder().addUseCase(pre).addUseCase(vc).build())
            } catch (e2: Exception) {
                Log.e(TAG, "bind", e2); post("No se pudo abrir la cámara"); return
            }
        }
        camera = cam; preview = pre; videoCapture = vc
        lensId = try { Camera2CameraInfo.from(cam.cameraInfo).cameraId } catch (e: Exception) { "" }
        lensMm = eqFocal(cam.cameraInfo)
        sensorDeg = try { Camera2CameraInfo.from(cam.cameraInfo).getCameraCharacteristic(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90 } catch (e: Exception) { 90 }
        isFront = s.front
        hiResSensor = Build.VERSION.SDK_INT >= 31 && try {
            Camera2CameraInfo.from(cam.cameraInfo).getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR) == true
        } catch (e: Exception) { false }
        updateRelRot()
        readCaps(cam, s)
        Log.i(TAG, "lens ${lensId} ${lensMm.roundToInt()} mm zoom ${zoomMin}-${zoomMax} hiRes=$hiResSensor")
        if (sameCam) {
            if (abs(zoom - keep.first) > 0.01f) changeZoom(keep.first)
            if (evSupported && keep.second != 0) changeEv(keep.second)
            if (keep.third && hasFlash) setTorchOn(true)
        } else if (zoomMin < 1f && zoomMax >= 1f && abs(zoom - 1f) > 0.01f) changeZoom(1f)
        applyOptions(s)
        ready = true
    }

    private fun readCaps(cam: Camera, s: Settings) {
        val info = cam.cameraInfo
        val zs = info.zoomState.value
        zoomMin = zs?.minZoomRatio ?: 1f
        zoomMax = zs?.maxZoomRatio ?: 1f
        zoom = zs?.zoomRatio ?: 1f
        val es = info.exposureState
        evSupported = es.isExposureCompensationSupported
        evMin = es.exposureCompensationRange.lower
        evMax = es.exposureCompensationRange.upper
        evStep = es.exposureCompensationStep.toFloat()
        evIdx = es.exposureCompensationIndex
        evAcc = evIdx.toFloat()
        hasFlash = info.hasFlashUnit()
        torch = false
        val c2 = Camera2CameraInfo.from(info)
        val caps = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        manualSensor = caps?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true
        val iso = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        isoMin = iso?.lower ?: 100
        isoMax = iso?.upper ?: 1600
        expRange = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        fpsRanges = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList() ?: emptyList()
        val vs = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: IntArray(0)
        eisMode = when {
            Build.VERSION.SDK_INT >= 33 && vs.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION) -> CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
            vs.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) -> CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
            else -> null
        }
        val ois = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: IntArray(0)
        oisOn = ois.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
        awbAvailable = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: intArrayOf(CameraMetadata.CONTROL_AWB_MODE_AUTO)
        wbModes = WB_PRESETS.filter { awbAvailable.contains(it.second) }.map { it.first }
        wbLockOk = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true
        stabKind = if (eisMode != null) "Digital del teléfono" else if (oisOn) "Óptica del lente" else ""
        minFocus = if (manualSensor) (c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) else 0f
        qualityLabel = try {
            val sup = Recorder.getVideoCapabilities(info).getSupportedQualities(DynamicRange.SDR)
            if (s.res == "4k" && sup.contains(Quality.UHD)) "4K" else if (sup.contains(Quality.FHD)) "1080p" else "720p"
        } catch (e: Exception) { if (s.res == "4k") "4K" else "1080p" }
    }

    fun applyOptions(s: Settings) {
        val cam = camera ?: return
        val b = CaptureRequestOptions.Builder()
        val fr = fpsRanges.firstOrNull { it.lower == s.fps && it.upper == s.fps }
            ?: fpsRanges.filter { it.upper == s.fps }.maxByOrNull { it.lower }
            ?: fpsRanges.filter { it.lower == it.upper }.minByOrNull { abs(it.upper - s.fps) }
        if (fr != null) b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fr)
        fpsActual = fr?.upper ?: 30
        val er = expRange
        if (s.shutter180 && manualSensor && er != null) {
            val et = (1_000_000_000L / (2L * fpsActual)).coerceIn(er.lower, er.upper)
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, et)
            b.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, s.iso.coerceIn(isoMin, isoMax))
            b.setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, 1_000_000_000L / fpsActual)
        }
        if (s.manualFocus && minFocus > 0f) {
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, s.focus * minFocus)
        }
        val awb = WB_PRESETS.firstOrNull { it.first == s.wb }?.second ?: CameraMetadata.CONTROL_AWB_MODE_AUTO
        b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, if (awbAvailable.contains(awb)) awb else CameraMetadata.CONTROL_AWB_MODE_AUTO)
        if (wbLockOk) b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, s.wbLock && awb == CameraMetadata.CONTROL_AWB_MODE_AUTO)
        val eis = eisMode
        if (eis != null) {
            b.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, if (s.stab) eis else CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        } else if (oisOn) {
            b.setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, if (s.stab) CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON else CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
        }
        try { Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(b.build()) } catch (e: Exception) { Log.e(TAG, "options", e) }
    }

    private fun eqFocal(info: CameraInfo): Float = try {
        val c2 = Camera2CameraInfo.from(info)
        val f = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull() ?: 0f
        val sz = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val diag = if (sz != null) sqrt(sz.width * sz.width + sz.height * sz.height) else 0f
        if (diag > 0f) f * 43.27f / diag else 0f
    } catch (e: Exception) { 0f }

    private fun lensLabel(mm: Float) = when {
        mm <= 0f -> "Lente"
        mm < 20f -> "Gran angular"
        mm < 36f -> "Principal"
        else -> "Tele"
    }

    fun focus(pv: PreviewView, x: Float, y: Float, lock: Boolean) {
        val cam = camera ?: return
        val pt = pv.meteringPointFactory.createPoint(x, y)
        val b = FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
        if (lock) b.disableAutoCancel() else b.setAutoCancelDuration(4, TimeUnit.SECONDS)
        cam.cameraControl.startFocusAndMetering(b.build())
    }

    fun resetAuto() {
        camera?.cameraControl?.cancelFocusAndMetering()
        changeEv(0)
        post("Enfoque y exposición automáticos")
    }

    fun zoomBy(f: Float) = changeZoom(zoom * f)

    fun changeZoom(z: Float) {
        val v = z.coerceIn(zoomMin, maxOf(zoomMin, zoomMax))
        zoom = v
        camera?.cameraControl?.setZoomRatio(v)
    }

    /** Zoom presets like the phone's own camera: the wide lens if there is one, 1x and 3x. */
    fun zoomPresets(): List<Float> = buildList {
        if (zoomMin < 0.95f) add(zoomMin)
        if (zoomMin <= 1f && zoomMax >= 1f) add(1f)
        if (zoomMax >= 3f) add(3f) else if (zoomMax >= 2f) add(2f)
    }

    /** Glides to a zoom ratio in about a third of a second, evenly in perceived size. */
    suspend fun zoomTo(target: Float) {
        val to = target.coerceIn(zoomMin, maxOf(zoomMin, zoomMax))
        val from = zoom
        if (abs(to - from) < 0.005f || from <= 0f) return
        val a = ln(from)
        val b = ln(to)
        for (i in 1..12) {
            val t = i / 12f
            val e = 1f - (1f - t).pow(3)
            changeZoom(exp(a + (b - a) * e))
            delay(26)
        }
        changeZoom(to)
    }

    fun evBy(d: Float) {
        if (!evSupported) return
        evAcc = (evAcc + d).coerceIn(evMin.toFloat(), evMax.toFloat())
        val i = evAcc.roundToInt()
        if (i != evIdx) { evIdx = i; camera?.cameraControl?.setExposureCompensationIndex(i) }
    }

    fun changeEv(i: Int) {
        if (!evSupported) return
        evIdx = i.coerceIn(evMin, evMax)
        evAcc = evIdx.toFloat()
        camera?.cameraControl?.setExposureCompensationIndex(evIdx)
    }

    fun setTorchOn(on: Boolean) { torch = on; camera?.cameraControl?.enableTorch(on) }

    fun toggleRecording() { if (isRecording) stopRecording() else startRecording() }

    @SuppressLint("MissingPermission")
    fun startRecording() {
        val vc = videoCapture ?: return
        if (recording != null) return
        val name = "Rodaje_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/Camera")
        }
        vc.targetRotation = rotation()
        act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        val opts = MediaStoreOutputOptions.Builder(act.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(cv).build()
        var pr = vc.output.prepareRecording(act, opts)
        if (ContextCompat.checkSelfPermission(act, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) pr = pr.withAudioEnabled()
        recording = pr.start(ContextCompat.getMainExecutor(act)) { ev ->
            when (ev) {
                is VideoRecordEvent.Start -> { isRecording = true; recNanos = 0L }
                is VideoRecordEvent.Status -> recNanos = ev.recordingStats.recordedDurationNanos
                is VideoRecordEvent.Finalize -> {
                    isRecording = false
                    act.requestedOrientation = if (orientLocked) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR
                    recording = null
                    val uri = ev.outputResults.outputUri
                    Log.i(TAG, "Finalize error=${ev.error} uri=$uri")
                    if (uri != Uri.EMPTY) { lastUri = uri; post("Toma guardada en el álbum Cámara") }
                    else post("No se pudo guardar la toma (error ${ev.error})")
                    recNanos = 0L
                }
                else -> {}
            }
        }
    }

    fun stopRecording() { recording?.stop() }

    fun release() {
        try { (act.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(displayListener) } catch (_: Exception) {}
        recording?.stop()
        processor.release()
    }

    companion object {
        private const val TAG = "Rodaje"
        /** Key, Camera2 mode, label, color temperature hint. */
        val WB_PRESETS = listOf(
            Pair("daylight", CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT),
            Pair("cloudy", CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
            Pair("shade", CameraMetadata.CONTROL_AWB_MODE_SHADE),
            Pair("incandescent", CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT),
            Pair("fluorescent", CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT),
        )
        val WB_LABELS = mapOf(
            "auto" to Pair("Automático", "Se ajusta solo"),
            "daylight" to Pair("Día", "5500 K, sol"),
            "cloudy" to Pair("Nublado", "6500 K"),
            "shade" to Pair("Sombra", "7500 K"),
            "incandescent" to Pair("Tungsteno", "3200 K, ampolletas"),
            "fluorescent" to Pair("Fluorescente", "4000 K, tubos"),
        )
        val WB_HUD = mapOf("auto" to "AWB", "daylight" to "5500K", "cloudy" to "6500K", "shade" to "7500K", "incandescent" to "3200K", "fluorescent" to "4000K")
    }
}
