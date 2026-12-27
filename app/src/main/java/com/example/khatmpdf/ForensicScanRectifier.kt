package com.example.khatmpdf

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * استخراج البصمة من صورة ممسوحة ضوئياً بمقارنتها بالمرجع المحمي:
 * تقدير الميل، ثم مطابقة رقع صغيرة، ثم تقويم المنظور وانحناء الورقة.
 */
internal object ForensicScanRectifier {
    private const val CODED_BITS = 448
    private const val CARRIERS = 8
    private const val MAX_DISAGREEMENT = 125

    private val carrierU = intArrayOf(1, 1, 2, 2, 3, 1, 3, 2)
    private val carrierV = intArrayOf(1, 2, 1, 2, 1, 3, 2, 3)
    private val basis = Array(8) { k ->
        FloatArray(8) { n ->
            (sqrt((if (k == 0) 1.0 else 2.0) / 8.0) * cos(PI * (2 * n + 1) * k / 16.0)).toFloat()
        }
    }

    /** تحويل من إحداثيات المرجع إلى إحداثيات الصورة الممسوحة. */
    private class Homography(val h: DoubleArray) {
        fun x(u: Float, v: Float): Float = ((h[0] * u + h[1] * v + h[2]) / (h[6] * u + h[7] * v + 1.0)).toFloat()
        fun y(u: Float, v: Float): Float = ((h[3] * u + h[4] * v + h[5]) / (h[6] * u + h[7] * v + 1.0)).toFloat()
    }

    private class Match(val u: Float, val v: Float, val x: Float, val y: Float, val score: Float)

    fun extract(
        shot: ForensicLuma,
        page: ForensicLuma,
        cancellation: ForensicCancellationToken,
        onEvidence: (DoubleArray) -> Unit = {}
    ): ForensicDctSynchronizationResult? {
        val skew = estimateSkew(shot, cancellation)
        val angles = if (abs(skew) < 0.15f) floatArrayOf(0f) else floatArrayOf(skew, 0f)
        for (angle in angles) {
            cancellation.throwIfCancelled()
            val straight = if (angle == 0f) shot else rotate(shot, angle)
            val alignment = ForensicReferenceRegistration.align(straight, page, cancellation) ?: continue
            if (alignment.score < 0.08f) continue
            val start = initial(shot, alignment, angle)
            val (homography, matches) = refine(shot, page, start, cancellation) ?: continue
            decode(shot, page, homography, matches, alignment.scale, cancellation, onEvidence)?.let { return it }
        }
        return null
    }

    /** الزاوية التي تجعل أسطر النص أفقية (أقصى تركيز لحواف الصفوف). */
    private fun estimateSkew(shot: ForensicLuma, cancellation: ForensicCancellationToken): Float {
        val factor = min(1f, 600f / max(shot.width, shot.height))
        val small = shot.resize((shot.width * factor).toInt(), (shot.height * factor).toInt())
        var xs = IntArray(1024)
        var ys = IntArray(1024)
        var ws = FloatArray(1024)
        var count = 0
        for (y in 0 until small.height - 1) for (x in 0 until small.width) {
            val edge = abs(small.data[(y + 1) * small.width + x] - small.data[y * small.width + x])
            if (edge < 30f) continue
            if (count == xs.size) {
                xs = xs.copyOf(count * 2); ys = ys.copyOf(count * 2); ws = ws.copyOf(count * 2)
            }
            xs[count] = x; ys[count] = y; ws[count] = edge; count++
        }
        var best = 0.0
        var bestAngle = 0f
        val offset = small.width
        val histogram = DoubleArray(small.height + 2 * offset + 2)
        for (step in -40..40) {
            cancellation.throwIfCancelled()
            val angle = step * 0.2f
            val slope = tan(angle * PI / 180.0).toFloat()
            histogram.fill(0.0)
            for (i in 0 until count) histogram[(ys[i] - xs[i] * slope).roundToInt() + offset] += ws[i].toDouble()
            var sharpness = 0.0
            for (value in histogram) sharpness += value * value
            if (sharpness > best) { best = sharpness; bestAngle = angle }
        }
        return bestAngle
    }

