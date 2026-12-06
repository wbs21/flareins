package com.rrajath.grove.ui.notes

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.rrajath.grove.R

/**
 * Portrait QR scanner with a camera window in the upper-middle of the screen.
 * The rest of the screen stays as a dark backdrop, unlike zxing's full-screen
 * CaptureActivity.
 */
class CompactCaptureActivity : CaptureActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        WindowCompat.setDecorFitsSystemWindows(window, true)
        super.onCreate(savedInstanceState)
    }

    override fun initializeContent(): DecoratedBarcodeView {
        val background = Color.rgb(18, 16, 24)
        val foreground = Color.rgb(244, 240, 247)
        val muted = Color.rgb(170, 160, 184)
        val accent = Color.rgb(232, 161, 140)

        val root = FrameLayout(this).apply { setBackgroundColor(background) }
        val dp = { value: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt() }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(16), 0)
        }
        val back = TextView(this).apply {
            text = "←"
            setTextColor(foreground)
            textSize = 24f
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.scanner_back)
            setOnClickListener { finish() }
        }
        toolbar.addView(back, LinearLayout.LayoutParams(dp(44), dp(56)))
        val title = TextView(this).apply {
            text = getString(R.string.scanner_title)
            setTextColor(foreground)
            textSize = 20f
            setPadding(dp(8), 0, 0, 0)
        }
        toolbar.addView(
            title,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(56)),
        )
        root.addView(
            toolbar,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)),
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
                topMargin = dp(72)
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
                topMargin = dp(72) + windowHeight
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

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        setContentView(root)
        return scanner
    }
}
