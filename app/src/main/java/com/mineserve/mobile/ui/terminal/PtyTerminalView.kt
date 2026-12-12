package com.mineserve.mobile.ui.terminal

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Hardware-accelerated canvas viewport for [TerminalSnapshot].
 *
 * Draws only visible rows inside the scroll window with a single reused [Paint],
 * avoiding Compose `LazyColumn` subcomposition and per-line `MultiParagraph` churn
 * under 1000+ lines/s bursts.
 */
internal class PtyTerminalView(context: Context) : View(context) {

    private var snapshot: TerminalSnapshot = TerminalSnapshot(emptyList(), 0, 0, 80, 24)
    private var rawMode: Boolean = false
    private var autoScrollPaused: Boolean = false
    private var defaultTextColor: Int = 0xFFE5E7EB.toInt()
    private var surfaceBgColor: Int = 0
    private var cursorBgColor: Int = 0xFF6366F1.toInt()
    private var cursorTextColor: Int = 0xFFFFFFFF.toInt()

    var onResizeGrid: ((Int, Int) -> Unit)? = null
    var onTapTerminal: (() -> Unit)? = null

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = spToPx(11.5f)
    }
    private val bgPaint = Paint()

    private val horizPadPx = dpToPx(12f)
    private val vertPadPx = dpToPx(10f)
    private val charWidthPx: Float
    private val rowHeightPx: Float
    private val baselineOffsetPx: Float

    private var lastGridCols = -1
    private var lastGridRows = -1
    private var lastSnapshotVersion = -1L
    private var lastAutoScrollPaused = false

    private val scroller = OverScroller(context)
    private var velocityTracker: VelocityTracker? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val maxFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity

    private var scrollOffsetPx = 0f
    private var userScrolledUp = false
    private var downY = 0f
    private var lastY = 0f
    private var isDragging = false

    init {
        isFocusable = true
        isClickable = true
        charWidthPx = textPaint.measureText("MMMMMMMMMM").div(10f).coerceAtLeast(1f)
        val fm = textPaint.fontMetrics
        val naturalHeight = fm.descent - fm.ascent
        rowHeightPx = maxOf(spToPx(16.5f), ceil(naturalHeight))
        baselineOffsetPx = ((rowHeightPx - naturalHeight) / 2f) - fm.ascent
    }

    fun updateState(
        snapshot: TerminalSnapshot,
        rawMode: Boolean,
        autoScrollPaused: Boolean,
        defaultTextColor: Int,
        surfaceBgColor: Int,
        cursorBgColor: Int,
        cursorTextColor: Int
    ) {
        val prevCount = this.snapshot.lines.size
        val versionChanged = snapshot.version != lastSnapshotVersion ||
            prevCount != snapshot.lines.size ||
            snapshot.cursorCol != this.snapshot.cursorCol
        val resumedAutoScroll = lastAutoScrollPaused && !autoScrollPaused
        val themeChanged = this.surfaceBgColor != surfaceBgColor || this.defaultTextColor != defaultTextColor

        this.snapshot = snapshot
        this.rawMode = rawMode
        this.autoScrollPaused = autoScrollPaused
        this.defaultTextColor = defaultTextColor
        this.cursorBgColor = cursorBgColor
        this.cursorTextColor = cursorTextColor
        if (this.surfaceBgColor != surfaceBgColor) {
            this.surfaceBgColor = surfaceBgColor
            setBackgroundColor(surfaceBgColor)
        }
        lastSnapshotVersion = snapshot.version
        lastAutoScrollPaused = autoScrollPaused

        if (resumedAutoScroll) {
            userScrolledUp = false
            scroller.forceFinished(true)
            scrollOffsetPx = maxScrollPx()
        } else if (!autoScrollPaused && !userScrolledUp && !isDragging && scroller.isFinished && versionChanged) {
            scrollOffsetPx = maxScrollPx()
        } else {
            scrollOffsetPx = scrollOffsetPx.coerceIn(0f, maxScrollPx())
        }

        if (versionChanged || resumedAutoScroll || themeChanged) {
            invalidate()
        }
    }

    override fun isOpaque(): Boolean = (surfaceBgColor ushr 24) == 0xFF

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val cols = ((w - horizPadPx * 2f) / charWidthPx).toInt().coerceIn(24, 240)
        val rows = ((h - vertPadPx * 2f) / rowHeightPx).toInt().coerceIn(8, 120)
        if (cols != lastGridCols || rows != lastGridRows) {
            lastGridCols = cols
            lastGridRows = rows
            onResizeGrid?.invoke(cols, rows)
        }
        if (!autoScrollPaused && !userScrolledUp) {
            scrollOffsetPx = maxScrollPx()
        } else {
            scrollOffsetPx = scrollOffsetPx.coerceIn(0f, maxScrollPx())
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollOffsetPx = scroller.currY.toFloat().coerceIn(0f, maxScrollPx())
            updateScrolledUpFlag()
            postInvalidateOnAnimation()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
        velocityTracker?.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!scroller.isFinished) scroller.abortAnimation()
                downY = event.y
                lastY = event.y
                isDragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = lastY - event.y
                if (!isDragging && abs(event.y - downY) > touchSlop) {
                    isDragging = true
                }
                if (isDragging) {
                    scrollOffsetPx = (scrollOffsetPx + dy).coerceIn(0f, maxScrollPx())
                    updateScrolledUpFlag()
                    invalidate()
                }
                lastY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val tracker = velocityTracker
                velocityTracker = null
                if (isDragging && tracker != null) {
                    tracker.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
                    val vy = tracker.yVelocity.roundToInt()
                    tracker.recycle()
                    if (abs(vy) >= minFlingVelocity) {
                        scroller.fling(
                            0,
                            scrollOffsetPx.roundToInt(),
                            0,
                            -vy,
                            0,
                            0,
                            0,
                            ceil(maxScrollPx()).toInt()
                        )
                        postInvalidateOnAnimation()
                    }
                } else {
                    tracker?.recycle()
                    performClick()
                }
                isDragging = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.recycle()
                velocityTracker = null
                isDragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTapTerminal?.invoke()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val lines = snapshot.lines
        if (lines.isEmpty() || height <= 0 || width <= 0) return

        val topContentPx = (scrollOffsetPx - vertPadPx).coerceAtLeast(0f)
        val firstRow = floor(topContentPx / rowHeightPx).toInt().coerceIn(0, lines.lastIndex)
        val bottomContentPx = scrollOffsetPx - vertPadPx + height
        val lastRow = floor(bottomContentPx / rowHeightPx).toInt().coerceIn(firstRow, lines.lastIndex)

        val clipLeft = horizPadPx
        val clipRight = (width - horizPadPx).coerceAtLeast(clipLeft + 1f)
        val saveCount = canvas.save()
        canvas.clipRect(clipLeft, 0f, clipRight, height.toFloat())

        for (idx in firstRow..lastRow) {
            val rowTop = vertPadPx + idx * rowHeightPx - scrollOffsetPx
            val baselineY = rowTop + baselineOffsetPx
            val styled = lines[idx]
            val showCursor = rawMode && idx == snapshot.cursorLineIndex
            drawLine(canvas, styled, rowTop, baselineY, showCursor, snapshot.cursorCol)
        }
        canvas.restoreToCount(saveCount)
    }

    private fun drawLine(
        canvas: Canvas,
        line: TerminalStyledLine,
        rowTop: Float,
        baselineY: Float,
        showCursor: Boolean,
        cursorCol: Int
    ) {
        if (line.spans.isEmpty()) {
            if (showCursor) {
                val cx = horizPadPx + cursorCol * charWidthPx
                bgPaint.color = cursorBgColor
                canvas.drawRect(cx, rowTop, cx + charWidthPx, rowTop + rowHeightPx, bgPaint)
            }
            return
        }

        var x = horizPadPx
        var col = 0
        for (span in line.spans) {
            val text = span.text
            if (text.isEmpty()) continue
            val cols = TerminalBuffer.displayWidth(text)
            val spanWidth = cols * charWidthPx

            if (span.bgArgb != null) {
                bgPaint.color = span.bgArgb
                canvas.drawRect(x, rowTop, x + spanWidth, rowTop + rowHeightPx, bgPaint)
            }

            textPaint.color = span.fgArgb ?: defaultTextColor
            textPaint.isFakeBoldText = span.bold

            if (!showCursor) {
                canvas.drawText(text, x, baselineY, textPaint)
            } else {
                drawSpanWithOptionalCursor(canvas, text, x, col, rowTop, baselineY, cursorCol)
            }
            x += spanWidth
            col += cols
        }

        if (showCursor && cursorCol >= col) {
            val cx = horizPadPx + cursorCol * charWidthPx
            bgPaint.color = cursorBgColor
            canvas.drawRect(cx, rowTop, cx + charWidthPx, rowTop + rowHeightPx, bgPaint)
        }
        textPaint.isFakeBoldText = false
    }

    private fun drawSpanWithOptionalCursor(
        canvas: Canvas,
        text: String,
        startX: Float,
        startCol: Int,
        rowTop: Float,
        baselineY: Float,
        cursorCol: Int
    ) {
        val spanCols = TerminalBuffer.displayWidth(text)
        if (cursorCol !in startCol until (startCol + spanCols)) {
            canvas.drawText(text, startX, baselineY, textPaint)
            return
        }
        var curCol = startCol
        var splitIdx = text.lastIndex
        for (i in text.indices) {
            val w = TerminalBuffer.charWidth(text[i])
            if (cursorCol < curCol + w) {
                splitIdx = i
                break
            }
            curCol += w
        }
        val splitWidthCols = TerminalBuffer.charWidth(text[splitIdx])
        val beforeCols = curCol - startCol
        if (splitIdx > 0) {
            canvas.drawText(text, 0, splitIdx, startX, baselineY, textPaint)
        }
        val cursorX = startX + beforeCols * charWidthPx
        val cursorW = splitWidthCols * charWidthPx
        bgPaint.color = cursorBgColor
        canvas.drawRect(cursorX, rowTop, cursorX + cursorW, rowTop + rowHeightPx, bgPaint)
        val savedColor = textPaint.color
        textPaint.color = cursorTextColor
        canvas.drawText(text, splitIdx, splitIdx + 1, cursorX, baselineY, textPaint)
        textPaint.color = savedColor
        if (splitIdx + 1 < text.length) {
            canvas.drawText(text, splitIdx + 1, text.length, cursorX + cursorW, baselineY, textPaint)
        }
    }

    private fun maxScrollPx(): Float {
        if (height <= 0) return 0f
        val totalHeight = snapshot.lines.size * rowHeightPx + vertPadPx * 2f
        return (totalHeight - height).coerceAtLeast(0f)
    }

    private fun updateScrolledUpFlag() {
        val max = maxScrollPx()
        userScrolledUp = max > 0f && scrollOffsetPx < max - rowHeightPx * 1.5f
    }

    private fun spToPx(sp: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        sp,
        resources.displayMetrics
    )

    private fun dpToPx(dp: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        dp,
        resources.displayMetrics
    )
}
