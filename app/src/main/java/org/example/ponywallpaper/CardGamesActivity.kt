package org.example.ponywallpaper

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.random.Random

private object CardGamePalette {
    val page = Color.rgb(242, 247, 250)
    val ink = Color.rgb(35, 54, 68)
    val muted = Color.rgb(83, 101, 113)
    val accent = Color.rgb(24, 132, 145)
    val player = Color.rgb(222, 243, 235)
    val opponent = Color.rgb(250, 229, 226)
    val neutral = Color.rgb(232, 237, 241)
    val red = Color.rgb(190, 62, 70)
    val black = Color.rgb(40, 50, 58)
}

abstract class CardGameBaseActivity : Activity() {
    protected fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    protected fun page(title: String, description: String): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
            background = rounded(CardGamePalette.page, dp(18).toFloat())
        }
        root.addView(button("← Все игры") { finish() }, matchWrap().apply { bottomMargin = dp(8) })
        root.addView(label(title, 26f, CardGamePalette.ink, true).apply {
            setPadding(0, dp(12), 0, dp(4))
        }, matchWrap())
        root.addView(label(description, 13f, CardGamePalette.muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(4), dp(12))
        }, matchWrap())
        return root
    }

    protected fun label(textValue: String, size: Float, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
        text = textValue
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    protected fun button(textValue: String, action: () -> Unit): TextView = TextView(this).apply {
        text = textValue
        textSize = 15f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(dp(12), dp(13), dp(12), dp(13))
        background = rounded(CardGamePalette.accent, dp(12).toFloat())
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    protected fun playingCard(
        textValue: String,
        backgroundColor: Int,
        foregroundColor: Int,
        widthDp: Int,
        heightDp: Int,
        size: Float = 15f,
        action: () -> Unit
    ): TextView = TextView(this).apply {
        text = textValue
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(foregroundColor)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(3), dp(4), dp(3), dp(4))
        background = rounded(backgroundColor, dp(8).toFloat())
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(heightDp)).apply {
            leftMargin = dp(3)
            rightMargin = dp(3)
            topMargin = dp(3)
            bottomMargin = dp(3)
        }
    }

    protected fun rounded(color: Int, radius: Float): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    protected fun show(root: View) {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(CardGamePalette.page)
            addView(root)
        }
        setContentView(scroll)
    }

    protected fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    protected fun horizontalScroll(row: LinearLayout): HorizontalScrollView = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = true
        addView(row, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
    }
}

class PortauActivity : CardGameBaseActivity() {
    private val botHandler = Handler(Looper.getMainLooper())
    private lateinit var model: PortauModel
    private lateinit var status: TextView
    private lateinit var scoreLine: TextView
    private lateinit var opponentHandRow: LinearLayout
    private lateinit var boardRow: LinearLayout
    private lateinit var handRow: LinearLayout
    private lateinit var tradeOneButton: TextView
    private lateinit var tradeAllButton: TextView
    private var selectedCardIndex: Int? = null
    private var screenActive = true
    private var activeCardFlight: ImageView? = null

    private data class CardFlightSnapshot(
        val bitmap: Bitmap,
        val screenX: Int,
        val screenY: Int,
        val width: Int,
        val height: Int
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = PortauModel()
        model.newGame()
        buildScreen()
        render()
    }

    override fun onDestroy() {
        screenActive = false
        botHandler.removeCallbacksAndMessages(null)
        activeCardFlight?.let { flight ->
            flight.animate().cancel()
            (flight.parent as? ViewGroup)?.removeView(flight)
            (flight.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let {
                if (!it.isRecycled) it.recycle()
            }
            activeCardFlight = null
        }
        super.onDestroy()
    }

    private fun buildScreen() {
        val root = page(
            "Портау",
            "Соревнуйся с компьютером за заполнение карточных слотов."
        )
        status = label("Твой ход", 15f, CardGamePalette.ink, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(6))
        }
        root.addView(status, matchWrap())
        root.addView(button("Правила") {
            AlertDialog.Builder(this)
                .setTitle("Правила — Портау")
                .setMessage("Поле состоит из 13 слотов — от туза до короля. Обычную карту можно поставить только в слот своего достоинства; джокер — в любой свободный слот. Подходящей картой можно заменить джокер соперника и забрать его в руку, но очки за захват не начисляются. За обычную установку начисляется 2 очка, если с одной стороны нет соседней карты, 4 — если расстояния до ближайших карт слева и справа разные, и 7 — если расстояния одинаковые. После обычного хода добирается одна карта. Обмен одной карты стоит 1 очко; полученную при обмене карту нельзя обменять повторно в этом ходу. Если доступных ходов нет, можно бесплатно сменить всю руку, но ход будет пропущен. Когда все слоты заняты, побеждает игрок с большим количеством очков.")
                .setPositiveButton("Понятно", null)
                .show()
        }, matchWrap().apply { bottomMargin = dp(6) })
        scoreLine = label("Ты: 0 · Соперник: 0", 14f, CardGamePalette.muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }
        root.addView(scoreLine, matchWrap())

        root.addView(label("Рука соперника · все четыре карты открыты", 13f, CardGamePalette.ink, true).apply {
            setPadding(0, dp(2), 0, dp(3))
        }, matchWrap())
        opponentHandRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(horizontalScroll(opponentHandRow), matchWrap())

        root.addView(label("Игровое поле · нажми на слот после выбора карты", 13f, CardGamePalette.ink, true).apply {
            setPadding(0, dp(4), 0, dp(4))
        }, matchWrap())
        boardRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(horizontalScroll(boardRow), matchWrap())

        root.addView(label("Твоя рука", 14f, CardGamePalette.ink, true).apply {
            setPadding(0, dp(12), 0, dp(3))
        }, matchWrap())
        handRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(horizontalScroll(handRow), matchWrap())

        tradeOneButton = button("Обменять выбранную карту · −1 очко") {
            val index = selectedCardIndex ?: return@button
            if (model.tradePlayerCard(index)) {
                selectedCardIndex = null
                render()
            } else {
                status.text = model.status
                renderControlsOnly()
            }
        }
        root.addView(tradeOneButton, matchWrap().apply { topMargin = dp(10) })

        tradeAllButton = button("Сменить всю руку и пропустить ход") {
            if (model.tradeAllPlayerHand()) {
                selectedCardIndex = null
                render()
                scheduleBot()
            } else {
                status.text = model.status
                renderControlsOnly()
            }
        }
        root.addView(tradeAllButton, matchWrap().apply { topMargin = dp(8) })
        root.addView(button("Новая партия") {
            botHandler.removeCallbacksAndMessages(null)
            model.newGame()
            selectedCardIndex = null
            render()
        }, matchWrap().apply { topMargin = dp(8) })
        show(root)
    }

