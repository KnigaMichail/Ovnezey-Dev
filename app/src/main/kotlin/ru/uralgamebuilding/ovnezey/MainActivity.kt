package ru.uralgamebuilding.ovnezey

import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import ru.uralgamebuilding.ovnezey.engine.GameState
import ru.uralgamebuilding.ovnezey.engine.LoadResult
import ru.uralgamebuilding.ovnezey.engine.MinigameKind
import ru.uralgamebuilding.ovnezey.engine.Node
import ru.uralgamebuilding.ovnezey.engine.RejectReason
import ru.uralgamebuilding.ovnezey.engine.SaveSlots
import ru.uralgamebuilding.ovnezey.engine.Side
import ru.uralgamebuilding.ovnezey.engine.Step
import ru.uralgamebuilding.ovnezey.engine.StoryRunner
import ru.uralgamebuilding.ovnezey.engine.UseResult
import java.io.IOException
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Игровой экран: иллюстрация локации, рассказчик и диалоги, персонажи слева и справа, выбор кнопками,
 * осмотр с областями нажатия и рюкзак. Вся логика сюжета в модуле engine, здесь только отображение
 * и вызовы сохранения. Партию задаёт меню или экран слотов через [Services.runner].
 */
class MainActivity : BaseActivity() {
    private var runner: StoryRunner? = null
    private lateinit var root: FrameLayout
    private lateinit var scene: SceneView
    private lateinit var speakerView: TextView
    private lateinit var textView: TextView
    private lateinit var choicesView: LinearLayout
    private lateinit var choicesScroll: ScrollView
    private lateinit var portraitLeft: ImageView
    private lateinit var portraitRight: ImageView
    private lateinit var menuButton: Button
    private lateinit var backpackButton: Button
    private lateinit var textPanel: View
    private lateinit var effect: EffectView

    /** Позиция сюжета, для которой запущена мини-игра или вставка: чтобы не перезапускать их при каждой перерисовке. */
    private var effectKey: String? = null

    /** Предмет, выбранный в рюкзаке для применения на область. Не сохраняется: это состояние интерфейса. */
    private var selectedItem: String? = null
    private var shownLocation: String? = null
    private var shownScene: String? = null

    private var currentChoicePos: Pair<Float, Float>? = null
    private var needsChoiceReposition = false
    private var resetChoiceScrollPending = false

