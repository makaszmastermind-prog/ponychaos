package org.example.ponywallpaper

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.cos
import kotlin.random.Random

/** Three self-contained offline arcade games. The wallpaper renderer is not used here. */
class ArcadeExtraActivity : Activity() {
    companion object {
        const val EXTRA_GAME = "extra_game"
        const val GAME_FLAPPY = "flappy_pegasus"
        const val GAME_TOWER = "tower_stack"
        const val GAME_JUMP = "pony_jump"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val game = intent.getStringExtra(EXTRA_GAME) ?: GAME_FLAPPY
        if (game == GAME_TOWER || game == GAME_JUMP) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        val (title, rules, view) = when (game) {
            GAME_TOWER -> Triple(
                "Башня с крана",
                "У тебя 30 секунд и 3 ошибки. Нажми на игровое поле, чтобы отпустить качающийся этаж. При неточном попадании выступающие края срезаются: следующий этаж будет равен площади пересечения двух блоков, поэтому башня может постепенно сужаться. Слишком маленькое перекрытие считается промахом. В случайные моменты налетает порыв ветра и усиливает раскачивание груза. За точное попадание даётся больше времени, максимум — 60 секунд.",
                TowerStackView(this)
            )
            GAME_JUMP -> Triple(
                "Pony Jump",
                "Пони прыгает автоматически. Удерживай левую часть экрана, чтобы двигаться влево, а правую — чтобы двигаться вправо. Приземляйся на платформы и не падай вниз.",
                PonyJumpView(this)
            )
            else -> Triple(
                "Flappy Pegasus",
                "Касайся экрана, чтобы пегас махал крыльями. Пролетай между препятствиями и не касайся труб или земли.",
                FlappyPegasusView(this)
            )
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(228, 241, 246))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(this).apply {
            text = "← Игры"
            textSize = 15f
            setTextColor(Color.rgb(32, 75, 91))
            setPadding(dp(8), dp(10), dp(14), dp(10))
            setOnClickListener { finish() }
        }
        val heading = TextView(this).apply {
            text = title
            textSize = 20f
            setTextColor(Color.rgb(28, 54, 68))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        val rulesButton = TextView(this).apply {
            text = "Правила"
            textSize = 13f
            setTextColor(Color.rgb(24, 112, 132))
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(10), dp(4), dp(10))
            setOnClickListener {
                AlertDialog.Builder(this@ArcadeExtraActivity)
                    .setTitle("Правила — " + title)
                    .setMessage(rules)
                    .setPositiveButton("Понятно", null)
                    .show()
            }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(78), dp(48)))
        header.addView(heading, LinearLayout.LayoutParams(0, dp(48), 1f))
        header.addView(rulesButton, LinearLayout.LayoutParams(dp(78), dp(48)))
        root.addView(header, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        root.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}

private abstract class ArcadeView(context: Context) : View(context) {
    protected val density = resources.displayMetrics.density
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    protected fun d(value: Float): Float = value * density
    protected fun loadMovie(assetName: String): Movie? = try {
        context.assets.open("ponies/$assetName").use { Movie.decodeStream(it) }
    } catch (_: Exception) {
        null
    }

    protected fun drawMovie(canvas: Canvas, movie: Movie?, dst: RectF, elapsedMs: Long, flipX: Boolean = false) {
        if (movie == null || movie.width() <= 0 || movie.height() <= 0) {
            paint.color = Color.rgb(70, 165, 190)
            canvas.drawOval(dst, paint)
            paint.color = Color.WHITE
            paint.textSize = d(18f)
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("✦", dst.centerX(), dst.centerY() + d(6f), paint)
            return
        }
        val duration = max(1, movie.duration())
        movie.setTime((elapsedMs % duration).toInt())
        val sx = dst.width() / movie.width().toFloat()
        val sy = dst.height() / movie.height().toFloat()
        canvas.save()
        if (flipX) {
            canvas.translate(dst.right, dst.top)
            canvas.scale(-sx, sy)
        } else {
            canvas.translate(dst.left, dst.top)
            canvas.scale(sx, sy)
        }
        movie.draw(canvas, 0f, 0f)
        canvas.restore()
    }

    protected fun drawCenteredText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int) {
        paint.color = color
        paint.textSize = d(size)
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        canvas.drawText(text, x, y, paint)
        paint.typeface = android.graphics.Typeface.DEFAULT
    }

    protected fun drawBackground(canvas: Canvas, topColor: Int, bottomColor: Int) {
        paint.shader = android.graphics.LinearGradient(
            0f, 0f, 0f, height.toFloat(), topColor, bottomColor, android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
    }
}

private class FlappyPegasusView(context: Context) : ArcadeView(context) {
    private data class Pipe(var x: Float, val gapCenter: Float, var passed: Boolean = false)