    private fun rotate(source: ForensicLuma, degrees: Float): ForensicLuma {
        val c = cos(degrees * PI / 180.0).toFloat()
        val s = sin(degrees * PI / 180.0).toFloat()
        val cx = source.width / 2f
        val cy = source.height / 2f
        val out = FloatArray(source.width * source.height)
        for (y in 0 until source.height) for (x in 0 until source.width) {
            val px = cx + c * (x - cx) - s * (y - cy)
            val py = cy + s * (x - cx) + c * (y - cy)
            out[y * source.width + x] =
                if (px < 0f || py < 0f || px > source.width - 1 || py > source.height - 1) 255f
                else source.sample(px, py)
        }
        return ForensicLuma(source.width, source.height, out)
    }

    private fun initial(shot: ForensicLuma, a: ForensicAlignment, degrees: Float): Homography {
        val c = cos(degrees * PI / 180.0)
        val s = sin(degrees * PI / 180.0)
        val cx = shot.width / 2.0
        val cy = shot.height / 2.0
        val ox = cx - a.scale * a.centreX
        val oy = cy - a.scale * a.centreY
        val tx = cx - c * cx + s * cy
        val ty = cy - s * cx - c * cy
        return Homography(doubleArrayOf(
            c * a.scale, -s * a.scale, c * ox - s * oy + tx,
            s * a.scale, c * a.scale, s * ox + c * oy + ty,
            0.0, 0.0
        ))
    }

    private fun refine(
        shot: ForensicLuma, page: ForensicLuma, start: Homography,
        cancellation: ForensicCancellationToken
    ): Pair<Homography, List<Match>>? {
        val unit = max(1f, page.width / 1338f)
        val spacing = max(90, page.width / 15)
        var current = start
        var kept: List<Match> = emptyList()
        val radii = floatArrayOf(24f, 10f, 4f)
        val steps = floatArrayOf(3f, 1.5f, 1f)
        for (pass in 0 until 3) {
            val matches = mutableListOf<Match>()
            var v = spacing * 2 / 3
            while (v < page.height - spacing * 2 / 3) {
                var u = spacing * 2 / 3
                while (u < page.width - spacing * 2 / 3) {
                    cancellation.throwIfCancelled()
                    matchPatch(shot, page, current, u, v, radii[pass] * unit, steps[pass] * unit, unit)
                        ?.let { if (it.score > 0.4f) matches.add(it) }
                    u += spacing
                }
                v += spacing
            }
            if (matches.size < 8) return null
            var inliers: List<Match> = matches
            repeat(5) {
                current = fit(inliers, page) ?: return null
                val errors = FloatArray(matches.size) {
                    val m = matches[it]
                    hypot(current.x(m.u, m.v) - m.x, current.y(m.u, m.v) - m.y)
                }
                val limit = max(2f * unit, errors.sortedArray()[errors.size * 7 / 10] * 1.5f)
                inliers = matches.filterIndexed { index, _ -> errors[index] <= limit }
                if (inliers.size < 8) return null
            }
            kept = inliers
        }
        return current to kept
    }

