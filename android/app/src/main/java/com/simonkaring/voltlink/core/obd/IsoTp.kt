package com.simonkaring.voltlink.core.obd

/**
 * ISO 15765-4 (ISO-TP) frame reassembly for multi-line ELM327 CAN responses.
 *
 * Backed by the shared Rust core (`voltlink-core`); this object keeps the Kotlin API the
 * app already uses. Every responding ECU keeps its own payload, in arrival order, and an
 * out-of-order Consecutive Frame invalidates only that ECU's bucket.
 */
object IsoTp {
    /** CAN identifier bucket for lines carrying no header at all (e.g. `AT H0`). */
    const val HEADERLESS_ECU = ""

    data class EcuPayload(val ecu: String, val payload: String)

    /** Cleans a raw ELM327 response: prompt, line endings and adapter chatter removed. */
    fun cleanElmResponse(raw: String): String =
        uniffi.voltlink_core.cleanElmResponse(raw)

    /** Concatenates every responding ECU's payload; prefer [assemblePayloads] when the ECU matters. */
    fun assemblePayload(rawResponse: String): String =
        assemblePayloads(rawResponse).joinToString("") { it.payload }

    /** Parses a compact hex string (whitespace ignored); odd-length or non-hex input yields []. */
    fun hexBytes(hex: String): ByteArray =
        uniffi.voltlink_core.hexBytes(hex)

    /** Reassembles ISO-TP frames into one payload per responding ECU, in arrival order. */
    fun assemblePayloads(rawResponse: String): List<EcuPayload> =
        uniffi.voltlink_core.assembleIsotpPayloads(rawResponse).map { EcuPayload(it.ecu, it.payload) }
}

/** Whole hex bytes following [marker] in an already assembled payload. */
fun String.hexBytesAfter(marker: String): ByteArray? =
    uniffi.voltlink_core.hexBytesAfter(this, marker)

/** As [hexBytesAfter], but requires and returns exactly [count] leading bytes. */
fun String.hexBytesAfter(marker: String, count: Int): ByteArray? {
    val bytes = hexBytesAfter(marker) ?: return null
    if (bytes.size < count) return null
    return bytes.copyOfRange(0, count)
}

fun String.hexByteAfter(marker: String): Int? = hexBytesAfter(marker, 1)?.get(0)?.toInt()?.and(0xFF)
