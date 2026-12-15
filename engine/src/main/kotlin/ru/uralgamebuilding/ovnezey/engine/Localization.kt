package ru.uralgamebuilding.ovnezey.engine

/**
 * Язык интерфейса и текста. Список доступных языков определяется ассетами и настройками,
 * поэтому не ограничен фиксированным перечислением.
 */
data class Language(val code: String) {
    init {
        require(CODE.matches(code)) { "недопустимый код языка: $code" }
    }

    companion object {
        private val CODE = Regex("[a-z]{2,8}(?:[-_][A-Za-z0-9]{2,8})*")
        val RU = Language("ru")
        val EN = Language("en")
        val DEFAULT = RU

        fun fromCode(code: String): Language? {
            val normalized = code.trim().lowercase()
            return if (CODE.matches(normalized)) Language(normalized) else null
        }
    }
}

/** Разбор файла переводов формата `ключ = текст`. Пустые строки и `#` пропускаются. */
object Translations {
    fun parse(source: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        source.removePrefix("\uFEFF").lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val eq = line.indexOf('=')
            if (eq <= 0) return@forEach
            val key = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim().replace("\\n", "\n")
            if (key.isNotEmpty()) result[key] = value
        }
        return result
    }
}

/** Выбирает перевод: сначала по ключу из внешней таблицы, затем встроенный, иначе базовый текст. */
fun Map<Language, String>.resolve(
    base: String,
    language: Language,
    key: String? = null,
    external: Map<String, String> = emptyMap(),
): String {
    if (language == Language.DEFAULT) return base
    return key?.let { external[it] } ?: this[language] ?: base
}

/** Название с переводами: имя персонажа, название или описание локации/предмета. */
data class Named(
    val name: String,
    val translations: Map<Language, String> = emptyMap(),
    val key: String? = null,
) {
    fun get(language: Language, external: Map<String, String> = emptyMap()): String =
        translations.resolve(name, language, key, external)
}
