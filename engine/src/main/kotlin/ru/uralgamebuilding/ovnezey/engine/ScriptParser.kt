package ru.uralgamebuilding.ovnezey.engine

class StoryParseException(message: String, val line: Int? = null) :
    Exception(if (line != null) "строка $line: $message" else message)

/**
 * Разбор текстового формата сценария (.ovn). Справочник формата: README.md.
 * Поддерживает необязательные ключи локализации `[a.b.c]` перед переводимыми строками и проверяет
 * их уникальность, ссылки на сцены, области и предметы, наличие сцены start и завершённость сцен.
 */
object ScriptParser {
    private const val ID = "[A-Za-z0-9_]+"
    private const val NUM = """(\d+(?:\.\d+)?)"""
    private val KEY_PREFIX = Regex("""^\[([A-Za-z0-9_.-]+)]\s+(.+)$""")
    private val OPTION = Regex("""^\*\s+(.+?)\s+->\s+($ID)(?:\s+\?\s*(.+))?$""")
    private val HOTSPOT = Regex("""^\*\s+($ID)\s+$NUM\s+$NUM\s+$NUM\s+$NUM\s+(.+?)\s+->\s+($ID)(.*)$""")
    private val USE = Regex("""^@use\s+($ID)\s+($ID)\s*->\s*($ID)(?:\s+\?\s*(.+))?$""")
    private val FAIL = Regex("""^@fail\s+($ID|\*)\s*->\s*($ID)$""")
    private val IF = Regex("""^@if\s+(.+?)\s*->\s*($ID)$""")
    private val PARAM = Regex("""^@param\s+($ID)\s+(?:([+-])\s*(\d+)|=\s*(-?\d+))$""")
    private val MINIGAME = Regex("""^@minigame\s+([a-z]+)\s+(\d+)\s+(\d+)\s+(.+?)(?:\s+->\s+($ID)(?:\s+else\s+($ID))?)?$""")
    private val SHOW = Regex("""^@show\s+([a-z]+)\s+(.+)$""")
    private val SAY = Regex("""^([^:@>*#|]+?)(?:@(left|right))?:\s*(.+)$""")
    private val TRANSLATION = Regex("""^\|([a-z]{2})\s+(.+)$""")
    private val ITEM_FIELD = Regex("""^(name|desc|use):\s*(.*)$""")
    private val CHOICE_POS = Regex("""^@choicepos:([^:\s]+):([^:\s]+)$""")
    private val ID_ONLY = Regex("^$ID$")

    private class ItemBuilder(val id: String, val line: Int) {
        var name: Named? = null
        var description: Named = Named("")
        var consume = false
    }

    private class ExploreBuilder(val line: Int) {
        val hotspots = mutableListOf<Hotspot>()
        val uses = mutableListOf<UseRule>()
        val fails = mutableListOf<FailRule>()
        val useLines = mutableListOf<Int>()
        val failLines = mutableListOf<Int>()
    }

