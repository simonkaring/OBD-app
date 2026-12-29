package com.simonkaring.voltlink.core.obd

/** Kotlin face of the shared Rust DTC decoding (`voltlink-core`). */
object DtcDecoding {
    /** True when an adapter response is empty or reports an error/negative response. */
    fun isFailureResponse(raw: String): Boolean =
        uniffi.voltlink_core.dtcIsFailureResponse(raw)

    /** SAE codes from every responding ECU's Mode 03/07 reply, deduped in arrival order. */
    fun parseResponse(hex: String, serviceByte: Int): List<String> =
        uniffi.voltlink_core.dtcParseResponse(hex, serviceByte.toUByte())

    /** True when every matching payload has a count byte and all its counted codes. */
    fun bucketsValid(hex: String, serviceByte: Int): Boolean =
        uniffi.voltlink_core.dtcBucketsValid(hex, serviceByte.toUByte())
}

/** UDS `0x19` fault-memory decoding from the shared Rust core. */
object UdsDecoding {
    fun codes(payload: String): List<UdsDiagnosticTroubleCode>? =
        uniffi.voltlink_core.udsDtcCodes(payload)?.map {
            UdsDiagnosticTroubleCode(
                saeCode = it.saeCode,
                failureType = it.failureType.toInt(),
                status = it.status.toInt(),
            )
        }

    fun negativeResponseCode(payload: String): Int? =
        uniffi.voltlink_core.udsNegativeResponseCode(payload)?.toInt()

    fun saeCode(first: Int, second: Int): String =
        uniffi.voltlink_core.udsSaeCode(first.toUByte(), second.toUByte())

    fun failureTypeDescription(failureType: Int): String =
        uniffi.voltlink_core.udsFailureTypeDescription(failureType.toUByte())

    fun statusDescriptions(status: Int): List<String> =
        uniffi.voltlink_core.udsStatusDescriptions(status.toUByte())
}
