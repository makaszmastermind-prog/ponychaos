package org.example.ponywallpaper

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.CheckBox
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random
import java.util.concurrent.Executors

/** Small offline arcade included in Pony Chaos. It does not interact with the wallpaper renderer. */
class GamesActivity : Activity() {

    private val pageBackground = Color.rgb(242, 247, 250)
    private val ink = Color.rgb(35, 54, 68)
    private val accent = Color.rgb(24, 132, 145)
    private val muted = Color.rgb(83, 101, 113)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showGameHub()
    }

    override fun onBackPressed() {
        if (currentPageIsGame) {
            showGameHub()
        } else {
            super.onBackPressed()
        }
    }

    private var currentPageIsGame = false

    private fun showGameHub() {
        currentPageIsGame = false
        val page = createPage()
        page.addView(makeTitle("Убить время", 29f, true), matchWrap().apply {
            topMargin = dp(18)
            bottomMargin = dp(6)
        })
        page.addView(makeText("Небольшая офлайн-аркада. Никакой рекламы и интернета.", 14f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), dp(18))
        }, matchWrap())

        page.addView(gameCard("2048", "Объединяй одинаковые плитки и набирай очки.") {
            show2048()
        }, matchWrap().apply { bottomMargin = dp(10) })
        page.addView(gameCard("Шашки", "Победи соперника, лишив его возможных ходов.") {
            showCheckers()
        }, matchWrap().apply { bottomMargin = dp(10) })
        page.addView(gameCard("Сапёр", "Найди все клетки без мин.") {
            showMinesweeper()
        }, matchWrap().apply { bottomMargin = dp(10) })
        page.addView(gameCard("Крестики-нолики", "Собери три одинаковых знака в ряд.") {
            showTicTacToe()
        }, matchWrap().apply { bottomMargin = dp(10) })
        page.addView(gameCard("Портау", "Заполняй карточные слоты и набирай больше очков, чем соперник.") {
            startActivity(Intent(this, PortauActivity::class.java))
        }, matchWrap().apply { bottomMargin = dp(10) })
        page.addView(gameCard("UNO", "Избавься от всех карт раньше соперника.") {
            startActivity(Intent(this, UnoActivity::class.java))
        }, matchWrap().apply { bottomMargin = dp(10) })
        page.addView(gameCard("Flappy Pegasus", "Пролетай между препятствиями и набирай очки.") {
            openExtraArcade(ArcadeExtraActivity.GAME_FLAPPY)
        }, matchWrap().apply { bottomMargin = dp(10) })
        page.addView(gameCard("Башня с крана", "Точно устанавливай качающиеся этажи и удерживай башню.") {
            openExtraArcade(ArcadeExtraActivity.GAME_TOWER)
        }, matchWrap().apply { bottomMargin = dp(10) })
        page.addView(gameCard("Pony Jump", "Прыгай по платформам и забирайся как можно выше.") {
            openExtraArcade(ArcadeExtraActivity.GAME_JUMP)
        }, matchWrap().apply { bottomMargin = dp(10) })
        page.addView(gameCard("Pony Star Defender", "Уклоняйся от атак, собирай усиления и побеждай боссов.") {
            startActivity(Intent(this, BulletHellActivity::class.java))
        }, matchWrap().apply { bottomMargin = dp(10) })

        page.addView(gameCard("Змейка", "Собирай еду, увеличивай длину и ставь рекорды.") {
            startActivity(Intent(this, SnakeActivity::class.java))
        }, matchWrap().apply { bottomMargin = dp(10) })
        page.addView(gameCard("Тетрис", "Собирай линии и повышай уровень.") {
            startActivity(Intent(this, TetrisActivity::class.java))
        }, matchWrap().apply { bottomMargin = dp(10) })
        page.addView(gameCard("Шахматы", "Сыграй белыми против шахматного движка Stockfish.") {
            startActivity(Intent(this, ChessActivity::class.java))
        }, matchWrap().apply { bottomMargin = dp(10) })
        showPage(page)
    }

    private fun openExtraArcade(game: String) {
        startActivity(Intent(this, ArcadeExtraActivity::class.java).putExtra(ArcadeExtraActivity.EXTRA_GAME, game))
    }

    private fun show2048() {
        val page = createGamePage("2048", "Объединяй одинаковые числа.")
        val scoreText = makeText("Очки: 0", 17f, ink).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(10))
        }
        page.addView(scoreText, matchWrap())
        page.addView(actionButton("Правила") {
            AlertDialog.Builder(this)
                .setTitle("Правила — 2048")
                .setMessage("Сдвигай все плитки в одном направлении. Две соседние плитки с одинаковым числом объединяются в одну с удвоенным значением. За объединения начисляются очки. Цель — получить плитку 2048; после этого можно продолжать игру. Партия заканчивается, когда больше нет возможных ходов.")
                .setPositiveButton("Понятно", null)
                .show()
        }, matchWrap())
        val board = Game2048View(this) { score, won, finished ->
            scoreText.text = when {
                finished -> "Очки: $score · Ходов больше нет"
                won -> "Очки: $score · 2048! Можно продолжать"
                else -> "Очки: $score"
            }
        }
        page.addView(board, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(340)
        ).apply {
            leftMargin = dp(2)
            rightMargin = dp(2)
        })
        page.addView(actionButton("Новая игра") { board.newGame() }, matchWrap().apply {
            topMargin = dp(14)
        })
        showPage(page)
    }

    private fun showMinesweeper() {
        val page = createGamePage("Сапёр", "Найди все клетки без мин.")
        val presets = listOf(
            MinePreset("Лёгкий", 9, 10),
            MinePreset("Средний", 12, 20),
            MinePreset("Сложный", 16, 40)
        )
        var selectedPreset = presets[0]
        var state = MineState(selectedPreset.size, selectedPreset.mineCount)
        val status = makeText(state.statusText(), 14f, ink).apply {
            gravity = Gravity.CENTER
            setPadding(dp(2), dp(8), dp(2), dp(10))
        }
        page.addView(status, matchWrap())
        page.addView(actionButton("Правила") {
            AlertDialog.Builder(this)
                .setTitle("Правила — Сапёр")
                .setMessage("Открывай клетки и избегай мин. Число в открытой клетке показывает, сколько мин находится в восьми соседних клетках. Долгое нажатие ставит или снимает флажок. Первое открытие в новой партии всегда безопасно. Победа засчитывается, когда открыты все безопасные клетки.")
                .setPositiveButton("Понятно", null)
                .show()
        }, matchWrap())

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val presetButtons = mutableListOf<TextView>()
        fun updatePresetButtons() {
            presets.forEachIndexed { index, preset ->
                val selected = preset == selectedPreset
                presetButtons[index].background = roundedBackground(
                    if (selected) accent else Color.WHITE, dp(10).toFloat()
                )
                presetButtons[index].setTextColor(if (selected) Color.WHITE else ink)
            }
        }

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun render() {
            grid.removeAllViews()
            val cellSize = when {
                state.size <= 9 -> 32
                state.size <= 12 -> 25
                else -> 19
            }
            val cellTextSize = when {
                state.size <= 9 -> 17f
                state.size <= 12 -> 14f
                else -> 11f
            }
            for (r in 0 until state.size) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0 until state.size) {
                    val isRevealed = state.revealed[r][c]
                    val isFlagged = state.flagged[r][c]
                    val cell = TextView(this).apply {
                        gravity = Gravity.CENTER
                        textSize = cellTextSize
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        text = when {
                            isFlagged && !isRevealed -> "⚑"
                            !isRevealed -> ""
                            state.mines[r][c] -> "✹"
                            state.adjacent[r][c] == 0 -> ""
                            else -> state.adjacent[r][c].toString()
                        }
                        setTextColor(mineNumberColor(state.adjacent[r][c]))
                        background = roundedCell(
                            if (isRevealed) Color.rgb(218, 228, 232) else Color.rgb(195, 215, 222),
                            dp(4).toFloat()
                        )
                        setOnClickListener {
                            if (!state.finished && !state.flagged[r][c]) {
                                if (!state.started) {
                                    state.placeMines(r, c)
                                    state.started = true
                                }
                                state.reveal(r, c)
                                state.checkWin()
                                status.text = state.statusText()
                                render()
                            }
                        }
                        setOnLongClickListener {
                            if (!state.finished && !state.revealed[r][c]) {
                                state.flagged[r][c] = !state.flagged[r][c]
                                status.text = state.statusText()
                                render()
                            }
                            true
                        }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, dp(cellSize), 1f).apply {
                        leftMargin = dp(1)
                        rightMargin = dp(1)
                        topMargin = dp(1)
                        bottomMargin = dp(1)
                    })
                }
                grid.addView(row, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
        }

        presets.forEachIndexed { index, preset ->
            val option = actionButton(preset.label) {
                selectedPreset = preset
                state = MineState(preset.size, preset.mineCount)
                status.text = state.statusText()
                updatePresetButtons()
                render()
            }
            presetButtons.add(option)
            presetRow.addView(option, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                leftMargin = dp(3)
                rightMargin = dp(3)
            })
        }
        page.addView(makeText("Размер поля и количество мин", 13f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(4))
        }, matchWrap())
        page.addView(presetRow, matchWrap())
        updatePresetButtons()
        page.addView(grid, matchWrap())
        render()

        page.addView(actionButton("Новая игра") {
            state = MineState(selectedPreset.size, selectedPreset.mineCount)
            status.text = state.statusText()
            render()
        }, matchWrap().apply { topMargin = dp(14) })
        showPage(page)
    }

    private fun showCheckers() {
        val page = createGamePage("Шашки", "Победи соперника, лишив его возможных ходов.")
        var vsComputer = true
        val status = makeText("Ход светлых", 16f, ink).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
        }
        lateinit var board: CheckersBoardView
        lateinit var modeButton: TextView
        modeButton = actionButton("Режим: против компьютера") {
            vsComputer = !vsComputer
            modeButton.text = if (vsComputer) "Режим: против компьютера" else "Режим: два игрока"
            board.setVsComputer(vsComputer)
        }
        page.addView(modeButton, matchWrap())
        page.addView(status, matchWrap())
        board = CheckersBoardView(this, vsComputer) { message -> status.text = message }
        page.addView(board, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(350)
        ))

        var requireCapture = true
        var allowBackwardCapture = true
        var useFlyingKings = true
        page.addView(actionButton("Правила") {
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(8), dp(18), dp(4))
            }
            val mandatoryCapture = CheckBox(this).apply {
                text = "Обязательное взятие"
                isChecked = requireCapture
                setTextColor(ink)
            }
            val menCaptureBackward = CheckBox(this).apply {
                text = "Простая шашка может бить назад"
                isChecked = allowBackwardCapture
                setTextColor(ink)
            }
            val flyingKings = CheckBox(this).apply {
                text = "Дальнобойная дамка"
                isChecked = useFlyingKings
                setTextColor(ink)
            }
            panel.addView(mandatoryCapture, matchWrap())
            panel.addView(menCaptureBackward, matchWrap())
            panel.addView(flyingKings, matchWrap())
            panel.addView(makeText(
                "Шашки ходят вперёд. Настройки определяют, обязательно ли брать фигуру, может ли простая шашка бить назад и насколько далеко ходит дамка. Если после взятия есть продолжение, серия завершается после последнего взятия.",
                13f, muted
            ).apply {
                setPadding(0, dp(8), 0, dp(4))
            }, matchWrap())

            AlertDialog.Builder(this)
                .setTitle("Правила и настройки")
                .setView(panel)
                .setPositiveButton("Применить") { _, _ ->
                    requireCapture = mandatoryCapture.isChecked
                    allowBackwardCapture = menCaptureBackward.isChecked
                    useFlyingKings = flyingKings.isChecked
                    board.setRules(requireCapture, allowBackwardCapture, useFlyingKings)
                }
                .setNegativeButton("Отмена", null)
                .show()
        }, matchWrap().apply { topMargin = dp(8) })

        page.addView(actionButton("Новая партия") { board.newGame() }, matchWrap().apply {
            topMargin = dp(12)
        })
        showPage(page)
    }

    private fun showTicTacToe() {
        val page = createGamePage("Крестики-нолики", "Собери три одинаковых знака в ряд.")
        var vsComputer = true
        var turn = "X"
        var finished = false
        val status = makeText("Твой ход: X", 17f, ink).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(12))
        }
        page.addView(status, matchWrap())
        val grid = GridLayout(this).apply {
            columnCount = 3
            rowCount = 3
            useDefaultMargins = false
        }
        page.addView(grid, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(300)
        ).apply {
            leftMargin = dp(6)
            rightMargin = dp(6)
        })
        val cells = Array(3) { arrayOfNulls<TextView>(3) }
        val values = Array(3) { arrayOfNulls<String>(3) }
        fun render() {
            for (r in 0..2) for (c in 0..2) cells[r][c]?.text = values[r][c] ?: ""
        }
        fun updateAfterMove() {
            val winner = ticTacToeWinner(values)
            when {
                winner != null -> {
                    finished = true
                    status.text = "Победили: $winner!"
                }
                values.all { line -> line.all { it != null } } -> {
                    finished = true
                    status.text = "Ничья!"
                }
                else -> {
                    turn = if (turn == "X") "O" else "X"
                    status.text = if (vsComputer) "Твой ход: X" else "Ход: $turn"
                }
            }
        }
        fun reset() {
            for (r in 0..2) for (c in 0..2) values[r][c] = null
            turn = "X"
            finished = false
            status.text = if (vsComputer) "Твой ход: X" else "Ход: X"
            render()
        }
        val modeButton = actionButton("Режим: против компьютера") { }
        page.addView(modeButton, matchWrap())
        page.addView(actionButton("Правила") {
            AlertDialog.Builder(this)
                .setTitle("Правила — крестики-нолики")
                .setMessage("Игроки по очереди ставят X и O в пустые клетки. Побеждает тот, кто первым соберёт три своих знака по горизонтали, вертикали или диагонали. Если поле заполнено и победителя нет, партия заканчивается вничью.")
                .setPositiveButton("Понятно", null)
                .show()
        }, matchWrap().apply { topMargin = dp(6) })
        modeButton.setOnClickListener {
            vsComputer = !vsComputer
            modeButton.text = if (vsComputer) "Режим: против компьютера" else "Режим: два игрока"
            reset()
        }
        for (r in 0..2) {
            for (c in 0..2) {
                val cell = TextView(this).apply {
                    gravity = Gravity.CENTER
                    textSize = 40f
                    setTextColor(ink)
                    background = roundedCell(Color.rgb(218, 232, 237), dp(12).toFloat())
                    setOnClickListener {
                        if (finished || values[r][c] != null || (vsComputer && turn != "X")) return@setOnClickListener
                        values[r][c] = turn
                        updateAfterMove()
                        if (!finished && vsComputer) {
                            val move = bestTicTacToeMove(values)
                            if (move != null) {
                                values[move.first][move.second] = "O"
                                val winner = ticTacToeWinner(values)
                                when {
                                    winner != null -> {
                                        finished = true
                                        status.text = "Победили: $winner!"
                                    }
                                    values.all { line -> line.all { it != null } } -> {
                                        finished = true
                                        status.text = "Ничья!"
                                    }
                                    else -> {
                                        turn = "X"
                                        status.text = "Твой ход: X"
                                    }
                                }
                            }
                        }
                        render()
                    }
                }
                cells[r][c] = cell
                val params = GridLayout.LayoutParams(
                    GridLayout.spec(r, 1, 1f),
                    GridLayout.spec(c, 1, 1f)
                ).apply {
                    width = 0
                    height = 0
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                }
                grid.addView(cell, params)
            }
        }
        page.addView(actionButton("Новая партия") { reset() }, matchWrap().apply {
            topMargin = dp(14)
        })
        showPage(page)
    }

    private fun ticTacToeWinner(board: Array<Array<String?>>): String? {
        val lines = mutableListOf<List<String?>>()
        for (i in 0..2) {
            lines.add((0..2).map { c -> board[i][c] })
            lines.add((0..2).map { r -> board[r][i] })
        }
        lines.add((0..2).map { i -> board[i][i] })
        lines.add((0..2).map { i -> board[i][2 - i] })
        return lines.firstOrNull { it[0] != null && it[0] == it[1] && it[1] == it[2] }?.get(0)
    }

    private fun bestTicTacToeMove(board: Array<Array<String?>>): Pair<Int, Int>? {
        var bestScore = Int.MIN_VALUE
        var bestMove: Pair<Int, Int>? = null
        for (r in 0..2) for (c in 0..2) {
            if (board[r][c] != null) continue
            board[r][c] = "O"
            val score = minimaxTicTacToe(board, false, 0)
            board[r][c] = null
            if (score > bestScore) {
                bestScore = score
                bestMove = r to c
            }
        }
        return bestMove
    }

    private fun minimaxTicTacToe(board: Array<Array<String?>>, maximizingO: Boolean, depth: Int): Int {
        when (ticTacToeWinner(board)) {
            "O" -> return 10 - depth
            "X" -> return depth - 10
        }
        if (board.all { row -> row.all { it != null } }) return 0
        var best = if (maximizingO) Int.MIN_VALUE else Int.MAX_VALUE
        for (r in 0..2) for (c in 0..2) {
            if (board[r][c] != null) continue
            board[r][c] = if (maximizingO) "O" else "X"
            val score = minimaxTicTacToe(board, !maximizingO, depth + 1)
            board[r][c] = null
            best = if (maximizingO) maxOf(best, score) else minOf(best, score)
        }
        return best
    }

    private fun createGamePage(title: String, description: String): LinearLayout {
        currentPageIsGame = true
        val page = createPage()
        page.addView(actionButton("← Все игры") { showGameHub() }, matchWrap())
        page.addView(makeTitle(title, 27f, true).apply {
            setPadding(0, dp(18), 0, dp(4))
        }, matchWrap())
        page.addView(makeText(description, 14f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(4), dp(8))
        }, matchWrap())
        return page
    }

    private fun createPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(18), dp(18), dp(18), dp(24))
        background = roundedBackground(pageBackground, dp(22).toFloat())
    }

    private fun showPage(page: LinearLayout) {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(pageBackground)
            addView(page)
        }
        setContentView(scroll)
    }

    private fun gameCard(title: String, description: String, onClick: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(15), dp(18), dp(15))
            background = roundedBackground(Color.WHITE, dp(16).toFloat())
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            addView(makeTitle(title, 19f, true).apply { gravity = Gravity.START }, matchWrap())
            addView(makeText(description, 13f, muted).apply {
                setPadding(0, dp(4), 0, 0)
            }, matchWrap())
        }

    private fun actionButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 16f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(dp(12), dp(14), dp(12), dp(14))
        background = roundedBackground(accent, dp(12).toFloat())
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun makeTitle(value: String, size: Float, bold: Boolean = false): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(ink)
        gravity = Gravity.CENTER
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun makeText(value: String, size: Float, color: Int): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun roundedBackground(color: Int, radius: Float) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }

    private fun roundedCell(color: Int, radius: Float) = roundedBackground(color, radius)

    private fun mineNumberColor(number: Int): Int = when (number) {
        1 -> Color.rgb(38, 93, 179)
        2 -> Color.rgb(40, 130, 75)
        3 -> Color.rgb(190, 65, 60)
        4 -> Color.rgb(90, 68, 150)
        5 -> Color.rgb(145, 75, 43)
        else -> ink
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private data class MinePreset(val label: String, val size: Int, val mineCount: Int)

    private class MineState(val size: Int = 9, val mineCount: Int = 10) {
        val mines = Array(size) { BooleanArray(size) }
        val revealed = Array(size) { BooleanArray(size) }
        val flagged = Array(size) { BooleanArray(size) }
        val adjacent = Array(size) { IntArray(size) }
        var started = false
        var finished = false
        var won = false

        init {
            require(size >= 2 && mineCount in 1 until size * size)
        }

        fun placeMines(safeRow: Int, safeCol: Int) {
            val candidates = mutableListOf<Pair<Int, Int>>()
            for (r in 0 until size) for (c in 0 until size) {
                if (r != safeRow || c != safeCol) candidates.add(r to c)
            }
            candidates.shuffle()
            for ((r, c) in candidates.take(mineCount)) mines[r][c] = true
            for (r in 0 until size) for (c in 0 until size) {
                adjacent[r][c] = neighbors(r, c).count { mines[it.first][it.second] }
            }
        }

        fun reveal(row: Int, col: Int) {
            if (row !in 0 until size || col !in 0 until size ||
                revealed[row][col] || flagged[row][col] || finished
            ) return
            revealed[row][col] = true
            if (mines[row][col]) {
                finished = true
                for (r in 0 until size) for (c in 0 until size) {
                    if (mines[r][c]) revealed[r][c] = true
                }
                return
            }
            if (adjacent[row][col] == 0) {
                for ((r, c) in neighbors(row, col)) {
                    if (!revealed[r][c] && !mines[r][c]) reveal(r, c)
                }
            }
        }

        fun checkWin() {
            val safeCells = size * size - mineCount
            if (!finished && (0 until size).sumOf { r -> revealed[r].count { it } } == safeCells) {
                finished = true
                won = true
            }
        }

        fun statusText(): String = when {
            won -> "Победа! Все безопасные клетки открыты."
            finished -> "Бум! Это была мина. Начни новую игру."
            else -> "Мины: $mineCount · Флажки: ${(0 until size).sumOf { r -> flagged[r].count { it } }}"
        }

        private fun neighbors(row: Int, col: Int): List<Pair<Int, Int>> {
            val result = mutableListOf<Pair<Int, Int>>()
            for (dr in -1..1) for (dc in -1..1) {
                if (dr == 0 && dc == 0) continue
                val r = row + dr
                val c = col + dc
                if (r in 0 until size && c in 0 until size) result.add(r to c)
            }
            return result
        }
    }

}

