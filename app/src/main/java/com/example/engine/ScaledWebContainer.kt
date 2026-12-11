package com.example.engine

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import kotlin.math.ceil
import kotlin.math.roundToInt

class ScaledWebContainer(context: Context) : FrameLayout(context) {
    private val minLogicalWidthPx: Int =
        (context.resources.displayMetrics.density * 360.0f).roundToInt().coerceAtLeast(320)

    init {
        clipChildren = true
        clipToPadding = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec)
        val availH = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(availW, availH)
        if (availW <= 0 || availH <= 0) {
            val zeroSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY)
            for (i in 0 until childCount) {
                getChildAt(i).measure(zeroSpec, zeroSpec)
            }
            return
        }
        val scale = if (availW < minLogicalWidthPx) availW.toFloat() / minLogicalWidthPx else 1.0f
        val logicalW = if (scale < 1.0f) minLogicalWidthPx else availW
        val logicalH = if (scale < 1.0f) ceil(availH / scale).toInt() else availH
        val childWSpec = MeasureSpec.makeMeasureSpec(logicalW, MeasureSpec.EXACTLY)
        val childHSpec = MeasureSpec.makeMeasureSpec(logicalH, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) {
            getChildAt(i).measure(childWSpec, childHSpec)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val availW = right - left
        val availH = bottom - top
        if (availW <= 0 || availH <= 0) return

        val scale = if (availW < minLogicalWidthPx) availW.toFloat() / minLogicalWidthPx else 1.0f
        val logicalW = if (scale < 1.0f) minLogicalWidthPx else availW
        val logicalH = if (scale < 1.0f) ceil(availH / scale).toInt() else availH
        for (i in 0 until childCount) {
            val child: View = getChildAt(i)
            child.layout(0, 0, logicalW, logicalH)
            child.pivotX = 0.0f
            child.pivotY = 0.0f
            child.scaleX = scale
            child.scaleY = scale
        }
    }
}
