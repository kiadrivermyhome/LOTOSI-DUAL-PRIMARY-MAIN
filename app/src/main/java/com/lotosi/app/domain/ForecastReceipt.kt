package com.lotosi.app.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate

data class ForecastCandidate(
    val rank: Int,
    val score: Double,
    val payload: LotteryResultPayload
)

data class ForecastReceiptRequest(
    val forecastRunId: String,
    val forecastCreatedAt: Instant,
    val productId: String,
    val drawSlot: String,
    val targetDrawDate: LocalDate,
    val targetDrawId: String?,
    val targetDrawAt: Instant,
    val inputCutoffAt: Instant,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val featureArtifactId: String?,
    val featureSchemaId: String?,
    val predictorId: String,
    val predictorVersion: String,
    val modelVersion: String,
    val scorePolicyVersion: String,
    val ticketBudget: Int,
    val candidates: List<ForecastCandidate>
)

/** Freezes upstream-ranked candidates before the target draw; invents no score or ranking rule. */
class ForecastReceipt internal constructor(
    val forecastRunId: String,
    val forecastCreatedAt: Instant,
    val productId: String,
    val drawSlot: String,
    val targetDrawDate: LocalDate,
    val targetDrawId: String?,
    val targetDrawAt: Instant,
    val inputCutoffAt: Instant,
    val inputSnapshotId: String,
    val historyFingerprint: String,
    val featureArtifactId: String?,
    val featureSchemaId: String?,
    val predictorId: String,
    val predictorVersion: String,
    val modelVersion: String,
    val scorePolicyVersion: String,
    val ticketBudget: Int,
    candidates: List<ForecastCandidate>,
    val receiptSha256: String
) {
    val candidates: List<ForecastCandidate> = candidates.map { candidate ->
        candidate.copy(payload = copyPayload(candidate.payload))
    }

    /** Canonical official mã kỳ digits, independent of the UI '#' prefix. */
    val targetOfficialDrawCode: String? get() = targetDrawId?.let {
        DrawIdSequenceAuditor.parseDrawIdInput(it)
    }

    /** Operator-facing target label, for example #01437. */
    val targetDrawIdLabel: String? get() = targetOfficialDrawCode?.let { "#$it" }
}

sealed interface ForecastReceiptWriteResult {
    data object INSERTED : ForecastReceiptWriteResult
    data object ALREADY_IDENTICAL : ForecastReceiptWriteResult
    data class REJECTED(val reason: String) : ForecastReceiptWriteResult
}

sealed interface ForecastReceiptReadResult {
    data class Valid(val receipt: ForecastReceipt) : ForecastReceiptReadResult
    data class Invalid(val storageKey: String, val reason: String) : ForecastReceiptReadResult
}

interface ForecastReceiptStore {
    fun append(receipt: ForecastReceipt): ForecastReceiptWriteResult
    fun read(forecastRunId: String): ForecastReceipt?
    fun readAll(): List<ForecastReceiptReadResult>
}

object ForecastReceiptCodec {
    private const val MAGIC = 0x4C544652 // LTFR
    private const val FORMAT_VERSION = 1
    const val MAX_RECEIPT_BYTES = 8 * 1024 * 1024
    const val MAX_TICKETS = 10_000
    private val SHA256 = Regex("[a-f0-9]{64}")
    private val TOKEN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
    private val VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val zone = LOTOSITime.zoneId

    fun create(request: ForecastReceiptRequest): ForecastReceipt {
        val normalizedRequest = request.copy(
            targetDrawId = normalizedRequest.targetDrawId?.let { DrawIdSequenceAuditor.parseDrawIdInput(it) }
        )
        validateRequest(normalizedRequest)?.let { error(it) }
        val bytes = encodeRequest(normalizedRequest)
        require(bytes.size <= MAX_RECEIPT_BYTES) { "Forecast receipt exceeds the storage limit." }
        return ForecastReceipt(
            forecastRunId = normalizedRequest.forecastRunId,
            forecastCreatedAt = normalizedRequest.forecastCreatedAt,
            productId = normalizedRequest.productId,
            drawSlot = normalizedRequest.drawSlot,
            targetDrawDate = normalizedRequest.targetDrawDate,
            targetDrawId = normalizedRequest.targetDrawId,
            targetDrawAt = normalizedRequest.targetDrawAt,
            inputCutoffAt = normalizedRequest.inputCutoffAt,
            inputSnapshotId = normalizedRequest.inputSnapshotId,
            historyFingerprint = normalizedRequest.historyFingerprint,
            featureArtifactId = normalizedRequest.featureArtifactId,
            featureSchemaId = normalizedRequest.featureSchemaId,
            predictorId = normalizedRequest.predictorId,
            predictorVersion = normalizedRequest.predictorVersion,
            modelVersion = normalizedRequest.modelVersion,
            scorePolicyVersion = normalizedRequest.scorePolicyVersion,
            ticketBudget = normalizedRequest.ticketBudget,
            candidates = normalizedRequest.candidates,
            receiptSha256 = sha256(bytes)
        )
    }

