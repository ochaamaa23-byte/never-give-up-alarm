package com.vishwa.neverup.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/** Shared dark high-contrast accessible UI building blocks. */
object UiHelpers {

    val BG = Color.parseColor("#0B0E11")
    val CARD = Color.parseColor("#161B22")
    val BORDER = Color.parseColor("#30363D")
    val RED = Color.parseColor("#E50914")
    val GREEN = Color.parseColor("#2EA043")
    val AMBER = Color.parseColor("#D29922")
    val TEXT_PRIMARY = Color.parseColor("#F0F6FC")
    val TEXT_SECONDARY = Color.parseColor("#9BA3AE")

    fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

    fun rounded(context: Context, fill: Int, stroke: Int, radiusDp: Int = 14): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(dp(context, 1).coerceAtLeast(2), stroke)
        }

    fun makeCard(context: Context, strokeColor: Int = BORDER): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(context, 16)
            setPadding(pad, pad, pad, pad)
            background = rounded(context, CARD, strokeColor)
        }

    fun makeButton(
        context: Context,
        text: String,
        fill: Int = CARD,
        stroke: Int = BORDER,
        contentDescriptionText: String = text,
        onClick: () -> Unit
    ): Button = Button(context).apply {
        this.text = text
        this.contentDescription = contentDescriptionText
        isAllCaps = false
        textSize = 16f
        setTextColor(TEXT_PRIMARY)
        minHeight = dp(context, 52)
        val padH = dp(context, 16)
        val padV = dp(context, 12)
        setPadding(padH, padV, padH, padV)
        background = rounded(context, fill, stroke)
        setOnClickListener { onClick() }
    }

    fun makeTitle(context: Context, text: String, sizeSp: Float = 24f): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(TEXT_PRIMARY)
            typeface = Typeface.DEFAULT_BOLD
        }

    fun makeBody(context: Context, text: String = "", color: Int = TEXT_SECONDARY, sizeSp: Float = 15f): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
        }

    fun marginTop(context: Context, topDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, topDp)
        }

    fun formatKm(meters: Double): String =
        String.format(Locale.US, "%.2f km", (meters / 1000.0).coerceAtLeast(0.0))

    fun formatClock(secondsRemaining: Long): String {
        val safe = secondsRemaining.coerceAtLeast(0L)
        return String.format(Locale.US, "%02d:%02d", safe / 60L, safe % 60L)
    }
}
