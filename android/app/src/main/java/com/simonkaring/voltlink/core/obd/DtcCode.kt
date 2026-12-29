package com.simonkaring.voltlink.core.obd

enum class DtcSeverity(val label: String) {
    CRITICAL("Critical"),
    WARNING("Warning"),
    ADVISORY("Advisory"),
    UNKNOWN("Unknown"),
    ;

    companion object {
        fun from(label: String?): DtcSeverity = entries.firstOrNull { it.label.equals(label, ignoreCase = true) } ?: UNKNOWN
    }
}

data class DtcCode(
    val code: String,
    val title: String,
    val category: String,
    val severity: DtcSeverity,
    val description: String,
    val symptoms: List<String> = emptyList(),
    val possibleFixes: List<String> = emptyList(),
    val freezeFrameData: Map<String, String>? = null,
    val timestamp: java.time.Instant = java.time.Instant.now(),
    val definitionSource: String? = null,
    /** Set for codes read from a module's UDS fault memory, e.g. "Drive unit". */
    val moduleName: String? = null,
    /** Text for the UDS failure-type byte, e.g. "Circuit short to ground". */
    val failureTypeDescription: String? = null,
    /** ISO 14229 status bits that were set when the module reported the code. */
    val statusDescriptions: List<String>? = null,
) {
    /** Module fault memories can report the same code, so the module is part of the identity. */
    val id: String get() = moduleName?.let { "$it|$code" } ?: code
}
