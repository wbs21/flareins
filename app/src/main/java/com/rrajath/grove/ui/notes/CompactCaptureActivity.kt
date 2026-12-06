package com.rrajath.grove.ui.notes

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.rrajath.grove.R

/**
 * Portrait QR scanner with a camera window in the upper-middle of the screen.
 * The rest of the screen stays as a dark backdrop, unlike zxing's full-screen
 * CaptureActivity.
 */
class CompactCaptureActivity : CaptureActivity() {

    override fun initializeContent(): DecoratedBarcodeView {
        val background = Color.rgb(18, 16, 24)
        val foreground = Color.rgb(244, 240, 247)
        val muted = Color.rgb(170, 160, 184)
        val accent = Color.rgb(232, 161, 140)

        val root = FrameLayout(this).apply { setBackgroundColor(background) }
        val dp = { value: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt() }

        val title = TextView(this).apply {
            text = getString(R.string.scanner_title)
            setTextColor(foreground)
            textSize = 20f
            gravity = Gravity.CENTER
            setPadding(0, dp(28), 0, 0)
        }
        root.addView(
            title,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        val windowHeight = dp(320)
        val windowWidth = resources.displayMetrics.widthPixels - dp(48)
        val frame = FrameLayout(this).apply {
            setBackground(GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(Color.BLACK)
                setStroke(dp(2), accent)
            })
            clipToOutline = true
        }
        val scanner = DecoratedBarcodeView(this)
        scanner.setStatusText(getString(R.string.scanner_inside_hint))
        val inset = dp(3)
        frame.addView(
            scanner,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ).apply { setMargins(inset, inset, inset, inset) },
        )
        root.addView(
            frame,
            FrameLayout.LayoutParams(windowWidth, windowHeight).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = dp(96)
            },
        )

        val help = TextView(this).apply {
            text = getString(R.string.scanner_help)
            setTextColor(muted)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(22), dp(32), 0)
        }
        root.addView(
            help,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.TOP
                topMargin = dp(96) + windowHeight
            },
        )

        val cancel = TextView(this).apply {
            text = getString(R.string.scanner_cancel)
            setTextColor(accent)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(14), dp(20), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
        }
        root.addView(
            cancel,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(32)
            },
        )

        setContentView(root)
        return scanner
    }
}