    fun parse(source: String): Story {
        val scenes = LinkedHashMap<String, MutableList<Node>>()
        val sceneLines = HashMap<String, Int>()
        val lastSide = HashMap<String, Side>()
        val characters = LinkedHashMap<String, Character>()
        val locationTitles = LinkedHashMap<String, Named>()
        val usedLocations = LinkedHashMap<String, Int>()
        val items = LinkedHashMap<String, ItemDef>()
        val sceneDroplets = LinkedHashMap<String, MutableList<DropletEffect>>()
        val seenKeys = HashMap<String, Int>()
        var scenarioId = Story.DEFAULT_SCENARIO_ID
        var scenarioVersion = 1
        var scenarioDeclared = false
        var developerEnabled = false
        var current: MutableList<Node>? = null
        var currentSceneId: String? = null
        var options: MutableList<Option>? = null
        var choiceLine = 0
        var choiceX = Node.Choice.DEFAULT_POS
        var choiceY = Node.Choice.DEFAULT_POS
        var pendingChoicePos: Pair<Float, Float>? = null
        var itemBuilder: ItemBuilder? = null
        var explore: ExploreBuilder? = null
        // Принимает строку перевода «|en ...» для последней текстовой строки; null, если переводить нечего.
        var attach: ((Language, String, Int) -> Unit)? = null

        fun closeChoice() {
            val opts = options ?: return
            if (opts.isEmpty()) throw StoryParseException("пустой @choice, нужен хотя бы один вариант «* текст -> сцена»", choiceLine)
            current!!.add(Node.Choice(opts.toList(), choiceX, choiceY))
            options = null
        }

        fun closeExplore() {
            val b = explore ?: return
            if (b.hotspots.isEmpty()) throw StoryParseException("пустой @explore, нужна хотя бы одна область «* id x y w h Название -> сцена»", b.line)
            val ids = b.hotspots.map { it.id }.toSet()
            b.uses.forEachIndexed { i, u ->
                if (u.hotspot !in ids) throw StoryParseException("@use ссылается на несуществующую область «${u.hotspot}»", b.useLines[i])
            }
            b.fails.forEachIndexed { i, f ->
                if (f.hotspot != FailRule.ANY && f.hotspot !in ids) {
                    throw StoryParseException("@fail ссылается на несуществующую область «${f.hotspot}»", b.failLines[i])
                }
            }
            current!!.add(Node.Explore(b.hotspots.toList(), b.uses.toList(), b.fails.toList()))
            explore = null
        }

        fun closeItem() {
            val b = itemBuilder ?: return
            val name = b.name ?: throw StoryParseException("у предмета «${b.id}» нет строки «name: ...»", b.line)
            items[b.id] = ItemDef(b.id, name, b.description, b.consume)
            itemBuilder = null
        }

        fun id(value: String, n: Int, what: String): String {
            if (!ID_ONLY.matches(value)) throw StoryParseException("недопустимое имя $what «$value» (только латиница, цифры и _)", n)
            return value
        }

        fun condition(text: String, n: Int): Condition =
            ConditionParser.parse(text) ?: throw StoryParseException(
                "неверное условие «$text». Допустимо: флаг, !флаг, параметр>=число, has:предмет, !has:предмет, части через &",
                n,
            )

        fun duplicate(language: Language, n: Int): Nothing =
            throw StoryParseException("перевод на язык «${language.code}» для этой строки уже задан", n)

        fun rejectKey(key: String?, n: Int) {
            if (key != null) throw StoryParseException("ключ [$key] допустим только у переводимых строк", n)
        }

        source.removePrefix("\uFEFF").lines().forEachIndexed { i, raw ->
            val n = i + 1
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEachIndexed

            if (trimmed.startsWith("|")) {
                val m = TRANSLATION.matchEntire(trimmed)
                    ?: throw StoryParseException("неверный перевод, ожидается «|en текст»", n)
                val language = Language.fromCode(m.groupValues[1])
                    ?: throw StoryParseException("неподдерживаемый язык «${m.groupValues[1]}»", n)
                if (language == Language.DEFAULT) {
                    throw StoryParseException("текст на языке «${language.code}» пишется в основной строке, не в переводе", n)
                }
                val target = attach ?: throw StoryParseException("перевод должен идти сразу под строкой, к которой он относится", n)
                target(language, m.groupValues[2].unescape(), n)
                return@forEachIndexed
            }

            attach = null

            val keyMatch = if (trimmed.startsWith("[")) {
                KEY_PREFIX.matchEntire(trimmed)
                    ?: throw StoryParseException("неверный формат ключа локализации, ожидается «[ключ] строка»", n)
            } else {
                null
            }
            val key = keyMatch?.groupValues?.get(1)
            val line = keyMatch?.groupValues?.get(2)?.trimStart() ?: trimmed
            if (key != null) {
                val prevLine = seenKeys.put(key, n)
                if (prevLine != null) throw StoryParseException("ключ [$key] уже использован в строке $prevLine", n)
            }

            // Блок @item: поля name:, desc:, use:. Заканчивается любой командой на «@».
            itemBuilder?.let { b ->
                if (!line.startsWith("@")) {
                    val m = ITEM_FIELD.matchEntire(line)
                        ?: throw StoryParseException("в блоке @item допустимы строки «name: ...», «desc: ...», «use: keep|consume»", n)
                    val value = m.groupValues[2].trim()
                    when (m.groupValues[1]) {
                        "name" -> {
                            if (value.isEmpty()) throw StoryParseException("пустое название предмета", n)
                            if (b.name != null) throw StoryParseException("name: для предмета «${b.id}» уже задано", n)
                            b.name = Named(value.unescape(), key = key)
                            attach = { lang, tr, ln ->
                                val cur = b.name!!
                                if (lang in cur.translations) duplicate(lang, ln)
                                b.name = cur.copy(translations = cur.translations + (lang to tr))
                            }
                        }
                        "desc" -> {
                            b.description = Named(value.unescape(), key = key)
                            attach = { lang, tr, ln ->
                                val cur = b.description
                                if (lang in cur.translations) duplicate(lang, ln)
                                b.description = cur.copy(translations = cur.translations + (lang to tr))
                            }
                        }
                        else -> {
                            rejectKey(key, n)
                            b.consume = when (value) {
                                "keep" -> false
                                "consume" -> true
                                else -> throw StoryParseException("use: принимает keep или consume, получено «$value»", n)
                            }
                        }
                    }
                    return@forEachIndexed
                }
                closeItem()
            }

            // Блок @explore: области «* id x y w h Название -> сцена», правила @use и @fail.
            explore?.let { b ->
                when {
                    line.startsWith("*") -> {
                        val m = HOTSPOT.matchEntire(line) ?: throw StoryParseException(
                            "неверная область, ожидается «* id x y w h Название -> сцена» или «... -> сцена ? условие»", n,
                        )
                        val g = m.groupValues
                        val hotspotId = g[1]
                        if (b.hotspots.any { it.id == hotspotId }) throw StoryParseException("область «$hotspotId» уже объявлена", n)
                        val x = g[2].toFloat(); val y = g[3].toFloat(); val w = g[4].toFloat(); val h = g[5].toFloat()
                        if (w <= 0f || h <= 0f || x + w > 1.0001f || y + h > 1.0001f) {
                            throw StoryParseException("область «$hotspotId» выходит за картинку: x+w и y+h не больше 1, w и h больше 0", n)
                        }
                        val trailing = g[8].trim()
                        val sparksMatch = Regex("""\bsparks:(\d+)\b""").find(trailing)
                        val sparks = sparksMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        val condText = trailing.replace(Regex("""\bsparks:\d+\b"""), "").trim().let {
                            if (it.startsWith("?")) it.substring(1).trim() else it
                        }
                        val cond = condText.takeIf { it.isNotEmpty() }?.let { condition(it, n) }
                        b.hotspots.add(Hotspot(hotspotId, x, y, w, h, g[6].unescape(), g[7], condition = cond, key = key, sparks = sparks))
                        val idx = b.hotspots.lastIndex
                        attach = { lang, tr, ln ->
                            val cur = b.hotspots[idx]
                            if (lang in cur.translations) duplicate(lang, ln)
                            b.hotspots[idx] = cur.copy(translations = cur.translations + (lang to tr))
                        }
                        return@forEachIndexed
                    }
                    line.startsWith("@use") -> {
                        rejectKey(key, n)
                        val m = USE.matchEntire(line) ?: throw StoryParseException("ожидается «@use предмет область -> сцена»", n)
                        val cond = m.groupValues[4].takeIf { it.isNotEmpty() }?.let { condition(it, n) }
                        b.uses.add(UseRule(m.groupValues[1], m.groupValues[2], m.groupValues[3], cond))
                        b.useLines.add(n)
                        return@forEachIndexed
                    }
                    line.startsWith("@fail") -> {
                        rejectKey(key, n)
                        val m = FAIL.matchEntire(line) ?: throw StoryParseException("ожидается «@fail область -> сцена» или «@fail * -> сцена»", n)
                        b.fails.add(FailRule(m.groupValues[1], m.groupValues[2]))
                        b.failLines.add(n)
                        return@forEachIndexed
                    }
                    else -> closeExplore()
                }
            }

            if (options != null) {
                if (line.startsWith("*")) {
                    val m = OPTION.matchEntire(line)
                        ?: throw StoryParseException("неверный вариант выбора, ожидается «* текст -> сцена» или «* текст -> сцена ? условие»", n)
                    val text = m.groupValues[1]
                    val target = m.groupValues[2]
                    val cond = m.groupValues[3].takeIf { it.isNotEmpty() }?.let { condition(it, n) }
                    val simple = cond as? Condition.Flag
                    val opts = options!!
                    val index = opts.size
                    opts.add(
                        Option(
                            text = text.unescape(),
                            target = target,
                            requiredFlag = simple?.name,
                            requireAbsent = simple?.negate ?: false,
                            condition = if (simple == null) cond else null,
                            key = key,
                        ),
                    )
                    attach = { lang, tr, ln ->
                        val cur = opts[index]
                        if (lang in cur.translations) duplicate(lang, ln)
                        opts[index] = cur.copy(translations = cur.translations + (lang to tr))
                    }
                    return@forEachIndexed
                }
                closeChoice()
            }

            if (line.startsWith("@")) {
                val parts = line.split(Regex("\\s+"), limit = 2)
                val cmd = parts[0]
                val arg = parts.getOrNull(1)?.trim().orEmpty()
                when (cmd) {
                    "@scenario" -> {
                        rejectKey(key, n)
                        if (scenarioDeclared) throw StoryParseException("@scenario уже объявлен", n)
                        val args = arg.split(Regex("\\s+"))
                        val version = args.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 1 && args.size == 2 }
                            ?: throw StoryParseException("ожидается «@scenario идентификатор версия», версия целое число от 1", n)
                        scenarioId = id(args[0], n, "сценария")
                        scenarioVersion = version
                        scenarioDeclared = true
                    }
                    "@developer" -> {
                        rejectKey(key, n)
                        if (arg.isNotEmpty()) throw StoryParseException("@developer не принимает аргументы", n)
                        if (scenes.isNotEmpty()) throw StoryParseException("@developer должен быть объявлен до первой сцены", n)
                        if (developerEnabled) throw StoryParseException("@developer уже объявлен", n)
                        developerEnabled = true
                    }
                    "@character" -> {
                        val args = arg.split(Regex("\\s+"), limit = 2)
                        if (args.size < 2) throw StoryParseException("ожидается «@character идентификатор Имя»", n)
                        val charId = id(args[0], n, "персонажа")
                        if (characters.containsKey(charId)) throw StoryParseException("персонаж «$charId» уже объявлен", n)
                        characters[charId] = Character(charId, Named(args[1].unescape(), key = key))
                        attach = { lang, tr, ln ->
                            val cur = characters.getValue(charId)
                            if (lang in cur.name.translations) duplicate(lang, ln)
                            characters[charId] = cur.copy(name = cur.name.copy(translations = cur.name.translations + (lang to tr)))
                        }
                    }
                    "@item" -> {
                        rejectKey(key, n)
                        val itemId = id(arg, n, "предмета")
                        if (items.containsKey(itemId)) throw StoryParseException("предмет «$itemId» уже объявлен", n)
                        itemBuilder = ItemBuilder(itemId, n)
                    }
                    "@scene" -> {
                        rejectKey(key, n)
                        closeChoice()
                        val name = id(arg, n, "сцены")
                        if (scenes.containsKey(name)) throw StoryParseException("сцена «$name» уже объявлена в строке ${sceneLines[name]}", n)
                        current = mutableListOf<Node>().also { scenes[name] = it }
                        currentSceneId = name
                        sceneLines[name] = n
                    }
                    else -> {
                        val scene = current ?: throw StoryParseException("команда $cmd вне сцены, сначала нужна «@scene имя»", n)
                        when (cmd) {
                            "@choicepos" -> {
                                rejectKey(key, n)
                                val m = CHOICE_POS.matchEntire(line)
                                    ?: throw StoryParseException("ожидается «@choicepos:X:Y», где X и Y числа от 0.0 до 1.0", n)
                                val x = m.groupValues[1].toFloatOrNull()?.takeIf { it.isFinite() }
                                    ?: throw StoryParseException("координата X в @choicepos должна быть числом от 0.0 до 1.0", n)
                                val y = m.groupValues[2].toFloatOrNull()?.takeIf { it.isFinite() }
                                    ?: throw StoryParseException("координата Y в @choicepos должна быть числом от 0.0 до 1.0", n)
                                if (x !in 0f..1f || y !in 0f..1f) {
                                    throw StoryParseException("координаты @choicepos должны быть от 0.0 до 1.0", n)
                                }
                                pendingChoicePos = (if (x == 0f) 0f else x) to (if (y == 0f) 0f else y)
                            }
                            "@choice" -> {
                                rejectKey(key, n)
                                val pos = pendingChoicePos
                                pendingChoicePos = null
                                choiceX = pos?.first ?: Node.Choice.DEFAULT_POS
                                choiceY = pos?.second ?: Node.Choice.DEFAULT_POS
                                options = mutableListOf()
                                choiceLine = n
                            }
                            "@explore" -> { rejectKey(key, n); pendingChoicePos = null; explore = ExploreBuilder(n) }
                            "@droplet" -> {
                                rejectKey(key, n)
                                val params = LinkedHashMap<String, String>()
                                for (token in arg.split(Regex("\\s+"))) {
                                    val pair = token.split("=", limit = 2)
                                    if (pair.size != 2 || pair[0] !in setOf("dir", "len", "speed", "count", "floor")) {
                                        throw StoryParseException("ожидается «@droplet dir=down len=1.5 speed=4.0 count=6 [floor=0.82]»", n)
                                    }
                                    if (params.put(pair[0], pair[1]) != null) {
                                        throw StoryParseException("параметр «${pair[0]}» в @droplet указан повторно", n)
                                    }
                                }
                                if (!params.keys.containsAll(setOf("dir", "len", "speed", "count"))) {
                                    throw StoryParseException("@droplet требует dir, len, speed и count; floor необязателен", n)
                                }
                                val direction = when (params.getValue("dir")) {
                                    "right" -> DropletDirection.RIGHT
                                    "left" -> DropletDirection.LEFT
                                    "up" -> DropletDirection.UP
                                    "down" -> DropletDirection.DOWN
                                    else -> throw StoryParseException("dir в @droplet должен быть right, left, up или down", n)
                                }
                                val length = params.getValue("len").toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }
                                    ?: throw StoryParseException("len в @droplet должен быть положительным числом", n)
                                val speed = params.getValue("speed").toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }
                                    ?: throw StoryParseException("speed в @droplet должен быть положительным числом", n)
                                val count = params.getValue("count").toIntOrNull()?.takeIf { it in 1..100 }
                                    ?: throw StoryParseException("count в @droplet должен быть целым числом от 1 до 100", n)
                                val floor = params["floor"]?.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f }
                                    ?: if ("floor" in params) throw StoryParseException("floor в @droplet должен быть числом от 0 до 1", n) else null
                                if (floor != null && direction != DropletDirection.DOWN) {
                                    throw StoryParseException("floor в @droplet поддерживается только при dir=down", n)
                                }
                                val sceneId = currentSceneId ?: throw StoryParseException("@droplet допустим только внутри сцены", n)
                                sceneDroplets.getOrPut(sceneId) { mutableListOf() }
                                    .add(DropletEffect(direction, length, speed, count, floor))
                            }
                            "@use", "@fail" -> throw StoryParseException("$cmd допустим только внутри блока @explore", n)
                            "@goto" -> { rejectKey(key, n); pendingChoicePos = null; scene.add(Node.Goto(id(arg, n, "сцены"))) }
                            "@set" -> { rejectKey(key, n); scene.add(Node.SetFlag(id(arg, n, "флага"))) }
                            "@end" -> { rejectKey(key, n); pendingChoicePos = null; scene.add(Node.End) }
                            "@cast" -> {
                                rejectKey(key, n)
                                scene.add(
                                    Node.Cast(
                                        arg.split(Regex("\\s+")).filter { it.isNotEmpty() }.map { token ->
                                            val p = token.split(":")
                                            if (p.size !in 2..5) {
                                                throw StoryParseException("ожидается «character:x[:bottom][:scale][:f]», получено «$token»", n)
                                            }

                                            val x = p[1].toFloatOrNull()?.takeIf { it in 0f..1f }
                                                ?: throw StoryParseException("x в «$token» должен быть числом от 0 до 1", n)

                                            val hasFlip = p.last() == "f"
                                            if (hasFlip && p.size == 2) {
                                                throw StoryParseException("неверный формат «$token»", n)
                                            }

                                            // Парсим bottom, scale в зависимости от наличия 'f'
                                            var bottom: Float? = null
                                            var scale = 1.0f

                                            when {
                                                p.size == 2 -> {} // character:x
                                                p.size == 3 && hasFlip -> {} // character:x:f
                                                p.size == 3 -> { // character:x:bottom
                                                    if (p[2] != "_") {
                                                        bottom = p[2].toFloatOrNull()?.takeIf { it in 0f..1f }
                                                            ?: throw StoryParseException("bottom в «$token» должен быть числом от 0 до 1 или '_'", n)
                                                    }
                                                }
                                                p.size == 4 && hasFlip -> { // character:x:bottom:f
                                                    if (p[2] != "_") {
                                                        bottom = p[2].toFloatOrNull()?.takeIf { it in 0f..1f }
                                                            ?: throw StoryParseException("bottom в «$token» должен быть числом от 0 до 1 или '_'", n)
                                                    }
                                                }
                                                p.size == 4 -> { // character:x:bottom:scale
                                                    if (p[2] != "_") {
                                                        bottom = p[2].toFloatOrNull()?.takeIf { it in 0f..1f }
                                                            ?: throw StoryParseException("bottom в «$token» должен быть числом от 0 до 1 или '_'", n)
                                                    }
                                                    scale = p[3].toFloatOrNull()?.takeIf { it > 0f }
                                                        ?: throw StoryParseException("scale в «$token» должен быть положительным числом", n)
                                                }
                                                p.size == 5 && hasFlip -> { // character:x:bottom:scale:f
                                                    if (p[2] != "_") {
                                                        bottom = p[2].toFloatOrNull()?.takeIf { it in 0f..1f }
                                                            ?: throw StoryParseException("bottom в «$token» должен быть числом от 0 до 1 или '_'", n)
                                                    }
                                                    scale = p[3].toFloatOrNull()?.takeIf { it > 0f }
                                                        ?: throw StoryParseException("scale в «$token» должен быть положительным числом", n)
                                                }
                                                else -> throw StoryParseException("неверный формат «$token»", n)
                                            }

                                            CastMember(id(p[0], n, "персонажа"), x, hasFlip, bottom, scale)
                                        },
                                    ),
                                )
                            }
                            "@reset" -> {
                                rejectKey(key, n)
                                scene.add(
                                    Node.Reset(arg.split(Regex("\\s+")).filter { it.isNotEmpty() }.map { id(it, n, "флага") }.toSet()),
                                )
                            }
                            "@minigame" -> {
                                val m = MINIGAME.matchEntire(line) ?: throw StoryParseException(
                                    "ожидается «@minigame вид число секунды Подпись» с необязательным «-> успех» и «else провал»", n,
                                )
                                val g = m.groupValues
                                val kind = MinigameKind.fromCode(g[1]) ?: throw StoryParseException(
                                    "неизвестная мини-игра «${g[1]}», допустимо: ${MinigameKind.entries.joinToString { it.code }}", n,
                                )
                                val count = g[2].toIntOrNull() ?: throw StoryParseException("слишком большое число", n)
                                val seconds = g[3].toIntOrNull() ?: throw StoryParseException("слишком большое число секунд", n)
                                val range = when (kind) {
                                    MinigameKind.WAKE -> 3..40
                                    MinigameKind.BADGE -> 1..1
                                    MinigameKind.CRATE -> 2..40
                                    MinigameKind.FIGHT -> 3..60
                                    MinigameKind.WIRES -> 2..6
                                    MinigameKind.DRINKS -> 2..30
                                    MinigameKind.SURVIVE -> 3..60
                                    MinigameKind.HIDE -> 1..20
                                    MinigameKind.HACK -> 2..20
                                    MinigameKind.STEALTH -> 1..20
                                    MinigameKind.LIFT -> 1..20
                                }
                                if (count !in range) throw StoryParseException("для «${kind.code}» число должно быть от ${range.first} до ${range.last}", n)
                                if ((kind == MinigameKind.FIGHT || kind == MinigameKind.SURVIVE) && seconds < 1) {
                                    throw StoryParseException("для «${kind.code}» нужно ограничение по времени: секунд не меньше 1", n)
                                }
                                val ok = g[5].ifEmpty { null }
                                val fail = g[6].ifEmpty { null }
                                scene.add(Node.Minigame(kind, count, seconds, g[4].unescape(), ok, fail, key = key))
                                val idx = scene.lastIndex
                                attach = { lang, tr, ln ->
                                    val cur = scene[idx] as Node.Minigame
                                    if (lang in cur.translations) duplicate(lang, ln)
                                    scene[idx] = cur.copy(translations = cur.translations + (lang to tr))
                                }
                            }
                            "@show" -> {
                                val m = SHOW.matchEntire(line) ?: throw StoryParseException("ожидается «@show вид Текст»", n)
                                val kind = ShowKind.fromCode(m.groupValues[1]) ?: throw StoryParseException(
                                    "неизвестная вставка «${m.groupValues[1]}», допустимо: ${ShowKind.entries.joinToString { it.code }}", n,
                                )
                                scene.add(Node.Show(kind, m.groupValues[2].unescape(), key = key))
                                val idx = scene.lastIndex
                                attach = { lang, tr, ln ->
                                    val cur = scene[idx] as Node.Show
                                    if (lang in cur.translations) duplicate(lang, ln)
                                    scene[idx] = cur.copy(translations = cur.translations + (lang to tr))
                                }
                            }
                            "@give" -> { rejectKey(key, n); scene.add(Node.Give(id(arg, n, "предмета"))) }
                            "@take" -> { rejectKey(key, n); scene.add(Node.Take(id(arg, n, "предмета"))) }
                            "@param" -> {
                                rejectKey(key, n)
                                val m = PARAM.matchEntire(line)
                                    ?: throw StoryParseException("ожидается «@param имя +N», «@param имя -N» или «@param имя =N»", n)
                                val (name, sign, magnitude, absolute) = m.destructured
                                val node = if (absolute.isNotEmpty()) {
                                    Node.ChangeParam(name, ParamMode.SET, absolute.toIntOrNull() ?: throw StoryParseException("слишком большое число", n))
                                } else {
                                    val value = magnitude.toIntOrNull() ?: throw StoryParseException("слишком большое число", n)
                                    Node.ChangeParam(name, ParamMode.ADD, if (sign == "-") -value else value)
                                }
                                scene.add(node)
                            }
                            "@location" -> {
                                val args = arg.split(Regex("\\s+"), limit = 2)
                                val locId = id(args[0], n, "локации")
                                scene.add(Node.SetLocation(locId))
                                usedLocations.putIfAbsent(locId, n)
                                if (args.size == 2) {
                                    val title = args[1].unescape()
                                    val existing = locationTitles[locId]
                                    if (existing != null) {
                                        if (key != null || existing.name != title) {
                                            throw StoryParseException("название локации «$locId» уже задано", n)
                                        }
                                    } else {
                                        locationTitles[locId] = Named(title, key = key)
                                        attach = { lang, tr, ln ->
                                            val cur = locationTitles.getValue(locId)
                                            if (lang in cur.translations) duplicate(lang, ln)
                                            locationTitles[locId] = cur.copy(translations = cur.translations + (lang to tr))
                                        }
                                    }
                                } else {
                                    rejectKey(key, n)
                                }
                            }
                            "@if" -> {
                                rejectKey(key, n)
                                val m = IF.matchEntire(line)
                                    ?: throw StoryParseException("ожидается «@if условие -> сцена»", n)
                                val cond = condition(m.groupValues[1], n)
                                val target = m.groupValues[2]
                                scene.add(if (cond is Condition.Flag) Node.IfGoto(cond.name, cond.negate, target) else Node.IfWhen(cond, target))
                            }
                            else -> throw StoryParseException("неизвестная команда $cmd", n)
                        }
                    }
                }
                return@forEachIndexed
            }

            val scene = current ?: throw StoryParseException("текст вне сцены, сначала нужна «@scene имя»", n)
            if (line.startsWith(">")) {
                val idx = addSay(scene, null, Side.NONE, line.substring(1).trim().unescape(), key)
                attach = sayAttach(scene, idx) { lang, ln -> duplicate(lang, ln) }
                return@forEachIndexed
            }
            val m = SAY.matchEntire(line)
                ?: throw StoryParseException("не удалось разобрать строку: «$line». Реплика пишется «Имя: текст», рассказчик «> текст»", n)
            val (name, side, text) = m.destructured
            val speaker = name.trim()
            val resolved = when (side) {
                "left" -> Side.LEFT
                "right" -> Side.RIGHT
                else -> lastSide[speaker] ?: Side.LEFT
            }
            lastSide[speaker] = resolved
            val idx = addSay(scene, speaker, resolved, text.unescape(), key)
            attach = sayAttach(scene, idx) { lang, ln -> duplicate(lang, ln) }
        }
        closeItem()
        closeChoice()
        closeExplore()
        validate(scenes, usedLocations, locationTitles, items)
        return Story(
            scenes,
            scenarioId,
            scenarioVersion,
            characters,
            locationTitles,
            items,
            developerEnabled,
            sceneDroplets.mapValues { it.value.toList() },
        )
    }

    private fun addSay(scene: MutableList<Node>, speaker: String?, side: Side, text: String, key: String?): Int {
        scene.add(Node.Say(speaker, side, text, key = key))
        return scene.lastIndex
    }

    private fun sayAttach(
        scene: MutableList<Node>,
        index: Int,
        onDuplicate: (Language, Int) -> Nothing,
    ): (Language, String, Int) -> Unit = { lang, tr, ln ->
        val cur = scene[index] as Node.Say
        if (lang in cur.translations) onDuplicate(lang, ln)
        scene[index] = cur.copy(translations = cur.translations + (lang to tr))
    }

    private fun String.unescape() = replace("\\n", "\n")

    private fun validate(
        scenes: Map<String, List<Node>>,
        usedLocations: Map<String, Int>,
        locationTitles: Map<String, Named>,
        items: Map<String, ItemDef>,
    ) {
        if (!scenes.containsKey(Story.START)) throw StoryParseException("нет сцены «${Story.START}»")
        for ((name, nodes) in scenes) {
            if (nodes.isEmpty()) throw StoryParseException("сцена «$name» пуста")
            val last = nodes.last()
            val endsWithMinigameJump = last is Node.Minigame && last.okTarget != null
            if (last !is Node.End && last !is Node.Goto && last !is Node.Choice && last !is Node.Explore && !endsWithMinigameJump) {
                throw StoryParseException("сцена «$name» не завершена: последней командой должна быть @end, @goto, @choice, @explore или @minigame с «-> сцена»")
            }
            for (node in nodes) {
                val targets = when (node) {
                    is Node.Goto -> listOf(node.target)
                    is Node.IfGoto -> listOf(node.target)
                    is Node.IfWhen -> listOf(node.target)
                    is Node.Choice -> node.options.map { it.target }
                    is Node.Explore -> node.hotspots.map { it.target } + node.uses.map { it.target } + node.fails.map { it.target }
                    is Node.Minigame -> listOfNotNull(node.okTarget, node.failTarget)
                    else -> emptyList()
                }
                for (t in targets) {
                    if (!scenes.containsKey(t)) throw StoryParseException("сцена «$name» ссылается на несуществующую сцену «$t»")
                }
                if (node is Node.Explore) {
                    for (use in node.uses) {
                        if (!items.containsKey(use.item)) {
                            throw StoryParseException("в сцене «$name» @use использует необъявленный предмет «${use.item}», объявите его через @item")
                        }
                    }
                }
            }
        }
        for ((locId, line) in usedLocations) {
            if (!locationTitles.containsKey(locId)) {
                throw StoryParseException("у локации «$locId» нет названия, задайте его при первом использовании: «@location $locId Название»", line)
            }
        }
    }
}
