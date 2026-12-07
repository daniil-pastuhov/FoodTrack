package com.foodtracker.recipe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The paid route's App Check gate against the shared table, shared/src/androidHostTest/fixtures/
 * attestation_gate.json: refusals in a row, hiding on the third, the quiet re-check's ten minutes
 * and coming back. The iOS port runs the same table (iosApp/RecipeConfigCheck/check.sh).
 */
class AttestationGateFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/attestation_gate.json", "src/androidHostTest/fixtures/attestation_gate.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("attestation_gate.json not found")).readText()).jsonObject
    }

    @Test
    fun constantsMatchTheTable() {
        assertEquals(root.getValue("refusalsToHide").jsonPrimitive.int, ATTESTATION_REFUSALS_TO_HIDE)
        assertEquals(root.getValue("recheckMillis").jsonPrimitive.long, ATTESTATION_RECHECK_MILLIS)
    }

    @Test
    fun everyCaseFollowsTheTable() {
        val cases = root.getValue("cases").jsonArray.map { it.jsonObject }
        assertTrue(cases.isNotEmpty())
        for (case in cases) {
            val name = case.getValue("name").jsonPrimitive.content
            var gate = AttestationGate()
            case.getValue("steps").jsonArray.map { it.jsonObject }.forEachIndexed { i, step ->
                val at = step.getValue("at").jsonPrimitive.long
                gate = when (val event = step.getValue("event").jsonPrimitive.content) {
                    "refused" -> gate.refused(at)
                    "accepted" -> gate.accepted()
                    "recheck" -> gate.rechecking(at)
                    "query" -> gate
                    else -> fail("$name: unknown event $event")
                }
                val where = "$name, step $i"
                assertEquals(step.getValue("refusals").jsonPrimitive.int, gate.refusals, "$where: refusals")
                assertEquals(step.getValue("hidden").jsonPrimitive.boolean, gate.hidden, "$where: hidden")
                assertEquals(step.getValue("recheckDue").jsonPrimitive.boolean, gate.recheckDue(at), "$where: recheckDue")
            }
        }
    }

    @Test
    fun whatAResultSaysAboutAppCheck() {
        assertEquals(AttestationSignal.ACCEPTED, attestationSignalOf(ServerResult.Ok(1)))
        assertEquals(AttestationSignal.REFUSED, attestationSignalOf(ServerResult.Err(ServerError.UNAUTHENTICATED)))
        for (error in listOf(ServerError.OFFLINE, ServerError.OVERLOADED, ServerError.CALLABLE_MISSING, ServerError.APP_CHECK_REPLAYED, ServerError.INTERNAL, ServerError.UNKNOWN)) {
            assertEquals(AttestationSignal.NONE, attestationSignalOf(ServerResult.Err(error)), "$error")
        }
        for (error in listOf(ServerError.BUSY, ServerError.INSUFFICIENT_CREDITS, ServerError.GENERATION_DISABLED, ServerError.SIGN_IN_REQUIRED, ServerError.NO_USER, ServerError.NOT_ENOUGH_ITEMS)) {
            assertEquals(AttestationSignal.ACCEPTED, attestationSignalOf(ServerResult.Err(error)), "$error")
        }
    }
}
