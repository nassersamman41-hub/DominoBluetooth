package com.example.dominobluetooth

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvTopPlayer: TextView
    private lateinit var tvBottomPlayer: TextView
    private lateinit var tvBoard: TextView
    private lateinit var tvCheatTiles: TextView
    private lateinit var layoutTopHand: LinearLayout
    private lateinit var layoutLeftHand: LinearLayout
    private lateinit var layoutRightHand: LinearLayout
    private lateinit var layoutPlayerHand: LinearLayout
    private lateinit var cheatOverlay: ScrollView
    private lateinit var cheatTapZone: View

    private val engine = DominoGameEngine()
    private var btManager: BluetoothGameManager? = null
    private var btConnected = false

    private val botHandler = Handler(Looper.getMainLooper())
    private val botRunnable = object : Runnable {
        override fun run() {
            stepBotsIfNeeded()
        }
    }

    private var settings = GameSettings(networkEnabled = false)
    private var role = PlayerRole.HOST
    private var localPlayerIndex = 0
    private val tapTimestamps = ArrayDeque<Long>()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result.values.all { it }
        if (granted) {
            showBluetoothDialog()
        } else {
            Toast.makeText(this, "Bluetooth permissions required", Toast.LENGTH_SHORT).show()
        }
    }

    private val enableBtLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (btManager?.isBluetoothEnabled() == true) {
            showBluetoothDialog()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvTopPlayer = findViewById(R.id.tvTopPlayer)
        tvBottomPlayer = findViewById(R.id.tvBottomPlayer)
        tvBoard = findViewById(R.id.tvBoard)
        tvCheatTiles = findViewById(R.id.tvCheatTiles)
        layoutTopHand = findViewById(R.id.layoutTopHand)
        layoutLeftHand = findViewById(R.id.layoutLeftHand)
        layoutRightHand = findViewById(R.id.layoutRightHand)
        layoutPlayerHand = findViewById(R.id.layoutPlayerHand)
        cheatOverlay = findViewById(R.id.cheatOverlay)
        cheatTapZone = findViewById(R.id.cheatTapZone)

        ensureHorizontalScrollForPlayerHand()

        val manager = BluetoothGameManager(
            context = this,
            onMessageReceived = { msg -> runOnUiThread { handleNetworkMessage(msg) } },
            onStatusChanged = { status ->
                runOnUiThread {
                    tvStatus.text = status
                    if (status.contains("connected", ignoreCase = true) ||
                        status.contains("host", ignoreCase = true)
                    ) {
                        btConnected = true
                    } else if (status.contains("disconnected", ignoreCase = true) ||
                        status.contains("failed", ignoreCase = true)
                    ) {
                        btConnected = false
                    }
                }
            }
        )
        btManager = manager

        setupCheatTapZone()
        setupButtons()

        startMatch()
    }

    private fun ensureHorizontalScrollForPlayerHand() {
        val parent = layoutPlayerHand.parent
        if (parent is LinearLayout && parent !is HorizontalScrollView) {
            val idx = parent.indexOfChild(layoutPlayerHand)
            val lp = layoutPlayerHand.layoutParams
            parent.removeViewAt(idx)
            val scroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            layoutPlayerHand.orientation = LinearLayout.HORIZONTAL
            layoutPlayerHand.gravity = Gravity.CENTER_VERTICAL
            scroll.addView(layoutPlayerHand, lp ?: LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            parent.addView(scroll, idx)
        }
    }

    private fun startMatch() {
        botHandler.removeCallbacks(botRunnable)
        engine.startNewGame(settings)
        val snap = engine.snapshot()
        renderSnapshot(snap)
        syncIfConnected(snap)
        scheduleBotCheck(450L)
    }

    private fun scheduleBotCheck(delayMs: Long = 650L) {
        botHandler.removeCallbacks(botRunnable)
        botHandler.postDelayed(botRunnable, delayMs)
    }

    private fun stepBotsIfNeeded() {
        if (role == PlayerRole.PLAYER && btConnected) return
        val snap = engine.snapshot()
        if (snap.gameOver || snap.players.isEmpty()) return

        val turnIdx = snap.currentTurnIndex.coerceIn(0, snap.players.lastIndex)
        val isLocalHumanTurn = (role != PlayerRole.SPECTATOR) && (turnIdx == localPlayerIndex)
        if (isLocalHumanTurn) return

        val botPlayer = snap.players[turnIdx]
        val playable = findPlayableMove(botPlayer.tiles, snap.leftEnd, snap.rightEnd)
        if (playable != null) {
            val (tile, playLeft) = playable
            engine.playTile(turnIdx, tile, playLeft)
        } else {
            engine.passTurn(turnIdx)
        }

        val updated = engine.snapshot()
        renderSnapshot(updated)
        syncIfConnected(updated)

        if (!updated.gameOver) {
            scheduleBotCheck(700L)
        }
    }

    private fun findPlayableMove(
        hand: List<DominoTile>,
        leftEnd: Int?,
        rightEnd: Int?
    ): Pair<DominoTile, Boolean?>? {
        if (hand.isEmpty()) return null
        if (leftEnd == null || rightEnd == null) {
            val doubleFirst = hand.firstOrNull { it.left == it.right }
            return (doubleFirst ?: hand.first()) to null
        }
        for (tile in hand) {
            if (tile.matches(leftEnd)) return tile to true
            if (tile.matches(rightEnd)) return tile to false
        }
        return null
    }

    private fun syncIfConnected(snap: GameSnapshot) {
        if (settings.networkEnabled && btConnected) {
            btManager?.sendMessage(encodeSnapshot(snap))
        }
    }

    private fun setupCheatTapZone() {
        cheatTapZone.setOnClickListener {
            val now = SystemClock.elapsedRealtime()
            tapTimestamps.addLast(now)
            while (tapTimestamps.isNotEmpty() && now - tapTimestamps.first() > 2000L) {
                tapTimestamps.removeFirst()
            }
            if (tapTimestamps.size >= 5) {
                tapTimestamps.clear()
                toggleCheatOverlay()
            }
        }
        cheatOverlay.setOnClickListener {
            cheatOverlay.visibility = View.GONE
        }
    }

    private fun toggleCheatOverlay() {
        if (cheatOverlay.visibility == View.VISIBLE) {
            cheatOverlay.visibility = View.GONE
            return
        }
        val snap = engine.snapshot()
        val sb = StringBuilder()
        snap.players.forEach { p ->
            sb.append("${p.name} (${p.score} pts): ")
            sb.append(p.tiles.joinToString(" ") { it.toString() })
            sb.append("\n\n")
        }
        sb.append("Tap anywhere to close.")
        tvCheatTiles.text = sb.toString()
        cheatOverlay.visibility = View.VISIBLE
    }

    private fun setupButtons() {
        findViewById<Button>(R.id.btnBluetooth).setOnClickListener {
            ensureBluetoothPermissionsAndOpen()
        }
        findViewById<Button>(R.id.btnMenu).setOnClickListener {
            showMenuDialog()
        }
        findViewById<Button>(R.id.btnPass).setOnClickListener {
            if (role == PlayerRole.SPECTATOR) {
                Toast.makeText(this, "Spectators cannot play", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (engine.passTurn(localPlayerIndex)) {
                val snap = engine.snapshot()
                renderSnapshot(snap)
                syncIfConnected(snap)
                scheduleBotCheck(650L)
            } else {
                Toast.makeText(this, "Not your turn", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun ensureBluetoothPermissionsAndOpen() {
        val manager = btManager ?: return
        if (!manager.isBluetoothAvailable()) {
            Toast.makeText(this, "Bluetooth not supported", Toast.LENGTH_SHORT).show()
            return
        }
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            )
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
            return
        }
        if (!manager.isBluetoothEnabled()) {
            enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        showBluetoothDialog()
    }

    private fun showBluetoothDialog() {
        val manager = btManager ?: return
        val devices = manager.getPairedDevices()
        val labels = mutableListOf("Host Game (Server)")
        devices.forEach { labels.add("Join: ${it.name ?: it.address}") }

        AlertDialog.Builder(this)
            .setTitle("Bluetooth Multiplayer")
            .setItems(labels.toTypedArray()) { _, which ->
                settings = settings.copy(networkEnabled = true)
                btConnected = true
                if (which == 0) {
                    role = PlayerRole.HOST
                    localPlayerIndex = 0
                    manager.startHostServer()
                    val snap = engine.snapshot()
                    manager.sendMessage(encodeSnapshot(snap))
                    scheduleBotCheck(500L)
                } else {
                    botHandler.removeCallbacks(botRunnable)
                    val device = devices[which - 1]
                    role = PlayerRole.PLAYER
                    localPlayerIndex = 1
                    manager.connectToDevice(device)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showMenuDialog() {
        val options = arrayOf(
            "New Game",
            "Set Player Name",
            "Role: Host",
            "Role: Player",
            "Role: Spectator",
            "Toggle Double-6 / Double-4",
            "Toggle Network Sync (${if (settings.networkEnabled) "ON" else "OFF"})"
        )
        AlertDialog.Builder(this)
            .setTitle("Game Menu")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startMatch()
                    1 -> {
                        val input = EditText(this)
                        input.setText(settings.playerName)
                        AlertDialog.Builder(this)
                            .setTitle("Player Name")
                            .setView(input)
                            .setPositiveButton("Save") { _, _ ->
                                val name = input.text.toString().trim().ifEmpty { "Player" }
                                settings = settings.copy(playerName = name)
                                startMatch()
                            }
                            .show()
                    }
                    2 -> {
                        role = PlayerRole.HOST
                        localPlayerIndex = 0
                        renderSnapshot(engine.snapshot())
                        scheduleBotCheck(400L)
                    }
                    3 -> {
                        role = PlayerRole.PLAYER
                        renderSnapshot(engine.snapshot())
                    }
                    4 -> {
                        role = PlayerRole.SPECTATOR
                        renderSnapshot(engine.snapshot())
                        scheduleBotCheck(400L)
                    }
                    5 -> {
                        settings = settings.copy(doubleSixSet = !settings.doubleSixSet)
                        startMatch()
                    }
                    6 -> {
                        val next = !settings.networkEnabled
                        settings = settings.copy(networkEnabled = next)
                        if (!next) {
                            btConnected = false
                            btManager?.stopAll()
                            scheduleBotCheck(400L)
                        }
                    }
                }
            }
            .show()
    }

    private fun renderSnapshot(snap: GameSnapshot) {
        tvStatus.text = "${snap.statusText} | Role: $role"

        if (snap.board.isEmpty()) {
            tvBoard.visibility = View.VISIBLE
            tvBoard.text = "[ Board Empty ]"
        } else {
            tvBoard.visibility = View.GONE
        }

        layoutTopHand.removeAllViews()
        layoutLeftHand.removeAllViews()
        layoutRightHand.removeAllViews()
        layoutPlayerHand.removeAllViews()

        val players = snap.players
        if (players.isNotEmpty()) {
            val me = players.getOrElse(localPlayerIndex) { players.first() }
            val isMyTurn = (role != PlayerRole.SPECTATOR) &&
                (snap.currentTurnIndex == localPlayerIndex) && !snap.gameOver
            tvBottomPlayer.text = "${me.name} (${me.score} pts) - ${me.tiles.size} tiles"

            me.tiles.forEach { tile ->
                val canPlay = isMyTurn && (
                    (snap.leftEnd == null && snap.rightEnd == null) ||
                        (snap.leftEnd != null && tile.matches(snap.leftEnd)) ||
                        (snap.rightEnd != null && tile.matches(snap.rightEnd))
                    )
                val tileView = DominoTileView(this).apply {
                    setTile(
                        left = tile.left,
                        right = tile.right,
                        horizontal = false,
                        faceDown = false,
                        selected = canPlay
                    )
                    alpha = if (canPlay) 1f else 0.78f
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.setMargins(8, 4, 8, 4)
                    layoutParams = lp
                    setOnClickListener { onTileClicked(tile) }
                }
                layoutPlayerHand.addView(tileView)
            }

            if (players.size >= 2) {
                val top = players[(localPlayerIndex + 2) % players.size]
                tvTopPlayer.text = "${top.name}: ${top.tiles.size} tiles (${top.score} pts)"
                repeat(top.tiles.size.coerceAtMost(7)) { addBackTile(layoutTopHand, true) }
            }
            if (players.size >= 3) {
                val left = players[(localPlayerIndex + 1) % players.size]
                repeat(left.tiles.size.coerceAtMost(6)) { addBackTile(layoutLeftHand, false) }
            }
            if (players.size >= 4) {
                val right = players[(localPlayerIndex + 3) % players.size]
                repeat(right.tiles.size.coerceAtMost(6)) { addBackTile(layoutRightHand, false) }
            }
        }

        renderBoardTiles(snap)
    }

    private fun renderBoardTiles(snap: GameSnapshot) {
        val boardContainer = findViewById<LinearLayout?>(
            resources.getIdentifier("layoutBoardTiles", "id", packageName)
        )
        if (boardContainer == null) {
            if (snap.board.isNotEmpty()) {
                tvBoard.visibility = View.VISIBLE
                tvBoard.setTextColor(Color.parseColor("#EFE5B5"))
                tvBoard.text = "${snap.leftEnd ?: "-"}  ...  ${snap.rightEnd ?: "-"}  (${snap.board.size})"
            }
            return
        }
        boardContainer.removeAllViews()
        snap.board.forEach { tile ->
            val v = DominoTileView(this).apply {
                setTile(left = tile.left, right = tile.right, horizontal = true, faceDown = false)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(4, 2, 4, 2)
                layoutParams = lp
            }
            boardContainer.addView(v)
        }
    }

    private fun addBackTile(parent: LinearLayout, horizontal: Boolean) {
        val v = DominoTileView(this).apply {
            setTile(left = 0, right = 0, horizontal = horizontal, faceDown = true)
            scaleX = 0.42f
            scaleY = 0.42f
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(-26, -34, -26, -34)
            layoutParams = lp
        }
        parent.addView(v)
    }

    private fun onTileClicked(tile: DominoTile) {
        if (role == PlayerRole.SPECTATOR) {
            Toast.makeText(this, "Spectators cannot play", Toast.LENGTH_SHORT).show()
            return
        }
        val snap = engine.snapshot()
        val lEnd = snap.leftEnd
        val rEnd = snap.rightEnd
        val canLeft = lEnd == null || tile.matches(lEnd)
        val canRight = rEnd == null || tile.matches(rEnd)

        if (lEnd != null && rEnd != null && canLeft && canRight && lEnd != rEnd) {
            AlertDialog.Builder(this)
                .setTitle("Choose Side")
                .setItems(arrayOf("Left ($lEnd)", "Right ($rEnd)")) { _, which ->
                    commitMove(tile, which == 0)
                }
                .show()
        } else {
            commitMove(tile, null)
        }
    }

    private fun commitMove(tile: DominoTile, playOnLeft: Boolean?) {
        val ok = engine.playTile(localPlayerIndex, tile, playOnLeft)
        if (!ok) {
            Toast.makeText(this, "Invalid move or not your turn", Toast.LENGTH_SHORT).show()
            return
        }
        val snap = engine.snapshot()
        renderSnapshot(snap)
        syncIfConnected(snap)
        scheduleBotCheck(650L)
    }

    private fun encodeSnapshot(snap: GameSnapshot): String {
        val root = JSONObject()
        root.put("leftEnd", snap.leftEnd ?: JSONObject.NULL)
        root.put("rightEnd", snap.rightEnd ?: JSONObject.NULL)
        root.put("turn", snap.currentTurnIndex)
        root.put("status", snap.statusText)
        root.put("gameOver", snap.gameOver)

        val boardArr = JSONArray()
        snap.board.forEach {
            boardArr.put(JSONObject().put("l", it.left).put("r", it.right))
        }
        root.put("board", boardArr)

        val playersArr = JSONArray()
        snap.players.forEach { p ->
            val tilesArr = JSONArray()
            p.tiles.forEach { tilesArr.put(JSONObject().put("l", it.left).put("r", it.right)) }
            playersArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("score", p.score)
                    .put("tiles", tilesArr)
            )
        }
        root.put("players", playersArr)
        return root.toString()
    }

    private fun handleNetworkMessage(raw: String) {
        try {
            val root = JSONObject(raw)
            val leftEnd = if (root.isNull("leftEnd")) null else root.getInt("leftEnd")
            val rightEnd = if (root.isNull("rightEnd")) null else root.getInt("rightEnd")
            val turn = root.optInt("turn", 0)
            val status = root.optString("status", "Synced")
            val gameOver = root.optBoolean("gameOver", false)

            val board = mutableListOf<DominoTile>()
            val boardArr = root.optJSONArray("board") ?: JSONArray()
            for (i in 0 until boardArr.length()) {
                val o = boardArr.getJSONObject(i)
                board.add(DominoTile(o.getInt("l"), o.getInt("r")))
            }

            val players = mutableListOf<PlayerState>()
            val playersArr = root.optJSONArray("players") ?: JSONArray()
            for (i in 0 until playersArr.length()) {
                val o = playersArr.getJSONObject(i)
                val tiles = mutableListOf<DominoTile>()
                val tArr = o.optJSONArray("tiles") ?: JSONArray()
                for (j in 0 until tArr.length()) {
                    val t = tArr.getJSONObject(j)
                    tiles.add(DominoTile(t.getInt("l"), t.getInt("r")))
                }
                players.add(
                    PlayerState(
                        id = o.optInt("id", i),
                        name = o.optString("name", "Player ${i + 1}"),
                        score = o.optInt("score", 0),
                        tiles = tiles
                    )
                )
            }

            val snap = GameSnapshot(
                board = board,
                leftEnd = leftEnd,
                rightEnd = rightEnd,
                currentTurnIndex = turn,
                players = players,
                statusText = status,
                gameOver = gameOver
            )
            engine.applySnapshot(snap)
            renderSnapshot(snap)
            if (role == PlayerRole.HOST) {
                scheduleBotCheck(650L)
            }
        } catch (_: Exception) {
            // Ignore malformed peer packets
        }
    }

    override fun onDestroy() {
        botHandler.removeCallbacks(botRunnable)
        super.onDestroy()
        btManager?.stopAll()
    }
}
