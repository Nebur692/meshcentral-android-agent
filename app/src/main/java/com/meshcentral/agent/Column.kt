package com.meshcentral.agent

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout

/** A column of text no wider than is easy to read, in the middle. / Una columna no más ancha de lo que se lee bien, en el centro. */
class Column(context: Context, attributes: AttributeSet?) : LinearLayout(context, attributes) {
    private val side = paddingLeft

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val spare = MeasureSpec.getSize(widthMeasureSpec) - (WIDTH_DP * resources.displayMetrics.density).toInt()
        val padding = maxOf(side, spare / 2)
        if (paddingLeft != padding) setPadding(padding, paddingTop, padding, paddingBottom)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private companion object { const val WIDTH_DP = 600 }
}
