package com.example.khatmpdf

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Multi-scale, crop-resilient screenshot synchronizer for the DCT carrier.
 * Searches scale, block phase and sequence offset, with or without the
 * protected PDF page width.
 */
internal data class ForensicDctGeometry(
    val pixelPhaseX: Int,
    val pixelPhaseY: Int,
    val sequenceRowStrideMod: Int,
    val sequenceOffset: Int,
    val scaleFactor: Float = 1.0f
)

internal data class ForensicDctSynchronizationResult(
    val geometry: ForensicDctGeometry,
    val extraction: ForensicDctCarrierExtraction,
    val verifiedRecipient: ForensicRecipientIdCodec.DecodedId,
    val hypothesesTested: Int
)

internal object ForensicDctGeometrySynchronizer {
    private const val CODED_BITS = 448

    fun synchronizeSpreadSpectrum(
        image: ForensicArgbRaster,
        rowStrideCandidates: IntArray = intArrayOf((image.width / 8).coerceIn(1, 447)),
        sequenceOffsetCandidates: IntArray = intArrayOf(0),
        phaseCandidatesX: IntArray = IntArray(8) { it },
        phaseCandidatesY: IntArray = IntArray(8) { it },
        maxHypotheses: Int = 100_000,
        cancellation: ForensicCancellationToken = ForensicCancellationToken()
    ): ForensicDctSynchronizationResult? {
        require(rowStrideCandidates.isNotEmpty())
        require(sequenceOffsetCandidates.isNotEmpty())
        require(phaseCandidatesX.isNotEmpty() && phaseCandidatesY.isNotEmpty())
        require(maxHypotheses > 0)
        require(rowStrideCandidates.all { it in 0 until 448 })
        require(sequenceOffsetCandidates.all { it in 0 until 448 })
        require(phaseCandidatesX.all { it in 0..7 })
        require(phaseCandidatesY.all { it in 0..7 })

        var tested = 0
        for (phaseY in phaseCandidatesY) {
            for (phaseX in phaseCandidatesX) {
                if (image.width - phaseX < 8 || image.height - phaseY < 8) continue
                val grid = ForensicDctCarrierCore.computeBlockScores(image, phaseX, phaseY, cancellation)
                for (rowStride in rowStrideCandidates) {
                    for (offset in sequenceOffsetCandidates) {
                        cancellation.throwIfCancelled()
                        if (tested >= maxHypotheses) return null
                        tested++
                        val extraction = grid.extractAt(rowStride, offset)
                        val decoded = extraction.decodeVerifiedPayload() ?: continue
                        return ForensicDctSynchronizationResult(
                            geometry = ForensicDctGeometry(phaseX, phaseY, rowStride, offset, 1.0f),
                            extraction = extraction,
                            verifiedRecipient = decoded,
                            hypothesesTested = tested
                        )
                    }
                }
            }
        }
        return null
    }

    private const val WINDOW = 1600          // أكبر ضلع يُحلَّل بعد إعادة المقياس
    private const val SCALE_STEP = 1.0025f   // خطأ المقياس الأكبر من ~0.3% يُفشل الاستخراج
    private const val CARRIERS = 8
    private val carrierU = intArrayOf(1, 1, 2, 2, 3, 1, 3, 2)
    private val carrierV = intArrayOf(1, 2, 1, 2, 1, 3, 2, 3)

    // عرض صفحات A4 وLetter (طولي وعرضي) عند معامل الرسم 2.25 المستخدم في الحماية
    private val standardPageWidths = intArrayOf(1338, 1377, 1894, 1782)
    private val screenWidths = intArrayOf(720, 1080, 1170, 1179, 1206, 1284, 1290, 1440)

    private val basis = Array(8) { k ->
        FloatArray(8) { n ->
            (sqrt((if (k == 0) 1.0 else 2.0) / 8.0) * cos(PI * (2 * n + 1) * k / 16.0)).toFloat()
        }
    }
    private val pnTable = FloatArray(CODED_BITS * CARRIERS) {
        ForensicDctCarrierCore.pn(it / CARRIERS, it % CARRIERS).toFloat()
    }
    private val positions = IntArray(CODED_BITS) {
        ForensicErrorCorrection.interleavedPosition(it, CODED_BITS)
    }

