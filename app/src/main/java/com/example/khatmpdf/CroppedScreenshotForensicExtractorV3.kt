package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/** Independent crop-only soft-evidence decoder for the existing V1 carrier. */
internal object CroppedScreenshotForensicExtractorV3 {
    private const val N = 8
    private const val CELLS = 64
    private const val A_U = 2
    private const val A_V = 3
    private const val B_U = 3
    private const val B_V = 2
    private const val MIN_SUPPORTED_CELLS = 48
    private const val MIN_SAMPLES = 96
    private const val MIN_SPATIAL_GROUPS = 4
    private const val MIN_SCORE = 0.25
    private const val MIN_MARGIN = 0.035

    data class Extraction(
        val token: Long,
        val confidence: Double,
        val blocksUsed: Int,
        val supportedCells: Int,
        val spatialGroups: Int,
        val margin: Double
    )

    private data class Basis(val kernel: DoubleArray)
    private data class Candidate(
        val token: Long, val score: Double, val blocks: Int,
        val supported: Int, val groups: Int, val margin: Double
    )
    private data class Hypothesis(val scale: Double, val offsetX: Int, val offsetY: Int, val rank: Candidate)
    private data class PhaseCandidate(val candidate: Candidate, val phaseX: Int, val phaseY: Int)
    private const val MAX_PHASES_FOR_SOFT_DECODE = 8
    private const val MAX_SHORTLIST_SIZE = 32
    private const val MAX_HYPOTHESES_PER_SCALE = 2

    private fun basis(): Basis {
        val cosine = Array(N) { x ->
            DoubleArray(N) { f -> cos((2.0 * x + 1.0) * f * PI / (2.0 * N)) }
        }
        val norm = DoubleArray(N) { f ->
            if (f == 0) 1.0 / sqrt(N.toDouble()) else sqrt(2.0 / N.toDouble())
        }
        val kernel = DoubleArray(N * N)
        for (y in 0 until N) for (x in 0 until N) {
            val a = norm[A_U] * norm[A_V] * cosine[x][A_U] * cosine[y][A_V]
            val b = norm[B_U] * norm[B_V] * cosine[x][B_U] * cosine[y][B_V]
            kernel[y * N + x] = a - b
        }
        return Basis(kernel)
    }

    fun extract(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        preferredScale: Double = 0.5,
        onProgress: ((Int) -> Unit)? = null,
        maxDurationMs: Long = 90_000L,
        onDiagnostic: ((String) -> Unit)? = null,
        scaleCandidates: List<Double>? = null
    ): Extraction? {
        if (bitmap.isRecycled || bitmap.width < 24 || bitmap.height < 24 || knownTokens.isEmpty()) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("V3: مدخل غير صالح أو سجل المعرفات فارغ")
            return null
        }

