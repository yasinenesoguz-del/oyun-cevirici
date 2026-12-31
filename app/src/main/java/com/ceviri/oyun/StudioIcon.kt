package com.ceviri.oyun

import android.graphics.*
import android.graphics.drawable.Drawable
import androidx.core.graphics.PathParser

internal class StudioIcon(data: String, color: Int, size: Int) : Drawable() {
    private val path = requireNotNull(PathParser.createPathFromPathData(data))
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    init { setBounds(0,0,size,size) }
    override fun draw(canvas: Canvas) {
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width()/24f, bounds.height()/24f)
        canvas.drawPath(path,stroke)
        canvas.restore()
    }
    override fun setAlpha(alpha: Int) { stroke.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { stroke.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
