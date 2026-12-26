package com.example.khatmpdf

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** صورة سطوع فقط. */
internal class ForensicLuma(val width: Int, val height: Int, val data: FloatArray) {
    fun sample(x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, (width - 1).toFloat())
        val cy = y.coerceIn(0f, (height - 1).toFloat())
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val x1 = min(x0 + 1, width - 1)
        val row0 = y0 * width
        val row1 = min(y0 + 1, height - 1) * width
        val fx = cx - x0
        val top = data[row0 + x0] + (data[row0 + x1] - data[row0 + x0]) * fx
        val bottom = data[row1 + x0] + (data[row1 + x1] - data[row1 + x0]) * fx
        return top + (bottom - top) * (cy - y0)
    }

    /** تصغير بمتوسط المساحة. */
    fun resize(newWidth: Int, newHeight: Int): ForensicLuma {
        val w = max(1, newWidth)
        val h = max(1, newHeight)
        val sx = width.toFloat() / w
        val sy = height.toFloat() / h
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            val top = (y * sy).toInt().coerceAtMost(height - 1)
            val bottom = ((y + 1) * sy).toInt().coerceIn(top + 1, height)
            for (x in 0 until w) {
                val left = (x * sx).toInt().coerceAtMost(width - 1)
                val right = ((x + 1) * sx).toInt().coerceIn(left + 1, width)
                var sum = 0f
                for (j in top until bottom) for (i in left until right) sum += data[j * width + i]
                out[y * w + x] = sum / ((bottom - top) * (right - left))
            }
        }
        return ForensicLuma(w, h, out)
    }

    /** تصغير بمعامل صحيح دقيق. */
    fun shrink(k: Int): ForensicLuma {
        if (k == 1) return this
        val w = width / k
        val h = height / k
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0f
            for (j in 0 until k) for (i in 0 until k) sum += data[(y * k + j) * width + x * k + i]
            out[y * w + x] = sum / (k * k)
        }
        return ForensicLuma(w, h, out)
    }

    companion object {
        fun from(raster: ForensicArgbRaster) = ForensicLuma(
            raster.width, raster.height,
            FloatArray(raster.width * raster.height) {
                val p = raster.pixels[it]
                0.299f * ((p ushr 16) and 0xff) + 0.587f * ((p ushr 8) and 0xff) + 0.114f * (p and 0xff)
            }
        )
    }
}

/** scale = بكسلات اللقطة لكل بكسل في الصفحة؛ (centreX, centreY) موضع مركز اللقطة في الصفحة. */
internal data class ForensicAlignment(
    val score: Float,
    val scale: Float,
    val centreX: Float,
    val centreY: Float
)

/**
 * يطابق محتوى اللقطة مع صفحة PDF لحساب المقياس والموقع مباشرة (دون قلب أو دوران)،
 * ثم يستخرج البصمة من هذه الهندسة وحدها بدلاً من تجربة مئات المقاييس.
 */
internal object ForensicReferenceRegistration {
    /** فوق هذه الدرجة تُعد اللقطة مطابقة للصفحة بثقة. */
    const val CONFIDENT_SCORE = 0.55f

    private const val CODED_BITS = 448
    private const val CARRIERS = 8
    private const val COARSE_WIDTH = 128
    private const val MAX_DISAGREEMENT = 125

    private class Region(val left: Float, val top: Float, val right: Float, val bottom: Float)

    private val carrierU = intArrayOf(1, 1, 2, 2, 3, 1, 3, 2)
    private val carrierV = intArrayOf(1, 2, 1, 2, 1, 3, 2, 3)
    private val basis = Array(8) { k ->
        FloatArray(8) { n ->
            (sqrt((if (k == 0) 1.0 else 2.0) / 8.0) * cos(PI * (2 * n + 1) * k / 16.0)).toFloat()
        }
    }

    fun align(
        shot: ForensicLuma,
        page: ForensicLuma,
        cancellation: ForensicCancellationToken
    ): ForensicAlignment? {
        val pageRegion = pageRegion(shot)
        // أشرطة عليا ووسطى وسفلى: يقع أحدها داخل الصفحة حتى مع خلفية عارض فاتحة
        val regions = listOfNotNull(
            Region(0.1f, 0.15f, 0.9f, 0.85f),
            Region(0.1f, 0.12f, 0.9f, 0.5f),
            Region(0.1f, 0.3f, 0.9f, 0.7f),
            Region(0.1f, 0.45f, 0.9f, 0.83f),
            pageRegion
        )
        val candidates = coarse(shot, page, regions, cancellation)
        val shots = intArrayOf(4, 2, 1).map { it to (shot.shrink(it) to page.shrink(it)) }
        val cache = HashMap<Region, List<Level>>()
        var best: ForensicAlignment? = null
        for ((candidate, region) in candidates) {
            val levels = cache.getOrPut(region) {
                shots.map { (k, images) -> Level(k, images.first, images.second, region) }
            }
            for (firstStep in floatArrayOf(2f, 6f)) {
                val refined = refine(candidate, levels, shot.width, shot.height, firstStep, cancellation)
                if (best == null || refined.score > best.score) best = refined
                if (refined.score > 0.9f) return best
            }
        }
        return best
    }

