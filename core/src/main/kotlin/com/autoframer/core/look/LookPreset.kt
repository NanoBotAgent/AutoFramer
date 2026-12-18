package com.autoframer.core.look

/**
 * The four shipped looks. Deterministic by construction: all numbers are fixed,
 * and the same params produce the same LUT on every device (CPU and GPU paths
 * share this single source of truth).
 */
enum class LookPreset(
    val id: String,
    val label: String,
    val description: String,
    val params: PresetParams,
) {
    CLEAN(
        "clean", "CLEAN", "Neutral-crisp, natural WB, gentle S-contrast, clean highlights",
        PresetParams(
            exposure = 0.00f, contrast = 0.06f, saturation = 0.02f, temperature = 0.00f,
            tint = 0.00f, shadowLift = 0.00f, highlightRolloff = 0.15f, blackPoint = 0.00f,
            grainStrength = 0.00f, sharpening = 0.35f,
        ),
    ),
    HARBOR(
        "harbor", "HARBOR", "Cool coastal shadows, cyan-slate highlights, restrained color",
        PresetParams(
            exposure = -0.03f, contrast = 0.10f, saturation = -0.06f, temperature = -0.12f,
            tint = -0.03f, shadowLift = 0.04f, highlightRolloff = 0.20f, blackPoint = 0.01f,
            grainStrength = 0.05f, sharpening = 0.25f,
        ),
    ),
    DUSK(
        "dusk", "DUSK", "Warm-violet midtones, lifted moody shadows, soft contrast",
        PresetParams(
            exposure = 0.05f, contrast = 0.02f, saturation = 0.10f, temperature = 0.14f,
            tint = 0.06f, shadowLift = 0.18f, highlightRolloff = 0.10f, blackPoint = 0.00f,
            grainStrength = 0.08f, sharpening = 0.20f,
        ),
    ),
    PRESS(
        "press", "PRESS", "Punchy editorial contrast, crushed black, documentary grain",
        PresetParams(
            exposure = 0.00f, contrast = 0.22f, saturation = -0.14f, temperature = 0.00f,
            tint = 0.00f, shadowLift = 0.00f, highlightRolloff = 0.05f, blackPoint = 0.05f,
            grainStrength = 0.30f, sharpening = 0.55f,
        ),
    ),
    ;

    /** Stable serialization: `<id>;<params>`. */
    fun encode(): String = "$id;${params.encode()}"

    companion object {
        fun byId(id: String): LookPreset =
            entries.firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("unknown look id: \"$id\"")

        /** Decode a serialized look; verifies the id matches a known preset. */
        fun decode(text: String): LookPreset {
            val id = text.substringBefore(";").trim().lowercase()
            val preset = byId(id)
            val params = PresetParams.decode(text.substringAfter(";"))
            if (params != preset.params) {
                throw IllegalArgumentException("params do not match preset \"$id\" — use PresetParams for custom looks")
            }
            return preset
        }
    }
}
