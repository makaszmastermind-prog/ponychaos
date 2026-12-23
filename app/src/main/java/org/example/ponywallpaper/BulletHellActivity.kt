package org.example.ponywallpaper

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Offline vertical fantasy shoot-'em-up. All effects are abstract stars and crystals;
 * this screen is independent from the live-wallpaper renderer.
 */
class BulletHellActivity : Activity() {
    private lateinit var game: StarDefenderView
    private lateinit var status: TextView
    private lateinit var pulseButton: TextView
    private val prefs by lazy { getSharedPreferences("pony_chaos_records", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(10), dp(6), dp(10), dp(8))
            setBackgroundColor(Color.rgb(12, 18, 43))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(this).apply {
            text = "← Игры"
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setOnClickListener { finish() }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(76), dp(44)))
        header.addView(TextView(this).apply {
            text = "Pony Star Defender"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(225, 238, 255))
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        val rulesButton = TextView(this).apply {
            text = "Правила"
            textSize = 13f
            setTextColor(Color.rgb(164, 211, 255))
            gravity = Gravity.CENTER
            setOnClickListener {
                AlertDialog.Builder(this@BulletHellActivity)
                    .setTitle("Правила — Pony Star Defender")
                    .setMessage("Веди пальцем по игровому полю, чтобы двигать кораблик. Он стреляет автоматически. Собирай звёзды и уклоняйся от магических зарядов. Когда шкала импульса заполнится, нажми кнопку «Импульс». Кнопка «Пауза» останавливает игру, а «Заново» начинает новую попытку.")
                    .setPositiveButton("Понятно", null)
                    .show()
            }
        }
        header.addView(rulesButton, LinearLayout.LayoutParams(dp(76), dp(44)))
        root.addView(header, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)

        status = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(225, 238, 255))
            gravity = Gravity.CENTER
            setPadding(0, dp(3), 0, dp(5))
        }
        root.addView(status, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)

        game = StarDefenderView(this) { score, record, wave, lives, pulse ->
            if (record > prefs.getInt("star_defender_record", 0)) {
                prefs.edit().putInt("star_defender_record", record).apply()
            }
            status.text = "Очки: " + score + "   Рекорд: " + record +
                "   Волна: " + wave + "   ♥ " + lives
            pulseButton.text = if (pulse >= 100) "✦ ИМПУЛЬС ГОТОВ" else "✦ Импульс " + pulse + "%"
            pulseButton.isEnabled = pulse >= 100
            pulseButton.alpha = if (pulse >= 100) 1f else 0.55f
        }
        game.setRecord(prefs.getInt("star_defender_record", 0))
        root.addView(game, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply {
            topMargin = dp(2)
            bottomMargin = dp(6)
        })

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val pause = arcadeButton("Пауза") {
            val paused = game.togglePause()
            (it as TextView).text = if (paused) "Продолжить" else "Пауза"
        }
        actions.addView(pause, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
            rightMargin = dp(4)
        })
        pulseButton = arcadeButton("✦ Импульс 0%") { game.usePulse() }.apply {
            isEnabled = false
            alpha = 0.55f
        }
        actions.addView(pulseButton, LinearLayout.LayoutParams(0, dp(46), 1.35f).apply {
            leftMargin = dp(4)
            rightMargin = dp(4)
        })
        actions.addView(arcadeButton("Заново") {
            game.newGame()
            pause.text = "Пауза"
        }, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
            leftMargin = dp(4)
        })
        root.addView(actions, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        setContentView(root)
        game.post { game.newGame() }
    }

    override fun onPause() {
        super.onPause()
        if (::game.isInitialized) game.pauseForLifecycle()
    }

    override fun onResume() {
        super.onResume()
        if (::game.isInitialized) game.resumeForLifecycle()
    }

    override fun onDestroy() {
        if (::game.isInitialized) game.dispose()
        super.onDestroy()
    }

    private fun arcadeButton(label: String, action: (TextView) -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(46, 91, 145))
                cornerRadius = dp(10).toFloat()
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { action(this) }
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}

