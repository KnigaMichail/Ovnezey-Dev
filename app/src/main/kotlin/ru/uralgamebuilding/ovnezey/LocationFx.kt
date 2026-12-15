package ru.uralgamebuilding.ovnezey

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import java.io.IOException
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import ru.uralgamebuilding.ovnezey.engine.DropletDirection

/**
 * Анимации и спрайты поверх фона локации. Описание лежит в `locations/<id>.fx`, по одной команде в строке,
 * координаты и размеры в долях сцены, пути к спрайтам относительно `sprites/` без `.png`. Неверные строки пропускаются.
 *
 * ```
 * fan x y размер_рамки градусов_в_секунду     # вентилятор
 * sparks x y                                    # вспышки искр
 * droplet dir len speed count                   # капли: направление, длина и скорость в логических пикселях, число капель
 * smoke x y ширина RRGGBB скорость              # дым
 * sprite путь x y ширина                        # картинка по центру (вывеска, баннер)
 * prop путь x y ширина глубина угол отражение     # предмет: центр x/y, ширина, глубина 0..1, угол, none/x/y/xy
 * standee путь x низ высота                     # персонаж в полный рост, низ по нижней границе
 * walker путь низ высота скорость фаза          # силуэт идёт поперёк сцены, появляется и исчезает
 * floor y                                       # линия пола для персонажей из @cast (по умолчанию 0.90)
 * castheight h                                  # рост персонажей из @cast в долях высоты сцены (по умолчанию 0.50)
 * ```
 */
sealed interface LocationFx {
    /** Вентилятор: [size] это ширина рамки в долях ширины сцены, [speed] градусов в секунду. */
    data class Fan(val cx: Float, val cy: Float, val size: Float, val speed: Float) : LocationFx

    data class Sparks(val x: Float, val y: Float) : LocationFx

    data class Droplet(
        val direction: DropletDirection,
        val length: Float,
        val speed: Float,
        val count: Int,
        val floor: Float? = null,
    ) : LocationFx

    data class Smoke(val x: Float, val y: Float, val width: Float, val color: Int, val speed: Float) : LocationFx

    data class Sprite(val path: String, val cx: Float, val cy: Float, val width: Float) : LocationFx

    /** Статический предмет. Размер задаётся шириной, высота сохраняет пропорции исходного PNG. */
    data class Prop(
        val path: String,
        val cx: Float,
        val cy: Float,
        val width: Float,
        val depth: Float,
        val rotation: Float = 0f,
        val flipX: Boolean = false,
        val flipY: Boolean = false,
    ) : LocationFx

    data class Standee(val path: String, val cx: Float, val bottom: Float, val height: Float) : LocationFx

    data class Walker(val path: String, val bottom: Float, val height: Float, val speed: Float, val phase: Float) : LocationFx

    data class Floor(val y: Float) : LocationFx

    data class CastHeight(val h: Float) : LocationFx

    companion object {
        fun load(context: Context, locationId: String): List<LocationFx> {
            val text = try {
                context.assets.open("locations/$locationId.fx").bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (e: IOException) {
                return emptyList()
            }
            return parse(text)
        }

        fun parse(text: String): List<LocationFx> = text.lineSequence().mapNotNull { raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@mapNotNull null
            val p = line.split(Regex("\\s+"))
            try {
                when (p[0]) {
                    "fan" -> Fan(p[1].toFloat(), p[2].toFloat(), p[3].toFloat(), p.getOrNull(4)?.toFloat() ?: 200f)
                    "sparks" -> Sparks(p[1].toFloat(), p[2].toFloat())
                    "smoke" -> Smoke(p[1].toFloat(), p[2].toFloat(), p[3].toFloat(), Color.parseColor("#" + p[4]), p.getOrNull(5)?.toFloat() ?: 0.1f)
                    "sprite" -> Sprite(p[1], p[2].toFloat(), p[3].toFloat(), p[4].toFloat())
                    "prop" -> {
                        val cx = p[2].toFloat()
                        val cy = p[3].toFloat()
                        val width = p[4].toFloat()
                        val depth = p[5].toFloat()
                        val rotation = p[6].toFloat()
                        val flip = p[7]
                        if (!cx.isFinite() || !cy.isFinite() || !width.isFinite() || !depth.isFinite() ||
                            !rotation.isFinite() || width <= 0f || depth !in 0f..1f || flip !in setOf("none", "x", "y", "xy") ||
                            !Regex("[A-Za-z0-9_/-]+").matches(p[1]) || p[1].contains("..")) null
                        else Prop(p[1], cx, cy, width, depth, rotation, flip == "x" || flip == "xy", flip == "y" || flip == "xy")
                    }
                    "standee" -> Standee(p[1], p[2].toFloat(), p[3].toFloat(), p[4].toFloat())
                    "floor" -> Floor(p[1].toFloat())
                    "castheight" -> CastHeight(p[1].toFloat())
                    "walker" -> Walker(p[1], p[2].toFloat(), p[3].toFloat(), p[4].toFloat(), p.getOrNull(5)?.toFloat() ?: 0f)
                    else -> null
                }
            } catch (e: RuntimeException) {
                null
            }
        }.toList()
    }
}

/** Рисование [LocationFx] в прямоугольнике сцены. Спрайты читаются из `sprites/` и кешируются. */
class LocationFxPainter(private val context: Context) {
    private val cache = HashMap<String, Bitmap?>()
    private val spritePaint = Paint().apply { isFilterBitmap = true; isAntiAlias = false }
    private val paint = Paint().apply { isAntiAlias = false }
    private val dst = RectF()