        val width = bitmap.width
        val height = bitmap.height
        val luminance = FloatArray(width * height)
        val row = IntArray(width)
        for (y in 0 until height) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            val base = y * width
            for (x in 0 until width) {
                val c = row[x]
                luminance[base + x] =
                    (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)).toFloat()
            }
        }

        val tokens = knownTokens.map { it to encodeToken(it) }
        val preferred = preferredScale.takeIf { it.isFinite() && it in 0.15..3.0 } ?: 0.5
        val scales = if (!scaleCandidates.isNullOrEmpty()) {
            scaleCandidates.filter { it.isFinite() && it in 0.15..3.0 }.distinct()
        } else {
            val values = linkedSetOf(preferred)
            var s = 0.20
            while (s <= 1.5001) {
                values.add(kotlin.math.round(s * 100.0) / 100.0)
                s += 0.10
            }
            listOf(1.75, 2.0, 2.5, 3.0).forEach { values.add(it) }
            values.toList()
        }
        if (scales.isEmpty()) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("V3: لا توجد مقاييس صالحة")
            return null
        }

        val transform = basis()
        val started = System.nanoTime()
        val deadline = if (maxDurationMs > 0L) started + maxDurationMs * 1_000_000L else Long.MAX_VALUE
        var hypothesesDone = 0
        var bestOverall: Candidate? = null
        var bestScale = 0.0
        fun offsetCount(span: Double, dimension: Int): Int {
            val maxOffset = dimension - span * 6.0
            if (maxOffset < 0.0 || span <= 0.0) return 0
            return minOf(kotlin.math.ceil(span).toInt(), kotlin.math.floor(maxOffset).toInt() + 1)
                .coerceAtLeast(0)
        }
        val totalHypotheses = scales.sumOf { scale ->
            val span = N * scale
            offsetCount(span, width).toLong() * offsetCount(span, height).toLong()
        }
        // Keep a small number of strong, spatially distinct candidates per scale.
        // A global top-N list can otherwise be monopolized by near-identical scales.
        val shortlistByScale = linkedMapOf<Double, MutableList<Hypothesis>>()
        var lastDiagnosticAt = started
        onDiagnostic?.invoke(
            "V3: مرحلة الفرز السريع؛ الفرضيات الكلية " + totalHypotheses +
                "؛ المهلة " + maxDurationMs / 1000L + " ثانية"
        )

        // Stage 1: cheaply rank every alignment using a sparse, spatially distributed
        // sample. A stride coprime with 8 preserves coverage of the 8x8 carrier cells.
        for ((scaleIndex, scale) in scales.withIndex()) {
            val span = N * scale
            if (width < span * 6.0 || height < span * 6.0) {
                hypothesesDone += offsetCount(span, width) * offsetCount(span, height)
                continue
            }
            var offsetY = 0
            while (offsetY < span && offsetY + span * 6.0 <= height) {
                var offsetX = 0
                while (offsetX < span && offsetX + span * 6.0 <= width) {
                    if (System.nanoTime() >= deadline) {
                        onProgress?.invoke(99)
                        val remaining = (totalHypotheses - hypothesesDone).coerceAtLeast(0L)
                        onDiagnostic?.invoke(
                            "V3: انتهت مهلة " + maxDurationMs / 1000L +
                                " ثانية في الفرز السريع؛ المكتمل " + hypothesesDone +
                                " من " + totalHypotheses + "؛ المتبقي " + remaining +
                                " فرضية. النتيجة غير حاسمة."
                        )
                        return null
                    }
                    val blocksX = ((width - offsetX) / span).toInt()
                    val blocksY = ((height - offsetY) / span).toInt()
                    if (blocksX >= 6 && blocksY >= 6) {
                        val gridSize = blocksX.toLong() * blocksY.toLong()
                        val sampleStride = when {
                            gridSize > 4096L -> 7
                            gridSize > 1024L -> 3
                            else -> 1
                        }
                        val rank = evaluateHypothesis(
                            luminance, width, height, offsetX, offsetY, scale,
                            sampleStride, tokens, transform, deadline, softDecode = false
                        )
                        if (rank == null && System.nanoTime() >= deadline) {
                            onProgress?.invoke(99)
                            val remaining = (totalHypotheses - hypothesesDone).coerceAtLeast(0L)
                            onDiagnostic?.invoke(
                                "V3: انتهت مهلة " + maxDurationMs / 1000L +
                                    " ثانية أثناء فرز فرضية؛ المكتمل " + hypothesesDone +
                                    " من " + totalHypotheses + "؛ المتبقي " + remaining +
                                    " فرضية. النتيجة غير حاسمة."
                            )
                            return null
                        }
                        if (rank != null && rank.score.isFinite()) {
                            val candidate = Hypothesis(scale, offsetX, offsetY, rank)
                            // Keep distinct integer-pixel phases: adjacent offsets can
                            // have very different carrier alignment after screenshot scaling.
                            val scaleBucket = shortlistByScale.getOrPut(scale) { ArrayList() }
                            scaleBucket.add(candidate)
                            scaleBucket.sortByDescending { it.rank.score }
                            if (scaleBucket.size > MAX_HYPOTHESES_PER_SCALE) {
                                scaleBucket.removeAt(scaleBucket.lastIndex)
                            }
                        }
                    }
                    hypothesesDone++
                    val now = System.nanoTime()
                    if (now - lastDiagnosticAt >= 500_000_000L || hypothesesDone.toLong() == totalHypotheses) {
                        val percent = if (totalHypotheses > 0L) {
                            (hypothesesDone * 80L / totalHypotheses).toInt().coerceIn(0, 80)
                        } else 80
                        onProgress?.invoke(percent)
                        onDiagnostic?.invoke(
                            "V3: الفرز السريع " + hypothesesDone + "/" + totalHypotheses +
                                "؛ المتبقي " + (totalHypotheses - hypothesesDone).coerceAtLeast(0L) +
                                "؛ المرشحون " + shortlistByScale.values.sumOf { it.size } +
                                "؛ المقياس " + fmt(scale)
                        )
                        lastDiagnosticAt = now
                    }
                    offsetX++
                }
                offsetY++
            }
            val percent = if (totalHypotheses > 0L) {
                (hypothesesDone * 80L / totalHypotheses).toInt().coerceIn(0, 80)
            } else ((scaleIndex + 1) * 80 / scales.size).coerceIn(0, 80)
            onProgress?.invoke(percent)
        }

        val shortlist = shortlistByScale.values
            .flatten()
            .sortedByDescending { it.rank.score }
            .take(MAX_SHORTLIST_SIZE)

        // Stage 2: spend the remaining budget on strong alignments drawn from
        // multiple scales. Each alignment is rechecked across several phase candidates.
        onDiagnostic?.invoke(
            "V3: التحليل المعمق؛ المرشحون " + shortlist.size +
                "؛ اكتمل الفرز " + hypothesesDone + "/" + totalHypotheses
        )
        for ((index, hypothesis) in shortlist.withIndex()) {
            if (System.nanoTime() >= deadline) {
                onProgress?.invoke(99)
                onDiagnostic?.invoke(
                    "V3: انتهت مهلة " + maxDurationMs / 1000L +
                        " ثانية في التحليل المعمق؛ تم تحليل " + index +
                        " من " + shortlist.size + " مرشحاً. النتيجة غير حاسمة."
                )
                return null
            }
            val deep = evaluateHypothesis(
                luminance, width, height, hypothesis.offsetX, hypothesis.offsetY,
                hypothesis.scale, 1, tokens, transform, deadline, softDecode = true
            )
            if (deep == null && System.nanoTime() >= deadline) {
                onProgress?.invoke(99)
                onDiagnostic?.invoke(
                    "V3: انتهت مهلة " + maxDurationMs / 1000L +
                        " ثانية أثناء التحليل المعمق؛ تم تحليل " + index +
                        " من " + shortlist.size + " مرشحاً. النتيجة غير حاسمة."
                )
                return null
            }
            if (deep != null && (bestOverall == null || deep.score > bestOverall!!.score)) {
                bestOverall = deep
                bestScale = hypothesis.scale
            }
            onProgress?.invoke(80 + ((index + 1) * 19 / shortlist.size.coerceAtLeast(1)))
            onDiagnostic?.invoke(
                "V3: التحليل المعمق " + (index + 1) + "/" + shortlist.size +
                    "؛ أفضل score=" + fmt(bestOverall?.score ?: 0.0)
            )
        }

        val best = bestOverall
        val elapsed = (System.nanoTime() - started) / 1_000_000L
        if (best == null) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke(
                "V3: لم يظهر تطابق اجتاز Hamming+CRC16؛ رُفضت المطابقات التقريبية غير الموثقة؛ المكتمل " + hypothesesDone +
                    "/" + totalHypotheses + "؛ المتبقي 0؛ الزمن " + elapsed + "ms."
            )
            return null
        }
        if (best.score < MIN_SCORE || best.margin < MIN_MARGIN) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke(
                "V3: أدلة غير حاسمة؛ score=" + fmt(best.score) +
                    " margin=" + fmt(best.margin) + " cells=" + best.supported +
                    "/64 groups=" + best.groups + " scale=" + fmt(bestScale)
            )
            return null
        }

        onProgress?.invoke(100)
        onDiagnostic?.invoke(
            "V3: تطابق مرشح score=" + fmt(best.score) + " margin=" + fmt(best.margin) +
                " cells=" + best.supported + "/64 groups=" + best.groups +
                " blocks=" + best.blocks + " scale=" + fmt(bestScale) +
                " time=" + elapsed + "ms"
        )
        return Extraction(best.token, best.score, best.blocks, best.supported, best.groups, best.margin)
    }

    /** Samples one alignment, aggregates evidence by carrier cell, and ranks known tokens. */
    private fun evaluateHypothesis(
        image: FloatArray,
        width: Int,
        height: Int,
        offsetX: Int,
        offsetY: Int,
        scale: Double,
        sampleStride: Int,
        tokens: List<Pair<Long, Long>>,
        transform: Basis,
        deadline: Long,
        softDecode: Boolean = true
    ): Candidate? {
        val span = N * scale
        val blocksX = ((width - offsetX) / span).toInt()
        val blocksY = ((height - offsetY) / span).toInt()
        if (blocksX < 6 || blocksY < 6) return null

        val sums = DoubleArray(CELLS)
        val weights = DoubleArray(CELLS)
        val reusable = DoubleArray(N * N)
        var used = 0
        val stride = sampleStride.coerceAtLeast(1)
        var gy = 0
        while (gy < blocksY) {
            if (System.nanoTime() >= deadline) return null
            val top = offsetY + gy * span
            var gx = 0
            while (gx < blocksX) {
                val left = offsetX + gx * span
                if (sampleBlock(image, width, height, left, top, scale, reusable)) {
                    var diff = 0.0
                    for (i in reusable.indices) diff += reusable[i] * transform.kernel[i]
                    val value = kotlin.math.tanh(diff / 12.0)
                    val cell = (gy and 7) * N + (gx and 7)
                    val weight = abs(value).coerceAtLeast(0.025)
                    sums[cell] += value * weight
                    weights[cell] += weight
                    used++
                }
                gx += stride
            }
            gy += stride
        }
        if (used < MIN_SAMPLES) return null

        val evidence = DoubleArray(CELLS)
        var supported = 0
        for (i in 0 until CELLS) {
            if (weights[i] >= 0.10) {
                evidence[i] = sums[i] / weights[i]
                supported++
            }
        }
        if (supported < MIN_SUPPORTED_CELLS) return null

        val phaseCandidates = ArrayList<PhaseCandidate>(MAX_PHASES_FOR_SOFT_DECODE)
        for (tilePhaseY in 0 until N) {
            val groupsY = ((blocksY - 1 + tilePhaseY) / N) + 1
            for (tilePhaseX in 0 until N) {
                val groupsX = ((blocksX - 1 + tilePhaseX) / N) + 1
                val groups = groupsX * groupsY
                if (groups < MIN_SPATIAL_GROUPS) continue
                // Stage 1 of phase selection is deliberately cheap: rank every
                // viable phase by soft evidence, without assigning an identity.
                val candidate = rankTokensRotated(
                    evidence, weights, used, supported, groups,
                    tilePhaseX, tilePhaseY, tokens, allowSoftDecode = false
                ) ?: continue
                phaseCandidates.add(PhaseCandidate(candidate, tilePhaseX, tilePhaseY))
                phaseCandidates.sortByDescending { it.candidate.score }
                if (phaseCandidates.size > if (softDecode) MAX_PHASES_FOR_SOFT_DECODE else 1) {
                    phaseCandidates.removeAt(phaseCandidates.lastIndex)
                }
            }
        }
        if (phaseCandidates.isEmpty()) return null
        if (!softDecode) return phaseCandidates.first().candidate

        // Do not commit to the single highest approximate phase. Re-run the
        // CRC-constrained decoder on several independently ranked phases so
        // small resampling shifts cannot discard the true carrier alignment.
        var bestDecoded: Candidate? = null
        for (phase in phaseCandidates) {
            if (System.nanoTime() >= deadline) return bestDecoded
            val decoded = rankTokensRotated(
                evidence, weights, used, supported, phase.candidate.groups,
                phase.phaseX, phase.phaseY, tokens, allowSoftDecode = true
            ) ?: continue
            if (bestDecoded == null || decoded.score > bestDecoded!!.score) {
                bestDecoded = decoded
            }
        }
        return bestDecoded
    }

    /**
     * Resolves the unknown tile phase and ranks only registered, CRC-encoded
     * codewords. Identity is accepted only after hard Hamming correction and CRC16 validation;
     * soft evidence ranks confidence but can never invent or substitute a recipient identity.
     */
    private fun rankTokensRotated(
        evidence: DoubleArray,
        weights: DoubleArray,
        blocks: Int,
        supported: Int,
        groups: Int,
        phaseX: Int,
        phaseY: Int,
        tokens: List<Pair<Long, Long>>,
        allowSoftDecode: Boolean
    ): Candidate? {
        val orderedEvidence = DoubleArray(CELLS)
        for (targetY in 0 until N) {
            val sourceY = (targetY - phaseY) and 7
            for (targetX in 0 until N) {
                val sourceX = (targetX - phaseX) and 7
                val target = targetY * N + targetX
                val source = sourceY * N + sourceX
                if (weights[source] < 0.10) return null
                orderedEvidence[target] = evidence[source]
            }
        }
        if (orderedEvidence[63] < 0.08) return null

        // First attempt the original hard-decision Hamming(7,4)+CRC16 path.
        var hardPayload = 0L
        for (group in 0 until 9) {
            val bits = IntArray(7) { i ->
                if (orderedEvidence[group * 7 + i] >= 0.0) 1 else 0
            }
            val s1 = bits[0] xor bits[2] xor bits[4] xor bits[6]
            val s2 = bits[1] xor bits[2] xor bits[5] xor bits[6]
            val s4 = bits[3] xor bits[4] xor bits[5] xor bits[6]
            val errorPosition = s1 + (s2 shl 1) + (s4 shl 2)
            if (errorPosition in 1..7) bits[errorPosition - 1] = bits[errorPosition - 1] xor 1
            val nibble = bits[2] or (bits[4] shl 1) or (bits[5] shl 2) or (bits[6] shl 3)
            hardPayload = hardPayload or (nibble.toLong() shl (group * 4))
        }
        val hardId = hardPayload and 0x000FFFFFL
        val hardCrc = ((hardPayload ushr 20) and 0xFFFFL).toInt()
        val hardCrcValid = hardId != 0L && hardCrc == crc16(hardId)
        val hardRegistered = if (hardCrcValid) {
            tokens.firstOrNull { (token, _) -> (token and 0x000FFFFFL) == hardId }
        } else null

        if (hardCrcValid) {
            // A CRC-valid carrier that is not in the registry must never be
            // reassigned to a different registered recipient.
            val registered = hardRegistered ?: return null
            var score = 0.0
            var secondScore = Double.NEGATIVE_INFINITY
            var bestToken = 0L
            var bestGroupSupport = 0
            for ((token, codeword) in tokens) {
                var tokenScore = 0.0
                var supportedGroups = 0
                for (group in 0 until 9) {
                    var groupScore = 0.0
                    for (bitInGroup in 0 until 7) {
                        val bit = group * 7 + bitInGroup
                        val expected = if (((codeword ushr bit) and 1L) != 0L) 1.0 else -1.0
                        groupScore += orderedEvidence[bit] * expected
                    }
                    groupScore /= 7.0
                    tokenScore += groupScore * 7.0
                    if (groupScore >= 0.05) supportedGroups++
                }
                tokenScore = (tokenScore + orderedEvidence[63]) / CELLS
                if (tokenScore > score || bestToken == 0L) {
                    secondScore = score.takeIf { bestToken != 0L } ?: Double.NEGATIVE_INFINITY
                    score = tokenScore
                    bestToken = token
                    bestGroupSupport = supportedGroups
                } else if (tokenScore > secondScore) {
                    secondScore = tokenScore
                }
            }
            if (bestToken != registered.first) return null
            val margin = if (secondScore.isFinite()) score - secondScore else score
            if (bestGroupSupport < 9 || score < MIN_SCORE || margin < MIN_MARGIN) return null
            return Candidate(bestToken, score, blocks, supported, groups, margin)
        }

        var softBestToken = 0L
        var softBestScore = Double.NEGATIVE_INFINITY
        var softSecondScore = Double.NEGATIVE_INFINITY
        var softGroupSupport = 0
        for ((token, codeword) in tokens) {
            var tokenScore = 0.0
            var supportedGroups = 0
            for (group in 0 until 9) {
                var groupScore = 0.0
                for (bitInGroup in 0 until 7) {
                    val bit = group * 7 + bitInGroup
                    val expected = if (((codeword ushr bit) and 1L) != 0L) 1.0 else -1.0
                    groupScore += orderedEvidence[bit] * expected
                }
                groupScore /= 7.0
                tokenScore += groupScore * 7.0
                if (groupScore >= 0.05) supportedGroups++
            }
            tokenScore = (tokenScore + orderedEvidence[63]) / CELLS
            if (tokenScore > softBestScore) {
                softSecondScore = softBestScore
                softBestScore = tokenScore
                softBestToken = token
                softGroupSupport = supportedGroups
            } else if (tokenScore > softSecondScore) {
                softSecondScore = tokenScore
            }
        }
        if (!softBestScore.isFinite()) return null
        val softMargin = if (softSecondScore.isFinite()) {
            softBestScore - softSecondScore
        } else softBestScore
        if (!allowSoftDecode) {
            return Candidate(
                softBestToken, softBestScore, blocks, supported, groups, softMargin
            )
        }
        if (softGroupSupport < 8) return null

        // Resampling can flip more than one hard bit in a Hamming group. In
        // that case, list-decode the observed soft evidence, but accept only
        // payloads whose *decoded* 20-bit ID passes the embedded CRC16.
        // This is materially different from choosing the nearest registry ID:
        // the registry is consulted only after a CRC-valid payload is recovered.
        data class Partial(val payload: Long, val score: Double)
        var beam = listOf(Partial(0L, 0.0))
        val groupBestScores = DoubleArray(9)
        for (group in 0 until 9) {
            val options = ArrayList<Pair<Int, Double>>(16)
            for (nibble in 0 until 16) {
                val d1 = nibble and 1
                val d2 = (nibble ushr 1) and 1
                val d3 = (nibble ushr 2) and 1
                val d4 = (nibble ushr 3) and 1
                val bits = intArrayOf(
                    d1 xor d2 xor d4, d1 xor d3 xor d4, d1,
                    d2 xor d3 xor d4, d2, d3, d4
                )
                var groupScore = 0.0
                for (i in 0 until 7) {
                    groupScore += orderedEvidence[group * 7 + i] *
                        if (bits[i] != 0) 1.0 else -1.0
                }
                options += nibble to groupScore
            }
            options.sortByDescending { it.second }
            groupBestScores[group] = options.first().second / 7.0
            val retained = options.take(4)
            val expanded = ArrayList<Partial>(beam.size * retained.size)
            for (partial in beam) {
                for ((nibble, groupScore) in retained) {
                    expanded += Partial(
                        partial.payload or (nibble.toLong() shl (group * 4)),
                        partial.score + groupScore
                    )
                }
            }
            beam = expanded.sortedByDescending { it.score }.take(256)
        }

        val groupSupport = groupBestScores.count { it >= 0.05 }
        if (groupSupport < 8) return null
        val registeredById = tokens.associateBy { it.first and 0x000FFFFFL }
        var bestDecoded: Partial? = null
        var bestRegisteredToken = 0L
        var secondDecodedScore = Double.NEGATIVE_INFINITY
        for (partial in beam) {
            val id = partial.payload and 0x000FFFFFL
            val storedCrc = ((partial.payload ushr 20) and 0xFFFFL).toInt()
            if (id == 0L || storedCrc != crc16(id)) continue
            val registered = registeredById[id] ?: continue
            if (bestDecoded == null || partial.score > bestDecoded!!.score) {
                if (bestDecoded != null) secondDecodedScore = bestDecoded!!.score
                bestDecoded = partial
                bestRegisteredToken = registered.first
            } else if (partial.score > secondDecodedScore) {
                secondDecodedScore = partial.score
            }
        }
        val decoded = bestDecoded ?: return null
        val decodedScore = (decoded.score + orderedEvidence[63]) / CELLS
        val margin = if (secondDecodedScore.isFinite()) {
            (decoded.score - secondDecodedScore) / CELLS
        } else decodedScore
        if (decodedScore < MIN_SCORE || margin < MIN_MARGIN) return null
        return Candidate(bestRegisteredToken, decodedScore, blocks, supported, groups, margin)
    }

    private fun rankTokens(
        evidence: DoubleArray,
        weights: DoubleArray,
        blocks: Int,
        supported: Int,
        groups: Int,
        tokens: List<Pair<Long, Long>>
    ): Candidate? {
        var topToken = 0L
        var topScore = Double.NEGATIVE_INFINITY
        var secondScore = Double.NEGATIVE_INFINITY
        for ((token, codeword) in tokens) {
            var score = 0.0
            var count = 0
            for (bit in 0 until CELLS) {
                if (weights[bit] < 0.10) continue
                val expected = if (((codeword ushr bit) and 1L) != 0L) 1.0 else -1.0
                score += evidence[bit] * expected
                count++
            }
            if (count == 0) continue
            score /= count
            if (score > topScore) {
                secondScore = topScore
                topScore = score
                topToken = token
            } else if (score > secondScore) {
                secondScore = score
            }
        }
        if (!topScore.isFinite()) return null
        val margin = if (secondScore.isFinite()) topScore - secondScore else topScore
        return Candidate(topToken, topScore, blocks, supported, groups, margin)
    }

    private fun sampleBlock(
        image: FloatArray, width: Int, height: Int,
        left: Double, top: Double, scale: Double, out: DoubleArray
    ): Boolean {
        for (y in 0 until N) for (x in 0 until N) {
            val px = left + (x + 0.5) * scale - 0.5
            val py = top + (y + 0.5) * scale - 0.5
            if (px < 0.0 || py < 0.0 || px > width - 1.0 || py > height - 1.0) return false
            val x0 = px.toInt()
            val y0 = py.toInt()
            val x1 = minOf(x0 + 1, width - 1)
            val y1 = minOf(y0 + 1, height - 1)
            val fx = px - x0
            val fy = py - y0
            val a = image[y0 * width + x0] * (1.0 - fx) + image[y0 * width + x1] * fx
            val b = image[y1 * width + x0] * (1.0 - fx) + image[y1 * width + x1] * fx
            out[y * N + x] = a * (1.0 - fy) + b * fy
        }
        return true
    }

    private fun encodeToken(token: Long): Long {
        val id = token and 0x000FFFFFL
        val payload = id or (crc16(id).toLong() shl 20)
        var word = 0L
        for (group in 0 until 9) {
            val nibble = ((payload ushr (group * 4)) and 0xFL).toInt()
            val d1 = nibble and 1
            val d2 = (nibble ushr 1) and 1
            val d3 = (nibble ushr 2) and 1
            val d4 = (nibble ushr 3) and 1
            val bits = intArrayOf(
                d1 xor d2 xor d4, d1 xor d3 xor d4, d1,
                d2 xor d3 xor d4, d2, d3, d4
            )
            for (i in bits.indices) if (bits[i] != 0) word = word or (1L shl (group * 7 + i))
        }
        return word or (1L shl 63)
    }

    private fun crc16(value: Long): Int {
        var crc = 0xFFFF
        for (shift in intArrayOf(16, 8, 0)) {
            crc = crc xor (((value ushr shift) and 0xFFL).toInt() shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) and 0xFFFF
                else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    private fun fmt(value: Double): String = String.format(java.util.Locale.US, "%.3f", value)
}