    private var isNavigating = false
    private var pendingHotspotRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_novel)
        root = findViewById(R.id.root)
        scene = findViewById(R.id.scene)
        speakerView = findViewById(R.id.speaker)
        textView = findViewById(R.id.text)
        choicesView = findViewById(R.id.choices)
        choicesScroll = findViewById(R.id.choicesScroll)
        portraitLeft = findViewById(R.id.portraitLeft)
        portraitRight = findViewById(R.id.portraitRight)
        textPanel = findViewById(R.id.textPanel)
        layoutPortraits()
        textPanel.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom -> if (bottom - top != oldBottom - oldTop) layoutPortraits() }

        root.viewTreeObserver.addOnPreDrawListener(android.view.ViewTreeObserver.OnPreDrawListener {
            if (needsChoiceReposition && currentChoicePos != null) {
                needsChoiceReposition = false
                if (positionChoices()) return@OnPreDrawListener false
            }
            true
        })

        PixelUi.styleText(this, speakerView, color = PixelUi.ACCENT)
        PixelUi.styleText(this, textView)
        val m = PixelUi.metrics(this)
        effect = EffectView(this).apply { visibility = View.GONE }
        root.addView(effect, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        menuButton = PixelUi.button(this, getString(R.string.game_menu)) { showPauseMenu() }
        root.addView(
            menuButton,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
                .apply { setMargins(m.pad, m.pad, m.pad, m.pad) },
        )
        backpackButton = PixelUi.button(this, getString(R.string.backpack)) { showBackpack() }
        root.addView(
            backpackButton,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                .apply { setMargins(m.pad, m.pad, m.pad, m.pad) },
        )
        root.setOnClickListener { onTap() }
        scene.onSpotTap = { id, x, y -> onHotspot(id, x, y) }
        scene.onEmptyTap = { scene.clearSpotSparks(); clearSelection() }
        scene.onDebugPoint = { x, y ->
            Toast.makeText(this, String.format(Locale.US, "x=%.2f  y=%.2f", x, y), Toast.LENGTH_SHORT).show()
        }

        val story = services.story
        if (story == null) {
            speakerView.text = ""
            textView.text = getString(R.string.story_error, services.storyError)
            backpackButton.visibility = View.GONE
            return
        }
        runner = services.runner ?: restoreAutosave()
        if (runner == null) {
            finish()
            return
        }
        services.runner = runner
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runner = services.runner
        selectedItem = null
        shownLocation = null
        shownScene = null
        portraitLeft.visibility = View.INVISIBLE
        portraitRight.visibility = View.INVISIBLE
        render()
    }

    override fun onResume() {
        super.onResume()
        scene.debug = services.settings.debugHotspots
        render()
    }

    override fun onPause() {
        super.onPause()
        pendingHotspotRunnable?.let { root.removeCallbacks(it) }
        pendingHotspotRunnable = null
        isNavigating = false
        scene.clearSpotSparks()
        // Мини-игра по времени не должна идти в фоне: при возвращении она начнётся заново с той же позиции.
        effect.stop()
        effectKey = null
        autosave()
    }

    override fun onBackPressed() {
        if (dismissOverlay()) return
        showPauseMenu()
    }

    /** Процесс мог быть завершён системой: партия берётся из автосохранения. */
    private fun restoreAutosave(): StoryRunner? {
        val result = services.load(SaveSlots.AUTO_KEY)
        return (result as? LoadResult.Loaded)?.runner
    }

    private fun onTap() {
        val r = runner ?: return
        if (hasOverlay() || r.step !is Step.Say) return
        val before = r.state
        r.advance()
        afterChange(before)
    }

    private fun afterChange(before: GameState) {
        val r = runner ?: return
        if (r.state.isSignificantChangeFrom(before)) autosave()
        render()
    }

    private fun autosave() {
        if (services.developerScene != null) return
        val r = runner ?: return
        val story = services.story ?: return
        try {
            services.slots.saveAuto(r.state, story)
        } catch (e: IOException) {
            Toast.makeText(this, R.string.autosave_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun render() {
        val r = runner ?: return
        val lang = services.settings.language
        if (r.language != lang) {
            r.language = lang
            r.translations = services.loadTranslations(lang)
        }
        val location = r.state.location
        val story = services.story ?: return
        if (location != shownLocation || r.state.scene != shownScene) {
            scene.setLocationImage(location?.let { AssetImages.location(this, it) })
            val locationEffects = location?.let { LocationFx.load(this, it) } ?: emptyList()
            val sceneDroplets = story.droplets[r.state.scene].orEmpty().map {
                LocationFx.Droplet(it.direction, it.length, it.speed, it.count, it.floor)
            }
            scene.setEffects(locationEffects + sceneDroplets)
            shownLocation = location
            shownScene = r.state.scene
        }
        if (selectedItem != null && r.inventoryItems.none { it.id == selectedItem }) selectedItem = null
        backpackButton.visibility = if (r.inventoryItems.isEmpty()) View.GONE else View.VISIBLE

        currentChoicePos = null
        needsChoiceReposition = false
        choicesView.removeAllViews()
        choicesView.visibility = View.GONE
        choicesScroll.visibility = View.GONE
        scene.setSpots(emptyList())
        val step = r.step
        val effectStep = step is Step.Minigame || step is Step.Show
        portraitLeft.visibility = View.INVISIBLE
        portraitRight.visibility = View.INVISIBLE
        scene.setCast(if (effectStep) emptyList() else r.state.cast)
        if (!effectStep) {
            effect.stop()
            effect.visibility = View.GONE
            effectKey = null
        }
        when (step) {
            is Step.Say -> showSay(step)
            is Step.Choose -> showChoices(step)
            is Step.Explore -> showExplore(step)
            is Step.Minigame -> showEffect { it.startMinigame(step.kind, step.count, step.seconds, step.label, services.settings.easyMinigames, when (step.kind) {
                MinigameKind.WAKE -> revealImage()
                MinigameKind.CRATE -> AssetImages.location(this, "crate_inside_open")
                else -> null
            }, currentLocationImage()) }
            is Step.Show -> showEffect { it.startShow(step.kind, step.text, currentLocationImage()) }
            Step.End -> showEnd()
        }
        // Пустая панель текста не рисуется: иначе она закрывает нижнюю часть сцены и области осмотра.
        textPanel.visibility = if (effectStep || (speakerView.text.isEmpty() && textView.text.isEmpty())) View.GONE else View.VISIBLE
        if (effectStep) backpackButton.visibility = View.GONE
    }

    /** Картинка текущей локации: фон для мини-игр и вставок. */
    private fun currentLocationImage(): Bitmap? = runner?.state?.location?.let { AssetImages.location(this, it) }

    /** Картинка локации, в которую приведёт успех мини-игры «Очнуться»: проверяется на копии состояния. */
    private fun revealImage(): Bitmap? {
        val story = services.story ?: return null
        val state = runner?.state ?: return null
        val location = try {
            StoryRunner(story, state).apply { finishMinigame(true) }.state.location
        } catch (e: IllegalStateException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
        return location?.let { AssetImages.location(this, it) }
    }

    /** Показывает полноэкранный эффект и запускает его один раз для текущей позиции сюжета. */
    private fun showEffect(start: (EffectView) -> Unit) {
        val r = runner ?: return
        speakerView.text = ""
        textView.text = ""
        effect.visibility = View.VISIBLE
        val key = "${r.state.scene}#${r.state.index}"
        if (effectKey == key && effect.isRunning) return
        effectKey = key
        effect.onFinished = { success ->
            val current = runner
            if (current != null && "${current.state.scene}#${current.state.index}" == key) {
                val before = current.state
                when (current.step) {
                    is Step.Minigame -> current.finishMinigame(success)
                    is Step.Show -> current.advance()
                    else -> {}
                }
                effectKey = null
                afterChange(before)
            }
        }
        start(effect)
    }

    private fun showSay(step: Step.Say) {
        speakerView.text = step.speaker.orEmpty()
        textView.text = step.text
        val active = when (step.side) {
            Side.LEFT -> portraitLeft
            Side.RIGHT -> portraitRight
            Side.NONE -> null
        }
        val id = step.speakerId
        // Виден только говорящий; в речи рассказчика и на других шагах портретов нет.
        portraitLeft.visibility = View.INVISIBLE
        portraitRight.visibility = View.INVISIBLE
        if (active != null && id != null) {
            val drawable = AssetImages.portrait(this, id)
            if (drawable != null) {
                active.setImageDrawable(drawable)
                active.visibility = View.VISIBLE
            }
        }
    }

    /** Размер и положение портретов: доля высоты экрана, над панелью текста. */
    private fun layoutPortraits() {
        val dm = resources.displayMetrics
        val h = (dm.heightPixels * 0.30f).toInt()
        val w = (h * 0.8f).toInt()
        val side = (dm.widthPixels * 0.04f).toInt()
        val bottom = if (textPanel.height > 0) textPanel.height else (dm.heightPixels * 0.2f).toInt()
        for ((view, isLeft) in listOf(portraitLeft to true, portraitRight to false)) {
            val lp = view.layoutParams as FrameLayout.LayoutParams
            lp.width = w
            lp.height = h
            lp.bottomMargin = bottom
            if (isLeft) lp.marginStart = side else lp.marginEnd = side
            view.layoutParams = lp
        }
    }

    private fun showChoices(step: Step.Choose) {
        speakerView.text = ""
        textView.text = ""
        choicesView.visibility = View.VISIBLE
        step.options.forEachIndexed { index, option ->
            val lp = PixelUi.matchWidth(this)
            if (index == step.options.lastIndex) lp.bottomMargin = 0
            choicesView.addView(
                PixelUi.button(this, option.text) {
                    val r = runner ?: return@button
                    val before = r.state
                    r.choose(index)
                    afterChange(before)
                },
                lp,
            )
        }
        currentChoicePos = step.x to step.y
        resetChoiceScrollPending = true
        needsChoiceReposition = false
        positionChoices()
    }

    private fun showExplore(step: Step.Explore) {
        speakerView.text = ""
        val name = runner?.inventoryItems?.firstOrNull { it.id == selectedItem }?.name
        textView.text = if (name != null) getString(R.string.item_selected, name) else ""
        scene.setSpots(step.hotspots.map { SceneView.Spot(it.id, it.label, it.x, it.y, it.w, it.h) })
    }

    private fun showEnd() {
        speakerView.text = ""
        textView.text = ""
        choicesView.visibility = View.VISIBLE
        val lp = PixelUi.matchWidth(this).apply { bottomMargin = 0 }
        choicesView.addView(
            PixelUi.button(this, getString(R.string.restart)) {
                try {
                    runner = services.developerScene?.let(services::startDeveloperScene) ?: services.startNew()
                } catch (e: IOException) {
                    Toast.makeText(this, R.string.autosave_failed, Toast.LENGTH_SHORT).show()
                    return@button
                }
                selectedItem = null
                shownLocation = null
                shownScene = null
                portraitLeft.visibility = View.INVISIBLE
                portraitRight.visibility = View.INVISIBLE
                render()
            },
            lp,
        )
        currentChoicePos = Node.Choice.DEFAULT_POS to Node.Choice.DEFAULT_POS
        resetChoiceScrollPending = true
        needsChoiceReposition = false
        positionChoices()
    }

    private fun availableChoiceBounds(): ChoiceBounds {
        val m = PixelUi.metrics(this)
        val edgePad = max(m.pad, (24 * resources.displayMetrics.density).roundToInt())
        var safeLeft = root.paddingLeft
        var safeTop = root.paddingTop
        var safeRight = root.paddingRight
        var safeBottom = root.paddingBottom
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            root.rootWindowInsets?.displayCutout?.let { cutout ->
                safeLeft = max(safeLeft, cutout.safeInsetLeft)
                safeTop = max(safeTop, cutout.safeInsetTop)
                safeRight = max(safeRight, cutout.safeInsetRight)
                safeBottom = max(safeBottom, cutout.safeInsetBottom)
            }
        }
        val menuBottom = if (menuButton.visibility == View.VISIBLE) menuButton.bottom else 0
        val backpackBottom = if (backpackButton.visibility == View.VISIBLE) backpackButton.bottom else 0
        val topButtonsBottom = max(menuBottom, backpackBottom)
        val left = safeLeft + edgePad
        val right = max(left, root.width - safeRight - edgePad)
        val top = max(safeTop + edgePad, topButtonsBottom + m.pad)
        val bottom = max(top, root.height - safeBottom - edgePad)
        return ChoiceBounds(left, top, right, bottom)
    }

    /** Измеряет фактический размер блока кнопок и позиционирует [choicesScroll] по его центру. */
    private fun positionChoices(): Boolean {
        val pos = currentChoicePos ?: return false
        if (root.width <= 0 || root.height <= 0 || menuButton.bottom <= 0) {
            needsChoiceReposition = true
            if (choicesScroll.visibility == View.VISIBLE) {
                choicesScroll.visibility = View.INVISIBLE
            }
            return false
        }
        val bounds = availableChoiceBounds()
        val availW = max(1, bounds.right - bounds.left)
        choicesView.measure(
            View.MeasureSpec.makeMeasureSpec(availW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val placement = ChoiceLayout.computePlacement(
            bounds = bounds,
            groupWidth = choicesView.measuredWidth,
            groupHeight = choicesView.measuredHeight,
            normX = pos.first,
            normY = pos.second,
        )
        val lp = (choicesScroll.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(placement.width, placement.height, Gravity.TOP or Gravity.START)
        val changed = lp.width != placement.width ||
            lp.height != placement.height ||
            lp.gravity != (Gravity.TOP or Gravity.START) ||
            lp.leftMargin != placement.left ||
            lp.topMargin != placement.top ||
            lp.rightMargin != 0 ||
            lp.bottomMargin != 0
        if (changed) {
            lp.gravity = Gravity.TOP or Gravity.START
            lp.width = placement.width
            lp.height = placement.height
            lp.leftMargin = placement.left
            lp.topMargin = placement.top
            lp.rightMargin = 0
            lp.bottomMargin = 0
            choicesScroll.layoutParams = lp
        }
        choicesScroll.isVerticalScrollBarEnabled = placement.needsScroll
        val visChanged = choicesScroll.visibility != View.VISIBLE
        if (visChanged) choicesScroll.visibility = View.VISIBLE
        if (resetChoiceScrollPending) {
            resetChoiceScrollPending = false
            choicesScroll.scrollTo(0, 0)
            choicesScroll.post { choicesScroll.scrollTo(0, 0) }
        }
        return changed || visChanged
    }

    /** Нажатие на область: сперва проигрывается краткий эффект искр (если в сценарии задан параметр sparks:N), затем выполняется переход в её сцену или применение предмета. */
    private fun onHotspot(id: String, x: Float = 0.5f, y: Float = 0.5f) {
        val r = runner ?: return
        val exploreStep = r.step as? Step.Explore ?: return
        if (hasOverlay() || isNavigating) return

        val spotView = exploreStep.hotspots.firstOrNull { it.id == id }
        val sparkCount = spotView?.sparks ?: 0
        val duration = if (sparkCount > 0) scene.playSpotSparks(x, y, sparkCount) else 0L

        if (duration > 0) {
            isNavigating = true
            val runnable = Runnable {
                pendingHotspotRunnable = null
                isNavigating = false
                scene.clearSpotSparks()
                performHotspotTap(id)
            }
            pendingHotspotRunnable = runnable
            root.postDelayed(runnable, duration)
        } else {
            performHotspotTap(id)
        }
    }

    private fun performHotspotTap(id: String) {
        val r = runner ?: return
        if (hasOverlay() || r.step !is Step.Explore) return
        val before = r.state
        val item = selectedItem
        if (item == null) {
            r.tap(id)
            afterChange(before)
            return
        }
        when (val result = r.useItem(item, id)) {
            UseResult.Used, UseResult.Reaction -> {
                selectedItem = null
                afterChange(before)
            }
            is UseResult.Rejected -> {
                if (result.reason == RejectReason.NO_EFFECT) {
                    // Состояние не изменилось, предмет остаётся выбранным: можно попробовать другую область.
                    textView.text = getString(R.string.item_no_effect)
                } else {
                    selectedItem = null
                    render()
                }
            }
        }
    }

    private fun clearSelection() {
        if (selectedItem == null) return
        selectedItem = null
        render()
    }

    private fun showBackpack() {
        val r = runner ?: return
        if (hasOverlay()) return
        val items = r.inventoryItems
        if (items.isEmpty()) return
        val content = BackpackPanel.build(this, items, canUse = r.step is Step.Explore) { item ->
            dismissOverlay()
            selectedItem = item.id
            render()
        }
        showDialog(getString(R.string.backpack), null, listOf(DialogAction(getString(R.string.close)) {}), content)
    }

    private fun showPauseMenu() {
        if (hasOverlay()) return
        showDialog(
            getString(R.string.game_menu),
            null,
            listOf(
                DialogAction(getString(R.string.game_resume)) {},
                DialogAction(getString(R.string.game_save)) { openSlots(SlotsActivity.MODE_SAVE) },
                DialogAction(getString(R.string.game_load)) { openSlots(SlotsActivity.MODE_LOAD) },
                DialogAction(getString(R.string.menu_settings)) { startActivity(Intent(this, SettingsActivity::class.java)) },
                DialogAction(getString(R.string.game_to_main_menu)) { finish() },
            ),
        )
    }

    private fun openSlots(mode: String) {
        startActivity(Intent(this, SlotsActivity::class.java).putExtra(SlotsActivity.EXTRA_MODE, mode))
    }
}
