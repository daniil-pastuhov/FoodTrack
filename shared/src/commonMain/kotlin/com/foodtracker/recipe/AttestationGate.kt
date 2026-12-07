package com.foodtracker.recipe

/** App Check refusals in a row that hide the paid route ([AttestationGate]). */
const val ATTESTATION_REFUSALS_TO_HIDE = 3

/** While hidden, the quiet re-check is sent at most this often ([AttestationGate.recheckDue]). */
const val ATTESTATION_RECHECK_MILLIS = 10 * 60 * 1000L

/**
 * Whether App Check lets this install use the paid route, as this run has found (one rule on both
 * platforms; iOS `AttestationGate` in `Recipe/AttestationGate.swift`; both checked against
 * `shared/src/androidHostTest/fixtures/attestation_gate.json`).
 *
 * A single refusal is usually a token that couldn't be had for that one call, so the route stays
 * and Try again really can try again; the [ATTESTATION_REFUSALS_TO_HIDE]th refusal in a row hides
 * it, and any reply the server sends past App Check (a business error included) counts the
 * refusals from zero again. Hidden is temporary: the app re-checks quietly, at most every
 * [ATTESTATION_RECHECK_MILLIS] (counted from the refusal that hid it or the last re-check), and a
 * reply past App Check brings the route back. Kept in memory only: a relaunch starts clean.
 */
data class AttestationGate(
    /** App Check refusals since the last reply past App Check. */
    val refusals: Int = 0,
    val hidden: Boolean = false,
    /** When the route was hidden, or last re-checked while hidden. */
    val checkedAtMillis: Long? = null
) {
    /** A call refused by App Check (or sent without a token because none could be had). */
    fun refused(nowMillis: Long): AttestationGate {
        val count = refusals + 1
        return when {
            // Already hidden: a failed re-check; the next one waits from now.
            hidden -> copy(refusals = count, checkedAtMillis = nowMillis)
            count >= ATTESTATION_REFUSALS_TO_HIDE -> AttestationGate(count, hidden = true, checkedAtMillis = nowMillis)
            else -> copy(refusals = count)
        }
    }

    /** A reply from past App Check: the route is (back) on screen, nothing counted. */
    fun accepted(): AttestationGate = AttestationGate()

    /** Whether a quiet re-check may be sent now. */
    fun recheckDue(nowMillis: Long): Boolean =
        hidden && (checkedAtMillis == null || nowMillis - checkedAtMillis >= ATTESTATION_RECHECK_MILLIS)

    /** A quiet re-check was sent: the next waits from now, whatever comes of this one. */
    fun rechecking(nowMillis: Long): AttestationGate = if (hidden) copy(checkedAtMillis = nowMillis) else this
}

/** What a call's result says about App Check: [ServerError.UNAUTHENTICATED] is a refusal; a reply, or
 *  an error the server itself gave past App Check (any `details.reason`, one this app doesn't know
 *  yet included), is acceptance; a replayed token and anything the client worked out (offline, busy
 *  servers, a missing callable, `internal` or an unreadable reply) say nothing. The cases are the
 *  `signals` section of attestation_gate.json, which iOS runs too. */
enum class AttestationSignal { REFUSED, ACCEPTED, NONE }

/** [ServerError.NO_USER] ("Sign-in required") is acceptance: the server checks App Check first. */
fun attestationSignalOf(result: ServerResult<*>): AttestationSignal = when (result) {
    is ServerResult.Ok -> AttestationSignal.ACCEPTED
    is ServerResult.Err -> when (result.error) {
        ServerError.UNAUTHENTICATED -> AttestationSignal.REFUSED
        ServerError.OFFLINE, ServerError.OVERLOADED, ServerError.CALLABLE_MISSING, ServerError.APP_CHECK_REPLAYED,
        ServerError.INTERNAL -> AttestationSignal.NONE
        else -> AttestationSignal.ACCEPTED
    }
}

/** [inner], with every callable's result handed to [note] as it comes back ([attestationSignalOf]).
 *  [RecipeBackend.attest] is passed through: the purchase says what it found itself. */
internal class AttestationObservingBackend(
    private val inner: RecipeBackend,
    private val note: (AttestationSignal) -> Unit
) : RecipeBackend {
    private fun <T> ServerResult<T>.noted(): ServerResult<T> = also { note(attestationSignalOf(it)) }

    override val isAvailable: Boolean get() = inner.isAvailable
    override suspend fun attest(): Attestation = inner.attest()
    override suspend fun generate(request: GenerateRequest) = inner.generate(request).noted()
    override suspend fun getGeneration(requestId: String) = inner.getGeneration(requestId).noted()
    override suspend fun verifyPurchase(purchaseToken: String) = inner.verifyPurchase(purchaseToken).noted()
    override suspend fun getBalance() = inner.getBalance().noted()
    override suspend fun getTasteQuiz(language: String) = inner.getTasteQuiz(language).noted()
    override suspend fun getWelcomeOffer() = inner.getWelcomeOffer().noted()
    override suspend fun getWelcomeTerms() = inner.getWelcomeTerms().noted()
    override suspend fun importRecipe(request: ImportRequest) = inner.importRecipe(request).noted()
    override suspend fun claimWelcome() = inner.claimWelcome().noted()
    override suspend fun deleteAccount() = inner.deleteAccount().noted()
    override suspend fun reportRecipe(report: RecipeReport) = inner.reportRecipe(report).noted()
}
