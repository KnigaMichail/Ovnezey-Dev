package ru.uralgamebuilding.ovnezey.engine

/**
 * Всё, что влияет на дальнейшее прохождение и сохраняется. Время суток, язык и настройки сюда не входят.
 * Отношения с персонажами хранятся как числовые параметры.
 * Поле `rareDed` хранит исход одноразового броска редкой ветки на прохождение (null для старых сохранений без броска).
 */
/** Персонаж в полный рост в сцене: [x] центр по горизонтали в долях ширины, [flip] зеркальное отражение. */
/**
 * Персонаж в полный рост в сцене:
 * [x] центр по горизонтали в долях ширины,
 * [bottom] низ персонажа в долях высоты (если null, берётся из Floor fx),
 * [scale] множитель размера (по умолчанию 1.0),
 * [flip] зеркальное отражение.
 */
data class CastMember(
    val id: String,
    val x: Float,
    val flip: Boolean = false,
    val bottom: Float? = null,
    val scale: Float = 1.0f
)

data class GameState(
    val scene: String,
    val index: Int,
    val flags: Set<String> = emptySet(),
    val params: Map<String, Int> = emptyMap(),
    val inventory: Set<String> = emptySet(),
    val location: String? = null,
    val cast: List<CastMember> = emptyList(),
    val rareDed: Boolean? = null,
) {
    fun param(name: String): Int = params[name] ?: 0

    /** Значимое изменение для автосохранения: всё, кроме простого перехода к следующей реплике в той же сцене. */
    fun isSignificantChangeFrom(previous: GameState): Boolean =
        scene != previous.scene || flags != previous.flags || params != previous.params ||
            inventory != previous.inventory || location != previous.location || cast != previous.cast ||
            rareDed != previous.rareDed

    companion object {
        private val ID = Regex("[A-Za-z0-9_]+")

        /** Разбор старого формата `v1|сцена|позиция|флаги`. Возвращает null для любой другой строки. */
        fun decode(text: String?): GameState? {
            if (text == null) return null
            val parts = text.split("|")
            if (parts.size != 4 || parts[0] != "v1") return null
            val scene = parts[1].takeIf { ID.matches(it) } ?: return null
            val index = parts[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val flags = if (parts[3].isEmpty()) emptySet() else parts[3].split(",").toSet()
            if (!flags.all { ID.matches(it) }) return null
            return GameState(scene, index, flags)
        }
    }
}