    private val pegasus = loadMovie("111.gif")
    private val pipes = mutableListOf<Pipe>()
    private var birdY = 0f
    private var birdVelocity = 0f
    private var lastFrame = 0L
    private var started = false
    private var gameOver = false
    private var score = 0
    private var animationStart = SystemClock.uptimeMillis()
    private val birdX get() = width * 0.27f
    private val birdSize get() = d(76f)
    private val pipeWidth get() = d(62f)
    private val pipeGap get() = min(d(190f), (height - groundHeight - d(150f)).coerceAtLeast(d(132f)))
    private val safeGapMargin get() = pipeGap / 2f + d(42f)

    /** Keep each new opening close enough to the previous one to remain reachable. */
    private fun nextGapCenter(previousCenter: Float): Float {
        val minCenter = safeGapMargin
        val maxCenter = (height - groundHeight - safeGapMargin).coerceAtLeast(minCenter)
        val maxStep = min(d(72f), max(d(44f), width * 0.18f))
        val low = max(minCenter, previousCenter - maxStep)
        val high = min(maxCenter, previousCenter + maxStep)
        return if (low <= high) {
            low + Random.nextFloat() * (high - low)
        } else {
            ((minCenter + maxCenter) / 2f).coerceIn(minCenter, maxCenter)
        }
    }
    private val groundHeight get() = d(42f)


    init {
        isFocusable = true
    }

    private fun resetGame() {
        pipes.clear()
        score = 0
        birdY = height * 0.45f
        birdVelocity = 0f
        val initialCenter = (height * 0.46f).coerceIn(
            safeGapMargin,
            (height - groundHeight - safeGapMargin).coerceAtLeast(safeGapMargin)
        )
        pipes.add(Pipe(width * 0.78f, initialCenter))
        started = false
        gameOver = false
        lastFrame = SystemClock.uptimeMillis()
        animationStart = lastFrame
        invalidate()
    }

    private fun ensureStarted() {
        if (height <= 0 || width <= 0) return
        if (birdY == 0f) resetGame()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        ensureStarted()
        val w = width.toFloat()
        val h = height.toFloat()
        drawBackground(canvas, Color.rgb(115, 205, 231), Color.rgb(220, 246, 245))
        // Soft clouds
        paint.color = Color.argb(160, 255, 255, 255)
        canvas.drawOval(w * 0.08f, h * 0.15f, w * 0.30f, h * 0.23f, paint)
        canvas.drawOval(w * 0.62f, h * 0.25f, w * 0.88f, h * 0.34f, paint)

        val groundY = h - groundHeight
        for (pipe in pipes) {
            val gapTop = pipe.gapCenter - pipeGap / 2f
            val gapBottom = pipe.gapCenter + pipeGap / 2f
            paint.color = Color.rgb(62, 166, 112)
            canvas.drawRoundRect(RectF(pipe.x, 0f, pipe.x + pipeWidth, gapTop), d(8f), d(8f), paint)
            canvas.drawRoundRect(RectF(pipe.x - d(5f), gapTop - d(20f), pipe.x + pipeWidth + d(5f), gapTop), d(5f), d(5f), paint)
            canvas.drawRoundRect(RectF(pipe.x, gapBottom, pipe.x + pipeWidth, groundY), d(8f), d(8f), paint)
            canvas.drawRoundRect(RectF(pipe.x - d(5f), gapBottom, pipe.x + pipeWidth + d(5f), gapBottom + d(20f)), d(5f), d(5f), paint)
            paint.color = Color.argb(70, 255, 255, 255)
            canvas.drawRect(pipe.x + d(9f), d(3f), pipe.x + d(16f), max(d(3f), gapTop - d(22f)), paint)
        }

        paint.color = Color.rgb(109, 188, 112)
        canvas.drawRect(0f, groundY, w, h, paint)
        paint.color = Color.rgb(218, 198, 129)
        canvas.drawRect(0f, groundY + d(8f), w, h, paint)

        val birdRect = RectF(birdX - birdSize * 0.48f, birdY - birdSize * 0.34f, birdX + birdSize * 0.48f, birdY + birdSize * 0.34f)
        drawMovie(canvas, pegasus, birdRect, SystemClock.uptimeMillis() - animationStart, flipX = true)
        drawCenteredText(canvas, score.toString(), w / 2f, d(42f), 31f, Color.WHITE)
        drawCenteredText(canvas, "FLAPPY PEGASUS", w / 2f, d(70f), 12f, Color.rgb(33, 95, 116))

        if (gameOver) {
            paint.color = Color.argb(155, 20, 35, 44)
            canvas.drawRoundRect(RectF(w * 0.12f, h * 0.34f, w * 0.88f, h * 0.65f), d(20f), d(20f), paint)
            drawCenteredText(canvas, "Полёт окончен", w / 2f, h * 0.45f, 25f, Color.WHITE)
            drawCenteredText(canvas, "Счёт: $score · коснись, чтобы снова", w / 2f, h * 0.53f, 13f, Color.WHITE)
        } else if (!started) {
            drawCenteredText(canvas, "Коснись экрана для старта", w / 2f, h * 0.76f, 16f, Color.rgb(33, 75, 92))
        }

        if (started && !gameOver) {
            updateGame()
            postInvalidateOnAnimation()
        } else if (!gameOver) {
            postInvalidateDelayed(45L)
        }
    }

