package ru.uralgamebuilding.ovnezey.engine

import java.util.zip.CRC32

/** Содержимое сохранения. [scenarioId] и [scenarioVersion] равны null для сохранений старого формата v1. */
data class SaveData(
    val state: GameState,
    val scenarioId: String?,
    val scenarioVersion: Int?,
    val savedAtMillis: Long = 0L,
)

enum class InvalidReason { EMPTY, UNRECOGNIZED, CORRUPTED, NEWER_FORMAT }

sealed interface DecodeResult {
    /** [migratedFromVersion] не null, если сохранение было в старом формате и преобразовано. */
    data class Ok(val data: SaveData, val migratedFromVersion: Int? = null) : DecodeResult
    data class Invalid(val reason: InvalidReason, val detail: String? = null) : DecodeResult
}

/**
 * Формат сохранения v2: текст в UTF-8, строки `ключ=значение`, последняя строка `crc32=` проверяет целостность.
 * Неизвестные ключи читаются и игнорируются, поэтому в v2 можно добавлять необязательные поля.
 */
object SaveFormat {
    const val CURRENT_VERSION = 2
    private const val HEADER = "OVNSAVE"
    private val ID = Regex("[A-Za-z0-9_]+")

    fun encode(data: SaveData): String {
        val s = data.state
        val body = buildString {
            append("$HEADER $CURRENT_VERSION\n")
            append("scenario=${data.scenarioId.orEmpty()}\n")
            append("version=${data.scenarioVersion ?: 0}\n")
            append("saved=${data.savedAtMillis}\n")
            append("scene=${s.scene}\n")
            append("index=${s.index}\n")
            append("location=${s.location.orEmpty()}\n")
            append("flags=${s.flags.sorted().joinToString(",")}\n")
            append("params=${s.params.toSortedMap().entries.joinToString(",") { "${it.key}:${it.value}" }}\n")
            append("inventory=${s.inventory.sorted().joinToString(",")}\n")
            append("cast=${s.cast.joinToString(",") {
                buildString {
                    append(it.id)
                    append(":")
                    append(it.x)
                    it.bottom?.let { bottom ->
                        append(":")
                        append(bottom)
                    }
                    if (it.scale != 1.0f) {
                        if (it.bottom == null) append(":_") // placeholder
                        append(":")
                        append(it.scale)
                    }
                    if (it.flip) append(":f")
                }
            }}\n")
            if (s.rareDed != null) append("rare_ded=${if (s.rareDed) 1 else 0}\n")
        }
        return body + "crc32=${crc(body)}\n"
    }

    fun decode(text: String?): DecodeResult {
        if (text == null || text.isBlank()) return DecodeResult.Invalid(InvalidReason.EMPTY)
        val trimmed = text.removePrefix("\uFEFF")
        if (trimmed.startsWith("v1|")) return decodeLegacy(trimmed.trim())
        if (!trimmed.startsWith("$HEADER ")) return DecodeResult.Invalid(InvalidReason.UNRECOGNIZED)
        return decodeV2(trimmed)
    }

    private fun decodeLegacy(text: String): DecodeResult {
        val state = GameState.decode(text) ?: return DecodeResult.Invalid(InvalidReason.CORRUPTED, "v1")
        return DecodeResult.Ok(SaveData(state, null, null, 0L), migratedFromVersion = 1)
    }

    private fun decodeV2(text: String): DecodeResult {
        val lines = text.replace("\r\n", "\n").split("\n").dropLastWhile { it.isEmpty() }
        val version = lines.first().removePrefix("$HEADER ").trim().toIntOrNull()
            ?: return DecodeResult.Invalid(InvalidReason.UNRECOGNIZED)
        if (version > CURRENT_VERSION) return DecodeResult.Invalid(InvalidReason.NEWER_FORMAT, version.toString())
        if (version < CURRENT_VERSION) return DecodeResult.Invalid(InvalidReason.UNRECOGNIZED)

        val crcLine = lines.last()
        if (!crcLine.startsWith("crc32=")) return corrupted("нет контрольной суммы")
        val body = lines.dropLast(1).joinToString("") { it + "\n" }
        if (crcLine.removePrefix("crc32=") != crc(body)) return corrupted("контрольная сумма не совпала")

        val fields = HashMap<String, String>()
        for (line in lines.drop(1).dropLast(1)) {
            val eq = line.indexOf('=')
            if (eq <= 0) return corrupted("строка без ключа: $line")
            fields[line.substring(0, eq)] = line.substring(eq + 1)
        }
        return try {
            val scenario = fields["scenario"]?.takeIf { ID.matches(it) } ?: return corrupted("scenario")
            val scenarioVersion = fields["version"]?.toIntOrNull()?.takeIf { it >= 0 } ?: return corrupted("version")
            val saved = (fields["saved"] ?: "0").toLongOrNull()?.takeIf { it >= 0 } ?: return corrupted("saved")
            val scene = fields["scene"]?.takeIf { ID.matches(it) } ?: return corrupted("scene")
            val index = fields["index"]?.toIntOrNull()?.takeIf { it >= 0 } ?: return corrupted("index")
            val location = (fields["location"] ?: "").takeIf { it.isEmpty() || ID.matches(it) } ?: return corrupted("location")
            val flags = parseIds(fields["flags"]) ?: return corrupted("flags")
            val inventory = parseIds(fields["inventory"]) ?: return corrupted("inventory")
            val params = parseParams(fields["params"]) ?: return corrupted("params")
            val cast = parseCast(fields["cast"]) ?: return corrupted("cast")
            val rareDed = when (fields["rare_ded"]) {
                null -> null
                "1" -> true
                "0" -> false
                else -> return corrupted("rare_ded")
            }
            DecodeResult.Ok(
                SaveData(
                    GameState(scene, index, flags, params, inventory, location.ifEmpty { null }, cast, rareDed),
                    scenario,
                    scenarioVersion,
                    saved,
                ),
            )
        } catch (e: NumberFormatException) {
            corrupted("число")
        }
    }

    private fun parseIds(text: String?): Set<String>? {
        if (text.isNullOrEmpty()) return emptySet()
        val parts = text.split(",")
        return if (parts.all { ID.matches(it) }) parts.toSet() else null
    }

    private fun parseCast(text: String?): List<CastMember>? {
        if (text.isNullOrEmpty()) return emptyList()
        return text.split(",").map { token ->
            val p = token.split(":")
            if (p.size !in 2..5 || !ID.matches(p[0])) return null

            val x = p[1].toFloatOrNull()?.takeIf { it in 0f..1f } ?: return null
            val hasFlip = p.last() == "f"
            if (hasFlip && p.size == 2) return null

            var bottom: Float? = null
            var scale = 1.0f

            when {
                p.size == 2 -> {} // id:x
                p.size == 3 && hasFlip -> {} // id:x:f
                p.size == 3 -> { // id:x:bottom
                    bottom = p[2].toFloatOrNull()?.takeIf { it in 0f..1f } ?: return null
                }
                p.size == 4 && hasFlip -> { // id:x:bottom:f
                    bottom = p[2].toFloatOrNull()?.takeIf { it in 0f..1f } ?: return null
                }
                p.size == 4 -> { // id:x:bottom:scale OR id:x:_:scale
                    if (p[2] == "_") {
                        bottom = null
                    } else {
                        bottom = p[2].toFloatOrNull()?.takeIf { it in 0f..1f } ?: return null
                    }
                    scale = p[3].toFloatOrNull()?.takeIf { it > 0f } ?: return null
                }
                p.size == 5 && hasFlip -> { // id:x:bottom:scale:f OR id:x:_:scale:f
                    if (p[2] == "_") {
                        bottom = null
                    } else {
                        bottom = p[2].toFloatOrNull()?.takeIf { it in 0f..1f } ?: return null
                    }
                    scale = p[3].toFloatOrNull()?.takeIf { it > 0f } ?: return null
                }
                else -> return null
            }

            CastMember(p[0], x, hasFlip, bottom, scale)
        }
    }

    private fun parseParams(text: String?): Map<String, Int>? {
        if (text.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, Int>()
        for (pair in text.split(",")) {
            val colon = pair.indexOf(':')
            if (colon <= 0) return null
            val name = pair.substring(0, colon)
            val value = pair.substring(colon + 1).toIntOrNull() ?: return null
            if (!ID.matches(name)) return null
            result[name] = value
        }
        return result
    }

    private fun corrupted(detail: String) = DecodeResult.Invalid(InvalidReason.CORRUPTED, detail)

    private fun crc(body: String): String {
        val crc = CRC32()
        crc.update(body.toByteArray(Charsets.UTF_8))
        return "%08X".format(crc.value)
    }
}

/** Запись в старом формате v1. Используется только в тестах миграции. */
object LegacySaveV1 {
    fun encode(state: GameState): String = "v1|${state.scene}|${state.index}|${state.flags.sorted().joinToString(",")}"
}
