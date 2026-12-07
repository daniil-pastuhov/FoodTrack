package com.foodtracker.android.camera

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class MlKitModelsTest {

    /** Answers [checks] in turn (the last one repeats) and runs [installs] in turn. */
    private class FakeSource(
        private val checks: List<ModelCheck>,
        private val installs: List<suspend (() -> Unit) -> Boolean> = emptyList()
    ) : ModelSource {
        var checked = 0
        var installed = 0

        override suspend fun check(): ModelCheck = checks[minOf(checked++, checks.lastIndex)]

        override suspend fun install(onUpdate: () -> Unit): Boolean = installs[installed++](onUpdate)
    }

    private suspend fun run(source: ModelSource): Pair<ModelReadiness, List<ModelReadiness>> {
        val seen = mutableListOf<ModelReadiness>()
        return prepareModel(source) { seen += it } to seen
    }

    @Test
    fun availableModelIsReadyWithoutAnInstall() = runTest {
        val source = FakeSource(listOf(ModelCheck.Available))
        val (result, seen) = run(source)
        assertEquals(ModelReadiness.Ready, result)
        assertEquals(listOf(ModelReadiness.Checking, ModelReadiness.Ready), seen)
        assertEquals(0, source.installed)
    }

    @Test
    fun missingModelIsInstalledThenReady() = runTest {
        val source = FakeSource(
            listOf(ModelCheck.Missing, ModelCheck.Available),
            listOf({ update -> update(); delay(5_000); true })
        )
        val (result, seen) = run(source)
        assertEquals(ModelReadiness.Ready, result)
        assertEquals(listOf(ModelReadiness.Checking, ModelReadiness.Preparing, ModelReadiness.Ready), seen)
    }

    @Test
    fun playServicesProblemFailsAtOnce() = runTest {
        for (failure in listOf(ModelFailure.NO_PLAY_SERVICES, ModelFailure.PLAY_SERVICES_OUTDATED, ModelFailure.PLAY_SERVICES_DISABLED)) {
            val source = FakeSource(listOf(ModelCheck.PlayServicesProblem(failure)))
            val (result, _) = run(source)
            assertEquals(ModelReadiness.Failed(failure), result)
            assertEquals(0, source.installed)
        }
    }

    @Test
    fun failsOnlyAfterEveryAttempt() = runTest {
        val source = FakeSource(
            listOf(ModelCheck.Missing),
            List(ModelPreparation.ATTEMPTS) { { _ -> false } }
        )
        val (result, seen) = run(source)
        assertEquals(ModelReadiness.Failed(ModelFailure.NOT_DOWNLOADED), result)
        assertEquals(ModelPreparation.ATTEMPTS, source.installed)
        assertEquals(ModelReadiness.Preparing, seen[seen.lastIndex - 1])
        // Waited between the tries, not after the last.
        assertEquals(ModelPreparation.RETRY_DELAYS_MILLIS.sum(), currentTime)
    }

    @Test
    fun secondAttemptCanSucceed() = runTest {
        val source = FakeSource(
            listOf(ModelCheck.Missing, ModelCheck.Missing, ModelCheck.Available),
            listOf({ _ -> false }, { _ -> true })
        )
        assertEquals(ModelReadiness.Ready, run(source).first)
        assertEquals(2, source.installed)
    }

    @Test
    fun quietInstallIsGivenUp() = runTest {
        val source = FakeSource(
            listOf(ModelCheck.Missing),
            List(ModelPreparation.ATTEMPTS) { { _ -> awaitCancellation() } }
        )
        assertEquals(ModelReadiness.Failed(ModelFailure.NOT_DOWNLOADED), run(source).first)
        assertEquals(
            ModelPreparation.QUIET_MILLIS * ModelPreparation.ATTEMPTS + ModelPreparation.RETRY_DELAYS_MILLIS.sum(),
            currentTime
        )
    }

    @Test
    fun installThatKeepsReportingIsNotCutShort() = runTest {
        val source = FakeSource(
            listOf(ModelCheck.Missing, ModelCheck.Available),
            listOf({ update ->
                // Longer than the quiet limit in all, but never quiet that long.
                repeat(4) {
                    delay(ModelPreparation.QUIET_MILLIS / 2)
                    update()
                }
                true
            })
        )
        assertEquals(ModelReadiness.Ready, run(source).first)
        assertEquals(1, source.installed)
    }

    @Test
    fun completedInstallStillMissingCountsAsAFailedTry() = runTest {
        val source = FakeSource(
            listOf(ModelCheck.Missing, ModelCheck.Missing, ModelCheck.Available),
            listOf({ _ -> true }, { _ -> true })
        )
        assertEquals(ModelReadiness.Ready, run(source).first)
        assertEquals(1, source.installed)
    }
}
