package cl.kintun.rodaje

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** A cinema look: a color function baked into a 3D LUT, plus its default film texture. */
class Look(
    val id: String,
    val name: String,
    val desc: String,
    val use: String,
    val group: Int,
    val grain: Float,
    val hal: Float,
    val vig: Float,
    val weave: Boolean = false,
    /** Soft diffusion glow that leaks out of the bright areas (0 = none). */
    val glow: Float = 0f,
    /** Brightness where highlights start to glow and halate. */
    val knee: Float = 0.55f,
    val f: (FloatArray) -> FloatArray,
)

private fun f3(a: Float, b: Float, c: Float) = floatArrayOf(a, b, c)
private fun cl(x: Float) = if (x < 0f) 0f else if (x > 1f) 1f else x
private fun mx(a: Float, b: Float, t: Float) = a + (b - a) * t
fun lum(c: FloatArray) = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
private fun sig(x0: Float, k: Float): Float {
    val x = cl(x0)
    val a = x.pow(k)
    val b = (1f - x).pow(k)
    return if (a + b == 0f) 0f else a / (a + b)
}
private fun curve(c: FloatArray, k: Float) = FloatArray(3) { sig(c[it], k) }
private fun sat(c: FloatArray, s: Float): FloatArray {
    val l = lum(c)
    return FloatArray(3) { l + (c[it] - l) * s }
}
private fun split(c: FloatArray, sh: FloatArray, hi: FloatArray): FloatArray {
    val l = cl(lum(c))
    val ws = (1f - l) * (1f - l)
    val wh = l * l
    return FloatArray(3) { c[it] + sh[it] * ws + hi[it] * wh }
}
private fun fade(c: FloatArray, lo: Float, hi: Float) = FloatArray(3) { lo + cl(c[it]) * (hi - lo) }
private fun lgg(c: FloatArray, lift: FloatArray, gam: FloatArray, gain: FloatArray) =
    FloatArray(3) { cl(gain[it] * (c[it] + lift[it] * (1f - c[it]))).pow(1f / gam[it]) }

