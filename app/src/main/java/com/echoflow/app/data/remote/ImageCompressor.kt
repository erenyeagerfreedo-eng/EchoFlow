package com.echoflow.app.data.remote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.palette.graphics.Palette
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

data class SavedCompressedImage(
    val file: File,
    val jpegBytes: ByteArray,
    val dominantColorInt: Int
)

object ImageCompressor {
    private const val MAX_DISPLAY_DIMENSION = 1080
    private const val MAX_API_DIMENSION = 640
    private const val DEFAULT_MUTED_TINT = 0xFF7A5642.toInt()

    fun compressAndSaveFromUri(context: Context, uri: Uri): SavedCompressedImage {
        val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
            try {
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }
        } ?: ExifInterface.ORIENTATION_NORMAL

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        }
        val sampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, MAX_DISPLAY_DIMENSION)
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: error("无法读取照片")

        return finalizeBitmap(context, rotateIfNeeded(decoded, orientation))
    }

    fun compressAndSaveFromFile(context: Context, sourceFile: File): SavedCompressedImage {
        val orientation = try {
            ExifInterface(sourceFile.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, boundsOpts)
        val sampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, MAX_DISPLAY_DIMENSION)
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeFile(sourceFile.absolutePath, decodeOpts)
            ?: error("无法读取拍摄照片")
        return finalizeBitmap(context, rotateIfNeeded(decoded, orientation))
    }

    /**
     * Generates a tasteful editorial desk-scene illustration JPEG so users can immediately
     * test Polaroid bubbles, TTS playback, and widgets even before entering an API key.
     */
    fun generateDemoDeskSnap(context: Context): SavedCompressedImage {
        val w = 960
        val h = 720
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Warm sunlit wall & wooden desk
        paint.color = Color.parseColor("#E8DFD1")
        canvas.drawRect(0f, 0f, w.toFloat(), h * 0.52f, paint)
        paint.color = Color.parseColor("#C7AE91")
        canvas.drawRect(0f, h * 0.52f, w.toFloat(), h.toFloat(), paint)
        paint.color = Color.parseColor("#B59A7D")
        canvas.drawRect(0f, h * 0.52f, w.toFloat(), h * 0.54f, paint)

        // Window light beam
        paint.color = Color.argb(48, 255, 248, 232)
        canvas.drawRect(60f, 0f, 430f, h * 0.52f, paint)

        // Laptop on center-left
        paint.color = Color.parseColor("#383633")
        canvas.drawRoundRect(RectF(170f, 220f, 510f, 440f), 18f, 18f, paint)
        paint.color = Color.parseColor("#F5F2EB")
        canvas.drawRoundRect(RectF(186f, 236f, 494f, 424f), 8f, 8f, paint)
        paint.color = Color.parseColor("#D9D3C7")
        canvas.drawRect(212f, 268f, 390f, 282f, paint)
        canvas.drawRect(212f, 298f, 456f, 310f, paint)
        canvas.drawRect(212f, 324f, 420f, 336f, paint)
        paint.color = Color.parseColor("#55524D")
        canvas.drawRoundRect(RectF(130f, 438f, 550f, 466f), 10f, 10f, paint)

        // Ceramic coffee mug on right
        paint.color = Color.parseColor("#F7F5F0")
        canvas.drawRoundRect(RectF(620f, 370f, 745f, 505f), 22f, 22f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 14f
        canvas.drawOval(RectF(726f, 396f, 774f, 474f), paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#6B4226")
        canvas.drawOval(RectF(628f, 368f, 737f, 394f), paint)

        // Notebook & pen foreground
        paint.color = Color.parseColor("#F2ECE1")
        canvas.drawRoundRect(RectF(230f, 515f, 540f, 650f), 10f, 10f, paint)
        paint.color = Color.parseColor("#D4652A")
        canvas.drawRect(230f, 515f, 250f, 650f, paint)
        paint.color = Color.parseColor("#C9C0B1")
        for (i in 0..4) {
            canvas.drawRect(274f, 546f + i * 20f, 506f, 549f + i * 20f, paint)
        }

        // Potted succulent far right
        paint.color = Color.parseColor("#B5654D")
        canvas.drawRoundRect(RectF(775f, 315f, 880f, 405f), 14f, 14f, paint)
        paint.color = Color.parseColor("#5C7A5E")
        canvas.drawOval(RectF(778f, 260f, 838f, 332f), paint)
        canvas.drawOval(RectF(820f, 248f, 878f, 326f), paint)
        canvas.drawOval(RectF(798f, 232f, 856f, 315f), paint)

        return finalizeBitmap(context, bmp)
    }

    private fun finalizeBitmap(context: Context, input: Bitmap): SavedCompressedImage {
        val displayBmp = scaleDown(input, MAX_DISPLAY_DIMENSION)
        val dir = File(context.filesDir, "snaps").apply { mkdirs() }
        val file = File(dir, "snap_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { out ->
            displayBmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        }

        // 发送给视觉 API 的极速轻量副本（640px + 70% 画质，视觉 token 直接砍半）
        val apiBmp = scaleDown(displayBmp, MAX_API_DIMENSION)
        val baos = ByteArrayOutputStream()
        apiBmp.compress(Bitmap.CompressFormat.JPEG, 70, baos)
        val jpegBytes = baos.toByteArray()

        return SavedCompressedImage(
            file = file,
            jpegBytes = jpegBytes,
            dominantColorInt = DEFAULT_MUTED_TINT
        )
    }

    private fun scaleDown(bitmap: Bitmap, maxDim: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / longest.toFloat()
        val newW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val newH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }

    private fun rotateIfNeeded(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun computeInSampleSize(width: Int, height: Int, reqMax: Int): Int {
        var inSample = 1
        while (max(width / inSample, height / inSample) > reqMax * 2) {
            inSample *= 2
        }
        return inSample
    }

    private fun dampenSaturation(colorInt: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(colorInt, hsv)
        hsv[1] = hsv[1].coerceAtMost(0.38f)
        hsv[2] = hsv[2].coerceIn(0.28f, 0.62f)
        return Color.HSVToColor(hsv)
    }
}
