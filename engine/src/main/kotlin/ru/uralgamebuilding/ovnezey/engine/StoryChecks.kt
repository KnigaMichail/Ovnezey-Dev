package ru.uralgamebuilding.ovnezey.engine

/** Проверки сценария для тестов и сборки. */
object StoryChecks {
    private val ENGINE_FLAGS = setOf(
        StoryRunner.FLAG_NUM_DOUBLE, StoryRunner.FLAG_RARE_DED,
        StoryRunner.FLAG_MEMORY_EVENT_DOUBLE, StoryRunner.FLAG_MEMORY_EVENT_DED,
        StoryRunner.FLAG_MEMORY_EVENT_EMPTY, StoryRunner.FLAG_MEMORY_EVENT_GLITCH,
    )
    private val PLACEHOLDER = Regex("""\{[^}]*\}""")

    /**
     * Возвращает описания или ключи всех переводимых текстов, для которых нет перевода на [language]
     * (в таблице [external] по `[key]` или во встроенных `|xx`). Пустой список значит, что перевод полный.
     */
    fun missingTranslations(
        story: Story,
        language: Language = Language.EN,
        external: Map<String, String> = emptyMap(),
    ): List<String> {
        require(language != Language.DEFAULT) { "основной язык не требует переводов" }
        val missing = ArrayList<String>()
        fun hasTranslation(key: String?, inline: Map<Language, String>): Boolean =
            (key != null && key in external) || (language in inline)

        for ((scene, nodes) in story.scenes) {
            nodes.forEachIndexed { index, node ->
                when (node) {
                    is Node.Say -> if (!hasTranslation(node.key, node.translations)) {
                        missing += node.key ?: "$scene#$index: ${node.text.take(40)}"
                    }
                    is Node.Choice -> node.options.forEach {
                        if (!hasTranslation(it.key, it.translations)) {
                            missing += it.key ?: "$scene#$index: вариант «${it.text.take(40)}»"
                        }
                    }
                    is Node.Explore -> node.hotspots.forEach {
                        if (!hasTranslation(it.key, it.translations)) {
                            missing += it.key ?: "$scene#$index: область «${it.label.take(40)}»"
                        }
                    }
                    is Node.Minigame -> if (!hasTranslation(node.key, node.translations)) {
                        missing += node.key ?: "$scene#$index: мини-игра «${node.label.take(40)}»"
                    }
                    is Node.Show -> if (!hasTranslation(node.key, node.translations)) {
                        missing += node.key ?: "$scene#$index: вставка «${node.text.take(40)}»"
                    }
                    else -> {}
                }
            }
        }
        for ((id, c) in story.characters) {
            if (!hasTranslation(c.name.key, c.name.translations)) missing += c.name.key ?: "персонаж $id"
        }
        for ((id, l) in story.locations) {
            if (!hasTranslation(l.key, l.translations)) missing += l.key ?: "локация $id"
        }
        for ((id, item) in story.items) {
            if (!hasTranslation(item.name.key, item.name.translations)) missing += item.name.key ?: "предмет $id: название"
            if (item.description.name.isNotEmpty() && !hasTranslation(item.description.key, item.description.translations)) {
                missing += item.description.key ?: "предмет $id: описание"
            }
        }
        return missing
    }

    /** Подстановки `{...}`, отличные от поддерживаемых движком (`{num}`), в текстах сценария и переводах. */
    fun unresolvedPlaceholders(story: Story, external: Map<String, String> = emptyMap()): List<String> {
        val bad = ArrayList<String>()
        fun scan(where: String, text: String) {
            PLACEHOLDER.findAll(text).forEach { m ->
                if (m.value != "{num}") bad += "$where: ${m.value}"
            }
        }
        for ((scene, nodes) in story.scenes) {
            nodes.forEachIndexed { index, node ->
                when (node) {
                    is Node.Say -> {
                        scan(node.key ?: "$scene#$index", node.text)
                        node.translations.forEach { (l, t) -> scan("$scene#$index/${l.code}", t) }
                    }
                    is Node.Choice -> node.options.forEach {
                        scan(it.key ?: "$scene#$index", it.text)
                        it.translations.forEach { (l, t) -> scan("$scene#$index/${l.code}", t) }
                    }
                    is Node.Explore -> node.hotspots.forEach {
                        scan(it.key ?: "$scene#$index", it.label)
                        it.translations.forEach { (l, t) -> scan("$scene#$index/${l.code}", t) }
                    }
                    is Node.Minigame -> {
                        scan(node.key ?: "$scene#$index", node.label)
                        node.translations.forEach { (l, t) -> scan("$scene#$index/${l.code}", t) }
                    }
                    is Node.Show -> {
                        scan(node.key ?: "$scene#$index", node.text)
                        node.translations.forEach { (l, t) -> scan("$scene#$index/${l.code}", t) }
                    }
                    else -> {}
                }
            }
        }
        for ((id, c) in story.characters) scan(c.name.key ?: "char.$id", c.name.name)
        for ((id, l) in story.locations) scan(l.key ?: "loc.$id", l.name)
        for ((id, item) in story.items) {
            scan(item.name.key ?: "item.$id.name", item.name.name)
            scan(item.description.key ?: "item.$id.desc", item.description.name)
        }
        for ((k, v) in external) scan(k, v)
        return bad
    }

