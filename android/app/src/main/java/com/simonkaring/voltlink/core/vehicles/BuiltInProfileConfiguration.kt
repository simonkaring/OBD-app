package com.simonkaring.voltlink.core.vehicles

import com.simonkaring.voltlink.core.obd.DiagnosticModule
import com.simonkaring.voltlink.core.telemetry.TelemetryMetric
import uniffi.voltlink_core.VehicleProfileConfiguration
import uniffi.voltlink_core.VehicleProfileKind
import uniffi.voltlink_core.profileConfiguration

/** Snapshot native profile metadata once; parsing and polling never cross FFI for configuration. */
internal object BuiltInProfileConfiguration {
    private val values = VehicleProfileKind.entries.associateWith(::profileConfiguration)
    private val metrics = TelemetryMetric.entries.associateBy { it.name.replace("_", "").lowercase() }

    fun get(kind: VehicleProfileKind): VehicleProfileConfiguration = values.getValue(kind)

    fun supported(kind: VehicleProfileKind): Set<TelemetryMetric> =
        get(kind).supportedMetrics.mapNotNull { metrics[it.lowercase()] }.toSet()

    fun diagnosticModules(kind: VehicleProfileKind): List<DiagnosticModule> =
        get(kind).diagnosticModules.map {
            DiagnosticModule(it.name, it.requestHeader, it.responseHeader)
        }
}
