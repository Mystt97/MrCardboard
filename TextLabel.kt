package com.example.mrvr.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.opengl.GLES20
import android.opengl.GLUtils

/**
 * Текстура-надпись: рисуем Canvas'ом в Bitmap и загружаем в GL.
 * create() и draw*() вызываются только из GL-потока (после потери контекста — заново).
 */
class TextLabel(private val w: Int, private val h: Int) {

    private val tex = IntArray(1)
    val textureId: Int get() = tex[0]

    private val bmp: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bmp)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.15f
    }

    fun create() {
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    /** Кнопка: полупрозрачная плашка со скруглением, неоновая рамка и текст по центру. */
    fun drawButton(text: String, accent: Int) {
        bmp.eraseColor(Color.TRANSPARENT)
        val pad = h * 0.06f
        val rect = RectF(pad, pad, w - pad, h - pad)
        val r = h * 0.28f
        fill.color = Color.argb(160, 8, 12, 34)
        canvas.drawRoundRect(rect, r, r, fill)
        stroke.color = accent
        stroke.strokeWidth = h * 0.045f
        canvas.drawRoundRect(rect, r, r, stroke)

        textPaint.color = Color.WHITE
        textPaint.textSize = h * 0.36f
        while (textPaint.measureText(text) > w * 0.82f && textPaint.textSize > 8f) {
            textPaint.textSize *= 0.92f
        }
        val y = h / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(text, w / 2f, y, textPaint)
        upload()
    }

    /** Фоновая панель меню с заголовком. */
    fun drawPanel(title: String, accent: Int) {
        bmp.eraseColor(Color.TRANSPARENT)
        val pad = h * 0.02f
        val rect = RectF(pad, pad, w - pad, h - pad)
        val r = h * 0.08f
        fill.color = Color.argb(150, 6, 10, 28)
        canvas.drawRoundRect(rect, r, r, fill)
        stroke.color = accent
        stroke.strokeWidth = h * 0.012f
        canvas.drawRoundRect(rect, r, r, stroke)

        titlePaint.color = accent
        titlePaint.textSize = h * 0.085f
        val y = h * 0.11f - (titlePaint.descent() + titlePaint.ascent()) / 2f
        canvas.drawText(title, w / 2f, y, titlePaint)

        stroke.strokeWidth = h * 0.006f
        canvas.drawLine(w * 0.08f, h * 0.2f, w * 0.92f, h * 0.2f, stroke)
        upload()
    }

    private fun upload() {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
    }
}
