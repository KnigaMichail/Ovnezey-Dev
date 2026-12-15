package ru.uralgamebuilding.ovnezey

import android.content.Context
import ru.uralgamebuilding.ovnezey.engine.FileSaveStore
import ru.uralgamebuilding.ovnezey.engine.GameState
import ru.uralgamebuilding.ovnezey.engine.Language
import ru.uralgamebuilding.ovnezey.engine.LoadResult
import ru.uralgamebuilding.ovnezey.engine.SaveSlots
import ru.uralgamebuilding.ovnezey.engine.ScriptParser
import ru.uralgamebuilding.ovnezey.engine.Story
import ru.uralgamebuilding.ovnezey.engine.StoryParseException
import ru.uralgamebuilding.ovnezey.engine.StoryRunner
import ru.uralgamebuilding.ovnezey.engine.Translations
import java.io.File

/** Общие объекты приложения: сюжет, слоты сохранений, настройки и текущая партия. */
class Services private constructor(context: Context) {
    private val appContext: Context = context.applicationContext ?: context

    val settings = AppSettings(context)
    val slots = SaveSlots(FileSaveStore(File(context.filesDir, "saves")))

    /** Разобранный сюжет или null, если сценарий содержит ошибку (тогда причина в [storyError]). */
    val story: Story?
    val storyError: String?

    /** Текущая партия. Задаётся меню и экраном слотов, читается игровым экраном. */
    @Volatile
    var runner: StoryRunner? = null

    /** Сцена тестирования: пока задана, автосохранение обычной партии не перезаписывается. */
    @Volatile
    var developerScene: String? = null
        private set

    init {
        var parsed: Story? = null
        var error: String? = null
        try {
            val source = try {
                appContext.assets.open(STORY_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (_: java.io.IOException) {
                appContext.assets.open(FALLBACK_STORY_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
            parsed = ScriptParser.parse(source)
        } catch (e: StoryParseException) {
            error = e.message
        } catch (e: java.io.IOException) {
            error = e.message
        }
        story = parsed
        storyError = error
    }

    /**
     * Загружает файл переводов для [lang] из ассетов (`story/ovnezey_story_<код>.properties`).
     * Если файл не найден, возвращает пустую карту — движок покажет базовый (русский) текст.
     */
    fun loadTranslations(lang: Language): Map<String, String> {
        if (lang == Language.DEFAULT) return emptyMap()
        return try {
            appContext.assets.open(translationAsset(lang)).bufferedReader(Charsets.UTF_8).use {
                Translations.parse(it.readText())
            }
        } catch (_: java.io.IOException) {
            emptyMap()
        }
    }

    /** Начинает новую партию и сразу записывает автосохранение. */
    fun startNew(): StoryRunner {
        val s = checkNotNull(story) { "сюжет не загружен" }
        val lang = settings.language
        val r = StoryRunner(s, language = lang, translations = loadTranslations(lang))
        developerScene = null
        runner = r
        slots.saveAuto(r.state, s)
        return r
    }

    /** Начинает выбранную сцену с чистым состоянием и без изменения автосохранения. */
    fun startDeveloperScene(sceneId: String): StoryRunner {
        val s = checkNotNull(story) { "сюжет не загружен" }
        check(s.developerEnabled) { "режим разработчика выключен директивой @developer" }
        require(sceneId in s.scenes) { "неизвестная сцена: $sceneId" }
        val lang = settings.language
        val r = StoryRunner(
            s,
            GameState(scene = sceneId, index = 0),
            language = lang,
            translations = loadTranslations(lang),
        )
        developerScene = sceneId
        runner = r
        return r
    }

    fun load(key: String): LoadResult {
        val s = checkNotNull(story) { "сюжет не загружен" }
        val lang = settings.language
        return slots.load(key, s, lang, loadTranslations(lang)).also { result ->
            if (result is LoadResult.Loaded) developerScene = null
        }
    }

    companion object {
        const val STORY_ASSET = "story/ovnezey_story_ru.ovn"
        private const val FALLBACK_STORY_ASSET = "story/ovnezey.ovn"

        private fun translationAsset(lang: Language): String = "story/ovnezey_story_${lang.code}.properties"

        @Volatile
        private var instance: Services? = null

        fun get(context: Context): Services = instance ?: synchronized(this) {
            instance ?: Services(context.applicationContext ?: context).also { instance = it }
        }
    }
}
