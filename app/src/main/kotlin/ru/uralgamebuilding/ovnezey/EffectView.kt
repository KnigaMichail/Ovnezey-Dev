package ru.uralgamebuilding.ovnezey

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import ru.uralgamebuilding.ovnezey.engine.MinigameKind
import ru.uralgamebuilding.ovnezey.engine.ShowKind
import ru.uralgamebuilding.ovnezey.engine.TapMeter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Полноэкранные мини-игры и экранные вставки. Всё нарисовано кодом на логической сетке 320x180 с целым
 * масштабом и без сглаживания, пока нет готовых спрайтов. Правила (число тапов, время) приходят из сценария;
 * режим «упрощённые мини-игры» ослабляет пороги. Итог сообщается один раз через [onFinished].
 */
class EffectView @JvmOverloads constructor(context: Context) : View(context) {
    /** `true` успех, `false` провал. Для вставок всегда `true` (игрок нажал, чтобы продолжить). */
    var onFinished: ((Boolean) -> Unit)? = null

    private enum class Mode { NONE, WAKE, BADGE, CRATE, DRINKS, FIGHT, WIRES, CITY, TERMINAL, DOOR, STUB }

    private var mode = Mode.NONE
    private var active = false
    private var finished = false
    private var startMs = 0L
    private var label = ""
    private var count = 1
    private var seconds = 0
    private var easy = false

    private var meter = TapMeter(1, 0f)
    private var shownOpen = 0f
    private var revealImage: Bitmap? = null
    private var lastMs = 0L
    private var taps = 0
    private var tapMs = 0L
    private var doneMs = 0L
    private var shake = 0f
    private var failed = false
    private var drinkPlayerShots = 0
    private var drinkPlayerLastShotMs = -500L
    private var drinkMissMs = 0L
    private val drinkColors = intArrayOf(
        0xFF3CE6D0.toInt(), 0xFFE348D6.toInt(), 0xFFFF9D3D.toInt(),
        0xFF8F70FF.toInt(), 0xFFFFD84A.toInt(), 0xFF55D879.toInt(),
    )

    // badge drag state
    private var badgeDragActive = false
    private var badgeDragX = 160f
    private var badgeDragY = 150f
    private var badgeSnapped = false

    private class Wire(val color: Int, var leftY: Float, var rightY: Float) { var connected = false }
    private var wires: List<Wire> = emptyList()
    private var dragWire = -1
    private var dragX = 0f
    private var dragY = 0f

    private val paint = Paint().apply { isAntiAlias = false }
    private val bitmapPaint = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
    private val spritePaint = Paint().apply { isAntiAlias = false; isFilterBitmap = true }
    private val fxPainter = LocationFxPainter(context)
    private val spriteCache = HashMap<String, Bitmap?>()
    private var backdrop: Bitmap? = null
    private val hits = ArrayList<Triple<Float, Float, Long>>()
    private val cityV1: Bitmap? by lazy { AssetImages.location(context, "eden_street") }
    private val cityV2: Bitmap? by lazy { AssetImages.location(context, "eden_real") }
    private val cityFx: List<LocationFx> by lazy { LocationFx.load(context, "eden_street") }
    private val textPaint = Paint().apply { isAntiAlias = false }
    private var unit = 1
    private var ox = 0
    private var oy = 0
    private var canvasRef: Canvas? = null

    val isRunning: Boolean get() = active

    init {
        isClickable = true
        isFocusable = false
    }

    fun stop() {
        active = false
        mode = Mode.NONE
        finished = true
    }

    /** [reveal] картинка следующей локации: «Очнуться» раскрывает её горизонтальной щелью из чёрного экрана. */
    fun startMinigame(kind: MinigameKind, count: Int, seconds: Int, label: String, easyMode: Boolean, reveal: Bitmap? = null, backdropImage: Bitmap? = null) {
        reset()
        backdrop = backdropImage
        this.label = label
        this.easy = easyMode
        this.count = if (easyMode && kind != MinigameKind.WIRES && kind != MinigameKind.BADGE) max(2, (count * 0.7f).toInt()) else count
        this.seconds = when {
            seconds > 0 && easyMode -> (seconds * 1.5f).toInt()
            seconds > 0 -> seconds
            kind == MinigameKind.DRINKS -> 12
            else -> seconds
        }
        revealImage = reveal
        drinkPlayerShots = 0
        drinkPlayerLastShotMs = -500L
        drinkMissMs = 0L
        mode = when (kind) {
            MinigameKind.WAKE -> Mode.WAKE.also { meter = TapMeter(this.count, if (easyMode) 0.07f else 0.12f) }
            MinigameKind.BADGE -> Mode.BADGE
            MinigameKind.CRATE -> Mode.CRATE
            MinigameKind.DRINKS -> Mode.DRINKS
            MinigameKind.FIGHT -> Mode.FIGHT
            MinigameKind.WIRES -> Mode.WIRES.also { buildWires(count) }
            MinigameKind.SURVIVE,
            MinigameKind.HIDE,
            MinigameKind.HACK,
            MinigameKind.STEALTH,
            MinigameKind.LIFT -> Mode.STUB
        }
        begin()
    }