private class Game2048View(
    context: android.content.Context,
    private val onStateChanged: (score: Int, won: Boolean, finished: Boolean) -> Unit
) : View(context) {
    private data class MovingTile(
        val fromRow: Int,
        val fromCol: Int,
        val toRow: Int,
        val toCol: Int,
        val value: Int,
        val mergeId: Int? = null,
        val mergedValue: Int? = null
    )

    private data class SourceTile(val row: Int, val col: Int, val value: Int)

    private val density = resources.displayMetrics.density
    private val board = Array(4) { IntArray(4) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var score = 0
    private var hasWon = false
    private var isFinished = false
    private var downX = 0f
    private var downY = 0f
    private val gap = 7f * density
    private val corner = 7f * density
    private var movingTiles: List<MovingTile> = emptyList()
    private var moveProgress = 1f
    private var movementAnimator: ValueAnimator? = null
    private var spawnPosition: Pair<Int, Int>? = null
    private var spawnProgress = 1f
    private var spawnAnimator: ValueAnimator? = null
    private var animationGeneration = 0

    init {
        newGame()
    }

    fun newGame() {
        animationGeneration++
        movementAnimator?.cancel()
        spawnAnimator?.cancel()
        movementAnimator = null
        spawnAnimator = null
        movingTiles = emptyList()
        spawnPosition = null
        moveProgress = 1f
        spawnProgress = 1f
        for (r in 0..3) board[r].fill(0)
        score = 0
        hasWon = false
        isFinished = false
        spawnTile()
        spawnTile()
        notifyChange()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = min(width.toFloat(), height.toFloat())
        val left = (width - side) / 2f
        val top = (height - side) / 2f
        paint.alpha = 255
        paint.color = Color.rgb(187, 173, 160)
        canvas.drawRoundRect(RectF(left, top, left + side, top + side), 12f * density, 12f * density, paint)
        val cell = (side - gap * 5f) / 4f

        for (r in 0..3) for (c in 0..3) {
            val x = left + gap + c * (cell + gap)
            val y = top + gap + r * (cell + gap)
            paint.alpha = 255
            paint.color = tileColor(0)
            canvas.drawRoundRect(RectF(x, y, x + cell, y + cell), corner, corner, paint)
        }

        val movingSources = movingTiles.map { it.fromRow to it.fromCol }.toSet()
        for (r in 0..3) for (c in 0..3) {
            val value = board[r][c]
            if (value == 0 || (r to c) in movingSources) continue
            val x = left + gap + c * (cell + gap) + cell / 2f
            val y = top + gap + r * (cell + gap) + cell / 2f
            val scale = if (spawnPosition == (r to c)) spawnProgress else 1f
            drawTile(canvas, x, y, cell, value, scale, 1f)
        }

        val progress = moveProgress
        movingTiles.filter { it.mergeId == null }.forEach { tile ->
            val x = tileCenterX(left, cell, tile.toCol, tile.fromCol, progress)
            val y = tileCenterY(top, cell, tile.toRow, tile.fromRow, progress)
            drawTile(canvas, x, y, cell, tile.value, 1f, 1f)
        }

        val mergeGroups = movingTiles.filter { it.mergeId != null }.groupBy { it.mergeId }
        mergeGroups.values.forEach { group ->
            val first = group.first()
            val targetX = left + gap + first.toCol * (cell + gap) + cell / 2f
            val targetY = top + gap + first.toRow * (cell + gap) + cell / 2f
            if (progress < 0.82f) {
                val alpha = ((0.82f - progress) / 0.42f).coerceIn(0f, 1f)
                group.forEach { tile ->
                    val x = tileCenterX(left, cell, tile.toCol, tile.fromCol, progress)
                    val y = tileCenterY(top, cell, tile.toRow, tile.fromRow, progress)
                    drawTile(canvas, x, y, cell, tile.value, 1f, alpha)
                }
            } else {
                val mergeProgress = ((progress - 0.82f) / 0.18f).coerceIn(0f, 1f)
                val scale = 0.82f + 0.18f * mergeProgress
                drawTile(canvas, targetX, targetY, cell, first.mergedValue ?: first.value, scale, 1f)
            }
        }
    }

    private fun tileCenterX(left: Float, cell: Float, targetCol: Int, sourceCol: Int, progress: Float): Float {
        val from = left + gap + sourceCol * (cell + gap) + cell / 2f
        val to = left + gap + targetCol * (cell + gap) + cell / 2f
        return from + (to - from) * progress
    }

    private fun tileCenterY(top: Float, cell: Float, targetRow: Int, sourceRow: Int, progress: Float): Float {
        val from = top + gap + sourceRow * (cell + gap) + cell / 2f
        val to = top + gap + targetRow * (cell + gap) + cell / 2f
        return from + (to - from) * progress
    }

    private fun drawTile(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        cell: Float,
        value: Int,
        scale: Float,
        alpha: Float
    ) {
        val half = cell * 0.46f * scale
        val rect = RectF(centerX - half, centerY - half, centerX + half, centerY + half)
        paint.color = tileColor(value)
        paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(rect, corner * scale, corner * scale, paint)
        if (value != 0 && alpha > 0f) {
            paint.color = if (value <= 4) Color.rgb(105, 94, 82) else Color.WHITE
            paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            paint.textSize = cell * if (value >= 1024) 0.28f else if (value >= 128) 0.32f else 0.38f
            val baseline = centerY - (paint.ascent() + paint.descent()) / 2f
            canvas.drawText(value.toString(), centerX, baseline, paint)
        }
        paint.alpha = 255
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (movementAnimator != null || spawnAnimator != null) return true
                val dx = event.x - downX
                val dy = event.y - downY
                if (maxOf(abs(dx), abs(dy)) > 28f * density) {
                    if (abs(dx) > abs(dy)) move(if (dx > 0) Direction.RIGHT else Direction.LEFT)
                    else move(if (dy > 0) Direction.DOWN else Direction.UP)
                }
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

    override fun onDetachedFromWindow() {
        animationGeneration++
        movementAnimator?.cancel()
        spawnAnimator?.cancel()
        movementAnimator = null
        spawnAnimator = null
        movingTiles = emptyList()
        spawnPosition = null
        super.onDetachedFromWindow()
    }

    private enum class Direction { LEFT, RIGHT, UP, DOWN }

    private fun move(direction: Direction) {
        if (isFinished || movementAnimator != null || spawnAnimator != null) return

        val nextBoard = Array(4) { IntArray(4) }
        val motions = mutableListOf<MovingTile>()
        var gainedScore = 0
        var nextMergeId = 0

        fun linePosition(line: Int, step: Int): Pair<Int, Int> = when (direction) {
            Direction.LEFT -> line to step
            Direction.RIGHT -> line to (3 - step)
            Direction.UP -> step to line
            Direction.DOWN -> (3 - step) to line
        }

        for (line in 0..3) {
            val positions = (0..3).map { linePosition(line, it) }
            val sources = positions.mapNotNull { (r, c) ->
                board[r][c].takeIf { it != 0 }?.let { SourceTile(r, c, it) }
            }
            var input = 0
            var output = 0
            while (input < sources.size) {
                val first = sources[input]
                val second = sources.getOrNull(input + 1)
                val target = positions[output]
                if (second != null && second.value == first.value) {
                    val mergedValue = first.value * 2
                    nextBoard[target.first][target.second] = mergedValue
                    motions.add(MovingTile(first.row, first.col, target.first, target.second,
                        first.value, nextMergeId, mergedValue))
                    motions.add(MovingTile(second.row, second.col, target.first, target.second,
                        second.value, nextMergeId, mergedValue))
                    nextMergeId++
                    gainedScore += mergedValue
                    input += 2
                } else {
                    nextBoard[target.first][target.second] = first.value
                    if (first.row != target.first || first.col != target.second) {
                        motions.add(MovingTile(first.row, first.col, target.first, target.second, first.value))
                    }
                    input++
                }
                output++
            }
        }

        val changed = (0..3).any { r -> (0..3).any { c -> nextBoard[r][c] != board[r][c] } }
        if (!changed) return

        movingTiles = motions
        moveProgress = 0f
        val token = ++animationGeneration
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 190L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                if (token == animationGeneration) {
                    moveProgress = it.animatedValue as Float
                    invalidate()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (token != animationGeneration) return
                    movementAnimator = null
                    movingTiles = emptyList()
                    for (r in 0..3) nextBoard[r].copyInto(board[r])
                    score += gainedScore
                    if (!hasWon && board.any { row -> row.any { it == 2048 } }) hasWon = true
                    val spawned = spawnTile()
                    if (spawned != null) animateSpawn(spawned, token)
                    else {
                        if (!canMove()) isFinished = true
                        notifyChange()
                        invalidate()
                    }
                }
            })
        }
        movementAnimator = animator
        animator.start()
    }

    private fun animateSpawn(position: Pair<Int, Int>, moveToken: Int) {
        spawnPosition = position
        spawnProgress = 0.15f
        val animator = ValueAnimator.ofFloat(0.15f, 1f).apply {
            duration = 125L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                if (moveToken == animationGeneration) {
                    spawnProgress = it.animatedValue as Float
                    invalidate()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (moveToken != animationGeneration) return
                    spawnAnimator = null
                    spawnPosition = null
                    spawnProgress = 1f
                    if (!canMove()) isFinished = true
                    notifyChange()
                    invalidate()
                }
            })
        }
        spawnAnimator = animator
        animator.start()
    }

    private fun merge(values: List<Int>): List<Int> {
        val compact = values.filter { it != 0 }
        val result = mutableListOf<Int>()
        var i = 0
        while (i < compact.size) {
            if (i + 1 < compact.size && compact[i] == compact[i + 1]) {
                result.add(compact[i] * 2)
                i += 2
            } else {
                result.add(compact[i])
                i++
            }
        }
        while (result.size < 4) result.add(0)
        return result
    }

    private fun spawnTile(): Pair<Int, Int>? {
        val empty = mutableListOf<Pair<Int, Int>>()
        for (r in 0..3) for (c in 0..3) if (board[r][c] == 0) empty.add(r to c)
        if (empty.isEmpty()) return null
        val position = empty.random()
        board[position.first][position.second] = if (Random.nextInt(10) == 0) 4 else 2
        return position
    }

    private fun canMove(): Boolean {
        for (r in 0..3) for (c in 0..3) {
            if (board[r][c] == 0) return true
            if (r < 3 && board[r][c] == board[r + 1][c]) return true
            if (c < 3 && board[r][c] == board[r][c + 1]) return true
        }
        return false
    }

    private fun notifyChange() = onStateChanged(score, hasWon, isFinished)

    private fun tileColor(value: Int): Int = when (value) {
        0 -> Color.rgb(205, 193, 180)
        2 -> Color.rgb(238, 228, 218)
        4 -> Color.rgb(237, 224, 200)
        8 -> Color.rgb(242, 177, 121)
        16 -> Color.rgb(245, 149, 99)
        32 -> Color.rgb(246, 124, 95)
        64 -> Color.rgb(246, 94, 59)
        128 -> Color.rgb(237, 207, 114)
        256 -> Color.rgb(237, 204, 97)
        512 -> Color.rgb(237, 200, 80)
        1024 -> Color.rgb(237, 197, 63)
        else -> Color.rgb(237, 194, 46)
    }
}

