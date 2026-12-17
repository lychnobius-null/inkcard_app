package app.inkcard.ble

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattCharacteristic.PROPERTY_NOTIFY
import android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE
import android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
import android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
import android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
import android.bluetooth.BluetoothManager
import android.content.Context
import android.util.Log
import app.inkcard.protocol.CardException
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import no.nordicsemi.android.ble.BleManager
import no.nordicsemi.android.ble.ConnectionPriorityRequest
import no.nordicsemi.android.ble.exception.BluetoothDisabledException
import no.nordicsemi.android.ble.exception.DeviceDisconnectedException
import no.nordicsemi.android.ble.exception.InvalidRequestException
import no.nordicsemi.android.ble.exception.RequestFailedException
import no.nordicsemi.android.ble.ktx.suspend
import no.nordicsemi.android.ble.observer.ConnectionObserver

object Nus {
    val SERVICE: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    val RX: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E") // phone → card
    val TX: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E") // card → phone (notify)
    const val MTU = 517
}

/** Nordic BLE implementation of [CardTransport] (design §3.1 connection sequence). */
class NordicTransport(context: Context) : CardTransport {
    private val context = context.applicationContext

    override suspend fun open(address: String): OpenLink {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw CardException.Disconnected(IllegalStateException("no Bluetooth adapter"))
        val mac = address.uppercase()
        val manager = NusManager(context)
        try {
            withTimeout(CONNECT_TIMEOUT_MS) {
                manager.connect(adapter.getRemoteDevice(mac))
                    .useAutoConnect(false)
                    .retry(2, 300)
                    .timeout(CONNECT_TIMEOUT_MS)
                    .suspend()
                // Nordic's connect().suspend() resumes on GATT connect before service discovery and
                // initialize() finish. Wait for onDeviceReady so `ready` is true and CCCD is enabled
                // before returning the link to CardConnection.
                manager.awaitReady()
            }
        } catch (e: TimeoutCancellationException) {
            manager.close()
            throw CardException.Disconnected(e)
        } catch (e: Exception) {
            manager.close()
            if (e is CancellationException || e is SecurityException) throw e
            throw CardException.Disconnected(e)
        }
        return NusLink(mac, manager)
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000L
    }
}

private class NusLink(override val address: String, private val manager: NusManager) : OpenLink {
    override val notifications: Flow<ByteArray> get() = manager.frames
    override val connected: StateFlow<Boolean> get() = manager.ready

    override suspend fun write(frame: ByteArray) = manager.send(frame)

    override suspend fun close() = withContext(NonCancellable) {
        try {
            manager.disconnect().suspend()
        } catch (_: Exception) {
        } finally {
            manager.close()
        }
    }
}

private class NusManager(context: Context) : BleManager(context) {
    @Volatile private var rx: BluetoothGattCharacteristic? = null
    @Volatile private var tx: BluetoothGattCharacteristic? = null
    @Volatile private var writeType = WRITE_TYPE_DEFAULT

    private val readySignal = CompletableDeferred<Unit>()

    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    val frames: Flow<ByteArray> = _frames.asSharedFlow()

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    init {
        setConnectionObserver(object : ConnectionObserver {
            override fun onDeviceConnecting(device: BluetoothDevice) = Unit
            override fun onDeviceConnected(device: BluetoothDevice) = Unit
            override fun onDeviceFailedToConnect(device: BluetoothDevice, reason: Int) {
                _ready.value = false
                readySignal.completeExceptionally(IOException("failed to connect (reason=$reason)"))
            }

            override fun onDeviceReady(device: BluetoothDevice) {
                _ready.value = true
                readySignal.complete(Unit)
            }

            override fun onDeviceDisconnecting(device: BluetoothDevice) {
                _ready.value = false
            }

            override fun onDeviceDisconnected(device: BluetoothDevice, reason: Int) {
                _ready.value = false
                readySignal.completeExceptionally(IOException("disconnected before ready (reason=$reason)"))
            }
        })
    }

    suspend fun awaitReady() = readySignal.await()

    override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean {
        for (svc in gatt.services) {
            val chars = svc.characteristics.joinToString(", ") { c ->
                "${c.uuid.toString().take(8)}(props=0x${c.properties.toString(16)})"
            }
            log(Log.INFO, "GATT svc ${svc.uuid}: [$chars]")
        }
        val service = gatt.getService(Nus.SERVICE) ?: return false
        val r = service.getCharacteristic(Nus.RX) ?: return false
        val t = service.getCharacteristic(Nus.TX) ?: return false
        if (r.properties and (PROPERTY_WRITE or PROPERTY_WRITE_NO_RESPONSE) == 0) return false
        if (t.properties and PROPERTY_NOTIFY == 0) return false
        // Prefer write-without-response when offered, as the vendor apps do.
        writeType = if (r.properties and PROPERTY_WRITE_NO_RESPONSE != 0) WRITE_TYPE_NO_RESPONSE else WRITE_TYPE_DEFAULT
        rx = r
        tx = t
        return true
    }

    override fun initialize() {
        requestMtu(Nus.MTU).enqueue()
        requestConnectionPriority(ConnectionPriorityRequest.CONNECTION_PRIORITY_HIGH).enqueue()
        setNotificationCallback(tx).with { _, data ->
            data.value?.let { bytes ->
                log(Log.INFO, "RX (${bytes.size}B): ${bytes.toHex()}")
                _frames.tryEmit(bytes)
            }
        }
        enableNotifications(tx).enqueue()
        // Brief settle after CCCD write so the card does not drop the first command.
        sleep(300).enqueue()
    }

    override fun onServicesInvalidated() {
        rx = null
        tx = null
    }

    suspend fun send(frame: ByteArray) {
        val r = rx ?: throw CardException.Disconnected()
        if (frame.size > mtu - 3) throw IOException("frame of ${frame.size} B does not fit MTU $mtu")
        if (frame.size <= 32) log(Log.INFO, "TX (${frame.size}B): ${frame.toHex()}")
        try {
            writeCharacteristic(r, frame, writeType).suspend()
        } catch (e: DeviceDisconnectedException) {
            throw CardException.Disconnected(e)
        } catch (e: BluetoothDisabledException) {
            throw CardException.Disconnected(e)
        } catch (e: RequestFailedException) {
            throw IOException("write failed, GATT status ${e.status}", e)
        } catch (e: InvalidRequestException) {
            throw IOException("write rejected", e)
        }
    }

    override fun getMinLogPriority(): Int = Log.INFO

    override fun log(priority: Int, message: String) {
        if (priority >= minLogPriority) Log.println(priority, "InkCardBle", message)
    }

    private fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
}