private data class SpaceStar(
    var x: Float,
    var y: Float,
    val radius: Float,
    val speed: Float,
    val phase: Float
)

private data class StarEnemy(
    var x: Float,
    var y: Float,
    val originX: Float,
    val radius: Float,
    var hp: Int,
    val maxHp: Int,
    val type: Int,
    val phase: Float,
    var age: Float = 0f,
    var fireTimer: Float = 0.8f
)

private data class StarBullet(
    var x: Float,
    var y: Float,
    val vx: Float,
    val vy: Float,
    val radius: Float,
    val enemy: Boolean
)

private data class StarPickup(var x: Float, var y: Float, var age: Float = 0f)

private class StarDefenderView(
    context: Context,
    private val onStatus: (Int, Int, Int, Int, Int) -> Unit
) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val handler = Handler(Looper.getMainLooper())

    private val stars = mutableListOf<SpaceStar>()
    private val enemies = mutableListOf<StarEnemy>()
    private val enemyBullets = mutableListOf<StarBullet>()
    private val playerBullets = mutableListOf<StarBullet>()
    private val pickups = mutableListOf<StarPickup>()

    private var playerX = 0f
    private var targetX = 0f
    private var playerY = 0f
    private var score = 0
    private var record = 0
    private var lives = 3
    private var wave = 1
    private var powerLevel = 1
    private var pulseCharge = 0f
    private var shotTimer = 0f
    private var spawnTimer = 0.6f
    private var elapsed = 0f
    private var nextBossTime = 32f
    private var invulnerable = 0f
    private var pulseFlash = 0f
    private var gameOver = false
    private var userPaused = false
    private var lifecyclePaused = false
    private var running = false
    private var lastFrame = 0L
    private var lastStatusTime = 0L

    private val loop = object : Runnable {
        override fun run() {
            if (!running || userPaused || lifecyclePaused || gameOver) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastFrame).coerceAtLeast(1L) / 1000f).coerceAtMost(0.035f)
            lastFrame = now
            updateGame(dt)
            invalidate()
            if (!gameOver && running && !userPaused && !lifecyclePaused) {
                handler.postDelayed(this, 16L)
            }
        }
    }

    init {
        isFocusable = true
        isClickable = true
    }

    private fun d(value: Float): Float = value * density

    fun setRecord(value: Int) {
        record = value.coerceAtLeast(0)
    }

    fun newGame() {
        handler.removeCallbacks(loop)
        score = 0
        lives = 3
        wave = 1
        powerLevel = 1
        pulseCharge = 0f
        shotTimer = 0f
        spawnTimer = 0.45f
        elapsed = 0f
        nextBossTime = 32f
        invulnerable = 1.2f
        pulseFlash = 0f
        gameOver = false
        userPaused = false
        enemies.clear()
        enemyBullets.clear()
        playerBullets.clear()
        pickups.clear()
        if (width > 0 && height > 0) {
            playerX = width * 0.5f
            targetX = playerX
            playerY = height * 0.84f
            createStars()
        }
        running = true
        lastFrame = SystemClock.uptimeMillis()
        publishStatus(true)
        if (!lifecyclePaused) handler.postDelayed(loop, 16L)
        invalidate()
    }

    private fun createStars() {
        stars.clear()
        repeat(85) {
            stars.add(
                SpaceStar(
                    Random.nextFloat() * width,
                    Random.nextFloat() * height,
                    d(Random.nextFloat() * 1.5f + 0.6f),
                    d(Random.nextFloat() * 24f + 15f),
                    Random.nextFloat() * 6.28f
                )
            )
        }
    }

    fun togglePause(): Boolean {
        if (gameOver) return false
        userPaused = !userPaused
        handler.removeCallbacks(loop)
        running = !userPaused
        if (!userPaused && !lifecyclePaused) startLoop()
        invalidate()
        return userPaused
    }

    fun pauseForLifecycle() {
        lifecyclePaused = true
        handler.removeCallbacks(loop)
        running = false
    }

    fun resumeForLifecycle() {
        lifecyclePaused = false
        if (!userPaused && !gameOver) startLoop()
    }

    fun dispose() {
        running = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun startLoop() {
        if (lifecyclePaused || userPaused || gameOver || width <= 0 || height <= 0) return
        handler.removeCallbacks(loop)
        running = true
        lastFrame = SystemClock.uptimeMillis()
        handler.postDelayed(loop, 16L)
    }

    fun usePulse() {
        if (pulseCharge < 100f || gameOver || userPaused) return
        pulseCharge = 0f
        pulseFlash = 0.55f
        enemyBullets.clear()
        val destroyed = mutableListOf<StarEnemy>()
        for (enemy in enemies) {
            enemy.hp -= if (enemy.type == 3) 24 else 3
            if (enemy.hp <= 0) destroyed.add(enemy)
        }
        for (enemy in destroyed) {
            enemies.remove(enemy)
            score += if (enemy.type == 3) 300 else 10
            if (enemy.type == 3) nextBossTime = elapsed + 42f
            dropPickup(enemy.x, enemy.y)
        }
        if (score > record) record = score
        publishStatus(true)
        invalidate()
    }

    private fun updateGame(dt: Float) {
        if (width <= 0 || height <= 0) return
        elapsed += dt
        wave = 1 + (elapsed / 22f).toInt()
        playerY = height * 0.84f
        val safeLeft = d(22f)
        val safeRight = (width - d(22f)).coerceAtLeast(safeLeft)
        playerX += (targetX.coerceIn(safeLeft, safeRight) - playerX) * min(1f, dt * 13f)
        invulnerable = max(0f, invulnerable - dt)
        pulseFlash = max(0f, pulseFlash - dt)

        for (star in stars) {
            star.y += star.speed * dt
            if (star.y > height) {
                star.y = -d(3f)
                star.x = Random.nextFloat() * width
            }
        }

        val bossAlive = enemies.any { it.type == 3 }
        if (!bossAlive && elapsed >= nextBossTime) {
            spawnBoss()
            nextBossTime = elapsed + 58f
        }

        if (!bossAlive) {
            spawnTimer -= dt
            val interval = max(0.32f, 1.05f - wave * 0.035f)
            if (spawnTimer <= 0f) {
                spawnEnemy()
                spawnTimer = interval * (0.72f + Random.nextFloat() * 0.55f)
            }
        }

        shotTimer -= dt
        if (shotTimer <= 0f) {
            firePlayerShots()
            shotTimer = max(0.105f, 0.19f - powerLevel * 0.012f)
        }

        val enemyIterator = enemies.iterator()
        while (enemyIterator.hasNext()) {
            val enemy = enemyIterator.next()
            enemy.age += dt
            if (enemy.type == 3) {
                enemy.x = width * 0.5f + sin(enemy.age * 0.85f) * width * 0.30f
                enemy.y = height * 0.12f + sin(enemy.age * 1.3f) * d(13f)
                enemy.fireTimer -= dt
                if (enemy.fireTimer <= 0f) {
                    fireBossPattern(enemy)
                    enemy.fireTimer = max(0.62f, 1.05f - wave * 0.012f)
                }
            } else {
                val speed = d(72f + wave * 7f + enemy.type * 13f)
                enemy.y += speed * dt
                enemy.x = enemy.originX + sin(enemy.age * (1.45f + enemy.type * 0.35f) + enemy.phase) *
                    d(20f + enemy.type * 9f)
                enemy.fireTimer -= dt
                if (enemy.fireTimer <= 0f && enemy.y < playerY - d(65f)) {
                    fireEnemyPattern(enemy)
                    enemy.fireTimer = max(0.72f, 1.8f - wave * 0.055f)
                }
            }
            if (enemy.type != 3 && enemy.y > height + d(42f)) enemyIterator.remove()
        }

        val shotIterator = playerBullets.iterator()
        while (shotIterator.hasNext()) {
            val shot = shotIterator.next()
            shot.x += shot.vx * dt
            shot.y += shot.vy * dt
            if (shot.y < -d(20f)) {
                shotIterator.remove()
                continue
            }
            val hit = enemies.firstOrNull { dx(shot.x, it.x) < it.radius + shot.radius &&
                dy(shot.y, it.y) < it.radius + shot.radius }
            if (hit != null) {
                hit.hp -= 1
                shotIterator.remove()
                if (hit.hp <= 0) {
                    enemies.remove(hit)
                    score += if (hit.type == 3) 350 else 10 + hit.type * 5
                    pulseCharge = min(100f, pulseCharge + if (hit.type == 3) 32f else 7f)
                    if (hit.type == 3) nextBossTime = elapsed + 44f
                    if (Random.nextFloat() < 0.24f || hit.type == 3) dropPickup(hit.x, hit.y)
                }
            }
        }

        val enemyShotIterator = enemyBullets.iterator()
        while (enemyShotIterator.hasNext()) {
            val bullet = enemyShotIterator.next()
            bullet.x += bullet.vx * dt
            bullet.y += bullet.vy * dt
            if (bullet.y > height + d(24f) || bullet.x < -d(24f) || bullet.x > width + d(24f)) {
                enemyShotIterator.remove()
                continue
            }
            if (invulnerable <= 0f && dx(bullet.x, playerX) < d(14f) + bullet.radius &&
                dy(bullet.y, playerY) < d(14f) + bullet.radius
            ) {
                enemyShotIterator.remove()
                damagePlayer()
            }
        }

        val pickupIterator = pickups.iterator()
        while (pickupIterator.hasNext()) {
            val pickup = pickupIterator.next()
            pickup.age += dt
            pickup.y += d(65f) * dt
            pickup.x += sin(pickup.age * 3f) * d(16f) * dt
            if (dx(pickup.x, playerX) < d(24f) && dy(pickup.y, playerY) < d(24f)) {
                powerLevel = min(3, powerLevel + 1)
                pulseCharge = min(100f, pulseCharge + 12f)
                score += 5
                pickupIterator.remove()
            } else if (pickup.y > height + d(20f)) {
                pickupIterator.remove()
            }
        }

        if (invulnerable <= 0f) {
            val collision = enemies.firstOrNull {
                dx(it.x, playerX) < it.radius + d(12f) && dy(it.y, playerY) < it.radius + d(12f)
            }
            if (collision != null) {
                damagePlayer()
                if (collision.type != 3) enemies.remove(collision)
            }
        }

        if (score > record) record = score
        if (SystemClock.uptimeMillis() - lastStatusTime >= 180L) publishStatus(false)
    }

    private fun spawnEnemy() {
        val maxType = min(2, (wave - 1) / 3)
        val type = Random.nextInt(maxType + 1)
        val radius = d(12f + type * 2f)
        val x = d(22f) + Random.nextFloat() * (width - d(44f)).coerceAtLeast(d(1f))
        val hp = 1 + type
        enemies.add(
            StarEnemy(
                x = x,
                y = -radius,
                originX = x,
                radius = radius,
                hp = hp,
                maxHp = hp,
                type = type,
                phase = Random.nextFloat() * 6.28f,
                fireTimer = 1.1f + Random.nextFloat()
            )
        )
    }

    private fun spawnBoss() {
        val hp = 65 + wave * 9
        enemies.add(
            StarEnemy(
                x = width * 0.5f,
                y = height * 0.12f,
                originX = width * 0.5f,
                radius = d(35f),
                hp = hp,
                maxHp = hp,
                type = 3,
                phase = 0f,
                fireTimer = 1.0f
            )
        )
        publishStatus(true)
    }

    private fun firePlayerShots() {
        val speed = d(530f)
        val y = playerY - d(17f)
        when (powerLevel) {
            1 -> playerBullets.add(StarBullet(playerX, y, 0f, -speed, d(4f), false))
            2 -> {
                playerBullets.add(StarBullet(playerX - d(8f), y, -d(18f), -speed, d(4f), false))
                playerBullets.add(StarBullet(playerX + d(8f), y, d(18f), -speed, d(4f), false))
            }
            else -> {
                playerBullets.add(StarBullet(playerX, y, 0f, -speed, d(4.5f), false))
                playerBullets.add(StarBullet(playerX - d(17f), y + d(5f), -d(28f), -speed, d(4f), false))
                playerBullets.add(StarBullet(playerX + d(17f), y + d(5f), d(28f), -speed, d(4f), false))
            }
        }
    }

    private fun fireEnemyPattern(enemy: StarEnemy) {
        val count = when (enemy.type) {
            0 -> 1
            1 -> 3
            else -> 5
        }
        fireAimedFan(enemy.x, enemy.y, count, d(120f + wave * 5f), 0.18f)
    }

    private fun fireBossPattern(boss: StarEnemy) {
        val count = if (wave % 2 == 0) 7 else 5
        fireAimedFan(boss.x, boss.y + boss.radius * 0.45f, count, d(138f + wave * 3f), 0.16f)
    }

    private fun fireAimedFan(x: Float, y: Float, count: Int, speed: Float, spread: Float) {
        val base = atan2(playerY - y, playerX - x)
        for (i in 0 until count) {
            val offset = (i - (count - 1) / 2f) * spread
            val angle = base + offset
            enemyBullets.add(
                StarBullet(
                    x, y,
                    cos(angle) * speed,
                    sin(angle) * speed,
                    d(if (count > 5) 5f else 4.5f),
                    true
                )
            )
        }
    }

    private fun dropPickup(x: Float, y: Float) {
        pickups.add(StarPickup(x, y))
    }

    private fun damagePlayer() {
        if (invulnerable > 0f || gameOver) return
        lives--
        invulnerable = 1.45f
        if (lives <= 0) {
            lives = 0
            gameOver = true
            running = false
            handler.removeCallbacks(loop)
        }
        publishStatus(true)
    }

    private fun publishStatus(force: Boolean) {
        lastStatusTime = SystemClock.uptimeMillis()
        onStatus(score, record, wave, lives, pulseCharge.toInt().coerceIn(0, 100))
    }

    private fun dx(a: Float, b: Float): Float = kotlin.math.abs(a - b)
    private fun dy(a: Float, b: Float): Float = kotlin.math.abs(a - b)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        playerX = w * 0.5f
        targetX = playerX
        playerY = h * 0.84f
        createStars()
        if (running && !lifecyclePaused && !userPaused && !gameOver) startLoop()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawSpace(canvas)
        for (enemy in enemies) drawEnemy(canvas, enemy)
        for (bullet in playerBullets) drawPlayerBullet(canvas, bullet)
        for (bullet in enemyBullets) drawEnemyBullet(canvas, bullet)
        for (pickup in pickups) drawPickup(canvas, pickup)
        drawPlayer(canvas)

        if (pulseFlash > 0f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = d(4f)
            paint.color = Color.argb((pulseFlash / 0.55f * 180f).toInt().coerceIn(0, 180), 105, 235, 255)
            val radius = d(70f) * (1f - pulseFlash / 0.55f) + d(12f)
            canvas.drawCircle(playerX, playerY, radius, paint)
            paint.style = Paint.Style.FILL
        }

        val boss = enemies.firstOrNull { it.type == 3 }
        if (boss != null) {
            val barWidth = width * 0.62f
            val left = (width - barWidth) / 2f
            paint.color = Color.argb(150, 255, 255, 255)
            canvas.drawRoundRect(RectF(left, d(12f), left + barWidth, d(20f)), d(5f), d(5f), paint)
            paint.color = Color.rgb(255, 105, 165)
            val fraction = (boss.hp.toFloat() / boss.maxHp).coerceIn(0f, 1f)
            canvas.drawRoundRect(RectF(left, d(12f), left + barWidth * fraction, d(20f)), d(5f), d(5f), paint)
            drawText(canvas, "БОСС", width * 0.5f, d(37f), 11f, Color.WHITE)
        }

        if (userPaused || lifecyclePaused) {
            drawOverlay(canvas, "Пауза", "Нажми «Продолжить», чтобы вернуться")
        } else if (gameOver) {
            drawOverlay(canvas, "Полёт окончен", "Очки: " + score + "   Рекорд: " + record + "\nНажми «Заново» для новой попытки")
        }
    }

    private fun drawSpace(canvas: Canvas) {
        paint.shader = android.graphics.LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            Color.rgb(12, 19, 51), Color.rgb(40, 27, 82),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null

        paint.color = Color.argb(22, 111, 130, 255)
        canvas.drawCircle(width * 0.18f, height * 0.28f, width * 0.32f, paint)
        paint.color = Color.argb(18, 255, 87, 173)
        canvas.drawCircle(width * 0.86f, height * 0.58f, width * 0.28f, paint)

        val now = SystemClock.uptimeMillis() / 180L
        for (star in stars) {
            val alpha = (100 + 100 * (0.5f + 0.5f * sin(star.phase + now * 0.035f))).toInt().coerceIn(70, 200)
            paint.color = Color.argb(alpha, 220, 236, 255)
            canvas.drawCircle(star.x, star.y, star.radius, paint)
        }
    }

    private fun drawEnemy(canvas: Canvas, enemy: StarEnemy) {
        if (enemy.type == 3) {
            path.reset()
            path.moveTo(enemy.x, enemy.y - enemy.radius * 1.2f)
            path.lineTo(enemy.x + enemy.radius * 1.45f, enemy.y - enemy.radius * 0.25f)
            path.lineTo(enemy.x + enemy.radius * 0.8f, enemy.y + enemy.radius * 0.92f)
            path.lineTo(enemy.x - enemy.radius * 0.8f, enemy.y + enemy.radius * 0.92f)
            path.lineTo(enemy.x - enemy.radius * 1.45f, enemy.y - enemy.radius * 0.25f)
            path.close()
            paint.color = Color.rgb(162, 73, 185)
            canvas.drawPath(path, paint)
            paint.color = Color.rgb(255, 141, 211)
            canvas.drawCircle(enemy.x, enemy.y, enemy.radius * 0.48f, paint)
            paint.color = Color.WHITE
            canvas.drawCircle(enemy.x, enemy.y, enemy.radius * 0.19f, paint)
            return
        }

        val colors = intArrayOf(
            Color.rgb(76, 195, 220),
            Color.rgb(171, 112, 231),
            Color.rgb(255, 155, 94)
        )
        paint.color = colors[enemy.type]
        path.reset()
        path.moveTo(enemy.x, enemy.y - enemy.radius)
        path.lineTo(enemy.x + enemy.radius, enemy.y)
        path.lineTo(enemy.x, enemy.y + enemy.radius)
        path.lineTo(enemy.x - enemy.radius, enemy.y)
        path.close()
        canvas.drawPath(path, paint)
        paint.color = Color.argb(190, 255, 255, 255)
        canvas.drawCircle(enemy.x, enemy.y, enemy.radius * 0.22f, paint)
        if (enemy.maxHp > 1) {
            val bar = enemy.radius * 1.6f
            paint.color = Color.argb(125, 10, 15, 40)
            canvas.drawRect(enemy.x - bar / 2, enemy.y - enemy.radius - d(5f),
                enemy.x + bar / 2, enemy.y - enemy.radius - d(2f), paint)
            paint.color = Color.rgb(128, 245, 196)
            canvas.drawRect(enemy.x - bar / 2, enemy.y - enemy.radius - d(5f),
                enemy.x - bar / 2 + bar * enemy.hp / enemy.maxHp, enemy.y - enemy.radius - d(2f), paint)
        }
    }

    private fun drawPlayerBullet(canvas: Canvas, bullet: StarBullet) {
        paint.color = Color.argb(90, 111, 238, 255)
        canvas.drawCircle(bullet.x, bullet.y, bullet.radius * 2.2f, paint)
        paint.color = Color.rgb(188, 252, 255)
        canvas.drawCircle(bullet.x, bullet.y, bullet.radius, paint)
    }

    private fun drawEnemyBullet(canvas: Canvas, bullet: StarBullet) {
        paint.color = Color.argb(105, 255, 95, 164)
        canvas.drawCircle(bullet.x, bullet.y, bullet.radius * 2.1f, paint)
        paint.color = Color.rgb(255, 176, 204)
        canvas.drawCircle(bullet.x, bullet.y, bullet.radius, paint)
    }

    private fun drawPickup(canvas: Canvas, pickup: StarPickup) {
        val pulse = 1f + sin(pickup.age * 6f) * 0.12f
        paint.color = Color.argb(70, 255, 231, 110)
        canvas.drawCircle(pickup.x, pickup.y, d(14f) * pulse, paint)
        drawText(canvas, "✦", pickup.x, pickup.y + d(6f), 19f, Color.rgb(255, 239, 143))
    }

    private fun drawPlayer(canvas: Canvas) {
        if (invulnerable > 0f && (SystemClock.uptimeMillis() / 90L) % 2L == 0L) return
        val r = d(15f)
        path.reset()
        path.moveTo(playerX, playerY - r * 1.5f)
        path.lineTo(playerX + r * 0.95f, playerY + r * 0.85f)
        path.lineTo(playerX, playerY + r * 0.42f)
        path.lineTo(playerX - r * 0.95f, playerY + r * 0.85f)
        path.close()
        paint.color = Color.rgb(74, 205, 235)
        canvas.drawPath(path, paint)

        path.reset()
        path.moveTo(playerX - r * 0.55f, playerY + r * 0.35f)
        path.lineTo(playerX - r * 1.55f, playerY + r * 0.85f)
        path.lineTo(playerX - r * 0.72f, playerY - r * 0.25f)
        path.close()
        canvas.drawPath(path, paint)
        path.reset()
        path.moveTo(playerX + r * 0.55f, playerY + r * 0.35f)
        path.lineTo(playerX + r * 1.55f, playerY + r * 0.85f)
        path.lineTo(playerX + r * 0.72f, playerY - r * 0.25f)
        path.close()
        canvas.drawPath(path, paint)

        paint.color = Color.WHITE
        canvas.drawOval(RectF(playerX - r * 0.30f, playerY - r * 0.62f,
            playerX + r * 0.30f, playerY + r * 0.08f), paint)
        paint.color = Color.rgb(255, 177, 105)
        canvas.drawCircle(playerX, playerY + r * 0.9f, r * 0.18f, paint)

        if (invulnerable > 0f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = d(2f)
            paint.color = Color.argb(135, 117, 230, 255)
            canvas.drawCircle(playerX, playerY, d(23f), paint)
            paint.style = Paint.Style.FILL
        }
    }

    private fun drawOverlay(canvas: Canvas, title: String, subtitle: String) {
        paint.color = Color.argb(190, 6, 12, 34)
        canvas.drawRoundRect(
            RectF(width * 0.08f, height * 0.39f, width * 0.92f, height * 0.61f),
            d(18f), d(18f), paint
        )
        drawText(canvas, title, width * 0.5f, height * 0.47f, 25f, Color.WHITE)
        paint.color = Color.rgb(220, 231, 255)
        paint.textSize = d(12f)
        paint.textAlign = Paint.Align.CENTER
        val parts = subtitle.split("\n")
        for (i in parts.indices) {
            canvas.drawText(parts[i], width * 0.5f, height * 0.52f + i * d(17f), paint)
        }
    }

    private fun drawText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int) {
        paint.color = color
        paint.textSize = d(size)
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.DEFAULT_BOLD
        canvas.drawText(text, x, y, paint)
        paint.typeface = Typeface.DEFAULT
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                targetX = event.x.coerceIn(d(18f), (width - d(18f)).coerceAtLeast(d(18f)))
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                targetX = event.x.coerceIn(d(18f), (width - d(18f)).coerceAtLeast(d(18f)))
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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!userPaused && !gameOver) startLoop()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(loop)
        running = false
        super.onDetachedFromWindow()
    }
}
