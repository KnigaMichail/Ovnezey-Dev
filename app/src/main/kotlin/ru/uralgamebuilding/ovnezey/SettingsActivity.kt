package ru.uralgamebuilding.ovnezey

import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Настройки. Выбор языка меняет и интерфейс, и текст в игре. Экран перестраивается на месте, без пересоздания
 * активности: иначе при каждом переключении он мигает.
 */
class SettingsActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        build()
    }

    private fun build() {
        val language = services.settings.language
        appliedLanguage = language
        appliedTextSizeStep = services.settings.textSizeStep
        val text: Context = LocaleHelper.wrap(this, language)
        val root = FrameLayout(this).apply { setBackgroundColor(PixelUi.BG) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(PixelUi.label(this, text.getString(R.string.settings_title), sizeSteps = 2, color = PixelUi.ACCENT), PixelUi.matchWidth(this, 3))
        column.addView(PixelUi.label(this, text.getString(R.string.settings_language), color = PixelUi.MUTED), PixelUi.matchWidth(this))

        val current = services.settings.languageChoice
        val options = listOf(
            LanguageChoice.AUTO to R.string.language_auto,
            LanguageChoice.RU to R.string.language_ru,
            LanguageChoice.EN to R.string.language_en,
        )
        for ((choice, label) in options) {
            column.addView(
                PixelUi.button(this, (if (choice == current) "> " else "  ") + text.getString(label)) {
                    if (services.settings.languageChoice != choice) {
                        services.settings.languageChoice = choice
                        build()
                    }
                }.also { it.gravity = Gravity.START or Gravity.CENTER_VERTICAL },
                PixelUi.matchWidth(this),
            )
        }

        column.addView(PixelUi.spacing(this))
        column.addView(PixelUi.label(this, text.getString(R.string.settings_text_size), color = PixelUi.MUTED), PixelUi.matchWidth(this))
        val sizeNames = intArrayOf(R.string.text_size_small, R.string.text_size_normal, R.string.text_size_large, R.string.text_size_huge)
        val step = services.settings.textSizeStep
        column.addView(
            PixelUi.button(this, text.getString(sizeNames[step])) {
                services.settings.textSizeStep = (step + 1) % sizeNames.size
                build()
            }.also { it.gravity = Gravity.START or Gravity.CENTER_VERTICAL },
            PixelUi.matchWidth(this),
        )

        column.addView(PixelUi.spacing(this))
        column.addView(PixelUi.label(this, text.getString(R.string.settings_hotspots), color = PixelUi.MUTED), PixelUi.matchWidth(this))
        val debugOn = services.settings.debugHotspots
        column.addView(
            PixelUi.button(this, text.getString(if (debugOn) R.string.on else R.string.off)) {
                services.settings.debugHotspots = !debugOn
                build()
            }.also { it.gravity = Gravity.START or Gravity.CENTER_VERTICAL },
            PixelUi.matchWidth(this),
        )
        column.addView(PixelUi.spacing(this))
        column.addView(PixelUi.label(this, text.getString(R.string.settings_easy_minigames), color = PixelUi.MUTED), PixelUi.matchWidth(this))
        val easyOn = services.settings.easyMinigames
        column.addView(
            PixelUi.button(this, text.getString(if (easyOn) R.string.on else R.string.off)) {
                services.settings.easyMinigames = !easyOn
                build()
            }.also { it.gravity = Gravity.START or Gravity.CENTER_VERTICAL },
            PixelUi.matchWidth(this),
        )
        column.addView(PixelUi.spacing(this))
        column.addView(PixelUi.button(this, text.getString(R.string.back)) { finish() }, PixelUi.matchWidth(this))

        val width = (resources.displayMetrics.widthPixels * 0.62f).toInt()
        val pad = PixelUi.metrics(this).pad * 2
        column.setPadding(0, pad, 0, pad)
        val scroll = android.widget.ScrollView(this).apply { isFillViewport = true; addView(column, FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL)) }
        root.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
    }
}
