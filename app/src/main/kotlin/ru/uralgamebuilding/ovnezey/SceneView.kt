package ru.uralgamebuilding.ovnezey

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Иллюстрация локации и активные области. Картинка рисуется целым масштабом от логического размера 320x180
 * без сглаживания, по краям остаются чёрные поля. Области заданы в долях картинки.
 * Пока список областей пуст, вид не перехватывает нажатия, и тап проходит к родителю (листание текста).
 */
class SceneView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    class Spot(val id: String, val label: String, val x: Float, val y: Float, val w: Float, val h: Float)

    var onSpotTap: ((id: String, x: Float, y: Float) -> Unit)? = null
    var onEmptyTap: (() -> Unit)? = null

    /** Вызывается в режиме автора по долгому нажатию с координатами в долях картинки. */
    var onDebugPoint: ((Float, Float) -> Unit)? = null

    var debug: Boolean = false
        set(value) { field = value; invalidate() }

    private var locationBitmap: Bitmap? = null
    private var spots: List<Spot> = emptyList()
    private var pressedId: String? = null
    private var startId: String? = null
    private var downX = 0f
    private var downY = 0f
    private var longPressFired = false
    private val sceneRect = Rect()
    private val bitmapPaint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
    private val fillPaint = Paint().apply { isAntiAlias = false }
    private val linePaint = Paint().apply { isAntiAlias = false; style = Paint.Style.STROKE }
    private val textPaint = Paint().apply { isAntiAlias = false }
    private val longPress = Runnable {
        longPressFired = true
        val nx = (downX - sceneRect.left) / sceneRect.width()
        val ny = (downY - sceneRect.top) / sceneRect.height()
        if (nx in 0f..1f && ny in 0f..1f) onDebugPoint?.invoke(nx, ny)
    }

    private var fx: List<LocationFx> = emptyList()
    private var cast: List<ru.uralgamebuilding.ovnezey.engine.CastMember> = emptyList()
    private val fxPainter = LocationFxPainter(context)
    private var tapSparkFx: TapSparkFx? = null

    /** Запускает проигрывание искр в точке (x, y) в долях сцены. Возвращает длительность эффекта в мс. */
    fun playSpotSparks(x: Float, y: Float, count: Int, startTimeMs: Long = android.os.SystemClock.uptimeMillis()): Long {
        if (count <= 0) {
            tapSparkFx = null
            invalidate()
            return 0L
        }
        val spark = TapSparkFx(x, y, count, startTimeMs)
        tapSparkFx = spark
        invalidate()
        return spark.durationMs
    }

    fun clearSpotSparks() {
        if (tapSparkFx != null) {
            tapSparkFx = null
            invalidate()
        }
    }

    /** Персонажи в полный рост поверх картинки локации. */
    fun setCast(list: List<ru.uralgamebuilding.ovnezey.engine.CastMember>) {
        if (cast == list) return
        cast = list
        invalidate()
    }

    /** Анимации поверх картинки локации; пустой список выключает анимацию. */
    fun setEffects(list: List<LocationFx>) {
        fx = list
        invalidate()
    }

    fun setLocationImage(bitmap: Bitmap?) {
        locationBitmap = bitmap
        invalidate()
    }

    fun setSpots(list: List<Spot>) {
        spots = list
        pressedId = null
        tapSparkFx = null
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val scale = max(1, min(w / LOGICAL_W, h / LOGICAL_H))
        val sw = LOGICAL_W * scale
        val sh = LOGICAL_H * scale
        val left = (w - sw) / 2
        val top = (h - sh) / 2
        sceneRect.set(left, top, left + sw, top + sh)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val bitmap = locationBitmap
        val now = android.os.SystemClock.uptimeMillis()
        var needAnim = false
        if (bitmap != null) {
            canvas.drawBitmap(bitmap, null, sceneRect, bitmapPaint)
            val animatedFx = fx.filterNot { it is LocationFx.Prop }
            if (animatedFx.isNotEmpty()) {
                fxPainter.draw(canvas, animatedFx, sceneRect, now)
                needAnim = true
            }
            fxPainter.drawDepthLayers(canvas, cast, fx, sceneRect)
        } else {
            fillPaint.color = PLACEHOLDER
            canvas.drawRect(sceneRect, fillPaint)
        }
        val spark = tapSparkFx
        if (spark != null) {
            val active = fxPainter.drawTapSparks(canvas, spark, sceneRect, now)
            if (active) {
                needAnim = true
            } else {
                tapSparkFx = null
            }
        }
        if (needAnim) {
            postInvalidateOnAnimation()
        }
        val m = PixelUi.metrics(context)
        linePaint.strokeWidth = m.stroke.toFloat()
        textPaint.typeface = PixelUi.typeface(context)
        textPaint.textSize = m.textPx.toFloat()
        for (spot in spots) {
            val rect = rectOf(spot)
            val pressed = spot.id == pressedId
            if (pressed) {
                fillPaint.color = PRESSED_FILL
                canvas.drawRect(rect, fillPaint)
            }
            if (spot.id == GO_LEFT || spot.id == GO_RIGHT) drawArrow(canvas, rect, spot.id == GO_LEFT, pressed)
            // Пока для локации нет картинки, рамки и названия областей видны всегда, иначе нечего нажимать.
            if (pressed || debug || bitmap == null) {
                linePaint.color = if (pressed) PixelUi.ACCENT else DEBUG_LINE
                canvas.drawRect(rect, linePaint)
            }
            // Названия областей видны всегда: на готовой картинке иначе не понять, что можно нажать.
            drawLabel(canvas, spot.label, rect, if (pressed) PixelUi.ACCENT else DEBUG_LINE, m.textPx)
        }
    }

    private var arrowLeftIcon: Bitmap? = null
    private var arrowRightIcon: Bitmap? = null
    private var arrowIconsLoaded = false

    /**
     * Стрелка перехода между локациями на краю экрана (области go_left и go_right).
     * Если в assets есть ui/arrow_left.png и ui/arrow_right.png, рисуются они, иначе пиксельная стрелка.
     */
    private fun drawArrow(canvas: Canvas, rect: Rect, left: Boolean, pressed: Boolean) {
        if (!arrowIconsLoaded) {
            arrowIconsLoaded = true
            arrowLeftIcon = AssetImages.ui(context, "arrow_left")
            arrowRightIcon = AssetImages.ui(context, "arrow_right")
        }
        val icon = if (left) arrowLeftIcon else arrowRightIcon
        val size = min(rect.width(), rect.height() / 2)
        val box = Rect(rect.centerX() - size / 2, rect.centerY() - size / 2, rect.centerX() + size / 2, rect.centerY() + size / 2)
        if (icon != null) {
            canvas.drawBitmap(icon, null, box, bitmapPaint)
            return
        }
        val unit = max(2, size / 8)
        fillPaint.color = if (pressed) PixelUi.ACCENT else ARROW_COLOR
        for (row in -3..3) {
            val reach = 4 - kotlin.math.abs(row)
            val y = box.centerY() + row * unit - unit / 2
            val x0 = if (left) box.left else box.right - reach * unit
            canvas.drawRect(x0.toFloat(), y.toFloat(), (x0 + reach * unit).toFloat(), (y + unit).toFloat(), fillPaint)
        }
        val shaftX = if (left) box.left + 4 * unit else box.right - 8 * unit
        canvas.drawRect(shaftX.toFloat(), (box.centerY() - unit / 2).toFloat(), (shaftX + 4 * unit).toFloat(), (box.centerY() + unit / 2 + unit % 2).toFloat(), fillPaint)
    }

    private fun drawLabel(canvas: Canvas, text: String, rect: Rect, color: Int, textPx: Int) {
        val width = textPaint.measureText(text).roundToInt()
        val pad = textPx / 4
        val left = rect.left.coerceIn(sceneRect.left, max(sceneRect.left, sceneRect.right - width - pad * 2))
        val top = max(sceneRect.top, rect.top - textPx - pad * 2)
        fillPaint.color = LABEL_BACKGROUND
        canvas.drawRect(left.toFloat(), top.toFloat(), (left + width + pad * 2).toFloat(), (top + textPx + pad * 2).toFloat(), fillPaint)
        textPaint.color = color
        canvas.drawText(text, (left + pad).toFloat(), (top + pad + textPx).toFloat() - textPx * 0.125f, textPaint)
    }

    private fun rectOf(spot: Spot): Rect {
        val l = sceneRect.left + (spot.x * sceneRect.width()).roundToInt()
        val t = sceneRect.top + (spot.y * sceneRect.height()).roundToInt()
        val r = sceneRect.left + ((spot.x + spot.w) * sceneRect.width()).roundToInt()
        val b = sceneRect.top + ((spot.y + spot.h) * sceneRect.height()).roundToInt()
        return Rect(l, t, r, b)
    }

    private fun spotAt(x: Float, y: Float): Spot? =
        spots.lastOrNull { rectOf(it).contains(x.toInt(), y.toInt()) }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (spots.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                longPressFired = false
                startId = spotAt(event.x, event.y)?.id
                pressedId = startId
                invalidate()
                if (debug) postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                if (abs(event.x - downX) > slop || abs(event.y - downY) > slop) removeCallbacks(longPress)
                val over = spotAt(event.x, event.y)?.id
                val shouldPress = if (over != null && over == startId) over else null
                if (shouldPress != pressedId) {
                    pressedId = shouldPress
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                val hit = spotAt(event.x, event.y)
                val id = startId
                pressedId = null
                startId = null
                invalidate()
                if (!longPressFired) {
                    if (hit != null && hit.id == id) {
                        val tapX = if (sceneRect.width() > 0) {
                            ((event.x - sceneRect.left) / sceneRect.width()).coerceIn(hit.x, hit.x + hit.w)
                        } else {
                            hit.x + hit.w / 2f
                        }
                        val tapY = if (sceneRect.height() > 0) {
                            ((event.y - sceneRect.top) / sceneRect.height()).coerceIn(hit.y, hit.y + hit.h)
                        } else {
                            hit.y + hit.h / 2f
                        }
                        onSpotTap?.invoke(hit.id, tapX, tapY)
                    } else {
                        onEmptyTap?.invoke()
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                pressedId = null
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    companion object {
        const val LOGICAL_W = 320
        const val LOGICAL_H = 180
        private val PLACEHOLDER = 0xFF1C1C2C.toInt()
        private val PRESSED_FILL = 0x66FFD24D
        private val DEBUG_LINE = 0xFF58E0A0.toInt()
        private val LABEL_BACKGROUND = 0xCC000000.toInt()
        private val ARROW_COLOR = 0xFFF0F0FF.toInt()

        /** Идентификаторы областей-стрелок перехода между локациями (на краях экрана). */
        const val GO_LEFT = "go_left"
        const val GO_RIGHT = "go_right"
    }
}
