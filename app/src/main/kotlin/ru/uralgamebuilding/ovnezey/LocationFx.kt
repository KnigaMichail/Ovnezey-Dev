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

/**
 * Анимации и спрайты поверх фона локации. Описание лежит в `locations/<id>.fx`, по одной команде в строке,
 * координаты и размеры в долях сцены, пути к спрайтам относительно `sprites/` без `.png`. Неверные строки пропускаются.
 *
 * ```
 * fan x y размер_рамки градусов_в_секунду     # вентилятор
 * sparks x y                                    # вспышки искр
 * smoke x y ширина RRGGBB скорость              # дым
 * sprite путь x y ширина                        # картинка по центру (вывеска, баннер)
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

    data class Smoke(val x: Float, val y: Float, val width: Float, val color: Int, val speed: Float) : LocationFx

    data class Sprite(val path: String, val cx: Float, val cy: Float, val width: Float) : LocationFx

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
            is LocationFx.Smoke -> drawSmoke(canvas, e, scene, w, h, px, timeMs)
            is LocationFx.Sprite -> drawSign(canvas, e, index, scene, w, h, timeMs, alpha)
            is LocationFx.Standee -> drawStandee(canvas, e, scene, w, h, alpha)
            is LocationFx.Walker -> drawWalker(canvas, e, index, scene, w, h, timeMs, alpha)
            is LocationFx.Floor, is LocationFx.CastHeight -> {}
        }
    }

    /** Персонажи в полный рост из `@cast`: спрайты `sprites/chars/<id>.png`, пол и рост берутся из `.fx` локации. */
    fun drawCast(canvas: Canvas, cast: List<ru.uralgamebuilding.ovnezey.engine.CastMember>, fx: List<LocationFx>, scene: Rect) {
        if (cast.isEmpty()) return
        val floor = fx.filterIsInstance<LocationFx.Floor>().firstOrNull()?.y ?: 0.90f
        val height = fx.filterIsInstance<LocationFx.CastHeight>().firstOrNull()?.h ?: 0.50f
        val w = scene.width().toFloat()
        val h = scene.height().toFloat()
        for (m in cast) {
            val b = bmp("chars/${m.id}") ?: continue
            val baseHeight = height * (HEIGHT_FACTOR[m.id] ?: 1f)
            val hpx = baseHeight * m.scale * h
            val wpx = hpx * b.width / b.height
            val cx = scene.left + m.x * w
            val bottom = scene.top + (m.bottom ?: floor) * h
            canvas.save()
            if (m.flip) canvas.scale(-1f, 1f, cx, bottom)
            canvas.drawBitmap(b, null, RectF(cx - wpx / 2, bottom - hpx, cx + wpx / 2, bottom), spritePaint)
            canvas.restore()
        }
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
}