    private fun render() {
        status.text = model.status
        scoreLine.text = "Ты: ${model.playerScore} · Соперник: ${model.botScore} (${model.botCardCount} карт)"
        opponentHandRow.removeAllViews()
        model.botVisibleHand.forEach { card ->
            val face = playingCard(
                card.displayName(),
                Color.WHITE,
                card.foregroundColor(),
                56, 70, 13f
            ) {}
            face.isClickable = false
            face.isFocusable = false
            opponentHandRow.addView(face)
        }
        boardRow.removeAllViews()
        for (slot in 0 until 13) {
            val placed = model.board[slot]
            val labelText = placed?.card?.displayName() ?: PortauCard.slotNames[slot]
            val background = when {
                placed == null -> CardGamePalette.neutral
                placed.owner == 0 -> CardGamePalette.player
                placed.owner == 1 -> CardGamePalette.opponent
                else -> Color.WHITE
            }
            val foreground = placed?.card?.foregroundColor() ?: CardGamePalette.ink
            boardRow.addView(playingCard(labelText, background, foreground, 48, 76, 12f) {
                val selected = selectedCardIndex
                if (selected == null) {
                    model.status = if (placed == null) "Сначала выбери карту в руке." else "Этот слот уже занят."
                    render()
                } else if (model.playPlayerCard(selected, slot)) {
                    val flight = handRow.getChildAt(selected)?.let(::captureCardFlight)
                    selectedCardIndex = null
                    render()
                    if (flight != null) animateCardFlight(flight, slot)
                    scheduleBot()
                } else {
                    status.text = model.status
                }
            })
        }

        handRow.removeAllViews()
        model.playerHand.forEachIndexed { index, card ->
            val chosen = selectedCardIndex == index
            val playable = model.canPlayPlayerCard(index)
            val cardView = playingCard(
                card.displayName(),
                when {
                    chosen -> CardGamePalette.accent
                    playable -> CardGamePalette.player
                    else -> Color.WHITE
                },
                when {
                    chosen -> Color.WHITE
                    playable -> Color.rgb(35, 112, 75)
                    else -> card.foregroundColor()
                },
                66, 94, 15f
            ) {
                selectedCardIndex = if (selectedCardIndex == index) null else index
                model.status = if (selectedCardIndex == null) "Твой ход." else {
                    val hint = if (model.canPlayPlayerCard(index)) "Можно сыграть — выбери слот." else "Пока нет подходящего слота."
                    "Выбрана ${card.displayName()}. $hint"
                }
                render()
            }
            if (playable && !chosen) {
                cardView.background = rounded(CardGamePalette.player, dp(8).toFloat()).apply {
                    setStroke(dp(2), Color.rgb(52, 145, 94))
                }
            }
            handRow.addView(cardView)
        }
        renderControlsOnly()
    }

    private fun renderControlsOnly() {
        val index = selectedCardIndex
        val canTrade = index != null && model.canTradePlayerCard(index)
        tradeOneButton.isEnabled = canTrade && model.playerTurn && !model.finished
        tradeOneButton.alpha = if (tradeOneButton.isEnabled) 1f else 0.48f
        tradeAllButton.visibility = if (model.playerTurn && !model.finished && !model.hasPlayerMove()) View.VISIBLE else View.GONE
        tradeAllButton.isEnabled = model.playerTurn && !model.finished && !model.hasPlayerMove()
        if (model.finished) {
            tradeAllButton.visibility = View.GONE
            tradeOneButton.isEnabled = false
            tradeOneButton.alpha = 0.48f
        }
    }

    private fun captureCardFlight(source: View): CardFlightSnapshot? {
        if (source.width <= 0 || source.height <= 0) return null
        val bitmap = try {
            Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888).also {
                source.draw(Canvas(it))
            }
        } catch (_: Exception) {
            return null
        }
        val location = IntArray(2)
        source.getLocationOnScreen(location)
        return CardFlightSnapshot(bitmap, location[0], location[1], source.width, source.height)
    }

    private fun animateCardFlight(snapshot: CardFlightSnapshot, slot: Int) {
        boardRow.post {
            val target = boardRow.getChildAt(slot)
            val content = findViewById<FrameLayout>(android.R.id.content)
            if (target == null || content == null || isFinishing) {
                if (!snapshot.bitmap.isRecycled) snapshot.bitmap.recycle()
                return@post
            }
            val targetLocation = IntArray(2)
            val contentLocation = IntArray(2)
            target.getLocationOnScreen(targetLocation)
            content.getLocationOnScreen(contentLocation)
            val image = ImageView(this).apply {
                setImageBitmap(snapshot.bitmap)
                scaleType = ImageView.ScaleType.FIT_XY
                isClickable = false
                isFocusable = false
            }
            val layoutParams = FrameLayout.LayoutParams(snapshot.width, snapshot.height).apply {
                leftMargin = snapshot.screenX - contentLocation[0]
                topMargin = snapshot.screenY - contentLocation[1]
            }
            activeCardFlight?.let { old ->
                old.animate().cancel()
                (old.parent as? ViewGroup)?.removeView(old)
            }
            content.addView(image, layoutParams)
            activeCardFlight = image
            image.pivotX = 0f
            image.pivotY = 0f
            image.animate()
                .translationX((targetLocation[0] - snapshot.screenX).toFloat())
                .translationY((targetLocation[1] - snapshot.screenY).toFloat())
                .scaleX(target.width.toFloat() / snapshot.width.coerceAtLeast(1))
                .scaleY(target.height.toFloat() / snapshot.height.coerceAtLeast(1))
                .alpha(0.18f)
                .setDuration(290L)
                .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
                .withEndAction {
                    (image.parent as? ViewGroup)?.removeView(image)
                    if (activeCardFlight === image) activeCardFlight = null
                    if (!snapshot.bitmap.isRecycled) snapshot.bitmap.recycle()
                }
                .start()
        }
    }

    private fun scheduleBot() {
        if (model.finished || model.playerTurn) return
        botHandler.removeCallbacksAndMessages(null)
        botHandler.postDelayed({
            if (screenActive && !isFinishing && !model.finished && !model.playerTurn) {
                val previousHand = model.botVisibleHand
                val played = model.playBotTurn()
                val sourceIndex = played?.first?.let { id ->
                    previousHand.indexOfFirst { it.id == id }.takeIf { it >= 0 }
                }
                val flight = sourceIndex?.let { opponentHandRow.getChildAt(it)?.let(::captureCardFlight) }
                selectedCardIndex = null
                render()
                if (played != null && flight != null) animateCardFlight(flight, played.second)
            }
        }, 650L)
    }
}

