package app.inkcard.ble

import android.bluetooth.le.ScanFilter
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.ParcelUuid
import java.util.UUID
import java.util.regex.Pattern
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class CardAssociation(val associationId: Int, val address: String, val name: String?)

/**
 * Companion Device Manager pairing (design §3.1): the system shows the device picker, so no BLUETOOTH_SCAN or
 * location permission is needed. Launch the [IntentSender] from [begin] and pass the result to [fromResult].
 */
object CompanionPairing {
    /** Advertised 16-bit service UUID (`0xDD0A`) used by InkCard/Holyiot cards regardless of broadcast name. */
    val SERVICE_UUID: UUID = UUID.fromString("0000DD0A-0000-1000-8000-00805F9B34FB")

    /** Fallback broadcast names accepted by the vendor apps (InkCard / MemoInk). */
    const val NAME_PATTERN = "(?i).*(XIAO|INKCARD|HOLY|IOT|充电宝).*"
    private val nameRegex = Regex(NAME_PATTERN)

    fun matchesName(name: String?): Boolean = name != null && nameRegex.matches(name)

    fun isValidPattern(pattern: String): Boolean =
        pattern.isBlank() || runCatching { Pattern.compile(pattern.trim()) }.isSuccess

    /**
     * Parses either a full 128-bit UUID or a short 16-bit/32-bit Bluetooth SIG UUID (e.g. `dd0a`, `0xdd0a`)
     * expanded against the Bluetooth Base UUID `0000XXXX-0000-1000-8000-00805F9B34FB`.
     */
    fun parseUuid(input: String): UUID? {
        val raw = input.trim().removePrefix("0x").removePrefix("0X")
        if (raw.isEmpty()) return null
        val expanded = when {
            raw.length == 4 && raw.all { it.isHexDigit() } -> "0000$raw-0000-1000-8000-00805F9B34FB"
            raw.length == 8 && raw.all { it.isHexDigit() } -> "$raw-0000-1000-8000-00805F9B34FB"
            else -> raw
        }
        return runCatching { UUID.fromString(expanded) }.getOrNull()
    }

    fun isValidUuid(input: String): Boolean = input.isBlank() || parseUuid(input) != null

    fun request(
        disableFilter: Boolean = false,
        namePattern: String? = null,
        serviceUuid: String? = null,
    ): AssociationRequest {
        val builder = AssociationRequest.Builder().setSingleDevice(false)
        val customName = namePattern?.trim()?.takeIf { it.isNotEmpty() }
        val customUuid = serviceUuid?.trim()?.takeIf { it.isNotEmpty() }?.let(::parseUuid)
        when {
            disableFilter -> builder.addDeviceFilter(BluetoothLeDeviceFilter.Builder().build())
            customName != null || customUuid != null -> {
                val filterBuilder = BluetoothLeDeviceFilter.Builder()
                if (customUuid != null) {
                    filterBuilder.setScanFilter(ScanFilter.Builder().setServiceUuid(ParcelUuid(customUuid)).build())
                }
                if (customName != null) {
                    val compiled = runCatching { Pattern.compile(customName) }
                        .getOrElse { Pattern.compile(NAME_PATTERN) }
                    filterBuilder.setNamePattern(compiled)
                }
                builder.addDeviceFilter(filterBuilder.build())
            }
            else -> {
                // Match either the vendor's 0xDD0A advertising service UUID (works even if renamed)
                // or the fallback device name pattern for older firmware.
                builder.addDeviceFilter(
                    BluetoothLeDeviceFilter.Builder()
                        .setScanFilter(ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_UUID)).build())
                        .build(),
                )
                builder.addDeviceFilter(
                    BluetoothLeDeviceFilter.Builder()
                        .setNamePattern(Pattern.compile(NAME_PATTERN))
                        .build(),
                )
            }
        }
        return builder.build()
    }

    /** Starts association and returns the system picker to launch. Throws [PairingException] on failure. */
    suspend fun begin(
        context: Context,
        disableFilter: Boolean = false,
        namePattern: String? = null,
        serviceUuid: String? = null,
    ): IntentSender = suspendCancellableCoroutine { cont ->
        val cdm = context.getSystemService(CompanionDeviceManager::class.java)
            ?: return@suspendCancellableCoroutine cont.resumeWithException(PairingException("CompanionDeviceManager unavailable"))
        cdm.associate(request(disableFilter, namePattern, serviceUuid), context.mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
                if (cont.isActive) cont.resume(intentSender)
            }

            // The created association also arrives in the picker's result intent, handled by fromResult.
            override fun onAssociationCreated(associationInfo: AssociationInfo) = Unit

            override fun onFailure(error: CharSequence?) {
                if (cont.isActive) cont.resumeWithException(PairingException(error?.toString() ?: "association failed"))
            }
        })
    }

    fun fromResult(data: Intent?): CardAssociation? =
        data?.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)?.let(::fromInfo)

    fun fromInfo(info: AssociationInfo): CardAssociation? {
        val mac = info.deviceMacAddress?.toString()?.uppercase() ?: return null
        return CardAssociation(info.id, mac, info.displayName?.toString())
    }

    /** Associations this app still holds, e.g. to drop saved cards the user removed in system settings. */
    fun current(context: Context): List<CardAssociation> =
        context.getSystemService(CompanionDeviceManager::class.java)?.myAssociations.orEmpty().mapNotNull(::fromInfo)

    fun disassociate(context: Context, associationId: Int) {
        context.getSystemService(CompanionDeviceManager::class.java)?.disassociate(associationId)
    }

    private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
}

class PairingException(message: String) : Exception(message)
