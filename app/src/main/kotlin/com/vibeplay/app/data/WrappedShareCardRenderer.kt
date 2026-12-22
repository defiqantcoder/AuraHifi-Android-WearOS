package com.vibeplay.app.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.vibeplay.core.database.WrappedReport
import java.io.File
import java.io.FileOutputStream

/**
 * Renders a matte-carbon Tactile Instrument PNG summary card for On-Command Aura Wrapped
 * and shares it through Android's `FileProvider` share sheet.
 */
object WrappedShareCardRenderer {

    private const val WIDTH = 1080
    private const val HEIGHT = 1350

    fun renderAndShare(context: Context, report: WrappedReport, title: String, shareChooserTitle: String): Boolean {
        return runCatching {
            val bitmap = renderBitmap(report, title)
            val dir = File(context.cacheDir, "wrapped").apply { mkdirs() }
            val outFile = File(dir, "aura_wrapped_summary.png")
            FileOutputStream(outFile).use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            bitmap.recycle()

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, shareChooserTitle).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    private fun renderBitmap(report: WrappedReport, title: String): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Matte Carbon Background (#0E0F11)
        canvas.drawColor(0xFF0E0F11.toInt())

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF24272D.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val cardFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF16181C.toInt()
            style = Paint.Style.FILL
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF8C929C.toInt()
            textSize = 26f
            typeface = Typeface.MONOSPACE
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFECEFF4.toInt()
            textSize = 52f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFECEFF4.toInt()
            textSize = 44f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val amberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE89B3C.toInt()
            textSize = 36f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val mintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF52C49A.toInt()
            textSize = 36f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }

        // Outer frame
        canvas.drawRect(36f, 36f, WIDTH - 36f, HEIGHT - 36f, borderPaint)

        // Header
        canvas.drawText("AURAHIFI", 80f, 118f, amberPaint)
        canvas.drawText(title, 80f, 180f, headingPaint)
        canvas.drawLine(80f, 212f, WIDTH - 80f, 212f, borderPaint)

        // Overview stats card
        canvas.drawRect(80f, 248f, WIDTH - 80f, 520f, cardFillPaint)
        canvas.drawRect(80f, 248f, WIDTH - 80f, 520f, borderPaint)

        val totalMin = report.totalDurationMs / 60_000L
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        canvas.drawText("LISTENING TIME", 120f, 305f, labelPaint)
        canvas.drawText("${hours}h ${mins}m", 120f, 365f, valuePaint)

        canvas.drawText("TRACKS PLAYED", 580f, 305f, labelPaint)
        canvas.drawText("${report.totalPlays}", 580f, 365f, valuePaint)

        canvas.drawText("LOSSLESS / HI-RES", 120f, 435f, labelPaint)
        canvas.drawText("%.0f%% / %.0f%%".format(report.losslessPercent, report.hiResPercent), 120f, 488f, mintPaint)

        canvas.drawText("BIT-PERFECT", 580f, 435f, labelPaint)
        canvas.drawText("%.0f%%".format(report.bitPerfectPercent), 580f, 488f, amberPaint)

        // Top 5 Tracks
        canvas.drawText("TOP TRACKS", 80f, 590f, labelPaint)
        canvas.drawLine(80f, 610f, WIDTH - 80f, 610f, borderPaint)
        val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFECEFF4.toInt()
            textSize = 32f
            typeface = Typeface.SANS_SERIF
        }
        var y = 665f
        report.topTracks.take(5).forEachIndexed { idx, item ->
            val clipped = if (item.title.length > 28) item.title.take(27) + "…" else item.title
            canvas.drawText("${idx + 1}. $clipped", 80f, y, rowPaint)
            canvas.drawText("${item.playCount}x", WIDTH - 170f, y, amberPaint)
            y += 66f
        }

        // Hardware breakdown footer
        canvas.drawLine(80f, 1020f, WIDTH - 80f, 1020f, borderPaint)
        canvas.drawText("TOP OUTPUT HARDWARE", 80f, 1072f, labelPaint)
        var hy = 1126f
        report.hardwareBreakdown.take(3).forEach { slice ->
            canvas.drawText(slice.deviceName, 80f, hy, rowPaint)
            canvas.drawText("%.0f%%".format(slice.percentage), WIDTH - 170f, hy, mintPaint)
            hy += 56f
        }

        // Streak & acoustic signature
        canvas.drawLine(80f, 1265f, WIDTH - 80f, 1265f, borderPaint)
        val bpmText = report.averageBpm?.let { "%.0f BPM".format(it) } ?: "-- BPM"
        val keyText = report.topMusicalKey ?: "--"
        canvas.drawText(
            "STREAK: ${report.longestStreakDays}d  ·  AVG: $bpmText  ·  KEY: $keyText",
            80f,
            1302f,
            labelPaint,
        )

        return bitmap
    }
}
