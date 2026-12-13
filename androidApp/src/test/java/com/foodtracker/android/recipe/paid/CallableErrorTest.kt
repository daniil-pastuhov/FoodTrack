package com.foodtracker.android.recipe.paid

import com.foodtracker.recipe.BalanceReply
import com.foodtracker.recipe.DeleteReply
import com.foodtracker.recipe.MergeReply
import com.foodtracker.recipe.appleLinkLeftBehind
import com.foodtracker.recipe.RecipeCosts
import com.foodtracker.recipe.ServerError
import com.foodtracker.recipe.ServerResult
import com.foodtracker.recipe.WelcomeStatus
import com.google.firebase.functions.FirebaseFunctionsException.Code
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/** How a callable's failure becomes the contract's error, which decides whether a held request
 *  id is kept and whether the paid route hides (functions/CONTRACT.md, Errors). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CallableErrorTest {

    private fun error(code: Code, reason: String? = null, cause: Throwable? = null): ServerError =
        serverErrorOf(code, reason, cause)

    @Test
    fun reasonsAreReadFromTheDetails() {
        assertEquals(ServerError.INSUFFICIENT_CREDITS, error(Code.FAILED_PRECONDITION, "INSUFFICIENT_CREDITS"))
        assertEquals(ServerError.BUSY, error(Code.FAILED_PRECONDITION, "BUSY"))
        assertEquals(ServerError.ACCOUNT_CLOSED, error(Code.FAILED_PRECONDITION, "ACCOUNT_CLOSED"))
        assertEquals(ServerError.RECENT_SIGN_IN_REQUIRED, error(Code.FAILED_PRECONDITION, "RECENT_SIGN_IN_REQUIRED"))
        assertEquals(ServerError.MERGE_NOT_ALLOWED, error(Code.PERMISSION_DENIED, "MERGE_NOT_ALLOWED"))
        assertEquals(ServerError.RATE_LIMITED, error(Code.RESOURCE_EXHAUSTED, "RATE_LIMITED"))
        assertEquals(ServerError.DAILY_CAP, error(Code.RESOURCE_EXHAUSTED, "DAILY_CAP"))
        assertEquals(ServerError.INVALID_REQUEST, error(Code.INVALID_ARGUMENT, "INVALID_REQUEST"))
        // "Describe what you want": the words refused, not the request (functions/CONTRACT.md "Wish").
        assertEquals(ServerError.WISH_REFUSED, error(Code.INVALID_ARGUMENT, "WISH_REFUSED"))
    }

    @Test
    fun onlyTheKillSwitchReasonMeansPaused() {
        assertEquals(ServerError.GENERATION_DISABLED, error(Code.UNAVAILABLE, "GENERATION_DISABLED"))
        assertEquals(ServerError.OFFLINE, error(Code.UNAVAILABLE), "a plain unavailable is a lost connection")
    }

    @Test
    fun aDroppedConnectionIsOfflineAndAServerBugIsInternal() {
        assertEquals(ServerError.OFFLINE, error(Code.INTERNAL, cause = IOException("reset")))
        assertEquals(ServerError.OFFLINE, error(Code.DEADLINE_EXCEEDED))
        assertEquals(ServerError.INTERNAL, error(Code.INTERNAL))
        assertEquals(ServerError.INTERNAL, error(Code.UNKNOWN))
    }

    @Test
    fun aReasonAddedOnTheServerLaterIsUnknownNotABug() {
        assertEquals(ServerError.UNKNOWN, error(Code.UNKNOWN, "SOMETHING_NEW"))
        assertEquals(ServerError.UNKNOWN, error(Code.RESOURCE_EXHAUSTED, "TOO_MANY_FAILURES_TODAY"))
        assertEquals(ServerError.UNKNOWN, error(Code.FAILED_PRECONDITION, "CONTENT_REFUND_LIMIT"))
    }

    /** The `signals` of shared/src/androidHostTest/fixtures/attestation_gate.json (iOS runs them in
     *  iosApp/RecipeConfigCheck): each callable failure reads as the table's error, whose App Check
     *  signal shared's AttestationGateFixtureTest checks. */
    @Test
    fun callableFailuresReadAsTheAttestationTableSays() {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var fixture: File? = null
        while (dir != null && fixture == null) {
            fixture = File(dir, "shared/src/androidHostTest/fixtures/attestation_gate.json").takeIf { it.isFile }
            dir = dir.parentFile
        }
        val signals = Json.parseToJsonElement((fixture ?: throw AssertionError("attestation_gate.json not found")).readText())
            .jsonObject.getValue("signals").jsonArray.map { it.jsonObject }
        for (entry in signals) {
            val code = entry["code"]?.jsonPrimitive?.content ?: continue
            val expected = ServerError.valueOf(entry.getValue("error").jsonPrimitive.content)
            val read = serverErrorOf(
                Code.valueOf(code.uppercase().replace('-', '_')),
                entry["reason"]?.jsonPrimitive?.content,
                null,
                entry["message"]?.jsonPrimitive?.content
            )
            assertEquals(entry.getValue("name").jsonPrimitive.content, expected, read)
        }
    }

    @Test
    fun getBalanceRepliesCarryTheCostsWhenThereAreAny() {
        val withCosts = JsonObject(
            mapOf(
                "balance" to JsonPrimitive(12),
                "costs" to JsonObject(mapOf("recipe" to JsonPrimitive(1), "menu2" to JsonPrimitive(4), "menu3" to JsonPrimitive(5)))
            )
        )
        assertEquals(BalanceReply(12, RecipeCosts(1, 4, 5)), balanceReplyOf(withCosts), "with costs")
        assertEquals(BalanceReply(3, null), balanceReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(3)))), "an older server")
        assertEquals(null, balanceReplyOf(JsonObject(mapOf("costs" to JsonNull))), "no balance is no reply")
    }

    @Test
    fun balanceAndMergeRepliesCarryTheCapabilities() {
        val reply = JsonObject(
            mapOf(
                "balance" to JsonPrimitive(4),
                "acceptsOptionalIngredients" to JsonPrimitive(true),
                "acceptsMultiChoiceConfig" to JsonPrimitive(true),
                "acceptsDanish" to JsonPrimitive(true)
            )
        )
        assertEquals(true, balanceReplyOf(reply)?.acceptsMultiChoice, "getBalance")
        assertEquals(true, balanceReplyOf(reply)?.acceptsOptional, "getBalance, optional items")
        assertEquals(true, mergeReplyOf(reply)?.acceptsMultiChoice, "mergeBalance")
        assertEquals(true, balanceReplyOf(reply)?.acceptsDanish, "getBalance, Danish")
        assertEquals(true, mergeReplyOf(reply)?.acceptsDanish, "mergeBalance, Danish")
        assertEquals(false, balanceReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(4))))?.acceptsDanish, "a server from before Danish")
        assertEquals(false, balanceReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(4))))?.acceptsMultiChoice, "a server from before it")
        assertEquals(false, balanceReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(4), "acceptsMultiChoiceConfig" to JsonPrimitive("true"))))?.acceptsMultiChoice, "only a JSON true")
    }

    @Test
    fun onlyATestersBalanceSaysItMaySearchTheGroceryCatalog() {
        val balance = { extra: Map<String, kotlinx.serialization.json.JsonElement> ->
            balanceReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(4)) + extra))
        }
        assertEquals(true, balance(mapOf("acceptsGroceryCatalog" to JsonPrimitive(true)))?.acceptsGroceryCatalog, "a tester")
        assertEquals(false, balance(emptyMap())?.acceptsGroceryCatalog, "everyone else")
        assertEquals(false, balance(mapOf("acceptsGroceryCatalog" to JsonPrimitive("true")))?.acceptsGroceryCatalog, "only a JSON true")
    }

    @Test
    fun aTestersBalanceNamesTheGroceryChainsInOrder() {
        val balance = { extra: Map<String, kotlinx.serialization.json.JsonElement> ->
            balanceReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(4)) + extra))
        }
        val chains = kotlinx.serialization.json.JsonArray(listOf("MENY_NO", "SPAR_NO", "ODA_NO").map { JsonPrimitive(it) })
        assertEquals(listOf("MENY_NO", "SPAR_NO", "ODA_NO"), balance(mapOf("acceptsGroceryCatalog" to JsonPrimitive(true), "groceryChains" to chains))?.groceryChains, "a tester")
        assertEquals(null, balance(emptyMap())?.groceryChains, "everyone else")
        assertEquals(emptyList<String>(), balance(mapOf("groceryChains" to kotlinx.serialization.json.JsonArray(emptyList())))?.groceryChains, "an empty list prices nothing")
        assertEquals(null, balance(mapOf("groceryChains" to JsonPrimitive("MENY_NO")))?.groceryChains, "not a list")
        val messy = kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("ODA_NO"), JsonPrimitive(3), JsonPrimitive(" "), JsonPrimitive("ODA_NO"), JsonPrimitive("KIWI")))
        assertEquals(listOf("ODA_NO", "KIWI"), balance(mapOf("groceryChains" to messy))?.groceryChains, "only strings, each once")
    }

    @Test
    fun balanceMergeAndGenerateRepliesSayWhetherTheServerReadsTaste() {
        val reply = JsonObject(mapOf("balance" to JsonPrimitive(4), "acceptsTaste" to JsonPrimitive(true)))
        assertEquals(true, balanceReplyOf(reply)?.acceptsTaste, "getBalance")
        assertEquals(true, mergeReplyOf(reply)?.acceptsTaste, "mergeBalance")
        val generate = com.foodtracker.recipe.RecipeJson.decodeFromString(
            com.foodtracker.recipe.GenerateReply.serializer(),
            JsonObject(reply + ("status" to JsonPrimitive("DONE"))).toString()
        )
        assertEquals(true, com.foodtracker.recipe.acceptsTasteOf(generate.acceptsTaste), "generateRecipe")
        val old = JsonObject(mapOf("balance" to JsonPrimitive(4)))
        assertEquals(false, balanceReplyOf(old)?.acceptsTaste, "a server from before taste profiles")
        assertEquals(false, balanceReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(4), "acceptsTaste" to JsonPrimitive("true"))))?.acceptsTaste, "only a JSON true")
    }

    @Test
    fun balanceAndMergeRepliesCarryMenuSetsAndTheirPrices() {
        val reply = JsonObject(
            mapOf(
                "balance" to JsonPrimitive(4),
                "acceptsMenuDays" to JsonPrimitive(true),
                "costs" to JsonObject(
                    mapOf(
                        "recipe" to JsonPrimitive(1),
                        "menu2" to JsonPrimitive(4),
                        "menu3" to JsonPrimitive(5),
                        "menuSets" to JsonObject(
                            mapOf(
                                "1" to JsonObject(mapOf("1" to JsonPrimitive(1), "2" to JsonPrimitive(2), "3" to JsonPrimitive(3))),
                                "4" to JsonObject(mapOf("3" to JsonPrimitive(6)))
                            )
                        )
                    )
                )
            )
        )
        val balance = balanceReplyOf(reply)!!
        assertEquals(true, balance.acceptsMenuDays)
        assertEquals(1, balance.costs?.menuSet(1, 1))
        assertEquals(6, balance.costs?.menuSet(4, 3))
        assertEquals(true, mergeReplyOf(reply)?.acceptsMenuDays, "mergeBalance")
        assertEquals(false, balanceReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(4))))?.acceptsMenuDays, "a server from before menu sets")
    }

    @Test
    fun onlyAConnectionFailureLeavesAttestationUnknown() {
        assertEquals(true, RuntimeException("wrapped", IOException("reset")).isConnectionFailure(), "an I/O cause")
        assertEquals(false, RuntimeException("App attestation failed: 403").isConnectionFailure(), "a refusal")
    }

    private class IntegrityServiceException(message: String) : Exception(message)

    @Test
    fun onlyARealRefusalHidesThePaidRoute() {
        assertEquals(true, RuntimeException("Error returned from API. code: 403 body: App attestation failed.").isAttestationRefusal(), "the exchange refused it")
        assertEquals(false, RuntimeException("wrapped", IntegrityServiceException("-12: TOO_MANY_REQUESTS 403")).isAttestationRefusal(), "a passing Play Integrity error")
        assertEquals(false, RuntimeException("wrapped", IOException("403 reset")).isAttestationRefusal(), "a lost connection")
        assertEquals(false, RuntimeException("Something else went wrong").isAttestationRefusal(), "unknown isn't a refusal")
    }

    private class FakeProfile(var name: String?, var photo: String?, val fails: Boolean = false) : NamedProfile {
        var clears = 0
        override val hasNameOrPhoto: Boolean get() = name != null || photo != null
        override suspend fun clearNameAndPhoto() {
            clears++
            if (fails) throw IllegalStateException("network")
            name = null
            photo = null
        }
    }

    @Test
    fun aSignInsNameAndPhotoAreCleared() = kotlinx.coroutines.runBlocking {
        val google = FakeProfile("A Person", "https://example.invalid/p.jpg")
        assertEquals(true, dropNameAndPhoto(google), "cleared")
        assertEquals(null, google.name, "no name kept")
        assertEquals(null, google.photo, "no photo kept")

        val nameOnly = FakeProfile("A Person", null)
        dropNameAndPhoto(nameOnly)
        assertEquals(null, nameOnly.name, "a name without a photo too")

        val clean = FakeProfile(null, null)
        dropNameAndPhoto(clean)
        assertEquals(0, clean.clears, "nothing to clear, no call")

        val failing = FakeProfile("A Person", null, fails = true)
        assertEquals(false, dropNameAndPhoto(failing), "a failure doesn't break sign-in")
    }

    @Test
    fun getBalanceRepliesCarryTheBlock() {
        val blocked = JsonObject(mapOf("balance" to JsonPrimitive(4), "purchasesBlocked" to JsonPrimitive(true)))
        assertEquals(true, balanceReplyOf(blocked)?.purchasesBlocked, "blocked")
        assertEquals(false, balanceReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(4))))?.purchasesBlocked, "absent")
    }

    @Test
    fun noUserOrNoAppCheckTokenIsUnauthenticated() {
        assertEquals(ServerError.UNAUTHENTICATED, error(Code.UNAUTHENTICATED))
        // firebase-functions' own refusal of App Check (or of an ID token): not told apart.
        assertEquals(ServerError.UNAUTHENTICATED, serverErrorOf(Code.UNAUTHENTICATED, null, null, "Unauthenticated"))
    }

    @Test
    fun ourSignInRequiredIsNotAnAppCheckRefusal() {
        // functions/src/index.ts callerOf: thrown after App Check has passed.
        assertEquals(ServerError.NO_USER, serverErrorOf(Code.UNAUTHENTICATED, null, null, "Sign-in required"))
        assertEquals(ServerError.APP_CHECK_REPLAYED, serverErrorOf(Code.UNAUTHENTICATED, "APP_CHECK_REPLAYED", null, "App Check token already used"))
    }

    @Test
    fun theFinalContractsReasonsAreRead() {
        assertEquals(ServerError.APP_CHECK_REPLAYED, error(Code.UNAUTHENTICATED, "APP_CHECK_REPLAYED"))
        assertEquals(ServerError.UNAUTHENTICATED, error(Code.UNAUTHENTICATED, "SOMETHING_ELSE"), "only a replay is not a refusal")
        assertEquals(ServerError.USER_DAILY_LIMIT, error(Code.RESOURCE_EXHAUSTED, "USER_DAILY_LIMIT"))
        assertEquals(ServerError.INFRA_FAILURE_LIMIT, error(Code.RESOURCE_EXHAUSTED, "INFRA_FAILURE_LIMIT"))
        assertEquals(ServerError.REQUEST_ID_REUSED, error(Code.FAILED_PRECONDITION, "REQUEST_ID_REUSED"))
    }

    @Test
    fun aMissingCallableIsToldApartFromAnUnknownRequest() {
        assertEquals(ServerError.UNKNOWN_REQUEST, error(Code.NOT_FOUND, "UNKNOWN_REQUEST"))
        assertEquals(ServerError.CALLABLE_MISSING, error(Code.NOT_FOUND), "an older server without getGeneration")
        assertEquals(ServerError.CALLABLE_MISSING, error(Code.UNIMPLEMENTED))
        assertEquals(ServerError.CALLABLE_MISSING, error(Code.NOT_FOUND, ""), "an empty reason is no reason")
        assertEquals(ServerError.UNKNOWN, error(Code.NOT_FOUND, "CALLABLE_MISSING"), "the client's own name isn't a reason")
    }

    @Test
    fun thePurchaseAccountIdIsAVersion5UuidOfTheUid() {
        assertEquals("6f2b3c1e-8d4a-4b7e-9c35-2a1f0e7d5b48", PURCHASE_ACCOUNT_NAMESPACE, "the namespace iOS and the server use")
        // Python: uuid.uuid5(uuid.UUID("6f2b3c1e-8d4a-4b7e-9c35-2a1f0e7d5b48"), "test-uid")
        assertEquals("8e3ec052-71cd-54df-a198-9e3f69fbc9d9", purchaseAccountId("test-uid"), "matches RFC 4122 UUIDv5")
        assertEquals("1e7c2566-647e-5044-9bbb-85fedc8b3c81", purchaseAccountId("abc123"), "a second uid")
        // functions/CONTRACT.md's worked example, asserted in functions/test/hardening.test.ts.
        assertEquals("e0612f8d-d882-5109-b5f4-6e979f3b69ce", purchaseAccountId("test-uid-123"), "the contract's example")
        assertEquals(purchaseAccountId("abc123"), purchaseAccountId("abc123"), "deterministic")
        assertEquals(false, purchaseAccountId("abc124") == purchaseAccountId("abc123"), "per user")
    }

    @Test
    fun aReplayedTokenIsAskedAgainOnceWithAFreshOne() = kotlinx.coroutines.runBlocking {
        var calls = 0
        val ok = retryingReplayedAppCheck {
            calls++
            if (calls == 1) ServerResult.Err(ServerError.APP_CHECK_REPLAYED) else ServerResult.Ok(JsonNull)
        }
        assertEquals(ServerResult.Ok(JsonNull), ok, "the second call's answer")
        assertEquals(2, calls, "asked twice")

        calls = 0
        val twice = retryingReplayedAppCheck {
            calls++
            ServerResult.Err(ServerError.APP_CHECK_REPLAYED)
        }
        assertEquals(ServerResult.Err(ServerError.APP_CHECK_REPLAYED), twice, "not a loop")
        assertEquals(2, calls, "only once more")

        calls = 0
        retryingReplayedAppCheck {
            calls++
            ServerResult.Err(ServerError.UNAUTHENTICATED)
        }
        assertEquals(1, calls, "other refusals aren't asked again")
    }

    @Test
    fun resourceExhaustedWithoutAReasonIsABusyServerNotABug() {
        assertEquals(ServerError.OVERLOADED, error(Code.RESOURCE_EXHAUSTED))
        assertEquals(ServerError.RATE_LIMITED, error(Code.RESOURCE_EXHAUSTED, "RATE_LIMITED"))
        assertEquals(ServerError.UNKNOWN, error(Code.RESOURCE_EXHAUSTED, "OVERLOADED"), "the client's own name isn't a reason")
    }

    @Test
    fun thePurchaseRefusalsAreRead() {
        assertEquals(ServerError.STORE_MISMATCH, error(Code.PERMISSION_DENIED, "STORE_MISMATCH"))
        assertEquals(ServerError.PURCHASE_ACCOUNT_MISMATCH, error(Code.FAILED_PRECONDITION, "PURCHASE_ACCOUNT_MISMATCH"))
    }

    @Test
    fun exactlyTheConsumingCallablesUseLimitedUseTokens() {
        for (name in listOf("generateRecipe", "verifyPurchase", "mergeBalance", "deleteAccount", "claimWelcome")) {
            assertEquals(true, usesLimitedUseToken(name), name)
        }
        // getWelcomeOffer is asked before any account exists, with an ordinary token.
        for (name in listOf("getGeneration", "getBalance", "getTasteQuiz", "getWelcomeOffer")) {
            assertEquals(false, usesLimitedUseToken(name), name)
        }
    }

    @Test
    fun balanceAndMergeRepliesCarryTheFreeRecipes() {
        val reply = JsonObject(mapOf("balance" to JsonPrimitive(0), "acceptsWelcome" to JsonPrimitive(true), "welcomeRecipes" to JsonPrimitive(3)))
        assertEquals(true, balanceReplyOf(reply)?.acceptsWelcome)
        assertEquals(3, balanceReplyOf(reply)?.welcomeRecipes)
        assertEquals(3, mergeReplyOf(reply)?.welcomeRecipes)
        val older = balanceReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(0))))
        assertEquals(false, older?.acceptsWelcome)
        assertEquals(null, older?.welcomeRecipes)
    }

    @Test
    fun claimRepliesCarryTheStatusTheGrantAndTheBalance() {
        val granted = welcomeClaimReplyOf(
            JsonObject(
                mapOf(
                    "status" to JsonPrimitive("GRANTED"),
                    "granted" to JsonPrimitive(3),
                    "balance" to JsonPrimitive(3),
                    "acceptsWelcome" to JsonPrimitive(true),
                    "welcomeRecipes" to JsonPrimitive(3)
                )
            )
        )
        assertEquals(WelcomeStatus.GRANTED, granted?.status)
        assertEquals(3, granted?.granted)
        assertEquals(3, granted?.balance?.balance)
        // `granted` counts only with GRANTED.
        val already = welcomeClaimReplyOf(JsonObject(mapOf("status" to JsonPrimitive("ALREADY"), "granted" to JsonPrimitive(3), "balance" to JsonPrimitive(7))))
        assertEquals(WelcomeStatus.ALREADY, already?.status)
        assertEquals(0, already?.granted)
        assertEquals(7, already?.balance?.balance)
        // Without a status or a balance it can't be read: treated as a claim not reached.
        assertEquals(null, welcomeClaimReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(3)))))
        assertEquals(null, welcomeClaimReplyOf(JsonObject(mapOf("status" to JsonPrimitive("OFF")))))
        assertEquals(null, welcomeClaimReplyOf(JsonObject(mapOf("status" to JsonPrimitive("MAYBE"), "balance" to JsonPrimitive(3)))))
    }

    @Test
    fun signInRequiredIsTheClaimsOwnRefusal() {
        assertEquals(ServerError.SIGN_IN_REQUIRED, error(Code.FAILED_PRECONDITION, "SIGN_IN_REQUIRED"))
        // An older server without the callable: no free recipes, read as 0.
        assertEquals(ServerError.CALLABLE_MISSING, error(Code.NOT_FOUND))
    }

    @Test
    fun mergeRepliesCarryWhatMovedTheCostsAndTheBlock() {
        val debt = JsonObject(
            mapOf(
                "balance" to JsonPrimitive(35),
                "moved" to JsonPrimitive(-3),
                "costs" to JsonObject(mapOf("recipe" to JsonPrimitive(1), "menu2" to JsonPrimitive(3), "menu3" to JsonPrimitive(4))),
                "purchasesBlocked" to JsonPrimitive(true)
            )
        )
        assertEquals(MergeReply(35, -3, RecipeCosts(1, 3, 4), true), mergeReplyOf(debt), "a debt")
        assertEquals(MergeReply(12, 0, null, false), mergeReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(12)))), "nothing else")
        assertEquals(null, mergeReplyOf(JsonObject(mapOf("moved" to JsonPrimitive(3)))), "no balance")
        assertEquals(null, mergeReplyOf(JsonObject(mapOf("balance" to JsonPrimitive("12")))), "a balance as text isn't the contract's")
        assertEquals(
            MergeReply(12, 0, null, false),
            mergeReplyOf(JsonObject(mapOf("balance" to JsonPrimitive(12), "moved" to JsonPrimitive("3")))),
            "a moved as text is read as nothing moved"
        )
    }

    @Test
    fun deleteRepliesReadAppleLinkRemovedOnlyWhenItIsABoolean() {
        fun reply(vararg fields: Pair<String, kotlinx.serialization.json.JsonElement>) =
            deleteReplyOf(JsonObject(mapOf("deleted" to JsonPrimitive(true), "balance" to JsonPrimitive(0), *fields)))
        assertEquals(DeleteReply(appleLinkRemoved = false), reply("appleLinkRemoved" to JsonPrimitive(false)))
        assertEquals(DeleteReply(appleLinkRemoved = true), reply("appleLinkRemoved" to JsonPrimitive(true)))
        assertEquals(DeleteReply(), reply(), "no Apple on the account: absent")
        assertEquals(DeleteReply(), reply("appleLinkRemoved" to JsonPrimitive("false")), "text isn't the contract's")
        assertEquals(DeleteReply(), reply("appleLinkRemoved" to JsonNull))
        assertEquals(DeleteReply(), deleteReplyOf(JsonNull), "an answer that isn't an object")
        assertEquals(false, appleLinkLeftBehind(reply("appleLinkRemoved" to JsonPrimitive("false"))))
        assertEquals(true, appleLinkLeftBehind(reply("appleLinkRemoved" to JsonPrimitive(false))))
    }

    @Test
    fun allergenConsentRequiredIsReadFromTheServer() {
        assertEquals(ServerError.ALLERGEN_CONSENT_REQUIRED, serverErrorOf(Code.FAILED_PRECONDITION, "ALLERGEN_CONSENT_REQUIRED", null))
    }

    @Test
    fun callableDataKeepsNullsAndIntegers() {
        val data = JsonObject(mapOf("a" to JsonNull, "b" to JsonPrimitive(3), "c" to JsonPrimitive("x"), "d" to JsonPrimitive(true)))
            .toCallableData() as Map<*, *>
        assertEquals(true, data.containsKey("a"))
        assertEquals(null, data["a"])
        assertEquals(3, data["b"])
        assertEquals("x", data["c"])
        assertEquals(true, data["d"])
        assertEquals(JsonPrimitive(9L), 9.0.toJsonElement())
        assertEquals(JsonPrimitive(1.5), 1.5.toJsonElement())
    }

    /** Each capability on its own (the others absent or false), so a reply parser that reads one
     *  flag from another's field fails; and only a JSON true counts. */
    @Test
    fun eachCapabilityIsReadFromItsOwnField() {
        val fields = listOf("acceptsOptionalIngredients", "acceptsMultiChoiceConfig", "acceptsDanish")
        for (on in fields) {
            val reply = JsonObject(mapOf("balance" to JsonPrimitive(4)) + fields.associateWith { JsonPrimitive(it == on) })
            val expected = Triple(on == fields[0], on == fields[1], on == fields[2])
            val balance = balanceReplyOf(reply)!!
            assertEquals(expected, Triple(balance.acceptsOptional, balance.acceptsMultiChoice, balance.acceptsDanish), "getBalance, only $on")
            val merge = mergeReplyOf(reply)!!
            assertEquals(expected, Triple(merge.acceptsOptional, merge.acceptsMultiChoice, merge.acceptsDanish), "mergeBalance, only $on")
            val generate = com.foodtracker.recipe.RecipeJson.decodeFromString(
                com.foodtracker.recipe.GenerateReply.serializer(),
                JsonObject(reply + ("status" to JsonPrimitive("DONE"))).toString()
            )
            assertEquals(
                expected,
                Triple(com.foodtracker.recipe.acceptsOptionalIngredientsOf(generate.acceptsOptionalIngredients), com.foodtracker.recipe.acceptsMultiChoiceConfigOf(generate.acceptsMultiChoiceConfig), com.foodtracker.recipe.acceptsDanishOf(generate.acceptsDanish)),
                "generateRecipe, only $on"
            )
            val verify = com.foodtracker.recipe.RecipeJson.decodeFromString(
                com.foodtracker.recipe.VerifyReply.serializer(),
                JsonObject(reply + ("status" to JsonPrimitive("GRANTED"))).toString()
            )
            assertEquals(
                expected,
                Triple(com.foodtracker.recipe.acceptsOptionalIngredientsOf(verify.acceptsOptionalIngredients), com.foodtracker.recipe.acceptsMultiChoiceConfigOf(verify.acceptsMultiChoiceConfig), com.foodtracker.recipe.acceptsDanishOf(verify.acceptsDanish)),
                "verifyPurchase, only $on"
            )
        }
        // Not a JSON true: a string, a number, null or absent.
        for (value in listOf(JsonPrimitive("true"), JsonPrimitive(1), JsonNull, null)) {
            val reply = JsonObject(mapOf("balance" to JsonPrimitive(4)) + if (value == null) emptyMap() else fields.associateWith { value })
            val balance = balanceReplyOf(reply)!!
            assertEquals(Triple(false, false, false), Triple(balance.acceptsOptional, balance.acceptsMultiChoice, balance.acceptsDanish), "getBalance, $value")
            val merge = mergeReplyOf(reply)!!
            assertEquals(Triple(false, false, false), Triple(merge.acceptsOptional, merge.acceptsMultiChoice, merge.acceptsDanish), "mergeBalance, $value")
        }
    }

    private fun assertEquals(expected: Any?, actual: Any?, message: String) = org.junit.Assert.assertEquals(message, expected, actual)
}
