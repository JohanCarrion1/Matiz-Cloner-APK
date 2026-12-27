package com.apkcloner.app

import android.os.SystemClock

enum class ClonePhase(val title: String) {
    ANALYZE("Analizando APK"),
    PREPARE("Preparando entorno"),
    MODIFY("Aplicando modificaciones"),
    ADAPT("Adaptando compatibilidad"),
    SIGN("Firmando APK"),
    SAVE("Guardando en Mis APK")
}

data class CloneProgress(
    val packageName: String,
    val version: String,
    val size: Long,
    val minSdk: Int,
    val adaptCode: Boolean,
    val phase: ClonePhase = ClonePhase.ANALYZE,
    val stage: String = "Revisando APK de origen…",
    val phaseStartedAt: Long = SystemClock.elapsedRealtime(),
    val phaseTimes: Map<ClonePhase, Long> = emptyMap(),
    val cancelling: Boolean = false
) {
    val percent: Int
        get() {
            val participating = ClonePhase.entries.filter { adaptCode || it != ClonePhase.ADAPT }
            return participating.indexOf(phase).coerceAtLeast(0) * 100 / participating.size
        }

    fun next(nextPhase: ClonePhase, message: String): CloneProgress {
        if (nextPhase == phase) return copy(stage = message)
        val now = SystemClock.elapsedRealtime()
        return copy(phase = nextPhase, stage = message, phaseStartedAt = now,
            phaseTimes = phaseTimes + (phase to (now - phaseStartedAt)))
    }
}