private data class PortauCard(
    val id: Int,
    val rank: Int?,
    val suit: Int?,
    val joker: Boolean = false
) {
    fun displayName(): String = if (joker) "ДЖОКЕР" else "${rankNames[rank ?: 0]}\n${suitSymbols[suit ?: 0]}"
    fun foregroundColor(): Int = if (suit == 1 || suit == 2) CardGamePalette.red else CardGamePalette.black

    companion object {
        val rankNames = listOf("A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")
        val slotNames = rankNames
        val suitSymbols = listOf("♠", "♥", "♦", "♣")
    }
}

private data class PortauPlaced(val card: PortauCard, val owner: Int)

private class PortauModel {
    val board = arrayOfNulls<PortauPlaced>(13)
    val playerHand = mutableListOf<PortauCard>()
    private val botHand = mutableListOf<PortauCard>()
    private val drawPile = mutableListOf<PortauCard>()
    private val discardPile = mutableListOf<PortauCard>()
    private val playerLockedCardIds = mutableSetOf<Int>()
    private val botLockedCardIds = mutableSetOf<Int>()
    private var nextId = 1
    val botCardCount: Int get() = botHand.size
    val botVisibleHand: List<PortauCard> get() = botHand.toList()
    var playerScore = 0
        private set
    var botScore = 0
        private set
    var playerTurn = true
        private set
    var finished = false
        private set
    var status = "Твой ход."

    fun newGame() {
        for (i in board.indices) board[i] = null
        playerHand.clear()
        botHand.clear()
        drawPile.clear()
        discardPile.clear()
        playerLockedCardIds.clear()
        botLockedCardIds.clear()
        nextId = 1
        playerScore = 0
        botScore = 0
        playerTurn = true
        finished = false
        drawPile.addAll(makeDeck().shuffled())
        val opening = drawCard() ?: return
        val startSlot = opening.rank ?: Random.nextInt(13)
        board[startSlot] = PortauPlaced(opening, -1)
        repeat(4) {
            drawCard()?.let(playerHand::add)
            drawCard()?.let(botHand::add)
        }
        status = "Первой картой занята ячейка ${PortauCard.slotNames[startSlot]}. Твой ход."
    }

    fun hasPlayerMove(): Boolean = legalMoves(playerHand).isNotEmpty()

    fun canPlayPlayerCard(index: Int): Boolean {
        if (!playerTurn || finished || playerHand.getOrNull(index) == null) return false
        return legalMoves(playerHand).any { it.first == index }
    }

    fun canTradePlayerCard(index: Int): Boolean {
        val card = playerHand.getOrNull(index) ?: return false
        return playerTurn && !finished && playerScore >= 1 && card.id !in playerLockedCardIds && (drawPile.isNotEmpty() || discardPile.isNotEmpty())
    }

    fun tradePlayerCard(index: Int): Boolean {
        if (!canTradePlayerCard(index)) {
            val card = playerHand.getOrNull(index)
            status = when {
                !playerTurn || finished -> "Сейчас обмен недоступен."
                playerScore < 1 -> "Не хватает очка для обмена."
                card != null && card.id in playerLockedCardIds -> "Полученную при обмене карту нельзя обменять повторно в этом ходу."
                else -> "Эту карту нельзя обменять сейчас."
            }
            return false
        }
        val replacement = drawCard()
        if (replacement == null) {
            status = "Колода закончилась — обмен невозможен."
            return false
        }
        val oldCard = playerHand.removeAt(index)
        discardPile.add(oldCard)
        playerScore -= 1
        playerHand.add(index.coerceAtMost(playerHand.size), replacement)
        playerLockedCardIds.add(replacement.id)
        status = "Карта заменена за 1 очко. Можно продолжать ход."
        return true
    }

    fun tradeAllPlayerHand(): Boolean {
        if (!playerTurn || finished || hasPlayerMove()) {
            status = "Полную руку можно сменить только тогда, когда нет ни одного доступного хода."
            return false
        }
        discardPile.addAll(playerHand)
        playerHand.clear()
        repeat(4) { drawCard()?.let(playerHand::add) }
        playerLockedCardIds.clear()
        botLockedCardIds.clear()
        playerTurn = false
        status = "Вся рука бесплатно заменена. Ты пропускаешь ход."
        return true
    }

