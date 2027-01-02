package com.example.khatmpdf

import kotlin.math.abs
import kotlin.math.sqrt

/** يحدد زوايا الورقة بخطوط Hough على حواف صورة مصغرة. */
internal object DocumentDetector {
    private class Line(val r: Int, val t: Float, val votes: Int)

    /** النتيجة: 8 قيم (أعلى يسار، أعلى يمين، أسفل يمين، أسفل يسار) أو null. */
    fun detect(source: IntArray, w: Int, h: Int): FloatArray? {
        // تنعيم يزيل ضجيج الخلفية قبل حساب الحواف
        val gray = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            var sum = 0
            for (dy in -1..1) for (dx in -1..1) sum += source[(y + dy).coerceIn(0, h - 1) * w + (x + dx).coerceIn(0, w - 1)]
            sum / 9
        }
        brightRegion(gray, w, h)?.let { return it }
        val horizontal = BooleanArray(w * h)
        val vertical = BooleanArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            fun g(dx: Int, dy: Int) = gray[(y + dy) * w + x + dx]
            val gx = g(1, -1) + 2 * g(1, 0) + g(1, 1) - g(-1, -1) - 2 * g(-1, 0) - g(-1, 1)
            val gy = g(-1, 1) + 2 * g(0, 1) + g(1, 1) - g(-1, -1) - 2 * g(0, -1) - g(1, -1)
            if (abs(gy) > 36 && abs(gy) > abs(gx)) horizontal[y * w + x] = true
            if (abs(gx) > 36 && abs(gx) >= abs(gy)) vertical[y * w + x] = true
        }
        val hs = lines(horizontal, w, h, true)
        val vs = lines(vertical, w, h, false)
        var best: FloatArray? = null
        var bestScore = 0f
        for (a in hs) for (b in hs) {
            if (b.r - a.r < h / 4) continue
            for (c in vs) for (d in vs) {
                if (d.r - c.r < w / 4) continue
                val q = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
                listOf(a to c, a to d, b to d, b to c).forEachIndexed { i, (l, s) ->
                    val x = (s.r + s.t * (l.r - l.t * w / 2 - h / 2)) / (1 - s.t * l.t)
                    q[i * 2] = x
                    q[i * 2 + 1] = l.r + l.t * (x - w / 2)
                }
                if ((0 until 8).any { q[it] < -4 || q[it] > (if (it % 2 == 0) w else h) + 4 }) continue
                var area = 0f
                for (i in 0 until 4) {
                    val j = (i + 1) % 4
                    area += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1]
                }
                val ratio = area / 2 / (w * h)
                if (ratio < 0.2f) continue
                var support = 1f
                var total = 0f
                for (i in 0 until 4) {
                    val map = if (i % 2 == 0) horizontal else vertical
                    var hit = 0
                    for (k in 1..40) {
                        val j = (i + 1) % 4
                        val x = (q[i * 2] + (q[j * 2] - q[i * 2]) * k / 41).toInt()
                        val y = (q[i * 2 + 1] + (q[j * 2 + 1] - q[i * 2 + 1]) * k / 41).toInt()
                        if ((-2..2).any { o ->
                                val px = if (i % 2 == 0) x else x + o
                                val py = if (i % 2 == 0) y + o else y
                                px in 0 until w && py in 0 until h && map[py * w + px]
                            }) hit++
                    }
                    support = minOf(support, hit / 40f)
                    total += hit / 160f
                }
                val score = total * sqrt(ratio)
                if (support > 0.25f && total > 0.5f && score > bestScore) { bestScore = score; best = q }
            }
        }
        return best
    }

    /** الورقة أفتح من خلفيتها: عتبة Otsu ثم أكبر منطقة متصلة وأطرافها الأربعة. */
    private fun brightRegion(gray: IntArray, w: Int, h: Int): FloatArray? {
        val histogram = IntArray(256)
        gray.forEach { histogram[it]++ }
        val total = gray.indices.sumOf { gray[it].toLong() }
        var below = 0
        var sumBelow = 0L
        var best = 0.0
        var threshold = 128
        for (t in 0 until 255) {
            below += histogram[t]
            sumBelow += t.toLong() * histogram[t]
            val above = gray.size - below
            if (below == 0 || above == 0) continue
            val gap = sumBelow.toDouble() / below - (total - sumBelow).toDouble() / above
            if (below.toDouble() * above * gap * gap > best) {
                best = below.toDouble() * above * gap * gap
                threshold = t
            }
        }
        val seen = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var size = 0
        var quad: IntArray? = null
        for (start in gray.indices) {
            if (seen[start] || gray[start] <= threshold) continue
            var head = 0
            var tail = 1
            queue[0] = start
            seen[start] = true
            val ends = intArrayOf(start, start, start, start)
            fun key(p: Int, k: Int): Int {
                val x = p % w
                val y = p / w
                return when (k) { 0 -> -x - y; 1 -> x - y; 2 -> x + y; else -> y - x }
            }
            while (head < tail) {
                val p = queue[head++]
                for (k in 0 until 4) if (key(p, k) > key(ends[k], k)) ends[k] = p
                for (n in intArrayOf(if (p % w > 0) p - 1 else -1, if (p % w < w - 1) p + 1 else -1, p - w, p + w)) {
                    if (n in gray.indices && !seen[n] && gray[n] > threshold) {
                        seen[n] = true
                        queue[tail++] = n
                    }
                }
            }
            if (tail > size) { size = tail; quad = ends }
        }
        val ends = quad ?: return null
        val q = FloatArray(8) { (if (it % 2 == 0) ends[it / 2] % w else ends[it / 2] / w).toFloat() }
        var area = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            area += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1]
        }
        area /= 2
        // تُقبل فقط إن كانت المنطقة رباعية ممتلئة ولا تغطي الصورة كلها
        return q.takeIf { area > w * h * 0.15f && area < w * h * 0.95f && size / area in 0.75f..1.12f }
    }

    private fun lines(map: BooleanArray, w: Int, h: Int, horizontal: Boolean): List<Line> {
        val size = if (horizontal) h else w
        val found = mutableListOf<Line>()
        val acc = Array(31) { IntArray(size) }
        for (y in 0 until h) for (x in 0 until w) {
            if (!map[y * w + x]) continue
            for (i in 0 until 31) {
                val t = (i - 15) * 0.025f
                val r = (if (horizontal) y - t * (x - w / 2) else x - t * (y - h / 2)).toInt()
                if (r in 0 until size) acc[i][r]++
            }
        }
        repeat(10) {
            var bi = 0
            var br = 0
            for (i in 0 until 31) for (r in 0 until size) if (acc[i][r] > acc[bi][br]) { bi = i; br = r }
            if (acc[bi][br] < (if (horizontal) w else h) / 6) return@repeat
            found.add(Line(br, (bi - 15) * 0.025f, acc[bi][br]))
            for (i in 0 until 31) for (r in maxOf(0, br - 8)..minOf(size - 1, br + 8)) acc[i][r] = 0
        }
        return found
    }
}
