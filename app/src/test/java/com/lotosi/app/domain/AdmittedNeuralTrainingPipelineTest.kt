package com.lotosi.app.domain

import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.PrimarySource
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.time.Instant

class AdmittedNeuralTrainingPipelineTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val identity = DrawIdentity(
        "MEGA_6_45", "mega-2026-12-02",
        Instant.parse("2026-12-02T11:00:00Z"), "EVENING"
    )
    private val raw = "training source bytes".toByteArray()
    private val digest = MessageDigest.getInstance("SHA-256").digest(raw)
        .joinToString("") { "%02x".format(it) }
    private val payload = LotteryResultPayload.NumberDraw(
        "MEGA_6_45", listOf("1", "2", "3", "4", "5", "6")
    )

    private fun observation(source: PrimarySource) = SourceObservation(
        source, identity, "1,2,3,4,5,6",
        Instant.parse("2026-12-02T11:30:00Z"), "fixture-v1", digest
    )

    private class RecordingExecutor : NeuralTrainingExecutor {
        var calls = 0
        override fun execute(command: NeuralTrainingCommand): NeuralTrainingExecutionResult {
            calls++
            return NeuralTrainingExecutionResult(command.runId, true, "accepted by test executor")
        }
    }

    private fun configured(
        store: FileImmutableEvidenceRepository
    ): StoredTrainingAdmissionRequest {
        val observations = listOf(
            observation(PrimarySource.XSKT_COM_VN),
            observation(PrimarySource.MINH_CHINH)
        )
        val ids = observations.associate { observation ->
            val url = if (observation.source == PrimarySource.XSKT_COM_VN)
                "https://xskt.com.vn/result" else "https://minhchinh.com/result"
            observation.source to store.append(StoredSourceEvidence(observation, url, raw))
        }
        return StoredTrainingAdmissionRequest(
            identity, "1,2,3,4,5,6", payload,
            VerificationDecision(
                VerificationStatus.TRUE, false,
                setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
                emptySet(), emptySet(), "quorum"
            ),
            observations, ids, Instant.parse("2026-12-02T12:00:00Z")
        )
    }

    private fun command(productId: String = "MEGA_6_45") = NeuralTrainingCommand(
        "run-001", productId, "snapshot-001", "model-v1"
    )

    @Test fun eligibleAdmissionInvokesTrainerExactlyOnce() {
        val store = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(store)
        val executor = RecordingExecutor()
        val pipeline = AdmittedNeuralTrainingPipeline(
            EvaluateStoredTrainingAdmissionUseCase(store), executor
        )

        val result = pipeline.run(command(), request)

        assertTrue(result is NeuralTrainingPipelineResult.Executed)
        assertEquals(1, executor.calls)
    }

    @Test fun missingStoredEvidenceBlocksBeforeTrainerInvocation() {
        val store = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(store).copy(evidenceRecordIds = emptyMap())
        val executor = RecordingExecutor()
        val pipeline = AdmittedNeuralTrainingPipeline(
            EvaluateStoredTrainingAdmissionUseCase(store), executor
        )

        val result = pipeline.run(command(), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertEquals(0, executor.calls)
    }

    @Test fun commandProductMismatchBlocksBeforeTrainerInvocation() {
        val store = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(store)
        val executor = RecordingExecutor()
        val pipeline = AdmittedNeuralTrainingPipeline(
            EvaluateStoredTrainingAdmissionUseCase(store), executor
        )

        val result = pipeline.run(command("POWER_6_55"), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertEquals(0, executor.calls)
    }

    @Test fun executorRunIdMustMatchCommand() {
        val store = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(store)
        val wrongIdExecutor = object : NeuralTrainingExecutor {
            override fun execute(command: NeuralTrainingCommand) =
                NeuralTrainingExecutionResult("wrong-run", true, "unexpected")
        }
        val pipeline = AdmittedNeuralTrainingPipeline(
            EvaluateStoredTrainingAdmissionUseCase(store), wrongIdExecutor
        )

        try {
            pipeline.run(command(), request)
            fail("Expected mismatched run ID to be rejected.")
        } catch (_: IllegalArgumentException) {
            // Expected fail-closed behavior.
        }
    }
}
