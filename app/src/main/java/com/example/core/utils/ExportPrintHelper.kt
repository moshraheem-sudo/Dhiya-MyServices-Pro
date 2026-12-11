package com.example.core.utils

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import androidx.core.content.FileProvider
import com.example.core.preferences.PaperSize
import java.io.File
import java.io.FileOutputStream

object ExportPrintHelper {

    fun generateDocumentPdf(
        context: Context,
        fileName: String,
        title: String,
        subtitle: String,
        lines: List<Pair<String, String>>,
        footer: String,
        paperSize: PaperSize = PaperSize.A4
    ): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "$fileName.pdf")

        val (pageWidth, pageHeight, fontSize) = when (paperSize) {
            PaperSize.A4 -> Triple(595, 842, 12f)
            PaperSize.POS_80 -> Triple(226, 560, 9.5f)
            PaperSize.POS_58 -> Triple(164, 520, 8.5f)
        }

        val pdf = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create()
        val page = pdf.startPage(pageInfo)
        val canvas: Canvas = page.canvas

        val titlePaint = Paint().apply {
            color = Color.BLACK
            textSize = fontSize + 5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subtitlePaint = Paint().apply {
            color = Color.DKGRAY
            textSize = fontSize
        }
        val labelPaint = Paint().apply {
            color = Color.BLACK
            textSize = fontSize
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val valuePaint = Paint().apply {
            color = Color.BLACK
            textSize = fontSize
        }
        val linePaint = Paint().apply {
            color = Color.LTGRAY
            strokeWidth = 1f
        }

        var y = 36f
        val margin = if (paperSize == PaperSize.A4) 36f else 12f
        canvas.drawText(title, margin, y, titlePaint)
        y += fontSize + 10f
        canvas.drawText(subtitle, margin, y, subtitlePaint)
        y += 12f
        canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
        y += fontSize + 10f

        for ((label, value) in lines) {
            if (y > pageHeight - 50f) break
            canvas.drawText(label, margin, y, labelPaint)
            val valText = if (paperSize == PaperSize.A4) value else value.take(22)
            val valWidth = valuePaint.measureText(valText)
            val valX = (pageWidth - margin - valWidth).coerceAtLeast(margin + 70f)
            canvas.drawText(valText, valX, y, valuePaint)
            y += fontSize + 8f
        }

        y += 8f
        canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
        y += fontSize + 12f
        canvas.drawText(footer, margin, y, subtitlePaint)

        pdf.finishPage(page)
        FileOutputStream(file).use { pdf.writeTo(it) }
        pdf.close()
        return file
    }

    fun printPdfFile(context: Context, jobName: String, pdfFile: File) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback?,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback?.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder(pdfFile.name)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(1)
                    .build()
                callback?.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out PageRange>?,
                destination: ParcelFileDescriptor?,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback?
            ) {
                try {
                    pdfFile.inputStream().use { input ->
                        FileOutputStream(destination?.fileDescriptor).use { output ->
                            input.copyTo(output)
                        }
                    }
                    callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback?.onWriteFailed(e.message)
                }
            }
        }
        printManager.print(jobName, adapter, PrintAttributes.Builder().build())
    }

    fun exportCsvAndShare(
        context: Context,
        fileName: String,
        headers: List<String>,
        rows: List<List<String>>
    ): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "$fileName.csv")
        val sb = StringBuilder()
        // UTF-8 BOM for Excel Arabic support
        sb.append('\uFEFF')
        sb.append(headers.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" }).append('\n')
        rows.forEach { row ->
            sb.append(row.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" }).append('\n')
        }
        file.writeText(sb.toString(), Charsets.UTF_8)
        shareFile(context, file, "text/csv", fileName)
        return file
    }

    fun shareFile(context: Context, file: File, mimeType: String, title: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, title))
    }

    fun buildThermalReceiptPreview(
        companyName: String,
        docTitle: String,
        lines: List<Pair<String, String>>,
        footer: String,
        paperSize: PaperSize
    ): String {
        val width = if (paperSize == PaperSize.POS_58) 32 else 42
        val divider = "-".repeat(width)
        val sb = StringBuilder()
        sb.appendLine(companyName.take(width))
        sb.appendLine(docTitle.take(width))
        sb.appendLine(divider)
        lines.forEach { (k, v) ->
            sb.appendLine("$k: $v")
        }
        sb.appendLine(divider)
        sb.appendLine(footer)
        return sb.toString()
    }
}
