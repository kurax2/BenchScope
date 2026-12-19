package com.benchscope

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.Display
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.MeteringPoint
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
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
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

@OptIn(ExperimentalCamera2Interop::class)
class MainActivity : AppCompatActivity() {

    /** A selectable camera: either a logical camera ("Auto") or one physical lens pinned inside it. */
    data class LensOption(
        val label: String,
        val short: String,
        val cameraId: String,
        val physicalId: String?,
        val minFocusDiopters: Float
    )

    // ---- views ----
    private lateinit var stage: FrameLayout
    private lateinit var previewView: PreviewView
    private lateinit var thumbView: ImageView
    private lateinit var freezeView: ImageView
    private lateinit var overlay: OverlayView
    private lateinit var monitorBadge: TextView
    private lateinit var statusText: TextView
    private lateinit var lensSpinner: Spinner
    private lateinit var zoomLabel: TextView
    private lateinit var zoomSeek: SeekBar
    private lateinit var focusLabel: TextView
    private lateinit var focusRing: FocusRingView
    private lateinit var peakSwitch: SwitchCompat
    private lateinit var nrSwitch: SwitchCompat
    private lateinit var peakView: ImageView
    private lateinit var evLabel: TextView
    private lateinit var evSeek: SeekBar
    private lateinit var aeLockSwitch: SwitchCompat
    private lateinit var torchBtn: Button
    private lateinit var torchLabel: TextView
    private lateinit var torchSeek: SeekBar
    private lateinit var freezeBtn: Button
    private lateinit var recordBtn: Button
    private lateinit var fpsBtn: Button
    private lateinit var monitorSwitch: SwitchCompat
    private lateinit var hudSwitch: SwitchCompat

    // ---- camera ----
    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var capture: ImageCapture? = null
    private var analysis: ImageAnalysis? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var recSeconds = 0L
    private var streamInfo = ""