    private fun bmp(path: String): Bitmap? = cache.getOrPut(path) { AssetImages.bitmap(context, "sprites/$path.png") }

    /** [alpha] общая прозрачность слоя; [timeMs] время анимации (для вывесок это ещё и появление по очереди). */
    fun draw(canvas: Canvas, fx: List<LocationFx>, scene: Rect, timeMs: Long, alpha: Float = 1f) {
        val w = scene.width().toFloat()
        val h = scene.height().toFloat()
        val px = scene.width() / 320f
        for ((index, e) in fx.withIndex()) when (e) {
            is LocationFx.Fan -> drawFan(canvas, e, scene, w, h, timeMs)
            is LocationFx.Sparks -> drawSparks(canvas, e, scene, w, h, px, timeMs)
            is LocationFx.Droplet -> drawDroplets(canvas, e, index, scene, w, h, px, timeMs, alpha)
            is LocationFx.Smoke -> drawSmoke(canvas, e, scene, w, h, px, timeMs)
            is LocationFx.Sprite -> drawSign(canvas, e, index, scene, w, h, timeMs, alpha)
            is LocationFx.Prop -> {}
            is LocationFx.Standee -> drawStandee(canvas, e, scene, w, h, alpha)
            is LocationFx.Walker -> drawWalker(canvas, e, index, scene, w, h, timeMs, alpha)
            is LocationFx.Floor, is LocationFx.CastHeight -> {}
        }
    }

    /** Персонажи в полный рост из `@cast`: спрайты `sprites/chars/<id>.png`, пол и рост берутся из `.fx` локации. */
    fun drawDepthLayers(canvas: Canvas, cast: List<ru.uralgamebuilding.ovnezey.engine.CastMember>, fx: List<LocationFx>, scene: Rect) {
        val floor = fx.filterIsInstance<LocationFx.Floor>().firstOrNull()?.y ?: 0.90f
        val height = fx.filterIsInstance<LocationFx.CastHeight>().firstOrNull()?.h ?: 0.50f
        val w = scene.width().toFloat()
        val h = scene.height().toFloat()
        val layers = mutableListOf<Pair<Float, () -> Unit>>()
        fx.filterIsInstance<LocationFx.Prop>().forEach { prop ->
            layers += prop.depth to { drawProp(canvas, prop, scene, w, h) }
        }
        cast.forEach { member ->
            val depth = member.bottom ?: floor
            layers += depth to { drawCastMember(canvas, member, scene, w, h, floor, height) }
        }
        layers.sortedBy { it.first }.forEach { it.second.invoke() }
    }

    private fun drawCastMember(canvas: Canvas, m: ru.uralgamebuilding.ovnezey.engine.CastMember, scene: Rect, w: Float, h: Float, floor: Float, height: Float) {
        val b = bmp("chars/${m.id}") ?: return
        val hpx = height * (HEIGHT_FACTOR[m.id] ?: 1f) * m.scale * h
        val wpx = hpx * b.width / b.height
        val cx = scene.left + m.x * w
        val bottom = scene.top + (m.bottom ?: floor) * h
        canvas.save()
        if (m.flip) canvas.scale(-1f, 1f, cx, bottom)
        canvas.drawBitmap(b, null, RectF(cx - wpx / 2, bottom - hpx, cx + wpx / 2, bottom), spritePaint)
        canvas.restore()
    }

