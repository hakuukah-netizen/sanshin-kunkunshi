package io.github.hakuukah.kunkunshi.export

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import io.github.hakuukah.kunkunshi.core.Score

/**
 * 工工四のマス目を描く。画面と PDF で同じ描き方を使う。
 *
 * 縦書きで、1列に [cellsPerColumn] マス。列は右から左へ進む。
 * 1マス = 1拍。音が2つ入るマス（8分音符）は上下に小さく2文字を書く。
 */
class KunkunshiRenderer(
    val cellSize: Float,
    val cellsPerColumn: Int = 12,
    val columnGap: Float = cellSize * 0.35f,
) {
    val columnWidth: Float get() = cellSize + columnGap

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = cellSize / 40f
        color = Color.rgb(60, 50, 40)
    }
    private val barPaint = Paint(gridPaint).apply { strokeWidth = cellSize / 14f }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(20, 15, 10)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val checkPaint = Paint().apply { color = Color.argb(70, 220, 60, 40) }
    private val selectPaint = Paint().apply { color = Color.argb(90, 40, 110, 220) }

    fun columnCount(cellCount: Int): Int = (cellCount + cellsPerColumn - 1) / cellsPerColumn

    fun height(): Float = cellsPerColumn * cellSize

    /** 列 [fromColumn] から [toColumn]（含まない）を、右端 rightX から左へ描く。 */
    fun draw(
        canvas: Canvas,
        score: Score,
        rightX: Float,
        topY: Float,
        fromColumn: Int = 0,
        toColumn: Int = columnCount(score.cells.size),
        selected: Pair<Int, Int>? = null,
    ) {
        for (col in fromColumn until toColumn) {
            val x1 = rightX - (col - fromColumn) * columnWidth - columnGap / 2
            val x0 = x1 - cellSize
            for (row in 0 until cellsPerColumn) {
                val idx = col * cellsPerColumn + row
                val y0 = topY + row * cellSize
                val y1 = y0 + cellSize
                if (idx < score.cells.size) {
                    val cell = score.cells[idx]
                    val n = cell.slots.size
                    for ((s, slot) in cell.slots.withIndex()) {
                        val sy0 = y0 + cellSize * s / n
                        val sy1 = y0 + cellSize * (s + 1) / n
                        if (selected == idx to s) canvas.drawRect(x0, sy0, x1, sy1, selectPaint)
                        else if (slot.needsCheck) canvas.drawRect(x0, sy0, x1, sy1, checkPaint)
                        val sym = slot.symbol ?: continue
                        textPaint.textSize = if (n == 1) cellSize * 0.62f else cellSize * 0.4f
                        val cy = (sy0 + sy1) / 2 - (textPaint.descent() + textPaint.ascent()) / 2
                        canvas.drawText(sym.char, (x0 + x1) / 2, cy, textPaint)
                    }
                }
                canvas.drawRect(x0, y0, x1, y1, gridPaint)
                // 4拍ごとに太線で区切る
                if ((idx + 1) % 4 == 0) canvas.drawLine(x0, y1, x1, y1, barPaint)
            }
        }
    }

    /** 描画範囲の中の座標から、マス番号と（2つ割りなら）上下どちらかを返す。 */
    fun hitTest(score: Score, rightX: Float, topY: Float, x: Float, y: Float): Pair<Int, Int>? {
        val col = ((rightX - x) / columnWidth).toInt()
        val row = ((y - topY) / cellSize).toInt()
        if (col < 0 || row !in 0 until cellsPerColumn || rightX - x < 0) return null
        val idx = col * cellsPerColumn + row
        if (idx >= score.cells.size) return null
        val n = score.cells[idx].slots.size
        val within = (y - topY - row * cellSize) / cellSize
        return idx to (within * n).toInt().coerceIn(0, n - 1)
    }
}
