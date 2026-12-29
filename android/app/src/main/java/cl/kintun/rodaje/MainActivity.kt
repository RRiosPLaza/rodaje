package cl.kintun.rodaje

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import androidx.compose.runtime.rememberCoroutineScope
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

val Ink = Color(0xFFF6F2EC)
val Mute = Color(0xA8F6F2EC)
val Lav = Color(0xFFB9A4FF)
val RecRed = Color(0xFFFF3B3B)
val Amber = Color(0xFFFFD166)
val Orange = Color(0xFFFF9B57)
val Glass = Color(0xD9141119)
val Panel = Color(0xF2141119)
val Line = Color(0x24FFFFFF)

class MainActivity : ComponentActivity() {
    companion object { const val EXTRA = "rodaje.action" }

    private lateinit var engine: CameraEngine
    private lateinit var settings: Settings
    private val pending = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        settings = Settings(this)
        engine = CameraEngine(this)
        engine.setOrientationLock(settings.orientLock)
        pending.value = intent?.getStringExtra(EXTRA)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Lav)) { RodajeScreen(engine, settings, pending) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pending.value = intent.getStringExtra(EXTRA)
    }

    override fun onDestroy() {
        engine.release()
        super.onDestroy()
    }
}

/** Checks GitHub for a newer build of the app; the APK link always points to the newest one. */
object Updater {
    private const val API = "https://api.github.com/repos/RRiosPLaza/rodaje/releases/latest"
    const val APK = "https://github.com/RRiosPLaza/rodaje/releases/latest/download/Rodaje.apk"

    suspend fun latest(): Int? = withContext(Dispatchers.IO) {
        try {
            val c = URL(API).openConnection() as HttpURLConnection
            c.connectTimeout = 6000
            c.readTimeout = 6000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.inputStream.bufferedReader().use { JSONObject(it.readText()).optString("tag_name").removePrefix("android-").toIntOrNull() }
        } catch (e: Exception) { null }
    }

    fun current(ctx: Context): Int = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode.toInt() } catch (e: Exception) { 0 }

    fun open(ctx: Context) {
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(APK)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
}

data class Af(val x: Float, val y: Float, val lock: Boolean, val t: Long)

