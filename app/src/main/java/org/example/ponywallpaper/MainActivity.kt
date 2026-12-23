package org.example.ponywallpaper

import android.app.Activity
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Build
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.text.InputType
import java.util.Locale
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

/** Shared preference names and defaults used by the activity and wallpaper service. */
internal object WallpaperPrefs {
    const val PREFS_NAME = "pony_wallpaper_settings"
    const val RUNTIME_STATS_PREFS_NAME = "pony_wallpaper_runtime_stats"
    const val ACTION_SETTINGS_CHANGED = "org.example.ponywallpaper.action.WALLPAPER_SETTINGS_CHANGED"
    const val ACTION_PERFORMANCE_STATS_CHANGED = "org.example.ponywallpaper.action.PERFORMANCE_STATS_CHANGED"

    const val KEY_SCROLL_SPEED_DP_PER_SECOND = "scroll_speed_dp_s"
    const val KEY_PONY_SIZE_PERCENT = "pony_size_percent"
    const val KEY_PONY_ANIMATION_SPEED_PERCENT = "pony_animation_speed_percent"
    const val KEY_BACKGROUND_ASSET = "background_asset"
    const val KEY_CUSTOM_BACKGROUND_FILE = "custom_background_file"
    const val KEY_CUSTOM_BACKGROUND_FIT_MODE = "custom_background_fit_mode"
    const val KEY_BACKGROUND_SIZE_PERCENT = "background_size_percent"
    const val KEY_FIREWORKS_ENABLED = "fireworks_enabled"
    const val KEY_FIREWORK_STYLE = "firework_style"
    const val KEY_FIREWORK_SIZE_PERCENT = "firework_size_percent"
    const val KEY_FIREWORK_INTENSITY_PERCENT = "firework_intensity_percent"

    const val KEY_DEBUG_FPS = "debug_fps"
    const val KEY_DEBUG_AVG_RENDER_MS = "debug_avg_render_ms"
    const val KEY_DEBUG_AVG_LOCK_MS = "debug_avg_lock_ms"
    const val KEY_DEBUG_AVG_SCENE_MS = "debug_avg_scene_ms"
    const val KEY_DEBUG_AVG_POST_MS = "debug_avg_post_ms"
    const val KEY_DEBUG_AVG_BACKGROUND_MS = "debug_avg_background_ms"
    const val KEY_DEBUG_AVG_SKY_MS = "debug_avg_sky_ms"
    const val KEY_DEBUG_AVG_PANORAMA_MS = "debug_avg_panorama_ms"
    const val KEY_DEBUG_AVG_BACKGROUND_SETUP_MS = "debug_avg_background_setup_ms"
    const val KEY_DEBUG_AVG_SNOW_MS = "debug_avg_snow_ms"
    const val KEY_DEBUG_AVG_PONIES_MS = "debug_avg_ponies_ms"
    const val KEY_DEBUG_AVG_FIREWORKS_MS = "debug_avg_fireworks_ms"
    const val KEY_DEBUG_CANVAS_MODE = "debug_canvas_mode"
    const val KEY_DEBUG_ACTIVE_PONIES = "debug_active_ponies"
    const val KEY_DEBUG_MODE = "debug_mode"
    const val KEY_DEBUG_REFRESH_RATE_HZ = "debug_refresh_rate_hz"
    const val KEY_DEBUG_DROPPED_FRAMES = "debug_dropped_frames"
    const val KEY_DEBUG_STATS_UPDATED_AT = "debug_stats_updated_at"

    const val DEFAULT_SCROLL_SPEED_DP_PER_SECOND = 64f
    const val MIN_SCROLL_SPEED_DP_PER_SECOND = 5f
    const val MAX_SCROLL_SPEED_DP_PER_SECOND = 200f

    const val DEFAULT_PONY_SIZE_PERCENT = 100f
    const val MIN_PONY_SIZE_PERCENT = 50f
    const val MAX_PONY_SIZE_PERCENT = 150f

    const val DEFAULT_PONY_ANIMATION_SPEED_PERCENT = 100f
    const val MIN_PONY_ANIMATION_SPEED_PERCENT = 25f
    const val MAX_PONY_ANIMATION_SPEED_PERCENT = 200f

    const val DEFAULT_BACKGROUND_ASSET = "tabun_header_bg_1920x512.png"
    const val DEFAULT_BACKGROUND_SIZE_PERCENT = 100f
    const val CUSTOM_BACKGROUND_FIT_COVER = "cover"
    const val CUSTOM_BACKGROUND_FIT_CONTAIN = "contain"
    const val DEFAULT_CUSTOM_BACKGROUND_FIT_MODE = CUSTOM_BACKGROUND_FIT_COVER
    const val MIN_BACKGROUND_SIZE_PERCENT = 50f
    const val MAX_BACKGROUND_SIZE_PERCENT = 200f

    const val DEFAULT_FIREWORKS_ENABLED = true

    const val FIREWORK_STYLE_STARBURST = "starburst"
    const val FIREWORK_STYLE_SPARKS = "sparks"
    const val FIREWORK_STYLE_MAGIC = "magic"
    const val DEFAULT_FIREWORK_STYLE = FIREWORK_STYLE_STARBURST

    const val DEFAULT_FIREWORK_SIZE_PERCENT = 100f
    const val MIN_FIREWORK_SIZE_PERCENT = 50f
    const val MAX_FIREWORK_SIZE_PERCENT = 200f

    const val DEFAULT_FIREWORK_INTENSITY_PERCENT = 100f
    const val MIN_FIREWORK_INTENSITY_PERCENT = 25f
    const val MAX_FIREWORK_INTENSITY_PERCENT = 200f
}

/** Main page and a separate settings page for Pony Chaos. */
class MainActivity : Activity() {

