package com.simonkaring.voltlink.services

import com.simonkaring.voltlink.core.obd.DiagnosticModule
import com.simonkaring.voltlink.core.obd.DtcCode
import com.simonkaring.voltlink.core.obd.DtcDecoding
import com.simonkaring.voltlink.core.obd.FreezeFrameSignal
import com.simonkaring.voltlink.core.obd.IsoTp
import com.simonkaring.voltlink.core.obd.UdsDiagnosticTroubleCode
import com.simonkaring.voltlink.core.obd.UdsDiagnostics
import com.simonkaring.voltlink.data.DtcLocalDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant

data class DiagnosticsState(
    val codes: List<DtcCode> = emptyList(),
    val isScanning: Boolean = false,
    val progress: Double = 0.0,
    val lastScanDate: Instant? = null,
    val errorMessage: String? = null,
    val scanSucceeded: Boolean = false,
    /** Names modules whose UDS fault memory did not answer, so silence is never "no faults". */
    val moduleScanNotice: String? = null,
) {
    val healthSummary: String
        get() = when {
            isScanning -> "Diagnostics in progress"
            errorMessage != null -> errorMessage
            !scanSucceeded -> "Scan not performed"
            codes.isEmpty() -> "No fault codes detected"
            codes.size == 1 -> "1 fault code"
            else -> "${codes.size} fault codes"
        }
}

/**
 * Mode 03/07 fault-code scan with Mode 02 freeze frames and Mode 04 clearing. Port of the
 * iOS `DTCScannerService`, including the adapter setup/restore around the scan.
 */
