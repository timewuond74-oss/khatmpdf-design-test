package com.example.khatmpdf

import kotlin.math.abs
import kotlin.math.sqrt

/** يحدد زوايا الورقة بخطوط Hough على حواف صورة مصغرة. */
internal object DocumentDetector {
    private class Line(val r: Int, val t: Float, val votes: Int)

    /** النتيجة: 8 قيم (أعلى يسار، أعلى يمين، أسفل يمين، أسفل يسار) أو null. */
    fun detect(gray: IntArray, w: Int, h: Int): FloatArray? {
        val horizontal = BooleanArray(w * h)
        val vertical = BooleanArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            fun g(dx: Int, dy: Int) = gray[(y + dy) * w + x + dx]
            val gx = g(1, -1) + 2 * g(1, 0) + g(1, 1) - g(-1, -1) - 2 * g(-1, 0) - g(-1, 1)
            val gy = g(-1, 1) + 2 * g(0, 1) + g(1, 1) - g(-1, -1) - 2 * g(0, -1) - g(1, -1)
            if (abs(gy) > 60 && abs(gy) > abs(gx)) horizontal[y * w + x] = true
            if (abs(gx) > 60 && abs(gx) >= abs(gy)) vertical[y * w + x] = true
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
