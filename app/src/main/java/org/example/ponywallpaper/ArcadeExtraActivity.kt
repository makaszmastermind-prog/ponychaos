package org.example.ponywallpaper

import android.app.Activity
import android.content.Context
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
        val (title, hint, view) = when (game) {
            GAME_TOWER -> Triple(
                "Башня с крана",
                "Нажми на экран, чтобы отпустить качающийся этаж. Старайся попасть точно.",
                TowerStackView(this)
            )
            GAME_JUMP -> Triple(
                "Pony Jump",
                "Удерживай левую или правую часть экрана, чтобы двигаться. Пони прыгает автоматически.",
                PonyJumpView(this)
            )
            else -> Triple(
                "Flappy Pegasus",
                "Касайся экрана, чтобы махать крыльями и пролетать между трубами.",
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
            textSize = 21f
            setTextColor(Color.rgb(28, 54, 68))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        header.addView(back, LinearLayout.LayoutParams(dp(82), dp(48)))
        header.addView(heading, LinearLayout.LayoutParams(0, dp(48), 1f))
        header.addView(View(this), LinearLayout.LayoutParams(dp(82), dp(48)))
        root.addView(header, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        root.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val footer = TextView(this).apply {
            text = hint
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(65, 87, 100))
            setPadding(dp(8), dp(6), dp(8), dp(5))
        }
        root.addView(footer, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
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

        val bird = RectF(birdX - d(20f), birdY - d(15f), birdX + d(20f), birdY + d(15f))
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
    private val layers = mutableListOf<RectF>()
    private var movingX = 0f
    private var movingDirection = 1f
    private var currentWidth = 0f
    private var blockHeight = 0f
    private var currentY = 0f
    private var lastFrame = 0L
    private var score = 0
    private var cameraOffset = 0f
    private var initialized = false
    private var gameOver = false

    private fun resetGame() {
        layers.clear()
        score = 0
        cameraOffset = 0f
        gameOver = false
        initialized = false
        lastFrame = SystemClock.uptimeMillis()
        invalidate()
    }

    private fun initialize() {
        if (initialized || width <= 0 || height <= 0) return
        val baseWidth = width * 0.60f
        blockHeight = d(26f)
        val baseTop = height - d(64f)
        layers.add(RectF((width - baseWidth) / 2f, baseTop, (width + baseWidth) / 2f, baseTop + blockHeight))
        currentWidth = baseWidth
        movingX = -currentWidth
        currentY = baseTop - blockHeight
        initialized = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        initialize()
        val w = width.toFloat()
        val h = height.toFloat()
        drawBackground(canvas, Color.rgb(27, 38, 63), Color.rgb(105, 89, 128))
        paint.color = Color.argb(35, 255, 255, 255)
        for (i in 0..7) canvas.drawCircle(w * ((i * 37 % 100) / 100f), h * ((i * 19 % 85) / 100f), d(2f), paint)
        if (!initialized) return

        cameraOffset = max(0f, h * 0.40f - layers.last().top)
        val colors = intArrayOf(
            Color.rgb(87, 191, 181), Color.rgb(244, 179, 110), Color.rgb(231, 126, 128),
            Color.rgb(132, 167, 224), Color.rgb(183, 143, 207), Color.rgb(126, 196, 143)
        )
        layers.forEachIndexed { index, rect ->
            val visible = RectF(rect.left, rect.top + cameraOffset, rect.right, rect.bottom + cameraOffset)
            if (visible.bottom >= 0f && visible.top <= h) {
                paint.color = colors[index % colors.size]
                canvas.drawRoundRect(visible, d(4f), d(4f), paint)
                paint.color = Color.argb(65, 255, 255, 255)
                canvas.drawRect(visible.left + d(4f), visible.top + d(4f), visible.right - d(4f), visible.top + d(7f), paint)
            }
        }

        if (!gameOver) {
            val top = currentY + cameraOffset
            paint.color = Color.rgb(213, 219, 228)
            paint.strokeWidth = d(3f)
            canvas.drawLine(movingX + currentWidth / 2f, 0f, movingX + currentWidth / 2f, top - d(8f), paint)
            paint.color = Color.rgb(248, 185, 90)
            canvas.drawRoundRect(RectF(movingX, top, movingX + currentWidth, top + blockHeight), d(5f), d(5f), paint)
        }

        drawCenteredText(canvas, "Этажей: $score", w / 2f, d(38f), 24f, Color.WHITE)
        if (gameOver) {
            paint.color = Color.argb(175, 17, 25, 42)
            canvas.drawRoundRect(RectF(w * 0.12f, h * 0.36f, w * 0.88f, h * 0.64f), d(18f), d(18f), paint)
            drawCenteredText(canvas, "Башня обрушилась", w / 2f, h * 0.47f, 23f, Color.WHITE)
            drawCenteredText(canvas, "Этажей: $score · коснись для повтора", w / 2f, h * 0.55f, 13f, Color.WHITE)
        } else {
            updateSwing()
            postInvalidateOnAnimation()
        }
    }

    private fun updateSwing() {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrame).coerceAtLeast(1L) / 1000f).coerceAtMost(0.04f)
        lastFrame = now
        val speed = d(260f + score * 3f)
        movingX += movingDirection * speed * dt
        val minX = d(4f)
        val maxX = width - currentWidth - d(4f)
        if (movingX <= minX) { movingX = minX; movingDirection = 1f }
        if (movingX >= maxX) { movingX = maxX; movingDirection = -1f }
    }

    private fun dropBlock() {
        if (!initialized) initialize()
        if (!initialized) return
        if (gameOver) { resetGame(); return }
        val previous = layers.last()
        val left = max(previous.left, movingX)
        val right = min(previous.right, movingX + currentWidth)
        val overlap = right - left
        if (overlap < d(11f)) {
            gameOver = true
            invalidate()
            return
        }
        val top = previous.top - blockHeight
        layers.add(RectF(left, top, right, top + blockHeight))
        currentWidth = overlap
        movingX = left
        currentY = top - blockHeight
        score++
        movingDirection = if (Random.nextBoolean()) 1f else -1f
        lastFrame = SystemClock.uptimeMillis()
        invalidate()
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