    // ---- frame rate ----
    private var targetFps = 30
    private var fpsRange: Range<Int>? = null
    private val frameCount = AtomicInteger(0)
    @Volatile private var measuredFps = 0
    private val uiHandler = Handler(Looper.getMainLooper())
    private val frameCounter = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult
        ) {
            frameCount.incrementAndGet()
            result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)?.let { activePhysicalId = it }
            result.get(CaptureResult.LENS_FOCUS_DISTANCE)?.let { focusNowDiopters = it }
            // The streaming lens's own report is more trustworthy than the logical camera's.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val id = pinnedPhysicalId ?: activePhysicalId
                val pr = if (id != null) result.physicalCameraTotalResults[id] else null
                physFocusDiopters = pr?.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: -1f
            }
        }
    }

    /** Magnification of each physical lens relative to the main (1×) lens, and its closest focus. */
    data class LensMeta(val mag: Float, val minFocusDiopters: Float)
    private val lensMeta = mutableMapOf<String, LensMeta>()
    @Volatile private var activePhysicalId: String? = null
    @Volatile private var focusNowDiopters = -1f
    @Volatile private var physFocusDiopters = -1f
    @Volatile private var pinnedPhysicalId: String? = null
    private var ringEngaged = false
    private var lensLine = ""
    private var hint = ""
    private val fpsTicker = object : Runnable {
        override fun run() {
            measuredFps = frameCount.getAndSet(0)
            updateLensAdvice()
            updateHud()
            uiHandler.postDelayed(this, 1000)
        }
    }
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var lenses: List<LensOption> = emptyList()
    private var selectedLens = 0

    // ---- state ----
    private val prefs by lazy { getSharedPreferences("benchscope", MODE_PRIVATE) }
    private var zoomMin = 1f
    private var zoomMax = 1f
    private var zoomDragging = false
    private var manualFocus = false
    private var focusDiopters = 0f
    private var minFocusDiopters = 0f
    // Manual focus is a fine-adjust window around where autofocus last landed.
    private var ringSpan = 0.3f      // diopters per full-width drag of the focus ring
    private var peakUntil = 0L
    private var peakRunning = false
    private var peakBusy = false
    private var aeLock = false
    private var nrHighQuality = false
    private var torch = true   // light on at start-up
    private var torchLevel = 0
    private var torchMax = 0
    private var torchDefault = 0
    private var frozen = false
    private var lastThumbAspect = 16f / 9f
    @Volatile private var lastThumbAt = 0L

    // ---- external display ----
    private lateinit var displayManager: DisplayManager
    private var presentation: MonitorPresentation? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else toast("Camera permission is required")
        }

    // =====================================================================
    // Lifecycle
    // =====================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setupFullscreen()
        displayManager = getSystemService(DisplayManager::class.java)

        bindViews()
        applyOrientationLayout()
        loadPrefs()
        wireControls()
        refreshButtons()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) startCamera() else permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    /** Hide status/nav bars (Android 15+ draws apps edge-to-edge) and keep clear of the camera cutout. */
    private fun setupFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            insets
        }
        hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onStart() {
        super.onStart()
        displayManager.registerDisplayListener(displayListener, null)
        updatePresentation()
        frameCount.set(0)
        uiHandler.postDelayed(fpsTicker, 1000)
    }

    override fun onStop() {
        displayManager.unregisterDisplayListener(displayListener)
        uiHandler.removeCallbacks(fpsTicker)
        clearPeaking()
        stopRecording()
        closePresentation()
        savePrefs()
        super.onStop()
    }

    override fun onDestroy() {
        analysisExecutor.shutdown()
        super.onDestroy()
    }

    private fun bindViews() {
        stage = findViewById(R.id.stage)
        previewView = findViewById(R.id.previewView)
        thumbView = findViewById(R.id.thumbView)
        freezeView = findViewById(R.id.freezeView)
        overlay = findViewById(R.id.overlay)
        monitorBadge = findViewById(R.id.monitorBadge)
        statusText = findViewById(R.id.statusText)
        lensSpinner = findViewById(R.id.lensSpinner)
        zoomLabel = findViewById(R.id.zoomLabel)
        zoomSeek = findViewById(R.id.zoomSeek)
        focusLabel = findViewById(R.id.focusLabel)
        focusRing = findViewById(R.id.focusRing)
        peakSwitch = findViewById(R.id.peakSwitch)
        nrSwitch = findViewById(R.id.nrSwitch)
        peakView = findViewById(R.id.peakView)
        evLabel = findViewById(R.id.evLabel)
        evSeek = findViewById(R.id.evSeek)
        aeLockSwitch = findViewById(R.id.aeLockSwitch)
        torchBtn = findViewById(R.id.torchBtn)
        torchLabel = findViewById(R.id.torchLabel)
        torchSeek = findViewById(R.id.torchSeek)
        freezeBtn = findViewById(R.id.freezeBtn)
        recordBtn = findViewById(R.id.recordBtn)
        fpsBtn = findViewById(R.id.fpsBtn)
        monitorSwitch = findViewById(R.id.monitorSwitch)
        hudSwitch = findViewById(R.id.hudSwitch)

        previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        previewView.scaleType = PreviewView.ScaleType.FIT_CENTER
    }

    private fun loadPrefs() {
        selectedLens = prefs.getInt("lens", 0)
        peakSwitch.isChecked = prefs.getBoolean("peaking", true)
        nrSwitch.isChecked = prefs.getBoolean("nr", true)
        torchLevel = prefs.getInt("torchLevel", 0)
        targetFps = prefs.getInt("fps", 60)
        monitorSwitch.isChecked = prefs.getBoolean("monitor", true)
        hudSwitch.isChecked = prefs.getBoolean("hud", true)
    }

    private fun savePrefs() {
        prefs.edit()
            .putInt("lens", selectedLens)
            .putBoolean("peaking", peakSwitch.isChecked)
            .putBoolean("nr", nrSwitch.isChecked)
            .putInt("torchLevel", torchLevel)
            .putInt("fps", targetFps)
            .putFloat("zoom", camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 5f)
            .putBoolean("monitor", monitorSwitch.isChecked)
            .putBoolean("hud", hudSwitch.isChecked)
            .apply()
    }

    // =====================================================================
    // Camera setup
    // =====================================================================

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            cameraProvider = provider
            lenses = buildLensList(provider)
            if (lenses.isEmpty()) { toast("No rear camera found"); return@addListener }
            selectedLens = selectedLens.coerceIn(0, lenses.size - 1)
            val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, lenses.map { it.label })
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            lensSpinner.adapter = adapter
            lensSpinner.setSelection(selectedLens, false)
            lensSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (pos != selectedLens) { selectedLens = pos; bindCamera(resetZoom = false) }
                }
                override fun onNothingSelected(p: AdapterView<*>?) = Unit
            }
            bindCamera(resetZoom = true)
        }, ContextCompat.getMainExecutor(this))
    }

    /**
     * Lists every rear logical camera, plus each physical lens behind it (if the phone
     * exposes them to third-party apps). "Auto" lets the phone pick the lens for the
     * zoom level; a pinned lens forces e.g. the 5x periscope to stay active.
     */
    private fun buildLensList(provider: ProcessCameraProvider): List<LensOption> {
        val cm = getSystemService(CameraManager::class.java)
        val out = mutableListOf<LensOption>()
        for (info in provider.availableCameraInfos) {
            val id = Camera2CameraInfo.from(info).cameraId
            val ch = runCatching { cm.getCameraCharacteristics(id) }.getOrNull() ?: continue
            if (ch.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
            val minF = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            out += LensOption("Auto (switches lenses) · camera $id", "Auto", id, null, minF)
            val mainEq = eqFocal(ch)

            val physical = ch.physicalCameraIds.mapNotNull { pid ->
                runCatching { pid to cm.getCameraCharacteristics(pid) }.getOrNull()
            }.sortedBy { (_, pc) -> focal(pc) }
            for ((pid, pc) in physical) {
                val pMin = pc.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                val mag = if (mainEq > 0f) eqFocal(pc) / mainEq else 1f
                lensMeta[pid] = LensMeta(mag, pMin)
                out += LensOption(
                    "Pin ${fmtMag(mag)} lens (id $pid)${closest(pMin)}",
                    "${fmtMag(mag)} lens", id, pid, pMin
                )
            }
        }
        return out
    }

    private fun focal(ch: CameraCharacteristics): Float =
        ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f

    /** 35 mm-equivalent focal length, so lenses with different sensor sizes compare fairly. */
    private fun eqFocal(ch: CameraCharacteristics): Float {
        val f = focal(ch)
        val s = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return f
        val diag = sqrt(s.width * s.width + s.height * s.height)
        return if (diag > 0f) f * 43.27f / diag else f
    }

    private fun fmtMag(m: Float): String =
        if (m < 0.95f) "%.1f×".format(m) else "${m.roundToInt()}×"

    /**
     * Shows which physical lens is really in use and how much is digital crop, and tells the
     * user when moving the phone would let the phone switch to a sharper (longer) lens.
     */
    private fun updateLensAdvice() {
        val zoom = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: run { lensLine = ""; hint = ""; return }
        val pinned = lenses.getOrNull(selectedLens)?.physicalId
        val activeId = pinned ?: activePhysicalId
        val meta = activeId?.let { lensMeta[it] }
        val distCm = if (focusNowDiopters > 0.01f) (100f / focusNowDiopters).roundToInt() else null

        if (meta == null) {
            lensLine = if (distCm != null) "subject ≈ $distCm cm" else ""
            hint = ""
            return
        }
        val digital = if (pinned != null) zoom else zoom / meta.mag
        lensLine = "via ${fmtMag(meta.mag)} lens" +
            (if (digital > 1.05f) " + %.1f× digital".format(digital) else " (optical)") +
            (if (distCm != null) " · ≈ $distCm cm" else "")

        // Longest lens that would still cover the requested zoom.
        val totalMag = if (pinned != null) zoom * meta.mag else zoom
        val better = lensMeta.values
            .filter { it.mag > meta.mag + 0.2f && it.mag <= totalMag + 0.1f && it.minFocusDiopters > 0f }
            .maxByOrNull { it.mag }
        hint = when {
            better != null && pinned == null -> {
                val needCm = (100f / better.minFocusDiopters).roundToInt() + 3
                "Sharper: raise phone to ≥ $needCm cm so it can use the ${fmtMag(better.mag)} lens" +
                    (if (manualFocus) " (tap the image to return to AF — fine-tuned focus can block the switch)" else "")
            }
            digital >= 4f -> "Mostly digital zoom (%.0f×) — expect softness".format(digital)
            else -> ""
        }
    }

    private fun closest(diopters: Float) =
        if (diopters > 0f) " · closest ≈ ${(100f / diopters).roundToInt()} cm" else " · fixed focus"

    private fun bindCamera(resetZoom: Boolean) {
        val provider = cameraProvider ?: return
        val lens = lenses.getOrNull(selectedLens) ?: return
        val keepZoom = if (resetZoom) prefs.getFloat("zoom", 5f)
            else camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 5f
        stopRecording()
        provider.unbindAll()
        camera = null
        activePhysicalId = null
        focusNowDiopters = -1f
        manualFocus = false

        val targetRotation = phoneRotation()
        val pres = presentation
        val want4k = (pres?.display?.mode?.physicalWidth ?: 0) >= 3840

        val wide = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
            .build()
        val previewSel = if (want4k) ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(Size(3840, 2160), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
            ).build() else wide
        val small = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
            ).build()

        val pb = Preview.Builder().setResolutionSelector(previewSel).setTargetRotation(previewRotation())
        Camera2Interop.Extender(pb).setSessionCaptureCallback(frameCounter)
        val cb = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(wide)
            .setTargetRotation(targetRotation)
        val ab = ImageAnalysis.Builder()
            .setResolutionSelector(small)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setTargetRotation(targetRotation)
        val recorder = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.fromOrderedList(
                    listOf(Quality.UHD, Quality.FHD, Quality.HD),
                    FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                )
            ).build()
        val vb = VideoCapture.Builder(recorder).setTargetRotation(targetRotation)
        lens.physicalId?.let { pid ->
            Camera2Interop.Extender(pb).setPhysicalCameraId(pid)
            Camera2Interop.Extender(cb).setPhysicalCameraId(pid)
            Camera2Interop.Extender(ab).setPhysicalCameraId(pid)
            Camera2Interop.Extender(vb).setPhysicalCameraId(pid)
        }
        val prev = pb.build()
        val cap = cb.build()
        val ana: ImageAnalysis? = if (pres != null) ab.build() else null   // phone copy only needed with a monitor
        val vid = vb.build()
        preview = prev
        analysis = ana
        attachPreviewTarget()

        val selector = CameraSelector.Builder()
            .addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == lens.cameraId } }
            .build()

        // Try the richest combination first; drop extras the phone can't run together.
        val extras: List<List<UseCase>> = listOf(listOf(cap, vid), listOf(vid), listOf(cap), emptyList())
        capture = null
        videoCapture = null
        for (ex in extras) {
            val useCases = listOfNotNull<UseCase>(prev, ana) + ex
            try {
                camera = provider.bindToLifecycle(this, selector, *useCases.toTypedArray())
                capture = if (ex.contains(cap)) cap else null
                videoCapture = if (ex.contains(vid)) vid else null
                break
            } catch (e: Exception) {
                provider.unbindAll()
            }
        }
        if (camera == null && ana != null) {
            try {
                camera = provider.bindToLifecycle(this, selector, prev)
                analysis = null
                toast("Phone preview unavailable while on monitor for this lens")
            } catch (e: Exception) {
                provider.unbindAll()
            }
        }
        val cam = camera
        if (cam == null) {
            toast("This lens can't stream here — pick another lens")
            return
        }

        minFocusDiopters = lens.minFocusDiopters
        readTorchRange(lens.cameraId)
        pinnedPhysicalId = lens.physicalId
        nrHighQuality = runCatching {
            getSystemService(CameraManager::class.java).getCameraCharacteristics(lens.physicalId ?: lens.cameraId)
                .get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
                ?.contains(CameraCharacteristics.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true
        }.getOrDefault(false)
        setupTorchUi()
        chooseFpsRange(lens.cameraId, announce = false)
        attachPreviewTarget()
        setupZoomUi(cam, keepZoom)
        setupExposureUi()
        setupFocusUi()
        applyCaptureOptions()
        if (torch) cam.cameraControl.enableTorch(true)
        uiHandler.postDelayed({ autoFocusCenter() }, 800)

        val res = prev.resolutionInfo?.resolution
        val resText = if (res != null) "${maxOf(res.width, res.height)}×${minOf(res.width, res.height)}" else "?"
        streamInfo = "Feed $resText" + (if (want4k) " (4K monitor)" else "") +
            " · photo " + (if (capture != null) "full-res" else "screen grab") +
            " · video " + (if (videoCapture != null) "✓" else "✗")
        refreshButtons()
        updateHud()
    }

    /** Pick a fixed AE frame-rate range (e.g. 60–60) the camera offers; fall back to 30. */
    private fun chooseFpsRange(cameraId: String, announce: Boolean) {
        val ranges = runCatching {
            getSystemService(CameraManager::class.java).getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
        }.getOrNull()?.toList() ?: emptyList()
        fun pick(f: Int) = ranges.filter { it.upper == f }.maxByOrNull { it.lower }
        var r = pick(targetFps)
        if (r == null && targetFps == 60) {
            if (announce) toast("60 fps isn't offered to apps on this lens — staying at 30")
            r = pick(30)
        }
        fpsRange = r
    }

    /** Route the live Preview to the monitor if one is in use, else to the phone screen. */
    private fun attachPreviewTarget() {
        val pres = presentation
        if (pres != null) {
            preview?.setSurfaceProvider(pres.previewView.surfaceProvider)
            previewView.visibility = View.INVISIBLE
            thumbView.visibility = View.VISIBLE
            analysis?.setAnalyzer(analysisExecutor, thumbAnalyzer)
        } else {
            preview?.setSurfaceProvider(previewView.surfaceProvider)
            previewView.visibility = View.VISIBLE
            thumbView.visibility = View.GONE
            analysis?.clearAnalyzer()
        }
    }

    /** Low-res (~15 fps) copy of the feed for the phone screen while the monitor shows full quality. */
    private val thumbAnalyzer = ImageAnalysis.Analyzer { image ->
        try {
            val now = SystemClock.uptimeMillis()
            if (now - lastThumbAt >= 66) {
                lastThumbAt = now
                val raw = image.toBitmap()
                val deg = image.imageInfo.rotationDegrees
                val bmp: Bitmap = if (deg != 0) {
                    Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height,
                        Matrix().apply { postRotate(deg.toFloat()) }, true)
                } else raw
                runOnUiThread {
                    if (!frozen && presentation != null) {
                        lastThumbAspect = bmp.width.toFloat() / bmp.height
                        thumbView.setImageBitmap(bmp)
                    }
                }
            }
        } catch (e: Exception) {
        } finally {
            image.close()
        }
    }

    // =====================================================================
    // Zoom / focus / exposure
    // =====================================================================

    private fun setupZoomUi(cam: Camera, initial: Float) {
        cam.cameraInfo.zoomState.removeObservers(this)
        cam.cameraInfo.zoomState.observe(this) { zs ->
            zoomMin = zs.minZoomRatio
            zoomMax = zs.maxZoomRatio
            updateZoomButtons()
            if (!zoomDragging) zoomSeek.progress = ratioToProgress(zs.zoomRatio)
            zoomLabel.text = "Zoom %.1f×  (range %.1f–%.0f×)".format(zs.zoomRatio, zs.minZoomRatio, zs.maxZoomRatio)
            updateHud()
        }
        cam.cameraInfo.zoomState.value?.let { zs ->
            zoomMin = zs.minZoomRatio
            zoomMax = zs.maxZoomRatio
            cam.cameraControl.setZoomRatio(initial.coerceIn(zs.minZoomRatio, zs.maxZoomRatio))
        }
    }

    private val zoomButtons = mapOf(R.id.z1 to 1f, R.id.z3 to 3f, R.id.z5 to 5f, R.id.z10 to 10f, R.id.z20 to 20f)

    /** Only show quick-zoom buttons the current lens can actually reach. */
    private fun updateZoomButtons() {
        zoomButtons.forEach { (id, r) ->
            findViewById<Button>(id).visibility =
                if (r >= zoomMin - 0.01f && r <= zoomMax + 0.01f) View.VISIBLE else View.GONE
        }
    }

    private fun setZoom(r: Float) {
        val cam = camera ?: return
        val zs = cam.cameraInfo.zoomState.value ?: return
        cam.cameraControl.setZoomRatio(r.coerceIn(zs.minZoomRatio, zs.maxZoomRatio))
    }

    private fun progressToRatio(p: Int): Float {
        if (zoomMax <= zoomMin) return zoomMin
        val lo = ln(zoomMin); val hi = ln(zoomMax)
        return exp(lo + (hi - lo) * p / 1000f)
    }

    private fun ratioToProgress(r: Float): Int {
        if (zoomMax <= zoomMin) return 0
        val lo = ln(zoomMin); val hi = ln(zoomMax)
        return ((ln(r) - lo) / (hi - lo) * 1000f).roundToInt().coerceIn(0, 1000)
    }

    private fun setupExposureUi() {
        val es = camera?.cameraInfo?.exposureState ?: return
        if (!es.isExposureCompensationSupported) {
            evSeek.isEnabled = false
            evLabel.text = "Exposure (fixed on this lens)"
            return
        }
        evSeek.isEnabled = true
        val r = es.exposureCompensationRange
        evSeek.max = r.upper - r.lower
        evSeek.progress = es.exposureCompensationIndex - r.lower
        updateEvLabel(es.exposureCompensationIndex)
    }

    private fun updateEvLabel(index: Int) {
        val step = camera?.cameraInfo?.exposureState?.exposureCompensationStep?.toFloat() ?: 0f
        evLabel.text = "Exposure %+.1f EV".format(index * step)
    }

    private fun setupFocusUi() {
        focusRing.isEnabled = minFocusDiopters > 0f
        focusRing.alpha = if (focusRing.isEnabled) 1f else 0.4f
        updateFocusLabel()
    }

    /** Autofocus once and hold it (single-shot AF, like a mirrorless camera's AF-S). */
    private fun autoFocusAt(point: MeteringPoint) {
        if (manualFocus) { manualFocus = false; applyCaptureOptions() }
        focusAt(point)
        updateFocusLabel()
    }

    private fun autoFocusCenter() {
        if (manualFocus || camera == null) return
        focusAt(SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.5f))
    }

    /** First touch of the ring: take over from AF exactly where it landed (DMF). */
    /** Touching the ring changes nothing by itself: focus only hands over once the ring actually turns. */
    private fun beginRingFocus() {
        ringEngaged = false
        pokePeaking()
    }

    private fun engageRing() {
        if (!manualFocus) {
            val reported = if (physFocusDiopters > 0.01f) physFocusDiopters else focusNowDiopters
            focusDiopters = if (reported > 0.01f) reported.coerceAtMost(minFocusDiopters)
                else minFocusDiopters * 0.5f
            manualFocus = true
        }
        // One full-width drag ≈ ±3 % of the distance (≈ ±4 mm at 13 cm): fine enough for 10× zoom.
        ringSpan = (focusDiopters * 0.06f).coerceAtLeast(0.1f)
        ringEngaged = true
    }

    private fun ringMoved(fraction: Float) {
        if (minFocusDiopters <= 0f) return
        if (!ringEngaged) engageRing()
        focusDiopters = (focusDiopters + fraction * ringSpan).coerceIn(0f, minFocusDiopters)
        updateFocusLabel()
        applyCaptureOptions()
        pokePeaking()
    }

    // ---- focus peaking: red highlights on in-focus edges while the ring is used ----

    private fun pokePeaking() {
        if (!peakSwitch.isChecked) return
        peakUntil = SystemClock.uptimeMillis() + 1500
        if (!peakRunning) { peakRunning = true; uiHandler.post(peakTick) }
    }

    private val peakTick: Runnable = object : Runnable {
        override fun run() {
            if (!peakSwitch.isChecked || frozen || SystemClock.uptimeMillis() > peakUntil) {
                clearPeaking(); return
            }
            if (!peakBusy) {
                val pres = presentation
                val pv = pres?.previewView ?: previewView
                val target = pres?.peakView ?: peakView
                val src = pv.bitmap
                if (src != null) {
                    peakBusy = true
                    analysisExecutor.execute {
                        val out = try { computePeaking(src) } catch (e: Exception) { null }
                        runOnUiThread {
                            peakBusy = false
                            if (out != null && peakRunning) {
                                target.setImageBitmap(out)
                                target.visibility = View.VISIBLE
                            }
                        }
                    }
                }
            }
            uiHandler.postDelayed(this, 90)
        }
    }

    private fun clearPeaking() {
        peakRunning = false
        uiHandler.removeCallbacks(peakTick)
        for (v in listOfNotNull(peakView, presentation?.peakView)) {
            v.visibility = View.GONE
            v.setImageDrawable(null)
        }
    }

    /** Marks the strongest ~7 % of edges in red. Runs on a background thread. */
    private fun computePeaking(src: Bitmap): Bitmap {
        val w = 480
        val h = (src.height * w / src.width).coerceAtLeast(3)
        val small = Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        val lum = IntArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            lum[i] = (((c shr 16) and 255) * 77 + ((c shr 8) and 255) * 150 + (c and 255) * 29) shr 8
        }
        val g = IntArray(w * h)
        val hist = IntArray(511)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val m = abs(lum[i + 1] - lum[i - 1]) + abs(lum[i + w] - lum[i - w])
                g[i] = m
                hist[m.coerceAtMost(510)]++
            }
        }
        val wanted = (w * h * 0.07f).toInt()
        var acc = 0
        var thr = 510
        while (thr > 0 && acc + hist[thr] < wanted) { acc += hist[thr]; thr-- }
        thr = thr.coerceAtLeast(40)
        val red = 0xFFFF2D2D.toInt()
        val out = IntArray(w * h) { if (g[it] >= thr) red else 0 }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun fmtMm(diopters: Float): String {
        val mm = 1000f / diopters
        return if (mm >= 1000f) "%.0f mm".format(mm) else "%.1f mm".format(mm)
    }

    private fun updateFocusLabel() {
        focusLabel.text = when {
            minFocusDiopters <= 0f -> "Focus: fixed-focus lens"
            !manualFocus -> "Focus: AF locked" +
                (if (focusNowDiopters > 0.01f) " · ≈ ${fmtMm(focusNowDiopters)}" else "") +
                "\nTap image to refocus · drag ring to fine-tune"
            focusDiopters < 0.01f -> "Focus: fine-tuned · ∞\nTap image to return to AF"
            else -> "Focus: fine-tuned · ≈ ${fmtMm(focusDiopters)}" +
                (if (physFocusDiopters > 0.01f) " (lens says ${fmtMm(physFocusDiopters)})" else "") +
                "\nTap image to return to AF"
        }
    }

    /** Manual focus and AE lock are pushed straight to Camera2. */
    private fun applyCaptureOptions() {
        val cam = camera ?: return
        val b = CaptureRequestOptions.Builder()
        if (manualFocus && minFocusDiopters > 0f) {
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focusDiopters)
        }
        if (aeLock) b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
        if (nrSwitch.isChecked && nrHighQuality) {
            b.setCaptureRequestOption(
                CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
            )
        }
        fpsRange?.let { b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        if (torch && torchMax > 1 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            b.setCaptureRequestOption(CaptureRequest.FLASH_STRENGTH_LEVEL, torchLevel)
        }
        Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(b.build())
        updateHud()
    }

    // ---- flash brightness (Android 15+, only if the phone supports it) ----

    private fun readTorchRange(cameraId: String) {
        torchMax = 0; torchDefault = 0
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val ch = runCatching {
            getSystemService(CameraManager::class.java).getCameraCharacteristics(cameraId)
        }.getOrNull() ?: return
        torchMax = ch.get(CameraCharacteristics.FLASH_TORCH_STRENGTH_MAX_LEVEL) ?: 0
        torchDefault = ch.get(CameraCharacteristics.FLASH_TORCH_STRENGTH_DEFAULT_LEVEL) ?: 0
    }

    private fun setupTorchUi() {
        if (torchMax <= 1) {
            torchSeek.visibility = View.GONE
            torchLabel.text = "Light brightness: not adjustable on this phone"
            return
        }
        torchSeek.visibility = View.VISIBLE
        torchSeek.max = torchMax - 1
        if (torchLevel !in 1..torchMax) {
            torchLevel = if (torchDefault in 1..torchMax) torchDefault else (torchMax + 1) / 2
        }
        torchSeek.progress = torchLevel - 1
        updateTorchLabel()
    }

    private fun updateTorchLabel() {
        if (torchMax <= 1) return
        val pct = (torchLevel * 100f / torchMax).roundToInt()
        torchLabel.text = "Light brightness: $pct%  ($torchLevel/$torchMax)" +
            if (torch) "" else "  — light is off"
    }

    private fun focusAt(point: MeteringPoint) {
        val cam = camera ?: return
        val action = FocusMeteringAction.Builder(
            point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).disableAutoCancel().build()   // stays locked until "Unlock focus"
        cam.cameraControl.startFocusAndMetering(action)
    }

    /** Image rectangle inside a view when an image of [aspect] is drawn fit-center. */
    private fun fitRect(w: Float, h: Float, aspect: Float): RectF {
        return if (w / h > aspect) {
            val iw = h * aspect; RectF((w - iw) / 2f, 0f, (w + iw) / 2f, h)
        } else {
            val ih = w / aspect; RectF(0f, (h - ih) / 2f, w, (h + ih) / 2f)
        }
    }

    private fun onStageTap(x: Float, y: Float) {
        if (frozen || camera == null) return
        val pres = presentation
        if (pres != null) {
            val pv = pres.previewView
            if (pv.width == 0 || stage.width == 0) return
            // Map the tap from the phone thumbnail to the same spot on the monitor feed.
            val src = fitRect(stage.width.toFloat(), stage.height.toFloat(), lastThumbAspect)
            if (!src.contains(x, y)) return
            var u = (x - src.left) / src.width()
            var v = (y - src.top) / src.height()
            if (monitorFlipped) { u = 1f - u; v = 1f - v }   // monitor view is turned 180°
            val dst = fitRect(pv.width.toFloat(), pv.height.toFloat(), lastThumbAspect)
            val px = dst.left + u * dst.width()
            val py = dst.top + v * dst.height()
            autoFocusAt(pv.meteringPointFactory.createPoint(px, py))
            pres.overlay.showFocusRing(px, py)
        } else {
            autoFocusAt(previewView.meteringPointFactory.createPoint(x, y))
        }
        overlay.showFocusRing(x, y)
    }

    // =====================================================================
    // Controls
    // =====================================================================

    private fun wireControls() {
        val tap = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { onStageTap(e.x, e.y); return true }
        })
        val pinch = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val z = camera?.cameraInfo?.zoomState?.value ?: return false
                setZoom(z.zoomRatio * d.scaleFactor)
                return true
            }
        })
        stage.setOnTouchListener { v, ev ->
            pinch.onTouchEvent(ev)
            if (!pinch.isInProgress) tap.onTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            true
        }

        zoomSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) camera?.cameraControl?.setZoomRatio(progressToRatio(p))
            }
            override fun onStartTrackingTouch(s: SeekBar?) { zoomDragging = true }
            override fun onStopTrackingTouch(s: SeekBar?) { zoomDragging = false }
        })
        zoomButtons.forEach { (id, r) -> findViewById<Button>(id).setOnClickListener { setZoom(r) } }

        focusRing.onStart = { beginRingFocus() }
        focusRing.onDelta = { f -> ringMoved(f) }
        focusRing.onEnd = { pokePeaking() }
        peakSwitch.setOnClickListener { if (!peakSwitch.isChecked) clearPeaking() }
        nrSwitch.setOnClickListener {
            if (nrSwitch.isChecked && !nrHighQuality) toast("This lens doesn't offer stronger noise reduction")
            applyCaptureOptions()
        }

        evSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val es = camera?.cameraInfo?.exposureState ?: return
                val idx = es.exposureCompensationRange.lower + p
                camera?.cameraControl?.setExposureCompensationIndex(idx)
                updateEvLabel(idx)
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        })
        torchSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                torchLevel = p + 1
                updateTorchLabel()
                if (torch) applyCaptureOptions()
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        })
        aeLockSwitch.setOnClickListener { aeLock = aeLockSwitch.isChecked; applyCaptureOptions() }

        torchBtn.setOnClickListener {
            val cam = camera ?: return@setOnClickListener
            if (!cam.cameraInfo.hasFlashUnit()) { toast("No light on this lens"); return@setOnClickListener }
            torch = !torch
            cam.cameraControl.enableTorch(torch)
            applyCaptureOptions()
            updateTorchLabel()
            refreshButtons()
        }
        freezeBtn.setOnClickListener { toggleFreeze() }
        findViewById<Button>(R.id.snapBtn).setOnClickListener { snapshot() }
        recordBtn.setOnClickListener { toggleRecording() }
        val moreBtn = findViewById<Button>(R.id.moreBtn)
        val moreSection = findViewById<View>(R.id.moreSection)
        fun showMore(open: Boolean) {
            moreSection.visibility = if (open) View.VISIBLE else View.GONE
            moreBtn.text = if (open) "Fewer settings ▴" else "More settings ▾"
        }
        showMore(prefs.getBoolean("moreOpen", false))
        moreBtn.setOnClickListener {
            val open = moreSection.visibility != View.VISIBLE
            showMore(open)
            prefs.edit().putBoolean("moreOpen", open).apply()
        }
        fpsBtn.setOnClickListener {
            targetFps = if (targetFps == 60) 30 else 60
            lenses.getOrNull(selectedLens)?.let { chooseFpsRange(it.cameraId, announce = true) }
            applyCaptureOptions()
            refreshButtons()
        }

        monitorSwitch.setOnClickListener { updatePresentation(force = true) }
        hudSwitch.setOnClickListener { updateHud() }
    }

    private fun refreshButtons() {
        torchBtn.text = if (torch) "💡 On" else "💡 Off"
        freezeBtn.text = if (frozen) "▶ Live" else "❚❚ Freeze"
        recordBtn.text = if (recording != null)
            "■ %d:%02d".format(recSeconds / 60, recSeconds % 60) else "● Rec"
        val actual = fpsRange?.upper
        fpsBtn.text = if (actual != null && actual != targetFps) "FPS: $actual (asked $targetFps)" else "FPS: $targetFps"
    }

    // ---- follow the phone's orientation (respects the auto-rotate setting) ----

    private fun phoneRotation(): Int = previewView.display?.rotation ?: Surface.ROTATION_90

    /** The monitor always gets a landscape feed, however the phone is turned. */
    private fun previewRotation(): Int = if (presentation != null) Surface.ROTATION_90 else phoneRotation()

    private var lastRotation = -1

    /**
     * The monitor stays landscape. When the phone is in landscape with its top on the right
     * (reverse landscape), the camera sees the bench upside down, so turn the monitor view 180°.
     * Portrait keeps whichever landscape state was last used.
     */
    private var monitorFlipped = false

    private fun applyMonitorFlip() {
        when (phoneRotation()) {
            Surface.ROTATION_90 -> monitorFlipped = false
            Surface.ROTATION_270 -> monitorFlipped = true
        }
        presentation?.stage?.rotation = if (monitorFlipped) 180f else 0f
    }

    private fun onPhoneRotated() {
        val r = phoneRotation()
        if (r == lastRotation) return
        lastRotation = r
        applyMonitorFlip()
        preview?.setTargetRotation(previewRotation())
        capture?.setTargetRotation(r)
        analysis?.setTargetRotation(r)
        if (recording == null) videoCapture?.setTargetRotation(r)
        applyOrientationLayout()
    }

    /** Side panel in landscape; controls below the image in portrait. */
    private fun applyOrientationLayout() {
        val root = findViewById<LinearLayout>(R.id.root)
        val holder = findViewById<View>(R.id.stageHolder)
        val panel = findViewById<View>(R.id.panel)
        val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        if (portrait) {
            root.orientation = LinearLayout.VERTICAL
            holder.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.1f)
            panel.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        } else {
            root.orientation = LinearLayout.HORIZONTAL
            holder.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            panel.layoutParams = LinearLayout.LayoutParams(
                (300 * resources.displayMetrics.density).roundToInt(), LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        lastRotation = -1
        onPhoneRotated()
        hideSystemBars()
    }

    private fun toggleFreeze() {
        frozen = !frozen
        val pres = presentation
        if (frozen) {
            if (pres != null) pres.freeze()
            else {
                freezeView.setImageBitmap(previewView.bitmap)
                freezeView.visibility = View.VISIBLE
            }
        } else {
            pres?.unfreeze()
            freezeView.visibility = View.GONE
            freezeView.setImageDrawable(null)
        }
        refreshButtons()
        updateHud()
    }

    /** Used when the phone can't run a full-res photo stream alongside the others. */
    private fun saveScreenGrab() {
        val pv = presentation?.previewView ?: previewView
        val bmp = pv.bitmap ?: run { toast("Nothing to save yet"); return }
        val name = "BenchScope_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/BenchScope")
        }
        try {
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("no uri")
            contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            toast("Saved screen grab to Pictures/BenchScope")
        } catch (e: Exception) {
            toast("Snapshot failed: ${e.message}")
        }
    }

    // ---- video recording (no audio) ----

    private fun toggleRecording() {
        if (recording != null) { stopRecording(); return }
        val vc = videoCapture ?: run {
            toast("Video can't run alongside the other streams on this lens"); return
        }
        val name = "BenchScope_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/BenchScope")
        }
        val out = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values)
            .build()
        recSeconds = 0
        recording = vc.output.prepareRecording(this, out)
            .start(ContextCompat.getMainExecutor(this)) { ev ->
                when (ev) {
                    is VideoRecordEvent.Status -> {
                        recSeconds = ev.recordingStats.recordedDurationNanos / 1_000_000_000L
                        refreshButtons()
                    }
                    is VideoRecordEvent.Finalize -> {
                        if (ev.hasError() && ev.error != VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE) {
                            toast("Recording problem (code ${ev.error})")
                        } else {
                            toast("Saved video to Movies/BenchScope")
                        }
                        recording = null
                        refreshButtons()
                        updateHud()
                    }
                    else -> Unit
                }
            }
        refreshButtons()
        updateHud()
    }

    private fun stopRecording() {
        val r = recording ?: return
        recording = null
        r.stop()
        refreshButtons()
    }

    private fun snapshot() {
        val ic = capture ?: run { saveScreenGrab(); return }
        val name = "BenchScope_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/BenchScope")
        }
        val opts = ImageCapture.OutputFileOptions.Builder(
            contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
        ).build()
        ic.takePicture(opts, ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) =
                    toast("Saved to Pictures/BenchScope")
                override fun onError(e: ImageCaptureException) =
                    toast("Snapshot failed: ${e.message}")
            })
    }

    // =====================================================================
    // External monitor (Presentation API)
    // =====================================================================

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = updatePresentation()
        override fun onDisplayRemoved(id: Int) = updatePresentation()
        override fun onDisplayChanged(id: Int) {
            if (id == previewView.display?.displayId) onPhoneRotated() else updatePresentation()
        }
    }

    private fun findExternalDisplay(): Display? {
        val ownId = previewView.display?.displayId ?: Display.DEFAULT_DISPLAY
        return displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.displayId != ownId }
    }

    private fun updatePresentation(force: Boolean = false) {
        val target = if (monitorSwitch.isChecked) findExternalDisplay() else null
        val current = presentation
        if (!force && current?.display?.displayId == target?.displayId) return

        closePresentation()
        if (target != null) {
            val p = MonitorPresentation(this, target)
            p.setOnDismissListener {
                if (presentation === p) {
                    presentation = null
                    attachPreviewTarget()
                    updateHud()
                }
            }
            try {
                p.show()
                presentation = p
                applyMonitorFlip()
                presentation = p
            } catch (e: WindowManager.InvalidDisplayException) {
                toast("Couldn't open the monitor display")
            }
        }
        if (frozen) toggleFreeze()
        if (cameraProvider != null && lenses.isNotEmpty()) bindCamera(resetZoom = false)
        else attachPreviewTarget()
        updateHud()
    }

    private fun closePresentation() {
        val p = presentation ?: return
        presentation = null
        p.dismiss()
        attachPreviewTarget()
    }

    private fun updateHud() {
        val z = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f
        val parts = mutableListOf("%.1f×".format(z))
        lenses.getOrNull(selectedLens)?.let { parts += it.short }
        parts += when {
            manualFocus && focusDiopters >= 0.01f -> "MF ${fmtMm(focusDiopters)}"
            manualFocus -> "MF ∞"
            else -> "AF-L"
        }
        if (aeLock) parts += "AE-L"
        if (lensLine.isNotEmpty()) parts += lensLine
        if (measuredFps > 0) parts += "$measuredFps fps"
        if (recording != null) parts += "● REC %d:%02d".format(recSeconds / 60, recSeconds % 60)
        if (frozen) parts += "FROZEN"
        val hud = parts.joinToString("  ·  ") + (if (hint.isNotEmpty()) "\n⚠ $hint" else "")

        val pres = presentation
        pres?.hud?.text = hud
        pres?.hud?.visibility = if (hudSwitch.isChecked) View.VISIBLE else View.GONE

        monitorBadge.text = if (pres != null) "🖥 ON MONITOR · $hud" else hud
        statusText.text = if (pres != null) {
            val d = pres.display
            "Monitor: ${d.name} (${d.mode.physicalWidth}×${d.mode.physicalHeight}). " +
                "Phone shows a low-res copy; tap it to focus, pinch to zoom.\n$streamInfo"
        } else {
            "Monitor: none. Plug in USB-C → HDMI with screen mirroring (not DeX) " +
                "for a clean full-screen feed. In DeX the app simply runs in a window.\n$streamInfo"
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
