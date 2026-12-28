package com.lotosi.app.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Instant

data class HypergeometricBaseline(
    val populationSize: Int,
    val predictedNumberCount: Int,
    val actualNumberCount: Int,
    val probabilitiesByHitCount: Map<Int, Double>,
    val expectedHits: Double
)

data class ForecastTicketEvaluation(
    val rank: Int,
    val mainHitCount: Int?,
    val mainHitRate: Double?,
    val exactMainMatch: Boolean?,
    val matchedMainNumbers: List<String>,
    val falsePositiveMainNumbers: List<String>,
    val missedMainNumbers: List<String>,
    val specialMatched: Boolean?,
    val matchedThreeDigitByPrizeGroup: Map<String, List<String>>,
    val falsePositiveThreeDigitByPrizeGroup: Map<String, List<String>>,
    val missedThreeDigitByPrizeGroup: Map<String, List<String>>
)

data class ForecastEvaluationReceipt(
    val evaluationId: String,
    val forecastRunId: String,
    val forecastReceiptSha256: String,
    val actualIdentity: DrawIdentity,
    val actualPayload: LotteryResultPayload,
    val actualEvidenceSha256BySource: Map<String, String>,
    val evaluationVersion: String,
    val evaluatedAt: Instant,
    val tickets: List<ForecastTicketEvaluation>,
    val baseline: HypergeometricBaseline?,
    /** G3-specific analysis is embedded in this same authoritative evaluation record. */
    val threeDigitTopTenDiagnostics: ThreeDigitTopTenEvaluationDiagnostics? = null,
    /** Preserves legacy v1 bytes when an old on-device receipt is read back. */
    internal val formatVersion: Int = 2
)

sealed interface ForecastEvaluationWriteResult {
    data object INSERTED : ForecastEvaluationWriteResult
    data object ALREADY_IDENTICAL : ForecastEvaluationWriteResult
    data class REJECTED(val reason: String) : ForecastEvaluationWriteResult
}

sealed interface ForecastEvaluationReadResult {
    data class Valid(val receipt: ForecastEvaluationReceipt) : ForecastEvaluationReadResult
    data class Invalid(val storageKey: String, val reason: String) : ForecastEvaluationReadResult
}

interface ForecastEvaluationStore {
    fun append(receipt: ForecastEvaluationReceipt): ForecastEvaluationWriteResult
    fun read(evaluationId: String): ForecastEvaluationReceipt?
    fun readAll(): List<ForecastEvaluationReadResult>
}

sealed interface ForecastEvaluationResult {
    data class SCORED(val receipt: ForecastEvaluationReceipt) : ForecastEvaluationResult
    data class REJECTED(val reason: String) : ForecastEvaluationResult
}

/**
 * Evaluates a frozen pre-draw receipt against the exact canonical target identity.
 * It does not fetch providers, write draw history, select candidates or alter weights.
 */