    fun validate(receipt: ForecastReceipt): String? {
        val request = receipt.toRequest()
        validateRequest(request)?.let { return it }
        if (receipt.receiptSha256 != sha256(encodeRequest(request))) {
            return "Forecast receipt digest does not match its frozen content."
        }
        return null
    }

    fun encode(receipt: ForecastReceipt): ByteArray {
        validate(receipt)?.let { error(it) }
        return encodeRequest(receipt.toRequest())
    }

    fun decode(bytes: ByteArray): ForecastReceipt {
        require(bytes.isNotEmpty() && bytes.size <= MAX_RECEIPT_BYTES) {
            "Forecast receipt file size is invalid."
        }
        val request = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC) { "Forecast receipt magic is invalid." }
            require(input.readInt() == FORMAT_VERSION) { "Forecast receipt format is unsupported." }
            val runId = input.readUTF()
            val createdAt = readInstant(input)
            val productId = input.readUTF()
            val drawSlot = input.readUTF()
            val targetDate = LocalDate.ofEpochDay(input.readLong())
            val targetDrawId = readOptionalString(input)
            val targetDrawAt = readInstant(input)
            val cutoff = readInstant(input)
            val snapshotId = input.readUTF()
            val fingerprint = input.readUTF()
            val featureArtifactId = readOptionalString(input)
            val featureSchemaId = readOptionalString(input)
            val predictorId = input.readUTF()
            val predictorVersion = input.readUTF()
            val modelVersion = input.readUTF()
            val scorePolicyVersion = input.readUTF()
            val budget = input.readInt()
            val candidateCount = input.readInt()
            require(candidateCount in 1..MAX_TICKETS) { "Forecast candidate count is invalid." }
            val candidates = List(candidateCount) {
                val rank = input.readInt()
                val score = Double.fromBits(input.readLong())
                ForecastCandidate(rank, score, readPayload(input))
            }
            require(input.read() == -1) { "Trailing bytes in forecast receipt." }
            ForecastReceiptRequest(
                runId, createdAt, productId, drawSlot, targetDate, targetDrawId,
                targetDrawAt, cutoff, snapshotId, fingerprint, featureArtifactId,
                featureSchemaId, predictorId, predictorVersion, modelVersion,
                scorePolicyVersion, budget, candidates
            )
        }
        val parsedId = request.targetDrawId?.let { DrawIdSequenceAuditor.parseDrawIdInput(it) }
        val receipt = if (request.targetDrawId == parsedId) {
            create(request)
        } else {
            // Preserve the exact content address of an already-persisted legacy
            // receipt. New receipts are always canonicalized by create().
            validateRequest(request)?.let { error(it) }
            val legacyBytes = encodeRequest(request)
            require(legacyBytes.contentEquals(bytes)) { "Legacy forecast receipt bytes are not canonical." }
            ForecastReceipt(
                forecastRunId = request.forecastRunId,
                forecastCreatedAt = request.forecastCreatedAt,
                productId = request.productId,
                drawSlot = request.drawSlot,
                targetDrawDate = request.targetDrawDate,
                targetDrawId = request.targetDrawId,
                targetDrawAt = request.targetDrawAt,
                inputCutoffAt = request.inputCutoffAt,
                inputSnapshotId = request.inputSnapshotId,
                historyFingerprint = request.historyFingerprint,
                featureArtifactId = request.featureArtifactId,
                featureSchemaId = request.featureSchemaId,
                predictorId = request.predictorId,
                predictorVersion = request.predictorVersion,
                modelVersion = request.modelVersion,
                scorePolicyVersion = request.scorePolicyVersion,
                ticketBudget = request.ticketBudget,
                candidates = request.candidates,
                receiptSha256 = sha256(bytes)
            )
        }
        require(encode(receipt).contentEquals(bytes)) {
            "Forecast receipt encoding is not canonical."
        }
        return receipt
    }

    private fun validateRequest(request: ForecastReceiptRequest): String? {
        if (!request.forecastRunId.matches(TOKEN)) return "Forecast run ID is malformed."
        if (!request.inputSnapshotId.matches(SHA256) ||
            !request.historyFingerprint.matches(SHA256)
        ) return "Forecast input snapshot or history fingerprint is malformed."
        if ((request.featureArtifactId == null) != (request.featureSchemaId == null)) {
            return "Feature artifact and schema lineage must be present together."
        }
        if (request.featureArtifactId != null &&
            (!request.featureArtifactId.matches(SHA256) ||
                !requireNotNull(request.featureSchemaId).matches(SHA256))
        ) return "Forecast feature lineage identifiers are malformed."
        if (!request.predictorId.matches(TOKEN) ||
            !request.predictorVersion.matches(VERSION) ||
            !request.modelVersion.matches(VERSION) ||
            !request.scorePolicyVersion.matches(VERSION)
        ) return "Forecast predictor, model or scoring policy identity is malformed."
        if (request.targetDrawId != null &&
            DrawIdSequenceAuditor.parseDrawIdInput(request.targetDrawId) == null
        ) return "Forecast target ID must be an official mã kỳ in #xxxxx form."
        if (request.ticketBudget !in 1..MAX_TICKETS ||
            request.candidates.isEmpty() ||
            request.candidates.size > request.ticketBudget
        ) return "Forecast candidates exceed the declared ticket budget."

        val product = LotteryProduct.entries.singleOrNull { it.productId == request.productId }
            ?: return "Forecast product is not configured."
        if (request.targetDrawDate.isBefore(product.firstDrawDate) ||
            !product.isScheduled(request.targetDrawDate.dayOfWeek, request.drawSlot)
        ) return "Forecast target date or slot is not scheduled for this product."
        val slot = product.drawSlots.single { it.slotId == request.drawSlot }
        val scheduledDrawAt = request.targetDrawDate.atTime(slot.windowStart).atZone(zone).toInstant()
        if (request.targetDrawAt != scheduledDrawAt) {
            return "Forecast target instant does not match the configured product/slot schedule."
        }
        if (request.inputCutoffAt.isAfter(request.forecastCreatedAt) ||
            !request.forecastCreatedAt.isBefore(request.targetDrawAt)
        ) return "Forecast cutoff/creation chronology violates the pre-draw freeze rule."

        val ranks = request.candidates.map { it.rank }
        if (ranks != (1..request.candidates.size).toList()) {
            return "Forecast candidate ranks must be unique, contiguous and already ordered."
        }
        val candidateDigests = mutableSetOf<String>()
        request.candidates.forEach { candidate ->
            if (!candidate.score.isFinite()) return "Forecast candidate score must be finite."
            if (candidate.payload.productId != request.productId) {
                return "Forecast candidate product differs from the receipt product."
            }
            val validation = ForecastCandidatePayloadValidator.validate(candidate.payload)
            if (validation !is PayloadValidation.Valid) {
                return (validation as PayloadValidation.Invalid).reason
            }
            if (!candidateDigests.add(sha256(encodePayload(candidate.payload)))) {
                return "Forecast receipt contains duplicate candidate tickets."
            }
        }
        return null
    }

    private fun encodeRequest(request: ForecastReceiptRequest): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(FORMAT_VERSION)
                output.writeUTF(request.forecastRunId)
                writeInstant(output, request.forecastCreatedAt)
                output.writeUTF(request.productId)
                output.writeUTF(request.drawSlot)
                output.writeLong(request.targetDrawDate.toEpochDay())
                writeOptionalString(output, request.targetDrawId)
                writeInstant(output, request.targetDrawAt)
                writeInstant(output, request.inputCutoffAt)
                output.writeUTF(request.inputSnapshotId)
                output.writeUTF(request.historyFingerprint)
                writeOptionalString(output, request.featureArtifactId)
                writeOptionalString(output, request.featureSchemaId)
                output.writeUTF(request.predictorId)
                output.writeUTF(request.predictorVersion)
                output.writeUTF(request.modelVersion)
                output.writeUTF(request.scorePolicyVersion)
                output.writeInt(request.ticketBudget)
                output.writeInt(request.candidates.size)
                request.candidates.forEach { candidate ->
                    output.writeInt(candidate.rank)
                    output.writeLong(java.lang.Double.doubleToLongBits(candidate.score))
                    output.write(encodePayload(candidate.payload))
                }
            }
        }.toByteArray()

    private fun encodePayload(payload: LotteryResultPayload): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                when (payload) {
                    is LotteryResultPayload.NumberDraw -> {
                        output.writeByte(1)
                        output.writeUTF(payload.productId)
                        output.writeInt(payload.mainNumbers.size)
                        payload.mainNumbers.forEach(output::writeUTF)
                        writeOptionalString(output, payload.specialNumber)
                    }
                    is LotteryResultPayload.ThreeDigitDraw -> {
                        output.writeByte(2)
                        output.writeUTF(payload.productId)
                        val groups = payload.prizeGroups.toSortedMap()
                        output.writeInt(groups.size)
                        groups.forEach { (name, values) ->
                            output.writeUTF(name)
                            output.writeInt(values.size)
                            values.forEach(output::writeUTF)
                        }
                    }
                }
            }
        }.toByteArray()

    private fun readPayload(input: DataInputStream): LotteryResultPayload =
        when (input.readUnsignedByte()) {
            1 -> {
                val productId = input.readUTF()
                val count = input.readInt()
                require(count in 1..6)
                val numbers = List(count) { input.readUTF() }
                val special = readOptionalString(input)
                LotteryResultPayload.NumberDraw(productId, numbers, special)
            }
            2 -> {
                val productId = input.readUTF()
                val groupCount = input.readInt()
                require(groupCount in 1..8)
                val groups = linkedMapOf<String, List<String>>()
                repeat(groupCount) {
                    val name = input.readUTF()
                    val count = input.readInt()
                    require(count in 1..20)
                    require(groups.put(name, List(count) { input.readUTF() }) == null)
                }
                LotteryResultPayload.ThreeDigitDraw(productId, groups)
            }
            else -> error("Forecast candidate payload type is invalid.")
        }

    private fun writeInstant(output: DataOutputStream, value: Instant) {
        output.writeLong(value.epochSecond)
        output.writeInt(value.nano)
    }

    private fun readInstant(input: DataInputStream): Instant =
        Instant.ofEpochSecond(input.readLong(), input.readInt().toLong())

    private fun writeOptionalString(output: DataOutputStream, value: String?) {
        output.writeBoolean(value != null)
        value?.let(output::writeUTF)
    }

    private fun readOptionalString(input: DataInputStream): String? =
        if (input.readBoolean()) input.readUTF() else null

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

