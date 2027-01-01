package com.example.dominobluetooth

import kotlin.random.Random

data class GameSnapshot(
    val board: List<DominoTile>,
    val leftEnd: Int?,
    val rightEnd: Int?,
    val players: List<PlayerState>,
    val currentTurnIndex: Int,
    val settings: GameSettings,
    val gameOver: Boolean,
    val statusText: String
)

class DominoGameEngine {
    private val board = mutableListOf<DominoTile>()
    private var leftEnd: Int? = null
    private var rightEnd: Int? = null
    private val players = mutableListOf<PlayerState>()
    private var currentTurnIndex = 0
    private var settings = GameSettings()
    private var gameOver = false
    private var statusText = "Ready"

    fun startNewGame(newSettings: GameSettings) {
        settings = newSettings
        board.clear()
        players.clear()
        leftEnd = null
        rightEnd = null
        gameOver = false

        val maxPip = if (settings.doubleSixSet) 6 else 4
        val deck = mutableListOf<DominoTile>()
        for (i in 0..maxPip) {
            for (j in i..maxPip) {
                deck.add(DominoTile(i, j))
            }
        }

        deck.shuffle(Random(System.currentTimeMillis()))

        val count = settings.playersCount.coerceIn(2, 4)
        val tilesPerPlayer = if (settings.doubleSixSet) 7 else 5
        for (idx in 0 until count) {
            val name = if (idx == 0) settings.playerName else "Bot ${idx + 1}"
            val hand = mutableListOf<DominoTile>()
            repeat(tilesPerPlayer) {
                if (deck.isNotEmpty()) hand.add(deck.removeAt(0))
            }
            players.add(PlayerState(id = idx, name = name, score = 0, tiles = hand))
        }

        currentTurnIndex = 0
        statusText = "Turn: ${players.firstOrNull()?.name ?: "Player"}"
    }

    fun playTile(playerIndex: Int, tile: DominoTile, playOnLeft: Boolean? = null): Boolean {
        if (gameOver || playerIndex != currentTurnIndex) return false
        val player = players.getOrNull(playerIndex) ?: return false
        val handIndex = player.tiles.indexOfFirst {
            (it.left == tile.left && it.right == tile.right) ||
                (it.left == tile.right && it.right == tile.left)
        }
        if (handIndex == -1) return false

        val actualTile = player.tiles[handIndex]
        if (board.isEmpty()) {
            board.add(actualTile)
            leftEnd = actualTile.left
            rightEnd = actualTile.right
            player.tiles.removeAt(handIndex)
            advanceTurn()
            return true
        }

        val lEnd = leftEnd ?: return false
        val rEnd = rightEnd ?: return false
        val canLeft = actualTile.matches(lEnd)
        val canRight = actualTile.matches(rEnd)
        if (!canLeft && !canRight) return false

        val useLeft = playOnLeft ?: canLeft
        if (useLeft && canLeft) {
            val oriented = if (actualTile.right == lEnd) actualTile else actualTile.flip()
            board.add(0, oriented)
            leftEnd = oriented.left
            player.tiles.removeAt(handIndex)
        } else if (canRight) {
            val oriented = if (actualTile.left == rEnd) actualTile else actualTile.flip()
            board.add(oriented)
            rightEnd = oriented.right
            player.tiles.removeAt(handIndex)
        } else {
            return false
        }

        if (player.tiles.isEmpty()) {
            gameOver = true
            statusText = "Winner: ${player.name}"
            return true
        }

        advanceTurn()
        return true
    }

    private fun advanceTurn() {
        if (players.isEmpty()) return
        currentTurnIndex = (currentTurnIndex + 1) % players.size
        statusText = "Turn: ${players[currentTurnIndex].name}"
    }

    fun getBoard(): List<DominoTile> = board.toList()
    fun getPlayers(): List<PlayerState> = players.toList()
    fun getLeftEnd(): Int? = leftEnd
    fun getRightEnd(): Int? = rightEnd
    fun getCurrentTurnIndex(): Int = currentTurnIndex
    fun isGameOver(): Boolean = gameOver
    fun getStatusText(): String = statusText

    fun snapshot(): GameSnapshot = GameSnapshot(
        board = board.toList(),
        leftEnd = leftEnd,
        rightEnd = rightEnd,
        players = players.map { p -> p.copy(tiles = p.tiles.toMutableList()) },
        currentTurnIndex = currentTurnIndex,
        settings = settings,
        gameOver = gameOver,
        statusText = statusText
    )

    fun applySnapshot(snap: GameSnapshot) {
        board.clear()
        board.addAll(snap.board)
        leftEnd = snap.leftEnd
        rightEnd = snap.rightEnd
        players.clear()
        players.addAll(snap.players.map { p -> p.copy(tiles = p.tiles.toMutableList()) })
        currentTurnIndex = snap.currentTurnIndex
        settings = snap.settings
        gameOver = snap.gameOver
        statusText = snap.statusText
    }
}