private class CheckersBoardView(
    context: android.content.Context,
    private var vsComputer: Boolean,
    private val onStatusChanged: (String) -> Unit
) : View(context) {
    private data class Piece(val side: Int, var king: Boolean = false)
    private data class Move(
        val fromRow: Int,
        val fromCol: Int,
        val toRow: Int,
        val toCol: Int,
        val captured: Pair<Int, Int>? = null
    )
    private data class ActiveMove(
        val move: Move,
        val piece: Piece,
        val capturedPiece: Piece?,
        val becameKing: Boolean,
        var progress: Float = 0f
    )

    private val board = Array(8) { arrayOfNulls<Piece>(8) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val aiHandler = Handler(Looper.getMainLooper())
    private val aiExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PonyChaos-Checkers-AI").apply { isDaemon = true }
    }
    private var aiRunnable: Runnable? = null
    private var aiGeneration = 0
    private var aiThinking = false
    private var moveAnimationGeneration = 0
    private var moveAnimator: ValueAnimator? = null
    private var activeAnimation: ActiveMove? = null
    private var moveAnimating = false
    private var turn = 1
    private var selected: Pair<Int, Int>? = null
    private var mustContinue = false
    private var gameFinished = false
    private val positionOccurrences = mutableMapOf<String, Int>()
    @Volatile private var mandatoryCapture = true
    @Volatile private var menCaptureBackward = true
    @Volatile private var flyingKings = true

    init {
        newGame()
    }

    fun setRules(requireCapture: Boolean, allowBackwardCapture: Boolean, useFlyingKings: Boolean) {
        mandatoryCapture = requireCapture
        menCaptureBackward = allowBackwardCapture
        flyingKings = useFlyingKings
        newGame()
    }

    fun setVsComputer(enabled: Boolean) {
        vsComputer = enabled
        invalidatePendingComputerMove()
        if (gameFinished) return
        setStatus(when {
            vsComputer && turn == 2 -> "Компьютер думает…"
            turn == 1 -> "Твой ход — светлые"
            else -> "Ход тёмных"
        })
        if (vsComputer && turn == 2) scheduleComputerMove()
        invalidate()
    }

    fun newGame() {
        invalidatePendingComputerMove()
        moveAnimationGeneration++
        moveAnimator?.cancel()
        moveAnimator = null
        activeAnimation = null
        moveAnimating = false
        for (r in 0..7) for (c in 0..7) board[r][c] = null
        for (r in 0..2) for (c in 0..7) if ((r + c) % 2 == 1) board[r][c] = Piece(2)
        for (r in 5..7) for (c in 0..7) if ((r + c) % 2 == 1) board[r][c] = Piece(1)
        turn = 1
        selected = null
        mustContinue = false
        gameFinished = false
        positionOccurrences.clear()
        recordPosition()
        setStatus("Твой ход — светлые")
        invalidate()
    }

    private fun invalidatePendingComputerMove() {
        aiGeneration++
        aiRunnable?.let(aiHandler::removeCallbacks)
        aiRunnable = null
        aiThinking = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (vsComputer && turn == 2 && !gameFinished && !moveAnimating) {
            scheduleComputerMove()
        }
    }

    override fun onDetachedFromWindow() {
        invalidatePendingComputerMove()
        // Finish a logical move if its visual animation is interrupted by navigation.
        val interruptedMove = activeAnimation?.move
        moveAnimationGeneration++
        moveAnimator?.cancel()
        moveAnimator = null
        activeAnimation = null
        moveAnimating = false
        if (interruptedMove != null) completeMove(interruptedMove)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = min(width.toFloat(), height.toFloat())
        val left = (width - side) / 2f
        val top = (height - side) / 2f
        val cell = side / 8f
        val animation = activeAnimation

        for (r in 0..7) for (c in 0..7) {
            val x = left + c * cell
            val y = top + r * cell
            paint.alpha = 255
            paint.color = if ((r + c) % 2 == 0) Color.rgb(232, 221, 202) else Color.rgb(117, 83, 66)
            canvas.drawRect(x, y, x + cell, y + cell, paint)
            if (selected == (r to c)) {
                paint.color = Color.rgb(86, 190, 145)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3f * resources.displayMetrics.density
                canvas.drawRect(x + 2, y + 2, x + cell - 2, y + cell - 2, paint)
                paint.style = Paint.Style.FILL
            }
        }

        selected?.let { (r, c) ->
            for (move in legalMovesForPiece(board, turn, r, c)) {
                val cx = left + (move.toCol + 0.5f) * cell
                val cy = top + (move.toRow + 0.5f) * cell
                paint.alpha = 255
                paint.color = Color.argb(175, 115, 220, 165)
                canvas.drawCircle(cx, cy, cell * 0.15f, paint)
            }
        }

        for (r in 0..7) for (c in 0..7) {
            val piece = board[r][c] ?: continue
            if (animation != null && r == animation.move.toRow && c == animation.move.toCol) continue
            val cx = left + (c + 0.5f) * cell
            val cy = top + (r + 0.5f) * cell
            drawPiece(canvas, piece, cx, cy, cell)
        }

        if (animation != null) {
            val progress = animation.progress.coerceIn(0f, 1f)
            val eased = progress * progress * (3f - 2f * progress)
            animation.capturedPiece?.let { captured ->
                val capture = animation.move.captured
                if (capture != null) {
                    val capturedX = left + (capture.second + 0.5f) * cell
                    val capturedY = top + (capture.first + 0.5f) * cell
                    drawPiece(canvas, captured, capturedX, capturedY, cell,
                        ((1f - eased) * 255f).toInt().coerceIn(0, 255))
                }
            }
            val fromX = left + (animation.move.fromCol + 0.5f) * cell
            val fromY = top + (animation.move.fromRow + 0.5f) * cell
            val toX = left + (animation.move.toCol + 0.5f) * cell
            val toY = top + (animation.move.toRow + 0.5f) * cell
            val currentX = fromX + (toX - fromX) * eased
            val currentY = fromY + (toY - fromY) * eased
            val showKing = animation.piece.king || (animation.becameKing && progress >= 0.72f)
            drawPiece(canvas, animation.piece, currentX, currentY, cell, 255, showKing)
        }

        if (vsComputer && turn == 2 && !gameFinished && aiThinking && !moveAnimating) {
            paint.alpha = 255
            paint.color = Color.argb(110, 22, 32, 40)
            canvas.drawRect(left, top, left + side, top + side, paint)
            paint.color = Color.WHITE
            paint.textSize = 17f * resources.displayMetrics.density
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("Компьютер думает…", width / 2f, top + side / 2f, paint)
        }
    }

    private fun drawPiece(
        canvas: Canvas,
        piece: Piece,
        cx: Float,
        cy: Float,
        cell: Float,
        alpha: Int = 255,
        kingOverride: Boolean = piece.king
    ) {
        val pieceAlpha = alpha.coerceIn(0, 255)
        val radius = cell * 0.36f
        paint.color = if (piece.side == 1) Color.rgb(239, 230, 211) else Color.rgb(49, 54, 60)
        paint.alpha = pieceAlpha
        canvas.drawCircle(cx, cy, radius, paint)
        paint.color = if (piece.side == 1) Color.rgb(166, 145, 116) else Color.rgb(18, 22, 27)
        paint.alpha = pieceAlpha
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = cell * 0.045f
        canvas.drawCircle(cx, cy, radius * 0.82f, paint)
        paint.style = Paint.Style.FILL
        if (kingOverride) {
            paint.color = if (piece.side == 1) Color.rgb(145, 79, 35) else Color.rgb(245, 206, 93)
            paint.alpha = pieceAlpha
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = cell * 0.43f
            paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            val baseline = cy - (paint.ascent() + paint.descent()) / 2f
            canvas.drawText("Д", cx, baseline, paint)
        }
        paint.alpha = 255
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (moveAnimating || (vsComputer && turn == 2)) return true
        if (event.action == MotionEvent.ACTION_UP && !gameFinished) {
            val side = min(width.toFloat(), height.toFloat())
            val left = (width - side) / 2f
            val top = (height - side) / 2f
            val cell = side / 8f
            val col = ((event.x - left) / cell).toInt()
            val row = ((event.y - top) / cell).toInt()
            if (row in 0..7 && col in 0..7) handleSquare(row, col)
            performClick()
            return true
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun handleSquare(row: Int, col: Int) {
        val current = selected
        if (current != null) {
            val possible = legalMovesForPiece(board, turn, current.first, current.second)
            val move = possible.firstOrNull { it.toRow == row && it.toCol == col }
            if (move != null) {
                executeMove(move)
                return
            }
            if (mustContinue) return
            if (row == current.first && col == current.second) {
                selected = null
            } else if (board[row][col]?.side == turn && legalMovesForPiece(board, turn, row, col).isNotEmpty()) {
                selected = row to col
            } else {
                selected = null
            }
        } else if (board[row][col]?.side == turn && legalMovesForPiece(board, turn, row, col).isNotEmpty()) {
            selected = row to col
        }
        invalidate()
    }

    private fun executeMove(move: Move) {
        if (moveAnimating) return
        val movingPiece = board[move.fromRow][move.fromCol]?.let { Piece(it.side, it.king) } ?: return
        val capturedPiece = move.captured?.let { (r, c) ->
            board[r][c]?.let { Piece(it.side, it.king) }
        }
        val wasKing = movingPiece.king
        applyMove(board, move)
        val becameKing = !wasKing && (board[move.toRow][move.toCol]?.king == true)
        startMoveAnimation(move, movingPiece, capturedPiece, becameKing)
    }

    private fun startMoveAnimation(
        move: Move,
        movingPiece: Piece,
        capturedPiece: Piece?,
        becameKing: Boolean
    ) {
        moveAnimating = true
        val token = ++moveAnimationGeneration
        activeAnimation = ActiveMove(move, movingPiece, capturedPiece, becameKing)
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 205L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                if (token == moveAnimationGeneration) {
                    activeAnimation?.progress = it.animatedValue as Float
                    invalidate()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (token != moveAnimationGeneration) return
                    moveAnimator = null
                    activeAnimation = null
                    moveAnimating = false
                    invalidate()
                    completeMove(move)
                }
            })
        }
        moveAnimator = animator
        animator.start()
    }

    private fun completeMove(move: Move) {
        if (move.captured != null && captureMovesForPiece(board, move.toRow, move.toCol).isNotEmpty()) {
            selected = move.toRow to move.toCol
            mustContinue = true
            setStatus(sideName(turn) + ": продолжай взятие")
            invalidate()
            if (vsComputer && turn == 2) scheduleComputerMove()
            return
        }

        turn = otherSide(turn)
        selected = null
        mustContinue = false
        val winner = when {
            piecesCount(board, turn) == 0 -> otherSide(turn)
            allMoves(board, turn).isEmpty() -> otherSide(turn)
            else -> 0
        }
        if (winner != 0) {
            gameFinished = true
            setStatus("Победили " + sideName(winner).lowercase() + "!")
        } else if (recordPosition()) {
            gameFinished = true
            setStatus("Ничья — позиция повторилась трижды.")
        } else if (vsComputer && turn == 2) {
            setStatus("Компьютер думает…")
            scheduleComputerMove()
        } else {
            setStatus(if (turn == 1) "Твой ход — светлые" else "Ход тёмных")
        }
        invalidate()
    }

    private fun scheduleComputerMove() {
        if (!vsComputer || turn != 2 || gameFinished || !isAttachedToWindow || moveAnimating) return
        aiRunnable?.let(aiHandler::removeCallbacks)
        aiGeneration++
        val request = aiGeneration
        aiThinking = true
        setStatus("Компьютер думает…")
        invalidate()

        val task = Runnable {
            aiRunnable = null
            if (request != aiGeneration || !vsComputer || turn != 2 || gameFinished || !isAttachedToWindow) {
                aiThinking = false
                return@Runnable
            }
            val position = copyBoard(board)
            val forcedFrom = if (mustContinue) selected else null
            aiExecutor.execute {
                val chosenMove = try {
                    chooseComputerMove(position, forcedFrom)
                } catch (_: Exception) {
                    null
                }
                aiHandler.post {
                    if (request != aiGeneration) return@post
                    aiThinking = false
                    if (!isAttachedToWindow || !vsComputer || turn != 2 || gameFinished) {
                        invalidate()
                        return@post
                    }
                    if (chosenMove == null) {
                        gameFinished = true
                        setStatus("Победа! У компьютера нет доступных ходов.")
                        invalidate()
                    } else {
                        selected = chosenMove.fromRow to chosenMove.fromCol
                        executeMove(chosenMove)
                    }
                }
            }
        }
        aiRunnable = task
        aiHandler.postDelayed(task, 140L)
    }

    private fun chooseComputerMove(position: Array<Array<Piece?>>, forcedFrom: Pair<Int, Int>?): Move? {
        val moves = if (forcedFrom != null) {
            captureMovesForPiece(position, forcedFrom.first, forcedFrom.second)
        } else {
            allMoves(position, 2)
        }
        if (moves.isEmpty()) return null
        var bestMove: Move? = null
        var bestScore = Int.MIN_VALUE
        for (move in moves) {
            val next = copyBoard(position)
            applyMove(next, move)
            val continuing = move.captured != null && captureMovesForPiece(next, move.toRow, move.toCol).isNotEmpty()
            val nextSide = if (continuing) 2 else 1
            val forced = if (continuing) move.toRow to move.toCol else null
            val score = search(next, nextSide, 3, Int.MIN_VALUE + 1, Int.MAX_VALUE - 1, 0, forced)
            if (score > bestScore) {
                bestScore = score
                bestMove = move
            }
        }
        return bestMove
    }

    private fun search(
        position: Array<Array<Piece?>>,
        sideToMove: Int,
        depth: Int,
        alphaStart: Int,
        betaStart: Int,
        ply: Int,
        forcedFrom: Pair<Int, Int>? = null
    ): Int {
        val moves = if (forcedFrom != null) {
            captureMovesForPiece(position, forcedFrom.first, forcedFrom.second)
        } else {
            allMoves(position, sideToMove)
        }
        if (moves.isEmpty()) return if (sideToMove == 1) 100_000 + ply else -100_000 - ply
        if (depth <= 0) return evaluate(position)

        var alpha = alphaStart
        var beta = betaStart
        if (sideToMove == 2) {
            var best = Int.MIN_VALUE
            for (move in moves) {
                val next = copyBoard(position)
                applyMove(next, move)
                val continuing = move.captured != null && captureMovesForPiece(next, move.toRow, move.toCol).isNotEmpty()
                val nextSide = if (continuing) sideToMove else 1
                val forced = if (continuing) move.toRow to move.toCol else null
                best = maxOf(best, search(next, nextSide, depth - 1, alpha, beta, ply + 1, forced))
                alpha = maxOf(alpha, best)
                if (beta <= alpha) break
            }
            return best
        } else {
            var best = Int.MAX_VALUE
            for (move in moves) {
                val next = copyBoard(position)
                applyMove(next, move)
                val continuing = move.captured != null && captureMovesForPiece(next, move.toRow, move.toCol).isNotEmpty()
                val nextSide = if (continuing) sideToMove else 2
                val forced = if (continuing) move.toRow to move.toCol else null
                best = minOf(best, search(next, nextSide, depth - 1, alpha, beta, ply + 1, forced))
                beta = minOf(beta, best)
                if (beta <= alpha) break
            }
            return best
        }
    }

    private fun recordPosition(): Boolean {
        val key = buildString {
            for (row in 0..7) for (col in 0..7) {
                val piece = board[row][col]
                append(
                    when {
                        piece == null -> '.'
                        piece.side == 1 && piece.king -> 'W'
                        piece.side == 1 -> 'w'
                        piece.king -> 'B'
                        else -> 'b'
                    }
                )
            }
            append(':').append(turn)
            append(':').append(mustContinue)
            if (mustContinue) append(':').append(selected?.first).append(',').append(selected?.second)
        }
        val count = (positionOccurrences[key] ?: 0) + 1
        positionOccurrences[key] = count
        return count >= 3
    }

    private fun evaluate(position: Array<Array<Piece?>>): Int {
        var score = 0
        for (r in 0..7) for (c in 0..7) {
            val piece = position[r][c] ?: continue
            val material = if (piece.king) 185 else 100
            val advance = if (piece.side == 2) r * 3 else (7 - r) * 3
            val center = (3 - kotlin.math.abs(3.5f - c)).toInt() * 2
            val value = material + advance + center
            score += if (piece.side == 2) value else -value
        }
        return score
    }

    private fun legalMovesForPiece(position: Array<Array<Piece?>>, side: Int, row: Int, col: Int): List<Move> {
        val piece = position[row][col] ?: return emptyList()
        if (piece.side != side) return emptyList()
        val captures = allCaptureMoves(position, side)
        val pieceCaptures = captures.filter { it.fromRow == row && it.fromCol == col }
        return if (mandatoryCapture && captures.isNotEmpty()) {
            pieceCaptures
        } else {
            pieceCaptures + simpleMovesForPiece(position, row, col)
        }
    }

    private fun allMoves(position: Array<Array<Piece?>>, side: Int): List<Move> {
        val captures = allCaptureMoves(position, side)
        if (mandatoryCapture && captures.isNotEmpty()) return captures
        val result = mutableListOf<Move>()
        for (r in 0..7) for (c in 0..7) if (position[r][c]?.side == side) {
            result.addAll(captures.filter { it.fromRow == r && it.fromCol == c })
            result.addAll(simpleMovesForPiece(position, r, c))
        }
        return result
    }

    private fun allCaptureMoves(position: Array<Array<Piece?>>, side: Int): List<Move> {
        val result = mutableListOf<Move>()
        for (r in 0..7) for (c in 0..7) if (position[r][c]?.side == side) {
            result.addAll(captureMovesForPiece(position, r, c))
        }
        return result
    }

    private fun captureMovesForPiece(position: Array<Array<Piece?>>, row: Int, col: Int): List<Move> {
        val piece = position[row][col] ?: return emptyList()
        val result = mutableListOf<Move>()
        val directions = when {
            piece.king || menCaptureBackward -> listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
            piece.side == 1 -> listOf(-1 to -1, -1 to 1)
            else -> listOf(1 to -1, 1 to 1)
        }
        if (!piece.king || !flyingKings) {
            for ((dr, dc) in directions) {
                val middleR = row + dr
                val middleC = col + dc
                val targetR = row + 2 * dr
                val targetC = col + 2 * dc
                if (inside(middleR, middleC) && inside(targetR, targetC) &&
                    position[middleR][middleC]?.side == otherSide(piece.side) &&
                    position[targetR][targetC] == null
                ) {
                    result.add(Move(row, col, targetR, targetC, middleR to middleC))
                }
            }
        } else {
            for ((dr, dc) in directions) {
                var r = row + dr
                var c = col + dc
                var enemy: Pair<Int, Int>? = null
                while (inside(r, c)) {
                    val target = position[r][c]
                    if (target != null) {
                        if (target.side == piece.side || enemy != null) break
                        enemy = r to c
                    } else if (enemy != null) {
                        result.add(Move(row, col, r, c, enemy))
                    }
                    r += dr
                    c += dc
                }
            }
        }
        return result
    }

    private fun simpleMovesForPiece(position: Array<Array<Piece?>>, row: Int, col: Int): List<Move> {
        val piece = position[row][col] ?: return emptyList()
        val result = mutableListOf<Move>()
        val directions = if (piece.king) listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
        else if (piece.side == 1) listOf(-1 to -1, -1 to 1) else listOf(1 to -1, 1 to 1)
        for ((dr, dc) in directions) {
            var r = row + dr
            var c = col + dc
            while (inside(r, c) && position[r][c] == null) {
                result.add(Move(row, col, r, c))
                if (!piece.king || !flyingKings) break
                r += dr
                c += dc
            }
        }
        return result
    }

    private fun applyMove(position: Array<Array<Piece?>>, move: Move) {
        val piece = position[move.fromRow][move.fromCol] ?: return
        position[move.fromRow][move.fromCol] = null
        position[move.toRow][move.toCol] = piece
        move.captured?.let { (r, c) -> position[r][c] = null }
        if ((piece.side == 1 && move.toRow == 0) || (piece.side == 2 && move.toRow == 7)) piece.king = true
    }

    private fun copyBoard(source: Array<Array<Piece?>>): Array<Array<Piece?>> =
        Array(8) { r -> Array(8) { c -> source[r][c]?.let { Piece(it.side, it.king) } } }

    private fun piecesCount(position: Array<Array<Piece?>>, side: Int): Int =
        position.sumOf { row -> row.count { it?.side == side } }

    private fun inside(row: Int, col: Int) = row in 0..7 && col in 0..7
    private fun otherSide(side: Int) = if (side == 1) 2 else 1
    private fun sideName(side: Int) = if (side == 1) "Светлые" else "Тёмные"
    private fun setStatus(value: String) = onStatusChanged(value)
}