class DtcScannerService(
    private val scope: CoroutineScope,
    private val manager: VehicleDataManager,
    private val database: DtcLocalDatabase,
) {
    private val _state = MutableStateFlow(DiagnosticsState(errorMessage = database.loadError))
    val state: StateFlow<DiagnosticsState> = _state.asStateFlow()

    private var manufacturer: String? = null

    fun scan() {
        if (_state.value.isScanning) return
        if (!manager.beginCommandSession()) return
        manufacturer = selectedManufacturer()
        _state.value = DiagnosticsState(isScanning = true)

        scope.launch {
            try {
                database.awaitLoaded()
                if (manager.isDemoMode.value) {
                    delay(1_500)
                    finishScan(manager.sendCommandResult("03"))
                    return@launch
                }
                val setup = diagnosticSetupCommands(manager.selectedProfile.initializationCommands)
                val ready = manager.sendSetupCommands(setup)
                if (!ready) {
                    _state.value = _state.value.copy(
                        isScanning = false,
                        progress = 1.0,
                        errorMessage = "Diagnostic adapter setup failed.",
                    )
                    return@launch
                }
                finishScan(manager.sendCommandResult("03"))
            } finally {
                restoreProfileAddressing()
                manager.endCommandSession(restoreProfile = false)
            }
        }
    }

    private suspend fun finishScan(storedResult: Result<String>) {
        val storedCodes = codes(storedResult, serviceByte = 0x43)
        if (storedCodes == null) {
            _state.value = _state.value.copy(
                isScanning = false,
                progress = 1.0,
                lastScanDate = Instant.now(),
                errorMessage = "Scan failed — no response from vehicle ECUs.",
            )
            return
        }

        val pendingResult = manager.sendCommandResult("07")
        val pendingCodes = codes(pendingResult, serviceByte = 0x47)
        val combined = storedCodes.toMutableList()
        pendingCodes.orEmpty().forEach { code ->
            if (combined.none { it.code == code.code }) combined += code
        }
        _state.value = _state.value.copy(
            progress = 1.0,
            lastScanDate = Instant.now(),
            scanSucceeded = pendingCodes != null,
            errorMessage = if (pendingCodes == null) {
                "Partial scan: pending fault codes could not be read."
            } else {
                database.loadError
            },
            codes = combined,
        )

        // Mode 02 uses the profile's addressing, so read freeze frames before the module
        // scan moves the adapter to the last module's headers.
        attachFreezeFrames()
        scanModuleFaultMemories()
        _state.value = _state.value.copy(isScanning = false, progress = 1.0)
    }

    /**
     * Reads each module's UDS `19 02` fault memory, mirroring the iOS scanner. Modules are
     * addressed one at a time because `0x19` is physical-addressed; a module the car does
     * not answer is skipped and named in `moduleScanNotice`.
     */
    private suspend fun scanModuleFaultMemories() {
        if (manager.isDemoMode.value) return
        val modules = manager.selectedProfile.diagnosticModules
        if (modules.isEmpty()) return
        val skipped = mutableListOf<String>()
        for (module in modules) {
            val ready = manager.sendSetupCommands(
                listOf("AT CRA ${module.responseHeader}", "AT SH ${module.requestHeader}"),
            )
            if (!ready) {
                skipped += module.name
                continue
            }
            val answered = readModuleFaultMemory(
                module,
                command = UdsDiagnostics.READ_DTC_BY_STATUS_MASK,
                allowMaskRetry = true,
            )
            if (!answered) skipped += module.name
        }
        moduleScanNotice(skipped)?.let { notice ->
            _state.value = _state.value.copy(moduleScanNotice = notice)
        }
    }

    private suspend fun readModuleFaultMemory(
        module: DiagnosticModule,
        command: String,
        allowMaskRetry: Boolean,
    ): Boolean {
        val raw = manager.sendCommandResult(command).getOrNull() ?: ""
        return when (val reply = decodeModuleFaultMemory(raw, allowMaskRetry)) {
            is ModuleFaultMemory.Codes -> {
                val newCodes = reply.codes.map {
                    database.lookupUDS(
                        saeCode = it.saeCode,
                        failureType = it.failureType,
                        status = it.status,
                        module = module.name,
                        manufacturer = manufacturer,
                    )
                }
                _state.value = _state.value.copy(
                    codes = mergeCodes(_state.value.codes, newCodes),
                )
                true
            }
            is ModuleFaultMemory.RetryConfirmed ->
                // Some modules reject the full status mask; retry confirmed-only once.
                readModuleFaultMemory(module, UdsDiagnostics.READ_CONFIRMED_DTCS, allowMaskRetry = false)
            ModuleFaultMemory.Failed -> false
        }
    }

    /** Reads the stored Mode 02 frame; unsupported PIDs are skipped. */
    private suspend fun attachFreezeFrames() {
        if (_state.value.codes.isEmpty()) return
        val frames = mutableMapOf<String, String>()
        for (signal in FreezeFrameSignal.entries) {
            val raw = manager.sendCommandResult(signal.command).getOrNull() ?: continue
            val value = signal.parse(raw) ?: continue
            frames[signal.label] = signal.display(value)
        }
        if (frames.isNotEmpty()) {
            _state.value = _state.value.copy(
                codes = withFreezeFrames(_state.value.codes, frames),
            )
        }
    }

    fun clearCodes() {
        if (_state.value.isScanning) return
        if (!manager.beginCommandSession()) return
        _state.value = _state.value.copy(isScanning = true, scanSucceeded = false)
        scope.launch {
            try {
                if (!manager.isDemoMode.value) {
                    val setup = diagnosticSetupCommands(manager.selectedProfile.initializationCommands)
                    if (!manager.sendSetupCommands(setup)) {
                        _state.value = _state.value.copy(
                            isScanning = false,
                            errorMessage = "The vehicle did not confirm that codes were cleared.",
                        )
                        return@launch
                    }
                }
                val raw = manager.sendCommandResult("04").getOrNull()
                val succeeded = raw != null && !isNegativeOrEmpty(raw) &&
                    IsoTp.assemblePayloads(raw).any { it.payload.startsWith("44") }
                if (succeeded) {
                    // Mode 04 only clears emission codes; module fault memories stay until
                    // each module is cleared too, so keep them visible.
                    _state.value = _state.value.copy(
                        codes = _state.value.codes.filter { it.moduleName != null },
                        errorMessage = null,
                    )
                } else {
                    _state.value = _state.value.copy(
                        errorMessage = "The vehicle did not confirm that codes were cleared.",
                    )
                }
            } finally {
                _state.value = _state.value.copy(isScanning = false)
                restoreProfileAddressing()
                manager.endCommandSession(restoreProfile = false)
            }
        }
    }

    private suspend fun restoreProfileAddressing() {
        if (manager.isDemoMode.value) return
        val restored = manager.sendSetupCommands(manager.selectedProfile.initializationCommands)
        if (!restored) {
            _state.value = _state.value.copy(
                errorMessage = "Profile restoration failed. Reconnect the scanner.",
                scanSucceeded = false,
            )
            manager.disconnectForRetry()
        }
    }

    /** Returns decoded codes, or null when the adapter/ECU reported a failure. */
    private fun codes(result: Result<String>, serviceByte: Int): List<DtcCode>? {
        val hex = result.getOrNull() ?: return null
        if (isNegativeOrEmpty(hex)) return null
        if (!hasValidDtcBuckets(hex, serviceByte)) return null
        return parseDtcResponse(hex, serviceByte, manufacturer)
    }

    /** Merges codes from every responding ECU bucket, deduped by code, preserving arrival order. */
    fun parseDtcResponse(hex: String, serviceByte: Int, manufacturer: String? = null): List<DtcCode> =
        DtcDecoding.parseResponse(hex, serviceByte).map { database.lookup(it, manufacturer) }

    private fun selectedManufacturer(): String? = when (manager.selectedProfileId.value) {
        com.simonkaring.voltlink.core.vehicles.VehicleProfileId.MERCEDES_EQ_A250,
        com.simonkaring.voltlink.core.vehicles.VehicleProfileId.MERCEDES_EQ_A_OBDb,
        -> "Mercedes-Benz"
        com.simonkaring.voltlink.core.vehicles.VehicleProfileId.VOLKSWAGEN_MEB -> "Volkswagen"
        else -> "Generic"
    }

    private fun isNegativeOrEmpty(raw: String): Boolean = DtcDecoding.isFailureResponse(raw)

    companion object {
        /** True when every matching response has a count byte and all counted DTC pairs. */
        internal fun hasValidDtcBuckets(hex: String, serviceByte: Int): Boolean =
            DtcDecoding.bucketsValid(hex, serviceByte)

        /** Appends [newCodes] not already present by id, preserving arrival order. */
        internal fun mergeCodes(existing: List<DtcCode>, newCodes: List<DtcCode>): List<DtcCode> {
            val combined = existing.toMutableList()
            for (code in newCodes) {
                if (combined.none { it.id == code.id }) combined += code
            }
            return combined
        }

        /** A module fault has no Mode 02 frame; only emission codes carry one. */
        internal fun withFreezeFrames(
            codes: List<DtcCode>,
            frames: Map<String, String>,
        ): List<DtcCode> = codes.map { code ->
            if (code.moduleName != null) code else code.copy(freezeFrameData = frames)
        }

        /** Names modules that did not answer, so silence is never shown as fault-free. */
        internal fun moduleScanNotice(skipped: List<String>): String? =
            if (skipped.isEmpty()) null else "No fault memory from ${skipped.joinToString(", ")}."

        /** Decodes one UDS `19` module reply and says whether to retry confirmed-only. */
        internal fun decodeModuleFaultMemory(raw: String, allowMaskRetry: Boolean): ModuleFaultMemory {
            val payloads = IsoTp.assemblePayloads(raw)
            val parsed = payloads.map { UdsDiagnostics.codes(it.payload) }
            if (parsed.any { it != null }) {
                val codes = parsed.filterNotNull().flatten()
                    .filter { it.saeCode != "0000" }
                return ModuleFaultMemory.Codes(codes)
            }
            val nrc = payloads.mapNotNull { UdsDiagnostics.negativeResponseCode(it.payload) }.firstOrNull()
            if (allowMaskRetry && (nrc == 0x31 || nrc == 0x12)) {
                return ModuleFaultMemory.RetryConfirmed
            }
            return ModuleFaultMemory.Failed
        }

        /** Reset to functional addressing, keeping the profile's chosen bus protocol. */
        fun diagnosticSetupCommands(profileCommands: List<String>): List<String> {
            val commands = mutableListOf("AT Z", "AT E0", "AT L0", "AT S1", "AT H1", "AT CAF 1", "AT SP 0")
            val selectProtocol = profileCommands.lastOrNull {
                it.replace(" ", "").uppercase().startsWith("ATSP")
            }
            if (selectProtocol != null) commands[commands.lastIndex] = selectProtocol
            return commands
        }
    }
}

/** Result of decoding one module's UDS `19` reply. */
internal sealed interface ModuleFaultMemory {
    data class Codes(val codes: List<UdsDiagnosticTroubleCode>) : ModuleFaultMemory
    data object RetryConfirmed : ModuleFaultMemory
    data object Failed : ModuleFaultMemory
}