    private fun drawProp(canvas: Canvas, p: LocationFx.Prop, scene: Rect, w: Float, h: Float) {
        val b = bmp(p.path) ?: return
        val width = p.width * w
        val height = width * b.height / b.width
        val cx = scene.left + p.cx * w
        val cy = scene.top + p.cy * h
        val target = RectF(cx - width / 2f, cy - height / 2f, cx + width / 2f, cy + height / 2f)
        canvas.save()
        canvas.rotate(p.rotation, cx, cy)
        canvas.scale(if (p.flipX) -1f else 1f, if (p.flipY) -1f else 1f, cx, cy)
        canvas.drawBitmap(b, null, target, spritePaint)
        canvas.restore()
    }

    private fun drawFan(canvas: Canvas, f: LocationFx.Fan, scene: Rect, w: Float, h: Float, t: Long) {
        val b = bmp("fan_blades") ?: return
        val c = bmp("fan_cover") ?: return
        // Рамка занимает около 77% квадрата спрайта, лопасти немного меньше рамки.
        val half = f.size * w / FRAME_FILL / 2f
        val cx = scene.left + f.cx * w
        val cy = scene.top + f.cy * h
        dst.set(cx - half, cy - half, cx + half, cy + half)
        val bladeHalf = half * BLADE_SCALE
        canvas.save()
        canvas.clipRect(dst)
        canvas.rotate((t / 1000f * f.speed) % 360f, cx, cy)
        canvas.drawBitmap(b, null, RectF(cx - bladeHalf, cy - bladeHalf, cx + bladeHalf, cy + bladeHalf), spritePaint)
        canvas.restore()
        canvas.drawBitmap(c, null, dst, spritePaint)
    }

    private fun drawSign(canvas: Canvas, s: LocationFx.Sprite, index: Int, scene: Rect, w: Float, h: Float, t: Long, alpha: Float) {
        val b = bmp(s.path) ?: return
        val appear = ((t - index * 140L) / 500f).coerceIn(0f, 1f)
        val flick = if ((t / (600L + (index * 97L) % 500L)) % 13L == 0L) 0.45f else 1f
        val a = alpha * appear * flick
        if (a <= 0.01f) return
        val width = s.width * w
        val height = width * b.height / b.width
        val cx = scene.left + s.cx * w
        val cy = scene.top + s.cy * h
        spritePaint.alpha = (255 * a).toInt()
        canvas.drawBitmap(b, null, RectF(cx - width / 2, cy - height / 2, cx + width / 2, cy + height / 2), spritePaint)
        spritePaint.alpha = 255
    }

    private fun drawStandee(canvas: Canvas, s: LocationFx.Standee, scene: Rect, w: Float, h: Float, alpha: Float) {
        val b = bmp(s.path) ?: return
        val height = s.height * h
        val width = height * b.width / b.height
        val cx = scene.left + s.cx * w
        val bottom = scene.top + s.bottom * h
        spritePaint.alpha = (255 * alpha).toInt()
        canvas.drawBitmap(b, null, RectF(cx - width / 2, bottom - height, cx + width / 2, bottom), spritePaint)
        spritePaint.alpha = 255
    }

    private fun drawWalker(canvas: Canvas, s: LocationFx.Walker, index: Int, scene: Rect, w: Float, h: Float, t: Long, alpha: Float) {
        val b = bmp(s.path) ?: return
        val appear = ((t - index * 260L) / 700f).coerceIn(0f, 1f)
        val pos = (((s.phase + s.speed * t / 1000f) % 1f) + 1f) % 1f
        val fade = minOf(1f, pos / 0.12f, (1f - pos) / 0.12f)
        val a = alpha * appear * fade
        if (a <= 0.01f) return
        val height = s.height * h
        val width = height * b.width / b.height
        val cx = scene.left + (-0.05f + pos * 1.1f) * w
        val bottom = scene.top + s.bottom * h + sin(t / 260.0 + index).toFloat() * 0.002f * h
        spritePaint.alpha = (255 * a).toInt()
        canvas.save()
        if (s.speed < 0) canvas.scale(-1f, 1f, cx, bottom)
        canvas.drawBitmap(b, null, RectF(cx - width / 2, bottom - height, cx + width / 2, bottom), spritePaint)
        canvas.restore()
        spritePaint.alpha = 255
    }

