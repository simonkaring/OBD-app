package com.simonkaring.voltlink.core

import com.simonkaring.voltlink.core.obd.IsoTp
import com.simonkaring.voltlink.core.obd.hexBytesAfter
import com.simonkaring.voltlink.core.vehicles.AbrpExpression
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs the shared `core/fixtures` corpus against both the Kotlin implementation and the
 * Rust core. Each case must give the expected value on both, so a failure names the
 * case and the side that drifted.
 */
class CoreParityTest {
    private fun cases(name: String): List<JsonObject> {
        val dir = System.getProperty("core.fixtures") ?: error("core.fixtures system property not set")
        return Json.parseToJsonElement(File(dir, name).readText()).jsonArray.map { it.jsonObject }
    }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.name() = str("name")
    private fun bytes(element: Any?): List<Byte>? =
        if (element == null || element is JsonNull) null
        else (element as JsonArray).map { it.jsonPrimitive.int.toByte() }

    @Test
    fun coreVersionLoads() {
        assertTrue(uniffi.voltlink_core.coreVersion().isNotEmpty())
    }

    @Test
    fun isoTp() {
        for (case in cases("isotp.json")) {
            val raw = case.str("raw")
            val expected = case.getValue("expected").jsonArray.map {
                IsoTp.EcuPayload(it.jsonObject.str("ecu"), it.jsonObject.str("payload"))
            }
            assertEquals("kotlin: ${case.name()}", expected, IsoTp.assemblePayloads(raw))
            assertEquals(
                "rust: ${case.name()}",
                expected,
                uniffi.voltlink_core.assembleIsotpPayloads(raw).map { IsoTp.EcuPayload(it.ecu, it.payload) },
            )
        }
    }

    @Test
    fun hexBytes() {
        for (case in cases("hex_bytes.json")) {
            val expected = bytes(case["expected"])
            assertEquals("kotlin: ${case.name()}", expected, IsoTp.hexBytes(case.str("hex")).toList())
            assertEquals("rust: ${case.name()}", expected, uniffi.voltlink_core.hexBytes(case.str("hex")).toList())
        }
    }

    @Test
    fun hexBytesAfter() {
        for (case in cases("hex_bytes_after.json")) {
            val hex = case.str("hex")
            val marker = case.str("marker")
            val expected = bytes(case["expected"])
            assertEquals("kotlin: ${case.name()}", expected, hex.hexBytesAfter(marker)?.toList())
            assertEquals("rust: ${case.name()}", expected, uniffi.voltlink_core.hexBytesAfter(hex, marker)?.toList())
        }
    }

    @Test
    fun abrpEvaluate() {
        for (case in cases("abrp_expr.json")) {
            val equation = case.str("equation")
            val input = bytes(case["bytes"])!!.toByteArray()
            val expected = case.getValue("expected").jsonPrimitive.doubleOrNull
            for ((side, actual) in listOf(
                "kotlin" to AbrpExpression.evaluate(equation, input),
                "rust" to uniffi.voltlink_core.abrpEvaluate(equation, input),
            )) {
                if (expected == null || actual == null) {
                    assertEquals("$side: ${case.name()}", expected, actual)
                } else {
                    assertEquals("$side: ${case.name()}", expected, actual, 1e-9)
                }
            }
        }
    }
}
