$ErrorActionPreference = 'Stop'

$servicePath = Join-Path (Get-Location) 'app/src/main/java/org/example/ponywallpaper/PonyWallpaperService.kt'
$activityPath = Join-Path (Get-Location) 'app/src/main/java/org/example/ponywallpaper/MainActivity.kt'
$gradlePath = Join-Path (Get-Location) 'app/build.gradle.kts'

foreach ($path in @($servicePath, $activityPath, $gradlePath)) {
    if (-not (Test-Path $path)) {
        throw "Не найден файл: $path. Запусти скрипт из корня проекта PonyWallpaperStarter."
    }
}

$service = [System.IO.File]::ReadAllText($servicePath).Replace("`r`n", "`n")

function Replace-Once([string]$source, [string]$old, [string]$new, [string]$label) {
    $count = ([regex]::Matches($source, [regex]::Escape($old))).Count
    if ($count -ne 1) {
        throw "Не удалось безопасно применить пункт '$label': найдено совпадений $count вместо 1. Исходники не были записаны."
    }
    return $source.Replace($old, $new)
}

$old = @'
import android.content.IntentFilter
'@
$new = @'
import android.content.IntentFilter
import android.content.SharedPreferences
'@
$service = Replace-Once $service $old $new 'импорт SharedPreferences'

$old = @'
        private var desiredWallpaperHeight = 0
'@
$new = @'
        private var desiredWallpaperHeight = 0

        private val settingsPreferences = this@PonyWallpaperService.getSharedPreferences(
            WallpaperPrefs.PREFS_NAME,
            Context.MODE_PRIVATE
        )
        private var scrollSpeedDpPerSecond = settingsPreferences.getFloat(
            WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND,
            WallpaperPrefs.DEFAULT_SCROLL_SPEED_DP_PER_SECOND
        ).coerceIn(
            WallpaperPrefs.MIN_SCROLL_SPEED_DP_PER_SECOND,
            WallpaperPrefs.MAX_SCROLL_SPEED_DP_PER_SECOND
        )

        private var perfWindowStartUptimeMs = 0L
        private var perfFrameCount = 0
        private var perfRenderTimeTotalMs = 0f
        private var perfDroppedFrameCount = 0L

        private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND) {
                scrollSpeedDpPerSecond = prefs.getFloat(
                    WallpaperPrefs.KEY_SCROLL_SPEED_DP_PER_SECOND,
                    WallpaperPrefs.DEFAULT_SCROLL_SPEED_DP_PER_SECOND
                ).coerceIn(
                    WallpaperPrefs.MIN_SCROLL_SPEED_DP_PER_SECOND,
                    WallpaperPrefs.MAX_SCROLL_SPEED_DP_PER_SECOND
                )
                Log.i(TAG, "Background speed changed: $scrollSpeedDpPerSecond dp/s")
                if (surfaceReady) drawFrame()
            }
        }
'@
$service = Replace-Once $service $old $new 'параметры скорости и метрик'

$old = @'
            setTouchEventsEnabled(false)
            loadAssets()
'@
$new = @'
            setTouchEventsEnabled(false)
            settingsPreferences.registerOnSharedPreferenceChangeListener(settingsListener)
            loadAssets()
'@
$service = Replace-Once $service $old $new 'подписка на изменение скорости'

$old = @'
            backgroundBitmap?.recycle()
'@
$new = @'
            settingsPreferences.unregisterOnSharedPreferenceChangeListener(settingsListener)
            backgroundBitmap?.recycle()
'@
$service = Replace-Once $service $old $new 'отписка от настроек'

$old = @'
                            val missed = ((now - nextFrameDeadlineUptimeMs) / FRAME_INTERVAL_MS) + 1L
                            nextFrameDeadlineUptimeMs += missed * FRAME_INTERVAL_MS
'@
$new = @'
                            val missed = ((now - nextFrameDeadlineUptimeMs) / FRAME_INTERVAL_MS) + 1L
                            perfDroppedFrameCount += missed
                            nextFrameDeadlineUptimeMs += missed * FRAME_INTERVAL_MS
'@
$service = Replace-Once $service $old $new 'счётчик пропущенных кадров'