class EvaluateForecastAgainstCanonicalDrawUseCase {
    fun execute(
        forecast: ForecastReceipt,
        actual: CanonicalDrawHistoryRecord,
        evaluationVersion: String,
        evaluatedAt: Instant
    ): ForecastEvaluationResult {
        ForecastReceiptCodec.validate(forecast)?.let { return rejected(it) }
        if (!evaluationVersion.matches(VERSION_PATTERN)) {
            return rejected("Evaluation version is malformed.")
        }
        if (evaluatedAt.isBefore(actual.identity.drawAt)) {
            return rejected("Evaluation cannot precede the target draw.")
        }
        val actualDrawCode = actual.identity.officialDrawCode
            ?: return rejected("Canonical actual draw has an invalid official mã kỳ.")
        if (actual.identity.productId != forecast.productId ||
            actual.identity.drawSlot != forecast.drawSlot ||
            actual.identity.drawAt != forecast.targetDrawAt
        ) {
            return rejected("Actual result is not the exact target product, draw instant and slot.")
        }
        if (forecast.targetDrawId != null &&
            DrawIdSequenceAuditor.parseDrawIdInput(forecast.targetDrawId) != actualDrawCode
        ) {
            return rejected("Actual official mã kỳ differs from the frozen forecast target.")
        }
        val actualDate = actual.identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
        if (actualDate != forecast.targetDrawDate) {
            return rejected("Actual draw local date differs from the frozen target date.")
        }
        if (actual.verificationStatus != VerificationStatus.TRUE.name) {
            return rejected("Forecast evaluation requires a TRUE canonical actual result.")
        }
        val integrity = CanonicalDrawHistoryIntegrityValidator.validate(
            identity = actual.identity,
            poolId = actual.poolId,
            payload = actual.payload,
            verificationStatus = actual.verificationStatus,
            evidenceSha256BySource = actual.evidenceSha256BySource
        )
        if (integrity != CanonicalDrawHistoryIntegrity.Valid) {
            return rejected("Canonical actual draw failed evidence/identity integrity validation.")
        }
        if (actual.payload.productId != forecast.productId) {
            return rejected("Actual result payload product differs from the frozen forecast.")
        }
        val payloadValidation = LotteryResultPayloadValidator.validate(actual.payload)
        if (payloadValidation !is PayloadValidation.Valid) {
            return rejected((payloadValidation as PayloadValidation.Invalid).reason)
        }

        val scores = mutableListOf<ForecastTicketEvaluation>()
        var baseline: HypergeometricBaseline? = null
        when (val actualPayload = actual.payload) {
            is LotteryResultPayload.NumberDraw -> {
                val product = LotteryProduct.entries.single { it.productId == forecast.productId }
                val population = product.mainNumberMax
                    ?: return rejected("Numeric product has no configured population size.")
                val firstCandidate = forecast.candidates.first().payload as? LotteryResultPayload.NumberDraw
                    ?: return rejected("Forecast candidate payload schema differs from actual result.")
                baseline = HypergeometricBaselineCalculator.calculate(
                    populationSize = population,
                    predictedNumberCount = firstCandidate.mainNumbers.size,
                    actualNumberCount = actualPayload.mainNumbers.size
                )
                for (candidate in forecast.candidates) {
                    val predicted = candidate.payload as? LotteryResultPayload.NumberDraw
                        ?: return rejected("Forecast candidate payload schema differs from actual result.")
                    val actualSet = actualPayload.mainNumbers.toSet()
                    val predictedSet = predicted.mainNumbers.toSet()
                    val matched = predicted.mainNumbers.filter { it in actualSet }
                    scores += ForecastTicketEvaluation(
                        rank = candidate.rank,
                        mainHitCount = matched.size,
                        mainHitRate = matched.size.toDouble() / predicted.mainNumbers.size,
                        exactMainMatch = matched.size == actualPayload.mainNumbers.size &&
                            predicted.mainNumbers.size == actualPayload.mainNumbers.size,
                        matchedMainNumbers = matched,
                        falsePositiveMainNumbers = predicted.mainNumbers.filter { it !in actualSet },
                        missedMainNumbers = actualPayload.mainNumbers.filter { it !in predictedSet },
                        specialMatched = if (
                            predicted.specialNumber != null && actualPayload.specialNumber != null
                        ) predicted.specialNumber == actualPayload.specialNumber else null,
                        matchedThreeDigitByPrizeGroup = emptyMap(),
                        falsePositiveThreeDigitByPrizeGroup = emptyMap(),
                        missedThreeDigitByPrizeGroup = emptyMap()
                    )
                }
            }
            is LotteryResultPayload.ThreeDigitDraw -> {
                for (candidate in forecast.candidates) {
                    val predicted = candidate.payload as? LotteryResultPayload.ThreeDigitDraw
                        ?: return rejected("Forecast candidate payload schema differs from actual result.")
                    val matchedByGroup = linkedMapOf<String, List<String>>()
                    val falsePositiveByGroup = linkedMapOf<String, List<String>>()
                    val missedByGroup = linkedMapOf<String, List<String>>()
                    for ((group, actualTokens) in actualPayload.prizeGroups.toSortedMap()) {
                        val predictedTokens = predicted.prizeGroups[group].orEmpty()
                        val actualSet = actualTokens.toSet()
                        val predictedSet = predictedTokens.toSet()
                        matchedByGroup[group] = predictedTokens.filter { it in actualSet }
                        falsePositiveByGroup[group] = predictedTokens.filter { it !in actualSet }
                        missedByGroup[group] = actualTokens.filter { it !in predictedSet }
                    }
                    scores += ForecastTicketEvaluation(
                        rank = candidate.rank,
                        mainHitCount = null,
                        mainHitRate = null,
                        exactMainMatch = null,
                        matchedMainNumbers = emptyList(),
                        falsePositiveMainNumbers = emptyList(),
                        missedMainNumbers = emptyList(),
                        specialMatched = null,
                        matchedThreeDigitByPrizeGroup = matchedByGroup,
                        falsePositiveThreeDigitByPrizeGroup = falsePositiveByGroup,
                        missedThreeDigitByPrizeGroup = missedByGroup
                    )
                }
            }
        }

        val draft = ForecastEvaluationReceipt(
            evaluationId = "",
            forecastRunId = forecast.forecastRunId,
            forecastReceiptSha256 = forecast.receiptSha256,
            actualIdentity = actual.identity.canonicalized(),
            actualPayload = copyResultPayload(actual.payload),
            actualEvidenceSha256BySource = actual.evidenceSha256BySource.toSortedMap(),
            evaluationVersion = evaluationVersion,
            evaluatedAt = evaluatedAt,
            tickets = scores,
            baseline = baseline
        )
        return ForecastEvaluationResult.SCORED(
            ForecastEvaluationCodec.withIdentity(draft)
        )
    }