    /** Идентификаторы предметов, которые используются в сценарии (выдача, изъятие, условия), но не объявлены через @item. */
    fun undefinedItems(story: Story): Set<String> {
        val used = LinkedHashSet<String>()
        fun scan(condition: Condition?) {
            when (condition) {
                is Condition.HasItem -> used += condition.item
                is Condition.All -> condition.parts.forEach { scan(it) }
                else -> {}
            }
        }
        for (nodes in story.scenes.values) {
            for (node in nodes) {
                when (node) {
                    is Node.Give -> used += node.item
                    is Node.Take -> node.item.let { used += it }
                    is Node.IfWhen -> scan(node.condition)
                    is Node.Choice -> node.options.forEach { scan(it.condition) }
                    is Node.Explore -> {
                        node.hotspots.forEach { scan(it.condition) }
                        node.uses.forEach { used += it.item; scan(it.condition) }
                    }
                    else -> {}
                }
            }
        }
        return used - story.items.keys
    }

    /** Сцены, в которые нет ни одного пути из [Story.START] (статический разбор переходов без учёта условий). */
    fun unreachableScenes(story: Story): Set<String> {
        val seen = LinkedHashSet<String>()
        val stack = ArrayDeque(listOf(Story.START))
        while (stack.isNotEmpty()) {
            val name = stack.removeLast()
            if (!seen.add(name)) continue
            for (node in story.scenes[name].orEmpty()) {
                when (node) {
                    is Node.Goto -> stack.add(node.target)
                    is Node.IfGoto -> stack.add(node.target)
                    is Node.IfWhen -> stack.add(node.target)
                    is Node.Choice -> node.options.forEach { stack.add(it.target) }
                    is Node.Minigame -> { node.okTarget?.let { stack.add(it) }; node.failTarget?.let { stack.add(it) } }
                    is Node.Explore -> {
                        node.hotspots.forEach { stack.add(it.target) }
                        node.uses.forEach { stack.add(it.target) }
                        node.fails.forEach { stack.add(it.target) }
                    }
                    else -> {}
                }
            }
        }
        return story.scenes.keys - seen
    }

    /** Флаги, которые проверяются в условиях, но нигде не устанавливаются через @set (кроме флагов движка). */
    fun flagsNeverSet(story: Story): Set<String> {
        val set = HashSet<String>()
        val read = LinkedHashSet<String>()
        fun scan(c: Condition?) {
            when (c) {
                is Condition.Flag -> read += c.name
                is Condition.All -> c.parts.forEach { scan(it) }
                else -> {}
            }
        }
        for (nodes in story.scenes.values) for (node in nodes) when (node) {
            is Node.SetFlag -> set += node.flag
            is Node.IfGoto -> read += node.flag
            is Node.IfWhen -> scan(node.condition)
            is Node.Choice -> node.options.forEach { o -> o.requiredFlag?.let { read += it }; scan(o.condition) }
            is Node.Explore -> {
                node.hotspots.forEach { scan(it.condition) }
                node.uses.forEach { scan(it.condition) }
            }
            else -> {}
        }
        return read - set - ENGINE_FLAGS
    }

    private val EXIT_IDS = setOf("done", "go_right", "go_left", "act", "oil")

