package ru.uralgamebuilding.ovnezey

import android.content.Context
import android.content.res.Resources
import ru.uralgamebuilding.ovnezey.engine.Language

enum class LanguageChoice(val value: String) {
    AUTO("auto"), RU("ru"), EN("en");

    companion object {
        fun fromValue(value: String?): LanguageChoice = entries.firstOrNull { it.value == value } ?: AUTO
    }
}

/** Настройки приложения. Язык применяется и к интерфейсу, и к тексту в игре. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var languageChoice: LanguageChoice
        get() = LanguageChoice.fromValue(prefs.getString(KEY_LANGUAGE, null))
        set(value) { prefs.edit().putString(KEY_LANGUAGE, value.value).apply() }

    /** Итоговый язык: выбранный вручную или, при «Авто», русский для русской системы, иначе английский. */
    val language: Language
        get() = when (languageChoice) {
            LanguageChoice.RU -> Language.RU
            LanguageChoice.EN -> Language.EN
            LanguageChoice.AUTO ->
                if (Resources.getSystem().configuration.locales.get(0).language == "ru") Language.RU else Language.EN
        }

    /** Режим автора: показывать рамки областей нажатия и по долгому нажатию сообщать координаты. */
    var debugHotspots: Boolean
        get() = prefs.getBoolean(KEY_DEBUG_HOTSPOTS, false)
        set(value) { prefs.edit().putBoolean(KEY_DEBUG_HOTSPOTS, value).apply() }

    /** Размер текста: 0 мелкий, 1 обычный, 2 крупный, 3 очень крупный. Умножается на системный размер шрифта. */
    var textSizeStep: Int
        get() = prefs.getInt(KEY_TEXT_SIZE, 1).coerceIn(0, 3)
        set(value) { prefs.edit().putInt(KEY_TEXT_SIZE, value.coerceIn(0, 3)).apply() }

    /** Упрощённые мини-игры: меньше тапов и больше времени. */
    var easyMinigames: Boolean
        get() = prefs.getBoolean(KEY_EASY_MINIGAMES, false)
        set(value) { prefs.edit().putBoolean(KEY_EASY_MINIGAMES, value).apply() }

    private companion object {
        const val KEY_EASY_MINIGAMES = "easy_minigames"
        const val KEY_TEXT_SIZE = "text_size"
        const val KEY_LANGUAGE = "language"
        const val KEY_DEBUG_HOTSPOTS = "debug_hotspots"
    }
}