    private fun updateGame() {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrame).coerceAtLeast(1L) / 1000f).coerceAtMost(0.04f)
        lastFrame = now
        val gravity = d(1450f)
        birdVelocity += gravity * dt
        birdY += birdVelocity * dt

        val speed = d(180f)
        for (pipe in pipes) pipe.x -= speed * dt
        if (pipes.isEmpty() || pipes.last().x < width * 0.48f) {
            val previousCenter = pipes.lastOrNull()?.gapCenter ?: birdY
            pipes.add(Pipe(width + d(20f), nextGapCenter(previousCenter)))
        }
        pipes.removeAll { it.x + pipeWidth < -d(10f) }

        val bird = RectF(
            birdX - birdSize * 0.40f,
            birdY - birdSize * 0.29f,
            birdX + birdSize * 0.40f,
            birdY + birdSize * 0.29f
        )
        val groundY = height - groundHeight
        if (bird.top < 0f || bird.bottom > groundY) {
            gameOver = true
            return
        }
        for (pipe in pipes) {
            val gapTop = pipe.gapCenter - pipeGap / 2f
            val gapBottom = pipe.gapCenter + pipeGap / 2f
            val horizontal = bird.right > pipe.x && bird.left < pipe.x + pipeWidth
            if (horizontal && (bird.top < gapTop || bird.bottom > gapBottom)) {
                gameOver = true
                return
            }
            if (!pipe.passed && pipe.x + pipeWidth < birdX) {
                pipe.passed = true
                score++
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (gameOver) resetGame()
            if (!started) started = true
            birdVelocity = -d(470f)
            lastFrame = SystemClock.uptimeMillis()
            invalidate()
            performClick()
            return true
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

private class TowerStackView(context: Context) : ArcadeView(context) {
    private data class FallingBlock(
        var centerX: Float,
        var centerY: Float,
        var velocityX: Float,
        var velocityY: Float,
        var angle: Float,
        var angularVelocity: Float,
        val blockWidth: Float
    )

    private val layers = mutableListOf<RectF>()
    private val fallingBlocks = mutableListOf<FallingBlock>()
    private val floorColors = intArrayOf(
        Color.rgb(103, 166, 198), Color.rgb(115, 177, 166), Color.rgb(205, 151, 105),
        Color.rgb(167, 133, 190), Color.rgb(194, 118, 125), Color.rgb(113, 148, 194)
    )

    private var blockWidth = 0f
    private var blockHeight = 0f
    private var craneX = 0f
    private var cranePhase = -1.2f
    private var pendulumAngle = 0.28f
    private var pendulumVelocity = 0.2f
    private var windCountdown = 5f
    private var windRemaining = 0f
    private var windTotalDuration = 0f
    private var windElapsed = 0f
    private var windDirection = 1f
    private var windStrength = 0f
    private var currentWindEnvelope = 0f
    private var movingCenterX = 0f
    private var movingCenterY = 0f
    private var cameraOffset = 0f
    private var lastFrame = 0L
    private var score = 0
    private var mistakes = 0
    private var timeLeft = 30f
    private var lastBonus = 0f
    private var initialized = false
    private var gameOver = false
    private var gameOverTitle = "Башня остановилась"

    private val maxMistakes = 3
    private val maxTime = 60f

    private fun resetGame() {
        layers.clear()
        fallingBlocks.clear()
        score = 0
        mistakes = 0
        timeLeft = 30f
        lastBonus = 0f
        cameraOffset = 0f
        cranePhase = -1.2f
        pendulumAngle = 0.28f
        pendulumVelocity = 0.2f
        windCountdown = 4.5f + Random.nextFloat() * 4f
        windRemaining = 0f
        windTotalDuration = 0f
        windElapsed = 0f
        windDirection = if (Random.nextBoolean()) 1f else -1f
        windStrength = 0f
        currentWindEnvelope = 0f
        gameOver = false
        gameOverTitle = "Башня остановилась"
        initialized = false
        lastFrame = SystemClock.uptimeMillis()
        invalidate()
    }

    private fun initialize() {
        if (initialized || width <= 0 || height <= 0) return
        blockWidth = min(width * 0.25f, d(104f))
        blockHeight = blockWidth * 0.90f
        val center = width * 0.5f
        val baseTop = height - d(116f) - blockHeight
        layers.add(RectF(center - blockWidth / 2f, baseTop, center + blockWidth / 2f, baseTop + blockHeight))
        craneX = center
        movingCenterX = center
        movingCenterY = baseTop - blockHeight / 2f
        lastFrame = SystemClock.uptimeMillis()
        initialized = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawCityBackground(canvas, width.toFloat(), height.toFloat())
        initialize()
        if (!initialized) return

        updateSimulation()
        drawCrane(canvas)
        layers.forEachIndexed { index, rect ->
            val top = rect.top + cameraOffset
            val bottom = rect.bottom + cameraOffset
            if (bottom >= -d(8f) && top <= height + d(8f)) {
                drawBuildingBlock(canvas, rect.centerX(), (top + bottom) * 0.5f, rect.width(), blockHeight, index, 0f)
            }
        }

        fallingBlocks.forEachIndexed { index, block ->
            drawBuildingBlock(canvas, block.centerX, block.centerY, block.blockWidth, blockHeight, score + index + 1, block.angle)
        }

        if (!gameOver) {
            val pivotY = d(116f)
            paint.color = Color.rgb(54, 66, 82)
            paint.strokeWidth = d(3f)
            canvas.drawLine(craneX, pivotY, movingCenterX, movingCenterY - blockHeight * 0.48f, paint)
            paint.color = Color.rgb(242, 188, 102)
            canvas.drawCircle(craneX, pivotY, d(5f), paint)
            drawBuildingBlock(canvas, movingCenterX, movingCenterY, layers.last().width(), blockHeight, score + 1, pendulumAngle * 0.40f)
        }

        drawHud(canvas)
        if (gameOver) drawGameOver(canvas)

        if (!gameOver || fallingBlocks.isNotEmpty()) postInvalidateOnAnimation()
    }

    private fun drawCityBackground(canvas: Canvas, w: Float, h: Float) {
        drawBackground(canvas, Color.rgb(28, 43, 79), Color.rgb(91, 87, 130))

        paint.color = Color.argb(34, 255, 227, 177)
        canvas.drawCircle(w * 0.78f, h * 0.20f, d(42f), paint)
        paint.color = Color.argb(22, 255, 240, 212)
        canvas.drawCircle(w * 0.78f, h * 0.20f, d(58f), paint)

        val skylineBase = h * 0.88f
        val heights = floatArrayOf(0.31f, 0.49f, 0.27f, 0.42f, 0.55f, 0.34f, 0.46f, 0.29f, 0.52f, 0.36f)
        for (i in 0 until heights.size) {
            val left = i * (w / 9.2f) - d(8f)
            val buildingW = w / 9.2f + d(12f)
            val buildingH = h * heights[i]
            val top = skylineBase - buildingH
            paint.color = when (i % 4) {
                0 -> Color.rgb(40, 54, 91)
                1 -> Color.rgb(48, 61, 100)
                2 -> Color.rgb(53, 65, 103)
                else -> Color.rgb(44, 58, 95)
            }
            canvas.drawRect(left, top, left + buildingW, skylineBase, paint)

            paint.color = Color.argb(80, 18, 30, 58)
            canvas.drawRect(left, top, left + d(5f), skylineBase, paint)
            val windowW = max(d(4f), buildingW * 0.12f)
            val windowH = d(8f)
            val gapX = max(d(5f), buildingW * 0.12f)
            val gapY = d(13f)
            var row = 0
            var wy = top + d(15f)
            while (wy + windowH < skylineBase - d(8f) && row < 12) {
                var col = 0
                var wx = left + d(9f)
                while (wx + windowW < left + buildingW - d(4f)) {
                    val lit = (i * 3 + row * 5 + col * 7) % 4 != 0
                    paint.color = if (lit) Color.argb(170, 247, 211, 140) else Color.argb(65, 163, 190, 218)
                    canvas.drawRect(wx, wy, wx + windowW, wy + windowH, paint)
                    wx += windowW + gapX
                    col++
                }
                wy += windowH + gapY
                row++
            }
        }

        paint.color = Color.rgb(31, 39, 67)
        canvas.drawRect(0f, skylineBase, w, h, paint)
        paint.color = Color.argb(110, 184, 197, 217)
        paint.strokeWidth = d(2f)
        canvas.drawLine(0f, skylineBase, w, skylineBase, paint)
        paint.color = Color.argb(30, 255, 255, 255)
        for (i in 0..7) {
            val x = w * ((i * 29 % 100) / 100f)
            val y = h * (0.10f + ((i * 17 % 30) / 100f))
            canvas.drawCircle(x, y, d(1.6f), paint)
        }
    }

    private fun drawCrane(canvas: Canvas) {
        val w = width.toFloat()
        val railY = d(108f)
        val railLeft = d(24f)
        val railRight = w - d(24f)

        // A light overhead rail keeps the focus on the suspended building block.
        paint.color = Color.rgb(45, 59, 79)
        paint.strokeWidth = d(5f)
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(railLeft, railY, railRight, railY, paint)
        paint.strokeWidth = d(2f)
        canvas.drawLine(railLeft + d(8f), railY + d(7f), railRight - d(8f), railY + d(7f), paint)

        paint.color = Color.rgb(237, 177, 83)
        canvas.drawRoundRect(
            RectF(craneX - d(13f), railY - d(10f), craneX + d(13f), railY + d(7f)),
            d(4f), d(4f), paint
        )
        paint.color = Color.rgb(39, 48, 68)
        canvas.drawCircle(craneX - d(7f), railY + d(8f), d(3.5f), paint)
        canvas.drawCircle(craneX + d(7f), railY + d(8f), d(3.5f), paint)
        paint.strokeCap = Paint.Cap.BUTT
    }

    private fun drawBuildingBlock(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        blockW: Float,
        blockH: Float,
        index: Int,
        angle: Float
    ) {
        canvas.save()
        canvas.rotate(angle * 57.29578f, centerX, centerY)

        val rect = RectF(
            centerX - blockW / 2f,
            centerY - blockH / 2f,
            centerX + blockW / 2f,
            centerY + blockH / 2f
        )
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = floorColors[index % floorColors.size]
        canvas.drawRect(rect, paint)

        paint.color = Color.argb(90, 255, 255, 255)
        canvas.drawRect(rect.left, rect.top, rect.right, rect.top + d(5f), paint)
        paint.color = Color.argb(95, 22, 34, 57)
        canvas.drawRect(rect.left, rect.bottom - d(6f), rect.right, rect.bottom, paint)

        val insetX = blockW * 0.10f
        val columns = if (blockW < d(58f)) 2 else 3
        val gapX = blockW * 0.045f
        val windowW = (blockW - insetX * 2f - gapX * (columns - 1)) / columns
        val windowH = blockH * 0.25f
        val gapY = blockH * 0.10f
        val firstY = centerY - blockH * 0.29f
        for (row in 0..1) {
            for (col in 0 until columns) {
                val left = rect.left + insetX + col * (windowW + gapX)
                val top = firstY + row * (windowH + gapY)
                val window = RectF(left, top, left + windowW, top + windowH)
                paint.color = Color.rgb(34, 50, 78)
                canvas.drawRect(window, paint)
                val glassInset = max(d(2f), windowW * 0.08f)
                val inner = RectF(
                    window.left + glassInset,
                    window.top + glassInset,
                    window.right - glassInset,
                    window.bottom - glassInset
                )
                paint.color = if ((index + row + col) % 4 == 0) {
                    Color.rgb(250, 210, 135)
                } else {
                    Color.rgb(171, 220, 237)
                }
                canvas.drawRect(inner, paint)
                paint.color = Color.argb(80, 255, 255, 255)
                canvas.drawRect(inner.left, inner.top, inner.right, inner.top + d(2f), paint)
            }
        }

        paint.color = Color.argb(175, 27, 38, 63)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = d(2f)
        canvas.drawRect(rect, paint)
        paint.style = Paint.Style.FILL
        canvas.restore()
    }

    private fun updateSimulation() {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrame).coerceAtLeast(1L) / 1000f).coerceAtMost(0.035f)
        lastFrame = now

        if (!gameOver) {
            timeLeft -= dt
            if (timeLeft <= 0f) {
                timeLeft = 0f
                gameOver = true
                gameOverTitle = "Время вышло"
            } else {
                val frequency = 0.58f + min(score.toFloat(), 35f) * 0.003f
                val amplitude = width * 0.18f
                cranePhase += frequency * dt
                val baseCraneX = width * 0.5f + sin(cranePhase) * amplitude

                windCountdown -= dt
                if (windCountdown <= 0f && windRemaining <= 0f) {
                    windTotalDuration = 1.4f + Random.nextFloat() * 1.5f
                    windRemaining = windTotalDuration
                    windElapsed = 0f
                    windDirection = if (Random.nextBoolean()) 1f else -1f
                    windStrength = 0.9f + Random.nextFloat() * 0.8f
                    windCountdown = 7f + Random.nextFloat() * 7f
                }

                currentWindEnvelope = 0f
                var windAcceleration = 0f
                if (windRemaining > 0f) {
                    windElapsed += dt
                    val progress = (windElapsed / windTotalDuration).coerceIn(0f, 1f)
                    currentWindEnvelope = sin(progress * 3.1415926f).coerceAtLeast(0f)
                    windAcceleration = windDirection * windStrength * currentWindEnvelope
                    windRemaining = (windTotalDuration - windElapsed).coerceAtLeast(0f)
                }

                craneX = baseCraneX + windDirection * d(14f) * currentWindEnvelope
                val craneAcceleration =
                    -amplitude * frequency * frequency * sin(cranePhase) +
                    windAcceleration * d(115f)

                val desiredTowerTop = height * 0.59f
                cameraOffset = max(0f, desiredTowerTop - layers.last().top)
                val pivotY = d(116f)
                val targetCenterY = layers.last().top + cameraOffset - blockHeight * 0.5f - d(2f)
                val ropeLength = max(d(76f), targetCenterY - pivotY)
                val gravity = d(760f)
                val angularAcceleration =
                    -(gravity / ropeLength) * sin(pendulumAngle) -
                    (craneAcceleration / ropeLength) * cos(pendulumAngle) -
                    0.90f * pendulumVelocity
                pendulumVelocity = (pendulumVelocity + angularAcceleration * dt).coerceIn(-2.2f, 2.2f)
                pendulumAngle = (pendulumAngle + pendulumVelocity * dt).coerceIn(-0.52f, 0.52f)

                val half = layers.last().width() * 0.5f
                movingCenterX = (craneX + sin(pendulumAngle) * ropeLength)
                    .coerceIn(half + d(8f), width - half - d(8f))
                movingCenterY = pivotY + cos(pendulumAngle) * ropeLength
            }
        }

        val iterator = fallingBlocks.iterator()
        while (iterator.hasNext()) {
            val block = iterator.next()
            block.velocityY += d(1050f) * dt
            block.centerX += block.velocityX * dt
            block.centerY += block.velocityY * dt
            block.angle += block.angularVelocity * dt
            block.angularVelocity *= 0.995f
            if (block.centerY - blockHeight * 0.5f > height + d(20f)) iterator.remove()
        }
    }

    private fun dropBlock() {
        if (!initialized) initialize()
        if (!initialized) return
        if (gameOver) {
            resetGame()
            return
        }

        val previous = layers.last()
        val activeWidth = previous.width()
        val movingLeft = movingCenterX - activeWidth * 0.5f
        val movingRight = movingCenterX + activeWidth * 0.5f
        val overlapLeft = max(previous.left, movingLeft)
        val overlapRight = min(previous.right, movingRight)
        val overlapWidth = (overlapRight - overlapLeft).coerceAtLeast(0f)
        val overlapRatio = (overlapWidth / activeWidth).coerceIn(0f, 1f)
        val minimumOverlapRatio = 0.56f
        val minimumFloorWidth = d(28f)

        if (overlapRatio < minimumOverlapRatio || overlapWidth < minimumFloorWidth) {
            fallingBlocks.add(
                FallingBlock(
                    movingCenterX,
                    movingCenterY,
                    sin(pendulumAngle) * d(135f) + windDirection * currentWindEnvelope * d(35f),
                    d(35f),
                    pendulumAngle * 0.35f,
                    -pendulumVelocity * 0.8f,
                    activeWidth
                )
            )
            mistakes++
            lastBonus = 0f
            if (mistakes >= maxMistakes) {
                gameOver = true
                gameOverTitle = "Лимит ошибок исчерпан"
            } else {
                pendulumAngle = if (movingCenterX < previous.centerX()) -0.18f else 0.18f
                pendulumVelocity = if (movingCenterX < previous.centerX()) 0.55f else -0.55f
            }
        } else {
            // The visible next floor is exactly the part that overlaps the previous floor.
            val accuracy = ((overlapRatio - minimumOverlapRatio) / (1f - minimumOverlapRatio))
                .coerceIn(0f, 1f)
            val bonus = 0.5f + accuracy * 2.5f
            val top = previous.top - blockHeight
            layers.add(RectF(overlapLeft, top, overlapRight, top + blockHeight))
            score++
            lastBonus = bonus
            timeLeft = min(maxTime, timeLeft + bonus)
            pendulumAngle = if (Random.nextBoolean()) -0.11f else 0.11f
            pendulumVelocity = if (Random.nextBoolean()) 0.42f else -0.42f
        }

        lastFrame = SystemClock.uptimeMillis()
        invalidate()
    }

    private fun drawHud(canvas: Canvas) {
        val w = width.toFloat()
        paint.color = Color.argb(150, 17, 26, 49)
        canvas.drawRoundRect(RectF(d(12f), d(9f), w - d(12f), d(94f)), d(15f), d(15f), paint)

        drawCenteredText(canvas, "Этажей: " + score, w * 0.5f, d(32f), 21f, Color.WHITE)
        drawCenteredText(canvas, "Время: " + timeLeft.toInt() + "с", w * 0.26f, d(58f), 14f, Color.WHITE)
        drawCenteredText(canvas, "Ошибки: " + mistakes + "/" + maxMistakes, w * 0.74f, d(58f), 14f, Color.WHITE)

        val bar = RectF(d(25f), d(70f), w - d(25f), d(76f))
        paint.color = Color.argb(100, 255, 255, 255)
        canvas.drawRoundRect(bar, d(3f), d(3f), paint)
        val progress = (timeLeft / maxTime).coerceIn(0f, 1f)
        paint.color = if (timeLeft <= 10f) Color.rgb(241, 113, 106) else Color.rgb(114, 221, 175)
        canvas.drawRoundRect(RectF(bar.left, bar.top, bar.left + bar.width() * progress, bar.bottom), d(3f), d(3f), paint)

        val bonusTenths = (lastBonus * 10f).toInt()
        val bonusText = if (windRemaining > 0f) {
            if (windDirection < 0f) "Порыв ветра: ←" else "Порыв ветра: →"
        } else if (lastBonus > 0f) {
            "Точность: +" + (bonusTenths / 10) + "," + (bonusTenths % 10) + "с"
        } else {
            "Целься в перекрытие"
        }
        drawCenteredText(canvas, bonusText, w * 0.5f, d(91f), 11f, Color.rgb(236, 226, 190))
    }

    private fun drawGameOver(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.color = Color.argb(205, 15, 23, 43)
        canvas.drawRoundRect(RectF(w * 0.10f, h * 0.39f, w * 0.90f, h * 0.62f), d(18f), d(18f), paint)
        drawCenteredText(canvas, gameOverTitle, w * 0.5f, h * 0.47f, 21f, Color.WHITE)
        drawCenteredText(canvas, "Построено этажей: " + score, w * 0.5f, h * 0.52f, 14f, Color.rgb(226, 235, 248))
        drawCenteredText(canvas, "Коснись, чтобы начать заново", w * 0.5f, h * 0.57f, 12f, Color.rgb(226, 235, 248))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            dropBlock()
            performClick()
            return true
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

private class PonyJumpView(context: Context) : ArcadeView(context) {
    private data class Platform(val x: Float, var y: Float, val width: Float)

    private val pony = loadMovie("pony31.gif")
    private val platforms = mutableListOf<Platform>()
    private var playerX = 0f
    private var playerY = 0f
    private var playerVelocityY = 0f
    private var direction = 0f
    private var lastFrame = 0L
    private var bestHeight = 0f
    private var started = false
    private var gameOver = false
    private var initialized = false
    private var animationStart = SystemClock.uptimeMillis()
    private val playerSize get() = d(58f)
    // Keep platform-to-platform horizontal travel within a reachable jump,
    // regardless of the available screen width.
    private val maxPlatformStepX get() = min(d(112f), width * 0.22f)

    private fun nextPlatformX(previous: Platform, newWidth: Float): Float {
        val maxX = (width - newWidth).coerceAtLeast(0f)
        val previousCenter = previous.x + previous.width / 2f
        val offset = (Random.nextFloat() * 2f - 1f) * maxPlatformStepX
        return (previousCenter + offset - newWidth / 2f).coerceIn(0f, maxX)
    }

    private fun resetGame() {
        platforms.clear()
        playerX = width * 0.5f
        playerY = height * 0.68f
        playerVelocityY = -d(650f)
        direction = 0f
        bestHeight = 0f
        started = true
        gameOver = false
        initialized = width > 0 && height > 0
        val gap = d(108f)
        var y = height - d(55f)
        var previous: Platform? = null
        repeat(7) { index ->
            val platformWidth = d(if (index < 3) 84f else 70f)
            val x = previous?.let { nextPlatformX(it, platformWidth) }
                ?: (playerX - platformWidth / 2f).coerceIn(0f, (width - platformWidth).coerceAtLeast(0f))
            val current = Platform(x, y, platformWidth)
            platforms.add(current)
            previous = current
            y -= gap + Random.nextFloat() * d(28f)
        }
        lastFrame = SystemClock.uptimeMillis()
        animationStart = lastFrame
        invalidate()
    }

    private fun initializeIfNeeded() {
        if (!initialized && width > 0 && height > 0) resetGame()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        initializeIfNeeded()
        val w = width.toFloat()
        val h = height.toFloat()
        drawBackground(canvas, Color.rgb(135, 211, 232), Color.rgb(239, 249, 242))
        paint.color = Color.argb(130, 255, 255, 255)
        canvas.drawOval(w * 0.05f, h * 0.16f, w * 0.34f, h * 0.22f, paint)
        canvas.drawOval(w * 0.65f, h * 0.32f, w * 0.94f, h * 0.39f, paint)

        platforms.forEachIndexed { index, platform ->
            paint.color = if (index % 4 == 0) Color.rgb(237, 177, 105) else Color.rgb(78, 171, 126)
            canvas.drawRoundRect(
                RectF(platform.x, platform.y, platform.x + platform.width, platform.y + d(13f)),
                d(6f), d(6f), paint
            )
        }
        val ponyRect = RectF(
            playerX - playerSize / 2f,
            playerY - playerSize / 2f,
            playerX + playerSize / 2f,
            playerY + playerSize / 2f
        )
        drawMovie(canvas, pony, ponyRect, SystemClock.uptimeMillis() - animationStart)
        drawCenteredText(canvas, "Высота: ${(bestHeight / density).toInt()}", w / 2f, d(35f), 20f, Color.rgb(35, 82, 99))

        // Touch zones are shown subtly so the controls are discoverable.
        paint.color = Color.argb(55, 24, 76, 94)
        canvas.drawCircle(d(55f), h - d(56f), d(36f), paint)
        canvas.drawCircle(w - d(55f), h - d(56f), d(36f), paint)
        drawCenteredText(canvas, "←", d(55f), h - d(48f), 28f, Color.WHITE)
        drawCenteredText(canvas, "→", w - d(55f), h - d(48f), 28f, Color.WHITE)

        if (gameOver) {
            paint.color = Color.argb(160, 22, 43, 52)
            canvas.drawRoundRect(RectF(w * 0.10f, h * 0.37f, w * 0.90f, h * 0.65f), d(18f), d(18f), paint)
            drawCenteredText(canvas, "Падение!", w / 2f, h * 0.48f, 26f, Color.WHITE)
            drawCenteredText(canvas, "Высота: ${(bestHeight / density).toInt()} · коснись для повтора", w / 2f, h * 0.56f, 12f, Color.WHITE)
        } else {
            updatePhysics()
            postInvalidateOnAnimation()
        }
    }

    private fun updatePhysics() {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrame).coerceAtLeast(1L) / 1000f).coerceAtMost(0.04f)
        lastFrame = now
        val oldBottom = playerY + playerSize * 0.38f
        playerX += direction * d(290f) * dt
        if (playerX < -playerSize / 2f) playerX = width + playerSize / 2f
        if (playerX > width + playerSize / 2f) playerX = -playerSize / 2f

        playerVelocityY += d(1450f) * dt
        playerY += playerVelocityY * dt
        val newBottom = playerY + playerSize * 0.38f
        if (playerVelocityY > 0f) {
            val landed = platforms.firstOrNull { platform ->
                oldBottom <= platform.y + d(4f) && newBottom >= platform.y &&
                    playerX + playerSize * 0.35f > platform.x &&
                    playerX - playerSize * 0.35f < platform.x + platform.width
            }
            if (landed != null) {
                playerY = landed.y - playerSize * 0.38f
                playerVelocityY = -d(650f)
            }
        }

        val cameraLine = height * 0.38f
        if (playerY < cameraLine) {
            val shift = cameraLine - playerY
            playerY = cameraLine
            platforms.forEach { it.y += shift }
            bestHeight += shift
            var topPlatform = platforms.minByOrNull { it.y }
            var currentTop = topPlatform?.y ?: 0f
            while (currentTop > -d(120f) && platforms.size < 12) {
                val platformWidth = d(Random.nextInt(58, 88).toFloat())
                val gap = d(Random.nextInt(94, 132).toFloat())
                currentTop -= gap
                val x = topPlatform?.let { nextPlatformX(it, platformWidth) }
                    ?: (width - platformWidth).coerceAtLeast(0f) / 2f
                val next = Platform(x, currentTop, platformWidth)
                platforms.add(next)
                topPlatform = next
            }
        }
        platforms.removeAll { it.y > height + d(40f) }
        if (playerY - playerSize / 2f > height + d(30f)) gameOver = true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (gameOver) {
                    resetGame()
                    return true
                }
                if (!started) resetGame()
                direction = when {
                    event.x < width * 0.42f -> -1f
                    event.x > width * 0.58f -> 1f
                    else -> 0f
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                direction = 0f
                performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
