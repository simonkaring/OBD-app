package com.simonkaring.voltlink.core.obd

/**
 * One fault-memory record read with UDS service `0x19` (ReadDTCInformation).
 * The two-byte SAE J2012 code plus a failure-type byte and an ISO 14229 status byte,
 * mirroring the iOS `UDSDiagnosticTroubleCode`.
 */
data class UdsDiagnosticTroubleCode(
    val saeCode: String,
    val failureType: Int,
    val status: Int,
) {
    /** Identifier as a technician reads it, e.g. `B1833-01`. */
    val code: String get() = "$saeCode-${failureType.toString(16).uppercase().padStart(2, '0')}"
}

/**
 * A module that stores its own fault memory behind UDS `19 02`. Each module needs its own
 * request header and answers on its own response header, unlike the Mode 03 broadcast.
 */
data class DiagnosticModule(
    val name: String,
    val requestHeader: String,
    val responseHeader: String,
)

/** UDS `0x19` helpers; decoding delegates to the shared Rust core. */
object UdsDiagnostics {
    const val READ_DTC_BY_STATUS_MASK = "1902FF"
    const val READ_CONFIRMED_DTCS = "190208"
    const val SUPPORTED_DTCS = "190A"

    fun codes(payload: String): List<UdsDiagnosticTroubleCode>? = UdsDecoding.codes(payload)

    fun negativeResponseCode(payload: String): Int? = UdsDecoding.negativeResponseCode(payload)

    fun saeCode(first: Int, second: Int): String = UdsDecoding.saeCode(first, second)

    fun failureTypeDescription(failureType: Int): String =
        UdsDecoding.failureTypeDescription(failureType)

    fun statusDescriptions(status: Int): List<String> = UdsDecoding.statusDescriptions(status)
}