object Looks {
    val all: List<Look> = listOf(
        Look("natural", "Natural", "Rec.709 limpio", "Todo uso, piel real", 0, 0f, 0f, 0.1f) { sat(curve(it, 1.08f), 1.05f) },
        Look("kodak", "Kodak 2383", "Copia de cine cálida", "Drama, atardeceres y retratos", 0, 0.22f, 0.28f, 0.3f) { c0 ->
            var c = lgg(c0, f3(-0.01f, 0f, 0.02f), f3(1f, 1f, 1f), f3(1.04f, 1f, 0.92f))
            c = split(c, f3(-0.02f, 0.03f, 0.045f), f3(0.06f, 0.02f, -0.05f))
            c = curve(c, 1.35f); c = sat(c, 1.08f)
            fade(c, 0.015f, 0.985f)
        },
        Look("block", "Blockbuster", "Teal & orange", "Acción y ciudad de noche", 0, 0.12f, 0.2f, 0.25f) { c0 ->
            val l = lum(c0)
            val w = c0[0] - c0[2]
            val o = f3(l * 1.32f, l * 0.93f, l * 0.6f)
            val t = f3(l * 0.6f, l * 1.05f, l * 1.2f)
            val wa = cl(w * 1.8f) * 0.55f
            val ca = cl(-w * 1.8f) * 0.6f
            var c = FloatArray(3) { c0[it] + (o[it] - c0[it]) * wa + (t[it] - c0[it]) * ca }
            c = split(c, f3(-0.06f, 0.02f, 0.07f), f3(0.07f, 0.02f, -0.06f))
            c = curve(c, 1.3f)
            sat(c, 1.12f)
        },
        Look("brillando", "Brillando", "Azul profundo, piel cálida y brillo que se escapa de las luces", "Retratos, atardeceres, videoclips y sueños", 0, 0.26f, 0.06f, 0.32f, glow = 0.45f, knee = 0.5f) { c0 ->
            val l = lum(c0)
            val w = c0[0] - c0[2]
            val o = f3(l * 1.22f, l * 0.95f, l * 0.72f)
            val t = f3(l * 0.62f, l * 1f, l * 1.25f)
            val wa = cl(w * 1.6f) * 0.4f
            val ca = cl(-w * 1.6f) * 0.55f
            var c = FloatArray(3) { c0[it] + (o[it] - c0[it]) * wa + (t[it] - c0[it]) * ca }
            c = lgg(c, f3(0.03f, 0.05f, 0.1f), f3(0.88f, 0.9f, 0.95f), f3(1f, 0.98f, 0.93f))
            c = split(c, f3(-0.04f, 0f, 0.05f), f3(0.03f, 0.012f, -0.025f))
            c = curve(c, 1.25f)
            c = sat(c, 1.12f)
            fade(c, 0.03f, 0.8f)
        },
        Look("eterna", "Eterna", "Suave y desaturado", "Documental y días nublados", 0, 0.18f, 0.12f, 0.2f) { c0 ->
            var c = sat(c0, 0.72f)
            c = split(c, f3(-0.01f, 0.03f, 0.02f), f3(0.03f, 0.02f, -0.01f))
            c = curve(c, 0.96f)
            fade(c, 0.05f, 0.96f)
        },
        Look("bleach", "Bleach bypass", "Plata, duro y frío", "Thriller, industrial y guerra", 0, 0.3f, 0.05f, 0.4f) { c0 ->
            val l = lum(c0)
            var c = FloatArray(3) { mx(c0[it], l, 0.55f) }
            c = curve(c, 1.6f)
            split(c, f3(0f, 0.01f, 0.03f), f3(0.01f, 0.01f, 0f))
        },
        Look("sur", "Sur", "Lluvia y bosque frío", "Bosque, lluvia y paisajes del sur", 0, 0.2f, 0.1f, 0.38f) { c0 ->
            val l = lum(c0)
            val w = cl((c0[0] - c0[2]) * 1.5f)
            var c = FloatArray(3) { mx(c0[it], l, w * 0.45f) }
            c = lgg(c, f3(-0.005f, 0.01f, 0.02f), f3(1f, 1.04f, 1.06f), f3(0.94f, 1f, 1.02f))
            c = split(c, f3(-0.03f, 0.02f, 0.05f), f3(-0.02f, 0.02f, 0.03f))
            c = curve(c, 1.25f); c = sat(c, 0.9f)
            fade(c, 0.02f, 0.97f)
        },
        Look("s8", "Super 8", "Lavanda y naranjo", "Recuerdos, viajes y videoclips", 0, 0.6f, 0.4f, 0.55f, weave = true) { c0 ->
            var c = split(c0, f3(0.07f, -0.02f, 0.1f), f3(0.1f, 0.03f, -0.08f))
            c = curve(c, 1.2f); c = sat(c, 1.12f)
            fade(c, 0.07f, 0.95f)
        },
        Look("noir", "Noir", "B/N con filtro rojo", "Retratos y misterio", 0, 0.38f, 0.12f, 0.45f) { c0 ->
            val l = sig(c0[0] * 0.6f + c0[1] * 0.35f + c0[2] * 0.05f, 1.55f)
            f3(l, l, l)
        },
        Look("gold", "Hora dorada", "Cálido y luminoso", "Sol bajo, bodas y lifestyle", 0, 0.15f, 0.35f, 0.3f) { c0 ->
            var c = lgg(c0, f3(0.01f, 0f, -0.01f), f3(1.05f, 1f, 0.95f), f3(1.06f, 1f, 0.86f))
            c = curve(c, 1.15f); c = sat(c, 1.15f)
            fade(c, 0.02f, 0.99f)
        },
        Look("nosf", "Nosferatu", "Luz de luna casi monocroma", "Noche, velas y horror gótico", 1, 0.3f, 0.14f, 0.5f) { c0 ->
            val l = lum(c0)
            val w = cl((c0[0] - c0[2]) * 2f) * cl((l - 0.55f) * 3f)
            var c = FloatArray(3) { mx(l, c0[it], 0.16f + w * 0.4f) }
            c = split(c, f3(-0.035f, 0.012f, 0.035f), f3(-0.015f, 0.015f, 0.03f))
            val k = f3(0.93f, 1f, 1.04f)
            c = FloatArray(3) { c[it] * k[it] }
            c = curve(c, 1.32f)
            fade(c, 0f, 0.93f)
        },
        Look("werw", "Werwulf", "Ortocromático: piel oscura, sombras de tinta", "Horror medieval, bosque y luna llena", 1, 0.55f, 0.08f, 0.52f) { c0 ->
            val l = max(lum(c0), 0.02f)
            val o = 0.08f * c0[0] + 0.47f * c0[1] + 0.45f * c0[2]
            var x = FloatArray(3) { mx(o, c0[it] * o / l, 0.3f) }
            x = split(x, f3(0.004f, 0.006f, 0f), f3(0.025f, 0.02f, -0.005f))
            x = FloatArray(3) { cl(x[it]).pow(1.22f) }
            x = curve(x, 1.18f)
            fade(x, 0f, 0.95f)
        },
        Look("sinn", "Pecadores", "Película 65 mm cálida, negros polvorientos", "Atardecer, música en vivo y retratos", 1, 0.24f, 0.3f, 0.32f) { c0 ->
            var c = lgg(c0, f3(0.025f, 0.014f, 0f), f3(1f, 1f, 0.97f), f3(1.07f, 1f, 0.84f))
            c = split(c, f3(-0.01f, 0.02f, 0.03f), f3(0.07f, 0.035f, -0.05f))
            val l = lum(c)
            val w = cl((c[0] - c[2]) * 1.6f)
            val tgt = f3(l * 1.18f, l * 0.92f, l * 0.7f)
            c = FloatArray(3) { c[it] + (tgt[it] - c[it]) * w * 0.25f }
            c = curve(c, 1.3f); c = sat(c, 1.16f); c = fade(c, 0.06f, 0.975f)
            f3(c[0] + 0.01f, c[1] + 0.005f, c[2])
        },
        Look("matrix", "Matrix", "Verde digital y contraste duro", "Ciudad, oficinas y ciencia ficción", 1, 0.12f, 0.1f, 0.35f) { c0 ->
            val l = lum(c0)
            val k = f3(0.86f, 1.06f, 0.84f)
            var c = FloatArray(3) { mx(l, c0[it], 0.55f) * k[it] }
            c = split(c, f3(-0.02f, 0.02f, 0f), f3(-0.01f, 0.03f, -0.03f))
            c = curve(c, 1.45f)
            fade(c, 0f, 0.97f)
        },
        Look("fight", "Club de la Pelea", "Verde fluorescente, piel pálida, negros sucios", "Bares, sótanos, baños y noche urbana", 1, 0.36f, 0.06f, 0.44f) { c0 ->
            val l = lum(c0)
            val k = f3(0.97f, 1f, 0.92f)
            var c = FloatArray(3) { mx(c0[it], l, 0.5f) * k[it] }
            c = split(c, f3(-0.018f, 0.006f, 0.012f), f3(-0.004f, 0.022f, -0.018f))
            c = lgg(c, f3(-0.012f, -0.005f, -0.006f), f3(1f, 1f, 1f), f3(1.02f, 1.03f, 0.99f))
            c = curve(c, 1.62f)
            fade(c, 0.008f, 0.95f)
        },
        Look("elclub", "El Club", "Bruma lechosa azul gris, negros levantados", "Costa nublada, crepúsculo y luz natural", 1, 0.3f, 0.16f, 0.45f) { c0 ->
            val l = lum(c0)
            var c = FloatArray(3) { mx(c0[it], l, 0.48f) }
            c = lgg(c, f3(0.03f, 0.045f, 0.07f), f3(1f, 1.02f, 1.05f), f3(0.94f, 0.97f, 0.99f))
            c = split(c, f3(-0.012f, 0.008f, 0.03f), f3(0.012f, 0.01f, -0.004f))
            c = curve(c, 0.92f)
            fade(c, 0.055f, 0.88f)
        },
        Look("wotw", "Guerra de los Mundos", "Bleach bypass azul acero, luces quemadas", "Caos, tormenta, ruinas y ciencia ficción", 1, 0.42f, 0.24f, 0.38f) { c0 ->
            val l = lum(c0)
            var c = FloatArray(3) { mx(c0[it], l, 0.66f) }
            c = lgg(c, f3(-0.02f, -0.015f, -0.005f), f3(1f, 1f, 1.03f), f3(1.08f, 1.1f, 1.16f))
            c = split(c, f3(-0.02f, 0f, 0.03f), f3(-0.012f, 0.004f, 0.02f))
            c = curve(c, 1.8f)
            fade(c, 0f, 0.99f)
        },
    )