    fun startShow(kind: ShowKind, text: String, backdropImage: Bitmap? = null) {
        reset()
        backdrop = backdropImage
        label = text
        mode = when (kind) {
            ShowKind.CITY -> Mode.CITY
            ShowKind.TERMINAL -> Mode.TERMINAL
            ShowKind.DOOR -> Mode.DOOR
        }
        begin()
    }

    private fun reset() {
        shownOpen = 0f; taps = 0; tapMs = 0L; doneMs = 0L; shake = 0f; failed = false
        dragWire = -1; wires = emptyList(); finished = false; hits.clear()
        badgeDragActive = false; badgeDragX = 160f; badgeDragY = 150f; badgeSnapped = false
    }

    private fun begin() {
        startMs = SystemClock.uptimeMillis()
        lastMs = startMs
        active = true
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        unit = max(1, min(w / 320, h / 180))
        ox = (w - 320 * unit) / 2
        oy = (h - 180 * unit) / 2
    }

    // ------------------------------------------------------------------ рисование

    private fun sprite(name: String): Bitmap? = spriteCache.getOrPut(name) { AssetImages.bitmap(context, "sprites/$name.png") }

    private fun picture(bmp: Bitmap?, x: Float, y: Float, w: Float, h: Float, alpha: Int = 255) {
        val b = bmp ?: return
        spritePaint.alpha = alpha
        canvasRef?.drawBitmap(b, null, RectF(fx(x), fy(y), fx(x + w), fy(y + h)), spritePaint)
        spritePaint.alpha = 255
    }

    /** Текущая локация на весь экран, затемнённая на [dim] из 255; без картинки тёмная заливка. */
    private fun backdropDim(dim: Int) {
        val c = canvasRef ?: return
        val bd = backdrop
        if (bd != null) c.drawBitmap(bd, null, Rect(fx(0f).toInt(), fy(0f).toInt(), fx(320f).toInt(), fy(180f).toInt()), bitmapPaint) else box(0f, 0f, 320f, 180f, 0xFF14161C.toInt())
        box(0f, 0f, 320f, 180f, Color.argb(dim, 0, 0, 0))
    }

    private fun fx(v: Float) = ox + v * unit
    private fun fy(v: Float) = oy + v * unit

    private fun box(x: Float, y: Float, w: Float, h: Float, color: Int) {
        paint.color = color
        canvasRef?.drawRect(fx(x), fy(y), fx(x + w), fy(y + h), paint)
    }

