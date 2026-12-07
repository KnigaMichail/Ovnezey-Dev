package ru.uralgamebuilding.ovnezey.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoryRunnerTest {
    private val source = """
        @scene start
        > Начало
        Чарли@left: Реплика
        @choice
        * Взять письмо -> take
        * Пройти мимо -> skip
        @scene take
        @set has_letter
        @goto finish
        @scene skip
        > Мимо
        @goto finish
        @scene finish
        @if has_letter -> with_letter
        > Без письма
        @end
        @scene with_letter
        > С письмом
        @end
    """.trimIndent()

    private val story = ScriptParser.parse(source)

    private fun Step.text() = (this as Step.Say).text

    @Test
    fun walksThroughLinearTextAndChoice() {
        val r = StoryRunner(story)
        assertEquals("Начало", r.step.text())
        r.advance()
        assertEquals("Реплика", r.step.text())
        r.advance()
        val choose = r.step as Step.Choose
        assertEquals(listOf("Взять письмо", "Пройти мимо"), choose.options.map { it.text })
    }

    @Test
    fun flagBranchTakesLetterPath() {
        val r = StoryRunner(story)
        r.advance(); r.advance()
        r.choose(0)
        assertEquals("С письмом", r.step.text())
        assertTrue("has_letter" in r.state.flags)
        r.advance()
        assertEquals(Step.End, r.step)
    }

    @Test
    fun flagBranchFallsThroughWithoutLetter() {
        val r = StoryRunner(story)
        r.advance(); r.advance()
        r.choose(1)
        assertEquals("Мимо", r.step.text())
        r.advance()
        assertEquals("Без письма", r.step.text())
    }

    @Test
    fun conditionalOptionsAreFilteredAndIndexedByVisibleList() {
        val s = ScriptParser.parse(
            """
            @scene start
            @set a
            @choice
            * Скрытый -> x ? !a
            * Видимый -> y ? a
            * Всегда -> z
            @scene x
            > X
            @end
            @scene y
            > Y
            @end
            @scene z
            > Z
            @end
            """.trimIndent()
        )
        val r = StoryRunner(s)
        assertEquals(listOf("Видимый", "Всегда"), (r.step as Step.Choose).options.map { it.text })
        r.choose(1)
        assertEquals("Z", r.step.text())
    }

    @Test
    fun invalidCallsAreRejected() {
        val r = StoryRunner(story)
        assertFailsWith<IllegalStateException> { r.choose(0) }
        r.advance(); r.advance()
        assertFailsWith<IllegalStateException> { r.advance() }
        assertFailsWith<IllegalArgumentException> { r.choose(5) }
    }

    @Test
    fun detectsInfiniteAutomaticLoop() {
        val s = ScriptParser.parse("@scene start\n@goto start")
        assertFailsWith<IllegalStateException> { StoryRunner(s) }
    }

    @Test
    fun failsWhenAllOptionsAreHidden() {
        val s = ScriptParser.parse("@scene start\n@choice\n* Нет -> start ? never")
        assertFailsWith<IllegalStateException> { StoryRunner(s) }
    }

    @Test
    fun corruptedSavesAreRejectedByDecode() {
        listOf(null, "", "garbage", "v2|start|0|", "v1|start|-1|", "v1|start|x|", "v1|sta rt|0|", "v1|start|0|bad flag", "v1|start|0")
            .forEach { assertNull(GameState.decode(it), "должно быть отвергнуто: $it") }
    }

    @Test
    fun stepChooseReceivesChoicePosWithHiddenOptionsAndRestore() {
        val s = ScriptParser.parse(
            """
            @scenario choicepos_test 1
            @scene start
            @set flag_a
            @choicepos:0.25:0.75
            @choice
            [c.1] * Скрытый -> next ? !flag_a
            |en Hidden
            [c.2] * Доступный -> next ? flag_a
            |en Available
            [c.3] * Обычный -> next
            |en Regular
            @scene next
            @choice
            [c.4] * По умолчанию -> done
            @scene done
            @end
            """.trimIndent(),
        )
        val r = StoryRunner(s)
        val step1 = r.step as Step.Choose
        assertEquals(0.25f, step1.x)
        assertEquals(0.75f, step1.y)
        assertEquals(listOf("Доступный", "Обычный"), step1.options.map { it.text })

        r.language = Language.EN
        val stepEn = r.step as Step.Choose
        assertEquals(0.25f, stepEn.x)
        assertEquals(0.75f, stepEn.y)
        assertEquals(listOf("Available", "Regular"), stepEn.options.map { it.text })

        val encoded = SaveFormat.encode(SaveData(r.state, s.scenarioId, s.scenarioVersion, 1L))
        val decoded = (SaveFormat.decode(encoded) as DecodeResult.Ok).data
        val restored = (StoryRunner.restore(s, decoded, language = Language.RU) as LoadResult.Loaded).runner
        val restoredStep = restored.step as Step.Choose
        assertEquals(0.25f, restoredStep.x)
        assertEquals(0.75f, restoredStep.y)
        assertEquals(listOf("Доступный", "Обычный"), restoredStep.options.map { it.text })

        restored.choose(0)
        val step2 = restored.step as Step.Choose
        assertEquals(0.5f, step2.x)
        assertEquals(0.5f, step2.y)
    }
}