    /** أطول شريط فاتح أفقياً ثم رأسياً: يستبعد أشرطة الهاتف والتطبيق الداكنة. */
    private fun pageRegion(shot: ForensicLuma): Region? {
        fun longestRun(size: Int, bright: (Int) -> Boolean): Pair<Int, Int> {
            var start = -1
            var bestStart = 0
            var bestEnd = 0
            for (i in 0..size) {
                val on = i < size && bright(i)
                if (on && start < 0) start = i
                if (!on && start >= 0) {
                    if (i - start > bestEnd - bestStart) { bestStart = start; bestEnd = i }
                    start = -1
                }
            }
            return bestStart to bestEnd
        }
        val (top, bottom) = longestRun(shot.height) { y ->
            var n = 0
            for (x in 0 until shot.width) if (shot.data[y * shot.width + x] > 170f) n++
            n * 2 > shot.width
        }
        if (bottom - top <= 64) return null
        val (left, right) = longestRun(shot.width) { x ->
            var n = 0
            for (y in top until bottom) if (shot.data[y * shot.width + x] > 170f) n++
            n * 2 > bottom - top
        }
        if (right - left <= 64) return null
        val mx = (right - left) * 0.03f
        val my = (bottom - top) * 0.03f
        return Region(
            (left + mx) / shot.width, (top + my) / shot.height,
            (right - mx) / shot.width, (bottom - my) / shot.height
        )
    }

