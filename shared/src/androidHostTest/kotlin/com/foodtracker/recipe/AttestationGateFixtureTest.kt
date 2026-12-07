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

    /** The table's `signals`: what each error says about App Check. How a callable failure becomes
     *  that error is androidApp's CallableErrorTest, over the same entries. */
    @Test
    fun whatAResultSaysAboutAppCheck() {
        val signals = root.getValue("signals").jsonArray.map { it.jsonObject }
        assertTrue(signals.isNotEmpty())
        for (entry in signals) {
            val name = entry.getValue("name").jsonPrimitive.content
            val result: ServerResult<*> = if (entry["ok"]?.jsonPrimitive?.boolean == true) {
                ServerResult.Ok(Unit)
            } else {
                ServerResult.Err(ServerError.valueOf(entry.getValue("error").jsonPrimitive.content))
            }
            val expected = AttestationSignal.valueOf(entry.getValue("signal").jsonPrimitive.content.uppercase())
            assertEquals(expected, attestationSignalOf(result), name)
        }
    }
}