    private fun rejected(reason: String) = ForecastEvaluationResult.REJECTED(reason)

    private companion object {
        val VERSION_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
        val LOTOSI_ZONE = LOTOSITime.zoneId
    }
}

/** Canonical, content-addressed evaluation receipt codec. */
object ForecastEvaluationCodec {
    private const val MAGIC = 0x4C544556 // LTEV
    private const val VERSION = 2
    const val MAX_EVALUATION_BYTES = 8 * 1024 * 1024
    private val SHA256 = Regex("[a-f0-9]{64}")

    internal fun withIdentity(draft: ForecastEvaluationReceipt): ForecastEvaluationReceipt {
        require(draft.evaluationId.isEmpty())
        val id = sha256(encodeContent(draft))
        return draft.copy(evaluationId = id)
    }

    fun validate(receipt: ForecastEvaluationReceipt): String? {
        if (!receipt.evaluationId.matches(SHA256) ||
            !receipt.forecastReceiptSha256.matches(SHA256)
        ) return "Forecast evaluation identity or parent receipt digest is malformed."
        if (receipt.forecastRunId.isBlank() || receipt.evaluationVersion.isBlank()) {
            return "Forecast evaluation parent/version identity is missing."
        }
        if (receipt.formatVersion !in 1..VERSION) return "Forecast evaluation format version is unsupported."
        if (receipt.formatVersion == 1 && receipt.threeDigitTopTenDiagnostics != null) {
            return "Legacy v1 evaluation cannot carry a v2 G3 diagnostics extension."
        }
        if (receipt.actualPayload.productId != receipt.actualIdentity.productId ||
            receipt.tickets.isEmpty() || receipt.tickets.map { it.rank } !=
            (1..receipt.tickets.size).toList()
        ) return "Forecast evaluation ticket or target identity is invalid."
        receipt.threeDigitTopTenDiagnostics?.let { diagnostics ->
            ThreeDigitTopTenEvaluationDiagnosticsCodec.validate(
                diagnostics, receipt.actualPayload, receipt.tickets
            )?.let { return "G3 diagnostics extension is invalid: " + it }
        }
        if (receipt.actualEvidenceSha256BySource.isEmpty() ||
            receipt.actualEvidenceSha256BySource.values.any { !it.matches(SHA256) }
        ) return "Forecast evaluation evidence lineage is invalid."
        if (receipt.tickets.any { ticket ->
            ticket.mainHitRate?.let { !it.isFinite() || it !in 0.0..1.0 } == true
        }) return "Forecast evaluation contains an invalid hit rate."
        if (sha256(encodeContent(receipt)) != receipt.evaluationId) {
            return "Forecast evaluation digest does not match its immutable content."
        }
        return null
    }

