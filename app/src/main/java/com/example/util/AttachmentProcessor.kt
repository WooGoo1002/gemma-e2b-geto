package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.example.engine.AudioChunkMath
import com.example.model.AttachmentKind
import com.example.model.ChatAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/**
 * Zero-permission attachment importer built on Photo Picker + SAF URIs:
 * - Auto-downscales images (preserving EXIF orientation) to speed up Gemma 4 vision prefill.
 * - Normalizes imported audio to 16 kHz mono 16-bit PCM WAV when MediaCodec can decode it.
 * - Extracts UTF-8 text from documents/code; renders first 3 PDF pages visually for multimodal Gemma 4.
 */
object AttachmentProcessor {
    private const val ATTACHMENTS_DIR = "attachments"
    private const val MAX_TEXT_CHARS = 16_000
    private const val MAX_PDF_PAGES = 3
    private const val MAX_AUDIO_DECODE_MS = 120_000L

    private fun ensureDir(context: Context): File =
        File(context.filesDir, ATTACHMENTS_DIR).apply { if (!exists()) mkdirs() }

    fun queryDisplayName(context: Context, uri: Uri, fallback: String): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull() ?: fallback

    suspend fun processImage(
        context: Context,
        uri: Uri,
        maxEdgePx: Int = 768
    ): ChatAttachment = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(context, uri, "image.jpg")
        val targetMax = maxEdgePx.coerceIn(256, 2048)

        // Read original dimensions without loading full bitmap into RAM
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val origW = bounds.outWidth.coerceAtLeast(1)
        val origH = bounds.outHeight.coerceAtLeast(1)