    fun playPlayerCard(handIndex: Int, slot: Int): Boolean {
        if (!playerTurn || finished) return false
        val card = playerHand.getOrNull(handIndex) ?: return false
        val existing = board.getOrNull(slot)
        val isJokerCapture = existing?.card?.joker == true && !card.joker && card.rank == slot
        val isLegal = if (card.joker) existing == null else (card.rank == slot && (existing == null || existing.card.joker))
        if (!isLegal) {
            status = "Эта карта не подходит к выбранному слоту."
            return false
        }

        playerHand.removeAt(handIndex)
        playerLockedCardIds.clear()
        if (isJokerCapture) {
            // Забранный с поля джокер и есть карта на замену.
            playerHand.add(existing!!.card)
            board[slot] = PortauPlaced(card, 0)
            status = "Ты забрал джокер! Очки за захват не начисляются."
        } else {
            val earned = pointsForSlot(slot)
            board[slot] = PortauPlaced(card, 0)
            playerScore += earned
            status = "Ты получил $earned очк."
            // При обычном ходе сразу добираем одну карту из колоды.
            drawCard()?.let(playerHand::add)
        }
        finishOrPassToBot()
        return true
    }

    fun playBotTurn(): Pair<Int, Int>? {
        if (finished || playerTurn) return null

        // Если ходов нет, бот может обменять старые карты по одной за 1 очко.
        // Карты, полученные при таких обменах, блокируются до конца его хода.
        var moves = legalMoves(botHand)
        var exchangedCards = 0
        while (moves.isEmpty() && botScore >= 1) {
            val index = botHand.indices.firstOrNull { botHand[it].id !in botLockedCardIds } ?: break
            val replacement = drawCard() ?: break
            val oldCard = botHand.removeAt(index)
            discardPile.add(oldCard)
            botScore -= 1
            botHand.add(index.coerceAtMost(botHand.size), replacement)
            botLockedCardIds.add(replacement.id)
            exchangedCards++
            moves = legalMoves(botHand)
        }

        if (moves.isEmpty()) {
            // Полная замена руки бесплатна, но пропускает ход.
            discardPile.addAll(botHand)
            botHand.clear()
            repeat(4) { drawCard()?.let(botHand::add) }
            botLockedCardIds.clear()
            playerLockedCardIds.clear()
            playerTurn = true
            status = if (exchangedCards > 0) {
                "Соперник потратил $exchangedCards очк. на обмен, но ходов всё равно не нашёл. Он бесплатно сменил всю руку и пропустил ход. Твой ход."
            } else {
                "Сопернику нечем ходить: он бесплатно сменил всю руку и пропустил ход. Твой ход."
            }
            return null
        }

        val best = moves.maxByOrNull { (_, slot) ->
            val occupied = board[slot]
            if (occupied?.card?.joker == true) 8 else pointsForSlot(slot)
        } ?: return null
        val card = botHand.removeAt(best.first)
        val old = board[best.second]
        if (old?.card?.joker == true && !card.joker) {
            // Забранный джокер заменяет боту сыгранную карту.
            botHand.add(old.card)
            board[best.second] = PortauPlaced(card, 1)
            status = "Соперник забрал джокер."
        } else {
            val earned = pointsForSlot(best.second)
            board[best.second] = PortauPlaced(card, 1)
            botScore += earned
            status = "Соперник получил $earned очк."
            drawCard()?.let(botHand::add)
        }
        finishOrPassToPlayer()
        return card.id to best.second
    }

    private fun finishOrPassToBot() {
        if (board.all { it != null }) {
            finished = true
            playerTurn = false
            status = when {
                playerScore > botScore -> "Победа! Ты выиграл со счётом $playerScore : $botScore."
                playerScore < botScore -> "Соперник победил: $botScore : $playerScore."
                else -> "Ничья! Счёт $playerScore : $botScore."
            }
        } else {
            playerTurn = false
            botLockedCardIds.clear()
            status += " Ход соперника…"
        }
    }

    private fun finishOrPassToPlayer() {
        if (board.all { it != null }) {
            finished = true
            playerTurn = false
            status = when {
                playerScore > botScore -> "Победа! Ты выиграл со счётом $playerScore : $botScore."
                playerScore < botScore -> "Соперник победил: $botScore : $playerScore."
                else -> "Ничья! Счёт $playerScore : $botScore."
            }
        } else {
            playerTurn = true
            playerLockedCardIds.clear()
            botLockedCardIds.clear()
            status += " Твой ход."
        }
    }

    private fun pointsForSlot(slot: Int): Int {
        var left = slot - 1
        while (left >= 0 && board[left] == null) left--
        var right = slot + 1
        while (right < board.size && board[right] == null) right++
        if (left < 0 || right >= board.size) return 2
        return if (slot - left == right - slot) 7 else 4
    }

    private fun legalMoves(hand: List<PortauCard>): List<Pair<Int, Int>> {
        val moves = mutableListOf<Pair<Int, Int>>()
        hand.forEachIndexed { index, card ->
            if (card.joker) {
                for (slot in board.indices) if (board[slot] == null) moves.add(index to slot)
            } else {
                val slot = card.rank ?: return@forEachIndexed
                val existing = board[slot]
                if (existing == null || existing.card.joker) moves.add(index to slot)
            }
        }
        return moves
    }

    private fun makeDeck(): List<PortauCard> {
        val result = mutableListOf<PortauCard>()
        for (rank in 0..12) for (suit in 0..3) result.add(PortauCard(nextId++, rank, suit))
        repeat(4) { result.add(PortauCard(nextId++, null, null, true)) }
        return result
    }

    private fun drawCard(): PortauCard? {
        if (drawPile.isEmpty() && discardPile.isNotEmpty()) {
            drawPile.addAll(discardPile.shuffled())
            discardPile.clear()
        }
        return if (drawPile.isEmpty()) null else drawPile.removeAt(drawPile.lastIndex)
    }
}

