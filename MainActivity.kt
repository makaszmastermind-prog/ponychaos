package org.example.ponywallpaper

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.text.InputType
import java.util.Locale

/** Shared preference names used by MainActivity and PonyWallpaperService. */
internal object WallpaperPrefs {
    const val PREFS_NAME = "pony_wallpaper_settings"
    const val KEY_SCROLL_SPEED_DP_PER_SECOND = "scroll_speed_dp_s"
    const val KEY_DEBUG_FPS = "debug_fps"
    const val KEY_DEBUG_AVG_RENDER_MS = "debug_avg_render_ms"
    const val KEY_DEBUG_DROPPED_FRAMES = "debug_dropped_frames"
    const val KEY_DEBUG_STATS_UPDATED_AT = "debug_stats_updated_at"

    const val DEFAULT_SCROLL_SPEED_DP_PER_SECOND = 64f
    const val MIN_SCROLL_SPEED_DP_PER_SECOND = 5f
    const val MAX_SCROLL_SPEED_DP_PER_SECOND = 200f
}

/** Entry point for the live-wallpaper preview and the small diagnostics panel. */
class MainActivity : Activity() {

    private val uiHandler = Handler(Looper.getMainLooper())
    private val preferences by lazy {
        getSharedPreferences(WallpaperPrefs.PREFS_NAME, MODE_PRIVATE)
    }

    private lateinit var speedInput: EditText
    private lateinit var speedStatus: TextView
    private lateinit var statsView: TextView

    private val statsUpdater = object : Runnable {
        override fun run() {
            updateStats()
            uiHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(28))
            setBackgroundColor(Color.rgb(245, 248, 250))
        }

        val title = TextView(this).apply {
            text = "Pony Wallpaper"
            textSize = 26f
            setTextColor(Color.rgb(35, 54, 68))
            gravity = Gravity.CENTER
        }
        content.addView(title, matchWrap())

