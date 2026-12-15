package ru.uralgamebuilding.ovnezey

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Доступная область экрана для размещения блока кнопок выбора в координатах родительского контейнера. */
data class ChoiceBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** Итоговые позиция и размеры контейнера выбора внутри [ChoiceBounds]. */
data class ChoicePlacement(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val needsScroll: Boolean,
)

/**
 * Расчёт положения блока кнопок выбора так, чтобы его геометрический центр совпадал
 * с нормализованными координатами `(normX, normY)` в пределах [ChoiceBounds], пока блок помещается.
 * При переполнении по высоте область ограничивается [ChoiceBounds] и включается вертикальная прокрутка.
 */
object ChoiceLayout {
    fun computePlacement(
        bounds: ChoiceBounds,
        groupWidth: Int,
        groupHeight: Int,
        normX: Float,
        normY: Float,
    ): ChoicePlacement {
        val availW = max(0, bounds.right - bounds.left)
        val availH = max(0, bounds.bottom - bounds.top)
        val safeGroupW = max(0, groupWidth)
        val safeGroupH = max(0, groupHeight)
        val x = if (normX.isFinite()) normX.coerceIn(0f, 1f) else 0.5f
        val y = if (normY.isFinite()) normY.coerceIn(0f, 1f) else 0.5f

        val boxW = min(safeGroupW, availW)
        val needsScroll = safeGroupH > availH
        val boxH = min(safeGroupH, availH)

        val targetCenterX = bounds.left + x * availW
        val idealLeft = (targetCenterX - boxW / 2f).roundToInt()
        val left = idealLeft.coerceIn(bounds.left, max(bounds.left, bounds.right - boxW))

        val top = if (needsScroll) {
            bounds.top
        } else {
            val targetCenterY = bounds.top + y * availH
            val idealTop = (targetCenterY - boxH / 2f).roundToInt()
            idealTop.coerceIn(bounds.top, max(bounds.top, bounds.bottom - boxH))
        }

        return ChoicePlacement(
            left = left,
            top = top,
            width = boxW,
            height = boxH,
            needsScroll = needsScroll,
        )
    }
}