class UnoActivity : CardGameBaseActivity() {
    private val botHandler = Handler(Looper.getMainLooper())
    private lateinit var model: UnoModel
    private lateinit var status: TextView
    private lateinit var scoreLine: TextView
    private lateinit var topCard: TextView
    private lateinit var handRow: LinearLayout
    private lateinit var colorRow: LinearLayout
    private lateinit var playButton: TextView
    private lateinit var drawButton: TextView
    private lateinit var passButton: TextView
    private lateinit var unoButton: TextView
    private lateinit var nextRoundButton: TextView
    private var selectedCardIndex: Int? = null
    private var pendingWildIndex: Int? = null
    private var screenActive = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = UnoModel()
        model.startRound(resetScores = true)
        buildScreen()
        render()
    }

    override fun onDestroy() {
        screenActive = false
        botHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun buildScreen() {
        val root = page(
            "UNO",
            "Избавься от карт раньше соперника и набирай очки за его оставшуюся руку."
        )
        status = label("Твой ход", 15f, CardGamePalette.ink, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(6))
        }
        root.addView(status, matchWrap())
        root.addView(button("Правила") {
            AlertDialog.Builder(this)
                .setTitle("Правила — UNO")
                .setMessage("В начале раунда у каждого по 7 карт. В свой ход сыграй карту того же цвета или значения, либо возьми одну карту. Если взятая карта подходит, можно сыграть только её или передать ход. Когда остаётся одна карта, объяви UNO до следующего действия, иначе получишь 2 штрафные карты. Карта +2 заставляет соперника взять 2 карты и пропустить ход; +4 — взять 4 карты и пропустить ход. Складывать штрафы нельзя. +4 разрешено играть, только если нет карты текущего цвета. В игре на двоих «Пропуск» и «Реверс» дают тебе ещё один ход. Победитель раунда получает очки за карты соперника; матч заканчивается на 500 очках.")
                .setPositiveButton("Понятно", null)
                .show()
        }, matchWrap().apply { bottomMargin = dp(6) })

        scoreLine = label("Очки: 0 : 0", 14f, CardGamePalette.muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(scoreLine, matchWrap())

        topCard = label("Сброс\n—", 20f, CardGamePalette.ink, true).apply {
            gravity = Gravity.CENTER
            background = rounded(Color.WHITE, dp(12).toFloat())
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        root.addView(topCard, LinearLayout.LayoutParams(dp(112), dp(118)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(10)
        })

        root.addView(label("Твоя рука · выбери карту", 14f, CardGamePalette.ink, true).apply {
            setPadding(0, dp(4), 0, dp(3))
        }, matchWrap())
        handRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(horizontalScroll(handRow), matchWrap())

        colorRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        root.addView(colorRow, matchWrap())

        playButton = button("Сыграть выбранную карту") { playSelectedCard() }
        root.addView(playButton, matchWrap().apply { topMargin = dp(10) })

        unoButton = button("UNO!") {
            if (model.callUno()) render() else {
                status.text = model.status
                renderControls()
            }
        }
        root.addView(unoButton, matchWrap().apply { topMargin = dp(8) })

        drawButton = button("Взять одну карту") {
            if (model.drawOneForPlayer()) {
                selectedCardIndex = model.lastDrawnId?.let { id ->
                    model.playerHand.indexOfFirst { it.id == id }.takeIf { it >= 0 }
                }
                pendingWildIndex = null
                render()
                if (!model.playerTurn) scheduleBot()
            } else {
                status.text = model.status
                renderControls()
            }
        }
        root.addView(drawButton, matchWrap().apply { topMargin = dp(8) })

        passButton = button("Передать ход") {
            if (model.passAfterDraw()) {
                selectedCardIndex = null
                pendingWildIndex = null
                render()
                scheduleBot()
            } else {
                status.text = model.status
                renderControls()
            }
        }
        root.addView(passButton, matchWrap().apply { topMargin = dp(8) })

        nextRoundButton = button("Следующий раунд") {
            botHandler.removeCallbacksAndMessages(null)
            if (model.startNextRound()) {
                selectedCardIndex = null
                pendingWildIndex = null
                render()
            } else {
                status.text = model.status
                renderControls()
            }
        }
        root.addView(nextRoundButton, matchWrap().apply { topMargin = dp(8) })

        root.addView(button("Новый матч · сбросить очки") {
            botHandler.removeCallbacksAndMessages(null)
            model.startRound(resetScores = true)
            selectedCardIndex = null
            pendingWildIndex = null
            render()
        }, matchWrap().apply { topMargin = dp(8) })


        show(root)
    }

    private fun playSelectedCard() {
        val index = selectedCardIndex ?: return
        val card = model.playerHand.getOrNull(index) ?: return
        if (!model.canPlayPlayerCard(index)) {
            model.status = if (model.hasDrawnThisTurn && card.id != model.lastDrawnId) {
                "После добора можно сыграть только что взятую карту."
            } else {
                "Эта карта не подходит по цвету или значению."
            }
            status.text = model.status
            return
        }
        if (card.color == null) {
            pendingWildIndex = index
            renderColors()
            status.text = "Выбери цвет для джокера."
            return
        }
        if (model.playPlayerCard(index, null)) {
            selectedCardIndex = null
            pendingWildIndex = null
            render()
            scheduleBot()
        } else {
            status.text = model.status
            renderControls()
        }
    }

    private fun render() {
        status.text = model.status
        scoreLine.text = "Очки: " + model.playerPoints + " : " + model.botPoints +
            " · карт у соперника: " + model.botCardCount
        val top = model.topCard
        topCard.text = if (top == null) "Сброс" else top.displayName(model.currentColor)
        topCard.setTextColor(colorFor(model.currentColor))
        topCard.background = rounded(Color.WHITE, dp(12).toFloat())

        handRow.removeAllViews()
        model.playerHand.forEachIndexed { index, card ->
            val chosen = selectedCardIndex == index
            val background = if (chosen) CardGamePalette.accent else (card.color?.let(::backgroundForColor) ?: Color.WHITE)
            val foreground = if (chosen) Color.WHITE else if (card.color == null || card.color == 2) CardGamePalette.ink else Color.WHITE
            handRow.addView(playingCard(card.shortLabel(), background, foreground, 68, 96, 13f) {
                if (!model.playerTurn || model.roundFinished) return@playingCard
                selectedCardIndex = if (selectedCardIndex == index) null else index
                pendingWildIndex = null
                model.status = if (selectedCardIndex == null) {
                    "Твой ход."
                } else if (model.hasDrawnThisTurn && card.id != model.lastDrawnId) {
                    "После добора можно сыграть только что взятую карту."
                } else {
                    "Выбрана " + card.shortLabel() +
                        if (model.canPlayPlayerCard(index)) " · можно сыграть" else " · пока нельзя сыграть"
                }
                render()
            })
        }
        renderColors()
        renderControls()
    }

    private fun renderColors() {
        colorRow.removeAllViews()
        val index = pendingWildIndex
        if (index == null || model.playerHand.getOrNull(index)?.color != null || !model.playerTurn) {
            colorRow.visibility = View.GONE
            return
        }
        colorRow.visibility = View.VISIBLE
        val names = listOf("Красный", "Синий", "Жёлтый", "Зелёный")
        for (color in 0..3) {
            val colorButton = TextView(this).apply {
                text = names[color]
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(dp(8), dp(12), dp(8), dp(12))
                background = rounded(backgroundForColor(color), dp(8).toFloat())
                isClickable = true
                setOnClickListener {
                    val selected = pendingWildIndex ?: return@setOnClickListener
                    if (model.playPlayerCard(selected, color)) {
                        selectedCardIndex = null
                        pendingWildIndex = null
                        render()
                        scheduleBot()
                    } else {
                        status.text = model.status
                        renderControls()
                    }
                }
            }
            colorRow.addView(colorButton, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                leftMargin = dp(3)
                rightMargin = dp(3)
                topMargin = dp(6)
            })
        }
    }

    private fun renderControls() {
        val index = selectedCardIndex
        val canPlay = index != null && model.canPlayPlayerCard(index)
        playButton.isEnabled = canPlay
        playButton.alpha = if (canPlay) 1f else 0.48f

        unoButton.visibility = if (model.playerUnoPending) View.VISIBLE else View.GONE
        unoButton.isEnabled = model.playerUnoPending
        unoButton.alpha = if (unoButton.isEnabled) 1f else 0.48f

        val canDraw = model.playerTurn && !model.roundFinished && !model.hasDrawnThisTurn
        drawButton.visibility = if (canDraw) View.VISIBLE else View.GONE
        drawButton.isEnabled = canDraw

        val canPass = model.playerTurn && !model.roundFinished && model.hasDrawnThisTurn
        passButton.visibility = if (canPass) View.VISIBLE else View.GONE
        passButton.isEnabled = canPass

        val canStartNextRound = model.roundFinished && !model.matchFinished
        nextRoundButton.isEnabled = canStartNextRound
        nextRoundButton.alpha = if (canStartNextRound) 1f else 0.48f
        nextRoundButton.text = if (model.matchFinished) "Матч завершён" else "Следующий раунд"

        if (!model.playerTurn || model.roundFinished) {
            playButton.isEnabled = false
            playButton.alpha = 0.48f
            drawButton.visibility = View.GONE
            passButton.visibility = View.GONE
        }
    }

    private fun backgroundForColor(color: Int): Int = when (color) {
        0 -> Color.rgb(193, 57, 62)
        1 -> Color.rgb(45, 98, 177)
        2 -> Color.rgb(218, 174, 45)
        else -> Color.rgb(46, 139, 86)
    }

    private fun colorFor(color: Int): Int = when (color) {
        0 -> CardGamePalette.red
        1 -> Color.rgb(45, 98, 177)
        2 -> Color.rgb(170, 127, 13)
        else -> Color.rgb(46, 139, 86)
    }

    private fun scheduleBot() {
        if (model.roundFinished || model.playerTurn) return
        botHandler.removeCallbacksAndMessages(null)
        val delay = if (model.playerUnoPending) 1400L else 650L
        botHandler.postDelayed({
            if (!screenActive || isFinishing || model.roundFinished || model.playerTurn) return@postDelayed
            model.playBotTurn()
            selectedCardIndex = null
            pendingWildIndex = null
            render()
            if (!model.playerTurn && !model.roundFinished) scheduleBot()
        }, delay)
    }
}

