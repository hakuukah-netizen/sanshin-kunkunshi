package io.github.hakuukah.kunkunshi.export

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import io.github.hakuukah.kunkunshi.core.PitchNames
import io.github.hakuukah.kunkunshi.core.Score
import java.io.File

/** 工工四を A4 縦の PDF にする。 */
object PdfExporter {
    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 40f

    fun export(context: Context, score: Score): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safe = score.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "kunkunshi" }
        val file = File(dir, "$safe.pdf")
        val headerH = 56f
        val cellSize = (PAGE_H - 2 * MARGIN - headerH) / 12f
        val r = KunkunshiRenderer(cellSize)
        val perPage = ((PAGE_W - 2 * MARGIN) / r.columnWidth).toInt().coerceAtLeast(1)
        val totalCols = r.columnCount(score.cells.size).coerceAtLeast(1)
        val doc = PdfDocument()
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 18f; color = Color.BLACK; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f; color = Color.DKGRAY }
        var col = 0
        var pageNo = 1
        while (col < totalCols) {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
            val c = page.canvas
            c.drawText(score.title, MARGIN, MARGIN + 14f, title)
            c.drawText(
                "${score.tuning.label}　合 = ${PitchNames.name(score.rootMidi)}　♩= ${score.bpm.toInt()}　${pageNo} ページ",
                MARGIN, MARGIN + 34f, sub,
            )
            val end = minOf(totalCols, col + perPage)
            r.draw(c, score, PAGE_W - MARGIN, MARGIN + headerH, col, end)
            doc.finishPage(page)
            col = end
            pageNo++
        }
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }
}
