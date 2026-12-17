package app.inkcard.protocol

/** Xiao/New protocol command frames (`AC <op> CA [params]`). */
object XiaoCommands {
    val DEVICE_INFO: ByteArray = bytes(0xAC, 0xFF, 0xCA)
    val TRANSFER_READY: ByteArray = bytes(0xAC, 0x2F, 0xCA)

    /** Meaning (clear or prepare) is unverified; not sent in the default flow. */
    val PREPARE: ByteArray = bytes(0xAC, 0x21, 0xCA)

    fun capability(mode: Int = 0, index: Int = 0): ByteArray =
        bytes(0xAC, 0x20, 0xCA, 0x04, 0x00, mode, index shr 8, index)

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
}

/** Capability + battery reply `ac 20 ca ..`. */
data class Capability(
    val screenType: Int,
    val colorTypeCode: Int,
    val width: Int,
    val height: Int,
    val packetContentBytes: Int,
    val battery: Int,
    val busy: Boolean,
    val fastSendMode: Boolean,
) {
    val colorType: ColorType? get() = ColorType.fromCode(colorTypeCode)
    val format: CardFormat? get() = colorType?.let { CardFormat(width, height, it) }
}

/** Device info reply `ac ff ca ..`. */
data class DeviceInfo(
    val mac: String?,
    val name: String?,
    val raw: ByteArray,
    val chipType: Int? = null,
    val softwareVersion: String? = null,
    val hardwareVersion: String? = null,
    val productModel: String? = null,
) {
    override fun equals(other: Any?) =
        other is DeviceInfo &&
            mac == other.mac &&
            name == other.name &&
            chipType == other.chipType &&
            softwareVersion == other.softwareVersion &&
            hardwareVersion == other.hardwareVersion &&
            productModel == other.productModel &&
            raw.contentEquals(other.raw)

    override fun hashCode(): Int {
        var r = mac?.hashCode() ?: 0
        r = 31 * r + (name?.hashCode() ?: 0)
        r = 31 * r + (chipType ?: 0)
        r = 31 * r + (softwareVersion?.hashCode() ?: 0)
        r = 31 * r + (hardwareVersion?.hashCode() ?: 0)
        r = 31 * r + (productModel?.hashCode() ?: 0)
        return r
    }
}

object XiaoReplies {

    fun isXiao(frame: ByteArray, op: Int): Boolean =
        frame.size >= 3 && frame.u(0) == 0xAC && frame.u(1) == op && frame.u(2) == 0xCA

    fun parseCapability(frame: ByteArray): Capability? {
        if (!isXiao(frame, 0x20) || frame.size < 13) return null
        val contentBytes = frame.u16(10).takeIf { it > 0 } ?: Packetizer.DEFAULT_PACKET_CONTENT_BYTES
        return Capability(
            screenType = frame.u(4),
            colorTypeCode = frame.u(5),
            width = frame.u16(6),
            height = frame.u16(8),
            packetContentBytes = contentBytes,
            battery = frame.u(12) and 0x7F,
            busy = frame.u(12) and 0x80 != 0,
            fastSendMode = frame.size > 13 && frame.u(13) == 1,
        )
    }

    fun parseDeviceInfo(frame: ByteArray): DeviceInfo? {
        if (!isXiao(frame, 0xFF)) return null
        val mac = if (frame.size >= 10) {
            val bytes = (4..9).map { frame.u(it) }
            if (bytes.all { it == 0 } || bytes.all { it == 0xFF }) null
            else bytes.joinToString(":") { "%02X".format(it) }
        } else null

        // Extended 42-byte layout (`ac ff ca 26 ...`): [10]=chipType, [11..15]=model, [16..18]=swVer, [19..21]=hwVer.
        val isExtended = frame.size >= 19 && frame.u(3) >= 15
        if (isExtended) {
            val chipType = frame.u(10)
            val productModel = frame.asciiRange(11, 16)
            val swVersion = formatVersion(frame.u(16), frame.u(17), frame.u(18))
            val hwVersion = if (frame.size >= 22) formatVersion(frame.u(19), frame.u(20), frame.u(21)) else null
            return DeviceInfo(
                mac = mac,
                name = null,
                raw = frame.copyOf(),
                chipType = chipType,
                softwareVersion = swVersion,
                hardwareVersion = hwVersion,
                productModel = productModel,
            )
        }

        val name = if (frame.size > 10) {
            frame.copyOfRange(10, frame.size)
                .takeWhile { it in 0x20..0x7E }
                .toByteArray().toString(Charsets.US_ASCII).trim().ifEmpty { null }
        } else null
        return DeviceInfo(mac, name, frame.copyOf())
    }

    private fun formatVersion(major: Int, minor: Int, patch: Int): String? =
        if (major == 0 && minor == 0 && patch == 0) null else "V$major.$minor.$patch"

    private fun ByteArray.asciiRange(from: Int, toExclusive: Int): String? {
        if (size < toExclusive) return null
        val chars = copyOfRange(from, toExclusive).takeWhile { it in 0x20..0x7E }
        return if (chars.isEmpty()) null else chars.toByteArray().toString(Charsets.US_ASCII).trim().ifEmpty { null }
    }

    /** `ac 2f ca <status>`: 0 = ready, 1 = busy. Returns null for other frames. */
    fun parseTransferReady(frame: ByteArray): Int? =
        if (isXiao(frame, 0x2F) && frame.size >= 4) frame.u(3) else null

    /** Refresh result `91 02 <st> ..`: 0 = success. Returns null for other frames. */
    fun parseRefreshResult(frame: ByteArray): Int? =
        if (frame.size >= 3 && frame.u(0) == 0x91 && frame.u(1) == 0x02) frame.u(2) else null

    private fun ByteArray.u(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.u16(i: Int) = (u(i) shl 8) or u(i + 1)
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.hexToBytes(): ByteArray {
    val s = filterNot { it.isWhitespace() }
    require(s.length % 2 == 0) { "odd hex length" }
    return ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
