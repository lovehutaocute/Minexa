package com.mineserve.mobile.service

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.mineserve.ai.api.AiExecutionPhase
import com.mineserve.mobile.MainActivity
import com.mineserve.mobile.ai.AiExecutionSnapshotMapper
import com.mineserve.mobile.ai.AiLiveExecutionSnapshot
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 应用外 AI 智能体系统悬浮窗（基于 [WindowManager] `TYPE_APPLICATION_OVERLAY`）。
 *
 * 复用 [StatusOverlay.canDraw] 权限检查，采用纯原生轻量 View 树（零 Compose 窗口生命周期泄漏），
 * 兼容 Android 8–16（API 26–36）与异形屏安全区：
 * - 紧凑胶囊态（默认）：低遮挡展示阶段、步骤/耗时、当前操作与底部细进度条；
 * - 展开详情态（点击切换）：展示完整操作描述、后台进度、一键直达 AI 对话与停止执行；
 * - 全屏安全区自由拖动，默认错开 [StatusOverlay] 坐标避免重叠；
 * - 跟随系统深浅色模式自动适配配色，脱离窗口时立即释放动画与定时器回调。
 */
internal object AiAgentSystemOverlay {

    private const val TAG = "MinexaAiOverlay"

    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var lastSnapshot: AiLiveExecutionSnapshot = AiLiveExecutionSnapshot()
    private var isExpanded: Boolean = false
    private var onStopCallback: (() -> Unit)? = null
    private var onDismissCallback: (() -> Unit)? = null

    // 视图句柄（仅主线程读写）
    private var cardBgDrawable: GradientDrawable? = null
    private var dotView: View? = null
    private var dotPulseAnimator: ObjectAnimator? = null
    private var phaseBadgeView: TextView? = null
    private var metaTextView: TextView? = null
    private var toggleArrowView: TextView? = null
    private var closeBtnView: TextView? = null
    private var headlineView: TextView? = null
    private var detailContainer: LinearLayout? = null
    private var detailTextView: TextView? = null
    private var progressBar: ProgressBar? = null
    private var actionsRow: LinearLayout? = null
    private var openBtnView: TextView? = null
    private var stopBtnView: TextView? = null

    private var lastPosX: Int? = null
    private var lastPosY: Int? = null
    private var tickScheduled: Boolean = false

    private val elapsedTickRunnable = object : Runnable {
        override fun run() {
            tickScheduled = false
            if (rootView == null) return
            val snap = lastSnapshot
            if (snap.isBusy && snap.startedAtMs > 0L) {
                renderMetaLine(snap)
                scheduleNextTick()
            }
        }
    }

    fun isShowing(): Boolean = rootView != null

    fun showOrUpdate(
        context: Context,
        snapshot: AiLiveExecutionSnapshot,
        onStop: () -> Unit,
        onDismiss: () -> Unit
    ) {
        val appCtx = context.applicationContext
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { showOrUpdate(appCtx, snapshot, onStop, onDismiss) }
            return
        }
        if (!StatusOverlay.canDraw(appCtx)) {
            hide(appCtx)
            return
        }
        onStopCallback = onStop
        onDismissCallback = onDismiss
        lastSnapshot = snapshot