private data class UnoCard(val id: Int, val color: Int?, val value: String) {
    fun shortLabel(): String = when (value) {
        "WILD" -> "ДЖОКЕР"
        "WILD4" -> "+4\nДЖОКЕР"
        "SKIP" -> "ПРОПУСК"
        "REVERSE" -> "РЕВЕРС"
        "DRAW2" -> "+2"
        else -> value + "\n" + colorSymbols[color ?: 0]
    }

    fun displayName(currentColor: Int): String = when (value) {
        "WILD" -> "ДЖОКЕР\n" + colorNames[currentColor]
        "WILD4" -> "+4\n" + colorNames[currentColor]
        "SKIP" -> "ПРОПУСК\n" + colorNames[color ?: currentColor]
        "REVERSE" -> "РЕВЕРС\n" + colorNames[color ?: currentColor]
        "DRAW2" -> "+2\n" + colorNames[color ?: currentColor]
        else -> value + "\n" + colorNames[color ?: currentColor]
    }

    fun points(): Int = when (value) {
        "SKIP", "REVERSE", "DRAW2" -> 20
        "WILD", "WILD4" -> 50
        else -> value.toIntOrNull() ?: 0
    }

    companion object {
        val colorNames = listOf("Красный", "Синий", "Жёлтый", "Зелёный")
        val colorSymbols = listOf("●", "●", "●", "●")
    }
}

private class UnoModel {
    val playerHand = mutableListOf<UnoCard>()
    private val botHand = mutableListOf<UnoCard>()
    private val drawPile = mutableListOf<UnoCard>()
    private val discardPile = mutableListOf<UnoCard>()

    val botCardCount: Int get() = botHand.size

    var playerPoints = 0
        private set
    var botPoints = 0
        private set
    var playerTurn = true
        private set
    var roundFinished = false
        private set
    var matchFinished = false
        private set
    var hasDrawnThisTurn = false
        private set
    var lastDrawnId: Int? = null
        private set
    var playerUnoPending = false
        private set
    var currentColor = 0
        private set
    var status = "Твой ход."

    val topCard: UnoCard? get() = discardPile.lastOrNull()