    /**
     * يبحث عن المقياس وطور الشبكة وإزاحة التسلسل معاً. القص لا يحتاج إلى تحديد موقعه
     * لأن كل الإزاحات الـ448 تُجرَّب. الصفحة المرجعية مطلوبة لعرضها فقط.
     *
     * @param referenceWidths عرض صفحات PDF المحمي بالبكسل، أو فارغة للبحث دون مرجع.
     * @param exhaustive عند false تُجرَّب المقاييس الأرجح فقط.
     */
    fun searchScales(
        screenshot: ForensicArgbRaster,
        referenceWidths: IntArray = IntArray(0),
        exhaustive: Boolean = true,
        cancellation: ForensicCancellationToken = ForensicCancellationToken(),
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): ForensicDctSynchronizationResult? {
        val width = screenshot.width
        val height = screenshot.height
        val luma = FloatArray(width * height) {
            val p = screenshot.pixels[it]
            0.299f * ((p ushr 16) and 0xff) + 0.587f * ((p ushr 8) and 0xff) + 0.114f * (p and 0xff)
        }
        val scales = candidateScales(width, referenceWidths, exhaustive)
        val heapThreads = (Runtime.getRuntime().maxMemory() / (160L * 1024 * 1024)).toInt()
        val threads = min(Runtime.getRuntime().availableProcessors() - 1, min(heapThreads, 4)).coerceAtLeast(1)
        val pool = Executors.newFixedThreadPool(threads)
        try {
            var done = 0
            for (batch in scales.chunked(threads)) {
                cancellation.throwIfCancelled()
                val tasks = batch.map { scale ->
                    Callable { tryScale(luma, width, height, scale, referenceWidths, cancellation) }
                }
                val results = try {
                    pool.invokeAll(tasks).map { it.get() }
                } catch (error: ExecutionException) {
                    throw error.cause ?: error
                }
                done += batch.size
                onProgress(done, scales.size)
                results.firstOrNull { it != null }?.let {
                    return it.copy(hypothesesTested = done * 64 * CODED_BITS)
                }
            }
            return null
        } finally {
            pool.shutdownNow()
        }
    }

    /** المقاييس مرتبة من الأرجح إلى الأقل ترجيحاً دون تكرار. */
    private fun candidateScales(shotWidth: Int, referenceWidths: IntArray, exhaustive: Boolean): List<Float> {
        val pages = if (referenceWidths.isNotEmpty()) referenceWidths else standardPageWidths
        val out = mutableListOf<Float>()
        fun add(scale: Float) {
            if (scale < 0.35f || scale > 1.5f) return
            if (out.none { abs(it - scale) / scale < 0.001f }) out.add(scale)
        }
        fun around(scale: Float) {
            add(scale); add(scale * SCALE_STEP); add(scale / SCALE_STEP)
        }
        around(1f)
        for (page in pages) around(shotWidth.toFloat() / page)
        for (page in pages) for (screen in screenWidths) add(screen.toFloat() / page)
        if (exhaustive) {
            val centre = (shotWidth.toFloat() / pages[0]).coerceIn(0.5f, 1.2f)
            val steps = (ln(1.5 / 0.35) / ln(SCALE_STEP.toDouble())).toInt()
            var scale = 0.35f
            val grid = FloatArray(steps) { val value = scale; scale *= SCALE_STEP; value }
            grid.sortedBy { abs(ln(it / centre)) }.forEach { add(it) }
        }
        return out
    }