    fun byId(id: String): Look = all.firstOrNull { it.id == id } ?: all[1]

    /** 3D LUT, red fastest, as RGBA floats. */
    fun bake(l: Look, n: Int = 33): FloatArray {
        val d = FloatArray(n * n * n * 4)
        var k = 0
        val s = (n - 1).toFloat()
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val o = l.f(f3(r / s, g / s, b / s))
            d[k++] = cl(o[0]); d[k++] = cl(o[1]); d[k++] = cl(o[2]); d[k++] = 1f
        }
        return d
    }

    class Profile(val palette: List<Int>, val text: String)

    private val cache = HashMap<String, Profile>()
    private val refs = listOf(
        f3(0.1f, 0.1f, 0.1f), f3(0.45f, 0.45f, 0.45f), f3(0.85f, 0.85f, 0.85f),
        f3(0.86f, 0.62f, 0.5f), f3(0.42f, 0.6f, 0.86f), f3(0.32f, 0.52f, 0.28f),
    )

    /** Palette (shadows, mids, highlights / skin, sky, green) and a one-line description, computed from the LUT itself. */
    fun profile(l: Look): Profile = cache.getOrPut(l.id) {
        val out = refs.map { r -> l.f(r.copyOf()).map { cl(it) } }
        val pal = out.map { c -> (0xFF shl 24) or ((c[0] * 255).roundToInt() shl 16) or ((c[1] * 255).roundToInt() shl 8) or (c[2] * 255).roundToInt() }
        fun chroma(c: List<Float>) = (c.maxOrNull() ?: 0f) - (c.minOrNull() ?: 0f)
        val con = (lum(l.f(f3(0.75f, 0.75f, 0.75f))) - lum(l.f(f3(0.25f, 0.25f, 0.25f)))) / 0.5f
        val sat = (3..5).map { chroma(out[it]) / max(0.001f, chroma(refs[it].toList())) }.average().toFloat()
        val g = l.f(f3(0.5f, 0.5f, 0.5f))
        val t = g[0] - g[2]
        val parts = listOf(
            if (con < 0.92f) "Contraste bajo" else if (con < 1.12f) "Contraste medio" else "Contraste alto",
            if (sat < 0.08f) "Blanco y negro" else if (sat < 0.8f) "Saturación baja" else if (sat < 1.12f) "Saturación media" else "Saturación alta",
            if (g[1] - (g[0] + g[2]) / 2f > 0.06f) "Verdoso" else if (t > 0.025f) "Cálido" else if (t < -0.025f) "Frío" else if (g[1] - (g[0] + g[2]) / 2f > 0.03f) "Verdoso" else "Neutro",
            if (l.grain <= 0f) "Sin grano" else if (l.grain < 0.2f) "Grano fino" else if (l.grain < 0.4f) "Grano medio" else "Grano marcado",
        ) + if (l.glow > 0f) listOf("Brillo difuso") else emptyList()
        Profile(pal, parts.joinToString(" · "))
    }

    fun aspectOf(a: String): Float = when (a) {
        "2.39" -> 2.39f
        "1.85" -> 1.85f
        "1.66" -> 1.66f
        "1.37" -> 1.37f
        "9:16" -> 9f / 16f
        "4:5" -> 0.8f
        else -> 16f / 9f
    }

    fun aspectLabel(a: String) = if (a.contains(':')) a else "$a:1"

    @Suppress("unused")
    private fun unusedMin(a: Float, b: Float) = min(a, b)
}
