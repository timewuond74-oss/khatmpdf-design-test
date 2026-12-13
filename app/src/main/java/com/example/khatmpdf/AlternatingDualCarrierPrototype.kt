package com.example.khatmpdf

import android.graphics.Bitmap

/**
 * Isolated A/B orchestration prototype. It is deliberately not connected to
 * MainActivity or the current protection/scan routes.
 *
 * A uses the existing V1 encoder/decoder only inside A columns.
 * B uses the independent 16px V3-SB encoder/decoder only inside B columns.
 * Both receive the exact same canonical 20-bit recipient token.
 */
internal object AlternatingDualCarrierPrototype {
    data class EmbedResult(
        val token: Long,
        val aColumns: Int,
        val bColumns: Int,
        val aBlocks: Int,
        val bBlocks: Int
    )

    data class Extraction(
        val token: Long,
        val verifiedAColumns: Int,
        val verifiedBColumns: Int
    )

    /**
     * Embeds transactionally: all columns are processed on a staging copy.
     * The caller's bitmap is changed only after every A and B column succeeds.
     */
    fun embed(
        bitmap: Bitmap,
        token: Long,
        columnCount: Int = AlternatingCarrierLayout.DEFAULT_COLUMN_COUNT
    ): EmbedResult {
        require(!bitmap.isRecycled && bitmap.isMutable) {
            "Bitmap must be mutable and available"
        }
        require(bitmap.config == Bitmap.Config.ARGB_8888) {
            "Dual-carrier prototype currently requires ARGB_8888 input"
        }
        require(token in 1L..0x000F_FFFFL) {
            "Recipient ID is outside the shared 20-bit registry range"
        }
        val plan = AlternatingCarrierLayout.create(bitmap.width, bitmap.height, columnCount)
            ?: throw IllegalArgumentException(
                "Image dimensions cannot support the requested alternating A/B carrier columns"
            )
        val staged = bitmap.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IllegalStateException("Unable to allocate transactional carrier staging bitmap")
        var aBlocks = 0
        var bBlocks = 0
        var aColumns = 0
        var bColumns = 0
        try {
            for (column in plan.columns) {
                val view = Bitmap.createBitmap(
                    staged, column.left, column.top, column.width, column.height
                )
                val writable = try {
                    view.copy(Bitmap.Config.ARGB_8888, true)
                        ?: throw IllegalStateException("Unable to allocate carrier column")
                } finally {
                    view.recycle()
                }
                try {
                    when (column.carrier) {
                        AlternatingCarrierLayout.Carrier.A_PRIMARY -> {
                            // Keep this experimental A channel inside the same
                            // per-channel visual bound measured by its regression.
                            aBlocks += ForensicWatermarkV1.embed(
                                writable, token, maxPixelDelta = 2
                            )
                            aColumns++
                        }
                        AlternatingCarrierLayout.Carrier.B_SCREENSHOT -> {
                            bBlocks += ScreenshotCarrierV3SmallBlock.embedColumn(writable, token)
                            bColumns++
                        }
                    }
                    val pixels = IntArray(column.width * column.height)
                    writable.getPixels(
                        pixels, 0, column.width, 0, 0, column.width, column.height
                    )
                    staged.setPixels(
                        pixels, 0, column.width, column.left, column.top,
                        column.width, column.height
                    )
                } finally {
                    writable.recycle()
                }
            }

            check(aColumns == columnCount / 2 && bColumns == columnCount / 2) {
                "Both carrier families must complete every assigned column"
            }
            val committed = IntArray(bitmap.width * bitmap.height)
            staged.getPixels(committed, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            bitmap.setPixels(committed, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return EmbedResult(token, aColumns, bColumns, aBlocks, bBlocks)
        } finally {
            staged.recycle()
        }
    }

    /**
     * Each column is decoded only by its own carrier family. A match is
     * attributed only when at least one A column and one B column independently
     * recover the same registered token. Conflicting IDs fail closed.
     */
    fun extract(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        columnCount: Int = AlternatingCarrierLayout.DEFAULT_COLUMN_COUNT,
        maxDurationMs: Long = 30_000L
    ): Extraction? {
        if (bitmap.isRecycled || knownTokens.isEmpty()) return null
        val plan = AlternatingCarrierLayout.create(bitmap.width, bitmap.height, columnCount)
            ?: return null
        val registered = knownTokens.filter { it in 1L..0x000F_FFFFL }.toSet()
        if (registered.isEmpty()) return null
        val started = System.nanoTime()
        val deadline = if (maxDurationMs > 0L) {
            started + maxDurationMs * 1_000_000L
        } else Long.MAX_VALUE

        val recoveredMatches = ArrayList<Pair<AlternatingCarrierLayout.Carrier, Long>>()
        for (column in plan.columns) {
            val remainingMs = if (deadline == Long.MAX_VALUE) 0L
                else ((deadline - System.nanoTime()).coerceAtLeast(0L) / 1_000_000L)
            if (deadline != Long.MAX_VALUE && remainingMs <= 0L) return null
            val region = Bitmap.createBitmap(
                bitmap, column.left, column.top, column.width, column.height
            )
            try {
                val recovered = when (column.carrier) {
                    AlternatingCarrierLayout.Carrier.A_PRIMARY ->
                        ForensicWatermarkV1.extract(
                            bitmap = region,
                            knownTokens = registered,
                            preferredScale = 1.0,
                            maxDurationMs = remainingMs
                        )?.token
                    AlternatingCarrierLayout.Carrier.B_SCREENSHOT ->
                        ScreenshotCarrierV3SmallBlock.extractScreenshot(
                            bitmap = region,
                            knownTokens = registered,
                            maxDurationMs = remainingMs
                        )?.token
                }
                if (recovered != null) {
                    recoveredMatches += column.carrier to recovered
                }
            } finally {
                region.recycle()
            }
        }
        return resolveMatches(recoveredMatches)
    }

    /**
     * Resolve only after every assigned column has been examined. Returning
     * after the first A/B pair could hide a conflicting registered ID in a
     * later column and violate the fail-closed attribution rule.
     */
    internal fun resolveMatches(
        matches: List<Pair<AlternatingCarrierLayout.Carrier, Long>>
    ): Extraction? {
        var matchedToken: Long? = null
        var verifiedA = 0
        var verifiedB = 0
        for ((carrier, recovered) in matches) {
            if (recovered !in 1L..0x000F_FFFFL) return null
            if (matchedToken != null && matchedToken != recovered) return null
            matchedToken = recovered
            when (carrier) {
                AlternatingCarrierLayout.Carrier.A_PRIMARY -> verifiedA++
                AlternatingCarrierLayout.Carrier.B_SCREENSHOT -> verifiedB++
            }
        }
        val token = matchedToken ?: return null
        if (verifiedA == 0 || verifiedB == 0) return null
        return Extraction(token, verifiedA, verifiedB)
    }
}
