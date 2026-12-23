package org.example.ponywallpaper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import android.view.SurfaceHolder
import java.io.File
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.random.Random
import org.json.JSONObject

/**
 * Pony Chaos 1.0.3 - user-selected photo backgrounds and configurable touch fireworks and settings polish update based on the 0.3.2.1 stable renderer.
 *
 * Responsive update:
 * - Recalculates the complete scene from the actual wallpaper surface size and density.
 * - Supports portrait, landscape, different aspect ratios and different screen densities.
 * - Preserves the active pony set and GIF time offsets when the surface is resized/rotated.
 * - Adapts the background art height and pony spacing to the available dp dimensions.
 * - Handles launcher page offsets as a subtle parallax input.
 *
 * Inherited rendering features:
 * - Predecoded sprite frames are cropped at their native dimensions, then enlarged
 *   with integer nearest-neighbour scaling to keep the original pixel grid sharp.
 *   GIFs without a cache use a native-size ARGB fallback bitmap.
 * - Frames are scheduled by the Handler-based absolute-deadline loop used in 0.3.1.
 *   This keeps animation callbacks reliable on wallpaper surfaces across launchers.
 * - Bundled GIFs are predecoded into compact horizontal PNG strips, avoiding GIF
 *   compositing on each frame while retaining the original frame durations.
 * - Hardware Canvas is preferred where supported, with a software Canvas fallback.
 * - Diagnostics separate Canvas lock wait, scene drawing and frame posting time.
 * - Ponies are reselected when the wallpaper becomes visible again and on
 *   ACTION_USER_PRESENT (screen unlock), with a short debounce to avoid a
 *   duplicate reroll when both events arrive together.
 * - The selected set is guaranteed to differ by at least one character whenever
 *   the collection contains more characters than currently fit on screen.
 * - Background scrolling, pony size, pony animation speed and background scale are user-adjustable.
 * - Reverses the horizontal direction of the panorama and all snowdrift layers.
 * - Removes the temporary diagnostic overlay from the wallpaper surface.
 */
class PonyWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = PonyEngine()

    /**
     * A sprite normally uses a predecoded horizontal PNG strip. Each strip contains
     * the complete GIF frames side by side, so rendering a frame is a single bitmap
     * blit instead of asking Movie to decode/composite it on every display refresh.
     *
     * The Movie fields remain as a fallback for GIFs added without regenerating the
     * cache. All GIFs bundled with this release have cached strips.
     */
    private data class PonySprite(
        val fileName: String,
        val width: Int,
        val height: Int,
        val durationMs: Int,
        val bottomTransparentPixels: Int,
        val frameSheet: Bitmap?,
        val frameStartTimesMs: IntArray?,
        val movie: Movie?,
        val fallbackFrameBitmap: Bitmap?,
        val fallbackFrameCanvas: Canvas?
    ) {
        fun frameIndexAt(timeMs: Int): Int {
            val starts = frameStartTimesMs ?: return 0
            var low = 0
            var high = starts.lastIndex
            var result = 0
            while (low <= high) {
                val middle = (low + high) ushr 1
                if (starts[middle] <= timeMs) {
                    result = middle
                    low = middle + 1
                } else {
                    high = middle - 1
                }
            }
            return result
        }
    }

    private data class PonySlot(
        val sprite: PonySprite,
        val centerX: Float,
        val integerScale: Int,
        val phaseOffsetMs: Long,
        val sourceRect: Rect,
        val destinationRect: Rect
    )

    private data class FireworkParticle(
        val velocityX: Float,
        val velocityY: Float,
        val radiusPx: Float,
        val color: Int
    )

    private data class FireworkBurst(
        val centerX: Float,
        val centerY: Float,
        val startedAtMs: Long,
        val lifetimeMs: Long,
        val style: String,
        val sizeScale: Float,
        val intensityScale: Float,
        val gravityScale: Float,
        val particles: List<FireworkParticle>
    )

    /** Geometry and sizing derived from the current wallpaper surface, never a device model. */
    private data class ResponsiveSceneLayout(
        val widthPx: Float,
        val heightPx: Float,
        val density: Float,
        val widthDp: Float,
        val heightDp: Float,
        val aspectRatio: Float,
        val isLandscape: Boolean,
        val groundY: Float,
        val backgroundArtHeightPx: Float,
        val ponyHeightPx: Float,
        val ponySlotWidthPx: Float,
        val horizontalMarginPx: Float
    )

    private inner class PonyEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private var openGlFailed = false
        private val openGlRenderer = OpenGlWallpaperRenderer(
            callbackHandler = handler,
            onFrameMetrics = { metrics ->
                if (!openGlFailed) {
                    recordPerformanceSample(0f, metrics.drawMs, metrics.swapMs, "OpenGL ES")
                }
            },
            onFailure = { error ->
                openGlFailed = true
                Log.e(TAG, "OpenGL ES renderer unavailable; switching back to software Canvas", error)
                if (surfaceReady && shouldRender() && !frameLoopRunning) drawFrame()
            }
        )
        private var wallpaperVisible = false
        private var surfaceReady = false
        private var frameLoopRunning = false
        private var nextFrameDeadlineUptimeMs = 0L
        private var diagnosticFrameProbeCount = 0
        private var targetRefreshRateHz = 60f
        // MIUI diagnostic A/B test: bypass HardwareCanvas/GrContext; keep Handler cadence unchanged.
        private var preferHardwareCanvas = false
        private var hardwareCanvasWarningLogged = false
        // This timestamp is deliberately not reset on a size/orientation change.
        private val animationStartTime = SystemClock.elapsedRealtime()
        private var sceneLayout: ResponsiveSceneLayout? = null
        private var launcherOffsetX = 0.5f
        private var launcherOffsetEnabled = false
        private var desiredWallpaperWidth = 0
        private var desiredWallpaperHeight = 0

        private val settingsPreferences = this@PonyWallpaperService.getSharedPreferences(
            WallpaperPrefs.PREFS_NAME,
            Context.MODE_PRIVATE
        )
        private val runtimeStatsPreferences = this@PonyWallpaperService.getSharedPreferences(
            WallpaperPrefs.RUNTIME_STATS_PREFS_NAME,
            Context.MODE_PRIVATE
        )
        private var scrollSpeedDpPerSecond = settingsPreferences.getFloat(
            WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND,
            WallpaperPrefs.DEFAULT_SCROLL_SPEED_DP_PER_SECOND
        ).coerceIn(
            WallpaperPrefs.MIN_SCROLL_SPEED_DP_PER_SECOND,
            WallpaperPrefs.MAX_SCROLL_SPEED_DP_PER_SECOND
        )
        private var ponySizePercent = settingsPreferences.getFloat(
            WallpaperPrefs.KEY_PONY_SIZE_PERCENT,
            WallpaperPrefs.DEFAULT_PONY_SIZE_PERCENT
        ).coerceIn(
            WallpaperPrefs.MIN_PONY_SIZE_PERCENT,
            WallpaperPrefs.MAX_PONY_SIZE_PERCENT
        )
        private var ponyAnimationSpeedPercent = settingsPreferences.getFloat(
            WallpaperPrefs.KEY_PONY_ANIMATION_SPEED_PERCENT,
            WallpaperPrefs.DEFAULT_PONY_ANIMATION_SPEED_PERCENT
        ).coerceIn(
            WallpaperPrefs.MIN_PONY_ANIMATION_SPEED_PERCENT,
            WallpaperPrefs.MAX_PONY_ANIMATION_SPEED_PERCENT
        )
        private var backgroundSizePercent = settingsPreferences.getFloat(
            WallpaperPrefs.KEY_BACKGROUND_SIZE_PERCENT,
            WallpaperPrefs.DEFAULT_BACKGROUND_SIZE_PERCENT
        ).coerceIn(
            WallpaperPrefs.MIN_BACKGROUND_SIZE_PERCENT,
            WallpaperPrefs.MAX_BACKGROUND_SIZE_PERCENT
        )
        private var selectedBackgroundAsset = settingsPreferences.getString(
            WallpaperPrefs.KEY_BACKGROUND_ASSET,
            WallpaperPrefs.DEFAULT_BACKGROUND_ASSET
        ) ?: WallpaperPrefs.DEFAULT_BACKGROUND_ASSET
        private var customBackgroundFileName = settingsPreferences.getString(
            WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE,
            null
        )
        private var customBackgroundFitMode = settingsPreferences.getString(
            WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FIT_MODE,
            WallpaperPrefs.DEFAULT_CUSTOM_BACKGROUND_FIT_MODE
        ) ?: WallpaperPrefs.DEFAULT_CUSTOM_BACKGROUND_FIT_MODE
        private var fireworksEnabled = settingsPreferences.getBoolean(
            WallpaperPrefs.KEY_FIREWORKS_ENABLED,
            WallpaperPrefs.DEFAULT_FIREWORKS_ENABLED
        )
        private var fireworkStyle = settingsPreferences.getString(
            WallpaperPrefs.KEY_FIREWORK_STYLE,
            WallpaperPrefs.DEFAULT_FIREWORK_STYLE
        ) ?: WallpaperPrefs.DEFAULT_FIREWORK_STYLE
        private var fireworkSizePercent = settingsPreferences.getFloat(
            WallpaperPrefs.KEY_FIREWORK_SIZE_PERCENT,
            WallpaperPrefs.DEFAULT_FIREWORK_SIZE_PERCENT
        ).coerceIn(
            WallpaperPrefs.MIN_FIREWORK_SIZE_PERCENT,
            WallpaperPrefs.MAX_FIREWORK_SIZE_PERCENT
        )
        private var fireworkIntensityPercent = settingsPreferences.getFloat(
            WallpaperPrefs.KEY_FIREWORK_INTENSITY_PERCENT,
            WallpaperPrefs.DEFAULT_FIREWORK_INTENSITY_PERCENT
        ).coerceIn(
            WallpaperPrefs.MIN_FIREWORK_INTENSITY_PERCENT,
            WallpaperPrefs.MAX_FIREWORK_INTENSITY_PERCENT
        )
        private var activeBackgroundAsset: String? = null
        private var isCustomBackground = false
        private var customBackgroundFillColor = Color.BLACK

        private var perfWindowStartUptimeMs = 0L
        private var perfFrameCount = 0
        private var perfRenderTimeTotalMs = 0f
        private var perfLockWaitTotalMs = 0f
        private var perfSceneDrawTotalMs = 0f
        private var perfPostTotalMs = 0f
        private var perfDroppedFrameCount = 0L
        // Track the software-rendered layers separately to pinpoint the MIUI performance hotspot.
        private var perfBackgroundDrawTotalMs = 0f
        private var perfSkyDrawTotalMs = 0f
        private var perfPanoramaDrawTotalMs = 0f
        private var perfBackgroundSetupTotalMs = 0f
        private var perfSnowDrawTotalMs = 0f
        private var perfPonyDrawTotalMs = 0f
        private var perfFireworksDrawTotalMs = 0f
        private var lastBackgroundDrawMs = 0f
        private var lastSkyDrawMs = 0f
        private var lastPanoramaDrawMs = 0f
        private var lastBackgroundSetupMs = 0f
        private var lastSnowDrawMs = 0f
        private var lastPonyDrawMs = 0f
        private var lastFireworksDrawMs = 0f
        private var animationManifest: JSONObject? = null
        private var backgroundBitmap: Bitmap? = null
        private var backgroundVisibleBottomPx = 0

        // Resample the built-in panorama once; software Canvas only blits this cache per frame.
        private var panoramaCacheBitmap: Bitmap? = null
        private var panoramaCacheSource: Bitmap? = null
        private var panoramaCacheWidth = 0
        private var panoramaCacheHeight = 0
        private var panoramaCacheUnavailable = false
        private var openGlPanoramaFallbackLogged = false
        private val panoramaBlitPaint = Paint()
        // Reused rectangles for viewport-only blits from the mirrored panorama pair.
        private val panoramaPairSourceRect = Rect()
        private val panoramaPairDestinationRect = RectF()
        private var ponySprites: List<PonySprite> = emptyList()
        private var ponySlots: List<PonySlot> = emptyList()
        // Retain the full current selection pool across orientation changes. A narrower
        // surface hides extra ponies but does not forget them; widening restores them.
        private var ponySelection: List<PonySprite> = emptyList()
        private val ponyPhaseOffsets = mutableMapOf<String, Long>()
        private var skyGradient: LinearGradient? = null
        private var skyGradientHeight = 0f
        private var skyGradientEndY = 0f
        private var skyGradientBackgroundAsset: String? = null

        private var lastRerollTimeMs = 0L
        private var userPresentReceiverRegistered = false

        // The vector-derived background is intentionally filtered for smoothness.
        private val backgroundPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            isAntiAlias = true
        }
        private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val panoramaBasePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            style = Paint.Style.FILL
        }

        // Snow below the panorama is drawn as procedural vector paths. These are
        // deliberately smooth vector shapes, while the pony sprites remain pixel-sharp.
        private val snowBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(229, 241, 248)
            style = Paint.Style.FILL
        }
        private val snowFarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(243, 249, 252)
            style = Paint.Style.FILL
        }
        private val snowMiddlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(229, 240, 247)
            style = Paint.Style.FILL
        }
        private val snowFrontPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(211, 229, 240)
            style = Paint.Style.FILL
        }
        private val snowFarHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1.2f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val snowMiddleHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(145, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1.0f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val snowFrontHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(105, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 0.8f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val snowFillPath = Path()
        private val snowCrestPath = Path()

        // A small bounded pool keeps touch fireworks inexpensive on 60 Hz devices.
        private val fireworkBursts = ArrayList<FireworkBurst>(MAX_ACTIVE_FIREWORKS)
        private val fireworkRandom = Random.Default
        private val fireworkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val fireworkRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * resources.displayMetrics.density
        }
        private val fireworkSecondaryRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.1f * resources.displayMetrics.density
        }
        private val fireworkTrailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        // Used only to rasterize each Movie frame at native size. No scaling occurs
        // on this canvas, so the source pixels are not interpolated here.
        private val nativeGifPaint = Paint().apply {
            isAntiAlias = false
            isFilterBitmap = false
            isDither = false
        }

        // Used when the native-size frame bitmap is enlarged to the wallpaper.
        // FILTER_BITMAP_FLAG is deliberately absent: Android uses nearest sampling.
        private val pixelArtPaint = Paint().apply {
            isAntiAlias = false
            isFilterBitmap = false
            isDither = false
        }

        private val userPresentReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_USER_PRESENT) return
                handler.post {
                    if (surfaceReady && sceneLayout != null) {
                        rerollPonies()
                        // Some vendor power managers can leave the engine's running flag
                        // true after its queued callback has stopped being delivered.
                        // Force a clean Handler schedule when the user unlocks the device.
                        restartFrameLoop("user-present")
                    }
                }
            }
        }

        private var settingsSyncReceiverRegistered = false
        private val settingsSyncReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != WallpaperPrefs.ACTION_SETTINGS_CHANGED) return
                val extras = intent.extras ?: return
                val snapshot = Bundle(extras)
                handler.post { applySettingsSnapshot(snapshot) }
            }
        }

        // Use the proven Handler-based absolute-deadline scheduler from 0.3.1.
        // This avoids relying on display frame callbacks for wallpaper surfaces.
        private val frameTask = object : Runnable {
            override fun run() {
                if (!shouldRender()) {
                    frameLoopRunning = false
                    nextFrameDeadlineUptimeMs = 0L
                    return
                }

                val frameStartedAt = SystemClock.uptimeMillis()
                diagnosticFrameProbeCount += 1
                if (diagnosticFrameProbeCount >= 60) {
                    diagnosticFrameProbeCount = 0
                    logSurfaceState("frame-probe", surfaceHolder)
                }
                try {
                    drawFrame()
                } catch (error: RuntimeException) {
                    Log.e(TAG, "Frame rendering failed", error)
                } finally {
                    if (shouldRender()) {
                        if (nextFrameDeadlineUptimeMs == 0L) {
                            nextFrameDeadlineUptimeMs = frameStartedAt
                        }
                        nextFrameDeadlineUptimeMs += FRAME_INTERVAL_MS
                        val now = SystemClock.uptimeMillis()
                        if (nextFrameDeadlineUptimeMs <= now) {
                            val missed = ((now - nextFrameDeadlineUptimeMs) / FRAME_INTERVAL_MS) + 1L
                            perfDroppedFrameCount += missed
                            nextFrameDeadlineUptimeMs += missed * FRAME_INTERVAL_MS
                        }
                        handler.postAtTime(this, nextFrameDeadlineUptimeMs)
                    } else {
                        frameLoopRunning = false
                        nextFrameDeadlineUptimeMs = 0L
                    }
                }
            }
        }

        init {
            setTouchEventsEnabled(true)
            loadAssets()
            registerUserPresentReceiver()
            registerSettingsSyncReceiver()
        }

        private fun registerSettingsSyncReceiver() {
            try {
                val filter = IntentFilter(WallpaperPrefs.ACTION_SETTINGS_CHANGED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    this@PonyWallpaperService.registerReceiver(
                        settingsSyncReceiver,
                        filter,
                        Context.RECEIVER_NOT_EXPORTED
                    )
                } else {
                    @Suppress("DEPRECATION")
                    this@PonyWallpaperService.registerReceiver(settingsSyncReceiver, filter)
                }
                settingsSyncReceiverRegistered = true
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not register settings sync receiver", error)
            }
        }

        private fun registerUserPresentReceiver() {
            try {
                val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    this@PonyWallpaperService.registerReceiver(
                        userPresentReceiver,
                        filter,
                        Context.RECEIVER_NOT_EXPORTED
                    )
                } else {
                    @Suppress("DEPRECATION")
                    this@PonyWallpaperService.registerReceiver(userPresentReceiver, filter)
                }
                userPresentReceiverRegistered = true
            } catch (error: RuntimeException) {
                // Visibility callbacks still provide a second way to reroll.
                Log.w(TAG, "Could not register unlock receiver", error)
            }
        }

        private fun applySettingsSnapshot(snapshot: Bundle) {
            scrollSpeedDpPerSecond = snapshot.getFloat(
                WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND,
                WallpaperPrefs.DEFAULT_SCROLL_SPEED_DP_PER_SECOND
            ).coerceIn(
                WallpaperPrefs.MIN_SCROLL_SPEED_DP_PER_SECOND,
                WallpaperPrefs.MAX_SCROLL_SPEED_DP_PER_SECOND
            )
            ponySizePercent = snapshot.getFloat(
                WallpaperPrefs.KEY_PONY_SIZE_PERCENT,
                WallpaperPrefs.DEFAULT_PONY_SIZE_PERCENT
            ).coerceIn(
                WallpaperPrefs.MIN_PONY_SIZE_PERCENT,
                WallpaperPrefs.MAX_PONY_SIZE_PERCENT
            )
            ponyAnimationSpeedPercent = snapshot.getFloat(
                WallpaperPrefs.KEY_PONY_ANIMATION_SPEED_PERCENT,
                WallpaperPrefs.DEFAULT_PONY_ANIMATION_SPEED_PERCENT
            ).coerceIn(
                WallpaperPrefs.MIN_PONY_ANIMATION_SPEED_PERCENT,
                WallpaperPrefs.MAX_PONY_ANIMATION_SPEED_PERCENT
            )
            backgroundSizePercent = snapshot.getFloat(
                WallpaperPrefs.KEY_BACKGROUND_SIZE_PERCENT,
                WallpaperPrefs.DEFAULT_BACKGROUND_SIZE_PERCENT
            ).coerceIn(
                WallpaperPrefs.MIN_BACKGROUND_SIZE_PERCENT,
                WallpaperPrefs.MAX_BACKGROUND_SIZE_PERCENT
            )
            selectedBackgroundAsset = snapshot.getString(WallpaperPrefs.KEY_BACKGROUND_ASSET)
                ?.substringAfterLast('/')
                ?.takeIf { it.isNotBlank() }
                ?: WallpaperPrefs.DEFAULT_BACKGROUND_ASSET
            customBackgroundFileName = snapshot
                .getString(WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FILE)
                .orEmpty()
                .takeIf { it.matches(Regex("user_background_[0-9]+\\.(png|jpg)")) }
            customBackgroundFitMode = snapshot.getString(
                WallpaperPrefs.KEY_CUSTOM_BACKGROUND_FIT_MODE
            )?.takeIf {
                it == WallpaperPrefs.CUSTOM_BACKGROUND_FIT_CONTAIN ||
                    it == WallpaperPrefs.CUSTOM_BACKGROUND_FIT_COVER
            } ?: WallpaperPrefs.DEFAULT_CUSTOM_BACKGROUND_FIT_MODE
            fireworksEnabled = snapshot.getBoolean(
                WallpaperPrefs.KEY_FIREWORKS_ENABLED,
                WallpaperPrefs.DEFAULT_FIREWORKS_ENABLED
            )
            fireworkStyle = when (snapshot.getString(WallpaperPrefs.KEY_FIREWORK_STYLE)) {
                WallpaperPrefs.FIREWORK_STYLE_SPARKS -> WallpaperPrefs.FIREWORK_STYLE_SPARKS
                WallpaperPrefs.FIREWORK_STYLE_MAGIC -> WallpaperPrefs.FIREWORK_STYLE_MAGIC
                else -> WallpaperPrefs.FIREWORK_STYLE_STARBURST
            }
            fireworkSizePercent = snapshot.getFloat(
                WallpaperPrefs.KEY_FIREWORK_SIZE_PERCENT,
                WallpaperPrefs.DEFAULT_FIREWORK_SIZE_PERCENT
            ).coerceIn(
                WallpaperPrefs.MIN_FIREWORK_SIZE_PERCENT,
                WallpaperPrefs.MAX_FIREWORK_SIZE_PERCENT
            )
            fireworkIntensityPercent = snapshot.getFloat(
                WallpaperPrefs.KEY_FIREWORK_INTENSITY_PERCENT,
                WallpaperPrefs.DEFAULT_FIREWORK_INTENSITY_PERCENT
            ).coerceIn(
                WallpaperPrefs.MIN_FIREWORK_INTENSITY_PERCENT,
                WallpaperPrefs.MAX_FIREWORK_INTENSITY_PERCENT
            )

            reloadBackgroundBitmap()
            refreshSceneLayoutAndDraw()
            Log.i(TAG, "Applied settings snapshot from the main process")
        }

        private fun loadAssets() {
            backgroundBitmap = loadBackground()
            backgroundVisibleBottomPx = backgroundBitmap?.let {
                if (isCustomBackground) it.height else findVisibleBottom(it)
            } ?: 0

            animationManifest = try {
                assets.open("ponies_cache/animations.json").bufferedReader().use { reader ->
                    JSONObject(reader.readText())
                }
            } catch (error: Exception) {
                Log.w(TAG, "Predecoded animation manifest is unavailable; using GIF fallback", error)
                null
            }

            val names = assets.list("ponies")
                .orEmpty()
                .filter { it.endsWith(".gif", ignoreCase = true) }
                .sortedBy { ponySortNumber(it) }

            ponySprites = names.mapNotNull { name ->
                loadCachedSprite(name) ?: loadMovieFallbackSprite(name)
            }

            val cachedCount = ponySprites.count { it.frameSheet != null }
            Log.i(
                TAG,
                "Assets loaded: bg=${backgroundBitmap?.width}x${backgroundBitmap?.height}, " +
                    "gifs=${ponySprites.size}, predecoded=$cachedCount"
            )
        }

        private fun loadCachedSprite(name: String): PonySprite? {
            val metadata = animationManifest?.optJSONObject(name) ?: return null
            var frameSheet: Bitmap? = null
            try {
                val frameWidth = metadata.optInt("width", 0)
                val frameHeight = metadata.optInt("height", 0)
                val durationsJson = metadata.optJSONArray("durationsMs") ?: return null
                if (frameWidth <= 0 || frameHeight <= 0 || durationsJson.length() <= 0) return null

                val durations = IntArray(durationsJson.length()) { index ->
                    durationsJson.optInt(index, 40).coerceAtLeast(1)
                }
                val starts = IntArray(durations.size)
                var totalDuration = 0
                for (index in durations.indices) {
                    starts[index] = totalDuration
                    totalDuration += durations[index]
                }

                val imagePath = "ponies_cache/${name.substringBeforeLast('.')}.png"
                val options = BitmapFactory.Options().apply {
                    inScaled = false
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val loadedSheet = assets.open(imagePath).use { stream ->
                    BitmapFactory.decodeStream(stream, null, options)
                } ?: return null
                frameSheet = loadedSheet

                val expectedWidth = frameWidth * durations.size
                if (loadedSheet.width != expectedWidth || loadedSheet.height != frameHeight) {
                    Log.w(
                        TAG,
                        "Cached strip dimensions do not match $name: " +
                            "${loadedSheet.width}x${loadedSheet.height}, expected ${expectedWidth}x$frameHeight"
                    )
                    loadedSheet.recycle()
                    return null
                }
                loadedSheet.density = Bitmap.DENSITY_NONE

                return PonySprite(
                    fileName = name,
                    width = frameWidth,
                    height = frameHeight,
                    durationMs = totalDuration.coerceAtLeast(1),
                    bottomTransparentPixels = if (name.equals("pony9.gif", true)) 3 else 0,
                    frameSheet = frameSheet,
                    frameStartTimesMs = starts,
                    movie = null,
                    fallbackFrameBitmap = null,
                    fallbackFrameCanvas = null
                )
            } catch (error: Exception) {
                frameSheet?.let { if (!it.isRecycled) it.recycle() }
                Log.w(TAG, "Could not load predecoded frames for $name; falling back to Movie", error)
                return null
            }
        }

        private fun loadMovieFallbackSprite(name: String): PonySprite? {
            var frameBitmap: Bitmap? = null
            try {
                val movie = assets.open("ponies/$name").use { stream ->
                    Movie.decodeStream(stream)
                } ?: return null

                val frameWidth = movie.width().coerceAtLeast(1)
                val frameHeight = movie.height().coerceAtLeast(1)
                val nativeFrameBitmap = Bitmap.createBitmap(
                    frameWidth,
                    frameHeight,
                    Bitmap.Config.ARGB_8888
                ).apply {
                    density = Bitmap.DENSITY_NONE
                }
                frameBitmap = nativeFrameBitmap

                return PonySprite(
                    fileName = name,
                    width = frameWidth,
                    height = frameHeight,
                    durationMs = movie.duration().coerceAtLeast(1),
                    bottomTransparentPixels = if (name.equals("pony9.gif", true)) 3 else 0,
                    frameSheet = null,
                    frameStartTimesMs = null,
                    movie = movie,
                    fallbackFrameBitmap = frameBitmap,
                    fallbackFrameCanvas = Canvas(nativeFrameBitmap)
                )
            } catch (error: Exception) {
                frameBitmap?.recycle()
                Log.e(TAG, "Could not decode $name", error)
                return null
            }
        }

        private fun listBackgroundAssetNames(): List<String> =
            assets.list("backgrounds")
                .orEmpty()
                .filter { name ->
                    val lower = name.lowercase()
                    lower.endsWith(".png") || lower.endsWith(".jpg") ||
                        lower.endsWith(".jpeg") || lower.endsWith(".webp")
                }
                .sorted()

        private fun loadBackground(): Bitmap? {
            val customFileName = customBackgroundFileName
            if (!customFileName.isNullOrBlank() &&
                customFileName.matches(Regex("user_background_[0-9]+\\.(png|jpg)"))
            ) {
                val customFile = File(File(filesDir, "backgrounds"), customFileName)
                if (customFile.isFile) {
                    try {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(customFile.absolutePath, bounds)
                        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                            var sampleSize = 1
                            while (bounds.outWidth / sampleSize > MAX_CUSTOM_BACKGROUND_EDGE ||
                                bounds.outHeight / sampleSize > MAX_CUSTOM_BACKGROUND_EDGE
                            ) {
                                sampleSize *= 2
                            }
                            val options = BitmapFactory.Options().apply {
                                inSampleSize = sampleSize
                                inScaled = false
                                inPreferredConfig = Bitmap.Config.ARGB_8888
                            }
                            val bitmap = BitmapFactory.decodeFile(customFile.absolutePath, options)
                            if (bitmap != null) {
                                bitmap.density = Bitmap.DENSITY_NONE
                                isCustomBackground = true
                                customBackgroundFillColor = averageCornerColor(bitmap)
                                activeBackgroundAsset = "custom:$customFileName"
                                Log.i(
                                    TAG,
                                    "Loaded custom background: ${bitmap.width}x${bitmap.height}"
                                )
                                return bitmap
                            }
                        }
                    } catch (error: Exception) {
                        Log.w(TAG, "Could not load custom background; using bundled asset", error)
                    }
                } else {
                    Log.w(TAG, "Custom background file is missing: $customFileName")
                }
            }

            isCustomBackground = false
            customBackgroundFillColor = Color.BLACK
            val available = listBackgroundAssetNames()
            val preferred = selectedBackgroundAsset

            val candidates = (listOf(
                preferred,
                WallpaperPrefs.DEFAULT_BACKGROUND_ASSET
            ).filterNotNull() + available).distinct()

            for (fileName in candidates) {
                if (fileName != fileName.substringAfterLast('/')) continue
                try {
                    val options = BitmapFactory.Options().apply {
                        inScaled = false
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val bitmap = assets.open("backgrounds/$fileName").use {
                        BitmapFactory.decodeStream(it, null, options)
                    }
                    if (bitmap != null) {
                        activeBackgroundAsset = fileName
                        Log.i(TAG, "Loaded background: $fileName (${bitmap.width}x${bitmap.height})")
                        return bitmap
                    }
                } catch (error: Exception) {
                    Log.w(TAG, "Background candidate not found or invalid: $fileName", error)
                }
            }
            Log.e(TAG, "No usable background asset found")
            activeBackgroundAsset = null
            return null
        }

        private fun reloadBackgroundBitmap() {
            val nextBitmap = loadBackground() ?: return
            val previousBitmap = backgroundBitmap
            releasePanoramaCache()
            backgroundBitmap = nextBitmap
            backgroundVisibleBottomPx = if (isCustomBackground) nextBitmap.height else findVisibleBottom(nextBitmap)
            if (previousBitmap != null && previousBitmap !== nextBitmap && !previousBitmap.isRecycled) {
                previousBitmap.recycle()
            }
            Log.i(TAG, "Background changed to $activeBackgroundAsset")
        }

        private fun drawIfLoopIsIdle() {
            if (surfaceReady && !frameLoopRunning && shouldRender()) drawFrame()
        }

        private fun refreshSceneLayoutAndDraw() {
            val previous = sceneLayout
            if (previous != null) {
                val updated = calculateSceneLayout(previous.widthPx, previous.heightPx)
                if (updated != null) {
                    sceneLayout = updated
                    rebuildPonySlots(updated, forceDifferentSelection = false)
                    ensureSkyGradient(updated)
                }
            }
            drawIfLoopIsIdle()
        }

        private fun backgroundArtTop(bitmap: Bitmap): Int {
            val visibleBottom = backgroundVisibleBottomPx.coerceIn(1, bitmap.height)
            return if (activeBackgroundAsset == WallpaperPrefs.DEFAULT_BACKGROUND_ASSET) {
                (bitmap.height * DEFAULT_BACKGROUND_ART_TOP_FRACTION)
                    .roundToInt()
                    .coerceIn(0, visibleBottom - 1)
            } else {
                0
            }
        }

        private fun findVisibleBottom(bitmap: Bitmap): Int {
            val width = bitmap.width
            val height = bitmap.height
            if (width <= 0 || height <= 0 || !bitmap.hasAlpha()) return height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            for (y in height - 1 downTo 0) {
                val rowStart = y * width
                for (x in 0 until width) {
                    if (Color.alpha(pixels[rowStart + x]) > 8) return y + 1
                }
            }
            return height
        }

        private fun ponySortNumber(name: String): Int {
            val digits = Regex("""(?:pony)?(\d+)\.gif""", RegexOption.IGNORE_CASE)
                .matchEntire(name)?.groupValues?.getOrNull(1)
            return digits?.toIntOrNull() ?: if (name.equals("pony.gif", true)) 1 else Int.MAX_VALUE
        }

        private fun shouldRender(): Boolean = surfaceReady && (wallpaperVisible || isPreview)

        /** Diagnostic only: reads Surface validity without changing render state or scheduling. */
        private fun logSurfaceState(event: String, holder: SurfaceHolder) {
            val surfaceValid = try {
                holder.surface.isValid
            } catch (error: RuntimeException) {
                Log.w(TAG, "DIAG $event: could not read Surface validity", error)
                false
            }
            Log.i(
                TAG,
                "DIAG $event: surfaceValid=$surfaceValid surfaceReady=$surfaceReady " +
                    "visible=$wallpaperVisible preview=$isPreview hardwareCanvas=$preferHardwareCanvas " +
                    "thread=${Thread.currentThread().name}"
            )
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            val becameVisible = visible && !wallpaperVisible
            wallpaperVisible = visible
            if (becameVisible && sceneLayout != null) {
                rerollPonies()
            }
            openGlRenderer.setVisible(shouldRender())
            if (visible) {
                restartFrameLoop("visibility-visible")
            } else {
                stopFrameLoop()
            }
            logSurfaceState("onVisibilityChanged visible=$visible", surfaceHolder)
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            logSurfaceState("onSurfaceCreated", holder)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            logSurfaceState("onSurfaceChanged-entry", holder)
            surfaceReady = width > 0 && height > 0
            if (surfaceReady) {
                // The experimental branch uses EGL/OpenGL ES. Software Canvas remains
                // the automatic fallback if EGL initialization or rendering fails.
                preferHardwareCanvas = false
                hardwareCanvasWarningLogged = false
                if (!openGlFailed) {
                    openGlRenderer.attachSurface(holder.surface, width, height)
                    openGlRenderer.setVisible(shouldRender())
                }
                refreshFrameRateHint(holder)
                val newLayout = calculateSceneLayout(width.toFloat(), height.toFloat())
                if (newLayout != null) {
                    sceneLayout = newLayout
                    // Reflow positions and sizes but keep the same ponies and their GIF phases.
                    rebuildPonySlots(newLayout, forceDifferentSelection = false)
                    ensureSkyGradient(newLayout)
                    Log.i(
                        TAG,
                        "Responsive layout: ${width}x$height px, " +
                            "${newLayout.widthDp.toInt()}x${newLayout.heightDp.toInt()} dp, " +
                            "aspect=${"%.2f".format(newLayout.aspectRatio)}, " +
                            "landscape=${newLayout.isLandscape}, ponies=${ponySlots.size}"
                    )
                    if (!frameLoopRunning && shouldRender()) drawFrame()
                }
            }
            if (shouldRender()) {
                restartFrameLoop("surface-changed")
            } else {
                stopFrameLoop()
            }
            logSurfaceState("onSurfaceChanged-exit ${width}x$height", holder)
        }

        override fun onDesiredSizeChanged(desiredWidth: Int, desiredHeight: Int) {
            super.onDesiredSizeChanged(desiredWidth, desiredHeight)
            desiredWallpaperWidth = desiredWidth.coerceAtLeast(0)
            desiredWallpaperHeight = desiredHeight.coerceAtLeast(0)
            // Desired dimensions describe the launcher's virtual wallpaper canvas. The actual
            // Surface dimensions remain authoritative for drawing and may differ by launcher.
            Log.i(TAG, "Desired wallpaper size changed: ${desiredWallpaperWidth}x${desiredWallpaperHeight}")
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yOffsetStep, xPixelOffset, yPixelOffset)
            launcherOffsetX = xOffset.coerceIn(0f, 1f)
            launcherOffsetEnabled = xOffsetStep > 0f || xPixelOffset != 0
            // The next vsync callback will use the latest offset. Avoid an extra,
            // unsynchronised draw for every launcher offset callback during a swipe.
            if (surfaceReady && !frameLoopRunning && shouldRender()) drawFrame()
        }

        override fun onTouchEvent(event: MotionEvent) {
            super.onTouchEvent(event)
            if (event.actionMasked != MotionEvent.ACTION_DOWN) return
            if (!shouldRender()) return
            if (!fireworksEnabled) return

            val x = event.x
            val y = event.y
            val touchesPony = ponySlots.any { slot ->
                slot.destinationRect.contains(x.toInt(), y.toInt())
            }
            // The effect is intentionally limited to empty wallpaper areas.
            if (!touchesPony) addFireworkBurst(x, y)
        }

        private fun addFireworkBurst(x: Float, y: Float) {
            val density = sceneLayout?.density ?: resources.displayMetrics.density
            val style = fireworkStyle
            val sizePercent = fireworkSizePercent
            val intensityPercent = fireworkIntensityPercent

            val sizeScale = sizePercent / 100f
            val intensityScale = intensityPercent / 100f
            val particleCount = (FIREWORK_PARTICLE_COUNT * intensityScale)
                .roundToInt().coerceIn(MIN_FIREWORK_PARTICLES, MAX_FIREWORK_PARTICLES)
            val particles = ArrayList<FireworkParticle>(particleCount)
            val palette = when (style) {
                WallpaperPrefs.FIREWORK_STYLE_SPARKS -> intArrayOf(
                    Color.rgb(255, 244, 165),
                    Color.rgb(255, 190, 83),
                    Color.rgb(255, 132, 65),
                    Color.rgb(255, 225, 125),
                    Color.WHITE
                )
                WallpaperPrefs.FIREWORK_STYLE_MAGIC -> intArrayOf(
                    Color.rgb(104, 245, 255),
                    Color.rgb(164, 143, 255),
                    Color.rgb(244, 133, 255),
                    Color.rgb(190, 255, 226),
                    Color.WHITE
                )
                else -> intArrayOf(
                    Color.rgb(115, 235, 255),
                    Color.rgb(255, 211, 105),
                    Color.rgb(255, 132, 190),
                    Color.rgb(189, 154, 255),
                    Color.WHITE
                )
            }
            val angleStep = (2.0 * PI) / particleCount.toDouble()
            val speedScale = (0.75f + intensityScale * 0.25f) * sizeScale

            for (index in 0 until particleCount) {
                val angle = when (style) {
                    WallpaperPrefs.FIREWORK_STYLE_SPARKS ->
                        (-PI / 2.0) + fireworkRandom.nextDouble(-0.88, 0.88)
                    else -> index * angleStep + fireworkRandom.nextDouble(-0.10, 0.10)
                }
                val baseSpeed = when (style) {
                    WallpaperPrefs.FIREWORK_STYLE_SPARKS -> 150f + fireworkRandom.nextFloat() * 200f
                    WallpaperPrefs.FIREWORK_STYLE_MAGIC -> 65f + fireworkRandom.nextFloat() * 115f
                    else -> 75f + fireworkRandom.nextFloat() * 145f
                }
                val speed = baseSpeed * speedScale * density
                val velocityX = cos(angle).toFloat() * speed
                val velocityY = kotlin.math.sin(angle).toFloat() * speed
                val radius = (1.1f + fireworkRandom.nextFloat() * 1.7f) * sizeScale * density
                val color = palette[fireworkRandom.nextInt(palette.size)]
                particles.add(FireworkParticle(velocityX, velocityY, radius, color))
            }

            if (fireworkBursts.size >= MAX_ACTIVE_FIREWORKS) {
                fireworkBursts.removeAt(0)
            }
            val elapsedMs = SystemClock.elapsedRealtime() - animationStartTime
            val lifetime = when (style) {
                WallpaperPrefs.FIREWORK_STYLE_SPARKS -> SPARKS_LIFETIME_MS
                WallpaperPrefs.FIREWORK_STYLE_MAGIC -> MAGIC_LIFETIME_MS
                else -> FIREWORK_LIFETIME_MS
            }
            val gravityScale = if (style == WallpaperPrefs.FIREWORK_STYLE_SPARKS) 1.45f else 1f
            fireworkBursts.add(
                FireworkBurst(
                    centerX = x,
                    centerY = y,
                    startedAtMs = elapsedMs,
                    lifetimeMs = lifetime,
                    style = style,
                    sizeScale = sizeScale,
                    intensityScale = intensityScale,
                    gravityScale = gravityScale,
                    particles = particles
                )
            )
        }

        private fun drawFireworks(canvas: Canvas, elapsedMs: Long, density: Float) {
            var burstIndex = fireworkBursts.lastIndex
            while (burstIndex >= 0) {
                val burst = fireworkBursts[burstIndex]
                val ageMs = elapsedMs - burst.startedAtMs
                if (ageMs < 0L || ageMs >= burst.lifetimeMs) {
                    fireworkBursts.removeAt(burstIndex)
                    burstIndex--
                    continue
                }

                val progress = ageMs.toFloat() / burst.lifetimeMs.toFloat()
                val seconds = ageMs / 1000f
                val fade = (1f - progress) * (1f - progress)

                when (burst.style) {
                    WallpaperPrefs.FIREWORK_STYLE_SPARKS -> {
                        fireworkRingPaint.color = Color.argb(
                            (90f * (1f - progress)).toInt().coerceIn(0, 255),
                            255, 194, 104
                        )
                        canvas.drawCircle(
                            burst.centerX,
                            burst.centerY,
                            (5f + progress * 22f) * burst.sizeScale * density,
                            fireworkRingPaint
                        )
                    }
                    WallpaperPrefs.FIREWORK_STYLE_MAGIC -> {
                        fireworkRingPaint.color = Color.argb(
                            (150f * (1f - progress)).toInt().coerceIn(0, 255),
                            111, 240, 255
                        )
                        fireworkSecondaryRingPaint.color = Color.argb(
                            (125f * (1f - progress)).toInt().coerceIn(0, 255),
                            208, 139, 255
                        )
                        canvas.drawCircle(
                            burst.centerX,
                            burst.centerY,
                            (8f + progress * 58f) * burst.sizeScale * density,
                            fireworkRingPaint
                        )
                        canvas.drawCircle(
                            burst.centerX,
                            burst.centerY,
                            (16f + progress * 43f) * burst.sizeScale * density,
                            fireworkSecondaryRingPaint
                        )
                    }
                    else -> {
                        fireworkRingPaint.color = Color.argb(
                            (145f * (1f - progress)).toInt().coerceIn(0, 255),
                            180, 238, 255
                        )
                        canvas.drawCircle(
                            burst.centerX,
                            burst.centerY,
                            (10f + progress * 50f) * burst.sizeScale * density,
                            fireworkRingPaint
                        )
                    }
                }

                for (particle in burst.particles) {
                    val px: Float
                    val py: Float
                    if (burst.style == WallpaperPrefs.FIREWORK_STYLE_MAGIC) {
                        val baseAngle = kotlin.math.atan2(particle.velocityY, particle.velocityX)
                        val speed = kotlin.math.sqrt(
                            particle.velocityX * particle.velocityX + particle.velocityY * particle.velocityY
                        )
                        val swirlAngle = baseAngle.toDouble() + seconds.toDouble() * MAGIC_SPIRAL_SPEED
                        px = burst.centerX + (cos(swirlAngle) * speed.toDouble() * seconds.toDouble()).toFloat()
                        py = burst.centerY + (kotlin.math.sin(swirlAngle) * speed.toDouble() * seconds.toDouble()).toFloat() +
                            0.5f * FIREWORK_GRAVITY_DP_PER_SECOND2 * density * seconds * seconds
                    } else {
                        px = burst.centerX + particle.velocityX * seconds
                        py = burst.centerY + particle.velocityY * seconds +
                            0.5f * FIREWORK_GRAVITY_DP_PER_SECOND2 * burst.gravityScale * density * seconds * seconds
                    }

                    val alpha = (Color.alpha(particle.color) * fade * burst.intensityScale)
                        .toInt().coerceIn(0, 255)
                    fireworkPaint.color = Color.argb(
                        alpha,
                        Color.red(particle.color),
                        Color.green(particle.color),
                        Color.blue(particle.color)
                    )
                    val radius = particle.radiusPx * (1f - progress * 0.38f)

                    if (burst.style == WallpaperPrefs.FIREWORK_STYLE_SPARKS) {
                        val tailSeconds = (seconds - SPARK_TAIL_SECONDS).coerceAtLeast(0f)
                        val tailX = burst.centerX + particle.velocityX * tailSeconds
                        val tailY = burst.centerY + particle.velocityY * tailSeconds +
                            0.5f * FIREWORK_GRAVITY_DP_PER_SECOND2 * burst.gravityScale * density * tailSeconds * tailSeconds
                        fireworkTrailPaint.color = fireworkPaint.color
                        fireworkTrailPaint.strokeWidth = (radius * 1.35f).coerceAtLeast(1f)
                        canvas.drawLine(tailX, tailY, px, py, fireworkTrailPaint)
                    }
                    canvas.drawCircle(px, py, radius.coerceAtLeast(0.5f), fireworkPaint)
                }
                burstIndex--
            }
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            super.onSurfaceRedrawNeeded(holder)
            logSurfaceState("onSurfaceRedrawNeeded", holder)
            if (shouldRender()) {
                drawFrame()
                restartFrameLoop("surface-redraw")
            } else {
                drawFrame()
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            logSurfaceState("onSurfaceDestroyed-entry", holder)
            surfaceReady = false
            stopFrameLoop()
            openGlRenderer.detachSurface()
            super.onSurfaceDestroyed(holder)
            logSurfaceState("onSurfaceDestroyed-exit", holder)
        }

        override fun onDestroy() {
            stopFrameLoop()
            openGlRenderer.close {
                releasePanoramaCache()
                backgroundBitmap?.let { if (!it.isRecycled) it.recycle() }
                backgroundBitmap = null
                ponySprites.forEach { sprite ->
                    sprite.frameSheet?.let { if (!it.isRecycled) it.recycle() }
                    sprite.fallbackFrameBitmap?.let { if (!it.isRecycled) it.recycle() }
                }
                ponySprites = emptyList()
                ponySlots = emptyList()
                ponySelection = emptyList()
                ponyPhaseOffsets.clear()
                fireworkBursts.clear()
            }
            if (settingsSyncReceiverRegistered) {
                try {
                    this@PonyWallpaperService.unregisterReceiver(settingsSyncReceiver)
                } catch (error: RuntimeException) {
                    Log.w(TAG, "Could not unregister settings sync receiver", error)
                }
                settingsSyncReceiverRegistered = false
            }
            if (userPresentReceiverRegistered) {
                try {
                    this@PonyWallpaperService.unregisterReceiver(userPresentReceiver)
                } catch (error: RuntimeException) {
                    Log.w(TAG, "Could not unregister unlock receiver", error)
                }
                userPresentReceiverRegistered = false
            }
            super.onDestroy()
        }

        private fun refreshFrameRateHint(holder: SurfaceHolder) {
            val displayManager = getSystemService(DisplayManager::class.java)
            targetRefreshRateHz = displayManager
                ?.getDisplay(Display.DEFAULT_DISPLAY)
                ?.refreshRate
                ?.takeIf { it > 0f }
                ?: 60f
            Log.i(TAG, "Display refresh rate: $targetRefreshRateHz Hz")
        }

        private fun updateFrameLoop() {
            if (shouldRender()) {
                if (!frameLoopRunning) {
                    frameLoopRunning = true
                    nextFrameDeadlineUptimeMs = SystemClock.uptimeMillis()
                    handler.removeCallbacks(frameTask)
                    handler.post(frameTask)
                }
            } else {
                stopFrameLoop()
            }
        }

        /**
         * Rebuild the frame schedule after unlock / visibility / surface recovery.
         * This deliberately leaves drawFrame() and the Handler deadline cadence unchanged.
         */
        private fun restartFrameLoop(reason: String) {
            if (!shouldRender()) {
                stopFrameLoop()
                return
            }
            handler.removeCallbacks(frameTask)
            frameLoopRunning = false
            nextFrameDeadlineUptimeMs = SystemClock.uptimeMillis()
            frameLoopRunning = true
            Log.i(TAG, "Restarting frame loop: $reason")
            handler.post(frameTask)
        }

        private fun stopFrameLoop() {
            frameLoopRunning = false
            nextFrameDeadlineUptimeMs = 0L
            handler.removeCallbacks(frameTask)
        }

        private fun calculateSceneLayout(widthPx: Float, heightPx: Float): ResponsiveSceneLayout? {
            if (widthPx <= 0f || heightPx <= 0f) return null

            val density = resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
            val widthDp = widthPx / density
            val heightDp = heightPx / density
            val shortSideDp = minOf(widthDp, heightDp)
            val aspectRatio = widthDp / heightDp
            val isLandscape = aspectRatio >= LANDSCAPE_ASPECT_THRESHOLD

            // Background height is based on logical height, with sensible bounds so an
            // unusually tall or short display cannot make the art dominate/disappear.
            val baseArtHeightDp = (heightDp * BACKGROUND_ART_HEIGHT_FACTOR)
                .coerceIn(MIN_BACKGROUND_ART_HEIGHT_DP, MAX_BACKGROUND_ART_HEIGHT_DP)
            val artHeightDp = (
                baseArtHeightDp * backgroundSizePercent / 100f
            ).coerceIn(MIN_SCALED_BACKGROUND_ART_HEIGHT_DP, MAX_SCALED_BACKGROUND_ART_HEIGHT_DP)

            // The default 100% preserves the original responsive dimensions. The
            // preference scales both character height and slot width proportionally.
            val basePonyHeightDp = (shortSideDp * PONY_HEIGHT_SHORT_SIDE_FACTOR)
                .coerceIn(MIN_PONY_HEIGHT_DP, MAX_PONY_HEIGHT_DP)
            val sizeFactor = ponySizePercent / 100f
            val ponyHeightDp = (basePonyHeightDp * sizeFactor)
                .coerceIn(MIN_SCALED_PONY_HEIGHT_DP, MAX_SCALED_PONY_HEIGHT_DP)
            val baseSlotWidthDp = (basePonyHeightDp * PONY_SLOT_WIDTH_FACTOR)
                .coerceIn(MIN_PONY_SLOT_WIDTH_DP, MAX_PONY_SLOT_WIDTH_DP)
            val slotWidthDp = (baseSlotWidthDp * sizeFactor)
                .coerceIn(MIN_SCALED_PONY_SLOT_WIDTH_DP, MAX_SCALED_PONY_SLOT_WIDTH_DP)
            val marginDp = (shortSideDp * SIDE_MARGIN_SHORT_SIDE_FACTOR)
                .coerceIn(MIN_SIDE_MARGIN_DP, MAX_SIDE_MARGIN_DP)

            val groundFraction = if (isLandscape) LANDSCAPE_GROUND_LINE_FRACTION else PORTRAIT_GROUND_LINE_FRACTION

            return ResponsiveSceneLayout(
                widthPx = widthPx,
                heightPx = heightPx,
                density = density,
                widthDp = widthDp,
                heightDp = heightDp,
                aspectRatio = aspectRatio,
                isLandscape = isLandscape,
                groundY = heightPx * groundFraction,
                backgroundArtHeightPx = artHeightDp * density,
                ponyHeightPx = ponyHeightDp * density,
                ponySlotWidthPx = slotWidthDp * density,
                horizontalMarginPx = marginDp * density
            )
        }

        private fun rerollPonies() {
            val now = SystemClock.elapsedRealtime()
            if (now - lastRerollTimeMs < REROLL_DEBOUNCE_MS) return
            lastRerollTimeMs = now
            sceneLayout?.let { rebuildPonySlots(it, forceDifferentSelection = true) }
        }

        private fun rebuildPonySlots(layout: ResponsiveSceneLayout, forceDifferentSelection: Boolean) {
            if (layout.widthPx <= 0f || ponySprites.isEmpty()) {
                ponySlots = emptyList()
                return
            }

            val availableWidth = (layout.widthPx - layout.horizontalMarginPx * 2f).coerceAtLeast(1f)
            val count = floor(availableWidth / layout.ponySlotWidthPx)
                .toInt()
                .coerceAtLeast(1)
                .coerceAtMost(ponySprites.size)
            val cellWidth = availableWidth / count
            val previousVisibleNames = ponySlots.map { it.sprite.fileName }.toSet()

            if (forceDifferentSelection) {
                var newSelection = ponySprites.shuffled().take(count)
                if (ponySprites.size > count && newSelection.all { it.fileName in previousVisibleNames }) {
                    val replacement = ponySprites.filter { it.fileName !in previousVisibleNames }.randomOrNull()
                    if (replacement != null && newSelection.isNotEmpty()) {
                        newSelection = (newSelection.dropLast(1) + replacement).shuffled()
                    }
                }
                ponySelection = newSelection
            } else {
                // Reflow only: keep the existing selection pool and add characters if
                // a wider surface can display more. Do not discard hidden entries on a
                // narrow layout, so rotating back restores the same cast.
                if (ponySelection.isEmpty()) {
                    ponySelection = ponySprites.shuffled().take(count)
                } else if (ponySelection.size < count) {
                    val chosenNames = ponySelection.map { it.fileName }.toSet()
                    val additions = ponySprites
                        .filterNot { it.fileName in chosenNames }
                        .shuffled()
                        .take(count - ponySelection.size)
                    ponySelection = ponySelection + additions
                }
            }

            val selectedForThisSurface = ponySelection.take(count)
            val baselineY = layout.groundY.roundToInt()
            ponySlots = selectedForThisSurface.mapIndexed { index, sprite ->
                // Integer enlargement preserves the native source pixel grid.
                val integerScale = max(
                    1,
                    (layout.ponyHeightPx / sprite.height.coerceAtLeast(1)).roundToInt()
                )
                val phase = ponyPhaseOffsets.getOrPut(sprite.fileName) {
                    Random.nextLong(sprite.durationMs.toLong())
                }
                val centerX = layout.horizontalMarginPx + cellWidth * (index + 0.5f)
                val drawWidth = sprite.width * integerScale
                val drawHeight = sprite.height * integerScale
                val bottom = baselineY + sprite.bottomTransparentPixels * integerScale
                val left = (centerX - drawWidth / 2f).roundToInt()

                PonySlot(
                    sprite = sprite,
                    centerX = centerX,
                    integerScale = integerScale,
                    phaseOffsetMs = phase,
                    sourceRect = Rect(0, 0, sprite.width, sprite.height),
                    destinationRect = Rect(left, bottom - drawHeight, left + drawWidth, bottom)
                )
            }
        }

        private fun ensureSkyGradient(layout: ResponsiveSceneLayout) {
            val gradientEndY = (layout.groundY - layout.backgroundArtHeightPx).coerceAtLeast(1f)
            if (layout.heightPx <= 0f) return
            if (layout.heightPx == skyGradientHeight &&
                gradientEndY == skyGradientEndY &&
                skyGradientBackgroundAsset == activeBackgroundAsset &&
                skyGradient != null
            ) return
            val bitmap = backgroundBitmap ?: return
            if (isCustomBackground) {
                skyGradient = null
                skyGradientHeight = layout.heightPx
                skyGradientEndY = 0f
                skyGradientBackgroundAsset = activeBackgroundAsset
                return
            }
            val skyArtTop = backgroundArtTop(bitmap)
            val topColor = bitmap.getPixel(bitmap.width / 2, 0)
            val lowerSkyColor = bitmap.getPixel(bitmap.width / 2, skyArtTop)
            skyGradient = LinearGradient(
                0f,
                0f,
                0f,
                gradientEndY,
                topColor,
                lowerSkyColor,
                Shader.TileMode.CLAMP
            )
            skyGradientHeight = layout.heightPx
            skyGradientEndY = gradientEndY
            skyGradientBackgroundAsset = activeBackgroundAsset
        }

        private fun createOpenGlFrame(
            layout: ResponsiveSceneLayout,
            elapsedMs: Long
        ): OpenGlFrame {
            val width = layout.widthPx
            val height = layout.heightPx
            val backgroundRects = ArrayList<OpenGlColorRect>(2)
            val backgroundQuads = ArrayList<OpenGlTextureQuad>(4)
            val ponyQuads = ArrayList<OpenGlTextureQuad>(ponySlots.size)
            var skyGradient: OpenGlGradient? = null

            val bitmap = backgroundBitmap
            if (bitmap != null && bitmap.width > 0 && bitmap.height > 0) {
                if (isCustomBackground) {
                    backgroundRects.add(
                        OpenGlColorRect(
                            OpenGlRect(0f, 0f, width, height),
                            customBackgroundFillColor
                        )
                    )
                    val fitMode = customBackgroundFitMode
                    val widthScale = width / bitmap.width.toFloat()
                    val heightScale = height / bitmap.height.toFloat()
                    val isContain = fitMode == WallpaperPrefs.CUSTOM_BACKGROUND_FIT_CONTAIN
                    val baseScale = if (isContain) {
                        minOf(widthScale, heightScale)
                    } else {
                        max(widthScale, heightScale) * CUSTOM_BACKGROUND_PAN_OVERSCAN
                    }
                    val scale = baseScale * (backgroundSizePercent / 100f)
                    val drawWidth = bitmap.width * scale
                    val drawHeight = bitmap.height * scale
                    val minLeft = minOf(0f, width - drawWidth)
                    val maxLeft = max(0f, width - drawWidth)
                    val minTop = minOf(0f, height - drawHeight)
                    val maxTop = max(0f, height - drawHeight)
                    val speedPxPerSecond =
                        scrollSpeedDpPerSecond * layout.density * CUSTOM_BACKGROUND_PAN_SPEED_FACTOR
                    val autoPanX = pingPongOffset(elapsedMs, maxLeft - minLeft, speedPxPerSecond)
                    val autoPanY = pingPongOffset(
                        elapsedMs,
                        maxTop - minTop,
                        speedPxPerSecond * 0.65f
                    )
                    val launcherPageShift = if (launcherOffsetEnabled) {
                        (launcherOffsetX - 0.5f) * width * HOME_PAGE_PARALLAX_FRACTION
                    } else {
                        0f
                    }
                    val left = (minLeft + autoPanX + launcherPageShift).coerceIn(minLeft, maxLeft)
                    val top = (minTop + autoPanY).coerceIn(minTop, maxTop)
                    backgroundQuads.add(
                        OpenGlTextureQuad(
                            bitmap = bitmap,
                            sourceLeft = 0f,
                            sourceTop = 0f,
                            sourceRight = bitmap.width.toFloat(),
                            sourceBottom = bitmap.height.toFloat(),
                            rect = OpenGlRect(left, top, left + drawWidth, top + drawHeight),
                            nearest = false
                        )
                    )
                } else {
                    val panoramaCandidate = ensurePanoramaCache(bitmap, layout)
                    val maxTextureSize = openGlRenderer.maximumTextureSize
                    val panorama = panoramaCandidate?.takeIf {
                        it.width <= maxTextureSize && it.height <= maxTextureSize
                    }
                    if (panoramaCandidate != null && panorama == null &&
                        !openGlPanoramaFallbackLogged
                    ) {
                        Log.w(
                            TAG,
                            "OpenGL panorama pair ${panoramaCandidate.width}x${panoramaCandidate.height} " +
                                "exceeds max texture size ${maxTextureSize}; using source bitmap tiles"
                        )
                        openGlPanoramaFallbackLogged = true
                    }
                    val visibleBottom = backgroundVisibleBottomPx.coerceIn(1, bitmap.height)
                    val artTop = backgroundArtTop(bitmap)
                    val artHeight = (visibleBottom - artTop).coerceAtLeast(1)
                    val targetArtHeight = layout.backgroundArtHeightPx
                    val fallbackScale = targetArtHeight / artHeight.toFloat()
                    val tileWidth = panorama?.let { it.width / 2f } ?: bitmap.width * fallbackScale
                    val tileHeight = panorama?.height?.toFloat() ?: targetArtHeight
                    val top = layout.groundY - tileHeight
                    val baseColor = bitmap.getPixel(bitmap.width / 2, 0)
                    if (panorama == null || panorama.hasAlpha()) {
                        backgroundRects.add(
                            OpenGlColorRect(
                                OpenGlRect(
                                    0f,
                                    top.coerceAtLeast(0f),
                                    width,
                                    layout.groundY
                                ),
                                baseColor
                            )
                        )
                    }
                    val skyTopColor = bitmap.getPixel(bitmap.width / 2, 0)
                    val skyBottomColor = bitmap.getPixel(bitmap.width / 2, artTop)
                    val gradientBottom = top.coerceAtLeast(1f).coerceAtMost(height)
                    skyGradient = OpenGlGradient(
                        OpenGlRect(0f, 0f, width, gradientBottom),
                        skyTopColor,
                        skyBottomColor
                    )

                    val launcherPageShift = if (launcherOffsetEnabled) {
                        (launcherOffsetX - 0.5f) * width * HOME_PAGE_PARALLAX_FRACTION
                    } else {
                        0f
                    }
                    val scrollSpeed = scrollSpeedDpPerSecond * layout.density
                    val rawOffset = elapsedMs / 1000f * scrollSpeed + launcherPageShift
                    val loopWidth = if (panorama != null) {
                        panorama.width.toFloat()
                    } else {
                        tileWidth * 2f
                    }
                    val rawLoopOffset = rawOffset % loopWidth
                    val offset = if (rawLoopOffset < 0f) rawLoopOffset + loopWidth else rawLoopOffset

                    if (panorama != null) {
                        val pairWidth = panorama.width.toFloat()
                        // Match Canvas: as the offset grows, the panorama source at the
                        // left edge moves backwards through the mirrored pair. Start with
                        // the preceding copy so the viewport remains covered without a seam.
                        var destinationLeft = if (offset > 0f) offset - pairWidth else 0f
                        while (destinationLeft < width) {
                            backgroundQuads.add(
                                OpenGlTextureQuad(
                                    bitmap = panorama,
                                    sourceLeft = 0f,
                                    sourceTop = 0f,
                                    sourceRight = panorama.width.toFloat(),
                                    sourceBottom = panorama.height.toFloat(),
                                    rect = OpenGlRect(
                                        destinationLeft,
                                        top,
                                        destinationLeft + pairWidth,
                                        layout.groundY
                                    ),
                                    nearest = false
                                )
                            )
                            destinationLeft += pairWidth
                        }
                    } else {
                        val sourceLeft = 0f
                        val sourceTop = artTop.toFloat()
                        val sourceRight = bitmap.width.toFloat()
                        val sourceBottom = visibleBottom.toFloat()
                        val verticalOverlap = max(3f * layout.density, 2f)
                        val fallbackOverlap = SEAM_OVERLAP_DP * layout.density
                        val firstTile = floor(-offset / tileWidth).toInt()
                        val lastTile = kotlin.math.ceil((width - offset) / tileWidth).toInt() - 1
                        for (tileIndex in firstTile..lastTile) {
                            val tileLeft = tileIndex * tileWidth + offset
                            backgroundQuads.add(
                                OpenGlTextureQuad(
                                    bitmap = bitmap,
                                    sourceLeft = sourceLeft,
                                    sourceTop = sourceTop,
                                    sourceRight = sourceRight,
                                    sourceBottom = sourceBottom,
                                    rect = OpenGlRect(
                                        tileLeft - fallbackOverlap,
                                        top - verticalOverlap,
                                        tileLeft + tileWidth + fallbackOverlap,
                                        layout.groundY + verticalOverlap
                                    ),
                                    nearest = false,
                                    mirrorX = tileIndex % 2 != 0
                                )
                            )
                        }
                    }
                }
            } else {
                backgroundRects.add(
                    OpenGlColorRect(
                        OpenGlRect(0f, 0f, width, height),
                        Color.rgb(112, 137, 190)
                    )
                )
            }

            val density = layout.density
            val remainingHeight = (height - layout.groundY).coerceAtLeast(0f)
            val launcherPageShift = if (launcherOffsetEnabled) {
                (launcherOffsetX - 0.5f) * width * HOME_PAGE_PARALLAX_FRACTION
            } else {
                0f
            }
            val snowLayers = listOf(
                OpenGlSnowLayer(
                    baseOffset = remainingHeight * 0.105f,
                    amplitude = remainingHeight * 0.050f,
                    period = max(width * 0.92f, 180f * density),
                    travel = elapsedMs / 1000f * scrollSpeedDpPerSecond * density * 0.13f +
                        launcherPageShift * 0.13f,
                    phase = 0.35f,
                    fillColor = snowFarPaint.color,
                    highlightColor = snowFarHighlightPaint.color
                ),
                OpenGlSnowLayer(
                    baseOffset = remainingHeight * 0.405f,
                    amplitude = remainingHeight * 0.090f,
                    period = max(width * 0.70f, 180f * density),
                    travel = elapsedMs / 1000f * scrollSpeedDpPerSecond * density * 0.29f +
                        launcherPageShift * 0.29f,
                    phase = 2.15f,
                    fillColor = snowMiddlePaint.color,
                    highlightColor = snowMiddleHighlightPaint.color
                ),
                OpenGlSnowLayer(
                    baseOffset = remainingHeight * 0.735f,
                    amplitude = remainingHeight * 0.105f,
                    period = max(width * 0.52f, 180f * density),
                    travel = elapsedMs / 1000f * scrollSpeedDpPerSecond * density * 0.47f +
                        launcherPageShift * 0.47f,
                    phase = 4.05f,
                    fillColor = snowFrontPaint.color,
                    highlightColor = snowFrontHighlightPaint.color
                )
            )

            val animatedElapsedMs = (
                elapsedMs.toDouble() * ponyAnimationSpeedPercent.toDouble() / 100.0
            ).toLong()
            for (slot in ponySlots) {
                val sprite = slot.sprite
                val time = ((animatedElapsedMs + slot.phaseOffsetMs) % sprite.durationMs)
                    .toInt()
                val frameSheet = sprite.frameSheet
                val textureBitmap: Bitmap
                val sourceLeft: Float
                if (frameSheet != null) {
                    val frameIndex = sprite.frameIndexAt(time)
                    sourceLeft = (frameIndex * sprite.width).toFloat()
                    textureBitmap = frameSheet
                } else {
                    val movie = sprite.movie ?: continue
                    val fallbackBitmap = sprite.fallbackFrameBitmap ?: continue
                    val fallbackCanvas = sprite.fallbackFrameCanvas ?: continue
                    movie.setTime(time)
                    fallbackBitmap.eraseColor(Color.TRANSPARENT)
                    movie.draw(fallbackCanvas, 0f, 0f, nativeGifPaint)
                    sourceLeft = 0f
                    textureBitmap = fallbackBitmap
                }
                val destination = slot.destinationRect
                ponyQuads.add(
                    OpenGlTextureQuad(
                        bitmap = textureBitmap,
                        sourceLeft = sourceLeft,
                        sourceTop = 0f,
                        sourceRight = sourceLeft + sprite.width,
                        sourceBottom = sprite.height.toFloat(),
                        rect = OpenGlRect(
                            destination.left.toFloat(),
                            destination.top.toFloat(),
                            destination.right.toFloat(),
                            destination.bottom.toFloat()
                        ),
                        nearest = true
                    )
                )
            }

            val particles = buildOpenGlParticles(elapsedMs, density)
            return OpenGlFrame(
                width = width.roundToInt().coerceAtLeast(1),
                height = height.roundToInt().coerceAtLeast(1),
                backgroundRects = backgroundRects,
                skyGradient = skyGradient,
                backgroundQuads = backgroundQuads,
                snowBaseRect = OpenGlRect(0f, layout.groundY, width, height),
                snowBaseColor = snowBasePaint.color,
                snowStepPx = max(12f * density, 1f),
                snowLayers = snowLayers,
                ponyQuads = ponyQuads,
                particles = particles
            )
        }

        private fun buildOpenGlParticles(
            elapsedMs: Long,
            density: Float
        ): List<OpenGlParticle> {
            if (fireworkBursts.isEmpty()) return emptyList()
            val result = ArrayList<OpenGlParticle>(MAX_ACTIVE_FIREWORKS * MAX_FIREWORK_PARTICLES)
            var burstIndex = fireworkBursts.lastIndex
            while (burstIndex >= 0) {
                val burst = fireworkBursts[burstIndex]
                val ageMs = elapsedMs - burst.startedAtMs
                if (ageMs < 0L || ageMs >= burst.lifetimeMs) {
                    fireworkBursts.removeAt(burstIndex)
                    burstIndex--
                    continue
                }
                val progress = ageMs.toFloat() / burst.lifetimeMs.toFloat()
                val seconds = ageMs / 1000f
                val fade = (1f - progress) * (1f - progress)
                val gravity = FIREWORK_GRAVITY_DP_PER_SECOND2 * density * burst.gravityScale
                for (particle in burst.particles) {
                    val x = burst.centerX + particle.velocityX * seconds
                    val y = burst.centerY + particle.velocityY * seconds +
                        0.5f * gravity * seconds * seconds
                    result.add(
                        OpenGlParticle(
                            x = x,
                            y = y,
                            radius = particle.radiusPx * (1f - progress * 0.35f),
                            color = particle.color,
                            alpha = fade
                        )
                    )
                }
                burstIndex--
            }
            return result
        }

        private fun drawFrame() {
            if (!surfaceReady) return
            if (!openGlFailed) {
                val layout = sceneLayout
                if (layout != null) {
                    val elapsedMs = SystemClock.elapsedRealtime() - animationStartTime
                    openGlRenderer.submitFrame(createOpenGlFrame(layout, elapsedMs))
                    return
                }
            }

            val lockStartedNs = SystemClock.elapsedRealtimeNanos()
            val canvas = try {
                if (preferHardwareCanvas) {
                    try {
                        // Hardware-accelerated drawing moves bitmap/path work off the CPU
                        // rasterizer on devices where the wallpaper surface supports it.
                        surfaceHolder.lockHardwareCanvas()
                    } catch (hardwareError: RuntimeException) {
                        preferHardwareCanvas = false
                        if (!hardwareCanvasWarningLogged) {
                            Log.w(TAG, "Hardware canvas unavailable; using software canvas", hardwareError)
                            hardwareCanvasWarningLogged = true
                        }
                        surfaceHolder.lockCanvas()
                    }
                } else {
                    surfaceHolder.lockCanvas()
                }
            } catch (error: RuntimeException) {
                Log.e(TAG, "lockCanvas failed", error)
                null
            } ?: return
            val lockFinishedNs = SystemClock.elapsedRealtimeNanos()
            val lockWaitMs = (lockFinishedNs - lockStartedNs) / 1_000_000f

            var sceneDrawMs = 0f
            var postMs = 0f
            try {
                val drawStartedNs = SystemClock.elapsedRealtimeNanos()
                try {
                    val elapsedMs = SystemClock.elapsedRealtime() - animationStartTime
                    var layout = sceneLayout
                    if (layout == null ||
                        layout.widthPx != canvas.width.toFloat() ||
                        layout.heightPx != canvas.height.toFloat()
                    ) {
                        layout = calculateSceneLayout(canvas.width.toFloat(), canvas.height.toFloat())
                        if (layout != null) {
                            sceneLayout = layout
                            rebuildPonySlots(layout, forceDifferentSelection = false)
                        }
                    }
                    if (layout != null) {
                        ensureSkyGradient(layout)
                        drawScene(canvas, elapsedMs, layout)
                    }
                } finally {
                    sceneDrawMs = (SystemClock.elapsedRealtimeNanos() - drawStartedNs) / 1_000_000f
                }
            } finally {
                val postStartedNs = SystemClock.elapsedRealtimeNanos()
                try {
                    surfaceHolder.unlockCanvasAndPost(canvas)
                } catch (error: RuntimeException) {
                    Log.e(TAG, "unlockCanvas failed", error)
                } finally {
                    postMs = (SystemClock.elapsedRealtimeNanos() - postStartedNs) / 1_000_000f
                    recordPerformanceSample(
                        lockWaitMs,
                        sceneDrawMs,
                        postMs,
                        if (canvas.isHardwareAccelerated) "Аппаратный Canvas" else "Программный Canvas"
                    )
                }
            }
        }

        private fun recordPerformanceSample(
            lockWaitMs: Float,
            sceneDrawMs: Float,
            postMs: Float,
            rendererMode: String
        ) {
            val now = SystemClock.uptimeMillis()
            if (perfWindowStartUptimeMs == 0L) perfWindowStartUptimeMs = now

            perfFrameCount += 1
            perfLockWaitTotalMs += lockWaitMs
            perfSceneDrawTotalMs += sceneDrawMs
            perfPostTotalMs += postMs
            perfRenderTimeTotalMs += lockWaitMs + sceneDrawMs + postMs
            perfBackgroundDrawTotalMs += lastBackgroundDrawMs
            perfSkyDrawTotalMs += lastSkyDrawMs
            perfPanoramaDrawTotalMs += lastPanoramaDrawMs
            perfBackgroundSetupTotalMs += lastBackgroundSetupMs
            perfSnowDrawTotalMs += lastSnowDrawMs
            perfPonyDrawTotalMs += lastPonyDrawMs
            perfFireworksDrawTotalMs += lastFireworksDrawMs

            val elapsedWindowMs = now - perfWindowStartUptimeMs
            if (elapsedWindowMs >= 1000L && perfFrameCount > 0) {
                val fps = perfFrameCount * 1000f / elapsedWindowMs.toFloat()
                val averageRenderMs = perfRenderTimeTotalMs / perfFrameCount.toFloat()
                val averageLockMs = perfLockWaitTotalMs / perfFrameCount.toFloat()
                val averageSceneMs = perfSceneDrawTotalMs / perfFrameCount.toFloat()
                val averagePostMs = perfPostTotalMs / perfFrameCount.toFloat()
                val averageBackgroundMs = perfBackgroundDrawTotalMs / perfFrameCount.toFloat()
                val averageSkyMs = perfSkyDrawTotalMs / perfFrameCount.toFloat()
                val averagePanoramaMs = perfPanoramaDrawTotalMs / perfFrameCount.toFloat()
                val averageBackgroundSetupMs = perfBackgroundSetupTotalMs / perfFrameCount.toFloat()
                val averageSnowMs = perfSnowDrawTotalMs / perfFrameCount.toFloat()
                val averagePoniesMs = perfPonyDrawTotalMs / perfFrameCount.toFloat()
                val averageFireworksMs = perfFireworksDrawTotalMs / perfFrameCount.toFloat()

                Log.i(
                    TAG,
                    "DIAG scene-parts avg ms: background=$averageBackgroundMs " +
                        "sky=$averageSkyMs panorama=$averagePanoramaMs setup=$averageBackgroundSetupMs " +
                        "snow=$averageSnowMs ponies=$averagePoniesMs effects=$averageFireworksMs"
                )

                runtimeStatsPreferences.edit()
                    .putFloat(WallpaperPrefs.KEY_DEBUG_FPS, fps)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_RENDER_MS, averageRenderMs)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_LOCK_MS, averageLockMs)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_SCENE_MS, averageSceneMs)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_POST_MS, averagePostMs)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_BACKGROUND_MS, averageBackgroundMs)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_SKY_MS, averageSkyMs)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_PANORAMA_MS, averagePanoramaMs)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_BACKGROUND_SETUP_MS, averageBackgroundSetupMs)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_SNOW_MS, averageSnowMs)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_PONIES_MS, averagePoniesMs)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_FIREWORKS_MS, averageFireworksMs)
                    .putString(
                        WallpaperPrefs.KEY_DEBUG_CANVAS_MODE,
                        rendererMode
                    )
                    .putLong(WallpaperPrefs.KEY_DEBUG_DROPPED_FRAMES, perfDroppedFrameCount)
                    .putLong(WallpaperPrefs.KEY_DEBUG_STATS_UPDATED_AT, now)
                    .putInt(WallpaperPrefs.KEY_DEBUG_ACTIVE_PONIES, ponySlots.size)
                    .putString(
                        WallpaperPrefs.KEY_DEBUG_MODE,
                        if (isPreview) "Предпросмотр" else "Рабочий стол"
                    )
                    .putFloat(WallpaperPrefs.KEY_DEBUG_REFRESH_RATE_HZ, targetRefreshRateHz)
                    .apply()

                this@PonyWallpaperService.sendBroadcast(
                    Intent(WallpaperPrefs.ACTION_PERFORMANCE_STATS_CHANGED)
                        .setPackage(this@PonyWallpaperService.packageName)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_FPS, fps)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_AVG_RENDER_MS, averageRenderMs)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_AVG_LOCK_MS, averageLockMs)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_AVG_SCENE_MS, averageSceneMs)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_AVG_POST_MS, averagePostMs)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_AVG_BACKGROUND_MS, averageBackgroundMs)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_AVG_SKY_MS, averageSkyMs)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_AVG_PANORAMA_MS, averagePanoramaMs)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_AVG_BACKGROUND_SETUP_MS, averageBackgroundSetupMs)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_AVG_SNOW_MS, averageSnowMs)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_AVG_PONIES_MS, averagePoniesMs)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_AVG_FIREWORKS_MS, averageFireworksMs)
                        .putExtra(
                            WallpaperPrefs.KEY_DEBUG_CANVAS_MODE,
                            rendererMode
                        )
                        .putExtra(WallpaperPrefs.KEY_DEBUG_DROPPED_FRAMES, perfDroppedFrameCount)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_STATS_UPDATED_AT, now)
                        .putExtra(WallpaperPrefs.KEY_DEBUG_ACTIVE_PONIES, ponySlots.size)
                        .putExtra(
                            WallpaperPrefs.KEY_DEBUG_MODE,
                            if (isPreview) "Предпросмотр" else "Рабочий стол"
                        )
                        .putExtra(WallpaperPrefs.KEY_DEBUG_REFRESH_RATE_HZ, targetRefreshRateHz)
                )

                perfWindowStartUptimeMs = now
                perfFrameCount = 0
                perfRenderTimeTotalMs = 0f
                perfBackgroundDrawTotalMs = 0f
                perfSkyDrawTotalMs = 0f
                perfPanoramaDrawTotalMs = 0f
                perfBackgroundSetupTotalMs = 0f
                perfSnowDrawTotalMs = 0f
                perfPonyDrawTotalMs = 0f
                perfFireworksDrawTotalMs = 0f
                perfLockWaitTotalMs = 0f
                perfSceneDrawTotalMs = 0f
                perfPostTotalMs = 0f
                perfDroppedFrameCount = 0L
            }
        }

        private fun drawScene(canvas: Canvas, elapsedMs: Long, layout: ResponsiveSceneLayout) {
            val width = canvas.width.toFloat()
            val height = canvas.height.toFloat()
            if (width <= 0f || height <= 0f) return

            lastBackgroundDrawMs = 0f
            lastSkyDrawMs = 0f
            lastPanoramaDrawMs = 0f
            lastBackgroundSetupMs = 0f
            lastSnowDrawMs = 0f
            lastPonyDrawMs = 0f
            lastFireworksDrawMs = 0f
            val backgroundStartedNs = SystemClock.elapsedRealtimeNanos()

            val bitmap = backgroundBitmap
            val groundY = layout.groundY
            val launcherPageShift = if (launcherOffsetEnabled) {
                (launcherOffsetX - 0.5f) * width * HOME_PAGE_PARALLAX_FRACTION
            } else {
                0f
            }

            if (bitmap != null && bitmap.width > 0 && bitmap.height > 0 && isCustomBackground) {
                drawCustomBackground(
                    canvas = canvas,
                    bitmap = bitmap,
                    surfaceWidth = width,
                    surfaceHeight = height,
                    elapsedMs = elapsedMs,
                    launcherPageShift = launcherPageShift,
                    density = layout.density
                )
            } else if (bitmap != null && bitmap.width > 0 && bitmap.height > 0) {
                // Prepare the cropped/scaled panorama once, then use 1:1 bitmap blits.
                val panorama = ensurePanoramaCache(bitmap, layout)
                val visibleBottom = backgroundVisibleBottomPx.coerceIn(1, bitmap.height)
                val artTop = backgroundArtTop(bitmap)
                val artHeight = (visibleBottom - artTop).coerceAtLeast(1)
                val sourceRect = Rect(0, artTop, bitmap.width, visibleBottom)

                val targetArtHeight = layout.backgroundArtHeightPx
                val fallbackScale = targetArtHeight / artHeight.toFloat()
                // Pair cache stores one normal tile followed by its mirrored copy.
                val tileWidth = panorama?.let { it.width / 2f } ?: bitmap.width * fallbackScale
                val tileHeight = panorama?.height?.toFloat() ?: targetArtHeight
                val top = groundY - tileHeight
                val verticalOverlap = if (panorama == null) max(3f * layout.density, 2f) else 0f

                val skyStartedNs = SystemClock.elapsedRealtimeNanos()
                val skyColorAtTop = bitmap.getPixel(bitmap.width / 2, 0)
                if (panorama == null || panorama.hasAlpha()) {
                    panoramaBasePaint.color = skyColorAtTop
                    canvas.drawRect(0f, top.coerceAtLeast(0f), width, groundY, panoramaBasePaint)
                }
                skyPaint.shader = skyGradient
                canvas.drawRect(0f, 0f, width, top.coerceAtLeast(0f), skyPaint)
                skyPaint.shader = null
                lastSkyDrawMs =
                    (SystemClock.elapsedRealtimeNanos() - skyStartedNs) / 1_000_000f

                val scrollSpeed = scrollSpeedDpPerSecond * layout.density
                val rawOffset = (elapsedMs / 1000f) * scrollSpeed + launcherPageShift
                val loopWidth = if (panorama != null) panorama.width.toFloat() else tileWidth * 2f
                val offset = ((rawOffset % loopWidth) + loopWidth) % loopWidth

                val panoramaStartedNs = SystemClock.elapsedRealtimeNanos()
                if (panorama != null) {
                    // Draw only the portion of the mirrored pair visible in the viewport.
                    // This avoids per-frame Canvas mirror transforms and avoids submitting
                    // the off-screen half of the oversized cache bitmap.
                    val pairWidth = panorama.width
                    val pairHeight = panorama.height
                    val sourceStart = if (offset == 0f) 0f else loopWidth - offset
                    val sourceStartInt = kotlin.math.floor(sourceStart).toInt().coerceIn(0, pairWidth - 1)
                    val subPixelOffset = sourceStart - sourceStartInt
                    val firstSourceWidth = pairWidth - sourceStartInt

                    panoramaPairSourceRect.set(sourceStartInt, 0, pairWidth, pairHeight)
                    panoramaPairDestinationRect.set(
                        -subPixelOffset,
                        top,
                        firstSourceWidth.toFloat() - subPixelOffset,
                        groundY
                    )
                    canvas.drawBitmap(
                        panorama,
                        panoramaPairSourceRect,
                        panoramaPairDestinationRect,
                        panoramaBlitPaint
                    )

                    var destinationLeft = firstSourceWidth.toFloat() - subPixelOffset
                    while (destinationLeft < width) {
                        val remainingVisibleWidth = width - destinationLeft
                        val sourceWidth = kotlin.math.ceil(remainingVisibleWidth.toDouble())
                            .toInt()
                            .coerceIn(1, pairWidth)
                        panoramaPairSourceRect.set(0, 0, sourceWidth, pairHeight)
                        panoramaPairDestinationRect.set(
                            destinationLeft,
                            top,
                            destinationLeft + sourceWidth,
                            groundY
                        )
                        canvas.drawBitmap(
                            panorama,
                            panoramaPairSourceRect,
                            panoramaPairDestinationRect,
                            panoramaBlitPaint
                        )
                        destinationLeft += sourceWidth
                    }
                } else {
                    // Direct renderer fallback keeps its established overlap and mirroring.
                    val fallbackOverlap = SEAM_OVERLAP_DP * resources.displayMetrics.density
                    val firstTile = floor(-offset / tileWidth).toInt()
                    val lastTile = kotlin.math.ceil((width - offset) / tileWidth).toInt() - 1
                    for (tileIndex in firstTile..lastTile) {
                        val tileLeft = tileIndex * tileWidth + offset
                        val saveCount = if (tileIndex % 2 != 0) canvas.save() else -1
                        if (tileIndex % 2 != 0) {
                            canvas.scale(-1f, 1f, tileLeft + tileWidth / 2f, 0f)
                        }
                        val destination = RectF(
                            tileLeft - fallbackOverlap,
                            top - verticalOverlap,
                            tileLeft + tileWidth + fallbackOverlap,
                            groundY + verticalOverlap
                        )
                        canvas.drawBitmap(bitmap, sourceRect, destination, backgroundPaint)
                        if (saveCount >= 0) canvas.restoreToCount(saveCount)
                    }
                }
                lastPanoramaDrawMs =
                    (SystemClock.elapsedRealtimeNanos() - panoramaStartedNs) / 1_000_000f
            } else {
                canvas.drawColor(Color.rgb(112, 137, 190))
            }

            lastBackgroundDrawMs =
                (SystemClock.elapsedRealtimeNanos() - backgroundStartedNs) / 1_000_000f
            lastBackgroundSetupMs =
                (lastBackgroundDrawMs - lastSkyDrawMs - lastPanoramaDrawMs).coerceAtLeast(0f)
            val snowStartedNs = SystemClock.elapsedRealtimeNanos()

            // Fill the otherwise empty lower part of the screen with a snow field
            // and three smooth vector ridges. Each ridge has its own slower speed,
            // creating a subtle parallax effect beneath the fixed pony baseline.
            drawSnowdrifts(canvas, width, height, groundY, elapsedMs, layout, launcherPageShift)

            lastSnowDrawMs =
                (SystemClock.elapsedRealtimeNanos() - snowStartedNs) / 1_000_000f
            val poniesStartedNs = SystemClock.elapsedRealtimeNanos()

            // Cached sprites render by cropping one predecoded frame from a PNG strip.
            // GIFs added without a cache use the Movie fallback, so the folder remains
            // backwards-compatible even before the cache generator is run again.
            for (slot in ponySlots) {
                val sprite = slot.sprite
                val animatedElapsedMs = (
                    elapsedMs.toDouble() * ponyAnimationSpeedPercent.toDouble() / 100.0
                ).toLong()
                val time = ((animatedElapsedMs + slot.phaseOffsetMs) % sprite.durationMs).toInt()
                val frameSheet = sprite.frameSheet

                if (frameSheet != null) {
                    val frameIndex = sprite.frameIndexAt(time)
                    val sourceLeft = frameIndex * sprite.width
                    slot.sourceRect.set(sourceLeft, 0, sourceLeft + sprite.width, sprite.height)
                    canvas.drawBitmap(
                        frameSheet,
                        slot.sourceRect,
                        slot.destinationRect,
                        pixelArtPaint
                    )
                } else {
                    val movie = sprite.movie ?: continue
                    val frameBitmap = sprite.fallbackFrameBitmap ?: continue
                    val frameCanvas = sprite.fallbackFrameCanvas ?: continue
                    movie.setTime(time)
                    frameBitmap.eraseColor(Color.TRANSPARENT)
                    movie.draw(frameCanvas, 0f, 0f, nativeGifPaint)
                    canvas.drawBitmap(
                        frameBitmap,
                        null,
                        slot.destinationRect,
                        pixelArtPaint
                    )
                }
            }

            lastPonyDrawMs =
                (SystemClock.elapsedRealtimeNanos() - poniesStartedNs) / 1_000_000f
            val fireworksStartedNs = SystemClock.elapsedRealtimeNanos()
            drawFireworks(canvas, elapsedMs, layout.density)
            lastFireworksDrawMs =
                (SystemClock.elapsedRealtimeNanos() - fireworksStartedNs) / 1_000_000f
        }

        private fun ensurePanoramaCache(
            bitmap: Bitmap,
            layout: ResponsiveSceneLayout
        ): Bitmap? {
            val visibleBottom = backgroundVisibleBottomPx.coerceIn(1, bitmap.height)
            val artTop = backgroundArtTop(bitmap)
            val artHeight = (visibleBottom - artTop).coerceAtLeast(1)
            val targetHeight = layout.backgroundArtHeightPx.roundToInt().coerceAtLeast(1)
            val targetWidth = (bitmap.width * (targetHeight / artHeight.toFloat()))
                .roundToInt()
                .coerceAtLeast(1)

            if (panoramaCacheSource === bitmap &&
                panoramaCacheWidth == targetWidth &&
                panoramaCacheHeight == targetHeight
            ) {
                return if (panoramaCacheUnavailable) null else panoramaCacheBitmap
            }

            releasePanoramaCache()
            panoramaCacheSource = bitmap
            panoramaCacheWidth = targetWidth
            panoramaCacheHeight = targetHeight

            val pairWidth = targetWidth.toLong() * 2L
            val pairPixelCount = pairWidth * targetHeight.toLong()
            if (pairWidth > Int.MAX_VALUE || pairPixelCount > MAX_PANORAMA_PAIR_CACHE_PIXELS) {
                panoramaCacheUnavailable = true
                Log.w(
                    TAG,
                    "Viewport panorama pair skipped: ${pairWidth}x${targetHeight} exceeds cache limit"
                )
                return null
            }

            val startedNs = SystemClock.elapsedRealtimeNanos()
            return try {
                val baseColor = bitmap.getPixel(bitmap.width / 2, 0)
                val flattenToOpaque = Color.alpha(baseColor) == 255
                val prepared = Bitmap.createBitmap(
                    pairWidth.toInt(),
                    targetHeight,
                    Bitmap.Config.ARGB_8888
                ).apply { density = Bitmap.DENSITY_NONE }
                val pairCanvas = Canvas(prepared)
                if (flattenToOpaque) {
                    pairCanvas.drawColor(baseColor)
                }

                val sourceRect = Rect(0, artTop, bitmap.width, visibleBottom)
                pairCanvas.drawBitmap(
                    bitmap,
                    sourceRect,
                    Rect(0, 0, targetWidth, targetHeight),
                    backgroundPaint
                )

                val mirrorSave = pairCanvas.save()
                pairCanvas.scale(-1f, 1f, targetWidth * 1.5f, 0f)
                pairCanvas.drawBitmap(
                    bitmap,
                    sourceRect,
                    Rect(targetWidth, 0, targetWidth * 2, targetHeight),
                    backgroundPaint
                )
                pairCanvas.restoreToCount(mirrorSave)

                if (flattenToOpaque) {
                    prepared.setHasAlpha(false)
                }
                panoramaCacheBitmap = prepared
                Log.i(
                    TAG,
                    "Viewport panorama pair ready: ${pairWidth}x${targetHeight}, " +
                        "config=ARGB_8888, opaque=${flattenToOpaque}, prepared in " +
                        "${(SystemClock.elapsedRealtimeNanos() - startedNs) / 1_000_000f} ms"
                )
                prepared
            } catch (error: RuntimeException) {
                Log.w(TAG, "Viewport panorama pair creation failed; using direct rendering", error)
                panoramaCacheUnavailable = true
                null
            } catch (error: OutOfMemoryError) {
                Log.w(TAG, "Not enough memory for viewport panorama pair; using direct rendering", error)
                panoramaCacheUnavailable = true
                null
            }
        }

        private fun releasePanoramaCache() {
            panoramaCacheBitmap?.let { if (!it.isRecycled) it.recycle() }
            panoramaCacheBitmap = null
            panoramaCacheSource = null
            panoramaCacheWidth = 0
            panoramaCacheHeight = 0
            panoramaCacheUnavailable = false
        }
        private fun averageCornerColor(bitmap: Bitmap): Int {
            val topLeft = bitmap.getPixel(0, 0)
            val topRight = bitmap.getPixel(bitmap.width - 1, 0)
            val bottomLeft = bitmap.getPixel(0, bitmap.height - 1)
            val bottomRight = bitmap.getPixel(bitmap.width - 1, bitmap.height - 1)
            val red = (Color.red(topLeft) + Color.red(topRight) +
                Color.red(bottomLeft) + Color.red(bottomRight)) / 4
            val green = (Color.green(topLeft) + Color.green(topRight) +
                Color.green(bottomLeft) + Color.green(bottomRight)) / 4
            val blue = (Color.blue(topLeft) + Color.blue(topRight) +
                Color.blue(bottomLeft) + Color.blue(bottomRight)) / 4
            return Color.rgb(red, green, blue)
        }

        private fun drawCustomBackground(
            canvas: Canvas,
            bitmap: Bitmap,
            surfaceWidth: Float,
            surfaceHeight: Float,
            elapsedMs: Long,
            launcherPageShift: Float,
            density: Float
        ) {
            val fitMode = customBackgroundFitMode
            val widthScale = surfaceWidth / bitmap.width.toFloat()
            val heightScale = surfaceHeight / bitmap.height.toFloat()
            val isContain = fitMode == WallpaperPrefs.CUSTOM_BACKGROUND_FIT_CONTAIN
            val baseScale = if (isContain) {
                minOf(widthScale, heightScale)
            } else {
                // A little overscan gives a cover-fitted photo room to drift without
                // exposing empty edges during the automatic pan.
                max(widthScale, heightScale) * CUSTOM_BACKGROUND_PAN_OVERSCAN
            }
            val scale = baseScale * (backgroundSizePercent / 100f)
            val drawWidth = bitmap.width * scale
            val drawHeight = bitmap.height * scale

            // Move the photo slowly between its available bounds. When the bitmap is
            // smaller than the surface (for example, in "fit whole image" mode), it
            // travels through the available letterbox space; when larger, it pans
            // inside the clipped surface. Both cases keep the full canvas covered by
            // the sampled background color and never reveal transparent gaps.
            val minLeft = minOf(0f, surfaceWidth - drawWidth)
            val maxLeft = max(0f, surfaceWidth - drawWidth)
            val minTop = minOf(0f, surfaceHeight - drawHeight)
            val maxTop = max(0f, surfaceHeight - drawHeight)
            val speedPxPerSecond = scrollSpeedDpPerSecond * density * CUSTOM_BACKGROUND_PAN_SPEED_FACTOR
            val horizontalTravel = maxLeft - minLeft
            val verticalTravel = maxTop - minTop
            val autoPanX = pingPongOffset(elapsedMs, horizontalTravel, speedPxPerSecond)
            val autoPanY = pingPongOffset(elapsedMs, verticalTravel, speedPxPerSecond * 0.65f)
            val left = (minLeft + autoPanX + launcherPageShift).coerceIn(minLeft, maxLeft)
            val top = (minTop + autoPanY).coerceIn(minTop, maxTop)

            // In "fit whole image" mode, fill any letterbox area with a sampled
            // color from the photo rather than leaving black bars. The photo itself
            // is clipped to the wallpaper bounds while it moves.
            canvas.drawColor(customBackgroundFillColor)
            val saveCount = canvas.save()
            canvas.clipRect(0f, 0f, surfaceWidth, surfaceHeight)
            canvas.drawBitmap(
                bitmap,
                null,
                RectF(left, top, left + drawWidth, top + drawHeight),
                backgroundPaint
            )
            canvas.restoreToCount(saveCount)
        }

        private fun pingPongOffset(elapsedMs: Long, travel: Float, speedPxPerSecond: Float): Float {
            if (travel <= 1f || speedPxPerSecond <= 0f) return 0f
            val period = travel * 2f
            // Start centered in the available range so the photo does not jump to an edge
            // when the wallpaper engine first becomes visible.
            val phase = ((travel * 0.5f + elapsedMs.coerceAtLeast(0L) / 1000f * speedPxPerSecond) % period)
            return if (phase <= travel) phase else period - phase
        }

        private fun drawSnowdrifts(
            canvas: Canvas,
            width: Float,
            height: Float,
            groundY: Float,
            elapsedMs: Long,
            layout: ResponsiveSceneLayout,
            launcherPageShift: Float
        ) {
            if (height <= groundY || width <= 0f) return

            val density = layout.density
            val remainingHeight = height - groundY

            // The base fill guarantees that no empty/transparent band remains.
            canvas.drawRect(0f, groundY, width, height, snowBasePaint)

            // Every ridge is a smooth periodic vector contour. Since its profile
            // is calculated from sine waves rather than a finite bitmap, it has no
            // tile seam and can extend to any screen width or height.
            drawSnowDriftLayer(
                canvas = canvas, width = width, height = height, groundY = groundY,
                elapsedMs = elapsedMs, density = density, remainingHeight = remainingHeight,
                launcherPageShift = launcherPageShift,
                baseFraction = 0.105f, amplitudeFraction = 0.050f,
                wavelengthFraction = 0.92f, parallaxFactor = 0.13f, phase = 0.35f,
                fillPaint = snowFarPaint, highlightPaint = snowFarHighlightPaint
            )
            drawSnowDriftLayer(
                canvas = canvas, width = width, height = height, groundY = groundY,
                elapsedMs = elapsedMs, density = density, remainingHeight = remainingHeight,
                launcherPageShift = launcherPageShift,
                baseFraction = 0.405f, amplitudeFraction = 0.090f,
                wavelengthFraction = 0.70f, parallaxFactor = 0.29f, phase = 2.15f,
                fillPaint = snowMiddlePaint, highlightPaint = snowMiddleHighlightPaint
            )
            drawSnowDriftLayer(
                canvas = canvas, width = width, height = height, groundY = groundY,
                elapsedMs = elapsedMs, density = density, remainingHeight = remainingHeight,
                launcherPageShift = launcherPageShift,
                baseFraction = 0.735f, amplitudeFraction = 0.105f,
                wavelengthFraction = 0.52f, parallaxFactor = 0.47f, phase = 4.05f,
                fillPaint = snowFrontPaint, highlightPaint = snowFrontHighlightPaint
            )
        }

        private fun drawSnowDriftLayer(
            canvas: Canvas,
            width: Float,
            height: Float,
            groundY: Float,
            elapsedMs: Long,
            density: Float,
            remainingHeight: Float,
            launcherPageShift: Float,
            baseFraction: Float,
            amplitudeFraction: Float,
            wavelengthFraction: Float,
            parallaxFactor: Float,
            phase: Float,
            fillPaint: Paint,
            highlightPaint: Paint
        ) {
            val period = max(width * wavelengthFraction, 180f * density)
            val amplitude = remainingHeight * amplitudeFraction
            val baseOffset = remainingHeight * baseFraction
            val travel = elapsedMs / 1000f * scrollSpeedDpPerSecond * density * parallaxFactor +
                launcherPageShift * parallaxFactor
            val twoPi = (2.0 * PI).toFloat()
            // Fewer path vertices reduce CPU work on large tablet surfaces; anti-aliasing keeps the contour smooth.
            val step = max(12f * density, 1f)

            snowFillPath.reset()
            snowCrestPath.reset()

            // Compute each ridge's starting wave and one fixed-step rotation once.
            // Subsequent vertices use the sine/cosine angle-addition recurrence instead
            // of calling sin() twice for every point. The final shortened segment is
            // evaluated directly so the contour still lands exactly on the screen edge.
            val waveAtStart = (-twoPi * travel / period) + phase
            val waveStep = twoPi * step / period
            val smallWaveAtStart = waveAtStart * 2.17f + phase * 0.61f
            val smallWaveStep = waveStep * 2.17f

            var broadSin = sin(waveAtStart.toDouble()).toFloat()
            var broadCos = cos(waveAtStart.toDouble()).toFloat()
            var smallSin = sin(smallWaveAtStart.toDouble()).toFloat()
            var smallCos = cos(smallWaveAtStart.toDouble()).toFloat()

            val broadStepSin = sin(waveStep.toDouble()).toFloat()
            val broadStepCos = cos(waveStep.toDouble()).toFloat()
            val smallStepSin = sin(smallWaveStep.toDouble()).toFloat()
            val smallStepCos = cos(smallWaveStep.toDouble()).toFloat()

            fun currentY(): Float =
                groundY + baseOffset + amplitude * (broadSin * 0.78f + smallSin * 0.22f)

            var x = 0f
            var y = currentY()
            snowFillPath.moveTo(0f, y)
            snowCrestPath.moveTo(0f, y)

            while (x < width) {
                val nextX = x + step
                if (nextX < width) {
                    x = nextX

                    val nextBroadSin = broadSin * broadStepCos + broadCos * broadStepSin
                    val nextBroadCos = broadCos * broadStepCos - broadSin * broadStepSin
                    broadSin = nextBroadSin
                    broadCos = nextBroadCos

                    val nextSmallSin = smallSin * smallStepCos + smallCos * smallStepSin
                    val nextSmallCos = smallCos * smallStepCos - smallSin * smallStepSin
                    smallSin = nextSmallSin
                    smallCos = nextSmallCos
                } else {
                    x = width
                    val finalWave = (twoPi * (x - travel) / period) + phase
                    val finalSmallWave = finalWave * 2.17f + phase * 0.61f
                    broadSin = sin(finalWave.toDouble()).toFloat()
                    smallSin = sin(finalSmallWave.toDouble()).toFloat()
                }

                y = currentY()
                snowFillPath.lineTo(x, y)
                snowCrestPath.lineTo(x, y)
            }

            snowFillPath.lineTo(width, height)
            snowFillPath.lineTo(0f, height)
            snowFillPath.close()

            canvas.drawPath(snowFillPath, fillPaint)
            canvas.drawPath(snowCrestPath, highlightPaint)
        }

    }

    private companion object {
        private const val TAG = "PonyChaos"
        private const val MAX_CUSTOM_BACKGROUND_EDGE = 3072
        private const val MAX_PANORAMA_CACHE_PIXELS = 8_000_000L
        private const val MAX_PANORAMA_PAIR_CACHE_PIXELS = 8_500_000L
        private const val FRAME_INTERVAL_MS = 16L
        private const val DEFAULT_BACKGROUND_ART_TOP_FRACTION = 270f / 512f

        // Responsive scene rules. Values are in dp and are deliberately expressed as
        // ratios/clamps rather than device-specific resolutions or model names.
        private const val LANDSCAPE_ASPECT_THRESHOLD = 1.15f
        private const val BACKGROUND_ART_HEIGHT_FACTOR = 0.285f
        private const val MIN_BACKGROUND_ART_HEIGHT_DP = 120f
        private const val MAX_BACKGROUND_ART_HEIGHT_DP = 280f
        private const val MIN_SCALED_BACKGROUND_ART_HEIGHT_DP = 60f
        private const val MAX_SCALED_BACKGROUND_ART_HEIGHT_DP = 560f
        private const val MIN_SCALED_PONY_HEIGHT_DP = 38f
        private const val MAX_SCALED_PONY_HEIGHT_DP = 135f
        private const val MIN_SCALED_PONY_SLOT_WIDTH_DP = 74f
        private const val MAX_SCALED_PONY_SLOT_WIDTH_DP = 270f
        private const val PORTRAIT_GROUND_LINE_FRACTION = 0.76f
        private const val LANDSCAPE_GROUND_LINE_FRACTION = 0.74f
        private const val PONY_HEIGHT_SHORT_SIDE_FACTOR = 0.22f
        private const val MIN_PONY_HEIGHT_DP = 76f
        private const val MAX_PONY_HEIGHT_DP = 90f
        private const val PONY_SLOT_WIDTH_FACTOR = 1.9f
        private const val MIN_PONY_SLOT_WIDTH_DP = 148f
        private const val MAX_PONY_SLOT_WIDTH_DP = 180f
        private const val SIDE_MARGIN_SHORT_SIDE_FACTOR = 0.015f
        private const val MIN_SIDE_MARGIN_DP = 6f
        private const val MAX_SIDE_MARGIN_DP = 14f

        // Scroll speed is stored in SharedPreferences and can be changed from MainActivity.
        private const val HOME_PAGE_PARALLAX_FRACTION = 0.10f
        private const val CUSTOM_BACKGROUND_PAN_OVERSCAN = 1.08f
        private const val CUSTOM_BACKGROUND_PAN_SPEED_FACTOR = 0.15f
        private const val SEAM_OVERLAP_DP = 1.0f
        private const val REROLL_DEBOUNCE_MS = 1200L
        private const val FIREWORK_PARTICLE_COUNT = 32
        private const val MIN_FIREWORK_PARTICLES = 8
        private const val MAX_FIREWORK_PARTICLES = 64
        private const val MAX_ACTIVE_FIREWORKS = 3
        private const val FIREWORK_LIFETIME_MS = 1050L
        private const val SPARKS_LIFETIME_MS = 1350L
        private const val MAGIC_LIFETIME_MS = 1250L
        private const val MAGIC_SPIRAL_SPEED = 2.8f
        private const val SPARK_TAIL_SECONDS = 0.065f
        private const val FIREWORK_GRAVITY_DP_PER_SECOND2 = 215f
    }
}