    /** يبحث عن أفضل إزاحة لرقعة من المرجع حول موضعها المتوقع. */
    private fun matchPatch(
        shot: ForensicLuma, page: ForensicLuma, h: Homography,
        u: Int, v: Int, radius: Float, step: Float, unit: Float
    ): Match? {
        val half = (40 * unit).toInt()
        val stride = max(2, (2 * unit).toInt())
        if (u - half < 0 || v - half < 0 || u + half >= page.width || v + half >= page.height) return null
        val cx = h.x(u.toFloat(), v.toFloat())
        val cy = h.y(u.toFloat(), v.toFloat())
        if (cx < 0f || cy < 0f || cx >= shot.width || cy >= shot.height) return null
        val side = (2 * half + stride - 1) / stride
        val template = FloatArray(side * side)
        val px = FloatArray(side * side)
        val py = FloatArray(side * side)
        var mean = 0f
        for (j in 0 until side) for (i in 0 until side) {
            val k = j * side + i
            val x = u - half + i * stride
            val y = v - half + j * stride
            template[k] = page.data[y * page.width + x]
            px[k] = h.x(x.toFloat(), y.toFloat())
            py[k] = h.y(x.toFloat(), y.toFloat())
            mean += template[k]
        }
        mean /= template.size
        var energy = 0f
        for (k in template.indices) { template[k] -= mean; energy += template[k] * template[k] }
        val norm = sqrt(energy)
        if (norm < 250f) return null // رقعة فارغة لا تحدد موضعاً

        // الإزاحة بوحدات المرجع، ومعامل التحويل المحلي ينقلها إلى الصورة الممسوحة
        val dxdu = (h.x(u + 1f, v.toFloat()) - h.x(u - 1f, v.toFloat())) / 2f
        val dydu = (h.y(u + 1f, v.toFloat()) - h.y(u - 1f, v.toFloat())) / 2f
        val dxdv = (h.x(u.toFloat(), v + 1f) - h.x(u.toFloat(), v - 1f)) / 2f
        val dydv = (h.y(u.toFloat(), v + 1f) - h.y(u.toFloat(), v - 1f)) / 2f

        val n = (radius / step).roundToInt()
        val size = 2 * n + 1
        val scores = FloatArray(size * size)
        var best = 0
        for (j in 0 until size) for (i in 0 until size) {
            val du = (i - n) * step
            val dv = (j - n) * step
            val sx = dxdu * du + dxdv * dv
            val sy = dydu * du + dydv * dv
            // Double ضروري: في صور المسح البيضاء الساطعة تضيع دقة Float فتُطابق الرقع خطأً
            var sum = 0.0
            var squares = 0.0
            var dot = 0.0
            for (k in template.indices) {
                val value = shot.sample(px[k] + sx, py[k] + sy).toDouble()
                sum += value
                squares += value * value
                dot += template[k] * value
            }
            val index = j * size + i
            scores[index] = (dot / (norm * sqrt(max(squares - sum * sum / template.size, 1.0)))).toFloat()
            if (scores[index] > scores[best]) best = index
        }
        val bi = best % size
        val bj = best / size
        fun peak(a: Float, b: Float, c: Float): Float {
            val d = a - 2f * b + c
            return if (d >= 0f) 0f else 0.5f * (a - c) / d
        }
        var du = (bi - n) * step
        var dv = (bj - n) * step
        if (bi in 1 until size - 1) du += step * peak(scores[best - 1], scores[best], scores[best + 1])
        if (bj in 1 until size - 1) dv += step * peak(scores[best - size], scores[best], scores[best + size])
        return Match(
            u.toFloat(), v.toFloat(),
            cx + dxdu * du + dxdv * dv, cy + dydu * du + dydv * dv,
            scores[best]
        )
    }

    /** مربعات صغرى موزونة للتحويل المنظوري بإحداثيات مطبَّعة. */
    private fun fit(matches: List<Match>, page: ForensicLuma): Homography? {
        val k = page.width.toDouble()
        val a = Array(8) { DoubleArray(9) }
        val row = DoubleArray(9)
        fun accumulate(weight: Double) {
            for (i in 0 until 8) for (j in 0 until 9) a[i][j] += weight * row[i] * row[j]
        }
        for (m in matches) {
            val u = m.u / k
            val v = m.v / k
            val x = m.x / k
            val y = m.y / k
            val w = m.score.toDouble() * m.score
            row[0] = u; row[1] = v; row[2] = 1.0; row[3] = 0.0; row[4] = 0.0; row[5] = 0.0
            row[6] = -x * u; row[7] = -x * v; row[8] = x
            accumulate(w)
            row[0] = 0.0; row[1] = 0.0; row[2] = 0.0; row[3] = u; row[4] = v; row[5] = 1.0
            row[6] = -y * u; row[7] = -y * v; row[8] = y
            accumulate(w)
        }
        for (column in 0 until 8) {
            var pivot = column
            for (r in column + 1 until 8) if (abs(a[r][column]) > abs(a[pivot][column])) pivot = r
            if (abs(a[pivot][column]) < 1e-12) return null
            val swap = a[column]; a[column] = a[pivot]; a[pivot] = swap
            for (r in 0 until 8) {
                if (r == column) continue
                val factor = a[r][column] / a[column][column]
                for (c in column until 9) a[r][c] -= factor * a[column][c]
            }
        }
        val s = DoubleArray(8) { a[it][8] / a[it][it] }
        return Homography(doubleArrayOf(s[0], s[1], s[2] * k, s[3], s[4], s[5] * k, s[6] / k, s[7] / k))
    }