        var sampleSize = 1
        while (max(origW / sampleSize, origH / sampleSize) > targetMax * 2) {
            sampleSize *= 2
        }

        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sampleSize })
        } ?: throw IllegalStateException("Could not decode image.")

        val rotationDeg = readExifRotation(context, uri)
        val oriented = if (rotationDeg != 0f) {
            val matrix = Matrix().apply { postRotate(rotationDeg) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else decoded

        val maxDim = max(oriented.width, oriented.height)
        val finalBitmap = if (maxDim > targetMax) {
            val scale = targetMax.toFloat() / maxDim.toFloat()
            val nw = (oriented.width * scale).toInt().coerceAtLeast(1)
            val nh = (oriented.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(oriented, nw, nh, true).also {
                if (it !== oriented) oriented.recycle()
            }
        } else oriented

        val id = UUID.randomUUID().toString()
        val outFile = File(ensureDir(context), "img_${id}.jpg")
        val baos = ByteArrayOutputStream()
        finalBitmap.compress(Bitmap.CompressFormat.JPEG, 82, baos)
        val jpegBytes = baos.toByteArray()
        outFile.writeBytes(jpegBytes)
        val fw = finalBitmap.width
        val fh = finalBitmap.height
        finalBitmap.recycle()

        ChatAttachment(
            id = id,
            kind = AttachmentKind.IMAGE,
            displayName = displayName,
            mimeType = "image/jpeg",
            localPath = outFile.absolutePath,
            sizeBytes = jpegBytes.size.toLong(),
            widthPx = fw,
            heightPx = fh,
            originalWidthPx = if (rotationDeg == 90f || rotationDeg == 270f) origH else origW,
            originalHeightPx = if (rotationDeg == 90f || rotationDeg == 270f) origW else origH
        )
    }

    suspend fun processAudio(
        context: Context,
        uri: Uri
    ): ChatAttachment = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(context, uri, "audio.wav")
        val mime = resolver.getType(uri) ?: "audio/*"
        val id = UUID.randomUUID().toString()
        val dir = ensureDir(context)

        val tempRaw = File(dir, "raw_${id}.tmp")
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tempRaw).use { out -> input.copyTo(out) }
        } ?: throw IllegalStateException("Could not read audio file.")

        val durationMs = runCatching {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(tempRaw.absolutePath)
            val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            retriever.release()
            dur
        }.getOrNull()

        val rawHeader = runCatching {
            tempRaw.inputStream().use { ins ->
                val h = ByteArray(48)
                val n = ins.read(h)
                if (n > 0) h.copyOf(n) else ByteArray(0)
            }
        }.getOrDefault(ByteArray(0))

        // Prefer 16 kHz mono 16-bit PCM WAV for optimal Gemma 4 audio encoder compatibility
        val finalFile: File
        val finalMime: String
        val wavOut = File(dir, "aud_${id}.wav")
        val converted = if (!AudioChunkMath.isLikelyWav(rawHeader)) {
            runCatching { decodeAudioFileToWav16k(tempRaw, wavOut) }.getOrDefault(false)
        } else {
            false
        }
        if (converted && wavOut.exists() && wavOut.length() > 44L) {
            tempRaw.delete()
            finalFile = wavOut
            finalMime = "audio/wav"
        } else {
            val ext = displayName.substringAfterLast('.', if (AudioChunkMath.isLikelyWav(rawHeader)) "wav" else "m4a")
                .lowercase(Locale.ROOT).take(6)
            finalFile = File(dir, "aud_${id}.$ext")
            tempRaw.renameTo(finalFile)
            finalMime = if (ext == "wav") "audio/wav" else mime
        }

        ChatAttachment(
            id = id,
            kind = AttachmentKind.AUDIO,
            displayName = displayName,
            mimeType = finalMime,
            localPath = finalFile.absolutePath,
            sizeBytes = finalFile.length(),
            durationMs = durationMs
        )
    }

    /**
     * Imports text/code documents directly or renders up to 3 PDF pages as downscaled images
     * so Gemma 4 can inspect PDFs visually with zero third-party PDF dependencies.
     */
    suspend fun processDocument(
        context: Context,
        uri: Uri,
        pdfMaxEdgePx: Int = 768
    ): List<ChatAttachment> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(context, uri, "document.txt")
        val mime = resolver.getType(uri) ?: "text/plain"
        val isPdf = mime.equals("application/pdf", ignoreCase = true) ||
            displayName.endsWith(".pdf", ignoreCase = true)

        if (isPdf) {
            return@withContext renderPdfPagesAsImages(context, uri, displayName, pdfMaxEdgePx)
        }

        val id = UUID.randomUUID().toString()
        val rawBytes = resolver.openInputStream(uri)?.use { ins ->
            val baos = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val read = ins.read(buf)
                if (read <= 0) break
                val allowed = min(read, 256 * 1024 - total)
                if (allowed <= 0) break
                baos.write(buf, 0, allowed)
                total += allowed
            }
            baos.toByteArray()
        } ?: throw IllegalStateException("Could not read document.")

        val zeroCount = rawBytes.take(min(rawBytes.size, 2048)).count { it == 0.toByte() }
        if (zeroCount > 2) {
            throw IllegalStateException("This file appears to be binary. Pick a text, code, markdown, or PDF file.")
        }
        val text = rawBytes.toString(Charsets.UTF_8)
            .replace("\r\n", "\n")
            .trim()
        if (text.isEmpty()) {
            throw IllegalStateException("This file appears empty or is not a readable text document.")
        }
        val clipped = text.take(MAX_TEXT_CHARS)
        val outFile = File(ensureDir(context), "doc_${id}.txt")
        outFile.writeText(clipped, Charsets.UTF_8)

        listOf(
            ChatAttachment(
                id = id,
                kind = AttachmentKind.DOCUMENT,
                displayName = displayName,
                mimeType = mime,
                localPath = outFile.absolutePath,
                sizeBytes = rawBytes.size.toLong(),
                extractedText = clipped
            )
        )
    }

    private fun renderPdfPagesAsImages(
        context: Context,
        uri: Uri,
        displayName: String,
        maxEdgePx: Int
    ): List<ChatAttachment> {
        val dir = ensureDir(context)
        val tmpPdf = File(dir, "tmp_${UUID.randomUUID()}.pdf")
        return try {
            context.contentResolver.openInputStream(uri)?.use { ins ->
                FileOutputStream(tmpPdf).use { out -> ins.copyTo(out) }
            } ?: throw IllegalStateException("Could not open PDF.")

            val pfd = android.os.ParcelFileDescriptor.open(tmpPdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(pfd)
            val count = min(renderer.pageCount, MAX_PDF_PAGES)
            val results = mutableListOf<ChatAttachment>()
            try {
                for (pageIdx in 0 until count) {
                    val page = renderer.openPage(pageIdx)
                    try {
                        val scale = maxEdgePx.coerceIn(512, 1280).toFloat() / max(page.width, page.height).coerceAtLeast(1)
                        val w = (page.width * scale).toInt().coerceAtLeast(1)
                        val h = (page.height * scale).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val id = UUID.randomUUID().toString()
                        val outImg = File(dir, "pdf_${id}_p${pageIdx + 1}.jpg")
                        val baos = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                        val bytes = baos.toByteArray()
                        outImg.writeBytes(bytes)
                        bmp.recycle()
                        results.add(
                            ChatAttachment(
                                id = id,
                                kind = AttachmentKind.IMAGE,
                                displayName = "$displayName (p.${pageIdx + 1})",
                                mimeType = "image/jpeg",
                                localPath = outImg.absolutePath,
                                sizeBytes = bytes.size.toLong(),
                                widthPx = w,
                                heightPx = h,
                                originalWidthPx = page.width,
                                originalHeightPx = page.height
                            )
                        )
                    } finally {
                        page.close()
                    }
                }
            } finally {
                renderer.close()
                pfd.close()
            }
            if (results.isEmpty()) throw IllegalStateException("PDF has no readable pages.")
            results
        } finally {
            tmpPdf.delete()
        }
    }

    private fun decodeAudioFileToWav16k(srcFile: File, outWavFile: File): Boolean {
        val extractor = MediaExtractor()
        extractor.setDataSource(srcFile.absolutePath)
        var audioTrack = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val m = f.getString(MediaFormat.KEY_MIME).orEmpty()
            if (m.startsWith("audio/")) {
                audioTrack = i
                format = f
                break
            }
        }
        if (audioTrack < 0 || format == null) {
            extractor.release()
            return false
        }
        extractor.selectTrack(audioTrack)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return false
        val srcRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else AudioChunkMath.SAMPLE_RATE
        val srcCh = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()

        val maxSamples = ((MAX_AUDIO_DECODE_MS / 1000L) * srcRate * srcCh).toInt()
        // Use a growable primitive ShortArray to avoid boxed Short heap churn (~200MB on 2min 48kHz stereo).
        var pcmBuf = ShortArray(min(maxSamples, srcRate * srcCh * 8).coerceAtLeast(4096))
        var pcmSize = 0
        val info = MediaCodec.BufferInfo()
        var sawInputEos = false
        var sawOutputEos = false
        try {
            while (!sawOutputEos && pcmSize < maxSamples) {
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val remaining = shortBuf.remaining().coerceAtMost(maxSamples - pcmSize)
                        if (remaining > 0) {
                            if (pcmSize + remaining > pcmBuf.size) {
                                val nextCap = max(pcmBuf.size * 2, pcmSize + remaining).coerceAtMost(maxSamples)
                                pcmBuf = pcmBuf.copyOf(nextCap)
                            }
                            shortBuf.get(pcmBuf, pcmSize, remaining)
                            pcmSize += remaining
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) sawOutputEos = true
                }
            }
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { extractor.release() }
        }
        if (pcmSize == 0) return false
        val srcArr = if (pcmSize == pcmBuf.size) pcmBuf else pcmBuf.copyOf(pcmSize)
        val resampled = AudioChunkMath.resampleTo16kMono(srcArr, srcRate, srcCh)
        outWavFile.writeBytes(AudioChunkMath.encodePcm16ToWav(resampled))
        return true
    }

    private fun readExifRotation(context: Context, uri: Uri): Float = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
    }.getOrDefault(0f)
}
