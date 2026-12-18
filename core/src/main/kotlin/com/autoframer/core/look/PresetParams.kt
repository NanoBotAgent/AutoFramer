package com.autoframer.core.look

import kotlin.math.exp
import kotlin.math.pow

/**
 * Deterministic grading parameters for one look. Every field is serialized and
 * every image transformation derives from these numbers — no randomness, no
 * device-dependent tuning.
 *
 * @param exposure     stops-like gain: 1.0 + exposure (−0.5..0.5 typical)
 * @param contrast     S-curve strength around 0.5 pivot (0 = neutral)
 * @param saturation   −1..1 around luminance
 * @param temperature  warm(+) / cool(−) R/B channel balance
 * @param tint         green(−) / magenta(+)
 * @param shadowLift   lifts shadows (moody look), 0..0.5
 * @param highlightRolloff soft-knee compressing highlights near 1.0
 * @param blackPoint   crushed black floor for editorial looks, 0..0.2
 * @param grainStrength deterministic film grain strength 0..1
 * @param sharpening   unsharp-mask strength for full-res export 0..1
 */
data class PresetParams(
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val shadowLift: Float = 0f,
    val highlightRolloff: Float = 0f,
    val blackPoint: Float = 0f,
    val grainStrength: Float = 0f,
    val sharpening: Float = 0f,
) {
    init {
        require(exposure in -1f..1f) { "exposure out of range" }
        require(contrast in -0.5f..0.5f) { "contrast out of range" }
        require(saturation in -1f..1f) { "saturation out of range" }
        require(temperature in -1f..1f) { "temperature out of range" }
        require(tint in -1f..1f) { "tint out of range" }
        require(shadowLift in 0f..0.5f) { "shadowLift out of range" }
        require(highlightRolloff in 0f..1f) { "highlightRolloff out of range" }
        require(blackPoint in 0f..0.2f) { "blackPoint out of range" }
        require(grainStrength in 0f..1f) { "grainStrength out of range" }
        require(sharpening in 0f..1f) { "sharpening out of range" }
    }

    /** Stable serialization: fixed field order, fixed decimal formatting. */
    fun encode(): String {
        fun f(v: Float) = String.format(java.util.Locale.US, "%.4f", v)
        return listOf(
            "exposure=" + f(exposure),
            "contrast=" + f(contrast),
            "saturation=" + f(saturation),
            "temperature=" + f(temperature),
            "tint=" + f(tint),
            "shadowLift=" + f(shadowLift),
            "highlightRolloff=" + f(highlightRolloff),
            "blackPoint=" + f(blackPoint),
            "grainStrength=" + f(grainStrength),
            "sharpening=" + f(sharpening),
        ).joinToString(";")
    }

    companion object {
        /** Inverse of [encode]; throws on malformed input. */
        fun decode(text: String): PresetParams {
            val parts = text.split(";").map { it.trim() }.filter { it.isNotEmpty() }
            val map = parts.associate {
                val kv = it.split("=", limit = 2)
                if (kv.size != 2) throw IllegalArgumentException("bad preset field: \"$it\"")
                kv[0] to kv[1]
            }
            fun g(name: String, default: Float): Float {
                val v = map[name] ?: return default
                return v.toFloatOrNull() ?: throw IllegalArgumentException("bad value for $name: \"$v\"")
            }
            val known = setOf(
                "exposure", "contrast", "saturation", "temperature", "tint",
                "shadowLift", "highlightRolloff", "blackPoint", "grainStrength", "sharpening",
            )
            map.keys.firstOrNull { it !in known }?.let {
                throw IllegalArgumentException("unknown preset field: \"$it\"")
            }
            return PresetParams(
                exposure = g("exposure", 0f),
                contrast = g("contrast", 0f),
                saturation = g("saturation", 0f),
                temperature = g("temperature", 0f),
                tint = g("tint", 0f),
                shadowLift = g("shadowLift", 0f),
                highlightRolloff = g("highlightRolloff", 0f),
                blackPoint = g("blackPoint", 0f),
                grainStrength = g("grainStrength", 0f),
                sharpening = g("sharpening", 0f),
            )
        }

        /** Single color through the tone pipeline (order documented in code). */
        fun apply(rIn: Float, gIn: Float, bIn: Float, p: PresetParams): Triple<Float, Float, Float> {
            fun clamp01(v: Float) = v.coerceIn(0f, 1f)

            // 1. black point (crush floor)
            fun bp(v: Float) = ((v - p.blackPoint) / (1f - p.blackPoint)).coerceIn(0f, 1f)
            var r = bp(rIn); var g = bp(gIn); var b = bp(bIn)

            // 2. exposure gain
            val gain = 1f + p.exposure
            r = clamp01(r * gain); g = clamp01(g * gain); b = clamp01(b * gain)

            // 3. white balance: temperature (R warm / B cool), tint (magenta+)
            r = clamp01(r * (1f + p.temperature * 0.5f))
            b = clamp01(b * (1f - p.temperature * 0.5f))
            g = clamp01(g * (1f - p.tint * 0.4f))
            r = clamp01(r * (1f + p.tint * 0.2f))
            b = clamp01(b * (1f + p.tint * 0.2f))

            // 4. contrast around 0.5 pivot (S-shaped via smoothstep blend)
            val c = 1f + p.contrast * 2f
            fun contrast(v: Float): Float {
                val lin = 0.5f + (v - 0.5f) * c
                // S-curve approximation blended with linear by contrast amount
                val s = 3f * v * v - 2f * v * v * v // smoothstep of input
                val curve = 0.5f + (s - 0.5f) * c
                val a = (p.contrast * 2f).coerceIn(0f, 1f)
                return clamp01(lin * (1f - a) + curve * a)
            }
            r = contrast(r); g = contrast(g); b = contrast(b)

            // 5. highlight rolloff (soft knee above 0.7)
            if (p.highlightRolloff > 0f) {
                fun knee(v: Float): Float {
                    if (v <= 0.7f) return v
                    val excess = (v - 0.7f) / 0.3f
                    val rolled = 0.7f + 0.3f * (1f - exp(-excess * (1f + p.highlightRolloff * 3f)) /
                        (1f + p.highlightRolloff * 2f))
                    return clamp01(v * (1f - p.highlightRolloff) + rolled * p.highlightRolloff)
                }
                r = knee(r); g = knee(g); b = knee(b)
            }

            // 6. saturation around Rec.709 luminance
            val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val s = 1f + p.saturation
            r = clamp01(lum + (r - lum) * s)
            g = clamp01(lum + (g - lum) * s)
            b = clamp01(lum + (b - lum) * s)

            // 7. shadow lift with slight warm/cool bias toward violet for DUSK
            if (p.shadowLift > 0f) {
                val lift = p.shadowLift
                fun liftC(v: Float, bias: Float): Float {
                    val w = (1f - v).pow(2f)
                    return clamp01(v + lift * w * (1f + bias))
                }
                r = liftC(r, 0.15f)
                g = liftC(g, 0.0f)
                b = liftC(b, 0.35f)
            }
            return Triple(r, g, b)
        }
    }
}
