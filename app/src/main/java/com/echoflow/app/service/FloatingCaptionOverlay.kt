package com.echoflow.app.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

/**
 * Pure Android Views translucent graphite floating subtitle overlay (zero ComposeView overhead).
 * Preserves full session transcript in an expandable ScrollView and provides one-tap "复制" (copy all).
 */
class FloatingCaptionOverlay(
    private val context: Context,
    private val onCopyAllClick: () -> Int,
    private val onGrabClick: () -> Unit,
    private val onToggleBilingualClick: () -> Unit = {}
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootBar: LinearLayout? = null
    private var rootOrb: LinearLayout? = null
    private var badgeView: TextView? = null
    private var enView: TextView? = null
    private var zhView: TextView? = null
    private var historyScroll: ScrollView? = null
    private var historyTextView: TextView? = null
    private var expandBtn: TextView? = null
    private var modeBtn: TextView? = null
    private var copyBtn: TextView? = null
    private var grabBtn: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var isCollapsed = false
    private var isHistoryExpanded = false
    private var isShowing = false
    private var isBilingual = true
    private var latestCount = 0
    private var lastHistoryRendered = ""

    private fun dp(v: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics
    ).toInt()

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    @SuppressLint("ClickableViewAccessibility")
    fun show(sourceLabel: String) {
        mainHandler.post {
            if (isShowing || !canDrawOverlays()) return@post
            val screenW = context.resources.displayMetrics.widthPixels

            val lp = WindowManager.LayoutParams(
                (screenW * 0.94f).toInt(),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(116f)
            }
            params = lp

            val barBg = GradientDrawable().apply {
                setColor(Color.parseColor("#EB12151E"))
                cornerRadius = dp(18f).toFloat()
                setStroke(dp(0.8f).coerceAtLeast(1), Color.parseColor("#38FFFFFF"))
            }

            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = barBg
                setPadding(dp(12f), dp(10f), dp(10f), dp(10f))
            }

            // Top row: indicator dot + compact live 2-line caption + right controls
            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val leftCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, 0, dp(8f), 0)
            }
            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(7f), dp(7f)).apply {
                    bottomMargin = dp(3f)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#60A5FA"))
                }
            }
            val badge = TextView(context).apply {
                text = sourceLabel
                setTextColor(Color.parseColor("#9AA4B8"))
                textSize = 9.5f
                typeface = Typeface.MONOSPACE
            }
            badgeView = badge
            leftCol.addView(dot)
            leftCol.addView(badge)

            // Center live caption (tap to expand/collapse full history!)
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { toggleHistoryExpanded() }
            }
            val enTv = TextView(context).apply {
                text = "Listening..."
                setTextColor(Color.parseColor("#F4F7FC"))
                textSize = 13.5f
                minLines = 2
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.START
            }
            val zhTv = TextView(context).apply {
                text = ""
                setTextColor(Color.parseColor("#AEBAD0"))
                textSize = 11.5f
                minLines = 1
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2f), 0, 0)
                visibility = if (isBilingual) View.VISIBLE else View.GONE
            }
            enView = enTv
            zhView = zhTv
            textCol.addView(enTv)
            textCol.addView(zhTv)

            // Action strip: Copy All + Grab + Expand/Collapse History + Minimize
            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6f), 0, 0, 0)
            }
            val copyTv = TextView(context).apply {
                text = "复制"
                setTextColor(Color.parseColor("#FFFFFF"))
                textSize = 11f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                background = makeCobaltSolidBg(false)
                setPadding(dp(9f), dp(6f), dp(9f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(5f) }
                setOnClickListener {
                    val copiedCount = onCopyAllClick()
                    if (copiedCount > 0) flashCopied(copiedCount)
                }
            }
            copyBtn = copyTv

            val grabTv = TextView(context).apply {
                text = "抓句"
                setTextColor(Color.parseColor("#93C5FD"))
                textSize = 11f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                background = makePillOutlineBg(false)
                setPadding(dp(9f), dp(6f), dp(9f), dp(6f))
                setOnClickListener {
                    onGrabClick()
                    flashGrabbed()
                }
            }
            grabBtn = grabTv

            val modeTv = TextView(context).apply {
                text = if (isBilingual) "双语" else "纯英"
                setTextColor(Color.parseColor("#DCE6FA"))
                textSize = 10.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                background = makePillOutlineBg(false)
                setPadding(dp(7f), dp(5f), dp(7f), dp(5f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(4f) }
                setOnClickListener { onToggleBilingualClick() }
            }
            modeBtn = modeTv

            val expandTv = TextView(context).apply {
                text = "全文"
                setTextColor(Color.parseColor("#AEBAD0"))
                textSize = 11f
                setPadding(dp(6f), dp(6f), dp(4f), dp(6f))
                setOnClickListener { toggleHistoryExpanded() }
            }
            expandBtn = expandTv

            val collapseTv = TextView(context).apply {
                text = "—"
                setTextColor(Color.parseColor("#9AA4B8"))
                textSize = 14f
                setPadding(dp(6f), dp(4f), dp(4f), dp(4f))
                setOnClickListener { toggleCollapse(true) }
            }
            btnRow.addView(modeTv)
            btnRow.addView(copyTv)
            btnRow.addView(grabTv)
            btnRow.addView(expandTv)
            btnRow.addView(collapseTv)

            topRow.addView(leftCol)
            topRow.addView(textCol)
            topRow.addView(btnRow)

            // Expandable full-session ScrollView transcript panel (hidden until tapped)
            val hScroll = ScrollView(context).apply {
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(210f)
                ).apply { topMargin = dp(8f) }
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1AFFFFFF"))
                    cornerRadius = dp(12f).toFloat()
                }
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            }
            val hTv = TextView(context).apply {
                text = "暂无累计字幕"
                setTextColor(Color.parseColor("#E6ECF7"))
                textSize = 12.5f
                setLineSpacing(dp(3f).toFloat(), 1.0f)
                // 移除 setTextIsSelectable(true)，杜绝每 220ms 刷新文本触发系统焦点重算导致乱跳
            }
            hScroll.addView(hTv)
            historyScroll = hScroll
            historyTextView = hTv

            root.addView(topRow)
            root.addView(hScroll)
            attachDragListener(topRow, isOrb = false)

            // Collapsed 46dp orb
            val orbBg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#EB12151E"))
                setStroke(dp(1f), Color.parseColor("#6660A5FA"))
            }
            val orb = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                background = orbBg
                layoutParams = LinearLayout.LayoutParams(dp(46f), dp(46f))
                val orbDot = TextView(context).apply {
                    text = "CC"
                    setTextColor(Color.parseColor("#60A5FA"))
                    textSize = 12f
                    typeface = Typeface.MONOSPACE
                }
                addView(orbDot)
            }
            attachDragListener(orb, isOrb = true)

            rootBar = root
            rootOrb = orb
            isCollapsed = false
            isHistoryExpanded = false

            try {
                windowManager.addView(root, lp)
                isShowing = true
            } catch (_: Exception) {
                isShowing = false
            }
        }
    }

    fun updateHistory(
        en: String,
        zh: String,
        fullHistoryText: String,
        sentenceCount: Int,
        sourceLabel: String,
        bilingual: Boolean = true
    ) {
        mainHandler.post {
            if (!isShowing) return@post
            latestCount = sentenceCount
            isBilingual = bilingual
            badgeView?.text = sourceLabel
            modeBtn?.text = if (bilingual) "双语" else "纯英"
            enView?.text = en.ifBlank { "Listening..." }
            zhView?.text = if (bilingual) zh else ""
            zhView?.visibility = if (bilingual) View.VISIBLE else View.GONE

            val nextHistory = fullHistoryText.ifBlank { "暂无累计字幕" }
            if (nextHistory != lastHistoryRendered) {
                val scroll = historyScroll
                val child = scroll?.getChildAt(0)
                val wasNearBottom = if (scroll != null && child != null) {
                    scroll.scrollY + scroll.height >= child.height - dp(40f)
                } else {
                    true
                }
                lastHistoryRendered = nextHistory
                historyTextView?.text = nextHistory
                if (isHistoryExpanded && wasNearBottom && scroll != null) {
                    scroll.post {
                        val content = scroll.getChildAt(0)
                        if (content != null) {
                            scroll.scrollTo(0, content.height)
                        }
                    }
                }
            }
            if (expandBtn?.text?.toString() != "收起") {
                expandBtn?.text = if (sentenceCount > 0) "全文($sentenceCount)" else "全文"
            }
        }
    }

    fun flashGrabbed() {
        mainHandler.post {
            val tv = grabBtn ?: return@post
            tv.text = "已抓"
            tv.setTextColor(Color.parseColor("#0B1224"))
            tv.background = makePillOutlineBg(true)
            mainHandler.postDelayed({
                tv.text = "抓句"
                tv.setTextColor(Color.parseColor("#93C5FD"))
                tv.background = makePillOutlineBg(false)
            }, 900)
        }
    }

    fun flashCopied(count: Int) {
        mainHandler.post {
            val tv = copyBtn ?: return@post
            tv.text = "已复制$count"
            tv.background = makeCobaltSolidBg(true)
            mainHandler.postDelayed({
                tv.text = "复制"
                tv.background = makeCobaltSolidBg(false)
            }, 1100)
        }
    }

    fun hide() {
        mainHandler.post {
            if (!isShowing) return@post
            try {
                rootBar?.let { if (it.isAttachedToWindow) windowManager.removeView(it) }
                rootOrb?.let { if (it.isAttachedToWindow) windowManager.removeView(it) }
            } catch (_: Exception) {}
            rootBar = null
            rootOrb = null
            isShowing = false
        }
    }

    private fun toggleHistoryExpanded() {
        val scroll = historyScroll ?: return
        isHistoryExpanded = !isHistoryExpanded
        scroll.visibility = if (isHistoryExpanded) View.VISIBLE else View.GONE
        expandBtn?.text = if (isHistoryExpanded) "收起" else if (latestCount > 0) "全文($latestCount)" else "全文"
        if (isHistoryExpanded) {
            scroll.post {
                val content = scroll.getChildAt(0)
                if (content != null) scroll.scrollTo(0, content.height)
            }
        }
        val lp = params ?: return
        rootBar?.let { bar ->
            try {
                if (bar.isAttachedToWindow) windowManager.updateViewLayout(bar, lp)
            } catch (_: Exception) {}
        }
    }

    private fun toggleCollapse(collapse: Boolean) {
        val bar = rootBar ?: return
        val orb = rootOrb ?: return
        val lp = params ?: return
        if (collapse == isCollapsed || !isShowing) return
        isCollapsed = collapse
        try {
            val screenW = context.resources.displayMetrics.widthPixels
            if (collapse) {
                if (bar.isAttachedToWindow) windowManager.removeView(bar)
                lp.width = dp(46f)
                lp.height = dp(46f)
                lp.gravity = Gravity.TOP or Gravity.END
                lp.x = dp(12f)
                windowManager.addView(orb, lp)
            } else {
                if (orb.isAttachedToWindow) windowManager.removeView(orb)
                lp.width = (screenW * 0.94f).toInt()
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT
                lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                lp.x = 0
                windowManager.addView(bar, lp)
            }
        } catch (_: Exception) {}
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(view: View, isOrb: Boolean) {
        var initialY = 0
        var initialX = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            val lp = params ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    if (moved) {
                        lp.y = (initialY + dy).coerceAtLeast(dp(36f))
                        if (isOrb) {
                            lp.x = (initialX - dx).coerceAtLeast(0)
                        }
                        try {
                            val rootTarget = if (isOrb) view else (rootBar ?: view)
                            windowManager.updateViewLayout(rootTarget, lp)
                        } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved && isOrb) {
                        toggleCollapse(false)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun makeCobaltSolidBg(flashed: Boolean): GradientDrawable = GradientDrawable().apply {
        setColor(if (flashed) Color.parseColor("#16A34A") else Color.parseColor("#2563EB"))
        cornerRadius = dp(12f).toFloat()
    }

    private fun makePillOutlineBg(active: Boolean): GradientDrawable = GradientDrawable().apply {
        setColor(if (active) Color.parseColor("#60A5FA") else Color.parseColor("#1E293B"))
        cornerRadius = dp(12f).toFloat()
        setStroke(1, Color.parseColor("#6660A5FA"))
    }
}