    fun encode(receipt: ForecastEvaluationReceipt): ByteArray {
        validate(receipt)?.let { error(it) }
        return encodeContent(receipt)
    }

    fun decode(bytes: ByteArray): ForecastEvaluationReceipt {
        require(bytes.isNotEmpty() && bytes.size <= MAX_EVALUATION_BYTES)
        val decoded = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC)
            val formatVersion = input.readInt()
            require(formatVersion in 1..VERSION)
            val runId = input.readUTF()
            val forecastSha = input.readUTF()
            val identity = DrawIdentity(
                input.readUTF(),
                input.readUTF(),
                readInstant(input),
                input.readUTF()
            )
            val payload = readPayload(input)
            val evidenceCount = input.readInt()
            require(evidenceCount in 1..3)
            val evidence = linkedMapOf<String, String>()
            repeat(evidenceCount) {
                val source = input.readUTF()
                val digest = input.readUTF()
                require(evidence.put(source, digest) == null)
            }
            val evaluationVersion = input.readUTF()
            val evaluatedAt = readInstant(input)
            val ticketCount = input.readInt()
            require(ticketCount in 1..ForecastReceiptCodec.MAX_TICKETS)
            val tickets = List(ticketCount) {
                val rank = input.readInt()
                val mainHitCount = readOptionalInt(input)
                val mainHitRate = readOptionalDouble(input)
                val exactMain = readOptionalBoolean(input)
                val matchedMain = readStringList(input)
                val falsePositiveMain = readStringList(input)
                val missedMain = readStringList(input)
                val specialMatched = readOptionalBoolean(input)
                val matched3d = readGroupMap(input)
                val falsePositive3d = readGroupMap(input)
                val missed3d = readGroupMap(input)
                ForecastTicketEvaluation(
                    rank, mainHitCount, mainHitRate, exactMain,
                    matchedMain, falsePositiveMain, missedMain, specialMatched,
                    matched3d, falsePositive3d, missed3d
                )
            }
            val baseline = if (input.readBoolean()) {
                val population = input.readInt()
                val predicted = input.readInt()
                val actual = input.readInt()
                val expected = Double.fromBits(input.readLong())
                val distributionCount = input.readInt()
                require(distributionCount in 1..7)
                val distribution = linkedMapOf<Int, Double>()
                repeat(distributionCount) {
                    val hits = input.readInt()
                    val probability = Double.fromBits(input.readLong())
                    require(distribution.put(hits, probability) == null)
                }
                HypergeometricBaseline(population, predicted, actual, distribution, expected)
            } else null
            val g3Diagnostics = if (formatVersion >= 2 && input.readBoolean()) {
                val diagnosticsSize = input.readInt()
                require(diagnosticsSize in 1..ThreeDigitTopTenEvaluationDiagnosticsCodec.MAX_DIAGNOSTICS_BYTES)
                val diagnosticsBytes = ByteArray(diagnosticsSize)
                input.readFully(diagnosticsBytes)
                ThreeDigitTopTenEvaluationDiagnosticsCodec.decode(
                    diagnosticsBytes, payload, tickets
                )
            } else null
            require(input.read() == -1)
            ForecastEvaluationReceipt(
                evaluationId = "",
                forecastRunId = runId,
                forecastReceiptSha256 = forecastSha,
                actualIdentity = identity,
                actualPayload = payload,
                actualEvidenceSha256BySource = evidence,
                evaluationVersion = evaluationVersion,
                evaluatedAt = evaluatedAt,
                tickets = tickets,
                baseline = baseline,
                threeDigitTopTenDiagnostics = g3Diagnostics,
                formatVersion = formatVersion
            )
        }
        val receipt = withIdentity(decoded)
        require(encode(receipt).contentEquals(bytes)) {
            "Forecast evaluation encoding is not canonical."
        }
        return receipt
    }

    private fun encodeContent(receipt: ForecastEvaluationReceipt): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(receipt.formatVersion)
                output.writeUTF(receipt.forecastRunId)
                output.writeUTF(receipt.forecastReceiptSha256)
                output.writeUTF(receipt.actualIdentity.productId)
                output.writeUTF(receipt.actualIdentity.drawId)
                writeInstant(output, receipt.actualIdentity.drawAt)
                output.writeUTF(receipt.actualIdentity.drawSlot)
                writePayload(output, receipt.actualPayload)
                val evidence = receipt.actualEvidenceSha256BySource.toSortedMap()
                output.writeInt(evidence.size)
                evidence.forEach { (source, digest) ->
                    output.writeUTF(source)
                    output.writeUTF(digest)
                }
                output.writeUTF(receipt.evaluationVersion)
                writeInstant(output, receipt.evaluatedAt)
                output.writeInt(receipt.tickets.size)
                receipt.tickets.forEach { ticket ->
                    output.writeInt(ticket.rank)
                    writeOptionalInt(output, ticket.mainHitCount)
                    writeOptionalDouble(output, ticket.mainHitRate)
                    writeOptionalBoolean(output, ticket.exactMainMatch)
                    writeStringList(output, ticket.matchedMainNumbers)
                    writeStringList(output, ticket.falsePositiveMainNumbers)
                    writeStringList(output, ticket.missedMainNumbers)
                    writeOptionalBoolean(output, ticket.specialMatched)
                    writeGroupMap(output, ticket.matchedThreeDigitByPrizeGroup)
                    writeGroupMap(output, ticket.falsePositiveThreeDigitByPrizeGroup)
                    writeGroupMap(output, ticket.missedThreeDigitByPrizeGroup)
                }
                output.writeBoolean(receipt.baseline != null)
                receipt.baseline?.let { baseline ->
                    output.writeInt(baseline.populationSize)
                    output.writeInt(baseline.predictedNumberCount)
                    output.writeInt(baseline.actualNumberCount)
                    output.writeLong(java.lang.Double.doubleToLongBits(baseline.expectedHits))
                    val distribution = baseline.probabilitiesByHitCount.toSortedMap()
                    output.writeInt(distribution.size)
                    distribution.forEach { (hits, probability) ->
                        output.writeInt(hits)
                        output.writeLong(java.lang.Double.doubleToLongBits(probability))
                    }
                }
                if (receipt.formatVersion >= 2) {
                    val diagnostics = receipt.threeDigitTopTenDiagnostics
                    output.writeBoolean(diagnostics != null)
                    if (diagnostics != null) {
                        val encoded = ThreeDigitTopTenEvaluationDiagnosticsCodec.encode(
                            diagnostics, receipt.actualPayload, receipt.tickets
                        )
                        output.writeInt(encoded.size)
                        output.write(encoded)
                    }
                }
            }
        }.toByteArray()

    private fun writePayload(output: DataOutputStream, payload: LotteryResultPayload) {
        when (payload) {
            is LotteryResultPayload.NumberDraw -> {
                output.writeByte(1)
                output.writeUTF(payload.productId)
                writeStringList(output, payload.mainNumbers)
                writeOptionalString(output, payload.specialNumber)
            }
            is LotteryResultPayload.ThreeDigitDraw -> {
                output.writeByte(2)
                output.writeUTF(payload.productId)
                val groups = payload.prizeGroups.toSortedMap()
                output.writeInt(groups.size)
                groups.forEach { (name, values) ->
                    output.writeUTF(name)
                    writeStringList(output, values)
                }
            }
        }
    }

    private fun readPayload(input: DataInputStream): LotteryResultPayload =
        when (input.readUnsignedByte()) {
            1 -> LotteryResultPayload.NumberDraw(
                input.readUTF(), readStringList(input), readOptionalString(input)
            )
            2 -> {
                val productId = input.readUTF()
                val count = input.readInt()
                require(count in 1..8)
                val groups = linkedMapOf<String, List<String>>()
                repeat(count) {
                    val name = input.readUTF()
                    require(groups.put(name, readStringList(input)) == null)
                }
                LotteryResultPayload.ThreeDigitDraw(productId, groups)
            }
            else -> error("Evaluation payload type is invalid.")
        }

    private fun writeInstant(out: DataOutputStream, value: Instant) {
        out.writeLong(value.epochSecond)
        out.writeInt(value.nano)
    }

    private fun readInstant(input: DataInputStream) =
        Instant.ofEpochSecond(input.readLong(), input.readInt().toLong())

    private fun writeStringList(out: DataOutputStream, values: List<String>) {
        out.writeInt(values.size)
        values.forEach(out::writeUTF)
    }

    private fun readStringList(input: DataInputStream): List<String> {
        val count = input.readInt()
        require(count in 0..2_000)
        return List(count) { input.readUTF() }
    }

    private fun writeGroupMap(out: DataOutputStream, values: Map<String, List<String>>) {
        val sorted = values.toSortedMap()
        out.writeInt(sorted.size)
        sorted.forEach { (group, tokens) ->
            out.writeUTF(group)
            writeStringList(out, tokens)
        }
    }

    private fun readGroupMap(input: DataInputStream): Map<String, List<String>> {
        val count = input.readInt()
        require(count in 0..8)
        val result = linkedMapOf<String, List<String>>()
        repeat(count) {
            val group = input.readUTF()
            require(result.put(group, readStringList(input)) == null)
        }
        return result
    }

    private fun writeOptionalInt(out: DataOutputStream, value: Int?) {
        out.writeBoolean(value != null)
        value?.let(out::writeInt)
    }

    private fun readOptionalInt(input: DataInputStream): Int? =
        if (input.readBoolean()) input.readInt() else null

    private fun writeOptionalDouble(out: DataOutputStream, value: Double?) {
        out.writeBoolean(value != null)
        value?.let { out.writeLong(java.lang.Double.doubleToLongBits(it)) }
    }

    private fun readOptionalDouble(input: DataInputStream): Double? =
        if (input.readBoolean()) Double.fromBits(input.readLong()) else null

    private fun writeOptionalBoolean(out: DataOutputStream, value: Boolean?) {
        out.writeByte(when (value) { null -> 0; false -> 1; true -> 2 })
    }

    private fun readOptionalBoolean(input: DataInputStream): Boolean? =
        when (input.readUnsignedByte()) {
            0 -> null
            1 -> false
            2 -> true
            else -> error("Evaluation boolean marker is invalid.")
        }

    private fun writeOptionalString(out: DataOutputStream, value: String?) {
        out.writeBoolean(value != null)
        value?.let(out::writeUTF)
    }

    private fun readOptionalString(input: DataInputStream): String? =
        if (input.readBoolean()) input.readUTF() else null

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

