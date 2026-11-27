package ru.uralgamebuilding.ovnezey

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.io.IOException
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Анимации поверх фона локации (вентиляторы, искры, дым). Описание лежит в `locations/<id>.fx`,
 * по одной команде в строке, координаты и размеры в долях сцены. Неверные строки пропускаются.
 */
sealed interface LocationFx {
    /** Вентилятор: [size] это ширина рамки в долях ширины сцены, [speed] градусов в секунду. */
    data class Fan(val cx: Float, val cy: Float, val size: Float, val speed: Float) : LocationFx

    data class Sparks(val x: Float, val y: Float) : LocationFx

    data class Smoke(val x: Float, val y: Float, val width: Float, val color: Int, val speed: Float) : LocationFx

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
                    else -> null
                }
            } catch (e: RuntimeException) {
                null
            }
        }.toList()
    }
}

/** Рисование [LocationFx] в прямоугольнике сцены. Спрайты вентилятора берутся из `sprites/`. */
class LocationFxPainter(context: Context) {
    private val blades: Bitmap? = AssetImages.bitmap(context, "sprites/fan_blades.png")
    private val cover: Bitmap? = AssetImages.bitmap(context, "sprites/fan_cover.png")
    private val spritePaint = Paint().apply { isFilterBitmap = true; isAntiAlias = false }
    private val paint = Paint().apply { isAntiAlias = false }
    private val dst = RectF()

    fun draw(canvas: Canvas, fx: List<LocationFx>, scene: android.graphics.Rect, timeMs: Long) {
        val w = scene.width().toFloat()
        val h = scene.height().toFloat()
        val px = scene.width() / 320f
        for (e in fx) when (e) {
            is LocationFx.Fan -> drawFan(canvas, e, scene, w, h, timeMs)
            is LocationFx.Sparks -> drawSparks(canvas, e, scene, w, h, px, timeMs)
            is LocationFx.Smoke -> drawSmoke(canvas, e, scene, w, h, px, timeMs)
        }
    }

    private fun drawFan(canvas: Canvas, f: LocationFx.Fan, scene: android.graphics.Rect, w: Float, h: Float, t: Long) {
        val b = blades ?: return
        val c = cover ?: return
        // Рамка занимает около 78% квадрата спрайта.
        val half = f.size * w / FRAME_FILL / 2f
        val cx = scene.left + f.cx * w
        val cy = scene.top + f.cy * h
        dst.set(cx - half, cy - half, cx + half, cy + half)
        canvas.save()
        canvas.clipRect(dst)
        canvas.rotate((t / 1000f * f.speed) % 360f, cx, cy)
        canvas.drawBitmap(b, null, dst, spritePaint)
        canvas.restore()
        canvas.drawBitmap(c, null, dst, spritePaint)
    }

    private fun drawSparks(canvas: Canvas, s: LocationFx.Sparks, scene: android.graphics.Rect, w: Float, h: Float, px: Float, t: Long) {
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

    private fun drawSmoke(canvas: Canvas, s: LocationFx.Smoke, scene: android.graphics.Rect, w: Float, h: Float, px: Float, t: Long) {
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
        const val FRAME_FILL = 0.78f
    }
}
