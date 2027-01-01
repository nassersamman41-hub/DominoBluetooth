package com.example.dominobluetooth

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.EditText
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
    private lateinit var btManager: BluetoothGameManager

    private var settings = GameSettings()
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
        if (btManager.isBluetoothEnabled()) {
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

        btManager = BluetoothGameManager(
            context = this,
            onMessageReceived = { msg -> runOnUiThread { handleNetworkMessage(msg) } },
            onStatusChanged = { status -> runOnUiThread { tvStatus.text = status } }
        )

        setupCheatTapZone()
        setupButtons()

        engine.startNewGame(settings)
        renderSnapshot(engine.snapshot())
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
                if (settings.networkEnabled) {
                    btManager.sendMessage(encodeSnapshot(snap))
                }
            }
        }
    }

    private fun ensureBluetoothPermissionsAndOpen() {
        if (!btManager.isBluetoothAvailable()) {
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
        if (!btManager.isBluetoothEnabled()) {
            enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        showBluetoothDialog()
    }

    private fun showBluetoothDialog() {
        val devices = btManager.getPairedDevices()
        val labels = mutableListOf("Host Game (Server)")
        devices.forEach { labels.add("Join: ${it.name ?: it.address}") }

        AlertDialog.Builder(this)
            .setTitle("Bluetooth Multiplayer")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    role = PlayerRole.HOST
                    localPlayerIndex = 0
                    btManager.startHostServer()
                    val snap = engine.snapshot()
                    btManager.sendMessage(encodeSnapshot(snap))
                } else {
                    val device = devices[which - 1]
                    role = PlayerRole.PLAYER
                    localPlayerIndex = 1
                    btManager.connectToDevice(device)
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
            "Toggle Double-6 / Double-9",
            "Toggle Network Sync (${if (settings.networkEnabled) "ON" else "OFF"})"
        )
        AlertDialog.Builder(this)
            .setTitle("Game Menu")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        engine.startNewGame(settings)
                        val snap = engine.snapshot()
                        renderSnapshot(snap)
                        if (settings.networkEnabled) btManager.sendMessage(encodeSnapshot(snap))
                    }
                    1 -> {
                        val input = EditText(this)
                        input.setText(settings.playerName)
                        AlertDialog.Builder(this)
                            .setTitle("Player Name")
                            .setView(input)
                            .setPositiveButton("Save") { _, _ ->
                                val name = input.text.toString().trim().ifEmpty { "Player" }
                                settings = settings.copy(playerName = name)
                                engine.startNewGame(settings)
                                renderSnapshot(engine.snapshot())
                            }
                            .show()
                    }
                    2 -> role = PlayerRole.HOST
                    3 -> role = PlayerRole.PLAYER
                    4 -> role = PlayerRole.SPECTATOR
                    5 -> {
                        settings = settings.copy(doubleSixSet = !settings.doubleSixSet)
                        engine.startNewGame(settings)
                        renderSnapshot(engine.snapshot())
                    }
                    6 -> settings = settings.copy(networkEnabled = !settings.networkEnabled)
                }
            }
            .show()
    }

    private fun renderSnapshot(snap: GameSnapshot) {
        tvStatus.text = "${snap.statusText} | Role: $role"

        val boardText = if (snap.board.isEmpty()) {
            "[ Board Empty ]"
        } else {
            "Ends: [${snap.leftEnd ?: "-"}] ... [${snap.rightEnd ?: "-"}]\n\n" +
                snap.board.joinToString(" ") { it.toString() }
        }
        tvBoard.text = boardText

        layoutTopHand.removeAllViews()
        layoutLeftHand.removeAllViews()
        layoutRightHand.removeAllViews()
        layoutPlayerHand.removeAllViews()

        val players = snap.players
        if (players.isNotEmpty()) {
            val me = players.getOrElse(localPlayerIndex) { players.first() }
            tvBottomPlayer.text = "${me.name} (${me.score} pts) - ${me.tiles.size} tiles"
            me.tiles.forEach { tile ->
                val btn = Button(this).apply {
                    text = tile.toString()
                    textSize = 12f
                    setBackgroundColor(Color.parseColor("#EFE5B5"))
                    setTextColor(Color.parseColor("#1B1D16"))
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.setMargins(4, 0, 4, 0)
                    layoutParams = lp
                    setOnClickListener { onTileClicked(tile) }
                }
                layoutPlayerHand.addView(btn)
            }

            if (players.size >= 2) {
                val top = players[(localPlayerIndex + 2) % players.size]
                tvTopPlayer.text = "${top.name}: ${top.tiles.size} tiles (${top.score} pts)"
                repeat(top.tiles.size.coerceAtMost(8)) { addBackTile(layoutTopHand, true) }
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
    }

    private fun addBackTile(parent: LinearLayout, horizontal: Boolean) {
        val v = View(this).apply {
            setBackgroundColor(Color.parseColor("#8A8348"))
            val w = if (horizontal) 26 else 34
            val h = if (horizontal) 36 else 24
            val lp = LinearLayout.LayoutParams(w, h)
            lp.setMargins(3, 3, 3, 3)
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
        if (settings.networkEnabled) {
            btManager.sendMessage(encodeSnapshot(snap))
        }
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
        } catch (_: Exception) {
            // Ignore malformed peer packets
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        btManager.stopAll()
    }
}