    private fun drawSparks(canvas: Canvas, s: LocationFx.Sparks, scene: Rect, w: Float, h: Float, px: Float, t: Long) {
        val period = 1100L
        val bucket = t / period
        val phase = (t % period) / 1000f
        val rnd = Random(bucket * 31 + (s.x * 1000).toInt())
        if (rnd.nextInt(3) == 0) return
        val ox = scene.left + s.x * w
        val oy = scene.top + s.y * h
        if (phase < 0.12f) {
            paint.color = Color.rgb(255, 245, 190)
            canvas.drawRect(ox - 2 * px, oy - 2 * px, ox + 2 * px, oy + 2 * px, paint)
        }
        for (i in 0 until 9) {
            val vx = (rnd.nextFloat() - 0.5f) * 40f
            val vy = -rnd.nextFloat() * 18f
            val x = ox + vx * phase * px
            val y = oy + (vy * phase + 90f * phase * phase) * px
            val a = (1f - phase / 0.5f).coerceIn(0f, 1f)
            if (a <= 0f) continue
            paint.color = Color.argb((255 * a).toInt(), 255, (170 + rnd.nextInt(60)), 60)
            canvas.drawRect(x, y, x + px, y + px, paint)
        }
    }

    private fun drawDroplets(
        canvas: Canvas,
        d: LocationFx.Droplet,
        index: Int,
        scene: Rect,
        w: Float,
        h: Float,
        px: Float,
        timeMs: Long,
        alpha: Float,
    ) {
        if (d.count <= 0 || d.length <= 0f || d.speed <= 0f) return
        val vertical = d.direction == DropletDirection.DOWN || d.direction == DropletDirection.UP
        val axisLength = (if (vertical) h else w) / px
        val impactDistance = d.floor?.let { (h * it / px).coerceIn(0f, axisLength) }
        val splashDistance = d.speed * 60f * 0.32f
        val cycleLength = if (impactDistance != null) impactDistance + splashDistance else axisLength + d.length
        val seed = index * 1009 + d.direction.ordinal * 97 + (d.length * 100).toInt() + d.count * 13
        val random = Random(seed)
        val travel = (d.speed.toDouble() * 60.0 * timeMs / 1000.0) % cycleLength
        val streak = d.length * px

        canvas.save()
        canvas.clipRect(scene)
        paint.color = Color.argb((190 * alpha).toInt().coerceIn(0, 255), 155, 220, 240)
        for (i in 0 until d.count) {
            val phase = ((travel + cycleLength * i / d.count) % cycleLength).toFloat()
            if (d.direction == DropletDirection.DOWN && impactDistance != null) {
                val x = scene.left + random.nextFloat() * w
                if (phase < impactDistance) {
                    val y = scene.top + (phase - d.length) * px
                    canvas.drawRect(x, y, x + px, y + streak, paint)
                } else {
                    val elapsed = (phase - impactDistance) / (d.speed * 60f)
                    if (elapsed < 0.32f) {
                        for (particle in 0 until 5) {
                            val side = if (particle % 2 == 0) -1f else 1f
                            val spread = (1 + particle / 2) * 5f
                            val vx = side * spread
                            val vy = 15f + (particle % 3) * 6f
                            val pxOffset = (vx * elapsed + (if (particle == 4) 0f else side * 2f)) * px
                            val pyOffset = (-vy * elapsed + 42f * elapsed * elapsed) * px
                            val size = if (particle == 0) 2f * px else px
                            paint.alpha = (190 * alpha * (1f - elapsed / 0.32f)).toInt().coerceIn(0, 255)
                            val impactY = scene.top + impactDistance * px
                            canvas.drawRect(x + pxOffset, impactY + pyOffset, x + pxOffset + size, impactY + pyOffset + size, paint)
                        }
                        paint.alpha = (190 * alpha).toInt().coerceIn(0, 255)
                    }
                }
                continue
            }
            val progress = phase - d.length
            when (d.direction) {
                DropletDirection.DOWN -> {
                    val x = scene.left + random.nextFloat() * w
                    val y = scene.top + progress * px
                    canvas.drawRect(x, y, x + px, y + streak, paint)
                }
                DropletDirection.UP -> {
                    val x = scene.left + random.nextFloat() * w
                    val y = scene.bottom - progress * px
                    canvas.drawRect(x, y - streak, x + px, y, paint)
                }
                DropletDirection.RIGHT -> {
                    val y = scene.top + random.nextFloat() * h
                    val x = scene.left + progress * px
                    canvas.drawRect(x, y, x + streak, y + px, paint)
                }
                DropletDirection.LEFT -> {
                    val y = scene.top + random.nextFloat() * h
                    val x = scene.right - progress * px
                    canvas.drawRect(x - streak, y, x, y + px, paint)
                }
            }
        }
        canvas.restore()
    }

