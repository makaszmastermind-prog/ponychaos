package org.example.ponywallpaper

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Piece
import com.github.bhlangonijr.chesslib.Side
import com.github.bhlangonijr.chesslib.Square
import com.github.bhlangonijr.chesslib.move.Move
import fr.axl_lvy.stockfish_multiplatform.getStockfish
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.min
import kotlin.random.Random

/**
 * Standalone offline mini-games. These activities never access the wallpaper renderer.
 */
class SnakeActivity : Activity() {
    private lateinit var board: SnakeBoardView
    private lateinit var scoreLabel: TextView
    private lateinit var pauseButton: TextView
    private val prefs by lazy { getSharedPreferences("pony_chaos_records", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = gameRoot()
        root.addView(gameHeader("Змейка"), fullWrap())
        root.addView(gameButton("Правила", 14f) {
            AlertDialog.Builder(this)
                .setTitle("Правила — Змейка")
                .setMessage("Управляй змейкой четырьмя стрелками и собирай еду. За каждую еду змейка становится длиннее и получает 10 очков. Нельзя врезаться в стены или в собственное тело. Кнопка «Пауза» останавливает движение, «Заново» начинает новую партию.")
                .setPositiveButton("Понятно", null)
                .show()
        }, fullWrap().apply { bottomMargin = dp(6) })
        scoreLabel = gameLabel("", 16f, Color.rgb(35, 54, 68), true)
        root.addView(scoreLabel, fullWrap().apply { bottomMargin = dp(6) })

        board = SnakeBoardView(this) { score, record, finished ->
            if (record > prefs.getInt("snake_record", 0)) {
                prefs.edit().putInt("snake_record", record).apply()
            }
            scoreLabel.text = "Очки: " + score + "   Рекорд: " + record +
                if (finished) "   ·   Игра окончена" else ""
        }
        board.setRecord(prefs.getInt("snake_record", 0))
        root.addView(board, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply {
            topMargin = dp(4)
            bottomMargin = dp(8)
        })

        val pad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        pad.addView(directionButton("↑") { board.changeDirection(SnakeDirection.UP) },
            LinearLayout.LayoutParams(dp(72), dp(48)).apply { bottomMargin = dp(4) })
        val middle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        middle.addView(directionButton("←") { board.changeDirection(SnakeDirection.LEFT) },
            LinearLayout.LayoutParams(dp(72), dp(48)).apply { rightMargin = dp(4) })
        middle.addView(directionButton("→") { board.changeDirection(SnakeDirection.RIGHT) },
            LinearLayout.LayoutParams(dp(72), dp(48)).apply { leftMargin = dp(4) })
        pad.addView(middle)
        pad.addView(directionButton("↓") { board.changeDirection(SnakeDirection.DOWN) },
            LinearLayout.LayoutParams(dp(72), dp(48)).apply { topMargin = dp(4) })
        root.addView(pad, fullWrap().apply { bottomMargin = dp(8) })

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        pauseButton = gameButton("Пауза") {
            val paused = board.togglePause()
            pauseButton.text = if (paused) "Продолжить" else "Пауза"
        }
        actions.addView(pauseButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            rightMargin = dp(5)
        })
        actions.addView(gameButton("Заново") {
            board.newGame()
            pauseButton.text = "Пауза"
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            leftMargin = dp(5)
        })
        root.addView(actions, fullWrap())
        setContentView(root)
        board.post { board.newGame() }
    }

    override fun onPause() {
        super.onPause()
        if (::board.isInitialized) board.pauseForLifecycle()
    }

    override fun onResume() {
        super.onResume()
        if (::board.isInitialized) board.resumeForLifecycle()
    }

    override fun onDestroy() {
        if (::board.isInitialized) board.dispose()
        super.onDestroy()
    }

    private fun directionButton(text: String, action: () -> Unit) =
        gameButton(text, 23f, action)
    
    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}

private enum class SnakeDirection { UP, DOWN, LEFT, RIGHT }
private data class SnakeCell(val x: Int, val y: Int)

