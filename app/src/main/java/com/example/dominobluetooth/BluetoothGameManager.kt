package com.example.dominobluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.util.UUID
import java.util.concurrent.Executors

class BluetoothGameManager(
    private val context: Context,
    private val onMessageReceived: (String) -> Unit,
    private val onStatusChanged: (String) -> Unit
) {
    private val appUuid: UUID = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")
    private val serviceName = "DominoBluetoothGame"

    private val executor = Executors.newCachedThreadPool()
    private var serverSocket: BluetoothServerSocket? = null
    private val clientSockets = mutableListOf<BluetoothSocket>()
    private val writers = mutableListOf<PrintWriter>()
    private var running = false

    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        manager?.adapter
    }

    fun isBluetoothAvailable(): Boolean = bluetoothAdapter != null
    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun getPairedDevices(): List<BluetoothDevice> {
        return bluetoothAdapter?.bondedDevices?.toList() ?: emptyList()
    }

    @SuppressLint("MissingPermission")
    fun startHostServer() {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            onStatusChanged("Bluetooth is off or unsupported")
            return
        }
        stopAll()
        running = true
        onStatusChanged("Hosting Bluetooth lobby...")

        executor.execute {
            try {
                serverSocket = adapter.listenUsingRfcommWithServiceRecord(serviceName, appUuid)
                while (running) {
                    val socket = serverSocket?.accept() ?: break
                    registerSocket(socket, "Client connected")
                }
            } catch (e: Exception) {
                if (running) {
                    onStatusChanged("Host error: ${e.message ?: "unknown"}")
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToDevice(device: BluetoothDevice) {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            onStatusChanged("Bluetooth is off or unsupported")
            return
        }
        stopAll()
        running = true
        onStatusChanged("Connecting to ${device.name ?: device.address}...")

        executor.execute {
            try {
                adapter.cancelDiscovery()
                val socket = device.createRfcommSocketToServiceRecord(appUuid)
                socket.connect()
                registerSocket(socket, "Connected to ${device.name ?: device.address}")
            } catch (e: Exception) {
                onStatusChanged("Connect failed: ${e.message ?: "unknown"}")
            }
        }
    }

    private fun registerSocket(socket: BluetoothSocket, connectedMessage: String) {
        synchronized(clientSockets) {
            clientSockets.add(socket)
            val writer = PrintWriter(OutputStreamWriter(socket.outputStream, Charsets.UTF_8), true)
            writers.add(writer)
        }
        onStatusChanged(connectedMessage)

        executor.execute {
            try {
                val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
                while (running) {
                    val line = reader.readLine() ?: break
                    if (line.isNotBlank()) {
                        onMessageReceived(line)
                    }
                }
            } catch (_: Exception) {
                onStatusChanged("Peer disconnected")
            }
        }
    }

    fun sendMessage(message: String) {
        executor.execute {
            synchronized(writers) {
                val iterator = writers.iterator()
                while (iterator.hasNext()) {
                    val writer = iterator.next()
                    try {
                        writer.println(message)
                    } catch (_: Exception) {
                        iterator.remove()
                    }
                }
            }
        }
    }

    fun stopAll() {
        running = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null

        synchronized(clientSockets) {
            clientSockets.forEach {
                try {
                    it.close()
                } catch (_: Exception) {
                }
            }
            clientSockets.clear()
            writers.clear()
        }
    }
}
