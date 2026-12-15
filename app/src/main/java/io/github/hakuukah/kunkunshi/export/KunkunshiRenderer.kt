package io.github.hakuukah.kunkunshi.export

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.withRotation
import io.github.hakuukah.kunkunshi.core.PitchNames
import io.github.hakuukah.kunkunshi.core.Score

/**
 * 工工四のマス目を描く。画面と PDF で同じ描き方を使う。
 *
 * 縦書きで、1列に [cellsPerColumn] マス。列は右から左へ進む。
 * 1マス = 1拍。音が2つ入るマス（8分音符）は上下に小さく2文字を書く。休みは ○。
 * 右端に曲名・テンポ・拍子・調子を書き、各列の上に読む順の番号をふる。
 */
class KunkunshiRenderer(
    val cellSize: Float,
    val cellsPerColumn: Int = 12,
    val columnGap: Float = cellSize * 0.35f,
) {
    val columnWidth: Float get() = cellSize + columnGap

    /** 右端の、曲名などを書く欄の幅。 */
    val headerWidth: Float get() = cellSize * 2.8f

    /** 列の上の番号を書く高さ。 */
    val numberHeight: Float get() = cellSize * 0.55f

    fun totalHeight(): Float = numberHeight + height()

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
    private val restPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = cellSize / 30f
        color = Color.rgb(20, 15, 10)
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(120, 100, 80)
        textAlign = Paint.Align.CENTER
        textSize = cellSize * 0.32f
    }
    private val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(20, 15, 10)
        textAlign = Paint.Align.CENTER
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
                        if (slot.rest) {
                            val r = (sy1 - sy0).coerceAtMost(cellSize) * 0.22f
                            canvas.drawCircle((x0 + x1) / 2, (sy0 + sy1) / 2, r, restPaint)
                            continue
                        }
                        val sym = slot.symbol ?: continue
                        // 「下尺」のような2文字の記号は小さく書く
                        val base = if (n == 1) cellSize * 0.62f else cellSize * 0.36f
                        textPaint.textSize = if (sym.char.length > 1) base * 0.6f else base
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

    /**
     * 1ページ分を描く。右端 [rightX] から曲名などの欄、その左に列番号と工工四。
     * 工工四のマスの右端は rightX - [headerWidth]、上端は topY + [numberHeight]。
     */
    fun drawPage(
        canvas: Canvas,
        score: Score,
        rightX: Float,
        topY: Float,
        fromColumn: Int = 0,
        toColumn: Int = columnCount(score.cells.size),
        selected: Pair<Int, Int>? = null,
        showHeader: Boolean = true,
    ) {
        if (showHeader) drawHeader(canvas, score, rightX, topY + numberHeight)
        val gridRight = rightX - headerWidth
        for (col in fromColumn until toColumn) {
            val cx = gridRight - (col - fromColumn) * columnWidth - columnGap / 2 - cellSize / 2
            canvas.drawText("${col + 1}", cx, topY + numberHeight * 0.75f, numberPaint)
        }
        draw(canvas, score, gridRight, topY + numberHeight, fromColumn, toColumn, selected)
    }

    /** 右端の欄：曲名（縦書き）、テンポと拍子、調弦と調子の高さ（縦書き）。 */
    private fun drawHeader(canvas: Canvas, score: Score, rightX: Float, topY: Float) {
        val h = height()
        val titleX = rightX - cellSize * 0.6f
        val subX = rightX - cellSize * 2.0f
        // 曲名（大きく縦書き）
        // 長い曲名は文字を小さくして収める
        headerPaint.textSize = minOf(cellSize * 0.7f, h * 0.95f / (score.title.length.coerceAtLeast(1) * 1.05f))
        headerPaint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        drawVertical(canvas, score.title, titleX, topY + cellSize * 0.2f, h * 0.95f, headerPaint)
        // テンポと拍子
        headerPaint.textSize = cellSize * 0.3f
        headerPaint.typeface = Typeface.DEFAULT
        canvas.drawText("♩=${score.bpm.toInt()}", subX, topY + cellSize * 0.35f, headerPaint)
        canvas.drawText("4/4", subX, topY + cellSize * 0.75f, headerPaint)
        // 調弦と調子の高さ（縦書き、下寄せ）
        headerPaint.textSize = cellSize * 0.34f
        val tuningText = score.tuning.label + "　" + PitchNames.tuningLabel(score.rootMidi, score.tuning)
        val len = tuningText.length * headerPaint.textSize * 1.05f
        drawVertical(canvas, tuningText, subX, (topY + h - len).coerceAtLeast(topY + cellSize * 1.1f), h, headerPaint)
    }

    private fun drawVertical(canvas: Canvas, text: String, cx: Float, top: Float, maxLen: Float, paint: Paint) {
        val step = paint.textSize * 1.05f
        var y = top
        for (ch in text) {
            if (y + step > top + maxLen) break
            val baseline = y + step / 2 - (paint.descent() + paint.ascent()) / 2
            when (ch) {
                // 縦書きでは横向きの記号を縦にする
                'ー', '－', '-', '〜', '～', '（', '）', '(', ')' -> {
                    canvas.withRotation(90f, cx, y + step / 2) { drawText(ch.toString(), cx, baseline, paint) }
                }
                else -> canvas.drawText(ch.toString(), cx, baseline, paint)
            }
            y += step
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
