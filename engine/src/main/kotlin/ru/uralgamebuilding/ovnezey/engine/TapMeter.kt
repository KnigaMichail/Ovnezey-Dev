package ru.uralgamebuilding.ovnezey.engine

import kotlin.math.max
import kotlin.math.min

/**
 * Шкала быстрых тапов («Очнуться»): каждый тап поднимает прогресс на 1/[needed], со временем он спадает
 * со скоростью [decayPerSecond]. После каждого тапа есть короткая пауза [holdAfterTapSeconds], в течение
 * которой спад не идёт: иначе при малых порогах спад между кадрами не даёт набрать 100 % за [needed] тапов.
 */
class TapMeter(
    private val needed: Int,
    private val decayPerSecond: Float,
    private val holdAfterTapSeconds: Float = DEFAULT_HOLD_SECONDS,
) {
    init {
        require(needed >= 1) { "нужен хотя бы один тап" }
    }

    var progress = 0f
        private set

    var completed = false
        private set

    private var holdRemaining = 0f

    fun tap() {
        if (completed) return
        progress = min(1f, progress + 1f / needed)
        holdRemaining = holdAfterTapSeconds
        if (progress >= 1f - EPSILON) {
            progress = 1f
            completed = true
        }
    }

    fun update(deltaSeconds: Float) {
        if (completed || deltaSeconds <= 0f) return
        if (holdRemaining > 0f) {
            val left = deltaSeconds - holdRemaining
            holdRemaining = max(0f, holdRemaining - deltaSeconds)
            if (left <= 0f) return
            progress = max(0f, progress - left * decayPerSecond)
            return
        }
        progress = max(0f, progress - deltaSeconds * decayPerSecond)
    }

    private companion object {
        const val EPSILON = 1e-4f
        const val DEFAULT_HOLD_SECONDS = 0.28f
    }
}