    private fun decode(
        shot: ForensicLuma, page: ForensicLuma, h: Homography, matches: List<Match>,
        scale: Float, cancellation: ForensicCancellationToken, onEvidence: (DoubleArray) -> Unit
    ): ForensicDctSynchronizationResult? {
        val wide = page.width / 8
        val high = page.height / 8
        // انحراف محلي متبقٍّ (انحناء الورقة) يُستوفى من الرقع المجاورة
        val sigma = max(90, page.width / 15).toFloat()
        val rx = FloatArray(wide * high)
        val ry = FloatArray(wide * high)
        for (by in 0 until high) {
            cancellation.throwIfCancelled()
            for (bx in 0 until wide) {
                var total = 1e-9f
                var sx = 0f
                var sy = 0f
                for (m in matches) {
                    val du = bx * 8 + 4 - m.u
                    val dv = by * 8 + 4 - m.v
                    val distance = du * du + dv * dv
                    if (distance > 9f * sigma * sigma) continue
                    val w = exp(-distance / (2f * sigma * sigma))
                    total += w
                    sx += w * (m.x - h.x(m.u, m.v))
                    sy += w * (m.y - h.y(m.u, m.v))
                }
                rx[by * wide + bx] = sx / total
                ry[by * wide + bx] = sy / total
            }
        }
        val rowStride = wide % CODED_BITS
        val nudges = floatArrayOf(0f, -0.5f, 0.5f)
        val block = FloatArray(64)
        val rows = FloatArray(24)
        var tested = 0
        for (local in floatArrayOf(1f, 0f)) for (dy in nudges) for (dx in nudges) {
            cancellation.throwIfCancelled()
            tested++
            val evidence = DoubleArray(CODED_BITS)
            var used = 0
            // الكتل غير المبيضة تماماً: فلاتر المسح تمحو البصمة من الأبيض المشبع
            val textured = DoubleArray(CODED_BITS)
            var texturedUsed = 0
            for (by in 0 until high) for (bx in 0 until wide) {
                val shiftX = rx[by * wide + bx] * local
                val shiftY = ry[by * wide + bx] * local
                var inside = true
                var shotSum = 0f
                var pageSum = 0f
                for (j in 0 until 8) for (i in 0 until 8) {
                    val u = bx * 8 + i + 0.5f + dx
                    val v = by * 8 + j + 0.5f + dy
                    val x = h.x(u, v) + shiftX
                    val y = h.y(u, v) + shiftY
                    if (x < 0f || y < 0f || x >= shot.width - 1 || y >= shot.height - 1) inside = false
                    val value = shot.sample(x - 0.5f, y - 0.5f)
                    block[j * 8 + i] = value
                    shotSum += value
                    pageSum += page.data[(by * 8 + j) * page.width + bx * 8 + i]
                }
                if (!inside) continue
                var difference = 0f
                for (j in 0 until 8) for (i in 0 until 8) {
                    val reference = page.data[(by * 8 + j) * page.width + bx * 8 + i]
                    difference += abs((block[j * 8 + i] - shotSum / 64f) - (reference - pageSum / 64f))
                }
                if (difference > 45f * 64) continue
                for (u in 0 until 3) for (j in 0 until 8) {
                    var sum = 0f
                    for (i in 0 until 8) sum += block[j * 8 + i] * basis[u + 1][i]
                    rows[u * 8 + j] = sum
                }
                val sequence = (by * rowStride + bx) % CODED_BITS
                val keep = block.count { it >= 253f } < 32
                if (keep) texturedUsed++
                for (c in 0 until CARRIERS) {
                    var coefficient = 0f
                    for (j in 0 until 8) coefficient += basis[carrierV[c]][j] * rows[(carrierU[c] - 1) * 8 + j]
                    // تحديد أثر الحواف الحادة للنص
                    val value = coefficient.coerceIn(-60f, 60f) * ForensicDctCarrierCore.pn(sequence, c)
                    evidence[sequence] += value
                    if (keep) textured[sequence] += value
                }
                used++
            }
            if (tested == 1 && texturedUsed >= 300) onEvidence(textured)
            if (used < 300) continue
            val (chosen, decoded) = listOf(evidence, textured).firstNotNullOfOrNull { candidate ->
                ForensicErrorCorrection.decodeSoft(candidate, 8)
                    ?.takeIf { it.correctedCopies <= MAX_DISAGREEMENT }
                    ?.let { ForensicRecipientIdCodec.decode(it.payload) }
                    ?.let { candidate to it }
            } ?: continue
            return ForensicDctSynchronizationResult(
                geometry = ForensicDctGeometry(0, 0, rowStride, 0, scale),
                extraction = ForensicDctCarrierExtraction(ForensicDctChannel.SPREAD_SPECTRUM, chosen, used),
                verifiedRecipient = decoded,
                hypothesesTested = tested
            )
        }
        return null
    }
}