    /** بحث خشن بالارتباط المطبَّع على صور صغيرة جداً. */
    private fun coarse(
        shot: ForensicLuma, page: ForensicLuma, regions: List<Region>,
        cancellation: ForensicCancellationToken
    ): List<Pair<ForensicAlignment, Region>> {
        val factor = COARSE_WIDTH.toFloat() / page.width
        val small = page.resize(COARSE_WIDTH, (page.height * factor).roundToInt())
        val stride = small.width + 1
        val sums = DoubleArray(stride * (small.height + 1))
        val squares = DoubleArray(sums.size)
        for (y in 0 until small.height) for (x in 0 until small.width) {
            val v = small.data[y * small.width + x].toDouble()
            val i = (y + 1) * stride + x + 1
            sums[i] = v + sums[i - 1] + sums[i - stride] - sums[i - stride - 1]
            squares[i] = v * v + squares[i - 1] + squares[i - stride] - squares[i - stride - 1]
        }
        val scales = generateSequence(0.25f) { it * 1.04f }.takeWhile { it <= 2f }.toList()
        val threads = min(Runtime.getRuntime().availableProcessors() - 1, 4).coerceAtLeast(1)
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val tasks = scales.map { scale ->
                Callable {
                    cancellation.throwIfCancelled()
                    val tw = (shot.width / scale * factor).roundToInt()
                    val th = (shot.height / scale * factor).roundToInt()
                    val found = mutableListOf<Pair<ForensicAlignment, Region>>()
                    if (tw in 24..1024 && th in 24..2048) {
                        val template = shot.resize(tw, th)
                        for (region in regions) {
                            matchRegion(template, small, sums, squares, region, scale, factor, cancellation)
                                ?.let { found.add(it to region) }
                        }
                    }
                    found
                }
            }
            return pool.invokeAll(tasks).flatMap { it.get() }.sortedByDescending { it.first.score }.take(8)
        } catch (error: ExecutionException) {
            throw error.cause ?: error
        } finally {
            pool.shutdownNow()
        }
    }

    private fun matchRegion(
        template: ForensicLuma, page: ForensicLuma, sums: DoubleArray, squares: DoubleArray,
        region: Region, scale: Float, factor: Float, cancellation: ForensicCancellationToken
    ): ForensicAlignment? {
        val ax = (region.left * template.width).toInt()
        val ay = (region.top * template.height).toInt()
        val availableW = (region.right * template.width).toInt() - ax
        val availableH = (region.bottom * template.height).toInt() - ay
        val w = min(availableW, page.width)
        val h = min(availableH, page.height)
        if (w < 24 || h < 24) return null
        val x0 = ax + (availableW - w) / 2
        val y0 = ay + (availableH - h) / 2
        val t = FloatArray(w * h) { template.data[(y0 + it / w) * template.width + x0 + it % w] }
        val mean = t.average().toFloat()
        var energy = 0.0
        for (i in t.indices) { t[i] -= mean; energy += t[i] * t[i] }
        if (energy < 1.0) return null
        val stride = page.width + 1
        fun window(table: DoubleArray, x: Int, y: Int) =
            table[(y + h) * stride + x + w] - table[y * stride + x + w] -
                table[(y + h) * stride + x] + table[y * stride + x]
        var bestScore = -2.0
        var bestX = 0
        var bestY = 0
        for (y in 0..page.height - h) {
            cancellation.throwIfCancelled()
            for (x in 0..page.width - w) {
                var dot = 0f
                for (j in 0 until h) {
                    val row = (y + j) * page.width + x
                    val own = j * w
                    for (i in 0 until w) dot += t[own + i] * page.data[row + i]
                }
                val sum = window(sums, x, y)
                val variance = max(window(squares, x, y) - sum * sum / (w * h), 1.0)
                val score = dot / sqrt(energy * variance)
                if (score > bestScore) { bestScore = score; bestX = x; bestY = y }
            }
        }
        return ForensicAlignment(
            bestScore.toFloat(), scale,
            (bestX + template.width / 2f - x0) / factor,
            (bestY + template.height / 2f - y0) / factor
        )
    }

    /** نقاط الحواف القوية داخل منطقة الصفحة عند مستوى تصغير واحد. */
    private class Level(val k: Int, shot: ForensicLuma, val page: ForensicLuma, region: Region) {
        val px: IntArray
        val py: IntArray
        val values: FloatArray
        val norm: Float

        init {
            val x0 = (shot.width * region.left).toInt().coerceAtLeast(1)
            val x1 = (shot.width * region.right).toInt().coerceAtMost(shot.width - 1)
            val y0 = (shot.height * region.top).toInt().coerceAtLeast(1)
            val y1 = (shot.height * region.bottom).toInt().coerceAtMost(shot.height - 1)
            fun gradient(x: Int, y: Int): Int {
                val i = y * shot.width + x
                return ((abs(shot.data[i + 1] - shot.data[i - 1]) +
                    abs(shot.data[i + shot.width] - shot.data[i - shot.width])) / 2f).toInt().coerceIn(0, 255)
            }
            val histogram = IntArray(256)
            for (y in y0 until y1) for (x in x0 until x1) histogram[gradient(x, y)]++
            var threshold = 255
            var count = histogram[255]
            while (threshold > 1 && count < 12_000) { threshold--; count += histogram[threshold] }
            val step = max(1, count / 4_000)
            val xs = mutableListOf<Int>()
            val ys = mutableListOf<Int>()
            var seen = 0
            for (y in y0 until y1) for (x in x0 until x1) {
                if (gradient(x, y) >= threshold && seen++ % step == 0) { xs.add(x); ys.add(y) }
            }
            px = xs.toIntArray()
            py = ys.toIntArray()
            values = FloatArray(px.size) { shot.data[py[it] * shot.width + px[it]] }
            val mean = if (values.isEmpty()) 0f else values.average().toFloat()
            var energy = 0f
            for (i in values.indices) { values[i] -= mean; energy += values[i] * values[i] }
            norm = sqrt(energy)
        }

        fun score(scale: Float, cx: Float, cy: Float, shotW: Int, shotH: Int): Float {
            var sum = 0.0
            var squares = 0.0
            var dot = 0.0
            for (i in px.indices) {
                val x = cx + ((px[i] + 0.5f) * k - shotW / 2f) / scale
                val y = cy + ((py[i] + 0.5f) * k - shotH / 2f) / scale
                val v = page.sample(x / k - 0.5f, y / k - 0.5f).toDouble()
                sum += v
                squares += v * v
                dot += values[i] * v
            }
            if (px.size < 100) return 0f
            val variance = max(squares - sum * sum / px.size, 1.0)
            return (dot / (norm * sqrt(variance) + 1e-6)).toFloat()
        }
    }

    private fun refine(
        start: ForensicAlignment, levels: List<Level>, shotW: Int, shotH: Int,
        firstStep: Float, cancellation: ForensicCancellationToken
    ): ForensicAlignment {
        var scale = start.scale
        var cx = start.centreX
        var cy = start.centreY
        var best = 0f
        for (level in levels) {
            best = level.score(scale, cx, cy, shotW, shotH)
            var shift = firstStep * level.k
            var zoom = 0.002f * level.k
            var rounds = 0
            while ((shift > 0.08f * level.k || zoom > 0.0001f * level.k) && rounds++ < 200) {
                cancellation.throwIfCancelled()
                var moved = false
                for (move in 0 until 6) {
                    val sign = if (move % 2 == 0) 1f else -1f
                    val s = if (move / 2 == 0) scale * (1f + sign * zoom) else scale
                    val x = if (move / 2 == 1) cx + sign * shift else cx
                    val y = if (move / 2 == 2) cy + sign * shift else cy
                    val v = level.score(s, x, y, shotW, shotH)
                    if (v > best + 1e-6f) { best = v; scale = s; cx = x; cy = y; moved = true }
                }
                if (!moved) { shift /= 2f; zoom /= 2f }
            }
        }
        return ForensicAlignment(best, scale, cx, cy)
    }

    /** يستخرج البصمة عند الهندسة المحسوبة مع هامش صغير لخطأ التقدير. */
    fun extract(
        shot: ForensicLuma,
        page: ForensicLuma,
        alignment: ForensicAlignment,
        cancellation: ForensicCancellationToken
    ): ForensicDctSynchronizationResult? {
        val rowStride = (page.width / 8) % CODED_BITS
        val nudges = floatArrayOf(0f, -0.6f, 0.6f, -1.2f, 1.2f)
        var tested = 0
        for (zoom in floatArrayOf(0f, -0.001f, 0.001f)) for (dy in nudges) for (dx in nudges) {
            cancellation.throwIfCancelled()
            tested++
            val scale = alignment.scale * (1f + zoom)
            val cx = alignment.centreX + dx
            val cy = alignment.centreY + dy
            val bx0 = max(0, ceil((cx - shot.width / 2f / scale) / 8f).toInt())
            val bx1 = min(page.width / 8, floor((cx + shot.width / 2f / scale) / 8f).toInt())
            val by0 = max(0, ceil((cy - shot.height / 2f / scale) / 8f).toInt())
            val by1 = min(page.height / 8, floor((cy + shot.height / 2f / scale) / 8f).toInt())
            val evidence = DoubleArray(CODED_BITS)
            var used = 0
            val block = FloatArray(64)
            val rows = FloatArray(24)
            for (by in by0 until by1) for (bx in bx0 until bx1) {
                var difference = 0f
                for (j in 0 until 8) for (i in 0 until 8) {
                    val x = shot.width / 2f + (bx * 8 + i + 0.5f - cx) * scale - 0.5f
                    val y = shot.height / 2f + (by * 8 + j + 0.5f - cy) * scale - 0.5f
                    val v = shot.sample(x, y)
                    block[j * 8 + i] = v
                    difference += abs(v - page.data[(by * 8 + j) * page.width + bx * 8 + i])
                }
                // تجاهل الكتل المغطاة بعناصر واجهة أو كتابة فوق الصفحة
                if (difference > 40f * 64) continue
                for (u in 0 until 3) for (j in 0 until 8) {
                    var sum = 0f
                    for (i in 0 until 8) sum += block[j * 8 + i] * basis[u + 1][i]
                    rows[u * 8 + j] = sum
                }
                val sequence = (by * rowStride + bx) % CODED_BITS
                for (c in 0 until CARRIERS) {
                    var coefficient = 0f
                    for (j in 0 until 8) coefficient += basis[carrierV[c]][j] * rows[(carrierU[c] - 1) * 8 + j]
                    evidence[sequence] += coefficient * ForensicDctCarrierCore.pn(sequence, c)
                }
                used++
            }
            if (used < 300) continue
            val corrected = ForensicErrorCorrection.decodeSoft(evidence, 8) ?: continue
            if (corrected.correctedCopies > MAX_DISAGREEMENT) continue
            val decoded = ForensicRecipientIdCodec.decode(corrected.payload) ?: continue
            return ForensicDctSynchronizationResult(
                geometry = ForensicDctGeometry(0, 0, rowStride, 0, scale),
                extraction = ForensicDctCarrierExtraction(ForensicDctChannel.SPREAD_SPECTRUM, evidence, used),
                verifiedRecipient = decoded,
                hypothesesTested = tested
            )
        }
        return null
    }
}