        val description = TextView(this).apply {
            text = "Панорама Табуна и GIF-персонажи.\n\nОткрой системный предпросмотр, чтобы установить живые обои."
            textSize = 16f
            setTextColor(Color.rgb(75, 91, 103))
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(20))
        }
        content.addView(description, matchWrap())

        val previewButton = Button(this).apply {
            text = "Открыть предпросмотр обоев"
            setOnClickListener { openWallpaperPreview() }
        }
        content.addView(previewButton, matchWrap())

        val chooserButton = Button(this).apply {
            text = "Открыть системный список живых обоев"
            setOnClickListener { openSystemWallpaperChooser() }
        }
        content.addView(chooserButton, matchWrap())

        content.addView(space(dp(18)))

        val debugTitle = TextView(this).apply {
            text = "Отладка движения"
            textSize = 20f
            setTextColor(Color.rgb(35, 54, 68))
            gravity = Gravity.CENTER
        }
        content.addView(debugTitle, matchWrap())

        val debugDescription = TextView(this).apply {
            text = "Укажи скорость панорамы в dp/с. Изменение применяется сразу, без переустановки обоев. Допустимый диапазон: 5–200."
            textSize = 14f
            setTextColor(Color.rgb(75, 91, 103))
            setPadding(0, dp(8), 0, dp(8))
        }
        content.addView(debugDescription, matchWrap())

        val currentSpeed = preferences.getFloat(
            WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND,
            WallpaperPrefs.DEFAULT_SCROLL_SPEED_DP_PER_SECOND
        )
        speedInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            setSelectAllOnFocus(true)
            hint = "Например, 64"
            setText(formatNumber(currentSpeed))
            textSize = 18f
        }
        content.addView(speedInput, matchWrap())

        val applySpeedButton = Button(this).apply {
            text = "Применить скорость"
            setOnClickListener { applyScrollSpeed() }
        }
        content.addView(applySpeedButton, matchWrap())

        speedStatus = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.rgb(75, 91, 103))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(12))
        }
        content.addView(speedStatus, matchWrap())

        val statsTitle = TextView(this).apply {
            text = "Производительность"
            textSize = 18f
            setTextColor(Color.rgb(35, 54, 68))
        }
        content.addView(statsTitle, matchWrap())

        statsView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.rgb(75, 91, 103))
            setPadding(0, dp(8), 0, dp(8))
        }
        content.addView(statsView, matchWrap())

        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        setContentView(scrollView)
        updateSpeedStatus()
        updateStats()
    }

    override fun onResume() {
        super.onResume()
        uiHandler.removeCallbacks(statsUpdater)
        updateStats()
        uiHandler.postDelayed(statsUpdater, 1000L)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(statsUpdater)
        super.onPause()
    }

    private fun applyScrollSpeed() {
        val entered = speedInput.text.toString().trim().replace(',', '.').toFloatOrNull()
        if (entered == null || entered !in WallpaperPrefs.MIN_SCROLL_SPEED_DP_PER_SECOND..WallpaperPrefs.MAX_SCROLL_SPEED_DP_PER_SECOND) {
            Toast.makeText(
                this,
                "Введи число от ${WallpaperPrefs.MIN_SCROLL_SPEED_DP_PER_SECOND.toInt()} до ${WallpaperPrefs.MAX_SCROLL_SPEED_DP_PER_SECOND.toInt()}.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        preferences.edit()
            .putFloat(WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND, entered)
            .apply()
        speedInput.setText(formatNumber(entered))
        updateSpeedStatus()
        Toast.makeText(this, "Скорость установлена: ${formatNumber(entered)} dp/с", Toast.LENGTH_SHORT).show()
    }

    private fun updateSpeedStatus() {
        val speed = preferences.getFloat(
            WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND,
            WallpaperPrefs.DEFAULT_SCROLL_SPEED_DP_PER_SECOND
        )
        speedStatus.text = "Текущая скорость: ${formatNumber(speed)} dp/с"
    }

    private fun updateStats() {
        if (!::statsView.isInitialized) return

        val updatedAt = preferences.getLong(WallpaperPrefs.KEY_DEBUG_STATS_UPDATED_AT, 0L)
        if (updatedAt == 0L) {
            statsView.text = "FPS: —\nСреднее время отрисовки: —\nПропущенные кадры: —\n\nСначала оставь живые обои на домашнем экране на несколько секунд, затем вернись сюда: последние измерения сохраняются."
            updateSpeedStatus()
            return
        }

        val now = SystemClock.uptimeMillis()
        val ageSeconds = ((now - updatedAt).coerceAtLeast(0L)) / 1000L
        val fps = preferences.getFloat(WallpaperPrefs.KEY_DEBUG_FPS, -1f)
        val renderMs = preferences.getFloat(WallpaperPrefs.KEY_DEBUG_AVG_RENDER_MS, -1f)
        val dropped = preferences.getLong(WallpaperPrefs.KEY_DEBUG_DROPPED_FRAMES, 0L)
        statsView.text = "FPS цикла отрисовки: ${if (fps >= 0f) formatNumber(fps) else "—"}\n" +
            "Среднее время отрисовки: ${if (renderMs >= 0f) formatNumber(renderMs) + " мс" else "—"}\n" +
            "Пропущенные кадры за интервал: $dropped\n" +
            "Последнее измерение: $ageSeconds с назад"
        updateSpeedStatus()
    }

    private fun openWallpaperPreview() {
        val serviceComponent = ComponentName(this, PonyWallpaperService::class.java)
        val previewIntent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
            putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, serviceComponent)
        }

        try {
            startActivity(previewIntent)
            return
        } catch (error: Exception) {
            // Some manufacturer builds reject the direct preview intent differently
            // (including SecurityException), so try the general system picker next.
            Log.w(TAG, "Direct live-wallpaper preview could not be opened", error)
        }

        Toast.makeText(
            this,
            "Прямой предпросмотр недоступен. Открываю системный список живых обоев.",
            Toast.LENGTH_LONG
        ).show()
        openSystemWallpaperChooser()
    }

    private fun openSystemWallpaperChooser() {
        try {
            startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
        } catch (error: Exception) {
            Log.e(TAG, "System live-wallpaper chooser could not be opened", error)
            Toast.makeText(
                this,
                "Системный список живых обоев недоступен на этой прошивке. Подробности есть в журнале приложения.",
                Toast.LENGTH_LONG
            ).show()
        }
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
        private const val TAG = "PonyWallpaper"
    }
}
