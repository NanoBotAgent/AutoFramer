package com.autoframer.core.thermal

/**
 * Battery/thermal guardrail policy (pure, testable). Android layer maps
 * PowerManager statuses to [ThermalLevel]; the policy then adapts the analysis
 * cadence and preview grading.
 */
enum class ThermalLevel { NONE, LIGHT, MODERATE, SEVERE, CRITICAL, EMERGENCY }

object ThermalPolicy {

    data class Adaptation(val throttleFactor: Float, val allowPreviewGrading: Boolean, val pauseAnalysis: Boolean)

    fun adapt(level: ThermalLevel): Adaptation = when (level) {
        ThermalLevel.NONE, ThermalLevel.LIGHT -> Adaptation(1f, true, false)
        ThermalLevel.MODERATE -> Adaptation(1.5f, true, false)
        ThermalLevel.SEVERE -> Adaptation(2.5f, false, false)
        ThermalLevel.CRITICAL, ThermalLevel.EMERGENCY -> Adaptation(4f, false, true)
    }
}
