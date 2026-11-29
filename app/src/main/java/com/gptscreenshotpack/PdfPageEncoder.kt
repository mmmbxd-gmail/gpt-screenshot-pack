package com.gptscreenshotpack

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import com.gemalto.jp2.JP2Encoder
import com.gptscreenshotpack.core.Dimensions
import com.gptscreenshotpack.core.PackSettings
import com.gptscreenshotpack.core.PdfCompressionMethod
import com.gptscreenshotpack.core.PdfEncoding
import com.gptscreenshotpack.core.PdfImage
import com.gptscreenshotpack.core.PdfPage
import com.gptscreenshotpack.core.Tile
import java.io.OutputStream
import java.util.zip.DeflaterOutputStream

internal fun Bitmap.flattenOnWhite() {
    if (!hasAlpha()) return
    Canvas(this).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
    setHasAlpha(false)
}

internal class PdfPageEncoder(
    private val storage: PackStorage,
    private val run: PackStorage.Run,
    private val settings: PackSettings,
    private val checkpoint: () -> Unit,
) {
    private data class EncodedTile(val file: StoredDocument, val bytes: Long)

    private val lossyEncoding = when (settings.pdfCompressionMethod) {
        PdfCompressionMethod.JPEG -> PdfEncoding.JPEG
        PdfCompressionMethod.JPEG2000 -> PdfEncoding.JPEG2000
    }

    fun encode(
        pageNumber: Int,
        size: Dimensions,
        tiles: List<Tile>,
        created: MutableList<StoredDocument>,
        decode: (Tile) -> Bitmap,
    ): PdfPage {
        val lossy = mutableListOf<EncodedTile>()
        val flate = mutableListOf<EncodedTile>()
        tiles.forEachIndexed { index, tile ->
            checkpoint()
            val bitmap = decode(tile)
            try {
                bitmap.flattenOnWhite()
                val name = "page_${pageNumber}_${index + 1}"
                lossy.add(encodeTile(bitmap, name, lossyEncoding, created))
                if (settings.pdfCompareFlate) flate.add(encodeTile(bitmap, name, PdfEncoding.FLATE, created))
            } finally {
                bitmap.recycle()
            }
        }
        // Compare entire input images so each PDF page has one compression method, even if tiled.
        val useFlate = flate.isNotEmpty() && flate.sumOf { it.bytes } <= lossy.sumOf { it.bytes }
        val chosen = if (useFlate) flate else lossy
        val unused = if (useFlate) lossy else flate
        unused.forEach { storage.delete(it.file) }
        return PdfPage(size, if (useFlate) PdfEncoding.FLATE else lossyEncoding,
            tiles.zip(chosen) { tile, encoded -> PdfImage(tile, encoded.bytes) { storage.read(encoded.file) } })
    }

    private fun encodeTile(bitmap: Bitmap, name: String, encoding: PdfEncoding,
        created: MutableList<StoredDocument>): EncodedTile {
        checkpoint()
        val file = storage.createTemp(run, "$name.${encoding.extension}", encoding.mimeType)
        created.add(file)
        storage.write(file).buffered().use { output ->
            when (encoding) {
                PdfEncoding.JPEG -> check(bitmap.compress(Bitmap.CompressFormat.JPEG, settings.pdfQuality, output)) {
                    "PDF JPEG 编码失败"
                }
                PdfEncoding.JPEG2000 -> {
                    // The 1–100 slider maps to 20–55 dB PSNR for the JPEG 2000 encoder.
                    val psnr = 20f + (settings.pdfQuality - 1) * (35f / 99)
                    check(JP2Encoder(bitmap).setVisualQuality(psnr).encode(output) > 0) { "PDF JPEG 2000 编码失败" }
                }
                PdfEncoding.FLATE -> encodeFlate(bitmap, output)
            }
        }
        val bytes = storage.size(file)
        check(bytes > 0) { "PDF 图片编码结果为空" }
        return EncodedTile(file, bytes)
    }

    private fun encodeFlate(bitmap: Bitmap, output: OutputStream) {
        val width = bitmap.width
        val pixels = IntArray(width)
        val previous = IntArray(width)
        val row = ByteArray(1 + width * 3)
        // Predictor 12 uses PNG Up and a leading filter byte on each RGB row.
        row[0] = 2
        DeflaterOutputStream(output).use { compressed ->
            for (y in 0 until bitmap.height) {
                checkpoint()
                bitmap.getPixels(pixels, 0, width, 0, y, width, 1)
                for (x in 0 until width) {
                    val pixel = pixels[x]
                    val above = previous[x]
                    val offset = 1 + x * 3
                    row[offset] = (Color.red(pixel) - Color.red(above)).toByte()
                    row[offset + 1] = (Color.green(pixel) - Color.green(above)).toByte()
                    row[offset + 2] = (Color.blue(pixel) - Color.blue(above)).toByte()
                    previous[x] = pixel
                }
                compressed.write(row)
            }
        }
    }
}