    private fun drawSmoke(canvas: Canvas, s: LocationFx.Smoke, scene: Rect, w: Float, h: Float, px: Float, t: Long) {
        val rnd = Random((s.x * 1000).toInt() + 7)
        for (i in 0 until 12) {
            val phase = ((t / 1000f) * s.speed + i / 12f + rnd.nextFloat()) % 1f
            val size = (8f + rnd.nextFloat() * 10f) * px * (0.6f + phase)
            val x = scene.left + (s.x + rnd.nextFloat() * s.width) * w + sin(phase * 2 * PI + i).toFloat() * 6f * px
            val y = scene.top + s.y * h - phase * 0.22f * h
            val a = sin(phase * PI).toFloat() * 0.30f
            paint.color = Color.argb((255 * a).toInt(), Color.red(s.color), Color.green(s.color), Color.blue(s.color))
            canvas.drawRect(x, y, x + size, y + size * 0.7f, paint)
        }
    }

    private companion object {
        const val FRAME_FILL = 0.77f
        const val BLADE_SCALE = 0.78f

        /** Рост относительно остальных персонажей: ЭЛЛИС это небольшой робот. */
        val HEIGHT_FACTOR = mapOf("ellis" to 0.5f)
    }

    /** Временный эффект искр при нажатии на hotspot с заданным числом вспышек. */
    fun drawTapSparks(canvas: Canvas, spark: TapSparkFx, scene: Rect, timeMs: Long): Boolean {
        if (spark.count <= 0) return false
        val elapsed = timeMs - spark.startTimeMs
        val totalDuration = spark.durationMs
        if (elapsed < 0 || elapsed >= totalDuration) return false

        val w = scene.width().toFloat()
        val h = scene.height().toFloat()
        val px = scene.width() / 320f
        val ox = scene.left + spark.x * w
        val oy = scene.top + spark.y * h

        for (burstIndex in 0 until spark.count) {
            val burstStart = burstIndex * TapSparkFx.FLASH_INTERVAL_MS
            val burstElapsed = elapsed - burstStart
            if (burstElapsed < 0 || burstElapsed >= TapSparkFx.BURST_DURATION_MS) continue
            val burstPhase = burstElapsed / 1000f
            val rnd = Random(spark.startTimeMs + burstIndex * 31L + (spark.x * 1000).toInt())

            if (burstPhase < 0.10f) {
                paint.color = Color.rgb(255, 245, 190)
                canvas.drawRect(ox - 2 * px, oy - 2 * px, ox + 2 * px, oy + 2 * px, paint)
            }

            val fadeDuration = TapSparkFx.BURST_DURATION_MS / 1000f
            val a = (1f - burstPhase / fadeDuration).coerceIn(0f, 1f)
            if (a <= 0f) continue

            for (i in 0 until 9) {
                val vx = (rnd.nextFloat() - 0.5f) * 40f
                val vy = -rnd.nextFloat() * 18f
                val x = ox + vx * burstPhase * px
                val y = oy + (vy * burstPhase + 90f * burstPhase * burstPhase) * px
                paint.color = Color.argb((255 * a).toInt(), 255, 170 + rnd.nextInt(60), 60)
                canvas.drawRect(x, y, x + px, y + px, paint)
            }
        }
        return true
    }
}

/** Временный эффект искр при нажатии на hotspot. Не хранится в .fx файлах. */
data class TapSparkFx(val x: Float, val y: Float, val count: Int, val startTimeMs: Long) {
    val durationMs: Long
        get() = if (count <= 0) 0L else (count - 1) * FLASH_INTERVAL_MS + BURST_DURATION_MS

    companion object {
        const val FLASH_INTERVAL_MS = 120L
        const val BURST_DURATION_MS = 350L
    }
}
