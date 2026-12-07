package ru.uralgamebuilding.ovnezey.engine

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Проверки основного сюжета (`ovnezey_story_ru.ovn`): структура, переводы по ключам, достижимость, полный обход, ключевые ветки. */
class StoryContentTest {
    private val story: Story by lazy {
        val file = listOf("../app/src/main/assets/story/ovnezey_story_ru.ovn", "app/src/main/assets/story/ovnezey_story_ru.ovn")
            .map { File(it) }.firstOrNull { it.isFile }
            ?: error("ovnezey_story_ru.ovn не найден относительно рабочей папки ${File(".").absolutePath}")
        ScriptParser.parse(file.readText(Charsets.UTF_8))
    }

    @Test
    fun incompleteTranslationReportsMissingKeysWithoutCrashing() {
        val partial = Translations.parse("char.charlie = Charlie\nloc.ark_stairs = Ark. Stairs")
        val missing = StoryChecks.missingTranslations(story, Language.EN, partial)
        assertTrue(missing.isNotEmpty())
        assertTrue("char.charlie" !in missing)
        assertTrue("loc.ark_stairs" !in missing)
        assertTrue("char.sam" in missing)
    }

    @Test
    fun allPlaceholdersAreResolved() = assertEquals(emptyList(), StoryChecks.unresolvedPlaceholders(story))

    @Test
    fun allUsedItemsAreDeclared() = assertEquals(emptySet(), StoryChecks.undefinedItems(story))

    @Test
    fun everySceneIsReachable() = assertEquals(emptySet(), StoryChecks.unreachableScenes(story))

    @Test
    fun hotspotsStayAboveTextPanel() = assertEquals(emptyList(), StoryChecks.hotspotsUnderTextPanel(story))

    private val assets: File by lazy {
        listOf("../app/src/main/assets", "app/src/main/assets").map { File(it) }.first { it.isDirectory }
    }

    @Test
    fun everyLocationHasAnImage() {
        val missing = story.locations.keys.filter { !File(assets, "locations/$it.png").isFile }
        assertEquals(emptyList(), missing)
    }

    @Test
    fun everyPortraitOfASpeakingCharacterExists() {
        val missing = story.characters.keys.filter { !File(assets, "portraits/$it.png").isFile }
        assertEquals(emptyList(), missing)
    }

    @Test
    fun locationFxFilesReferenceExistingSpritesAndKnownCommands() {
        val known = setOf("fan", "sparks", "smoke", "sprite", "standee", "walker", "floor", "castheight")
        val problems = ArrayList<String>()
        File(assets, "locations").listFiles { f -> f.extension == "fx" }.orEmpty().forEach { file ->
            if (!File(assets, "locations/${file.nameWithoutExtension}.png").isFile) problems += "${file.name}: нет картинки локации"
            file.readLines().forEachIndexed { i, raw ->
                val parts = raw.substringBefore('#').trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (parts.isEmpty()) return@forEachIndexed
                if (parts[0] !in known) problems += "${file.name}:${i + 1}: неизвестная команда ${parts[0]}"
                if (parts[0] in setOf("sprite", "standee", "walker") && !File(assets, "sprites/${parts[1]}.png").isFile) {
                    problems += "${file.name}:${i + 1}: нет спрайта ${parts[1]}"
                }
            }
        }
        assertEquals(emptyList(), problems)
    }

    @Test
    fun noFlagIsReadWithoutBeingSet() = assertEquals(emptySet(), StoryChecks.flagsNeverSet(story))

    @Test
    fun everyReachableStateRunsToTheEndOnRussianAndIncompleteTranslation() {
        val ruReport = StoryChecks.walkAll(story, Language.RU)
        assertEquals(emptyList(), ruReport.errors, "ошибки обхода (ru)")
        assertEquals(story.scenes.keys, ruReport.scenes, "не все сцены посещены (ru)")
        assertTrue(ruReport.endStates > 0, "конец сюжета недостижим (ru)")

        val partial = Translations.parse("char.charlie = Charlie\nloop_intro.003 = Fresh number on the wrist: {num}.")
        val enReport = StoryChecks.walkAll(story, Language.EN, translations = partial)
        assertEquals(emptyList(), enReport.errors, "ошибки обхода (en)")
        assertEquals(story.scenes.keys, enReport.scenes, "не все сцены посещены (en)")
        assertTrue(enReport.endStates > 0, "конец сюжета недостижим (en)")
    }

