package com.example.dominobluetooth

import kotlin.random.Random

class DominoGameEngine {
    private val board = mutableListOf<DominoTile>()
    private var leftEnd: Int? = null
    private var rightEnd: Int? = null
    private var players = mutableListOf<PlayerState>()
    private var currentTurnIndex = 0
    private var settings = GameSettings()
    private var gameOver = false
    private var statusText = "Ready"

    fun startNewGame(newSettings: GameSettings) {
        settings = newSettings
        board.clear()
        leftEnd = null
        rightEnd = null
        gameOver = false

        val maxPip = if (settings.doubleSixSet) 6 else 9
        val deck = mutableListOf<DominoTile>()
        for (i in 0..maxPip) {
            for (j in i..maxPip) {
                deck.add(DominoTile(i, j))
            }
        }
        deck.shuffle(Random(System.currentTimeMillis()))

        val count = settings.playersCount.coerceIn(2, 4)
        val tilesPerPlayer = if (settings.doubleSixSet) 7 else 5
        players = MutableList(count) { idx ->
            val name = if (idx == 0) settings.playerName else "Bot ${idx + 1}"
            val hand = mutableListOf<DominoTile>()
            repeat(tilesPerPlayer) {
                if (deck.isNotEmpty()) hand.add(deck.removeAt(0))
            }
            PlayerState(id = idx, name = name, score = 0, tiles = hand)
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
        } else {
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
        }

        if (player.tiles.isEmpty()) {
            awardRoundPoints(playerIndex)
            return true
        }

        advanceTurn()
        return true
    }

    fun passTurn(playerIndex: Int): Boolean {
        if (gameOver || playerIndex != currentTurnIndex) return false
        statusText = "${players[playerIndex].name} passed"
        advanceTurn()
        return true
    }

    private fun advanceTurn() {
        if (players.isEmpty()) return
        currentTurnIndex = (currentTurnIndex + 1) % players.size
        statusText = "Turn: ${players[currentTurnIndex].name}"
    }

    private fun awardRoundPoints(winnerIndex: Int) {
        val sumOthers = players.filterIndexed { i, _ -> i != winnerIndex }
            .sumOf { p -> p.tiles.sumOf { it.left + it.right } }
        players[winnerIndex].score += sumOthers
        if (players[winnerIndex].score >= settings.maxScore) {
            gameOver = true
            statusText = "Winner: ${players[winnerIndex].name} (${players[winnerIndex].score} pts)"
        } else {
            statusText = "Round won by ${players[winnerIndex].name} (+$sumOthers)"
        }
    }

    fun snapshot(): GameSnapshot = GameSnapshot(
        board = board.toList(),
        leftEnd = leftEnd,
        rightEnd = rightEnd,
        currentTurnIndex = currentTurnIndex,
        players = players.map { it.copy(tiles = it.tiles.toMutableList()) },
        statusText = statusText,
        gameOver = gameOver
    )

    fun applySnapshot(snap: GameSnapshot) {
        board.clear()
        board.addAll(snap.board)
        leftEnd = snap.leftEnd
        rightEnd = snap.rightEnd
        currentTurnIndex = snap.currentTurnIndex
        players = snap.players.map { it.copy(tiles = it.tiles.toMutableList()) }.toMutableList()
        statusText = snap.statusText
        gameOver = snap.gameOver
    }
}
