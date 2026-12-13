package com.example.khatmpdf

/**
 * Geometry gate for the proposed full-height alternating A/B carrier layout.
 *
 * This planner deliberately does not embed pixels. It prevents callers from
 * silently squeezing the existing 8x8 V1 tile or experimental 16x16 B synchronization
 * window into columns that cannot carry and later decode a complete payload.
 */
internal object AlternatingCarrierLayout {
    enum class Carrier { A_PRIMARY, B_SCREENSHOT }

    data class Column(
        val index: Int,
        val carrier: Carrier,
        val left: Int,
        val width: Int,
        val top: Int,
        val height: Int
    ) {
        val rightExclusive: Int get() = left + width
        val bottomExclusive: Int get() = top + height
    }

    data class Plan(
        val imageWidth: Int,
        val imageHeight: Int,
        val columns: List<Column>
    )

    // V1 repeats an 8x8 tile of 8px blocks. V3-SB needs 8x8 16px blocks
    // plus 15px of origin uncertainty for its current crop synchronizer.
    const val PRIMARY_MIN_WIDTH = 64
    const val SCREENSHOT_MIN_WIDTH = 143
    const val SCREENSHOT_MIN_HEIGHT = 143
    const val PRIMARY_MIN_HEIGHT = 64
    const val DEFAULT_COLUMN_COUNT = 6

    fun minimumWidth(columnCount: Int = DEFAULT_COLUMN_COUNT): Int {
        require(columnCount >= 2 && columnCount % 2 == 0) {
            "The alternating A/B layout requires an even column count of at least two"
        }
        var required = 0
        repeat(columnCount) { index ->
            required += if (index % 2 == 0) PRIMARY_MIN_WIDTH else SCREENSHOT_MIN_WIDTH
        }
        return required
    }

    /**
     * Returns null when the existing carrier geometry cannot fit.
     * Columns cover the full height and the complete width, with no edge margin.
     * Even indexes are A; odd indexes are B.
     */
    fun create(
        imageWidth: Int,
        imageHeight: Int,
        columnCount: Int = DEFAULT_COLUMN_COUNT
    ): Plan? {
        if (imageWidth <= 0 || imageHeight <= 0 ||
            columnCount < 2 || columnCount % 2 != 0) return null
        if (imageHeight < SCREENSHOT_MIN_HEIGHT ||
            imageWidth < minimumWidth(columnCount)) return null

        val widths = IntArray(columnCount) { index ->
            if (index % 2 == 0) PRIMARY_MIN_WIDTH else SCREENSHOT_MIN_WIDTH
        }
        var remaining = imageWidth - widths.sum()
        var cursor = 0
        while (remaining > 0) {
            widths[cursor % columnCount]++
            cursor++
            remaining--
        }

        val columns = ArrayList<Column>(columnCount)
        var left = 0
        for (index in 0 until columnCount) {
            val width = widths[index]
            columns += Column(
                index = index,
                carrier = if (index % 2 == 0) Carrier.A_PRIMARY else Carrier.B_SCREENSHOT,
                left = left,
                width = width,
                top = 0,
                height = imageHeight
            )
            left += width
        }
        check(left == imageWidth)
        return Plan(imageWidth, imageHeight, columns)
    }
}
