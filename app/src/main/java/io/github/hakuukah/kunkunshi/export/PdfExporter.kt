package io.github.hakuukah.kunkunshi.export

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import io.github.hakuukah.kunkunshi.core.Score
import java.io.File

/** 工工四を A4 縦の PDF にする。 */
object PdfExporter {
    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 40f

    /** 曲名はファイル名に使わない（長い曲名や記号でファイルを作れなくなるため）。 */
    fun export(context: Context, score: Score, id: String): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "kunkunshi-${id.take(8)}.pdf")
        val footerH = 20f
        // 列番号の欄（マスの0.55倍）も含めて縦に収まる大きさにする
        val cellSize = (PAGE_H - 2 * MARGIN - footerH) / 12.55f
        val r = KunkunshiRenderer(cellSize)
        val perPage = ((PAGE_W - 2 * MARGIN - r.headerWidth) / r.columnWidth).toInt().coerceAtLeast(1)
        val totalCols = r.columnCount(score.cells.size).coerceAtLeast(1)
        val doc = PdfDocument()
        try {
        val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = Color.DKGRAY }
        var col = 0
        var pageNo = 1
        while (col < totalCols) {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
            val c = page.canvas
            val end = minOf(totalCols, col + perPage)
            // 曲名などは1ページ目の右端に書く。2ページ目以降は同じ位置を空けて列をそろえる
            r.drawPage(c, score, PAGE_W - MARGIN, MARGIN, col, end, showHeader = pageNo == 1)
            c.drawText("右の列から、上から下へ読む　　${pageNo} ページ", MARGIN, PAGE_H - MARGIN + 4f, sub)
            doc.finishPage(page)
            col = end
            pageNo++
        }
        file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return file
    }
}