/** Exact finite-population null distribution; all LOTOSI combinations fit in Long. */
object HypergeometricBaselineCalculator {
    fun calculate(
        populationSize: Int,
        predictedNumberCount: Int,
        actualNumberCount: Int
    ): HypergeometricBaseline {
        require(populationSize > 0)
        require(predictedNumberCount in 0..populationSize)
        require(actualNumberCount in 0..populationSize)
        val denominator = choose(populationSize, actualNumberCount).toDouble()
        val minimum = maxOf(0, predictedNumberCount + actualNumberCount - populationSize)
        val maximum = minOf(predictedNumberCount, actualNumberCount)
        val probabilities = (minimum..maximum).associateWith { hits ->
            choose(predictedNumberCount, hits).toDouble() *
                choose(populationSize - predictedNumberCount, actualNumberCount - hits).toDouble() /
                denominator
        }
        return HypergeometricBaseline(
            populationSize = populationSize,
            predictedNumberCount = predictedNumberCount,
            actualNumberCount = actualNumberCount,
            probabilitiesByHitCount = probabilities,
            expectedHits = predictedNumberCount.toDouble() * actualNumberCount / populationSize
        )
    }

    private fun choose(n: Int, k: Int): Long {
        if (k < 0 || k > n) return 0L
        val r = minOf(k, n - k)
        var result = 1L
        for (i in 1..r) result = result * (n - r + i) / i
        return result
    }
}

private fun copyResultPayload(payload: LotteryResultPayload): LotteryResultPayload = when (payload) {
    is LotteryResultPayload.NumberDraw -> payload.copy(mainNumbers = payload.mainNumbers.toList())
    is LotteryResultPayload.ThreeDigitDraw -> payload.copy(
        prizeGroups = payload.prizeGroups.toSortedMap().mapValues { (_, values) -> values.toList() }
    )
}