    fun startRound(resetScores: Boolean = false): Boolean {
        if (resetScores) {
            playerPoints = 0
            botPoints = 0
            matchFinished = false
        } else if (matchFinished) {
            status = "Матч уже завершён. Начни новый матч."
            return false
        }

        playerHand.clear()
        botHand.clear()
        drawPile.clear()
        discardPile.clear()
        playerTurn = true
        roundFinished = false
        hasDrawnThisTurn = false
        lastDrawnId = null
        playerUnoPending = false
        nextId = 1

        drawPile.addAll(makeDeck().shuffled())
        repeat(7) {
            drawCard()?.let(playerHand::add)
            drawCard()?.let(botHand::add)
        }

        // Открываем числовую карту, чтобы эффект спецкарты не менял первый ход.
        val starterIndex = drawPile.indexOfFirst {
            it.color != null && it.value.toIntOrNull() != null
        }
        if (starterIndex < 0) {
            status = "Не удалось подготовить колоду. Начни новый матч."
            return false
        }
        val starter = drawPile.removeAt(starterIndex)
        discardPile.add(starter)
        currentColor = starter.color ?: 0
        status = "Новый раунд. Твой ход."
        return true
    }

    fun startNextRound(): Boolean {
        if (!roundFinished || matchFinished) {
            status = "Сначала заверши текущий раунд."
            return false
        }
        return startRound(resetScores = false)
    }

    fun canPlayPlayerCard(index: Int): Boolean {
        if (!playerTurn || roundFinished) return false
        val card = playerHand.getOrNull(index) ?: return false
        if (hasDrawnThisTurn && card.id != lastDrawnId) return false
        return isPlayableInHand(card, playerHand)
    }

    private fun isPlayableInHand(card: UnoCard, hand: List<UnoCard>): Boolean {
        if (card.value == "WILD4" &&
            hand.any { it.id != card.id && it.color == currentColor }
        ) {
            return false
        }
        val top = topCard ?: return true
        return card.color == null || card.color == currentColor || card.value == top.value
    }

    fun drawOneForPlayer(): Boolean {
        if (!playerTurn || roundFinished || hasDrawnThisTurn) {
            status = "Сейчас нельзя взять карту."
            return false
        }

        // Drawing is also an action: an outstanding UNO call is resolved first.
        val unoPenaltyNotice = applyUncalledUnoPenalty()
        val card = drawCard()
        if (card == null) {
            playerTurn = false
            status = unoPenaltyNotice + "Колода закончилась. Ход переходит сопернику."
            return true
        }

        playerHand.add(card)
        lastDrawnId = card.id
        hasDrawnThisTurn = true
        if (isPlayableInHand(card, playerHand)) {
            status = unoPenaltyNotice + "Карта подходит. Можно сыграть только её или передать ход."
        } else {
            hasDrawnThisTurn = false
            lastDrawnId = null
            playerTurn = false
            status = unoPenaltyNotice + "Карта не подходит. Ход соперника."
        }
        return true
    }

    fun passAfterDraw(): Boolean {
        if (!playerTurn || !hasDrawnThisTurn || roundFinished) {
            status = "Передать ход после добора сейчас нельзя."
            return false
        }
        hasDrawnThisTurn = false
        lastDrawnId = null
        playerTurn = false
        status = "Ты передал ход. Ход соперника…"
        return true
    }

    fun callUno(): Boolean {
        if (!playerUnoPending || roundFinished) {
            status = "Сейчас объявлять UNO не требуется."
            return false
        }
        playerUnoPending = false
        status = "UNO! Ты объявил, что осталась одна карта."
        return true
    }

    /**
     * In this two-player game, a skip/reverse/draw card can give the same
     * player another move. UNO must still be called before that next action.
     * Otherwise the player draws the standard two-card penalty.
     */
    private fun applyUncalledUnoPenalty(): String {
        if (!playerUnoPending) return ""
        val taken = drawCards(playerHand, 2)
        playerUnoPending = false
        return if (taken > 0) {
            "Ты не объявил UNO и получил $taken штрафные карты. "
        } else {
            "Ты не объявил UNO, но колода закончилась — штрафные карты недоступны. "
        }
    }

    fun playPlayerCard(index: Int, chosenColor: Int?): Boolean {
        if (!canPlayPlayerCard(index)) {
            status = if (hasDrawnThisTurn) {
                "После добора можно сыграть только что взятую карту."
            } else {
                "Эта карта не подходит по цвету или значению."
            }
            return false
        }

        val card = playerHand[index]
        if (card.color == null && chosenColor !in 0..3) {
            status = "Выбери цвет для джокера."
            return false
        }

        // If a special card kept the turn with the player, enforce the UNO
        // call before allowing another card to be played.
        val unoPenaltyNotice = applyUncalledUnoPenalty()
        playerHand.removeAt(index)
        discardPile.add(card)
        currentColor = card.color ?: chosenColor ?: 0
        hasDrawnThisTurn = false
        lastDrawnId = null

        if (playerHand.isEmpty()) {
            when (card.value) {
                "DRAW2" -> drawCards(botHand, 2)
                "WILD4" -> drawCards(botHand, 4)
            }
            val detail = when (card.value) {
                "DRAW2" -> "Соперник взял 2 карты за последнюю карту +2."
                "WILD4" -> "Соперник взял 4 карты за последнюю карту +4."
                else -> ""
            }
            finishRound(playerWon = true, detail = detail)
            return true
        }

        playerUnoPending = playerHand.size == 1
        val unoNotice = if (playerUnoPending) " У тебя осталась одна карта — нажми UNO!" else ""
        when (card.value) {
            "DRAW2" -> {
                val taken = drawCards(botHand, 2)
                playerTurn = true
                status = unoPenaltyNotice + "Соперник взял " + taken + " карты из-за +2. Ты ходишь снова." + unoNotice
            }
            "WILD4" -> {
                val taken = drawCards(botHand, 4)
                playerTurn = true
                status = unoPenaltyNotice + "Соперник взял " + taken + " карты из-за +4. Ты ходишь снова." + unoNotice
            }
            "SKIP", "REVERSE" -> {
                playerTurn = true
                status = unoPenaltyNotice + "В игре на двоих ход соперника пропущен. Ты ходишь снова." + unoNotice
            }
            else -> {
                playerTurn = false
                status = unoPenaltyNotice + if (playerUnoPending) {
                    "У тебя осталась одна карта — нажми UNO! Ход соперника…"
                } else {
                    "Ход соперника…"
                }
            }
        }
        return true
    }