/**
 * Power may issue a main-number-only forecast because Jackpot 2 is not part of
 * the six-number scorer. LOTTO_5_35 has a registered 5+Bonus contract, so every
 * forecast candidate must include its independent Bonus 1..12 channel.
 * Canonical actual draw validation remains strict for every product.
 */
object ForecastCandidatePayloadValidator {
    fun validate(payload: LotteryResultPayload): PayloadValidation {
        return when (payload) {
            is LotteryResultPayload.ThreeDigitDraw ->
                LotteryResultPayloadValidator.validate(payload)
            is LotteryResultPayload.NumberDraw -> {
                val product = LotteryProduct.entries.singleOrNull { it.productId == payload.productId }
                    ?: return PayloadValidation.Invalid("Unknown forecast candidate product.")
                if (product == LotteryProduct.LOTTO_5_35 && payload.specialNumber == null) {
                    return PayloadValidation.Invalid(
                        "Lotto 5/35 forecast candidates must include exactly one Bonus number in 1..12."
                    )
                }
                val mainOnlyPowerForecast = product == LotteryProduct.POWER_6_55 &&
                    payload.specialNumber == null
                if (!mainOnlyPowerForecast) {
                    LotteryResultPayloadValidator.validate(payload)
                } else {
                    validateMainOnly(payload, product.mainNumberCount, product.mainNumberMax)
                }
            }
        }
    }

