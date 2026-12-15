package ru.uralgamebuilding.ovnezey

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** Быстрый запуск любой сцены сценария, доступный только при наличии @developer. */
class DeveloperScenesActivity : BaseActivity() {
    private lateinit var sceneList: LinearLayout
    private lateinit var search: EditText
    private lateinit var sceneIds: List<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val story = services.story
        if (story == null || !story.developerEnabled) {
            finish()
            return
        }
        sceneIds = story.scenes.keys.toList()

        val root = FrameLayout(this).apply { setBackgroundColor(PixelUi.BG) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val width = (resources.displayMetrics.widthPixels * 0.72f).toInt()
        val metrics = PixelUi.metrics(this)

        column.addView(
            PixelUi.label(this, getString(R.string.dev_scenes_title), sizeSteps = 2, color = PixelUi.ACCENT),
            PixelUi.matchWidth(this, 2),
        )
        search = EditText(this).apply {
            hint = getString(R.string.dev_scenes_search)
            setHintTextColor(PixelUi.MUTED)
            setTextColor(PixelUi.TEXT)
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(metrics.pad, metrics.pad, metrics.pad, metrics.pad)
            PixelUi.styleText(this@DeveloperScenesActivity, this)
            background = PixelUi.frame(PixelUi.BUTTON, PixelUi.BORDER, metrics.stroke)
        }
        column.addView(search, PixelUi.matchWidth(this, 2))

        sceneList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val listScroll = ScrollView(this).apply {
            isFillViewport = false
            addView(sceneList, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        column.addView(listScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        column.addView(PixelUi.button(this, getString(R.string.back)) { finish() }, PixelUi.matchWidth(this, 2))
        column.setPadding(0, metrics.pad * 2, 0, metrics.pad * 2)

        val centered = LinearLayout(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(column, LinearLayout.LayoutParams(width, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        root.addView(centered, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = showScenes(s?.toString().orEmpty())
            override fun afterTextChanged(s: Editable?) = Unit
        })
        showScenes("")
        search.clearFocus()
    }

    private fun showScenes(query: String) {
        sceneList.removeAllViews()
        val matching = sceneIds.filter { it.contains(query.trim(), ignoreCase = true) }
        if (matching.isEmpty()) {
            sceneList.addView(PixelUi.label(this, getString(R.string.dev_scenes_empty), color = PixelUi.MUTED))
            return
        }
        matching.forEach { sceneId ->
            sceneList.addView(
                PixelUi.button(this, sceneId) { startScene(sceneId) }.also {
                    it.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                },
                PixelUi.matchWidth(this),
            )
        }
    }

    private fun startScene(sceneId: String) {
        services.startDeveloperScene(sceneId)
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}