private class SnakeBoardView(
    context: Context,
    private val onScoreChanged: (Int, Int, Boolean) -> Unit
) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handler = Handler(Looper.getMainLooper())
    private val snake = mutableListOf<SnakeCell>()
    private var food = SnakeCell(5, 5)
    private var direction = SnakeDirection.RIGHT
    private var nextDirection = SnakeDirection.RIGHT
    private var columns = 20
    private var rows = 24
    private var score = 0
    private var record = 0
    private var paused = false
    private var lifecyclePaused = false
    private var finished = false
    private var running = false
    private val tickMs = 145L

    private val tick = object : Runnable {
        override fun run() {
            if (!running || paused || lifecyclePaused || finished) return
            step()
            invalidate()
            if (!finished && !paused && !lifecyclePaused) handler.postDelayed(this, tickMs)
        }
    }

    fun setRecord(value: Int) {
        record = value.coerceAtLeast(0)
    }

    fun newGame() {
        handler.removeCallbacks(tick)
        score = 0
        paused = false
        finished = false
        direction = SnakeDirection.RIGHT
        nextDirection = direction
        calculateGrid()
        snake.clear()
        val cx = columns / 2
        val cy = rows / 2
        snake.add(SnakeCell(cx, cy))
        snake.add(SnakeCell(cx - 1, cy))
        snake.add(SnakeCell(cx - 2, cy))
        placeFood()
        running = true
        notifyScore()
        if (!lifecyclePaused) handler.postDelayed(tick, tickMs)
        invalidate()
    }

    private fun calculateGrid() {
        val cell = min(width / 20f, height / 25f).coerceAtLeast(1f)
        columns = (width / cell).toInt().coerceIn(12, 28)
        rows = (height / cell).toInt().coerceIn(16, 34)
    }

    fun changeDirection(value: SnakeDirection) {
        if (finished || paused) return
        val opposite = when (direction) {
            SnakeDirection.UP -> value == SnakeDirection.DOWN
            SnakeDirection.DOWN -> value == SnakeDirection.UP
            SnakeDirection.LEFT -> value == SnakeDirection.RIGHT
            SnakeDirection.RIGHT -> value == SnakeDirection.LEFT
        }
        if (!opposite) nextDirection = value
    }

    fun togglePause(): Boolean {
        if (finished) return false
        paused = !paused
        handler.removeCallbacks(tick)
        if (!paused && !lifecyclePaused && running) handler.postDelayed(tick, tickMs)
        invalidate()
        return paused
    }

    fun pauseForLifecycle() {
        lifecyclePaused = true
        handler.removeCallbacks(tick)
    }

    fun resumeForLifecycle() {
        lifecyclePaused = false
        if (running && !paused && !finished) {
            handler.removeCallbacks(tick)
            handler.postDelayed(tick, tickMs)
        }
    }

    fun dispose() {
        running = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun placeFood() {
        val occupied = snake.toHashSet()
        val free = ArrayList<SnakeCell>()
        for (y in 0 until rows) for (x in 0 until columns) {
            val cell = SnakeCell(x, y)
            if (cell !in occupied) free.add(cell)
        }
        food = free.randomOrNull() ?: run {
            finished = true
            food
        }
    }

    private fun step() {
        direction = nextDirection
        val head = snake.first()
        val next = when (direction) {
            SnakeDirection.UP -> SnakeCell(head.x, head.y - 1)
            SnakeDirection.DOWN -> SnakeCell(head.x, head.y + 1)
            SnakeDirection.LEFT -> SnakeCell(head.x - 1, head.y)
            SnakeDirection.RIGHT -> SnakeCell(head.x + 1, head.y)
        }
        val eating = next == food
        val bodyToCheck = if (eating) snake else snake.dropLast(1)
        if (next.x !in 0 until columns || next.y !in 0 until rows || next in bodyToCheck) {
            finished = true
            running = false
            notifyScore()
            return
        }
        snake.add(0, next)
        if (eating) {
            score += 10
            if (score > record) record = score
            placeFood()
            notifyScore()
        } else {
            snake.removeAt(snake.lastIndex)
        }
    }

    private fun notifyScore() = onScoreChanged(score, record, finished)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(226, 241, 238))
        val cell = min(width.toFloat() / columns, height.toFloat() / rows)
        val left = (width - cell * columns) / 2f
        val top = (height - cell * rows) / 2f
        paint.color = Color.argb(35, 30, 70, 65)
        paint.strokeWidth = density
        for (x in 0..columns) {
            val px = left + x * cell
            canvas.drawLine(px, top, px, top + rows * cell, paint)
        }
        for (y in 0..rows) {
            val py = top + y * cell
            canvas.drawLine(left, py, left + columns * cell, py, paint)
        }

        paint.color = Color.rgb(232, 83, 91)
        canvas.drawCircle(
            left + (food.x + 0.5f) * cell,
            top + (food.y + 0.5f) * cell,
            cell * 0.34f, paint
        )
        snake.forEachIndexed { index, part ->
            paint.color = if (index == 0) Color.rgb(22, 119, 88) else Color.rgb(49, 164, 120)
            val pad = cell * 0.07f
            val rect = RectF(
                left + part.x * cell + pad,
                top + part.y * cell + pad,
                left + (part.x + 1) * cell - pad,
                top + (part.y + 1) * cell - pad
            )
            canvas.drawRoundRect(rect, cell * 0.2f, cell * 0.2f, paint)
        }

        if (paused || finished) {
            paint.color = Color.argb(175, 20, 39, 43)
            canvas.drawRoundRect(
                RectF(width * 0.12f, height * 0.40f, width * 0.88f, height * 0.60f),
                cell * 0.35f, cell * 0.35f, paint
            )
            paint.color = Color.WHITE
            paint.textSize = cell * 0.95f
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText(
                if (finished) "Игра окончена" else "Пауза",
                width / 2f, height * 0.515f, paint
            )
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        resumeForLifecycle()
    }

    override fun onDetachedFromWindow() {
        pauseForLifecycle()
        super.onDetachedFromWindow()
    }
}