$old = @'
        private fun drawFrame() {
            if (!surfaceReady) return
'@
$new = @'
        private fun drawFrame() {
            if (!surfaceReady) return
            val renderStartedNs = SystemClock.elapsedRealtimeNanos()
'@
$service = Replace-Once $service $old $new 'начало измерения кадра'

$old = @'
            } finally {
                try {
                    surfaceHolder.unlockCanvasAndPost(canvas)
                } catch (error: RuntimeException) {
                    Log.e(TAG, "unlockCanvas failed", error)
                }
            }
        }

        private fun drawScene(canvas: Canvas, elapsedMs: Long, layout: ResponsiveSceneLayout) {
'@
$new = @'
            } finally {
                try {
                    surfaceHolder.unlockCanvasAndPost(canvas)
                } catch (error: RuntimeException) {
                    Log.e(TAG, "unlockCanvas failed", error)
                } finally {
                    val renderDurationMs = (SystemClock.elapsedRealtimeNanos() - renderStartedNs) / 1_000_000f
                    recordPerformanceSample(renderDurationMs)
                }
            }
        }

        private fun recordPerformanceSample(renderDurationMs: Float) {
            val now = SystemClock.uptimeMillis()
            if (perfWindowStartUptimeMs == 0L) perfWindowStartUptimeMs = now

            perfFrameCount += 1
            perfRenderTimeTotalMs += renderDurationMs

            val elapsedWindowMs = now - perfWindowStartUptimeMs
            if (elapsedWindowMs >= 1000L && perfFrameCount > 0) {
                val fps = perfFrameCount * 1000f / elapsedWindowMs.toFloat()
                val averageRenderMs = perfRenderTimeTotalMs / perfFrameCount.toFloat()
                settingsPreferences.edit()
                    .putFloat(WallpaperPrefs.KEY_DEBUG_FPS, fps)
                    .putFloat(WallpaperPrefs.KEY_DEBUG_AVG_RENDER_MS, averageRenderMs)
                    .putLong(WallpaperPrefs.KEY_DEBUG_DROPPED_FRAMES, perfDroppedFrameCount)
                    .putLong(WallpaperPrefs.KEY_DEBUG_STATS_UPDATED_AT, now)
                    .apply()

                perfWindowStartUptimeMs = now
                perfFrameCount = 0
                perfRenderTimeTotalMs = 0f
                perfDroppedFrameCount = 0L
            }
        }

        private fun drawScene(canvas: Canvas, elapsedMs: Long, layout: ResponsiveSceneLayout) {
'@
$service = Replace-Once $service $old $new 'публикация метрик FPS'

$old = @'
                val scrollSpeed = SCROLL_SPEED_DP_PER_SECOND * resources.displayMetrics.density
'@
$new = @'
                val scrollSpeed = scrollSpeedDpPerSecond * layout.density
'@
$service = Replace-Once $service $old $new 'настраиваемая скорость панорамы'

$old = @'
            val travel = elapsedMs / 1000f * SCROLL_SPEED_DP_PER_SECOND * density * parallaxFactor +
'@
$new = @'
            val travel = elapsedMs / 1000f * scrollSpeedDpPerSecond * density * parallaxFactor +
'@
$service = Replace-Once $service $old $new 'скорость снежных слоёв'

$old = @'
            val step = max(6f * density, 1f)
'@
$new = @'
            // Fewer path vertices reduce CPU work on large tablet surfaces; anti-aliasing keeps the contour smooth.
            val step = max(8f * density, 1f)
'@
$service = Replace-Once $service $old $new 'снижение нагрузки на снежные контуры'

$old = @'
                val top = groundY - targetArtHeight
'@
$new = @'
                val top = groundY - targetArtHeight
                // Extend the filtered bitmap slightly over its edge to avoid a hairline gap
                // after a surface resize or orientation change.
                val verticalOverlap = max(3f * layout.density, 2f)
'@
$service = Replace-Once $service $old $new 'вертикальное перекрытие фона'

$old = @'
                        tileLeft - overlap,
                        top,
                        tileLeft + tileWidth + overlap,
                        groundY
'@
$new = @'
                        tileLeft - overlap,
                        top - verticalOverlap,
                        tileLeft + tileWidth + overlap,
                        groundY + verticalOverlap
'@
$service = Replace-Once $service $old $new 'перекрытие границ панорамы'

$service = $service.Replace(
    'Background scrolling is 54 dp/s and now moves in the opposite direction.',
    'Background scrolling is user-adjustable (default 64 dp/s) and moves in the opposite direction.'
)
$service = $service.Replace(
    'private const val SCROLL_SPEED_DP_PER_SECOND = 54f',
    '// Scroll speed is stored in SharedPreferences and can be changed from MainActivity.'
)

$gradle = [System.IO.File]::ReadAllText($gradlePath)
if ($gradle -match 'versionCode\s*=\s*11') {
    $gradle = $gradle -replace 'versionCode\s*=\s*11', 'versionCode = 12'
} elseif ($gradle -notmatch 'versionCode\s*=\s*12') {
    throw 'Не найден versionCode 11 или 12 в app/build.gradle.kts. Исходники не были записаны.'
}
if ($gradle -match 'versionName\s*=\s*"0\.3\.0-responsive"') {
    $gradle = $gradle -replace 'versionName\s*=\s*"0\.3\.0-responsive"', 'versionName = "0.3.1-debug"'
} elseif ($gradle -notmatch 'versionName\s*=\s*"0\.3\.1-debug"') {
    throw 'Не найден versionName 0.3.0-responsive или 0.3.1-debug в app/build.gradle.kts. Исходники не были записаны.'
}

$activitySource = [System.IO.File]::ReadAllText((Join-Path $PSScriptRoot 'MainActivity.kt'))
$activitySource = $activitySource.Replace("`r`n", "`n")

# Backup before writing anything.
$stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
Copy-Item $servicePath "$servicePath.$stamp.bak"
Copy-Item $activityPath "$activityPath.$stamp.bak"
Copy-Item $gradlePath "$gradlePath.$stamp.bak"

[System.IO.File]::WriteAllText($servicePath, $service, [System.Text.UTF8Encoding]::new($false))
[System.IO.File]::WriteAllText($activityPath, $activitySource, [System.Text.UTF8Encoding]::new($false))
[System.IO.File]::WriteAllText($gradlePath, $gradle, [System.Text.UTF8Encoding]::new($false))

Write-Host ''
Write-Host 'Готово: применён патч Pony Wallpaper 0.3.1.' -ForegroundColor Green
Write-Host 'Резервные копии исходников сохранены рядом с файлами (*.bak).'
Write-Host 'Теперь в Android Studio выполни: .\gradlew.bat clean assembleDebug'