    private fun tryScale(
        shot: FloatArray, shotW: Int, shotH: Int, scale: Float,
        referenceWidths: IntArray, cancellation: ForensicCancellationToken
    ): ForensicDctSynchronizationResult? {
        val w = min(WINDOW, (shotW / scale).toInt())
        val h = min(WINDOW, (shotH / scale).toInt())
        if (w < 64 || h < 64) return null
        val image = resample(shot, shotW, shotH, scale, w, h)

        val strides = linkedSetOf<Int>()
        if (referenceWidths.isNotEmpty()) {
            referenceWidths.forEach { strides.add((it / 8) % CODED_BITS) }
        } else {
            strides.add(((shotW / scale).roundToInt() / 8) % CODED_BITS)
            standardPageWidths.forEach { strides.add((it / 8) % CODED_BITS) }
        }

        // تحويل أفقي مرة واحدة لكل البكسلات ثم يُعاد استخدامه في الأطوار الـ64
        val rowW = w - 7
        val horizontal = Array(3) { u ->
            val b = basis[u + 1]
            val plane = FloatArray(rowW * h)
            for (y in 0 until h) {
                if (y % 64 == 0) cancellation.throwIfCancelled()
                for (x in 0 until rowW) {
                    val i = y * w + x
                    plane[y * rowW + x] = image[i] * b[0] + image[i + 1] * b[1] + image[i + 2] * b[2] +
                        image[i + 3] * b[3] + image[i + 4] * b[4] + image[i + 5] * b[5] +
                        image[i + 6] * b[6] + image[i + 7] * b[7]
                }
            }
            plane
        }

        val coefficients = FloatArray((w / 8) * (h / 8) * CARRIERS)
        val folded = FloatArray(CODED_BITS * CARRIERS)
        for (phaseY in 0..7) for (phaseX in 0..7) {
            cancellation.throwIfCancelled()
            val wide = (w - phaseX) / 8
            val high = (h - phaseY) / 8
            var k = 0
            for (by in 0 until high) for (bx in 0 until wide) {
                var i = (phaseY + by * 8) * rowW + phaseX + bx * 8
                for (c in 0 until CARRIERS) coefficients[k + c] = 0f
                for (row in 0 until 8) {
                    for (c in 0 until CARRIERS) {
                        coefficients[k + c] += basis[carrierV[c]][row] * horizontal[carrierU[c] - 1][i]
                    }
                    i += rowW
                }
                k += CARRIERS
            }
            for (stride in strides) {
                folded.fill(0f)
                var index = 0
                for (by in 0 until high) {
                    var residue = (by * stride) % CODED_BITS
                    for (bx in 0 until wide) {
                        val target = residue * CARRIERS
                        for (c in 0 until CARRIERS) folded[target + c] += coefficients[index + c]
                        index += CARRIERS
                        residue++
                        if (residue == CODED_BITS) residue = 0
                    }
                }
                for (offset in 0 until CODED_BITS) {
                    if (!isPlausible(folded, offset)) continue
                    val evidence = DoubleArray(CODED_BITS) { evidenceAt(folded, offset, it).toDouble() }
                    val extraction = ForensicDctCarrierExtraction(
                        ForensicDctChannel.SPREAD_SPECTRUM, evidence, wide * high
                    )
                    val decoded = extraction.decodeVerifiedPayload() ?: continue
                    return ForensicDctSynchronizationResult(
                        geometry = ForensicDctGeometry(phaseX, phaseY, stride, offset, scale),
                        extraction = extraction,
                        verifiedRecipient = decoded,
                        hypothesesTested = 0
                    )
                }
            }
        }
        return null
    }

    /** يرفض الإزاحة الخاطئة مبكراً بعد بضعة بتات دون أي حجز للذاكرة. */
    private fun isPlausible(folded: FloatArray, offset: Int): Boolean {
        var corrected = 0
        val copies = ForensicErrorCorrection.REPETITIONS
        for (bit in 0 until CODED_BITS / copies) {
            var ones = 0
            for (copy in 0 until copies) {
                if (evidenceAt(folded, offset, positions[bit * copies + copy]) > 0f) ones++
            }
            corrected += min(ones, copies - ones)
            if (corrected > ForensicErrorCorrection.MAX_CORRECTED_COPIES) return false
        }
        return true
    }

    private fun evidenceAt(folded: FloatArray, offset: Int, sequence: Int): Float {
        var residue = sequence - offset
        if (residue < 0) residue += CODED_BITS
        val f = residue * CARRIERS
        val s = sequence * CARRIERS
        var sum = 0f
        for (c in 0 until CARRIERS) sum += folded[f + c] * pnTable[s + c]
        return sum
    }

    /** يعيد منتصف اللقطة إلى المقياس الأصلي بمعامل دقيق (دون تقريب الأبعاد). */
    private fun resample(
        source: FloatArray, sourceW: Int, sourceH: Int, scale: Float, w: Int, h: Int
    ): FloatArray {
        val originX = (sourceW - w * scale) / 2f
        val originY = (sourceH - h * scale) / 2f
        val x0 = IntArray(w)
        val wx = FloatArray(w)
        for (x in 0 until w) {
            val fx = (originX + (x + 0.5f) * scale - 0.5f).coerceIn(0f, (sourceW - 1).toFloat())
            x0[x] = fx.toInt()
            wx[x] = fx - x0[x]
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            val fy = (originY + (y + 0.5f) * scale - 0.5f).coerceIn(0f, (sourceH - 1).toFloat())
            val y0 = fy.toInt()
            val wy = fy - y0
            val row0 = y0 * sourceW
            val row1 = min(y0 + 1, sourceH - 1) * sourceW
            for (x in 0 until w) {
                val left = x0[x]
                val right = min(left + 1, sourceW - 1)
                val top = source[row0 + left] + (source[row0 + right] - source[row0 + left]) * wx[x]
                val bottom = source[row1 + left] + (source[row1 + right] - source[row1 + left]) * wx[x]
                out[y * w + x] = top + (bottom - top) * wy
            }
        }
        return out
    }
}