private fun hasCamera(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

fun timecode(nanos: Long, fps: Int): String {
    val f = nanos * fps / 1_000_000_000L
    val sec = f / fps
    return "%02d:%02d:%02d:%02d".format(sec / 3600, (sec / 60) % 60, sec % 60, f % fps)
}

/** Where the picture really is on screen: the 16:9 stream fitted, then the chosen aspect inside it. */
fun visibleRect(w: Float, h: Float, a: Float, fr: Float = 16f / 9f): FloatArray {
    val fw: Float
    val fh: Float
    if (w / h > fr) { fh = h; fw = h * fr } else { fw = w; fh = w / fr }
    val vw: Float
    val vh: Float
    if (a >= fr) { vw = fw; vh = fw / a } else { vh = fh; vw = fh * a }
    return floatArrayOf((w - vw) / 2f, (h - vh) / 2f, vw, vh)
}

private fun openGallery(ctx: Context, uri: Uri?) {
    val i = if (uri != null) Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    else Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
    try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
}

@Composable
fun RodajeScreen(engine: CameraEngine, s: Settings, pending: MutableState<String?>) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(hasCamera(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = hasCamera(ctx) }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }

    val panel = remember { mutableStateOf<String?>(null) }
    var settingsTab by remember { mutableStateOf("img") }
    val af = remember { mutableStateOf<Af?>(null) }
    var zoomShown by remember { mutableLongStateOf(0L) }
    val portrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
    val effAspect = if (portrait) s.aspectV else s.aspect
    val pv = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FIT_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }

    LaunchedEffect(s.look, s.mix, s.grain, s.hal, s.vig, effAspect, s.temp, s.tint) {
        engine.processor.params = LookProcessor.Params(Looks.byId(s.look), s.mix, s.grain, s.hal, s.vig, Looks.aspectOf(effAspect), s.wbGains())
        s.save()
        RodajeWidget.refresh(ctx)
    }
    LaunchedEffect(granted, s.front, s.res, s.lens, portrait, engine.dispRot) { if (granted) engine.bind(pv, s) }
    var update by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) { delay(3000); val l = Updater.latest(); if (l != null && l > Updater.current(ctx)) update = l }
    LaunchedEffect(engine.ready, s.fps, s.shutter180, s.iso, s.manualFocus, s.focus, s.stab, s.wb, s.wbLock) { if (engine.ready) engine.applyOptions(s); s.save() }
    LaunchedEffect(pending.value, engine.ready) {
        when (pending.value) {
            null -> {}
            "looks" -> { panel.value = "looks"; pending.value = null }
            "cine" -> { s.aspect = "2.39"; pending.value = null }
            "formato" -> { settingsTab = "fmt"; panel.value = "ajustes"; pending.value = null }
            "zoom1", "zoom3" -> if (engine.ready) { engine.zoomTo(if (pending.value == "zoom3") 3f else 1f); pending.value = null }
            "stop" -> { if (engine.isRecording) engine.stopRecording(); pending.value = null }
            "rec" -> if (engine.ready) { delay(700); if (!engine.isRecording) engine.startRecording(); pending.value = null }
            else -> {
                val id = pending.value?.removePrefix("look:")
                Looks.all.firstOrNull { pending.value?.startsWith("look:") == true && it.id == id }?.let { l -> s.look = l.id; s.grain = l.grain; s.hal = l.hal; s.vig = l.vig }
                pending.value = null
            }
        }
    }
    LaunchedEffect(af.value?.t) {
        val a = af.value ?: return@LaunchedEffect
        if (!a.lock) { delay(2600); if (af.value?.t == a.t) af.value = null }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            AndroidView(factory = { pv }, modifier = Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { o ->
                                if (panel.value != null) panel.value = null
                                else { engine.focus(pv, o.x, o.y, false); af.value = Af(o.x, o.y, false, System.nanoTime()) }
                            },
                            onDoubleTap = { if (panel.value == null) { engine.resetAuto(); af.value = null } },
                            onLongPress = { o ->
                                if (panel.value == null) { engine.focus(pv, o.x, o.y, true); af.value = Af(o.x, o.y, true, System.nanoTime()) }
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoomChange, _ ->
                            if (zoomChange != 1f) { engine.zoomBy(zoomChange); zoomShown = System.nanoTime() }
                            else {
                                val a = af.value
                                if (a != null && abs(pan.y) > abs(pan.x)) { engine.evBy(-pan.y / 40f); af.value = a.copy(t = System.nanoTime()) }
                            }
                        }
                    },
            ) {
                if (s.guides) Guides(Looks.aspectOf(effAspect), portrait)
                af.value?.let { AfBox(it, engine) }
                ZoomPill(engine, zoomShown)
            }
            if (panel.value == null && engine.ready) {
                ZoomPresets(engine, portrait,
                    if (portrait) Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.displayCutout).padding(bottom = 122.dp)
                    else Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.displayCutout).padding(end = 116.dp))
            }
        } else {
            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Rodaje necesita la cámara y el micrófono para grabar.", color = Ink, fontSize = 17.sp)
                Spacer(Modifier.height(16.dp))
                Chip("Dar permisos", null, true) { launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }
            }
        }
        Hud(engine, s, effAspect, portrait, Modifier.align(if (portrait) Alignment.TopCenter else Alignment.TopStart))
        Rail(engine, s, panel, portrait, Modifier.align(if (portrait) Alignment.BottomCenter else Alignment.CenterEnd))
        BackHandler(enabled = panel.value != null) { panel.value = null }
        when (panel.value) {
            "looks" -> SidePanel("Looks", portrait, { panel.value = null }) { LooksList(s) }
            "ajustes" -> SidePanel("Ajustes", portrait, { panel.value = null }) { SettingsBody(engine, s, portrait, settingsTab) }
        }
        ToastView(engine, portrait, Modifier.align(Alignment.TopCenter))
        if (update != null && !engine.isRecording && panel.value == null) {
            UpdateBanner({ Updater.open(ctx) }, { update = null }, if (portrait) Modifier.align(Alignment.BottomCenter).padding(bottom = 176.dp) else Modifier.align(Alignment.BottomStart))
        }
    }
}

