package com.simonkaring.voltlink.core.vehicles

/**
 * Byte-math evaluator for ABRP (A Better Routeplanner) PID equations.
 *
 * Backed by the shared Rust core (`voltlink-core`). Equations address response bytes by
 * spreadsheet-column letter (`A` = byte 0, `aa` = byte 26), with `Signed()`, `{token:bit}`,
 * `INT16(hi:lo)` and `<<n` shorthands; malformed equations yield null instead of a crash
 * mid-drive.
 */
internal object AbrpExpression {
    /** A..Z = 0..25, aa..az = 26..51, ba.. = 52.. — ABRP uses spreadsheet columns. */
    fun byteIndexForToken(value: String): Int? =
        uniffi.voltlink_core.abrpByteIndex(value)?.toInt()

    /** Returns null when the equation cannot be evaluated against these bytes. */
    fun evaluate(equation: String, bytes: ByteArray): Double? =
        uniffi.voltlink_core.abrpEvaluate(equation, bytes)
}