    private fun validateMainOnly(
        payload: LotteryResultPayload.NumberDraw,
        expectedCount: Int?,
        maximum: Int?
    ): PayloadValidation {
        if (expectedCount == null || maximum == null) {
            return PayloadValidation.Invalid("Forecast product has no main-number prediction schema.")
        }
        if (payload.mainNumbers.size != expectedCount) {
            return PayloadValidation.Invalid("Forecast candidate has the wrong main-number count.")
        }
        if (payload.mainNumbers.distinct().size != expectedCount) {
            return PayloadValidation.Invalid("Forecast candidate main numbers must be unique.")
        }
        if (payload.mainNumbers.any { token ->
                !token.matches(Regex("[1-9]\\d*")) ||
                    token.toIntOrNull()?.let { it in 1..maximum } != true
            }
        ) {
            return PayloadValidation.Invalid("Forecast candidate main numbers are outside the canonical range.")
        }
        return PayloadValidation.Valid
    }
}

private fun ForecastReceipt.toRequest() = ForecastReceiptRequest(
    forecastRunId, forecastCreatedAt, productId, drawSlot, targetDrawDate, targetDrawId,
    targetDrawAt, inputCutoffAt, inputSnapshotId, historyFingerprint, featureArtifactId,
    featureSchemaId, predictorId, predictorVersion, modelVersion, scorePolicyVersion,
    ticketBudget, candidates
)

private fun copyPayload(payload: LotteryResultPayload): LotteryResultPayload = when (payload) {
    is LotteryResultPayload.NumberDraw -> payload.copy(mainNumbers = payload.mainNumbers.toList())
    is LotteryResultPayload.ThreeDigitDraw -> payload.copy(
        prizeGroups = payload.prizeGroups.toSortedMap().mapValues { (_, values) -> values.toList() }
    )
}