    @Test
    fun medModuleIsGivenOnlyForSelfRepairAndEnablesPoisonAnalysis() {
        fun atHub(prefer: Set<String>) = StoryChecks.autoplay(story, prefer = prefer, stopAt = { it.state.scene == "home_eve_hub" })
        assertTrue("med_module" in atHub(setOf("ch1_repair")).state.inventory)
        assertTrue("med_module" !in atHub(setOf("ch1_tech")).state.inventory)
        val afterMed = StoryChecks.autoplay(story, prefer = setOf("ch1_repair", "home_med"), stopAt = { "CH1_MED_DONE" in it.state.flags })
        assertTrue("CH1_MED_DONE" in afterMed.state.flags)
    }

    @Test
    fun everyCastCharacterHasAFullBodySprite() {
        val ids = story.scenes.values.flatten().filterIsInstance<Node.Cast>().flatMap { it.members }.map { it.id }.toSet()
        assertEquals(emptyList(), ids.filter { !File(assets, "sprites/chars/$it.png").isFile })
    }

    @Test
    fun crateLabelIsGivenOnlyWhenCrateIsOpened() {
        val opened = StoryChecks.autoplay(story, prefer = setOf("ch1_crate_call"), stopAt = { it.state.scene == "ch1_payday" })
        val ignored = StoryChecks.autoplay(story, prefer = setOf("ch1_crate_ignore"), stopAt = { it.state.scene == "ch1_payday" })
        assertTrue("label_513" in opened.state.inventory)
        assertTrue("label_513" !in ignored.state.inventory)
    }

    @Test
    fun givingPdaTakesPdaAndRefusingLeadsToTheFight() {
        val gave = StoryChecks.autoplay(story, prefer = setOf("ch1_pda_give"), stopAt = { it.state.scene == "ch1_home_eve" })
        assertTrue("CH1_PDA_GIVEN" in gave.state.flags && "pda" !in gave.state.inventory)
        val won = StoryChecks.autoplay(story, prefer = setOf("ch1_pda_refuse"), stopAt = { it.state.scene == "esc_sam" })
        assertTrue("CH1_DEFENDED_HOME" in won.state.flags && "pda" in won.state.inventory)
    }

    @Test
    fun dyingInAct4ResetsInventoryKeepsDeathsAndLooped() {
        val loop = StoryChecks.autoplay(
            story,
            prefer = setOf("ch1_pda_refuse", "ch1_repair"),
            minigameSuccess = { it.kind != MinigameKind.HACK },
            stopAt = { it.state.scene == "loop_intro" },
        )
        assertEquals("loop_intro", loop.state.scene)
        assertEquals(1, loop.state.param("deaths"))
        assertEquals(setOf(StoryRunner.FLAG_LOOPED), loop.state.flags)
        assertTrue(loop.state.inventory.isEmpty())
        assertEquals(setOf("deaths"), loop.state.params.keys)
    }

    @Test
    fun repeatedInspectionDoesNotRepeatContent() {
        val r = StoryChecks.autoplay(story, stopAt = { it.step is Step.Explore })
        val first = (r.step as Step.Explore).hotspots.first { it.id != "go_left" && it.id != "go_right" }.id
        r.tap(first)
        while (r.step is Step.Say) r.advance()
        val firstFlags = r.state.flags
        r.tap(first)
        while (r.step is Step.Say) r.advance()
        assertEquals(firstFlags, r.state.flags)
        assertTrue(r.step is Step.Explore)
    }

    @Test
    fun saveAtEveryStepOfAPlaythroughRestoresSamePosition() {
        val slots = SaveSlots(InMemorySaveStore())
        var saved = 0
        StoryChecks.autoplay(story, stopAt = { r ->
            if (r.step is Step.Say) {
                slots.saveManual(1, r.state, story)
                val loaded = slots.load("slot1", story) as LoadResult.Loaded
                assertEquals(r.state, loaded.runner.state)
                saved++
            }
            false
        })
        assertTrue(saved > 300)
    }
}