class TetrisActivity : Activity() {
    private lateinit var game: TetrisBoardView
    private lateinit var status: TextView
    private lateinit var pauseButton: TextView
    private val prefs by lazy { getSharedPreferences("pony_chaos_records", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = gameRoot()
        root.addView(gameHeader("Тетрис"), fullWrap())
        root.addView(gameButton("Правила", 14f) {
            AlertDialog.Builder(this)
                .setTitle("Правила — Тетрис")
                .setMessage("Перемещай и вращай падающие фигуры, чтобы заполнять горизонтальные линии без пробелов. Заполненная линия исчезает и приносит очки. Чем больше линий удалено, тем выше скорость падения. Стрелки двигают фигуру, круговая стрелка вращает, кнопка «Сбросить вниз» опускает фигуру сразу, «Пауза» останавливает игру.")
                .setPositiveButton("Понятно", null)
                .show()
        }, fullWrap().apply { bottomMargin = dp(6) })
        status = gameLabel("", 16f, Color.rgb(35, 54, 68), true)
        root.addView(status, fullWrap().apply { bottomMargin = dp(6) })
        game = TetrisBoardView(this) { score, level, record, over ->
            if (record > prefs.getInt("tetris_record", 0)) {
                prefs.edit().putInt("tetris_record", record).apply()
            }
            status.text = "Очки: " + score + "   Уровень: " + level + "   Рекорд: " + record +
                if (over) "   ·   Игра окончена" else ""
        }
        game.setRecord(prefs.getInt("tetris_record", 0))
        root.addView(game, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { bottomMargin = dp(8) })

        val firstRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        firstRow.addView(gameButton("←") { game.move(-1) }, controlWeight())
        firstRow.addView(gameButton("⟳") { game.rotate() }, controlWeight().apply {
            leftMargin = dp(5); rightMargin = dp(5)
        })
        firstRow.addView(gameButton("→") { game.move(1) }, controlWeight())
        root.addView(firstRow, fullWrap().apply { bottomMargin = dp(6) })

        val secondRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        secondRow.addView(gameButton("↓", 19f) { game.softDrop() }, controlWeight())
        secondRow.addView(gameButton("Сбросить вниз", 14f) { game.hardDrop() }, controlWeight().apply {
            leftMargin = dp(5); rightMargin = dp(5)
        })
        pauseButton = gameButton("Пауза", 14f) {
            val paused = game.togglePause()
            pauseButton.text = if (paused) "Продолжить" else "Пауза"
        }
        secondRow.addView(pauseButton, controlWeight())
        root.addView(secondRow, fullWrap())
        root.addView(gameButton("Новая игра", 14f) {
            game.newGame()
            pauseButton.text = "Пауза"
        }, fullWrap().apply { topMargin = dp(6) })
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

    private fun controlWeight() = LinearLayout.LayoutParams(0, dp(48), 1f)
    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}

private data class TetrisPiece(
    val cells: List<Pair<Int, Int>>,
    val color: Int
) {
    fun rotated(): TetrisPiece = copy(cells = cells.map { (x, y) -> Pair(3 - y, x) })
}

private class TetrisBoardView(
    context: Context,
    private val onStatus: (Int, Int, Int, Boolean) -> Unit
) : View(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private val board = Array(20) { IntArray(10) }
    private var current = randomPiece()
    private var pieceX = 3
    private var pieceY = 0
    private var score = 0
    private var clearedLines = 0
    private var record = 0
    private var paused = false
    private var lifecyclePaused = false
    private var finished = false
    private var active = false
    private var lastDrop = SystemClock.uptimeMillis()
    private val tick = object : Runnable {
        override fun run() {
            if (!active || paused || lifecyclePaused || finished) return
            val now = SystemClock.uptimeMillis()
            val interval = (620L - (clearedLines / 10) * 55L).coerceAtLeast(110L)
            if (now - lastDrop >= interval) {
                lastDrop = now
                if (!tryMove(0, 1)) lockPiece()
            }
            invalidate()
            if (!finished && !paused && !lifecyclePaused) handler.postDelayed(this, 35L)
        }
    }

    fun setRecord(value: Int) { record = value.coerceAtLeast(0) }

    fun newGame() {
        handler.removeCallbacks(tick)
        for (row in board) row.fill(0)
        score = 0
        clearedLines = 0
        paused = false
        finished = false
        active = true
        spawnPiece()
        lastDrop = SystemClock.uptimeMillis()
        notifyStatus()
        if (!lifecyclePaused) handler.postDelayed(tick, 35L)
        invalidate()
    }

    fun move(dx: Int) {
        if (!canPlay()) return
        tryMove(dx, 0)
        invalidate()
    }

    fun rotate() {
        if (!canPlay()) return
        val rotated = current.rotated()
        val offsets = listOf(0, -1, 1, -2, 2)
        for (offset in offsets) {
            if (canPlace(pieceX + offset, pieceY, rotated)) {
                current = rotated
                pieceX += offset
                break
            }
        }
        invalidate()
    }

    fun softDrop() {
        if (!canPlay()) return
        if (tryMove(0, 1)) score += 1 else lockPiece()
        notifyStatus()
        invalidate()
    }

    fun hardDrop() {
        if (!canPlay()) return
        var distance = 0
        while (tryMove(0, 1)) distance++
        score += distance * 2
        lockPiece()
        invalidate()
    }

    fun togglePause(): Boolean {
        if (finished) return false
        paused = !paused
        handler.removeCallbacks(tick)
        if (!paused && active && !lifecyclePaused) handler.postDelayed(tick, 35L)
        invalidate()
        return paused
    }

    fun pauseForLifecycle() {
        lifecyclePaused = true
        handler.removeCallbacks(tick)
    }

    fun resumeForLifecycle() {
        lifecyclePaused = false
        if (active && !paused && !finished) {
            handler.removeCallbacks(tick)
            handler.postDelayed(tick, 35L)
        }
    }

    fun dispose() {
        active = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun canPlay() = active && !paused && !lifecyclePaused && !finished

    private fun tryMove(dx: Int, dy: Int): Boolean {
        if (!canPlace(pieceX + dx, pieceY + dy, current)) return false
        pieceX += dx
        pieceY += dy
        return true
    }

    private fun canPlace(x: Int, y: Int, piece: TetrisPiece): Boolean =
        piece.cells.all { (cx, cy) ->
            val px = x + cx
            val py = y + cy
            px in 0..9 && py < 20 && (py < 0 || board[py][px] == 0)
        }

    private fun spawnPiece() {
        current = randomPiece()
        pieceX = 3
        pieceY = 0
        if (!canPlace(pieceX, pieceY, current)) {
            finished = true
            active = false
        }
        notifyStatus()
    }

    private fun lockPiece() {
        current.cells.forEach { (x, y) ->
            val px = pieceX + x
            val py = pieceY + y
            if (py in 0..19 && px in 0..9) board[py][px] = current.color
        }
        var removed = 0
        var y = 19
        while (y >= 0) {
            if (board[y].all { it != 0 }) {
                for (row in y downTo 1) board[row] = board[row - 1].clone()
                board[0] = IntArray(10)
                removed++
            } else {
                y--
            }
        }
        if (removed > 0) {
            clearedLines += removed
            score += when (removed) {
                1 -> 100
                2 -> 300
                3 -> 500
                else -> 800
            } * (1 + (clearedLines - removed) / 10)
            if (score > record) record = score
        }
        spawnPiece()
        lastDrop = SystemClock.uptimeMillis()
        notifyStatus()
    }

    private fun randomPiece(): TetrisPiece {
        val shapes = listOf(
            listOf(0 to 1, 1 to 1, 2 to 1, 3 to 1) to Color.rgb(52, 190, 202),
            listOf(1 to 0, 2 to 0, 1 to 1, 2 to 1) to Color.rgb(239, 195, 59),
            listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1) to Color.rgb(168, 111, 201),
            listOf(0 to 0, 0 to 1, 1 to 1, 2 to 1) to Color.rgb(80, 137, 215),
            listOf(2 to 0, 0 to 1, 1 to 1, 2 to 1) to Color.rgb(236, 145, 57),
            listOf(1 to 0, 2 to 0, 0 to 1, 1 to 1) to Color.rgb(73, 176, 113),
            listOf(0 to 0, 1 to 0, 1 to 1, 2 to 1) to Color.rgb(214, 91, 107)
        )
        val pick = shapes.random()
        return TetrisPiece(pick.first, pick.second)
    }

    private fun notifyStatus() {
        if (score > record) record = score
        onStatus(score, clearedLines / 10 + 1, record, finished)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(231, 240, 246))
        val cell = min(width.toFloat() / 10f, height.toFloat() / 20f)
        val left = (width - cell * 10) / 2f
        val top = (height - cell * 20) / 2f
        paint.color = Color.rgb(34, 48, 65)
        canvas.drawRoundRect(
            RectF(left - density * 3, top - density * 3,
                left + cell * 10 + density * 3, top + cell * 20 + density * 3),
            density * 7, density * 7, paint
        )
        for (y in 0 until 20) for (x in 0 until 10) {
            val color = board[y][x]
            drawCell(canvas, left, top, cell, x, y,
                if (color == 0) Color.rgb(46, 60, 77) else color)
        }
        if (!finished) current.cells.forEach { (x, y) ->
            drawCell(canvas, left, top, cell, pieceX + x, pieceY + y, current.color)
        }
        if (paused || finished) {
            paint.color = Color.argb(185, 15, 25, 38)
            canvas.drawRoundRect(
                RectF(width * 0.12f, height * 0.42f, width * 0.88f, height * 0.58f),
                density * 12, density * 12, paint
            )
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = density * 23
            paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText(if (finished) "Игра окончена" else "Пауза",
                width / 2f, height * 0.515f, paint)
        }
    }

    private fun drawCell(canvas: Canvas, left: Float, top: Float, size: Float, x: Int, y: Int, color: Int) {
        val pad = size * 0.035f
        val rect = RectF(left + x * size + pad, top + y * size + pad,
            left + (x + 1) * size - pad, top + (y + 1) * size - pad)
        paint.color = color
        canvas.drawRoundRect(rect, size * 0.12f, size * 0.12f, paint)
        if (color != Color.rgb(46, 60, 77)) {
            paint.color = Color.argb(75, 255, 255, 255)
            canvas.drawRoundRect(
                RectF(rect.left + size * 0.08f, rect.top + size * 0.07f,
                    rect.right - size * 0.08f, rect.top + size * 0.17f),
                size * 0.06f, size * 0.06f, paint
            )
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        resumeForLifecycle()
    }

    override fun onDetachedFromWindow() {
        pauseForLifecycle()
        super.onDetachedFromWindow()
    }
}

class ChessActivity : Activity() {
    private lateinit var chessBoard: ChessBoardView
    private lateinit var status: TextView
    private lateinit var newGameButton: TextView
    private val board = Board()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    // Stockfish is a shared native engine; serialize searches across rapid restarts.
    private val engineMutex = Mutex()
    private var selectedFrom: Square? = null
    private var allowedMoves: List<Move> = emptyList()
    private var thinking = false
    private var gameFinished = false
    private var gameSerial = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = gameRoot()
        root.addView(gameHeader("Шахматы"), fullWrap())
        root.addView(gameButton("Правила", 14f) {
            AlertDialog.Builder(this)
                .setTitle("Правила — Шахматы")
                .setMessage("Ты играешь белыми против Stockfish. Выбери свою фигуру, затем подсвеченную клетку назначения. Шахматы заканчиваются матом, патом или ничьей по правилам. При превращении пешки выбери, в какую фигуру она превратится. Кнопка «Новая партия» сбрасывает доску.")
                .setPositiveButton("Понятно", null)
                .show()
        }, fullWrap().apply { bottomMargin = dp(6) })
        status = gameLabel("Твой ход · белые", 15f, Color.rgb(35, 54, 68), true)
        root.addView(status, fullWrap().apply { bottomMargin = dp(8) })
        chessBoard = ChessBoardView(this) { square -> onSquareTapped(square) }
        val boardSize = min(
            (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt() - 28,
            520
        ).coerceAtLeast(280)
        root.addView(chessBoard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(boardSize)
        ))
        newGameButton = gameButton("Новая партия") { newGame() }
        root.addView(newGameButton, fullWrap())
        root.addView(gameButton("Открытые лицензии", 14f) { showOpenSourceLicenses() },
            fullWrap().apply { topMargin = dp(6) })
        setContentView(root)
        chessBoard.setPosition(board, null, emptyList())
    }

    override fun onDestroy() {
        gameSerial++
        if (::chessBoard.isInitialized) chessBoard.cancelAnimation()
        scope.cancel()
        super.onDestroy()
    }

    private fun onSquareTapped(square: Square) {
        if (thinking || gameFinished) return
        val chosen = selectedFrom
        if (chosen == null) {
            val piece = board.getPiece(square)
            if (piece == Piece.NONE || piece.getPieceSide() != Side.WHITE) return
            val moves = board.legalMoves().filter { it.from == square }
            if (moves.isEmpty()) return
            selectedFrom = square
            allowedMoves = moves
            chessBoard.setPosition(board, selectedFrom, allowedMoves)
            return
        }

        if (square == chosen) {
            selectedFrom = null
            allowedMoves = emptyList()
            chessBoard.setPosition(board, null, emptyList())
            return
        }

        val options = allowedMoves.filter { it.to == square }
        if (options.isNotEmpty()) {
            val promotionMoves = options.filter { it.promotion != null }
            if (promotionMoves.isNotEmpty()) {
                showPromotionChooser(promotionMoves)
            } else {
                playPlayerMove(options.first())
            }
            return
        }

        val piece = board.getPiece(square)
        if (piece != Piece.NONE && piece.getPieceSide() == Side.WHITE) {
            selectedFrom = square
            allowedMoves = board.legalMoves().filter { it.from == square }
        } else {
            selectedFrom = null
            allowedMoves = emptyList()
        }
        chessBoard.setPosition(board, selectedFrom, allowedMoves)
    }

    private fun showPromotionChooser(options: List<Move>) {
        val promotionChoices = listOf(
            Piece.WHITE_QUEEN to "Ферзь",
            Piece.WHITE_ROOK to "Ладья",
            Piece.WHITE_BISHOP to "Слон",
            Piece.WHITE_KNIGHT to "Конь"
        )
        val byPiece = options.associateBy { it.promotion }
        val available = promotionChoices.filter { byPiece.containsKey(it.first) }
        AlertDialog.Builder(this)
            .setTitle("Выбери превращение пешки")
            .setItems(available.map { it.second }.toTypedArray()) { _, index ->
                byPiece[available[index].first]?.let(::playPlayerMove)
            }
            .setOnCancelListener {
                chessBoard.setPosition(board, selectedFrom, allowedMoves)
            }
            .show()
    }

    private fun playPlayerMove(move: Move) {
        val beforeFen = board.fen
        if (!board.isMoveLegal(move, true) || !board.doMove(move, true)) {
            status.text = "Этот ход больше недоступен."
            return
        }
        selectedFrom = null
        allowedMoves = emptyList()
        thinking = true
        status.text = "Ход анимируется…"
        val serial = gameSerial
        chessBoard.animateMove(beforeFen, board, move) {
            if (serial != gameSerial || isFinishing) return@animateMove
            thinking = false
            if (updateGameStatus()) return@animateMove
            makeComputerMove()
        }
    }

    private fun makeComputerMove() {
        if (gameFinished || board.sideToMove != Side.BLACK) return
        thinking = true
        status.text = "Компьютер думает…"
        val fen = board.fen
        val serial = gameSerial
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    engineMutex.withLock {
                        val engine = getStockfish()
                        engine.setOption("Threads", "2")
                        engine.setOption("Hash", "64")
                        engine.setOption("Skill Level", "20")
                        engine.setOption("UCI_LimitStrength", "false")
                        engine.setPosition(fen = fen)
                        engine.search(moveTime = 2500L).bestMove
                    }
                }
            } catch (error: Exception) {
                null
            }
            if (serial != gameSerial || isFinishing) return@launch
            thinking = false
            if (result.isNullOrBlank() || result == "(none)") {
                status.text = "Stockfish не ответил. Проверь наличие встроенного движка и начни новую партию."
                gameFinished = true
                chessBoard.setPosition(board, null, emptyList())
                return@launch
            }
            try {
                val move = Move(result, Side.BLACK)
                val beforeFen = board.fen
                if (board.isMoveLegal(move, true) && board.doMove(move, true)) {
                    thinking = true
                    status.text = "Компьютер передвигает фигуру…"
                    chessBoard.animateMove(beforeFen, board, move) {
                        if (serial != gameSerial || isFinishing) return@animateMove
                        thinking = false
                        updateGameStatus()
                    }
                } else {
                    status.text = "Не удалось применить ход движка. Начни новую партию."
                    gameFinished = true
                }
            } catch (error: Exception) {
                status.text = "Ошибка шахматного движка. Начни новую партию."
                gameFinished = true
            }
        }
    }

    private fun updateGameStatus(): Boolean {
        if (board.isMated()) {
            gameFinished = true
            status.text = if (board.sideToMove == Side.WHITE) "Мат. Компьютер победил."
                else "Мат. Ты победил!"
            return true
        }
        if (board.isStaleMate() || board.isDraw()) {
            gameFinished = true
            status.text = "Ничья."
            return true
        }
        status.text = when {
            board.isKingAttacked() && board.sideToMove == Side.WHITE -> "Шах! Твой ход."
            board.isKingAttacked() -> "Шах компьютеру."
            board.sideToMove == Side.WHITE -> "Твой ход."
            else -> "Ход компьютера…"
        }
        return false
    }

    private fun showOpenSourceLicenses() {
        val entries = arrayOf(
            "Stockfish Multiplatform Lite — GPL-3.0",
            "Chesslib — Apache-2.0"
        )
        AlertDialog.Builder(this)
            .setTitle("Открытые лицензии")
            .setItems(entries) { _, index ->
                val assetPath = if (index == 0) {
                    "licenses/STOCKFISH-GPL-3.0.txt"
                } else {
                    "licenses/CHESSLIB-APACHE-2.0.txt"
                }
                val licenseText = assets.open(assetPath).bufferedReader().use { it.readText() }
                val content = TextView(this).apply {
                    text = licenseText
                    textSize = 12f
                    setTextColor(Color.rgb(35, 54, 68))
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                }
                val scroll = ScrollView(this).apply { addView(content) }
                AlertDialog.Builder(this)
                    .setTitle(entries[index])
                    .setView(scroll)
                    .setPositiveButton("Закрыть", null)
                    .show()
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun newGame() {
        gameSerial++
        if (::chessBoard.isInitialized) chessBoard.cancelAnimation()
        thinking = false
        gameFinished = false
        selectedFrom = null
        allowedMoves = emptyList()
        board.loadFromFen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")
        status.text = "Твой ход · белые"
        chessBoard.setPosition(board, null, emptyList())
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}

private class ChessBoardView(
    context: Context,
    private val onSquareTapped: (Square) -> Unit
) : View(context) {
    private data class MoveAnimation(
        val from: Square,
        val to: Square,
        val movingPiece: Piece,
        val capturedPiece: Piece?,
        val captureSquare: Square?,
        val rookFrom: Square?,
        val rookTo: Square?,
        val rookPiece: Piece?,
        val promotedPiece: Piece?,
        var progress: Float = 0f
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val whiteSquare = Color.rgb(239, 226, 198)
    private val darkSquare = Color.rgb(121, 153, 133)
    private var board: Board? = null
    private var selected: Square? = null
    private var moves: List<Move> = emptyList()

    private var activeAnimation: MoveAnimation? = null
    private var moveAnimator: ValueAnimator? = null
    private var animationGeneration = 0

    fun setPosition(board: Board, selected: Square?, moves: List<Move>) {
        cancelAnimation()
        this.board = board
        this.selected = selected
        this.moves = moves
        invalidate()
    }

    fun animateMove(
        beforeFen: String,
        updatedBoard: Board,
        move: Move,
        onFinished: () -> Unit
    ) {
        cancelAnimation()

        val previousBoard = Board().apply { loadFromFen(beforeFen) }
        val movingPiece = previousBoard.getPiece(move.from)
        if (movingPiece == Piece.NONE) {
            board = updatedBoard
            selected = null
            moves = emptyList()
            invalidate()
            onFinished()
            return
        }

        val fromIndex = move.from.ordinal
        val toIndex = move.to.ordinal
        val fromFile = fromIndex % 8
        val toFile = toIndex % 8
        val isPawn = movingPiece == Piece.WHITE_PAWN || movingPiece == Piece.BLACK_PAWN

        var capturedPiece = previousBoard.getPiece(move.to)
        var captureSquare: Square? =
            if (capturedPiece != Piece.NONE) move.to else null

        // En passant removes a pawn from the square behind the destination.
        if (isPawn && capturedPiece == Piece.NONE && fromFile != toFile) {
            val capturedIndex = toIndex + if (movingPiece.getPieceSide() == Side.WHITE) -8 else 8
            if (capturedIndex in 0..63) {
                val enPassantSquare = Square.squareAt(capturedIndex)
                val enPassantPiece = previousBoard.getPiece(enPassantSquare)
                if (enPassantPiece != Piece.NONE) {
                    capturedPiece = enPassantPiece
                    captureSquare = enPassantSquare
                }
            }
        }

        // During castling, animate the rook alongside the king.
        var rookFrom: Square? = null
        var rookTo: Square? = null
        var rookPiece: Piece? = null
        val isKing = movingPiece == Piece.WHITE_KING || movingPiece == Piece.BLACK_KING
        if (isKing && abs(toFile - fromFile) == 2) {
            val rankBase = (fromIndex / 8) * 8
            val kingSide = toFile > fromFile
            val source = Square.squareAt(rankBase + if (kingSide) 7 else 0)
            val target = Square.squareAt(rankBase + if (kingSide) 5 else 3)
            val rook = previousBoard.getPiece(source)
            if (rook != Piece.NONE) {
                rookFrom = source
                rookTo = target
                rookPiece = rook
            }
        }

        val resultingPiece = updatedBoard.getPiece(move.to)
        val promotedPiece = if (isPawn && resultingPiece != movingPiece) resultingPiece else null

        board = updatedBoard
        selected = null
        moves = emptyList()
        activeAnimation = MoveAnimation(
            from = move.from,
            to = move.to,
            movingPiece = movingPiece,
            capturedPiece = capturedPiece.takeIf { it != Piece.NONE },
            captureSquare = captureSquare,
            rookFrom = rookFrom,
            rookTo = rookTo,
            rookPiece = rookPiece,
            promotedPiece = promotedPiece
        )

        val generation = animationGeneration
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 310L
            interpolator = DecelerateInterpolator(1.35f)
            addUpdateListener {
                activeAnimation?.progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (generation != animationGeneration) return
                    activeAnimation = null
                    moveAnimator = null
                    invalidate()
                    onFinished()
                }
            })
        }
        moveAnimator = animator
        animator.start()
    }

    fun cancelAnimation() {
        animationGeneration++
        val running = moveAnimator
        moveAnimator = null
        activeAnimation = null
        running?.cancel()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width.toFloat(), height.toFloat())
        val left = (width - size) / 2f
        val top = (height - size) / 2f
        val cell = size / 8f
        val position = board ?: return
        val targets = moves.map { it.to }.toSet()
        val animation = activeAnimation
        val hiddenSquares = if (animation == null) {
            emptySet()
        } else {
            buildSet {
                add(animation.to)
                animation.rookTo?.let { add(it) }
            }
        }

        for (row in 0 until 8) for (file in 0 until 8) {
            val rank = 7 - row
            val square = Square.squareAt(rank * 8 + file)
            val rect = RectF(
                left + file * cell, top + row * cell,
                left + (file + 1) * cell, top + (row + 1) * cell
            )
            paint.color = if ((rank + file) % 2 == 0) darkSquare else whiteSquare
            canvas.drawRect(rect, paint)
            if (square == selected) {
                paint.color = Color.argb(110, 255, 215, 0)
                canvas.drawRect(rect, paint)
            } else if (square in targets) {
                paint.color = Color.argb(100, 25, 95, 160)
                canvas.drawRect(rect, paint)
            }

            val piece = position.getPiece(square)
            if (piece != Piece.NONE && square !in hiddenSquares) {
                drawPieceGlyph(canvas, piece, rect.centerX(), rect.centerY(), cell)
            }
        }

        if (animation != null) {
            drawMoveAnimation(canvas, animation, left, top, cell)
        }
    }

    private fun drawMoveAnimation(
        canvas: Canvas,
        animation: MoveAnimation,
        left: Float,
        top: Float,
        cell: Float
    ) {
        val progress = animation.progress.coerceIn(0f, 1f)
        val (fromX, fromY) = squareCenter(animation.from, left, top, cell)
        val (toX, toY) = squareCenter(animation.to, left, top, cell)
        val lift = sin(progress * Math.PI).toFloat() * cell * 0.12f
        val x = fromX + (toX - fromX) * progress
        val y = fromY + (toY - fromY) * progress - lift

        animation.captureSquare?.let { captureSquare ->
            val captured = animation.capturedPiece
            if (captured != null) {
                val (cx, cy) = squareCenter(captureSquare, left, top, cell)
                val fade = (1f - progress).coerceIn(0f, 1f)
                drawPieceGlyph(canvas, captured, cx, cy, cell, fade, 1f - progress * 0.16f)

                paint.style = Paint.Style.STROKE
                paint.strokeWidth = cell * 0.035f
                paint.color = Color.argb((115f * fade).toInt().coerceIn(0, 115), 255, 245, 220)
                canvas.drawCircle(cx, cy, cell * (0.18f + progress * 0.34f), paint)
                paint.style = Paint.Style.FILL
            }
        }

        val promoted = animation.promotedPiece
        if (promoted != null && progress >= 0.78f) {
            val blend = ((progress - 0.78f) / 0.22f).coerceIn(0f, 1f)
            drawPieceGlyph(
                canvas, animation.movingPiece, x, y, cell,
                alpha = 1f - blend, scale = 1f - blend * 0.10f
            )
            drawPieceGlyph(
                canvas, promoted, toX, toY - lift * 0.18f, cell,
                alpha = blend, scale = 0.82f + blend * 0.18f
            )
        } else {
            val movingScale = 1f + sin(progress * Math.PI).toFloat() * 0.025f
            drawPieceGlyph(canvas, animation.movingPiece, x, y, cell, 1f, movingScale)
        }

        val rookPiece = animation.rookPiece
        val rookFrom = animation.rookFrom
        val rookTo = animation.rookTo
        if (rookPiece != null && rookFrom != null && rookTo != null) {
            val (rx1, ry1) = squareCenter(rookFrom, left, top, cell)
            val (rx2, ry2) = squareCenter(rookTo, left, top, cell)
            val rookX = rx1 + (rx2 - rx1) * progress
            val rookY = ry1 + (ry2 - ry1) * progress - lift * 0.65f
            drawPieceGlyph(canvas, rookPiece, rookX, rookY, cell)
        }
    }

    private fun squareCenter(
        square: Square,
        left: Float,
        top: Float,
        cell: Float
    ): Pair<Float, Float> {
        val index = square.ordinal
        val file = index % 8
        val row = 7 - index / 8
        return Pair(left + (file + 0.5f) * cell, top + (row + 0.5f) * cell)
    }

    private fun drawPieceGlyph(
        canvas: Canvas,
        piece: Piece,
        centerX: Float,
        centerY: Float,
        cell: Float,
        alpha: Float = 1f,
        scale: Float = 1f
    ) {
        if (alpha <= 0f || piece == Piece.NONE) return
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = cell * 0.76f * scale
        paint.typeface = Typeface.create("serif", Typeface.NORMAL)
        paint.style = Paint.Style.FILL
        paint.color = if (piece.getPieceSide() == Side.WHITE) {
            Color.rgb(250, 250, 246)
        } else {
            Color.rgb(27, 35, 36)
        }
        paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        val centerYAdjusted = centerY - (paint.ascent() + paint.descent()) / 2f
        canvas.drawText(piece.fanSymbol, centerX, centerYAdjusted, paint)

        if (piece.getPieceSide() == Side.WHITE) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = cell * 0.018f
            paint.color = Color.rgb(54, 61, 58)
            paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            canvas.drawText(piece.fanSymbol, centerX, centerYAdjusted, paint)
        }
        paint.style = Paint.Style.FILL
        paint.alpha = 255
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (activeAnimation != null) return true
        if (event.action == MotionEvent.ACTION_UP) {
            val size = min(width.toFloat(), height.toFloat())
            val left = (width - size) / 2f
            val top = (height - size) / 2f
            if (event.x >= left && event.x < left + size &&
                event.y >= top && event.y < top + size
            ) {
                val cell = size / 8f
                val file = ((event.x - left) / cell).toInt().coerceIn(0, 7)
                val row = ((event.y - top) / cell).toInt().coerceIn(0, 7)
                val rank = 7 - row
                onSquareTapped(Square.squareAt(rank * 8 + file))
                performClick()
            }
            return true
        }
        return true
    }

    override fun onDetachedFromWindow() {
        cancelAnimation()
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

private fun Activity.gameRoot(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER_HORIZONTAL
    setPadding(gameDp(14), gameDp(8), gameDp(14), gameDp(12))
    setBackgroundColor(Color.rgb(242, 247, 250))
}

private fun Activity.gameHeader(title: String): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    val back = gameLabel("← Игры", 15f, Color.rgb(32, 75, 91), true).apply {
        gravity = Gravity.CENTER
        setOnClickListener { (context as? Activity)?.finish() }
    }
    addView(back, LinearLayout.LayoutParams(gameDp(82), gameDp(48)))
    val heading = gameLabel(title, 22f, Color.rgb(28, 54, 68), true).apply {
        gravity = Gravity.CENTER
    }
    addView(heading, LinearLayout.LayoutParams(0, gameDp(48), 1f))
    addView(View(this@gameHeader), LinearLayout.LayoutParams(gameDp(82), gameDp(48)))
}

private fun Activity.gameLabel(
    value: String,
    size: Float,
    color: Int,
    bold: Boolean
): TextView = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    gravity = Gravity.CENTER
    if (bold) setTypeface(typeface, Typeface.BOLD)
}

private fun Activity.gameButton(
    value: String,
    size: Float = 17f,
    action: () -> Unit
): TextView = TextView(this).apply {
    text = value
    textSize = size
    gravity = Gravity.CENTER
    setTextColor(Color.WHITE)
    typeface = Typeface.DEFAULT_BOLD
    background = android.graphics.drawable.GradientDrawable().apply {
        setColor(Color.rgb(24, 132, 145))
        cornerRadius = gameDp(11).toFloat()
    }
    isClickable = true
    isFocusable = true
    setOnClickListener { action() }
    minHeight = gameDp(44)
}

private fun Activity.gameDp(value: Int): Int =
    (value * resources.displayMetrics.density + 0.5f).toInt()

private fun Activity.fullWrap(): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )
