package com.example.dominobluetooth

data class DominoTile(val left: Int, val right: Int) {
    fun matches(end: Int): Boolean = left == end || right == end
    fun flip(): DominoTile = DominoTile(right, left)
    override fun toString(): String = "[$left|$right]"
}

enum class PlayerRole {
    HOST,
    PLAYER,
    SPECTATOR
}

data class GameSettings(
    val playerName: String = "Player",
    val playersCount: Int = 4,
    val teamPlay: Boolean = true,
    val doubleSixSet: Boolean = true,
    val maxScore: Int = 150,
    val networkEnabled: Boolean = true,
    val speedFast: Boolean = true,
    val yellowTheme: Boolean = true
)

data class PlayerState(
    val id: Int,
    val name: String,
    val score: Int = 0,
    val tiles: MutableList<DominoTile> = mutableListOf()
)

data class GameSnapshot(
    val board: List<DominoTile> = emptyList(),
    val leftEnd: Int? = null,
    val rightEnd: Int? = null,
    val currentTurnIndex: Int = 0,
    val players: List<PlayerState> = emptyList(),
    val statusText: String = "Ready",
    val gameOver: Boolean = false
)