    private val uiHandler = Handler(Looper.getMainLooper())
    private var latestPerformanceStats: Bundle? = null
    private var performanceStatsReceiverRegistered = false
    private val performanceStatsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != WallpaperPrefs.ACTION_PERFORMANCE_STATS_CHANGED) return
            latestPerformanceStats = intent.extras?.let { Bundle(it) }
            updateStats()
        }
    }

    private val preferences by lazy {
        getSharedPreferences(WallpaperPrefs.PREFS_NAME, MODE_PRIVATE)
    }
    private val runtimeStatsPreferences by lazy {
        getSharedPreferences(WallpaperPrefs.RUNTIME_STATS_PREFS_NAME, MODE_PRIVATE)
    }

    private lateinit var homePage: View
    private lateinit var settingsPage: View
    private lateinit var scrollSpeedInput: EditText
    private lateinit var ponySizeInput: EditText
    private lateinit var ponyAnimationSpeedInput: EditText
    private lateinit var backgroundSizeInput: EditText
    private lateinit var backgroundFitSpinner: Spinner
    private lateinit var backgroundPreview: ImageView
    private lateinit var backgroundNameView: TextView
    private lateinit var settingsStatus: TextView
    private lateinit var statsView: TextView
    private lateinit var fireworksSwitch: Switch
    private lateinit var fireworkStyleSpinner: Spinner
    private lateinit var fireworkSizeInput: EditText
    private lateinit var fireworkIntensityInput: EditText

    private var backgroundAssets: List<String> = emptyList()

    private val statsUpdater = object : Runnable {
        override fun run() {
            updateStats()
            uiHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(242, 247, 250))
        }
        homePage = buildHomePage()
        settingsPage = buildSettingsPage()
        root.addView(homePage, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
        root.addView(settingsPage, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
        settingsPage.visibility = View.GONE
        setContentView(root)
        updateStats()
    }

    private fun buildHomePage(): View {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(30), dp(24), dp(28))
            background = roundedBackground(Color.rgb(242, 247, 250), dp(24).toFloat())
        }

        val icon = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Pony Chaos"
        }
        content.addView(icon, LinearLayout.LayoutParams(dp(112), dp(112)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(18)
        })

        content.addView(makeTitle("Pony Chaos", 30f, bold = true), matchWrap())
        content.addView(makeText(
            "Живые обои с анимированными пони, панорамой и маленькими сюрпризами.",
            15f,
            centered = true
        ).apply {
            setPadding(dp(4), dp(10), dp(4), dp(24))
        }, matchWrap())

        val previewButton = makeActionButton("Открыть предпросмотр обоев", primary = true).apply {
            setOnClickListener { openWallpaperPreview() }
        }
        content.addView(previewButton, matchWrap())

        content.addView(makeText(
            "Если предпросмотр не открылся или Pony Chaos не появился в нём, попробуйте выбрать обои через системный список.",
            12f,
            centered = true
        ).apply { setPadding(dp(6), dp(8), dp(6), dp(4)) }, matchWrap())
        content.addView(makeActionButton("Открыть системный список обоев", primary = false).apply {
            setOnClickListener { openSystemWallpaperChooser() }
        }, matchWrap().apply { topMargin = dp(4) })

        if (isXiaomiFamilyDevice()) {
            content.addView(makeText("Почему это может происходить на Xiaomi / HyperOS?", 12f, centered = true).apply {
                setTextColor(Color.rgb(38, 112, 132))
                setPadding(dp(4), dp(5), dp(4), dp(5))
                setOnClickListener { showXiaomiPreviewHelp() }
            }, matchWrap())
        }

        val settingsButton = makeActionButton("Настройки", primary = false).apply {
            setOnClickListener { showSettingsPage() }
        }
        content.addView(settingsButton, matchWrap().apply { topMargin = dp(10) })

        val gamesButton = makeActionButton("Убить время", primary = false).apply {
            setOnClickListener {
                startActivity(Intent(this@MainActivity, GamesActivity::class.java))
            }
        }
        content.addView(gamesButton, matchWrap().apply { topMargin = dp(10) })

        content.addView(makeText(
            "Подсказка: коснись свободного места на обоях, чтобы запустить фейерверк.",
            13f,
            centered = true
        ).apply {
            setPadding(dp(8), dp(22), dp(8), dp(8))
        }, matchWrap())

        val installedVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: "—"
        content.addView(makeText("Версия $installedVersion", 12f, centered = true).apply {
            setTextColor(Color.rgb(130, 145, 155))
        }, matchWrap())

        return ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
    }

    private fun buildSettingsPage(): View {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(28))
        }

        val backButton = Button(this).apply {
            text = "← Назад"
            setTextColor(Color.rgb(40, 67, 82))
            backgroundTintList = ColorStateList.valueOf(Color.rgb(225, 235, 241))
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setOnClickListener { showHomePage() }
        }
        content.addView(backButton, matchWrap())
        content.addView(makeTitle("Настройки", 27f, bold = true).apply {
            gravity = Gravity.START
            setPadding(0, dp(18), 0, dp(12))
        }, matchWrap())

        content.addView(sectionTitle("Пони"), matchWrap())
        ponySizeInput = addNumberField(
            content,
            "Размер пони (%)",
            preferences.getFloat(
                WallpaperPrefs.KEY_PONY_SIZE_PERCENT,
                WallpaperPrefs.DEFAULT_PONY_SIZE_PERCENT
            ),
            "Меняет размер всех пони на экране. По умолчанию: 100%. Диапазон: 50–150%."
        )
        ponyAnimationSpeedInput = addNumberField(
            content,
            "Скорость анимации пони (%)",
            preferences.getFloat(
                WallpaperPrefs.KEY_PONY_ANIMATION_SPEED_PERCENT,
                WallpaperPrefs.DEFAULT_PONY_ANIMATION_SPEED_PERCENT
            ),
            "Ускоряет или замедляет движение внутри GIF. По умолчанию: 100%. Диапазон: 25–200%."
        )

        content.addView(sectionTitle("Фон"), matchWrap())
        scrollSpeedInput = addNumberField(
            content,
            "Скорость движения фона (dp/с)",
            preferences.getFloat(
                WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND,
                WallpaperPrefs.DEFAULT_SCROLL_SPEED_DP_PER_SECOND
            ),
            "Задаёт скорость движения фона. Встроенная панорама движется непрерывно, личное фото — плавно перемещается в доступных границах. По умолчанию: 64 dp/с. Диапазон: 5–200 dp/с."
        )

        content.addView(makeFieldLabel("Выбранный задний фон"), matchWrap())
        backgroundAssets = listBackgroundAssets()
        backgroundPreview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = roundedBackground(Color.rgb(225, 235, 241), dp(12).toFloat())
            clipToOutline = true
            contentDescription = "Предпросмотр выбранного фона"
        }
        content.addView(backgroundPreview, matchWrap().apply {
            height = dp(150)
            topMargin = dp(4)
        })
        backgroundNameView = makeText("", 13f).apply {
            setPadding(dp(2), dp(7), dp(2), dp(5))
        }
        content.addView(backgroundNameView, matchWrap())
        val choosePhotoButton = makeActionButton("Выбрать фото с устройства", primary = true).apply {
            setOnClickListener { openBackgroundImagePicker() }
        }
        content.addView(choosePhotoButton, matchWrap())

        val chooseBackgroundButton = makeActionButton("Выбрать встроенный фон", primary = false).apply {
            isEnabled = backgroundAssets.isNotEmpty()
            alpha = if (isEnabled) 1f else 0.65f
            setOnClickListener { showBackgroundPicker() }
        }
        content.addView(chooseBackgroundButton, matchWrap().apply { topMargin = dp(8) })

        val useDefaultBackgroundButton = makeActionButton("Вернуться к стандартному фону", primary = false).apply {
            setOnClickListener { useDefaultBackground() }
        }
        content.addView(useDefaultBackgroundButton, matchWrap().apply { topMargin = dp(8) })

        content.addView(makeFieldLabel("Как показывать выбранное фото"), matchWrap())
        backgroundFitSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                listOf("Заполнить экран (края могут обрезаться)", "Вписать целиком (могут быть поля)")
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            val savedFit = preferences.getString(
                WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FIT_MODE,
                WallpaperPrefs.DEFAULT_CUSTOM_BACKGROUND_FIT_MODE
            ) ?: WallpaperPrefs.DEFAULT_CUSTOM_BACKGROUND_FIT_MODE
            setSelection(if (savedFit == WallpaperPrefs.CUSTOM_BACKGROUND_FIT_CONTAIN) 1 else 0)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (::backgroundPreview.isInitialized &&
                        !preferences.getString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE, null).isNullOrBlank()
                    ) {
                        backgroundPreview.scaleType = if (position == 1) {
                            ImageView.ScaleType.FIT_CENTER
                        } else {
                            ImageView.ScaleType.CENTER_CROP
                        }
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        content.addView(backgroundFitSpinner, matchWrap())
        content.addView(makeText(
            "Режим применяется к личному фото. Размер ниже приближает или отдаляет его. Фото плавно перемещается в доступных границах; в режиме «Вписать целиком» оно может оставаться на месте, если изображение точно совпадает с пропорциями экрана. Пони и фейерверки продолжают анимироваться. По умолчанию: заполнить экран.",
            12f
        ), matchWrap())

        updateBackgroundPreview()

        backgroundSizeInput = addNumberField(
            content,
            "Размер заднего фона (%)",
            preferences.getFloat(
                WallpaperPrefs.KEY_BACKGROUND_SIZE_PERCENT,
                WallpaperPrefs.DEFAULT_BACKGROUND_SIZE_PERCENT
            ),
            "Увеличивает или уменьшает масштаб изображения фона. По умолчанию: 100%. Диапазон: 50–200%."
        )

        content.addView(sectionTitle("Фейерверки"), matchWrap())
        fireworksSwitch = Switch(this).apply {
            text = "Фейерверк при касании пустого места"
            textSize = 15f
            setTextColor(Color.rgb(43, 62, 75))
            isChecked = preferences.getBoolean(
                WallpaperPrefs.KEY_FIREWORKS_ENABLED,
                WallpaperPrefs.DEFAULT_FIREWORKS_ENABLED
            )
            setOnCheckedChangeListener { _, checked ->
                preferences.edit().putBoolean(WallpaperPrefs.KEY_FIREWORKS_ENABLED, checked).commit()
                notifyWallpaperServiceSettingsChanged()
            }
        }
        content.addView(fireworksSwitch, matchWrap())
        content.addView(makeText(
            "Коснись свободного места на обоях. По касанию самой пони эффект не запускается. По умолчанию: включено.",
            12f
        ), matchWrap())

        content.addView(makeFieldLabel("Вид фейерверка"), matchWrap())
        val fireworkStyleLabels = listOf("Звёздный взрыв", "Искры", "Магическая вспышка")
        fireworkStyleSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                fireworkStyleLabels
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            val savedStyle = preferences.getString(
                WallpaperPrefs.KEY_FIREWORK_STYLE,
                WallpaperPrefs.DEFAULT_FIREWORK_STYLE
            ) ?: WallpaperPrefs.DEFAULT_FIREWORK_STYLE
            setSelection(
                when (savedStyle) {
                    WallpaperPrefs.FIREWORK_STYLE_SPARKS -> 1
                    WallpaperPrefs.FIREWORK_STYLE_MAGIC -> 2
                    else -> 0
                }
            )
        }
        content.addView(fireworkStyleSpinner, matchWrap())
        content.addView(makeText(
            "Звёздный взрыв разлетается во все стороны; искры взлетают дугой; магическая вспышка закручивается спиралью. По умолчанию: звёздный взрыв.",
            12f
        ), matchWrap())

        fireworkSizeInput = addNumberField(
            content,
            "Размер фейерверка (%)",
            preferences.getFloat(
                WallpaperPrefs.KEY_FIREWORK_SIZE_PERCENT,
                WallpaperPrefs.DEFAULT_FIREWORK_SIZE_PERCENT
            ),
            "По умолчанию: 100%. Диапазон: 50–200%. Меняет радиус и разлёт частиц."
        )
        fireworkIntensityInput = addNumberField(
            content,
            "Интенсивность фейерверка (%)",
            preferences.getFloat(
                WallpaperPrefs.KEY_FIREWORK_INTENSITY_PERCENT,
                WallpaperPrefs.DEFAULT_FIREWORK_INTENSITY_PERCENT
            ),
            "По умолчанию: 100%. Диапазон: 25–200%. Меняет количество и яркость частиц."
        )
        content.addView(space(dp(12)))

        val applySettingsButton = makeActionButton("Применить настройки", primary = true).apply {
            setOnClickListener { applySettings() }
        }
        content.addView(applySettingsButton, matchWrap())

        settingsStatus = makeText("", 13f).apply {
            setPadding(0, dp(12), 0, dp(14))
        }
        content.addView(settingsStatus, matchWrap())
        updateSettingsStatus()

        val resetSettingsButton = makeActionButton("Сбросить настройки", primary = false).apply {
            setOnClickListener { confirmResetSettings() }
        }
        content.addView(resetSettingsButton, matchWrap().apply { topMargin = dp(4) })
        content.addView(makeText(
            "Сброс вернёт стандартные значения размера, скорости, фона и эффектов.",
            12f
        ).apply { setPadding(0, dp(5), 0, dp(4)) }, matchWrap())

        content.addView(sectionTitle("Предпросмотр обоев"), matchWrap())
        content.addView(makeText(
            "Сначала сохраняет введённые значения, затем открывает системный предпросмотр Pony Chaos.",
            12f
        ).apply { setPadding(0, 0, 0, dp(8)) }, matchWrap())
        content.addView(makeActionButton("Сохранить настройки и открыть предпросмотр", primary = false).apply {
            setOnClickListener { if (applySettings()) openWallpaperPreview() }
        }, matchWrap())
        content.addView(makeText(
            "На некоторых устройствах Xiaomi/HyperOS прямой запуск предпросмотра может быть ограничен прошивкой. Запасной вариант — открыть системный список и выбрать Pony Chaos вручную.",
            12f
        ).apply { setPadding(0, dp(8), 0, dp(6)) }, matchWrap())
        content.addView(makeActionButton("Открыть системный список живых обоев", primary = false).apply {
            setOnClickListener { openSystemWallpaperChooser() }
        }, matchWrap())
        content.addView(makeActionButton("Почему предпросмотр может не открываться?", primary = false).apply {
            setOnClickListener { showXiaomiPreviewHelp() }
        }, matchWrap().apply { topMargin = dp(6) })
        content.addView(space(dp(12)))

        content.addView(sectionTitle("Диагностика"), matchWrap())
        statsView = makeText("", 12.5f)
        statsView.setPadding(dp(12), dp(12), dp(12), dp(12))
        statsView.background = roundedBackground(Color.rgb(231, 239, 244), dp(12).toFloat())
        content.addView(statsView, matchWrap())

        return ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
    }

    private fun showSettingsPage() {
        homePage.visibility = View.GONE
        settingsPage.visibility = View.VISIBLE
        updateStats()
    }

    private fun showHomePage() {
        settingsPage.visibility = View.GONE
        homePage.visibility = View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        registerPerformanceStatsReceiver()
        uiHandler.removeCallbacks(statsUpdater)
        updateStats()
        uiHandler.postDelayed(statsUpdater, 1000L)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(statsUpdater)
        unregisterPerformanceStatsReceiver()
        latestPerformanceStats = null
        super.onPause()
    }

    private fun registerPerformanceStatsReceiver() {
        if (performanceStatsReceiverRegistered) return
        val filter = IntentFilter(WallpaperPrefs.ACTION_PERFORMANCE_STATS_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(performanceStatsReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(performanceStatsReceiver, filter)
        }
        performanceStatsReceiverRegistered = true
    }

    private fun unregisterPerformanceStatsReceiver() {
        if (!performanceStatsReceiverRegistered) return
        try {
            unregisterReceiver(performanceStatsReceiver)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not unregister performance stats receiver", error)
        }
        performanceStatsReceiverRegistered = false
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::settingsPage.isInitialized && settingsPage.visibility == View.VISIBLE) {
            showHomePage()
        } else {
            super.onBackPressed()
        }
    }

    private fun addNumberField(
        parent: LinearLayout,
        label: String,
        value: Float,
        helper: String
    ): EditText {
        parent.addView(makeFieldLabel(label), matchWrap())
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            setSelectAllOnFocus(true)
            hint = "Введите значение"
            setText(formatNumber(value))
            textSize = 16f
            setTextColor(Color.rgb(36, 56, 70))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBackground(Color.WHITE, dp(10).toFloat())
        }
        parent.addView(input, matchWrap())
        parent.addView(makeText(helper, 12f), matchWrap())
        parent.addView(space(dp(8)))
        return input
    }

    private fun showBackgroundPicker() {
        if (backgroundAssets.size <= 1) {
            Toast.makeText(this, "Других встроенных фонов пока нет", Toast.LENGTH_SHORT).show()
            return
        }

        val currentlySelected = if (
            preferences.getString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE, null).isNullOrBlank()
        ) {
            preferences.getString(
                WallpaperPrefs.KEY_BACKGROUND_ASSET,
                WallpaperPrefs.DEFAULT_BACKGROUND_ASSET
            ) ?: WallpaperPrefs.DEFAULT_BACKGROUND_ASSET
        } else ""

        val listContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Выберите фон")
            .setView(ScrollView(this).apply {
                isFillViewport = true
                addView(listContent)
            })
            .setNegativeButton("Закрыть", null)
            .create()

        backgroundAssets.forEach { assetName ->
            val isSelected = assetName == currentlySelected
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = roundedBackground(
                    if (isSelected) Color.rgb(224, 243, 244) else Color.WHITE,
                    dp(10).toFloat()
                )
                isClickable = true
                isFocusable = true
            }

            val thumbnail = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = "Миниатюра фона ${displayBackgroundName(assetName)}"
                setImageBitmap(decodeBackgroundBitmap(assetName, dp(112), dp(72)))
                background = roundedBackground(Color.rgb(225, 235, 241), dp(7).toFloat())
                clipToOutline = true
            }
            row.addView(thumbnail, LinearLayout.LayoutParams(dp(112), dp(72)))

            val textColumn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
            }
            textColumn.addView(makeText(displayBackgroundName(assetName), 14.5f))
            textColumn.addView(makeText(if (isSelected) "Выбран" else "Нажмите, чтобы выбрать", 12f))
            row.addView(textColumn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val radio = RadioButton(this).apply {
                isClickable = false
                isFocusable = false
                isChecked = isSelected
                contentDescription = if (isSelected) "Выбранный фон" else "Не выбран"
            }
            row.addView(radio, LinearLayout.LayoutParams(dp(42), dp(48)))
            row.setOnClickListener {
                val previousCustom = preferences.getString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE, null)
                preferences.edit()
                    .remove(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE)
                    .putString(WallpaperPrefs.KEY_BACKGROUND_ASSET, assetName)
                    .commit()
                notifyWallpaperServiceSettingsChanged()
                if (!previousCustom.isNullOrBlank()) {
                    File(File(filesDir, "backgrounds"), previousCustom).delete()
                }
                updateBackgroundPreview(assetName)
                dialog.dismiss()
                Toast.makeText(this, "Фон изменён", Toast.LENGTH_SHORT).show()
            }

            listContent.addView(row, matchWrap())
            listContent.addView(space(dp(8)))
        }

        dialog.show()
    }

    private fun updateBackgroundPreview(assetName: String? = null) {
        if (!::backgroundPreview.isInitialized || !::backgroundNameView.isInitialized) return

        val customFileName = preferences.getString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE, null)
        if (!customFileName.isNullOrBlank()) {
            val customFile = File(File(filesDir, "backgrounds"), customFileName)
            if (customFile.isFile) {
                val bitmap = decodeCustomBackgroundPreview(customFile, dp(520), dp(190))
                if (bitmap != null) {
                    backgroundPreview.scaleType = if (backgroundFitSpinner.selectedItemPosition == 1) {
                        ImageView.ScaleType.FIT_CENTER
                    } else {
                        ImageView.ScaleType.CENTER_CROP
                    }
                    backgroundPreview.setImageBitmap(bitmap)
                    backgroundNameView.text = "Моё фото с устройства"
                    return
                }
            }
        }

        val selectedAsset = assetName ?: preferences.getString(
            WallpaperPrefs.KEY_BACKGROUND_ASSET,
            WallpaperPrefs.DEFAULT_BACKGROUND_ASSET
        ) ?: WallpaperPrefs.DEFAULT_BACKGROUND_ASSET
        backgroundPreview.scaleType = ImageView.ScaleType.CENTER_CROP
        backgroundPreview.setImageBitmap(decodeBackgroundBitmap(selectedAsset, dp(520), dp(190)))
        backgroundNameView.text = displayBackgroundName(selectedAsset)
    }

    private fun decodeCustomBackgroundPreview(file: File, targetWidthPx: Int, targetHeightPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while (bounds.outWidth / sampleSize > targetWidthPx * 2 ||
                bounds.outHeight / sampleSize > targetHeightPx * 2
            ) sampleSize *= 2

            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            )
        } catch (error: Exception) {
            Log.w(TAG, "Could not decode custom background preview", error)
            null
        }
    }

    private fun openBackgroundImagePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, PICK_BACKGROUND_IMAGE_REQUEST)
        } catch (error: Exception) {
            Log.e(TAG, "Could not open image picker", error)
            Toast.makeText(this, "Не удалось открыть выбор изображений", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated by Android, retained for compatibility with the Activity base class")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_BACKGROUND_IMAGE_REQUEST || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        importCustomBackground(uri)
    }

    private fun importCustomBackground(uri: Uri) {
        Toast.makeText(this, "Загружаем изображение…", Toast.LENGTH_SHORT).show()
        Thread {
            val result = try {
                decodeAndSaveCustomBackground(uri)
            } catch (error: Exception) {
                Log.e(TAG, "Could not import selected background image", error)
                null
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result == null) {
                    Toast.makeText(
                        this,
                        "Не удалось открыть или сохранить изображение. Попробуй другое фото.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }

                val folder = File(filesDir, "backgrounds")
                val previousFileName = preferences.getString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE, null)
                preferences.edit()
                    .putString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE, result)
                    .commit()
                notifyWallpaperServiceSettingsChanged()
                if (!previousFileName.isNullOrBlank() && previousFileName != result) {
                    File(folder, previousFileName).delete()
                }
                updateBackgroundPreview()
                updateSettingsStatus()
                Toast.makeText(this, "Фото установлено как фон", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun decodeAndSaveCustomBackground(uri: Uri): String? {
        val importedBitmap = try {
            val source = ImageDecoder.createSource(contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val originalWidth = info.size.width.coerceAtLeast(1)
                val originalHeight = info.size.height.coerceAtLeast(1)
                val maxEdge = max(originalWidth, originalHeight)
                if (maxEdge > MAX_IMPORTED_IMAGE_EDGE) {
                    val scale = MAX_IMPORTED_IMAGE_EDGE.toFloat() / maxEdge.toFloat()
                    decoder.setTargetSize(
                        (originalWidth * scale).toInt().coerceAtLeast(1),
                        (originalHeight * scale).toInt().coerceAtLeast(1)
                    )
                }
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
                decoder.setMutableRequired(false)
            }
        } catch (error: Exception) {
            Log.e(TAG, "Could not decode selected background image", error)
            return null
        }

        try {
            val folder = File(filesDir, "backgrounds")
            if (!folder.exists() && !folder.mkdirs()) {
                throw IllegalStateException("Could not create private background directory")
            }

            val extension = if (importedBitmap.hasAlpha()) "png" else "jpg"
            val fileName = "user_background_${System.currentTimeMillis()}.$extension"
            val targetFile = File(folder, fileName)
            val tempFile = File(folder, "$fileName.tmp")
            val format = if (extension == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG

            FileOutputStream(tempFile).use { output ->
                val quality = if (format == Bitmap.CompressFormat.JPEG) 92 else 100
                if (!importedBitmap.compress(format, quality, output)) {
                    throw IllegalStateException("Could not encode selected background image")
                }
                output.flush()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.delete()
                throw IllegalStateException("Could not save selected background image")
            }
            return fileName
        } catch (error: Exception) {
            Log.e(TAG, "Could not save selected background image", error)
            return null
        } finally {
            if (!importedBitmap.isRecycled) importedBitmap.recycle()
        }
    }

    private fun useDefaultBackground() {
        val folder = File(filesDir, "backgrounds")
        val customFileName = preferences.getString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE, null)
        preferences.edit()
            .remove(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE)
            .putString(WallpaperPrefs.KEY_BACKGROUND_ASSET, WallpaperPrefs.DEFAULT_BACKGROUND_ASSET)
            .commit()
        notifyWallpaperServiceSettingsChanged()
        if (!customFileName.isNullOrBlank()) File(folder, customFileName).delete()
        updateBackgroundPreview(WallpaperPrefs.DEFAULT_BACKGROUND_ASSET)
        updateSettingsStatus()
        Toast.makeText(this, "Возвращён стандартный фон", Toast.LENGTH_SHORT).show()
    }

    private fun decodeBackgroundBitmap(fileName: String, targetWidthPx: Int, targetHeightPx: Int): Bitmap? {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\')) return null
        val assetPath = "backgrounds/$fileName"
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while (bounds.outWidth / sampleSize > targetWidthPx * 2 ||
                bounds.outHeight / sampleSize > targetHeightPx * 2
            ) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, options) }
        } catch (error: Exception) {
            Log.w(TAG, "Could not decode background preview: $fileName", error)
            null
        }
    }

    private fun displayBackgroundName(fileName: String): String =
        fileName.substringBeforeLast('.').replace('_', ' ')

    private fun confirmResetSettings() {
        AlertDialog.Builder(this)
            .setTitle("Сбросить настройки?")
            .setMessage("Размеры и скорости вернутся к стандартным значениям, будет выбран основной фон, фейерверк включится и вернётся к стандартному виду, размеру и интенсивности.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сбросить") { _, _ -> resetSettingsToDefaults() }
            .show()
    }

    private fun resetSettingsToDefaults() {
        val oldCustomBackground = preferences.getString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE, null)
        preferences.edit()
            .putFloat(
                WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND,
                WallpaperPrefs.DEFAULT_SCROLL_SPEED_DP_PER_SECOND
            )
            .putFloat(
                WallpaperPrefs.KEY_PONY_SIZE_PERCENT,
                WallpaperPrefs.DEFAULT_PONY_SIZE_PERCENT
            )
            .putFloat(
                WallpaperPrefs.KEY_PONY_ANIMATION_SPEED_PERCENT,
                WallpaperPrefs.DEFAULT_PONY_ANIMATION_SPEED_PERCENT
            )
            .putString(WallpaperPrefs.KEY_BACKGROUND_ASSET, WallpaperPrefs.DEFAULT_BACKGROUND_ASSET)
            .remove(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE)
            .putString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FIT_MODE, WallpaperPrefs.DEFAULT_CUSTOM_BACKGROUND_FIT_MODE)
            .putFloat(
                WallpaperPrefs.KEY_BACKGROUND_SIZE_PERCENT,
                WallpaperPrefs.DEFAULT_BACKGROUND_SIZE_PERCENT
            )
            .putBoolean(WallpaperPrefs.KEY_FIREWORKS_ENABLED, WallpaperPrefs.DEFAULT_FIREWORKS_ENABLED)
            .putString(WallpaperPrefs.KEY_FIREWORK_STYLE, WallpaperPrefs.DEFAULT_FIREWORK_STYLE)
            .putFloat(WallpaperPrefs.KEY_FIREWORK_SIZE_PERCENT, WallpaperPrefs.DEFAULT_FIREWORK_SIZE_PERCENT)
            .putFloat(WallpaperPrefs.KEY_FIREWORK_INTENSITY_PERCENT, WallpaperPrefs.DEFAULT_FIREWORK_INTENSITY_PERCENT)
            .commit()
        notifyWallpaperServiceSettingsChanged()
        if (!oldCustomBackground.isNullOrBlank()) {
            File(File(filesDir, "backgrounds"), oldCustomBackground).delete()
        }

        scrollSpeedInput.setText(formatNumber(WallpaperPrefs.DEFAULT_SCROLL_SPEED_DP_PER_SECOND))
        ponySizeInput.setText(formatNumber(WallpaperPrefs.DEFAULT_PONY_SIZE_PERCENT))
        ponyAnimationSpeedInput.setText(formatNumber(WallpaperPrefs.DEFAULT_PONY_ANIMATION_SPEED_PERCENT))
        backgroundSizeInput.setText(formatNumber(WallpaperPrefs.DEFAULT_BACKGROUND_SIZE_PERCENT))
        fireworksSwitch.isChecked = WallpaperPrefs.DEFAULT_FIREWORKS_ENABLED
        fireworkStyleSpinner.setSelection(0)
        fireworkSizeInput.setText(formatNumber(WallpaperPrefs.DEFAULT_FIREWORK_SIZE_PERCENT))
        fireworkIntensityInput.setText(formatNumber(WallpaperPrefs.DEFAULT_FIREWORK_INTENSITY_PERCENT))
        backgroundFitSpinner.setSelection(0)
        updateBackgroundPreview(WallpaperPrefs.DEFAULT_BACKGROUND_ASSET)
        updateSettingsStatus()
        Toast.makeText(this, "Стандартные настройки восстановлены", Toast.LENGTH_SHORT).show()
    }

    private fun applySettings(): Boolean {
        val scrollSpeed = parseInput(scrollSpeedInput)
        val ponySize = parseInput(ponySizeInput)
        val ponyAnimationSpeed = parseInput(ponyAnimationSpeedInput)
        val backgroundSize = parseInput(backgroundSizeInput)
        val fireworkSize = parseInput(fireworkSizeInput)
        val fireworkIntensity = parseInput(fireworkIntensityInput)
        val fireworkStyle = when (fireworkStyleSpinner.selectedItemPosition) {
            1 -> WallpaperPrefs.FIREWORK_STYLE_SPARKS
            2 -> WallpaperPrefs.FIREWORK_STYLE_MAGIC
            else -> WallpaperPrefs.FIREWORK_STYLE_STARBURST
        }

        if (scrollSpeed == null ||
            scrollSpeed !in WallpaperPrefs.MIN_SCROLL_SPEED_DP_PER_SECOND..WallpaperPrefs.MAX_SCROLL_SPEED_DP_PER_SECOND
        ) {
            showInvalid("Скорость фона должна быть от 5 до 200 dp/с.")
            return false
        }
        if (ponySize == null ||
            ponySize !in WallpaperPrefs.MIN_PONY_SIZE_PERCENT..WallpaperPrefs.MAX_PONY_SIZE_PERCENT
        ) {
            showInvalid("Размер пони должен быть от 50 до 150%.")
            return false
        }
        if (ponyAnimationSpeed == null ||
            ponyAnimationSpeed !in WallpaperPrefs.MIN_PONY_ANIMATION_SPEED_PERCENT..WallpaperPrefs.MAX_PONY_ANIMATION_SPEED_PERCENT
        ) {
            showInvalid("Скорость анимации должна быть от 25 до 200%.")
            return false
        }
        if (backgroundSize == null ||
            backgroundSize !in WallpaperPrefs.MIN_BACKGROUND_SIZE_PERCENT..WallpaperPrefs.MAX_BACKGROUND_SIZE_PERCENT
        ) {
            showInvalid("Размер фона должен быть от 50 до 200%.")
            return false
        }
        if (fireworkSize == null ||
            fireworkSize !in WallpaperPrefs.MIN_FIREWORK_SIZE_PERCENT..WallpaperPrefs.MAX_FIREWORK_SIZE_PERCENT
        ) {
            showInvalid("Размер фейерверка должен быть от 50 до 200%.")
            return false
        }
        if (fireworkIntensity == null ||
            fireworkIntensity !in WallpaperPrefs.MIN_FIREWORK_INTENSITY_PERCENT..WallpaperPrefs.MAX_FIREWORK_INTENSITY_PERCENT
        ) {
            showInvalid("Интенсивность фейерверка должна быть от 25 до 200%.")
            return false
        }

        preferences.edit()
            .putFloat(WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND, scrollSpeed)
            .putFloat(WallpaperPrefs.KEY_PONY_SIZE_PERCENT, ponySize)
            .putFloat(WallpaperPrefs.KEY_PONY_ANIMATION_SPEED_PERCENT, ponyAnimationSpeed)
            .putFloat(WallpaperPrefs.KEY_BACKGROUND_SIZE_PERCENT, backgroundSize)
            .putString(
                WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FIT_MODE,
                if (backgroundFitSpinner.selectedItemPosition == 1) WallpaperPrefs.CUSTOM_BACKGROUND_FIT_CONTAIN
                else WallpaperPrefs.CUSTOM_BACKGROUND_FIT_COVER
            )
            .putString(WallpaperPrefs.KEY_FIREWORK_STYLE, fireworkStyle)
            .putFloat(WallpaperPrefs.KEY_FIREWORK_SIZE_PERCENT, fireworkSize)
            .putFloat(WallpaperPrefs.KEY_FIREWORK_INTENSITY_PERCENT, fireworkIntensity)
            .commit()
        notifyWallpaperServiceSettingsChanged()

        updateSettingsStatus()
        Toast.makeText(this, "Настройки Pony Chaos применены", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun parseInput(input: EditText): Float? =
        input.text.toString().trim().replace(',', '.').toFloatOrNull()

    private fun showInvalid(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun notifyWallpaperServiceSettingsChanged() {
        val intent = Intent(WallpaperPrefs.ACTION_SETTINGS_CHANGED).setPackage(packageName).apply {
            putExtra(
                WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND,
                preferences.getFloat(
                    WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND,
                    WallpaperPrefs.DEFAULT_SCROLL_SPEED_DP_PER_SECOND
                )
            )
            putExtra(
                WallpaperPrefs.KEY_PONY_SIZE_PERCENT,
                preferences.getFloat(WallpaperPrefs.KEY_PONY_SIZE_PERCENT, WallpaperPrefs.DEFAULT_PONY_SIZE_PERCENT)
            )
            putExtra(
                WallpaperPrefs.KEY_PONY_ANIMATION_SPEED_PERCENT,
                preferences.getFloat(
                    WallpaperPrefs.KEY_PONY_ANIMATION_SPEED_PERCENT,
                    WallpaperPrefs.DEFAULT_PONY_ANIMATION_SPEED_PERCENT
                )
            )
            putExtra(
                WallpaperPrefs.KEY_BACKGROUND_ASSET,
                preferences.getString(
                    WallpaperPrefs.KEY_BACKGROUND_ASSET,
                    WallpaperPrefs.DEFAULT_BACKGROUND_ASSET
                ) ?: WallpaperPrefs.DEFAULT_BACKGROUND_ASSET
            )
            putExtra(
                WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE,
                preferences.getString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE, null) ?: ""
            )
            putExtra(
                WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FIT_MODE,
                preferences.getString(
                    WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FIT_MODE,
                    WallpaperPrefs.DEFAULT_CUSTOM_BACKGROUND_FIT_MODE
                ) ?: WallpaperPrefs.DEFAULT_CUSTOM_BACKGROUND_FIT_MODE
            )
            putExtra(
                WallpaperPrefs.KEY_BACKGROUND_SIZE_PERCENT,
                preferences.getFloat(
                    WallpaperPrefs.KEY_BACKGROUND_SIZE_PERCENT,
                    WallpaperPrefs.DEFAULT_BACKGROUND_SIZE_PERCENT
                )
            )
            putExtra(
                WallpaperPrefs.KEY_FIREWORKS_ENABLED,
                preferences.getBoolean(
                    WallpaperPrefs.KEY_FIREWORKS_ENABLED,
                    WallpaperPrefs.DEFAULT_FIREWORKS_ENABLED
                )
            )
            putExtra(
                WallpaperPrefs.KEY_FIREWORK_STYLE,
                preferences.getString(
                    WallpaperPrefs.KEY_FIREWORK_STYLE,
                    WallpaperPrefs.DEFAULT_FIREWORK_STYLE
                ) ?: WallpaperPrefs.DEFAULT_FIREWORK_STYLE
            )
            putExtra(
                WallpaperPrefs.KEY_FIREWORK_SIZE_PERCENT,
                preferences.getFloat(
                    WallpaperPrefs.KEY_FIREWORK_SIZE_PERCENT,
                    WallpaperPrefs.DEFAULT_FIREWORK_SIZE_PERCENT
                )
            )
            putExtra(
                WallpaperPrefs.KEY_FIREWORK_INTENSITY_PERCENT,
                preferences.getFloat(
                    WallpaperPrefs.KEY_FIREWORK_INTENSITY_PERCENT,
                    WallpaperPrefs.DEFAULT_FIREWORK_INTENSITY_PERCENT
                )
            )
        }
        sendBroadcast(intent)
    }

    private fun updateSettingsStatus() {
        if (!::settingsStatus.isInitialized) return
        val speed = preferences.getFloat(
            WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND,
            WallpaperPrefs.DEFAULT_SCROLL_SPEED_DP_PER_SECOND
        )
        val ponySize = preferences.getFloat(
            WallpaperPrefs.KEY_PONY_SIZE_PERCENT,
            WallpaperPrefs.DEFAULT_PONY_SIZE_PERCENT
        )
        val animationSpeed = preferences.getFloat(
            WallpaperPrefs.KEY_PONY_ANIMATION_SPEED_PERCENT,
            WallpaperPrefs.DEFAULT_PONY_ANIMATION_SPEED_PERCENT
        )
        val backgroundSize = preferences.getFloat(
            WallpaperPrefs.KEY_BACKGROUND_SIZE_PERCENT,
            WallpaperPrefs.DEFAULT_BACKGROUND_SIZE_PERCENT
        )
        val fireworkStyle = preferences.getString(
            WallpaperPrefs.KEY_FIREWORK_STYLE,
            WallpaperPrefs.DEFAULT_FIREWORK_STYLE
        ) ?: WallpaperPrefs.DEFAULT_FIREWORK_STYLE
        val fireworkStyleLabel = when (fireworkStyle) {
            WallpaperPrefs.FIREWORK_STYLE_SPARKS -> "искры"
            WallpaperPrefs.FIREWORK_STYLE_MAGIC -> "магическая вспышка"
            else -> "звёздный взрыв"
        }
        val fireworkSize = preferences.getFloat(
            WallpaperPrefs.KEY_FIREWORK_SIZE_PERCENT,
            WallpaperPrefs.DEFAULT_FIREWORK_SIZE_PERCENT
        )
        val fireworkIntensity = preferences.getFloat(
            WallpaperPrefs.KEY_FIREWORK_INTENSITY_PERCENT,
            WallpaperPrefs.DEFAULT_FIREWORK_INTENSITY_PERCENT
        )
        val backgroundMode = if (
            preferences.getString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE, null).isNullOrBlank()
        ) "встроенный фон" else "личное фото"
        val fitMode = if (preferences.getString(
                WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FIT_MODE,
                WallpaperPrefs.DEFAULT_CUSTOM_BACKGROUND_FIT_MODE
            ) == WallpaperPrefs.CUSTOM_BACKGROUND_FIT_CONTAIN
        ) "вписать целиком" else "заполнить экран"
        settingsStatus.text =
            "Применено: фон ${formatNumber(speed)} dp/с · пони ${formatNumber(ponySize)}% · " +
                "анимация ${formatNumber(animationSpeed)}% · размер фона ${formatNumber(backgroundSize)}%\n" +
                "Фон: $backgroundMode · отображение: $fitMode\n" +
                "Фейерверк: $fireworkStyleLabel · размер ${formatNumber(fireworkSize)}% · " +
                "интенсивность ${formatNumber(fireworkIntensity)}%"
    }

    private fun listBackgroundAssets(): List<String> =
        assets.list("backgrounds")
            .orEmpty()
            .filter { name ->
                val lower = name.lowercase(Locale.ROOT)
                lower.endsWith(".png") || lower.endsWith(".jpg") ||
                    lower.endsWith(".jpeg") || lower.endsWith(".webp")
            }
            .sorted()

    private fun updateStats() {
        if (!::statsView.isInitialized) return

        val liveStats = latestPerformanceStats
        val updatedAt = liveStats?.getLong(WallpaperPrefs.KEY_DEBUG_STATS_UPDATED_AT)
            ?: runtimeStatsPreferences.getLong(WallpaperPrefs.KEY_DEBUG_STATS_UPDATED_AT, 0L)
        if (updatedAt == 0L) {
            statsView.text = "Открой предпросмотр или установи обои на рабочий стол. " +
                "Статистика появится после нескольких секунд работы."
            return
        }

        val now = SystemClock.uptimeMillis()
        val ageSeconds = ((now - updatedAt).coerceAtLeast(0L)) / 1000L
        val mode = liveStats?.getString(WallpaperPrefs.KEY_DEBUG_MODE)
            ?: runtimeStatsPreferences.getString(WallpaperPrefs.KEY_DEBUG_MODE, "—") ?: "—"
        val fps = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_FPS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_FPS, -1f)
        val renderMs = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_RENDER_MS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_RENDER_MS, -1f)
        val lockMs = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_LOCK_MS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_LOCK_MS, -1f)
        val sceneMs = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_SCENE_MS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_SCENE_MS, -1f)
        val postMs = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_POST_MS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_POST_MS, -1f)
        val backgroundMs = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_BACKGROUND_MS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_BACKGROUND_MS, -1f)
        val skyMs = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_SKY_MS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_SKY_MS, -1f)
        val panoramaMs = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_PANORAMA_MS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_PANORAMA_MS, -1f)
        val backgroundSetupMs = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_BACKGROUND_SETUP_MS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_BACKGROUND_SETUP_MS, -1f)
        val snowMs = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_SNOW_MS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_SNOW_MS, -1f)
        val poniesMs = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_PONIES_MS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_PONIES_MS, -1f)
        val fireworksMs = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_FIREWORKS_MS)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_FIREWORKS_MS, -1f)
        val canvasMode = liveStats?.getString(WallpaperPrefs.KEY_DEBUG_CANVAS_MODE)
            ?: runtimeStatsPreferences.getString(WallpaperPrefs.KEY_DEBUG_CANVAS_MODE, "—") ?: "—"
        val refreshRate = liveStats?.getFloat(WallpaperPrefs.KEY_DEBUG_REFRESH_RATE_HZ)
            ?: runtimeStatsPreferences.getFloat(WallpaperPrefs.KEY_DEBUG_REFRESH_RATE_HZ, -1f)
        val activePonies = liveStats?.getInt(WallpaperPrefs.KEY_DEBUG_ACTIVE_PONIES)
            ?: runtimeStatsPreferences.getInt(WallpaperPrefs.KEY_DEBUG_ACTIVE_PONIES, 0)
        val dropped = liveStats?.getLong(WallpaperPrefs.KEY_DEBUG_DROPPED_FRAMES)
            ?: runtimeStatsPreferences.getLong(WallpaperPrefs.KEY_DEBUG_DROPPED_FRAMES, 0L)

        statsView.text = "Режим: $mode\n" +
            "Частота экрана: ${if (refreshRate > 0f) formatNumber(refreshRate) + " Гц" else "—"}\n" +
            "FPS цикла: ${if (fps >= 0f) formatNumber(fps) else "—"}\n" +
            "Рендерер: $canvasMode · активных пони: $activePonies\n" +
            "Среднее время кадра: ${if (renderMs >= 0f) formatNumber(renderMs) + " мс" else "—"}\n" +
            "Ожидание / отрисовка / передача кадра: " +
            "${formatOptionalMs(lockMs)} / ${formatOptionalMs(sceneMs)} / ${formatOptionalMs(postMs)}\n" +
            "Состав сцены — фон / снег / пони / эффекты: " +
            "${formatOptionalMs(backgroundMs)} / ${formatOptionalMs(snowMs)} / " +
            "${formatOptionalMs(poniesMs)} / ${formatOptionalMs(fireworksMs)}\n" +
            "Фон — небо / панорама / расчёты: " +
            "${formatOptionalMs(skyMs)} / ${formatOptionalMs(panoramaMs)} / " +
            "${formatOptionalMs(backgroundSetupMs)}\n" +
            "Пропущенные интервалы: $dropped\n" +
            "Обновлено $ageSeconds с назад"
    }

    private fun formatOptionalMs(value: Float): String =
        if (value >= 0f) "${formatNumber(value)} мс" else "—"

    private fun openWallpaperPreview() {
        val serviceComponent = ComponentName(this, PonyWallpaperService::class.java)
        val previewIntent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
            putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, serviceComponent)
        }

        try {
            startActivity(previewIntent)
        } catch (error: Exception) {
            Log.w(TAG, "Direct live-wallpaper preview could not be opened", error)
            Toast.makeText(
                this,
                "Прямой предпросмотр недоступен. Открываю системный список обоев.",
                Toast.LENGTH_LONG
            ).show()
            openSystemWallpaperChooser()
        }
    }

    /** Xiaomi/HyperOS may block the direct preview action without giving the app a useful fallback. */
    private fun isXiaomiFamilyDevice(): Boolean {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase(Locale.ROOT)
        val brand = Build.BRAND.orEmpty().lowercase(Locale.ROOT)
        val display = Build.DISPLAY.orEmpty().lowercase(Locale.ROOT)
        return manufacturer.contains("xiaomi") || manufacturer.contains("redmi") ||
            manufacturer.contains("poco") || brand.contains("xiaomi") ||
            brand.contains("redmi") || brand.contains("poco") || display.contains("hyperos")
    }

    private fun showXiaomiPreviewHelp() {
        AlertDialog.Builder(this)
            .setTitle("Предпросмотр на Xiaomi / HyperOS")
            .setMessage(
                "На некоторых версиях HyperOS система ограничивает прямой запуск предпросмотра живых обоев (Dynamic Wallpaper Service). Это ограничение прошивки: приложение не может самостоятельно выдать себе такое разрешение.\n\n" +
                    "Попробуйте открыть системный список живых обоев и выбрать Pony Chaos вручную. Если и список не откроется, проверьте доступность системного приложения «Обои» на устройстве."
            )
            .setPositiveButton("Открыть системный список") { _, _ -> openSystemWallpaperChooser() }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    /** Fallback for devices that block or do not implement direct live-wallpaper preview. */
    private fun openSystemWallpaperChooser() {
        try {
            startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
        } catch (error: Exception) {
            Log.e(TAG, "System live-wallpaper chooser could not be opened", error)
            Toast.makeText(
                this,
                "Системный список живых обоев недоступен на этой прошивке.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun makeActionButton(value: String, primary: Boolean): Button = Button(this).apply {
        text = value
        isAllCaps = false
        textSize = 16f
        setTextColor(if (primary) Color.WHITE else Color.rgb(35, 75, 92))
        backgroundTintList = ColorStateList.valueOf(
            if (primary) Color.rgb(24, 132, 145) else Color.rgb(220, 235, 239)
        )
        minHeight = dp(52)
    }

    private fun sectionTitle(value: String): TextView = makeTitle(value, 18f, bold = true).apply {
        gravity = Gravity.START
        setPadding(0, dp(16), 0, dp(8))
    }

    private fun makeTitle(value: String, size: Float, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(Color.rgb(35, 54, 68))
            gravity = Gravity.CENTER
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun makeFieldLabel(value: String): TextView =
        TextView(this).apply {
            text = value
            textSize = 14.5f
            setTextColor(Color.rgb(35, 54, 68))
            setPadding(0, dp(7), 0, dp(3))
        }

    private fun makeText(value: String, size: Float, centered: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(Color.rgb(75, 91, 103))
            if (centered) gravity = Gravity.CENTER
        }

    private fun roundedBackground(color: Int, radiusPx: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx
        }

    private fun matchWrap(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun space(heightPx: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            heightPx
        )
    }

    private fun formatNumber(value: Float): String =
        String.format(Locale.US, "%.1f", value).trimEnd('0').trimEnd('.')

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        private const val TAG = "PonyChaos"
        const val PICK_BACKGROUND_IMAGE_REQUEST = 4107
        const val MAX_IMPORTED_IMAGE_EDGE = 3072
    }
}