        if (rootView == null) {
            attachView(appCtx)
        }
        renderSnapshot(appCtx, snapshot)
    }

    fun hide(context: Context) {
        val appCtx = context.applicationContext
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { hide(appCtx) }
            return
        }
        cancelTick()
        dotPulseAnimator?.cancel()
        dotPulseAnimator = null

        val target = rootView ?: return
        rootView = null
        layoutParams = null
        cardBgDrawable = null
        dotView = null
        phaseBadgeView = null
        metaTextView = null
        toggleArrowView = null
        closeBtnView = null
        headlineView = null
        detailContainer = null
        detailTextView = null
        progressBar = null
        actionsRow = null
        openBtnView = null
        stopBtnView = null
        isExpanded = false

        runCatching {
            val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.removeViewImmediate(target)
        }.onFailure { err ->
            Log.w(TAG, "removeViewImmediate failed, fallback to removeView: ${err.message}")
            runCatching {
                val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.removeView(target)
            }
        }
    }

    private fun attachView(context: Context) {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = context.resources.displayMetrics
        val density = dm.density
        fun dp(v: Int) = (v * density).roundToInt()
        val dark = isDarkTheme(context)

        val bgColor = if (dark) 0xF0141A26.toInt() else 0xF6FFFFFF.toInt()
        val strokeColor = if (dark) 0x558EA6FF else 0x3D3B4C9C
        val primaryText = if (dark) 0xFFEAF0FA.toInt() else 0xFF1F2430.toInt()
        val secondaryText = if (dark) 0xFF9AA5BA.toInt() else 0xFF6B7385.toInt()
        val detailWellBg = if (dark) 0xFF1D2535.toInt() else 0xFFF3F5FA.toInt()

        val cardBg = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(bgColor)
            setStroke(dp(1).coerceAtLeast(1), strokeColor)
        }.also { cardBgDrawable = it }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            elevation = dp(10).toFloat()
            setPadding(dp(12), dp(9), dp(10), dp(9))
        }

        // ── 顶部行：脉动状态点 + 阶段徽章 + 步数耗时 + 展开/关闭 ──
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF48D597.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(7)
            }
        }.also { dotView = it }
        headerRow.addView(dot)

        val phaseBadge = TextView(context).apply {
            textSize = 10.5f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(6), dp(1), dp(6), dp(1))
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
        }.also { phaseBadgeView = it }
        headerRow.addView(phaseBadge)

        val metaText = TextView(context).apply {
            textSize = 10.5f
            setTextColor(secondaryText)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }.also { metaTextView = it }
        headerRow.addView(metaText)

        val toggleArrow = TextView(context).apply {
            text = "▾"
            textSize = 13f
            setTextColor(secondaryText)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(2), dp(6), dp(2))
            setOnClickListener {
                isExpanded = !isExpanded
                updateWindowSizeAndLayout(context)
                renderSnapshot(context, lastSnapshot)
            }
        }.also { toggleArrowView = it }
        headerRow.addView(toggleArrow)

        val closeBtn = TextView(context).apply {
            text = "×"
            textSize = 15f
            setTextColor(secondaryText)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(0), dp(4), dp(2))
            visibility = View.GONE
            setOnClickListener {
                onDismissCallback?.invoke()
                hide(context)
            }
        }.also { closeBtnView = it }
        headerRow.addView(closeBtn)

        card.addView(headerRow)

        // ── 操作主标题 ──
        val headline = TextView(context).apply {
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryText)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }.also { headlineView = it }
        card.addView(headline)

        // ── 展开态详情框（后台任务进度 / 审批说明 / 工具状态） ──
        val detailBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(detailWellBg)
            }
            setPadding(dp(9), dp(6), dp(9), dp(6))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }.also { detailContainer = it }

        val detailTv = TextView(context).apply {
            textSize = 11f
            setTextColor(secondaryText)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }.also { detailTextView = it }
        detailBox.addView(detailTv)
        card.addView(detailBox)

        // ── 进度条 ──
        val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 20
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(3).coerceAtLeast(3)
            ).apply { topMargin = dp(6) }
        }.also { progressBar = it }
        card.addView(bar)

        // ── 展开态快捷操作栏：打开对话 + 停止 ──
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }.also { actionsRow = it }

        val openBtn = TextView(context).apply {
            text = "打开对话"
            textSize = 11.5f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                openAiAgentScreen(context)
            }
        }.also { openBtnView = it }
        actions.addView(openBtn)

        val stopBtn = TextView(context).apply {
            text = "停止"
            textSize = 11.5f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener {
                onStopCallback?.invoke()
            }
        }.also { stopBtnView = it }
        actions.addView(stopBtn)

        card.addView(actions)

        val container = FrameLayout(context).apply {
            addView(
                card,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val initialWidth = if (isExpanded) dp(272) else dp(224)
        val params = WindowManager.LayoutParams(
            initialWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // 默认位于 StatusOverlay (y=80dp) 下方，避免双悬浮窗同时开启时重叠
            x = lastPosX ?: dp(12)
            y = lastPosY ?: dp(132)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        layoutParams = params

        // 自由拖动 + 轻点展开/收起
        var downRawX = 0f
        var downRawY = 0f
        var originX = 0
        var originY = 0
        var moved = false
        val touchSlop = dp(8)

        card.setOnTouchListener { _, event ->
            val lp = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    originX = lp.x
                    originY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        moved = true
                    }
                    if (moved) {
                        val metrics = context.resources.displayMetrics
                        val viewW = container.width.takeIf { it > 0 } ?: lp.width
                        val viewH = container.height.takeIf { it > 0 } ?: dp(64)
                        val maxX = (metrics.widthPixels - viewW - dp(6)).coerceAtLeast(dp(6))
                        val maxY = (metrics.heightPixels - viewH - dp(24)).coerceAtLeast(dp(24))
                        lp.x = (originX + dx).coerceIn(dp(6), maxX)
                        lp.y = (originY + dy).coerceIn(dp(24), maxY)
                        lastPosX = lp.x
                        lastPosY = lp.y
                        runCatching { wm.updateViewLayout(container, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        isExpanded = !isExpanded
                        updateWindowSizeAndLayout(context)
                        renderSnapshot(context, lastSnapshot)
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(container, params)
            rootView = container
        }.onFailure { err ->
            Log.w(TAG, "Unable to attach AI system overlay: ${err.message}")
            rootView = null
            layoutParams = null
        }
    }

    private fun updateWindowSizeAndLayout(context: Context) {
        val root = rootView ?: return
        val lp = layoutParams ?: return
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = context.resources.displayMetrics
        val density = dm.density
        fun dp(v: Int) = (v * density).roundToInt()

        lp.width = if (isExpanded) dp(272) else dp(224)
        val maxX = (dm.widthPixels - lp.width - dp(6)).coerceAtLeast(dp(6))
        lp.x = lp.x.coerceIn(dp(6), maxX)
        lastPosX = lp.x
        runCatching { wm.updateViewLayout(root, lp) }
    }

    private fun renderSnapshot(context: Context, snapshot: AiLiveExecutionSnapshot) {
        if (rootView == null) return
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).roundToInt()
        val dark = isDarkTheme(context)

        val accent = accentColorFor(snapshot, dark)
        val coral = if (dark) 0xFFFF9E93.toInt() else 0xFFE05248.toInt()
        val indigo = if (dark) 0xFF9FB0F0.toInt() else 0xFF3B4C9C.toInt()

        // 卡片边框随阶段平滑着重
        cardBgDrawable?.setStroke(dp(1).coerceAtLeast(1), withAlpha(accent, if (dark) 0x70 else 0x55))

        // 状态点颜色与脉动动画
        (dotView?.background as? GradientDrawable)?.setColor(accent)
        syncDotPulse(snapshot.isBusy || snapshot.requiresApproval)

        // 阶段徽章
        phaseBadgeView?.apply {
            text = snapshot.phaseLabel.ifBlank { "AI 运行中" }
            setTextColor(accent)
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(withAlpha(accent, if (dark) 0x2B else 0x1E))
            }
        }

        // 步数与实时耗时
        renderMetaLine(snapshot)

        // 标题与展开态控件显隐
        toggleArrowView?.text = if (isExpanded) "▴" else "▾"
        closeBtnView?.visibility = if (isExpanded || !snapshot.isRunningOrWaiting) View.VISIBLE else View.GONE

        headlineView?.apply {
            text = snapshot.operationHeadline
            maxLines = if (isExpanded) 2 else 1
        }

        val detailText = snapshot.operationSubtitle
        detailContainer?.visibility = if (isExpanded && detailText.isNotBlank()) View.VISIBLE else View.GONE
        detailTextView?.text = detailText

        // 进度条
        progressBar?.apply {
            val showBar = snapshot.isBusy && !snapshot.requiresApproval
            visibility = if (showBar) View.VISIBLE else View.GONE
            if (showBar) {
                val frac = snapshot.stepProgressFraction
                isIndeterminate = frac == null
                if (frac != null) {
                    progress = (frac * 100f).roundToInt().coerceIn(6, 100)
                }
                val track = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(withAlpha(accent, if (dark) 0x2E else 0x22))
                }
                val fill = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(accent)
                }
                val clip = ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)
                val layer = LayerDrawable(arrayOf(track, clip)).apply {
                    setId(0, android.R.id.background)
                    setId(1, android.R.id.progress)
                }
                progressDrawable = layer
                if (isIndeterminate) {
                    indeterminateTintList = android.content.res.ColorStateList.valueOf(accent)
                }
                val lp = layoutParams as? LinearLayout.LayoutParams
                if (lp != null) {
                    lp.height = if (isExpanded) dp(4).coerceAtLeast(4) else dp(2.5f.roundToInt()).coerceAtLeast(3)
                    layoutParams = lp
                }
            }
        }

        // 操作按钮（展开态或任务结束后显示快捷入口）
        val showActions = isExpanded || !snapshot.isRunningOrWaiting
        actionsRow?.visibility = if (showActions) View.VISIBLE else View.GONE
        if (showActions) {
            openBtnView?.apply {
                text = when {
                    snapshot.requiresApproval -> "前往处理"
                    !snapshot.isRunningOrWaiting -> "查看结果"
                    else -> "打开对话"
                }
                setTextColor(indigo)
                background = GradientDrawable().apply {
                    cornerRadius = dp(99).toFloat()
                    setColor(withAlpha(indigo, if (dark) 0x33 else 0x1C))
                    setStroke(dp(1).coerceAtLeast(1), withAlpha(indigo, 0x55))
                }
            }
            stopBtnView?.apply {
                visibility = if (snapshot.isRunningOrWaiting) View.VISIBLE else View.GONE
                setTextColor(coral)
                background = GradientDrawable().apply {
                    cornerRadius = dp(99).toFloat()
                    setColor(withAlpha(coral, if (dark) 0x2B else 0x1A))
                    setStroke(dp(1).coerceAtLeast(1), withAlpha(coral, 0x55))
                }
            }
        }

        // 按需启动/停止每秒计时刷新
        if (snapshot.isBusy && snapshot.startedAtMs > 0L) {
            scheduleNextTick()
        } else {
            cancelTick()
        }
    }

    private fun renderMetaLine(snapshot: AiLiveExecutionSnapshot) {
        val parts = buildList {
            if (snapshot.stepBadgeText.isNotEmpty() && snapshot.isRunningOrWaiting) {
                add("第 ${snapshot.stepBadgeText} 步")
            }
            if (snapshot.isBusy && snapshot.startedAtMs > 0L) {
                val elapsed = AiExecutionSnapshotMapper.formatElapsed(snapshot.startedAtMs)
                if (elapsed.isNotEmpty()) add(elapsed)
            }
        }
        metaTextView?.text = parts.joinToString(" · ")
    }

    private fun syncDotPulse(active: Boolean) {
        val target = dotView ?: return
        if (active) {
            if (dotPulseAnimator == null) {
                dotPulseAnimator = ObjectAnimator.ofFloat(target, View.ALPHA, 0.35f, 1f).apply {
                    duration = 850L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    start()
                }
            } else if (dotPulseAnimator?.isStarted != true) {
                dotPulseAnimator?.start()
            }
        } else {
            dotPulseAnimator?.cancel()
            dotPulseAnimator = null
            target.alpha = 1f
        }
    }

    private fun scheduleNextTick() {
        if (tickScheduled) return
        tickScheduled = true
        mainHandler.postDelayed(elapsedTickRunnable, 1000L)
    }

    private fun cancelTick() {
        tickScheduled = false
        mainHandler.removeCallbacks(elapsedTickRunnable)
    }

    private fun openAiAgentScreen(context: Context) {
        runCatching {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
                putExtra(MainActivity.EXTRA_OPEN_AI_AGENT, true)
            }
            context.startActivity(intent)
        }.onFailure { err ->
            Log.w(TAG, "Failed to bring MainActivity to foreground: ${err.message}")
        }
    }

    private fun isDarkTheme(context: Context): Boolean {
        val mask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mask == Configuration.UI_MODE_NIGHT_YES
    }

    private fun accentColorFor(snapshot: AiLiveExecutionSnapshot, dark: Boolean): Int = when {
        snapshot.requiresApproval -> if (dark) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()
        snapshot.phase == AiExecutionPhase.Error -> if (dark) 0xFFFF9E93.toInt() else 0xFFE05248.toInt()
        snapshot.phase == AiExecutionPhase.RunningTool -> if (dark) 0xFF6EE7B7.toInt() else 0xFF22A06B.toInt()
        !snapshot.isRunningOrWaiting && snapshot.phase == AiExecutionPhase.Idle ->
            if (dark) 0xFF6EE7B7.toInt() else 0xFF22A06B.toInt()
        else -> if (dark) 0xFF9FB0F0.toInt() else 0xFF3B4C9C.toInt()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}