@Composable
fun UpdateBanner(onUpdate: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    Row(
        modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(12.dp)
            .clip(RoundedCornerShape(18.dp)).background(Glass).border(1.dp, Lav, RoundedCornerShape(18.dp))
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Hay una versión nueva de Rodaje", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Actualizar", color = Color(0xFF141118), fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Lav).clickable(onClick = onUpdate).padding(horizontal = 16.dp, vertical = 10.dp),
        )
        Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(12.dp)) {
                drawLine(Mute, Offset(0f, 0f), Offset(size.width, size.height), 3f, StrokeCap.Round)
                drawLine(Mute, Offset(size.width, 0f), Offset(0f, size.height), 3f, StrokeCap.Round)
            }
        }
    }
}

@Composable
fun Guides(aspect: Float, portrait: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        val r = visibleRect(size.width, size.height, aspect, if (portrait) 9f / 16f else 16f / 9f)
        val c = Color(0x33FFFFFF)
        for (i in 1..2) {
            val x = r[0] + r[2] * i / 3f
            val y = r[1] + r[3] * i / 3f
            drawLine(c, Offset(x, r[1]), Offset(x, r[1] + r[3]), 1.5f)
            drawLine(c, Offset(r[0], y), Offset(r[0] + r[2], y), 1.5f)
        }
        val cx = r[0] + r[2] / 2f
        val cy = r[1] + r[3] / 2f
        drawLine(c, Offset(cx - 18f, cy), Offset(cx + 18f, cy), 1.5f)
        drawLine(c, Offset(cx, cy - 18f), Offset(cx, cy + 18f), 1.5f)
    }
}