    /**
     * Проверка каждой сцены отдельно (замена полного обхода для большого сюжета, где число состояний растёт экспоненциально).
     * Сцена запускается с разными наборами флагов и предметов, которые она сама читает, и проходится по всем выборам,
     * областям осмотра и итогам мини-игр до выхода из сцены. Ловит пустые выборы, осмотр без областей и зацикливание.
     * Возвращает список ошибок, пустой список значит всё в порядке.
     */
    fun sceneSmoke(story: Story, language: Language = Language.DEFAULT, translations: Map<String, String> = emptyMap()): List<String> {
        val errors = ArrayList<String>()
        for ((name, nodes) in story.scenes) {
            val flagNames = LinkedHashSet<String>()
            val itemNames = LinkedHashSet<String>()
            fun scan(c: Condition?) {
                when (c) {
                    is Condition.Flag -> flagNames += c.name
                    is Condition.HasItem -> itemNames += c.item
                    is Condition.All -> c.parts.forEach { scan(it) }
                    else -> {}
                }
            }
            for (node in nodes) when (node) {
                is Node.IfGoto -> flagNames += node.flag
                is Node.IfWhen -> scan(node.condition)
                is Node.Choice -> node.options.forEach { o -> o.requiredFlag?.let { flagNames += it }; scan(o.condition) }
                is Node.Explore -> node.hotspots.forEach { scan(it.condition) }
                else -> {}
            }
            flagNames -= ENGINE_FLAGS
            fun subsets(names: List<String>): List<Set<String>> =
                if (names.size <= 6) (0 until (1 shl names.size)).map { mask -> names.filterIndexed { i, _ -> mask shr i and 1 == 1 }.toSet() }
                else listOf(emptySet(), names.toSet()) + names.map { setOf(it) }
            for (flags in subsets(flagNames.toList())) for (items in subsets(itemNames.toList())) {
                val seen = HashSet<GameState>()
                val stack = ArrayDeque<GameState>()
                fun push(s: GameState) { if (s.scene == name && seen.add(s)) stack.add(s) }
                val first = GameState(name, 0, flags, emptyMap(), items, rareDed = false)
                try {
                    push(StoryRunner(story, first, language, translations).state)
                } catch (e: Exception) {
                    errors += "$name${flags + items}: ${e.message}"
                    continue
                }
                while (stack.isNotEmpty()) {
                    val s = stack.removeLast()
                    val actions: List<(StoryRunner) -> Unit> = try {
                        when (val step = StoryRunner(story, s, language, translations).step) {
                            is Step.Say, is Step.Show -> listOf { r -> r.advance() }
                            is Step.Minigame -> listOf({ r: StoryRunner -> r.finishMinigame(true) }, { r: StoryRunner -> r.finishMinigame(false) })
                            is Step.Choose -> step.options.indices.map { i -> { r: StoryRunner -> r.choose(i) } }
                            is Step.Explore -> step.hotspots.map { h -> { r: StoryRunner -> r.tap(h.id) } }
                            Step.End -> emptyList()
                        }
                    } catch (e: Exception) {
                        errors += "$name#${s.index}${flags + items}: ${e.message}"
                        continue
                    }
                    for (action in actions) try {
                        val r = StoryRunner(story, s, language, translations)
                        action(r)
                        push(r.state)
                    } catch (e: Exception) {
                        errors += "$name#${s.index}${flags + items}: ${e.message}"
                    }
                }
            }
        }
        return errors
    }

    /** Итог полного обхода всех достижимых состояний. */
    data class WalkReport(val states: Int, val scenes: Set<String>, val endStates: Int, val errors: List<String>)

    /**
     * Обходит все состояния, достижимые из начала: каждая реплика, каждый вариант выбора, каждая область осмотра.
     * Чтобы цикл смертей с ростом `deaths` не уходил в бесконечность, в ветках с `deaths > 1` обход продолжается
     * только для целевых состояний (включая ветки `RARE_DED` и `NUM_531`).
     */
    fun walkAll(
        story: Story,
        language: Language = Language.DEFAULT,
        stateLimit: Int = 500_000,
        translations: Map<String, String> = emptyMap(),
        maxLoopDeaths: Int = 1,
    ): WalkReport {
        val seen = HashSet<GameState>()
        val stack = ArrayDeque<GameState>()
        val scenes = LinkedHashSet<String>()
        val errors = ArrayList<String>()
        scenes += Story.START // стартовая сцена только пересылает дальше, поэтому позиции в ней не бывает
        var ends = 0
        fun push(s: GameState) {
            val d = s.param("deaths")
            if (d > maxLoopDeaths && d != 7) return
            if (seen.size < stateLimit && seen.add(s)) stack.add(s)
        }
        try {
            push(StoryRunner(story, language = language, translations = translations, rareDedRoll = { false }).state)
            if (StoryRunner.FLAG_RARE_DED in readFlags(story)) {
                push(StoryRunner(story, language = language, translations = translations, rareDedRoll = { true }).state)
            }
            if (StoryRunner.FLAG_NUM_DOUBLE in readFlags(story)) {
                val sDouble = GameState(Story.START, 0, params = mapOf("deaths" to 7), rareDed = false)
                push(StoryRunner(story, sDouble, language = language, translations = translations).state)
            }
        } catch (e: Exception) {
            return WalkReport(0, emptySet(), 0, listOf("старт: ${e.message}"))
        }
        while (stack.isNotEmpty()) {
            val s = stack.removeLast()
            scenes += s.scene
            val actions: List<(StoryRunner) -> Unit>
            try {
                actions = when (val step = StoryRunner(story, s, language, translations).step) {
                    is Step.Say, is Step.Show -> listOf { r -> r.advance() }
                    is Step.Minigame -> listOf({ r: StoryRunner -> r.finishMinigame(true) }, { r: StoryRunner -> r.finishMinigame(false) })
                    is Step.Choose -> step.options.indices.map { i -> { r: StoryRunner -> r.choose(i) } }
                    is Step.Explore -> step.hotspots.map { h -> { r: StoryRunner -> r.tap(h.id) } }
                    Step.End -> { ends++; emptyList() }
                }
            } catch (e: Exception) {
                errors += "${s.scene}#${s.index}: ${e.message}"
                continue
            }
            for (action in actions) {
                try {
                    val r = StoryRunner(story, s, language, translations)
                    action(r)
                    push(r.state)
                } catch (e: Exception) {
                    errors += "${s.scene}#${s.index}: ${e.message}"
                }
            }
        }
        return WalkReport(seen.size, scenes, ends, errors)
    }