    fun playBotTurn() {
        if (playerTurn || roundFinished) return

        val penaltyNotice = applyUncalledUnoPenalty()

        var index = bestBotCardIndex()
        if (index < 0) {
            val drawn = drawCard()
            if (drawn == null) {
                preparePlayerTurn()
                status = penaltyNotice + "Колода закончилась. Твой ход."
                return
            }
            botHand.add(drawn)
            index = if (isPlayableInHand(drawn, botHand)) botHand.lastIndex else -1
        }

        if (index < 0) {
            preparePlayerTurn()
            status = penaltyNotice + "Соперник взял карту и пропустил ход. Твой ход."
            return
        }

        val card = botHand.removeAt(index)
        discardPile.add(card)
        currentColor = if (card.color == null) chooseBotColor() else card.color

        if (botHand.isEmpty()) {
            when (card.value) {
                "DRAW2" -> drawCards(playerHand, 2)
                "WILD4" -> drawCards(playerHand, 4)
            }
            val detail = when (card.value) {
                "DRAW2" -> "Последняя карта соперника была +2: ты взял 2 карты."
                "WILD4" -> "Последняя карта соперника была +4: ты взял 4 карты."
                else -> ""
            }
            finishRound(playerWon = false, detail = detail)
            return
        }

        val botUnoNotice = if (botHand.size == 1) "Соперник объявил UNO! " else ""
        when (card.value) {
            "DRAW2" -> {
                val taken = drawCards(playerHand, 2)
                playerTurn = false
                status = penaltyNotice + botUnoNotice + "Соперник сыграл +2. Ты берёшь " +
                    taken + " карты; затем соперник ходит снова."
            }
            "WILD4" -> {
                val taken = drawCards(playerHand, 4)
                playerTurn = false
                status = penaltyNotice + botUnoNotice + "Соперник сыграл +4. Ты берёшь " +
                    taken + " карты; затем соперник ходит снова."
            }
            "SKIP", "REVERSE" -> {
                playerTurn = false
                status = penaltyNotice + botUnoNotice + "Соперник пропустил твой ход и ходит снова."
            }
            else -> {
                preparePlayerTurn()
                status = penaltyNotice + botUnoNotice + "Твой ход."
            }
        }
    }

    private fun preparePlayerTurn() {
        playerTurn = true
        hasDrawnThisTurn = false
        lastDrawnId = null
    }

    private fun finishRound(playerWon: Boolean, detail: String = "") {
        roundFinished = true
        playerTurn = false
        hasDrawnThisTurn = false
        lastDrawnId = null
        playerUnoPending = false

        val points = if (playerWon) botHand.sumOf { it.points() } else playerHand.sumOf { it.points() }
        if (playerWon) playerPoints += points else botPoints += points
        matchFinished = playerPoints >= 500 || botPoints >= 500

        val result = when {
            playerWon && matchFinished && playerPoints > botPoints ->
                "Ты выиграл матч! +" + points + " очков за раунд. Итог " + playerPoints + " : " + botPoints + "."
            !playerWon && matchFinished && botPoints > playerPoints ->
                "Соперник выиграл матч. +" + points + " очков за раунд. Итог " + botPoints + " : " + playerPoints + "."
            playerWon ->
                "Ты выиграл раунд! +" + points + " очков. Счёт " + playerPoints + " : " + botPoints + "."
            else ->
                "Соперник выиграл раунд. +" + points + " очков. Счёт " + botPoints + " : " + playerPoints + "."
        }
        status = if (detail.isBlank()) result else result + " " + detail
    }

    private fun bestBotCardIndex(): Int {
        val valid = botHand.indices.filter { isPlayableInHand(botHand[it], botHand) }
        if (valid.isEmpty()) return -1
        return valid.maxByOrNull { index ->
            when (botHand[index].value) {
                "WILD4" -> 8
                "DRAW2" -> 7
                "SKIP", "REVERSE" -> 6
                "WILD" -> 5
                else -> 1
            }
        } ?: -1
    }

    private fun chooseBotColor(): Int {
        val counts = IntArray(4)
        for (card in botHand) card.color?.let { counts[it]++ }
        return counts.indices.maxByOrNull { counts[it] } ?: Random.nextInt(4)
    }

    private fun makeDeck(): List<UnoCard> {
        val deck = mutableListOf<UnoCard>()
        for (color in 0..3) {
            deck.add(UnoCard(nextId++, color, "0"))
            for (value in 1..9) repeat(2) { deck.add(UnoCard(nextId++, color, value.toString())) }
            for (value in listOf("SKIP", "REVERSE", "DRAW2")) repeat(2) {
                deck.add(UnoCard(nextId++, color, value))
            }
        }
        repeat(4) { deck.add(UnoCard(nextId++, null, "WILD")) }
        repeat(4) { deck.add(UnoCard(nextId++, null, "WILD4")) }
        return deck
    }

    private fun drawCard(): UnoCard? {
        if (drawPile.isEmpty() && discardPile.size > 1) {
            val top = discardPile.removeAt(discardPile.lastIndex)
            drawPile.addAll(discardPile.shuffled())
            discardPile.clear()
            discardPile.add(top)
        }
        return if (drawPile.isEmpty()) null else drawPile.removeAt(drawPile.lastIndex)
    }

    private fun drawCards(hand: MutableList<UnoCard>, amount: Int): Int {
        var drawn = 0
        repeat(amount) {
            val card = drawCard() ?: return@repeat
            hand.add(card)
            drawn++
        }
        return drawn
    }

    private var nextId = 1
}