    private fun lerp(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt(),
        )
    }

    /** Текст по центру логического экрана с переносом по словам; возвращает высоту в логических пикселях. */
    private fun text(s: String, cy: Float, mult: Int, color: Int, alpha: Int = 255, maxW: Float = 296f): Float {
        val c = canvasRef ?: return 0f
        val px = PixelUi.metrics(context).textPx * mult
        textPaint.typeface = PixelUi.typeface(context)
        textPaint.textSize = px.toFloat()
        textPaint.color = color
        textPaint.alpha = alpha
        val limit = maxW * unit
        val lines = ArrayList<String>()
        for (para in s.split("\n")) {
            var cur = ""
            for (word in para.split(" ")) {
                val trial = if (cur.isEmpty()) word else "$cur $word"
                if (textPaint.measureText(trial) <= limit || cur.isEmpty()) cur = trial else { lines += cur; cur = word }
            }
            lines += cur
        }
        val lineH = px * 1.5f
        var y = fy(cy) - lineH * (lines.size - 1) / 2f + px / 2f
        for (line in lines) {
            c.drawText(line, fx(160f) - textPaint.measureText(line) / 2f, y, textPaint)
            y += lineH
        }
        return lineH * lines.size / unit
    }

    private fun hint(t: Long) {
        if ((t / 500) % 2 == 0L) {
            for (i in 0..3) box(156f + i, 168f + i, 8f - 2 * i, 1f, PixelUi.ACCENT)
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvasRef = canvas
        canvas.drawColor(Color.BLACK)
        if (!active && mode == Mode.NONE) return
        val now = SystemClock.uptimeMillis()
        val t = now - startMs
        val dt = (now - lastMs) / 1000f
        lastMs = now
        when (mode) {
            Mode.WAKE -> drawWake(t, dt)
            Mode.BADGE -> drawBadge(t)
            Mode.CRATE -> drawCrate(t, dt)
            Mode.DRINKS -> drawDrinks(t, dt)
            Mode.FIGHT -> drawFight(t, dt)
            Mode.WIRES -> drawWires(t)
            Mode.CITY -> drawCity(t)
            Mode.TERMINAL -> drawTerminal(t)
            Mode.DOOR -> drawDoor(t)
            Mode.STUB -> drawStub(t)
            Mode.NONE -> {}
        }
        if (active) postInvalidateOnAnimation()
    }

    private fun end(success: Boolean) {
        if (finished) return
        finished = true
        active = false
        post { onFinished?.invoke(success) }
    }

    // ---- Проснуться: горизонтальная щель из центра чёрного экрана раскрывает следующую сцену
    private fun drawWake(t: Long, dt: Float) {
        val c = canvasRef ?: return
        meter.update(dt)
        val target = if (meter.completed) 1f else meter.progress
        shownOpen += (target - shownOpen) * min(1f, dt * (if (meter.completed) 6f else 14f))
        if (meter.completed && shownOpen > 0.995f) shownOpen = 1f
        val half = 90f * shownOpen
        if (half >= 0.5f) {
            c.save()
            c.clipRect(fx(0f), fy(90f - half), fx(320f), fy(90f + half))
            val bmp = revealImage
            if (bmp != null) {
                c.drawBitmap(bmp, null, Rect(fx(0f).toInt(), fy(0f).toInt(), fx(320f).toInt(), fy(180f).toInt()), bitmapPaint)
            } else {
                box(0f, 0f, 320f, 180f, 0xFF1C1C2C.toInt())
            }
            // Засвет: пока щель узкая, свет почти белый, потом картинка проявляется.
            box(0f, 0f, 320f, 180f, Color.argb(((1f - shownOpen) * 0.75f * 255).toInt(), 255, 255, 255))
            c.restore()
            box(0f, 90f - half - 1f, 320f, 1f, 0xFFE8F0FF.toInt())
            box(0f, 90f + half, 320f, 1f, 0xFFE8F0FF.toInt())
        }
        if (!meter.completed) {
            box(88f, 160f, 144f, 14f, Color.argb(170, 0, 0, 0))
            text(label, 167f, 1, PixelUi.ACCENT, if ((t / 450) % 2 == 0L) 255 else 120)
        } else if (shownOpen >= 1f) {
            if (doneMs == 0L) doneMs = SystemClock.uptimeMillis()
            if (SystemClock.uptimeMillis() - doneMs > 350) end(true)
        }
    }

    // ---- Пропуск: игрок тянет карточку пальцем к терминалу
    private fun drawBadge(t: Long) {
        backdropDim(150)
        // Терминал в центре верхней части
        val ok = badgeSnapped && SystemClock.uptimeMillis() - tapMs > 500
        val term = sprite(if (ok) "badge_ok" else "badge_idle")
        val termH = 132f
        val termW = if (term != null) termH * term.width / term.height else 80f
        val termX = 160f - termW / 2
        val termY = 20f
        picture(term, termX, termY, termW, termH)
        // Слот приложения (цель): середина нижней трети терминала
        val slotCx = 160f
        val slotCy = termY + termH * 0.60f
        // Карточка: следует за пальцем, пока не снэппится к слоту
        val card = sprite("badge_card")
        val cardH = 40f
        val cardW = if (card != null) cardH * card.width / card.height else 27f
        val bob = if (!badgeDragActive && !badgeSnapped) sin(t / 320.0).toFloat() * 2f else 0f
        val cardCx = if (badgeSnapped) slotCx else badgeDragX
        val cardCy = if (badgeSnapped) slotCy else badgeDragY + bob
        if (!ok) picture(card, cardCx - cardW / 2, cardCy - cardH / 2, cardW, cardH)
        // Подсказка-стрелка пока карточка не тронута
        if (!badgeDragActive && !badgeSnapped && t > 800 && (t / 500) % 2 == 0L) {
            box(badgeDragX - 1f, badgeDragY - 24f, 2f, 18f, PixelUi.ACCENT)
            box(badgeDragX - 4f, badgeDragY - 10f, 8f, 2f, PixelUi.ACCENT)
        }
        text(label, 10f, 1, PixelUi.ACCENT)
        if (ok) end(true)
    }

    // ---- Контейнер: тапы открывают дверцу фоновой сцены
    private fun drawCrate(t: Long, dt: Float) {
        shake = max(0f, shake - dt * 5f)
        val burst = doneMs != 0L
        val k = if (burst) ((SystemClock.uptimeMillis() - doneMs) / 600f).coerceIn(0f, 1f) else 0f
        backdropDim(if (burst) 0 else 28)
        if (burst) picture(revealImage, 0f, 0f, 320f, 180f, (k * 255).toInt())
        text(label, 16f, 1, PixelUi.ACCENT)
        box(80f, 168f, 160f, 4f, 0xFF202030.toInt())
        box(80f, 168f, 160f * (taps.toFloat() / count).coerceIn(0f, 1f), 4f, PixelUi.ACCENT)
        if (burst && k >= 1f) end(true)
    }

    // ---- Отбиться: текущая локация трясётся, удары вспыхивают в месте нажатия
    private fun drawFight(t: Long, dt: Float) {
        val total = seconds * 1000L
        val left = (total - t).coerceAtLeast(0)
        val danger = 1f - left.toFloat() / total
        shake = max(0f, shake - dt * 6f)
        val amp = (0.5f + 2.5f * danger + 3f * shake) * unit
        val c = canvasRef ?: return
        c.save()
        c.translate(sin(t / 31.0).toFloat() * amp, sin(t / 47.0).toFloat() * amp * 0.6f)
        val bd = backdrop
        if (bd != null) c.drawBitmap(bd, null, Rect(fx(0f).toInt(), fy(0f).toInt(), fx(320f).toInt(), fy(180f).toInt()), bitmapPaint) else box(0f, 0f, 320f, 180f, 0xFF16141A.toInt())
        c.restore()
        // Сын кредитора и подручный: наступают с ростом опасности, отступают под ударами игрока.
        val progressNow = (taps.toFloat() / count).coerceIn(0f, 1f)
        val enemyH = 132f
        val jitter = shake * 3f
        for ((name, baseX, mirror) in listOf(Triple("chars/creditor1", 104f, true), Triple("chars/thug", 216f, false))) {
            val img = sprite(name) ?: continue
            val w = enemyH * img.width / img.height
            val dir = if (mirror) -1f else 1f
            val x = baseX - dir * (danger * 16f) + dir * (progressNow * 34f) + sin(t / 70.0 + baseX).toFloat() * jitter
            val y = 178f - enemyH + sin(t / 130.0 + baseX).toFloat() * 1.5f + jitter
            val c2 = canvasRef ?: continue
            c2.save()
            if (mirror) c2.scale(-1f, 1f, fx(x), fy(y))
            val left = if (mirror) x - w / 2 else x - w / 2
            picture(img, left, y, w, enemyH, (255 * (1f - 0.35f * progressNow)).toInt())
            c2.restore()
        }
        box(0f, 0f, 320f, 180f, Color.argb((120 * danger).toInt(), 150, 0, 0))
        val now = SystemClock.uptimeMillis()
        for (hit in hits) {
            val age = (now - hit.third) / 260f
            if (age in 0f..1f) {
                val s = 6f + 10f * age
                box(hit.first - s / 2, hit.second - s / 2, s, s, Color.argb((220 * (1f - age)).toInt(), 255, 240, 170))
            }
        }
        box(0f, 0f, 320f * (left.toFloat() / total), 5f, 0xFFD03030.toInt())
        box(88f, 8f, 144f, 14f, Color.argb(170, 0, 0, 0))
        text(label, 15f, 1, PixelUi.ACCENT)
        box(80f, 168f, 160f, 4f, 0xFF202030.toInt())
        box(80f, 168f, 160f * (taps.toFloat() / count).coerceIn(0f, 1f), 4f, 0xFF3ADA7A.toInt())
        if (doneMs == 0L) {
            if (taps >= count) { doneMs = now; failed = false }
            else if (left == 0L) { doneMs = now; failed = true }
        } else {
            val k = ((now - doneMs) / 350f).coerceIn(0f, 1f)
            val col = if (failed) Color.argb((255 * k).toInt(), 160, 0, 0) else Color.argb((255 * k).toInt(), 255, 255, 255)
            box(0f, 0f, 320f, 180f, col)
            if (k >= 1f) end(!failed)
        }
    }

    // ---- Перепить Сэма: тап по движущейся рюмке, таймер и нарастающее опьянение Чарли
    private fun drawDrinks(t: Long, dt: Float) {
        val now = SystemClock.uptimeMillis()
        shake = max(0f, shake - dt * 3f)
        val totalMs = seconds.coerceAtLeast(1) * 1000L
        val elapsed = t.coerceIn(0L, totalMs)
        val leftMs = (totalMs - elapsed).coerceAtLeast(0L)
        val intoxication = (drinkPlayerShots.toFloat() / (count + 1).toFloat()).coerceIn(0f, 1f)
        drawDrinkBackdrop(elapsed, (intoxication + shake * 0.18f).coerceIn(0f, 1f))

        val charlie = sprite("chars/charlie")
        val sam = sprite("chars/sam")
        val charlieBob = sin(elapsed / 190.0).toFloat() * intoxication * 4f
        if (charlie != null) {
            val h = 92f
            val w = h * charlie.width / charlie.height
            picture(charlie, 51f - w / 2f + charlieBob, 41f + charlieBob, w, h)
        }
        if (sam != null) {
            val h = 92f
            val w = h * sam.width / sam.height
            picture(sam, 269f - w / 2f, 41f, w, h)
        }

        val opponentInterval = totalMs * 0.84f / count.coerceAtLeast(1)
        val opponentShots = (elapsed / opponentInterval).toInt().coerceIn(0, count)
        val samPour = if (opponentShots >= count) 1f else {
            ((elapsed - opponentShots * opponentInterval) / opponentInterval).coerceIn(0f, 1f)
        }
        val playerPour = ((elapsed - drinkPlayerLastShotMs) / 520f).coerceIn(0f, 1f)
        val playerX = drinkGlassX(elapsed, intoxication)
        val playerY = 132f + sin(elapsed / 260.0 + drinkPlayerShots).toFloat() * intoxication * 3f
        val hitRadius = (19f - intoxication * 9f).coerceAtLeast(9f)
        val playerColor = drinkColors[drinkPlayerShots % drinkColors.size]
        val samColor = drinkColors[opponentShots % drinkColors.size]

        // Затемнённые таблички отделяют счёт и шоты от барного фона.
        box(0f, 0f, 320f, 37f, Color.argb(185, 7, 9, 17))
        text(label, 9f, 1, PixelUi.ACCENT)
        text("ЧАРЛИ  $drinkPlayerShots       СЭМ  $opponentShots", 25f, 1, PixelUi.TEXT, maxW = 312f)
        box(10f, 34f, 300f, 3f, 0xFF252638.toInt())
        box(10f, 34f, 300f * (leftMs.toFloat() / totalMs), 3f, PixelUi.ACCENT)
        text("${(leftMs + 999L) / 1000L} СЕК", 45f, 1, PixelUi.TEXT)

        // Два стакана наполняются разными неоновыми шотами; у Чарли рюмка начинает вилять.
        val samX = 211f
        drawShotGlass(playerX, playerY, playerColor, playerPour, hitRadius)
        drawShotGlass(samX, 132f, samColor, samPour, 15f)
        if (now - drinkMissMs in 0L..180L) {
            box(playerX - 2f, playerY - 24f, 4f, 4f, 0xFFFF586C.toInt())
        }
        text("ТАПНИ ПО ШОТУ", 158f, 1, PixelUi.ACCENT)

        if (doneMs == 0L && leftMs == 0L) {
            failed = drinkPlayerShots <= opponentShots
            doneMs = now
        }
        if (doneMs != 0L) {
            val finish = ((now - doneMs) / 750f).coerceIn(0f, 1f)
            box(0f, 0f, 320f, 180f, Color.argb((145f * finish).toInt(), 0, 0, 0))
            text(if (failed) "СЭМ ВЫИГРАЛ" else "ЧАРЛИ ВЫИГРАЛ", 91f, 1, PixelUi.ACCENT)
            if (finish >= 1f) end(!failed)
        }
    }

    private fun drawDrinkBackdrop(t: Long, intoxication: Float) {
        val c = canvasRef ?: return
        val bd = backdrop
        if (bd == null || intoxication < 0.05f) {
            backdropDim(35)
            return
        }
        val left = fx(0f).toInt()
        val right = fx(320f).toInt()
        val top = fy(0f).toInt()
        val bottom = fy(180f).toInt()
        val bands = 8
        for (i in 0 until bands) {
            val bandTop = fy(180f * i / bands).toInt()
            val bandBottom = fy(180f * (i + 1) / bands).toInt()
            val offset = (sin(t / (105.0 - intoxication * 28.0) + i * 1.4).toFloat() * intoxication * 5f * unit).toInt()
            c.save()
            c.clipRect(left, bandTop, right, bandBottom)
            c.drawBitmap(bd, null, Rect(left + offset, top, right + offset, bottom), bitmapPaint)
            c.restore()
        }
        box(0f, 0f, 320f, 180f, Color.argb(35, 0, 0, 8))
    }

    private fun drinkGlassX(t: Long, intoxication: Float): Float {
        val speed = 190.0 - intoxication * 75.0
        val sway = 4f + intoxication * 15f
        return 111f + sin(t / speed + drinkPlayerShots * 1.7).toFloat() * sway
    }

    private fun drawShotGlass(cx: Float, cy: Float, liquid: Int, fill: Float, hitRadius: Float) {
        val outline = 0xFFD8E1E9.toInt()
        box(cx - 8f, cy - 8f, 16f, 2f, outline)
        box(cx - 7f, cy - 6f, 2f, 12f, outline)
        box(cx + 5f, cy - 6f, 2f, 12f, outline)
        box(cx - 6f, cy + 5f, 12f, 2f, outline)
        val liquidHeight = 8f * fill.coerceIn(0f, 1f)
        if (liquidHeight > 0f) box(cx - 5f, cy + 4f - liquidHeight, 10f, liquidHeight, liquid)
        if (fill < 0.95f) box(cx - 1f, cy - 14f, 2f, 5f, liquid)
        val pulse = 0.55f + 0.45f * sin(SystemClock.uptimeMillis() / 120.0).toFloat().let { (it + 1f) / 2f }
        val marker = Color.argb((170 * pulse).toInt(), Color.red(liquid), Color.green(liquid), Color.blue(liquid))
        box(cx - hitRadius, cy + 10f, hitRadius * 2f, 1f, marker)
    }

    // ---- Провода
    private val wirePalette = intArrayOf(0xFFE03C3C.toInt(), 0xFF3C8CE0.toInt(), 0xFFE0C83C.toInt(), 0xFF3CC878.toInt(), 0xFFB45CE0.toInt(), 0xFFE08C3C.toInt())

    private fun buildWires(n: Int) {
        val rnd = Random(SystemClock.uptimeMillis())
        val rights = (0 until n).shuffled(rnd)
        val step = 120f / n
        wires = (0 until n).map { i -> Wire(wirePalette[i], 36f + step * (i + 0.5f), 36f + step * (rights.indexOf(i) + 0.5f)) }
    }

    private fun drawWires(t: Long) {
        box(0f, 0f, 320f, 180f, 0xFF14161C.toInt())
        box(40f, 24f, 240f, 136f, 0xFF2A2D38.toInt())
        box(44f, 28f, 232f, 128f, 0xFF1C1E26.toInt())
        text(label, 12f, 1, PixelUi.ACCENT)
        val c = canvasRef ?: return
        paint.strokeWidth = 3f * unit
        paint.strokeCap = Paint.Cap.SQUARE
        for ((i, w) in wires.withIndex()) {
            box(60f, w.leftY - 5f, 10f, 10f, w.color)
            box(250f, w.rightY - 5f, 10f, 10f, w.color)
            if (w.connected) {
                paint.color = w.color
                c.drawLine(fx(70f), fy(w.leftY), fx(250f), fy(w.rightY), paint)
            } else if (i == dragWire) {
                paint.color = w.color
                c.drawLine(fx(70f), fy(w.leftY), dragX, dragY, paint)
            }
        }
        paint.strokeWidth = 0f
        if (wires.isNotEmpty() && wires.all { it.connected }) {
            if (doneMs == 0L) doneMs = SystemClock.uptimeMillis()
            val k = ((SystemClock.uptimeMillis() - doneMs) / 450f).coerceIn(0f, 1f)
            if ((t / 60) % 2 == 0L) box(150f, 70f, 20f, 20f, 0xFFFFF0A0.toInt())
            if (k >= 1f) end(true)
        }
    }

    // ---- Город: фон V1 с вывесками и силуэтами, мерцание, фон V2 и заголовок
    private fun drawCity(t: Long) {
        val flickerStart = 4200L
        val v2Start = 5600L
        val showV2 = when {
            t < flickerStart -> false
            t < v2Start -> ((t - flickerStart) / 90L).let { (it * 2654435761L ushr 7) % 3L == 0L }
            else -> true
        }
        val img = if (showV2) cityV2 else cityV1
        val c = canvasRef ?: return
        if (img != null) c.drawBitmap(img, null, Rect(fx(0f).toInt(), fy(0f).toInt(), fx(320f).toInt(), fy(180f).toInt()), bitmapPaint) else box(0f, 0f, 320f, 180f, 0xFF10142A.toInt())
        val layer = when {
            showV2 || t >= v2Start -> 0f
            t >= flickerStart -> if (((t - flickerStart) / 70L) % 2L == 0L) 1f else 0.25f
            else -> 1f
        }
        if (layer > 0f) fxPainter.draw(c, cityFx, Rect(fx(0f).toInt(), fy(0f).toInt(), fx(320f).toInt(), fy(180f).toInt()), t, layer)
        if (t in flickerStart until v2Start) {
            val n = ((t - flickerStart) / 55L).toInt()
            for (i in 0 until 4) box(0f, ((n * 37 + i * 53) % 170).toFloat(), 320f, 1f + (i % 2), Color.argb(70, 220, 240, 255))
        }
        val ta = ((t - 5800L) / 1000f).coerceIn(0f, 1f)
        if (ta > 0f) {
            box(40f, 54f, 240f, 40f, Color.argb((170 * ta).toInt(), 0, 0, 0))
            text(label, 74f, 2, PixelUi.ACCENT, (255 * ta).toInt())
        }
        if (t > 7200) hint(t)
    }

    // ---- Дверь под ударами: целая, три удара, выбитая
    private fun drawDoor(t: Long) {
        backdropDim(140)
        val knocks = longArrayOf(700, 1500, 2300)
        val breakAt = 3000L
        var amp = 0f
        var flash = 0f
        for (k in knocks) {
            val age = (t - k) / 380f
            if (age in 0f..1f) { amp = max(amp, 1f - age); flash = max(flash, 0.35f * (1f - age)) }
        }
        val broken = t >= breakAt
        if (broken) {
            val age = ((t - breakAt) / 500f).coerceIn(0f, 1f)
            amp = max(amp, 1.8f * (1f - age))
            flash = max(flash, 0.9f * (1f - age))
        }
        val img = sprite(if (broken) "door_broken" else "door_intact")
        val h = 150f
        val w = if (img != null) h * img.width / img.height else 80f
        val sx = if (amp > 0f) sin(t / 22.0).toFloat() * 3f * amp else 0f
        picture(img, 160f - w / 2 + sx, 14f, w, h)
        if (flash > 0f) box(0f, 0f, 320f, 180f, Color.argb((255 * flash).toInt(), 255, 255, 255))
        text(label, 168f, 1, PixelUi.ACCENT, if (broken && (t / 450) % 2 == 0L) 120 else 255)
        if (t > 3600) hint(t)
    }

    // ---- Терминал с ошибкой
    private fun drawTerminal(t: Long) {
        val on = (t / 450) % 2 == 0L
        box(0f, 0f, 320f, 180f, if (on) 0xFF9E1414.toInt() else 0xFF5A0A0A.toInt())
        box(12f, 12f, 296f, 156f, 0xFF1A0606.toInt())
        for (y in 12 until 168 step 4) box(12f, y.toFloat(), 296f, 1f, 0xFF2A0A0A.toInt())
        box(142f, 34f, 36f, 4f, 0xFFFF4040.toInt())
        for (i in 0..14) box(160f - 2f - i * 1.2f, 38f + i * 2f, 4f + i * 2.4f, 2f, if (on) 0xFFFF4040.toInt() else 0xFF8A2020.toInt())
        box(158f, 50f, 4f, 14f, Color.BLACK)
        box(158f, 68f, 4f, 4f, Color.BLACK)
        text(label, 112f, 1, if (on) 0xFFFF6060.toInt() else 0xFFC03030.toInt())
        if (t > 600) hint(t)
    }

    // ------------------------------------------------------------------ ввод

    private fun logicalX(x: Float) = (x - ox) / unit
    private fun logicalY(y: Float) = (y - oy) / unit

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!active) return true
        val now = SystemClock.uptimeMillis()
        when (mode) {
            Mode.WIRES -> handleWireTouch(event)
            Mode.BADGE -> handleBadgeTouch(event)
            Mode.DRINKS -> handleDrinkTouch(event)
            else -> if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                when (mode) {
                    Mode.WAKE -> meter.tap()
                    Mode.STUB -> end(true)
                    Mode.CRATE -> if (doneMs == 0L) {
                        taps++; shake = 1f
                        if (taps >= count) doneMs = now
                    }
                    Mode.FIGHT -> if (doneMs == 0L) {
                        taps++; shake = 1f
                        hits.add(Triple(logicalX(event.x).coerceIn(10f, 310f), logicalY(event.y).coerceIn(10f, 170f), now))
                        if (hits.size > 8) hits.removeAt(0)
                    }
                    Mode.CITY -> {
                        val t = now - startMs
                        if (t > 7200) end(true) else if (t in 1500L..5700L) startMs = now - 5700L // пропуск к заголовку
                    }
                    Mode.TERMINAL -> if (now - startMs > 600) end(true)
                    Mode.DOOR -> if (now - startMs > 3600) end(true)
                    else -> {}
                }
            }
        }
        return true
    }

    private fun handleWireTouch(event: MotionEvent) {
        val lx = logicalX(event.x)
        val ly = logicalY(event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragWire = wires.indexOfFirst { !it.connected && abs(lx - 65f) < 14f && abs(ly - it.leftY) < 12f }
                dragX = event.x; dragY = event.y
            }
            MotionEvent.ACTION_MOVE -> { dragX = event.x; dragY = event.y }
            MotionEvent.ACTION_UP -> {
                val w = wires.getOrNull(dragWire)
                if (w != null && abs(lx - 255f) < 14f && abs(ly - w.rightY) < 12f) w.connected = true
                dragWire = -1
            }
            MotionEvent.ACTION_CANCEL -> dragWire = -1
        }
    }

    /** Drag карточки к терминалу: DROP в радиусе слота защёлкивает и запускает анимацию успеха. */
    private fun handleBadgeTouch(event: MotionEvent) {
        if (badgeSnapped) return
        val lx = logicalX(event.x)
        val ly = logicalY(event.y)
        val slotCx = 160f
        val slotCy = 20f + 132f * 0.60f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (abs(lx - badgeDragX) < 30f && abs(ly - badgeDragY) < 40f) badgeDragActive = true
            }
            MotionEvent.ACTION_MOVE -> if (badgeDragActive) {
                badgeDragX = lx.coerceIn(16f, 304f)
                badgeDragY = ly.coerceIn(16f, 164f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (badgeDragActive) {
                if (abs(lx - slotCx) < 26f && abs(ly - slotCy) < 22f) {
                    badgeSnapped = true
                    tapMs = SystemClock.uptimeMillis()
                }
                badgeDragActive = false
            }
        }
    }

    private fun handleDrinkTouch(event: MotionEvent) {
        if (event.actionMasked != MotionEvent.ACTION_DOWN || doneMs != 0L) return
        val elapsed = (SystemClock.uptimeMillis() - startMs).coerceIn(0L, seconds.coerceAtLeast(1) * 1000L)
        val intoxication = (drinkPlayerShots.toFloat() / (count + 1).toFloat()).coerceIn(0f, 1f)
        val cx = drinkGlassX(elapsed, intoxication)
        val cy = 132f + sin(elapsed / 260.0 + drinkPlayerShots).toFloat() * intoxication * 3f
        val radius = (19f - intoxication * 9f).coerceAtLeast(9f)
        val fill = ((elapsed - drinkPlayerLastShotMs) / 520f).coerceIn(0f, 1f)
        val x = logicalX(event.x)
        val y = logicalY(event.y)
        if (fill >= 0.62f && abs(x - cx) <= radius && abs(y - cy) <= radius + 8f) {
            drinkPlayerShots++
            drinkPlayerLastShotMs = elapsed
            shake = 0.5f
        } else {
            drinkMissMs = SystemClock.uptimeMillis()
            shake = 1f
        }
    }

    /** Заглушка мини-игр, для которых пока не реализована игровая механика. */
    private fun drawStub(t: Long) {
        backdropDim(160)
        box(60f, 58f, 200f, 64f, 0xFF2A2D38.toInt())
        box(62f, 60f, 196f, 60f, 0xFF1C1E26.toInt())
        text(label, 90f, 1, PixelUi.ACCENT, maxW = 188f)
        val pressed = (t / 300) % 2 == 0L
        box(110f, 116f, 100f, 24f, if (pressed) PixelUi.BUTTON_PRESSED else PixelUi.BUTTON)
        text("ГОТОВО", 128f, 1, PixelUi.TEXT, maxW = 96f)
        if (t > 600) hint(t)
    }
}