    private fun readFlags(story: Story): Set<String> {
        val read = HashSet<String>()
        fun scan(c: Condition?) {
            when (c) {
                is Condition.Flag -> read += c.name
                is Condition.All -> c.parts.forEach { scan(it) }
                else -> {}
            }
        }
        for (nodes in story.scenes.values) for (node in nodes) when (node) {
            is Node.IfGoto -> read += node.flag
            is Node.IfWhen -> scan(node.condition)
            is Node.Choice -> node.options.forEach { o -> o.requiredFlag?.let { read += it }; scan(o.condition) }
            is Node.Explore -> {
                node.hotspots.forEach { scan(it.condition) }
                node.uses.forEach { scan(it.condition) }
            }
            else -> {}
        }
        return read
    }

    /** Нижняя граница области осмотра (доля высоты экрана): ниже неё лежит панель текста и нажатие не пройдёт. */
    const val HOTSPOT_MAX_BOTTOM = 0.80f

    /** Области осмотра, заходящие под панель текста: `сцена/область`. */
    fun hotspotsUnderTextPanel(story: Story): List<String> = story.scenes.flatMap { (name, nodes) ->
        nodes.filterIsInstance<Node.Explore>().flatMap { e ->
            e.hotspots.filter { it.y + it.h > HOTSPOT_MAX_BOTTOM + 1e-4f }.map { "$name/${it.id}" }
        }
    }

    /**
     * Автоматическое прохождение для проверок. На выборе берётся первый вариант, цель которого есть в [prefer],
     * иначе первый доступный. Мини-игры решает [minigameSuccess]. Осмотр завершается областью [exploreExit].
     * Возвращает исполнитель на конце сюжета; если конец не достигнут за [maxSteps] шагов, бросает исключение.
     */
    fun autoplay(
        story: Story,
        prefer: Set<String> = emptySet(),
        language: Language = Language.DEFAULT,
        translations: Map<String, String> = emptyMap(),
        exploreExit: String = "go_left",
        initial: GameState? = null,
        maxSteps: Int = 20_000,
        minigameSuccess: (Step.Minigame) -> Boolean = { true },
        stopAt: (StoryRunner) -> Boolean = { false },
        rareDed: Boolean = false,
    ): StoryRunner {
        val r = StoryRunner(story, initial, language = language, translations = translations, rareDedRoll = { rareDed })
        val visits = HashMap<String, Int>()
        repeat(maxSteps) {
            if (stopAt(r)) return r
            when (val step = r.step) {
                is Step.Say, is Step.Show -> r.advance()
                is Step.Choose -> r.choose(step.options.indexOfFirst { it.target in prefer }.takeIf { it >= 0 } ?: 0)
                is Step.Explore -> {
                    // Осмотр: идём в наименее посещённую область; при равенстве предпочитаем выходы (стрелки и «done»).
                    val node = story.scenes[r.state.scene]?.getOrNull(r.state.index) as? Node.Explore
                    fun targetOf(id: String) = node?.hotspots?.firstOrNull { it.id == id }?.target ?: id
                    val pick = step.hotspots.minWith(
                        compareBy<HotspotView>({ visits[targetOf(it.id)] ?: 0 }, { if (it.id == exploreExit || it.id in EXIT_IDS) 0 else 1 }),
                    )
                    visits.merge(targetOf(pick.id), 1, Int::plus)
                    r.tap(pick.id)
                }
                is Step.Minigame -> r.finishMinigame(minigameSuccess(step))
                Step.End -> return r
            }
        }
        error("конец сюжета не достигнут за $maxSteps шагов, позиция ${r.state.scene}#${r.state.index}")
    }
}
