package com.simonkaring.voltlink.core.obd

import uniffi.voltlink_core.FreezeFrameSignalKind
import uniffi.voltlink_core.freezeFrameCommand
import uniffi.voltlink_core.freezeFrameDecode
import uniffi.voltlink_core.freezeFrameDisplay
import uniffi.voltlink_core.freezeFrameLabel
import uniffi.voltlink_core.freezeFrameOrderedValues
import uniffi.voltlink_core.freezeFrameParse
import uniffi.voltlink_core.freezeFramePid
import uniffi.voltlink_core.freezeFrameUnit

/**
 * SAE J1979 Mode 02 ("freeze frame") signals: the conditions an ECU recorded when it stored
 * a fault code. Only this small, widely supported set is queried; unsupported PIDs are
 * skipped rather than failing the scan. Metadata, decoding and parsing live in the shared
 * Rust core.
 */
enum class FreezeFrameSignal(private val kind: FreezeFrameSignalKind) {
    ENGINE_LOAD(FreezeFrameSignalKind.ENGINE_LOAD),
    COOLANT_TEMP(FreezeFrameSignalKind.COOLANT_TEMP),
    RPM(FreezeFrameSignalKind.RPM),
    SPEED(FreezeFrameSignalKind.SPEED),
    INTAKE_AIR_TEMP(FreezeFrameSignalKind.INTAKE_AIR_TEMP),
    THROTTLE_POSITION(FreezeFrameSignalKind.THROTTLE_POSITION),
    FUEL_LEVEL(FreezeFrameSignalKind.FUEL_LEVEL),
    CONTROL_MODULE_VOLTAGE(FreezeFrameSignalKind.CONTROL_MODULE_VOLTAGE),
    ;

    val pid: Int get() = freezeFramePid(kind).toInt()

    val label: String get() = freezeFrameLabel(kind)

    val unit: String? get() = freezeFrameUnit(kind)

    /** The Mode 02 request for frame 0, e.g. `020D00` for vehicle speed. */
    val command: String get() = freezeFrameCommand(kind)

    fun decode(bytes: ByteArray): Double? = freezeFrameDecode(kind, bytes)

    fun display(value: Double): String = freezeFrameDisplay(kind, value)

    /** Extracts this signal from a raw ELM327 Mode 02 response; null for negative/no data. */
    fun parse(rawResponse: String): Double? = freezeFrameParse(kind, rawResponse)

    companion object {
        /** Frame values in the stable order the UI renders. */
        fun orderedValues(frames: Map<String, String>): List<Pair<String, String>> =
            freezeFrameOrderedValues(frames).map { it.label to it.value }
    }
}