@Composable
fun AfBox(a: Af, engine: CameraEngine) {
    val d = LocalDensity.current
    val half = with(d) { 43.dp.toPx() }
    val col = if (a.lock) Orange else Amber
    Box(Modifier.offset { IntOffset((a.x - half).roundToInt(), (a.y - half).roundToInt()) }.size(86.dp).border(1.5.dp, col, RoundedCornerShape(12.dp)))
    if (a.lock) {
        Text(
            "AE/AF bloqueado", color = Color(0xFF141118), fontSize = 11.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.offset { IntOffset((a.x - half).roundToInt(), (a.y - half - with(d) { 28.dp.toPx() }).roundToInt()) }
                .background(Amber, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
    if (engine.evSupported) {
        val span = max(1, max(abs(engine.evMin), engine.evMax)).toFloat()
        val k = engine.evIdx / span
        val sx = a.x + half + with(d) { 12.dp.toPx() }
        val sy = a.y - with(d) { 12.dp.toPx() } - k * with(d) { 34.dp.toPx() }
        Canvas(Modifier.offset { IntOffset(sx.roundToInt(), sy.roundToInt()) }.size(24.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(col, size.width * 0.18f, c)
            for (i in 0 until 8) {
                val ang = Math.toRadians(i * 45.0)
                val p1 = Offset(c.x + (size.width * 0.3f * Math.cos(ang)).toFloat(), c.y + (size.width * 0.3f * Math.sin(ang)).toFloat())
                val p2 = Offset(c.x + (size.width * 0.44f * Math.cos(ang)).toFloat(), c.y + (size.width * 0.44f * Math.sin(ang)).toFloat())
                drawLine(col, p1, p2, 3f, StrokeCap.Round)
            }
        }
        val ev = engine.evIdx * engine.evStep
        if (abs(ev) > 0.04f) {
            Text(
                (if (ev > 0) "+" else "") + "%.1f".format(ev), color = col, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.offset { IntOffset((sx - with(d) { 2.dp.toPx() }).roundToInt(), (sy - with(d) { 20.dp.toPx() }).roundToInt()) },
            )
        }
    }
}

@Composable
fun BoxScope.ZoomPill(engine: CameraEngine, shown: Long) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(shown) { if (shown != 0L) { visible = true; delay(800); visible = false } }
    if (visible) {
        Text(
            "%.1f×".format(engine.zoom), color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(50)).background(Glass).padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

fun zoomLabel(z: Float): String {
    val r = (z * 10f).roundToInt() / 10f
    return if (abs(r - r.roundToInt()) < 0.01f) "${r.roundToInt()}×" else String.format(java.util.Locale.US, "%.1f×", r)
}

/** 0.6 · 1 · 3 buttons, like the phone's own camera. The active one shows the exact zoom. */
@Composable
fun ZoomPresets(engine: CameraEngine, portrait: Boolean, modifier: Modifier) {
    val presets = engine.zoomPresets()
    if (presets.size < 2) return
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val active = presets.indexOfLast { it <= engine.zoom + 0.02f }.coerceAtLeast(0)
    val chips: @Composable () -> Unit = {
        presets.forEachIndexed { i, p ->
            val on = i == active
            val label = if (on) zoomLabel(engine.zoom) else zoomLabel(p)
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (on) Color(0x33FFFFFF) else Color.Transparent)
                    .clickable { job?.cancel(); job = scope.launch { engine.zoomTo(p) } },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (on) Amber else Ink, fontSize = if (on) 13.sp else 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
    val base = modifier.clip(RoundedCornerShape(50)).background(Glass).border(1.dp, Line, RoundedCornerShape(50)).padding(4.dp)
    if (portrait) Row(base, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { chips() }
    else Column(base, verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) { chips() }
}

@Composable
fun Hud(engine: CameraEngine, s: Settings, aspect: String, portrait: Boolean, modifier: Modifier) {
    val blink = rememberInfiniteTransition(label = "rec").animateFloat(1f, 0.25f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "dot")
    val tnum = TextStyle(fontFeatureSettings = "tnum")
    val wbText = (CameraEngine.WB_HUD[s.wb] ?: "AWB") + if (s.wb == "auto" && s.wbLock) " fijo" else ""
    val items = buildList {
        add("${engine.fpsActual}p · 180°")
        add(Looks.aspectLabel(aspect))
        if (engine.qualityLabel.isNotEmpty()) add(engine.qualityLabel)
        if (engine.lensMm > 0f) add("${(engine.lensMm * engine.zoom).roundToInt()} mm" + when {
            engine.zoom < 1.9f -> ""
            engine.sensorCrop == true -> " · sensor"
            engine.sensorCrop == false -> " · digital"
            else -> ""
        })
    }
    val box = modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(12.dp)
        .clip(RoundedCornerShape(if (portrait) 22.dp else 40.dp)).background(Glass).border(1.dp, Line, RoundedCornerShape(if (portrait) 22.dp else 40.dp))
        .padding(horizontal = 16.dp, vertical = 8.dp)
    val main: @Composable () -> Unit = {
        Box(Modifier.size(10.dp).alpha(if (engine.isRecording) blink.value else 1f).clip(CircleShape).background(if (engine.isRecording) RecRed else Color(0x52FFFFFF)))
        Text(timecode(engine.recNanos, engine.fpsActual), color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, style = tnum)
        Text(if (engine.isRecording) "REC" else "STBY", color = if (engine.isRecording) RecRed else Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
    if (portrait) {
        Column(box, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { main() }
            Text((items + wbText + Looks.byId(s.look).name).joinToString("  ·  "), color = Mute, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = tnum)
        }
    } else {
        Row(box, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            main()
            for (t in items) Text(t, color = Mute, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, style = tnum)
            Text(wbText, color = if (s.wbLock) Amber else Mute, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(Looks.byId(s.look).name, color = Lav, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
fun Rail(engine: CameraEngine, s: Settings, panel: MutableState<String?>, portrait: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    val content: @Composable () -> Unit = {
        val look = Looks.byId(s.look)
        RailButton("Look", onClick = { panel.value = if (panel.value == "looks") null else "looks" }) {
            val pal = Looks.profile(look).palette
            Canvas(Modifier.size(24.dp)) {
                drawArc(Color(pal[3]), 90f, 180f, true)
                drawArc(Color(pal[4]), 270f, 180f, true)
                drawCircle(Color.White, size.width / 2f, style = Stroke(4f))
            }
        }
        RailButton("Ajustes", onClick = { panel.value = if (panel.value == "ajustes") null else "ajustes" }) {
            Canvas(Modifier.size(24.dp)) {
                val w = size.width
                drawLine(Ink, Offset(w * 0.12f, w * 0.3f), Offset(w * 0.88f, w * 0.3f), 3f, StrokeCap.Round)
                drawLine(Ink, Offset(w * 0.12f, w * 0.7f), Offset(w * 0.88f, w * 0.7f), 3f, StrokeCap.Round)
                drawCircle(Color(0xFF141119), w * 0.12f, Offset(w * 0.66f, w * 0.3f))
                drawCircle(Ink, w * 0.12f, Offset(w * 0.66f, w * 0.3f), style = Stroke(3f))
                drawCircle(Color(0xFF141119), w * 0.12f, Offset(w * 0.38f, w * 0.7f))
                drawCircle(Ink, w * 0.12f, Offset(w * 0.38f, w * 0.7f), style = Stroke(3f))
            }
        }
        Box(
            Modifier.padding(4.dp).size(74.dp).clip(CircleShape).border(3.dp, Color(0xEBFFFFFF), CircleShape)
                .background(Color(0x40000000)).clickable { engine.toggleRecording() },
            contentAlignment = Alignment.Center,
        ) {
            if (engine.isRecording) Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(RecRed))
            else Box(Modifier.size(58.dp).clip(CircleShape).background(RecRed))
        }
        RailButton("Galería", onClick = { openGallery(ctx, engine.lastUri) }) {
            Canvas(Modifier.size(24.dp)) {
                val w = size.width
                drawRoundRect(Ink, topLeft = Offset(w * 0.1f, w * 0.2f), size = androidx.compose.ui.geometry.Size(w * 0.8f, w * 0.6f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f, 5f), style = Stroke(3f))
                val path = androidx.compose.ui.graphics.Path().apply { moveTo(w * 0.42f, w * 0.36f); lineTo(w * 0.64f, w * 0.5f); lineTo(w * 0.42f, w * 0.64f); close() }
                drawPath(path, Ink)
            }
        }
        RailButton("Girar", enabled = !engine.isRecording, onClick = { s.front = !s.front }) {
            Canvas(Modifier.size(24.dp)) {
                val w = size.width
                drawArc(Ink, 200f, 140f, false, topLeft = Offset(w * 0.15f, w * 0.15f), size = androidx.compose.ui.geometry.Size(w * 0.7f, w * 0.7f), style = Stroke(3f, cap = StrokeCap.Round))
                drawArc(Ink, 20f, 140f, false, topLeft = Offset(w * 0.15f, w * 0.15f), size = androidx.compose.ui.geometry.Size(w * 0.7f, w * 0.7f), style = Stroke(3f, cap = StrokeCap.Round))
                drawLine(Ink, Offset(w * 0.78f, w * 0.18f), Offset(w * 0.8f, w * 0.38f), 3f, StrokeCap.Round)
                drawLine(Ink, Offset(w * 0.22f, w * 0.82f), Offset(w * 0.2f, w * 0.62f), 3f, StrokeCap.Round)
            }
        }
    }
    val base = modifier.windowInsetsPadding(WindowInsets.displayCutout)
        .padding(if (portrait) PaddingValues(bottom = 16.dp) else PaddingValues(end = 12.dp))
        .clip(RoundedCornerShape(40.dp)).background(Glass).border(1.dp, Line, RoundedCornerShape(40.dp))
    if (portrait) {
        Row(base.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) { content() }
    } else {
        Column(base.padding(vertical = 8.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
    }
}

@Composable
fun RailButton(label: String, enabled: Boolean = true, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Column(
        Modifier.width(58.dp).clip(RoundedCornerShape(18.dp)).clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.4f).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon()
        Text(label, color = Mute, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun BoxScope.SidePanel(title: String, portrait: Boolean, onClose: () -> Unit, content: @Composable () -> Unit) {
    val place = if (portrait) Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.displayCutout)
        .padding(start = 10.dp, end = 10.dp, bottom = 112.dp).fillMaxWidth().fillMaxHeight(0.58f)
    else Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.displayCutout)
        .padding(end = 96.dp, top = 12.dp, bottom = 12.dp).fillMaxHeight().width(380.dp)
    Column(
        place
            .clip(RoundedCornerShape(26.dp)).background(Panel).border(1.dp, Line, RoundedCornerShape(26.dp))
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(16.dp)) {
                    drawLine(Ink, Offset(0f, 0f), Offset(size.width, size.height), 3f, StrokeCap.Round)
                    drawLine(Ink, Offset(size.width, 0f), Offset(0f, size.height), 3f, StrokeCap.Round)
                }
            }
        }
        content()
    }
}

@Composable
fun LooksList(s: Settings) {
    val groups = Looks.all.groupBy { it.group }
    LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (g in listOf(0, 1)) {
            if (g == 1) item { Text("Inspirados en películas", color = Mute, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp, start = 4.dp)) }
            items(groups[g] ?: emptyList(), key = { it.id }) { l ->
                LookRow(l, l.id == s.look) { s.look = l.id; s.grain = l.grain; s.hal = l.hal; s.vig = l.vig }
            }
        }
    }
}

@Composable
fun LookRow(l: Look, on: Boolean, onClick: () -> Unit) {
    val p = Looks.profile(l)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (on) Lav.copy(alpha = 0.17f) else Color(0x0FFFFFFF))
            .border(1.dp, if (on) Lav else Color.Transparent, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.width(90.dp).clip(RoundedCornerShape(10.dp))) {
            for (row in 0..1) Row {
                for (col in 0..2) Box(Modifier.weight(1f).height(24.dp).background(Color(p.palette[row * 3 + col])))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(l.name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(p.text, color = Mute, fontSize = 12.5.sp, lineHeight = 16.sp)
            Text("Ideal para: " + l.use, color = Ink.copy(alpha = 0.8f), fontSize = 12.5.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun SettingsBody(engine: CameraEngine, s: Settings, portrait: Boolean, startTab: String = "img") {
    var tab by remember { mutableStateOf(startTab) }
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((k, t) in listOf("img" to "Imagen", "fmt" to "Formato")) {
            Text(
                t, color = if (tab == k) Color(0xFF141118) else Mute, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (tab == k) Ink else Color.Transparent).clickable { tab = k }.padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 18.dp)) {
        if (tab == "img") ImageTab(engine, s) else FormatTab(engine, s, portrait)
    }
}

@Composable
fun Label(t: String) = Text(t, color = Mute, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))

@Composable
fun Fine(t: String) = Text(t, color = Mute, fontSize = 12.5.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 10.dp))

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageTab(engine: CameraEngine, s: Settings) {
    Label("Look")
    SliderRow("Intensidad del look", s.mix, 0f..1f, "${(s.mix * 100).roundToInt()}%") { s.mix = it }
    SliderRow("Grano de película", s.grain, 0f..1f, "${(s.grain * 100).roundToInt()}%") { s.grain = it }
    SliderRow("Halación", s.hal, 0f..1f, "${(s.hal * 100).roundToInt()}%") { s.hal = it }
    SliderRow("Viñeta", s.vig, 0f..1f, "${(s.vig * 100).roundToInt()}%") { s.vig = it }
    Label("Balance de blancos")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (k in listOf("auto") + engine.wbModes) {
            val lab = CameraEngine.WB_LABELS[k] ?: Pair(k, "")
            Chip(lab.first, lab.second, s.wb == k) { s.wb = k; if (k != "auto") s.wbLock = false }
        }
        if (engine.wbLockOk && s.wb == "auto") Chip("Bloquear balance", "Fija el color actual", s.wbLock) { s.wbLock = !s.wbLock }
    }
    SliderRow("Temperatura", s.temp, -1f..1f, if (s.temp > 0.01f) "Cálido ${(s.temp * 100).roundToInt()}" else if (s.temp < -0.01f) "Frío ${(-s.temp * 100).roundToInt()}" else "Neutro") { s.temp = it }
    SliderRow("Tinte", s.tint, -1f..1f, if (s.tint > 0.01f) "Magenta ${(s.tint * 100).roundToInt()}" else if (s.tint < -0.01f) "Verde ${(-s.tint * 100).roundToInt()}" else "Neutro") { s.tint = it }
    if (abs(s.temp) > 0.01f || abs(s.tint) > 0.01f) Chip("Volver a neutro", null, false) { s.temp = 0f; s.tint = 0f }
    Fine("En automático el teléfono corrige el color solo. Si la luz va a cambiar durante la toma, bloquéalo antes de grabar para que el color no salte. Temperatura y tinte afinan el resultado en cualquier modo.")
    Label("Cámara")
    if (!s.front && engine.lenses.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
            for (l in engine.lenses) Chip(if (l.mm > 0) "${l.mm} mm" else "Lente ${l.id}", l.label, l.id == engine.lensId, enabled = !engine.isRecording) { s.lens = l.id }
        }
    }
    if (engine.evSupported) {
        val ev = engine.evIdx * engine.evStep
        SliderRow("Exposición", engine.evIdx.toFloat(), engine.evMin.toFloat()..engine.evMax.toFloat(), (if (ev > 0) "+" else "") + "%.1f EV".format(ev)) { engine.changeEv(it.roundToInt()) }
    }
    if (engine.zoomMax > engine.zoomMin) SliderRow("Zoom", engine.zoom, engine.zoomMin..engine.zoomMax, "%.1f×".format(engine.zoom)) { engine.changeZoom(it) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
        if (engine.manualSensor) Chip("Obturación 180°", "1/${engine.fpsActual * 2} s, movimiento de cine", s.shutter180) { s.shutter180 = !s.shutter180 }
        if (engine.minFocus > 0f) Chip("Enfoque manual", "Para hacer foco a mano", s.manualFocus) { s.manualFocus = !s.manualFocus }
        if (engine.stabKind.isNotEmpty()) Chip("Estabilización", engine.stabKind, s.stab) { s.stab = !s.stab }
        if (engine.hasFlash) Chip("Linterna", null, engine.torch) { engine.setTorchOn(!engine.torch) }
        Chip("Guías de tercios", null, s.guides) { s.guides = !s.guides }
    }
    if (s.shutter180 && engine.manualSensor) SliderRow("ISO", s.iso.toFloat(), engine.isoMin.toFloat()..engine.isoMax.toFloat(), "${s.iso}") { s.iso = it.roundToInt() }
    if (s.manualFocus && engine.minFocus > 0f) {
        val dist = if (s.focus < 0.01f) "Infinito" else "%.2f m".format(1f / (s.focus * engine.minFocus))
        SliderRow("Distancia de foco", s.focus, 0f..1f, dist) { s.focus = it }
    }
    if (engine.stabKind.isEmpty() && engine.ready) Fine("Esta cámara no ofrece estabilización a otras apps.")
    if (engine.stabKind == "Digital del teléfono" && s.stab) Fine("La estabilización digital recorta un poco los bordes de la imagen.")
    Fine("El número en mm de arriba es la distancia focal equivalente: alrededor de 24 a 28 mm es el lente principal, menos de 20 mm es gran angular. En 2.39:1 ves todo el ancho del sensor con menos alto, por eso se siente más abierto que el video normal.")
    Fine("Toca la imagen para enfocar y medir la luz, desliza hacia arriba o abajo para la exposición, mantén presionado para bloquear, doble toque para volver a automático y pellizca para el zoom. El lente del teléfono tiene apertura fija.")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FormatTab(engine: CameraEngine, s: Settings, portrait: Boolean) {
    Label("Orientación")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Automática", "Vertical o horizontal según el teléfono", !s.orientLock, enabled = !engine.isRecording) { s.orientLock = false; engine.setOrientationLock(false) }
        Chip("Siempre horizontal", "Aunque el teléfono esté vertical", s.orientLock, enabled = !engine.isRecording) { s.orientLock = true; engine.setOrientationLock(true) }
    }
    if (portrait) {
        Label("Aspecto vertical")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("9:16", "Completo · Reels y TikTok", s.aspectV == "9:16") { s.aspectV = "9:16" }
            Chip("4:5", "Feed de Instagram", s.aspectV == "4:5") { s.aspectV = "4:5" }
        }
    } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 14.dp)) {
        for ((k, t, sub) in listOf(Triple("2.39", "2.39:1", "Anamórfico"), Triple("1.85", "1.85:1", "Cine"), Triple("1.66", "1.66:1", "Europeo"), Triple("16:9", "16:9", "HD"), Triple("1.37", "1.37:1", "Académico"))) {
            Chip(t, sub, s.aspect == k, enabled = true) { s.aspect = k }
        }
    }
    Label("Cuadros por segundo")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((k, sub) in listOf(24 to "Cine", 25 to "TV", 30 to "Video")) Chip("${k}p", sub, s.fps == k, enabled = !engine.isRecording) { s.fps = k }
    }
    if (engine.ready && engine.fpsActual != s.fps) Fine("Tu cámara no ofrece ${s.fps} cuadros exactos; graba a ${engine.fpsActual}.")
    Label("Resolución")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("4K", "Máxima calidad", s.res == "4k", enabled = !engine.isRecording) { s.res = "4k" }
        Chip("1080p", "Más liviano", s.res == "1080", enabled = !engine.isRecording) { s.res = "1080" }
    }
    Fine("Graba MP4 con sonido directo en el álbum Cámara de tu galería${if (engine.qualityLabel.isNotEmpty()) " · " + engine.qualityLabel else ""}. En vertical graba en 9:16 con todo el sensor. En 4:5 y en los formatos de cine, las barras negras quedan dentro del video. La orientación se fija al apretar REC.")
    if (!engine.effectOn) Fine("Esta cámara no permite aplicar looks en vivo; graba con el color del teléfono.")
    Label("Versión")
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Rodaje ${Updater.current(ctx)}", color = Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Chip(if (checking) "Buscando…" else "Buscar actualización", null, false, enabled = !checking) {
            checking = true
            scope.launch {
                val l = Updater.latest()
                checking = false
                when {
                    l == null -> engine.post("No se pudo revisar; ¿hay internet?")
                    l > Updater.current(ctx) -> Updater.open(ctx)
                    else -> engine.post("Ya tienes la última versión")
                }
            }
        }
    }
}

@Composable
fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, text: String, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(text, color = Mute, fontSize = 14.sp)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Lav, inactiveTrackColor = Color(0x33FFFFFF)),
        )
    }
}

@Composable
fun Chip(title: String, sub: String?, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(14.dp))
            .background(if (on) Lav.copy(alpha = 0.22f) else Color(0x14FFFFFF))
            .border(1.dp, if (on) Lav else Line, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (sub != null) Text(sub, color = Mute, fontSize = 12.sp)
    }
}

@Composable
fun ToastView(engine: CameraEngine, portrait: Boolean, modifier: Modifier) {
    val m = engine.message
    LaunchedEffect(engine.msgId) { if (engine.message != null) { delay(2600); engine.message = null } }
    if (m != null) {
        Text(
            m, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(top = if (portrait) 96.dp else 64.dp)
                .clip(RoundedCornerShape(16.dp)).background(Glass).border(1.dp, Line, RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}
