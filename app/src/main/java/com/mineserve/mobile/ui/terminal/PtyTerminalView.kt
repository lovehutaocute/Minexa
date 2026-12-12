package com.mineserve.mobile.ui.terminal

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Hardware-accelerated canvas viewport for [TerminalSnapshot].
 *
 * Draws only visible rows inside the scroll window with a single reused [Paint],
 * avoiding Compose `LazyColumn` subcomposition and per-line `MultiParagraph` churn
 * under 1000+ lines/s bursts.
 *
 * Span horizontal advances are measured directly with [Paint.measureText] (never
 * approximated via `cols * width("M")`) so fallback CJK and emoji glyphs stay aligned
 * with zero cumulative drift, and long-press + handle drag selection operates directly
 * against [TerminalSnapshot.lines].
 */
internal class PtyTerminalView(context: Context) : View(context) {

    private var snapshot: TerminalSnapshot = TerminalSnapshot(emptyList(), 0, 0, 80, 24)
    private var rawMode: Boolean = false
    private var autoScrollPaused: Boolean = false
    private var defaultTextColor: Int = 0xFFE5E7EB.toInt()
    private var surfaceBgColor: Int = 0
    private var cursorBgColor: Int = 0xFF6366F1.toInt()
    private var cursorTextColor: Int = 0xFFFFFFFF.toInt()
    private var selectionBgColor: Int = 0x596366F1
    private var selectionHandleColor: Int = 0xFF6366F1.toInt()

    var onResizeGrid: ((Int, Int) -> Unit)? = null
    var onTapTerminal: (() -> Unit)? = null
    var onSelectionChanged: ((hasSelection: Boolean, selectedLength: Int) -> Unit)? = null

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = spToPx(11.5f)
    }
    private val bgPaint = Paint()
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textMeasurer = TerminalTextMeasurer { text, start, end, bold ->
        if (start >= end) {
            0f
        } else {
            textPaint.isFakeBoldText = bold
            textPaint.measureText(text, start, end)
        }
    }

    private val horizPadPx = dpToPx(12f)
    private val vertPadPx = dpToPx(10f)
    private val handleRadiusPx = dpToPx(8f)
    private val handleHitRadiusPx = dpToPx(24f)
    private val charWidthPx: Float
    private val spaceWidthPx: Float
    private val rowHeightPx: Float
    private val baselineOffsetPx: Float

    private var lastGridCols = -1
    private var lastGridRows = -1
    private var lastSnapshotVersion = -1L
    private var lastAutoScrollPaused = false

    private val scroller = OverScroller(context)
    private var velocityTracker: VelocityTracker? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong()
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val maxFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity

    private var scrollOffsetPx = 0f
    private var userScrolledUp = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var isDragging = false

    // Selection endpoints in snapshot row & plainText char index coordinates
    var startRow: Int = -1
        private set
    var startCol: Int = -1
        private set
    var endRow: Int = -1
        private set
    var endCol: Int = -1
        private set
    private var startLineId: Long = -1L
    private var endLineId: Long = -1L

    private enum class DragHandle { NONE, START, END }

    private var draggingHandle = DragHandle.NONE
    private var longPressTriggered = false
    private var lastAutoScrollTimeMs = 0L

    val hasSelection: Boolean
        get() = startRow >= 0 && endRow >= 0 && (startRow != endRow || startCol != endCol)

    private val longPressRunnable = Runnable {
        if (!isAttachedToWindow || snapshot.lines.isEmpty()) return@Runnable
        longPressTriggered = true
        isDragging = false
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        beginSelectionAt(downX, downY)
        invalidate()
    }

    private val edgeScrollRunnable = object : Runnable {
        override fun run() {
            if (!longPressTriggered && draggingHandle == DragHandle.NONE) return
            val edgeBand = rowHeightPx * 1.5f
            val delta = when {
                lastY < edgeBand -> -((edgeBand - lastY) / edgeBand)
                lastY > height - edgeBand -> ((lastY - (height - edgeBand)) / edgeBand)
                else -> 0f
            }
            if (delta == 0f) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastAutoScrollTimeMs).coerceIn(8L, 50L)) / 1000f
            lastAutoScrollTimeMs = now
            val stepPx = delta * dpToPx(240f) * dt
            val prevOffset = scrollOffsetPx
            scrollOffsetPx = (scrollOffsetPx + stepPx).coerceIn(0f, maxScrollPx())
            if (scrollOffsetPx != prevOffset) {
                updateScrolledUpFlag()
                val targetY = if (draggingHandle != DragHandle.NONE) lastY - handleDragYOffsetPx() else lastY
                updateActiveDragTarget(lastX, targetY)
                invalidate()
            }
            postOnAnimation(this)
        }
    }

    init {
        isFocusable = true
        isClickable = true
        charWidthPx = textPaint.measureText("MMMMMMMMMM").div(10f).coerceAtLeast(1f)
        spaceWidthPx = textPaint.measureText(" ").coerceAtLeast(charWidthPx * 0.5f)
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
        cursorTextColor: Int,
        selectionBgColor: Int = (cursorBgColor and 0x00FFFFFF) or 0x59000000,
        selectionHandleColor: Int = (cursorBgColor and 0x00FFFFFF) or 0xFF000000.toInt()
    ) {
        val prevCount = this.snapshot.lines.size
        val versionChanged = snapshot.version != lastSnapshotVersion ||
            prevCount != snapshot.lines.size ||
            snapshot.cursorCol != this.snapshot.cursorCol
        val resumedAutoScroll = lastAutoScrollPaused && !autoScrollPaused
        val themeChanged = this.surfaceBgColor != surfaceBgColor ||
            this.defaultTextColor != defaultTextColor ||
            this.selectionBgColor != selectionBgColor ||
            this.selectionHandleColor != selectionHandleColor

        this.snapshot = snapshot
        this.rawMode = rawMode
        this.autoScrollPaused = autoScrollPaused
        this.defaultTextColor = defaultTextColor
        this.cursorBgColor = cursorBgColor
        this.cursorTextColor = cursorTextColor
        this.selectionBgColor = selectionBgColor
        this.selectionHandleColor = selectionHandleColor
        if (this.surfaceBgColor != surfaceBgColor) {
            this.surfaceBgColor = surfaceBgColor
            setBackgroundColor(surfaceBgColor)
        }
        lastSnapshotVersion = snapshot.version
        lastAutoScrollPaused = autoScrollPaused

        remapSelectionAfterSnapshotUpdate(snapshot.lines)

        if (resumedAutoScroll && !hasSelection) {
            userScrolledUp = false
            scroller.forceFinished(true)
            scrollOffsetPx = maxScrollPx()
        } else if (!autoScrollPaused && !userScrolledUp && !isDragging && !hasSelection &&
            draggingHandle == DragHandle.NONE && scroller.isFinished && versionChanged
        ) {
            scrollOffsetPx = maxScrollPx()
        } else {
            scrollOffsetPx = scrollOffsetPx.coerceIn(0f, maxScrollPx())
        }

        if (versionChanged || resumedAutoScroll || themeChanged) {
            invalidate()
        }
    }

    fun getSelectedText(): String =
        TerminalLineLayout.extractSelectedText(snapshot.lines, startRow, startCol, endRow, endCol)

    fun selectAll() {
        val lines = snapshot.lines
        if (lines.isEmpty()) {
            clearSelection()
            return
        }
        startRow = 0
        startCol = 0
        endRow = lines.lastIndex
        endCol = lines.last().plainText.length
        startLineId = lines.first().id
        endLineId = lines.last().id
        notifySelectionChanged()
        invalidate()
    }

    fun clearSelection() {
        if (startRow == -1 && startCol == -1 && endRow == -1 && endCol == -1) return
        startRow = -1
        startCol = -1
        endRow = -1
        endCol = -1
        startLineId = -1L
        endLineId = -1L
        draggingHandle = DragHandle.NONE
        removeCallbacks(edgeScrollRunnable)
        notifySelectionChanged()
        invalidate()
    }

    override fun isOpaque(): Boolean = (surfaceBgColor ushr 24) == 0xFF

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        removeCallbacks(edgeScrollRunnable)
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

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
        if (!autoScrollPaused && !userScrolledUp && !hasSelection) {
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
                removeCallbacks(longPressRunnable)
                removeCallbacks(edgeScrollRunnable)
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                isDragging = false
                longPressTriggered = false
                draggingHandle = hitTestSelectionHandle(event.x, event.y)
                if (draggingHandle != DragHandle.NONE) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                } else if (snapshot.lines.isNotEmpty()) {
                    postDelayed(longPressRunnable, longPressTimeoutMs)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                lastX = event.x
                lastY = event.y
                if (draggingHandle != DragHandle.NONE) {
                    updateActiveDragTarget(event.x, event.y - handleDragYOffsetPx())
                    maybeStartEdgeScroll()
                    invalidate()
                    return true
                }
                if (longPressTriggered) {
                    updateActiveDragTarget(event.x, event.y)
                    maybeStartEdgeScroll()
                    invalidate()
                    return true
                }
                if (!isDragging && hypot(event.x - downX, event.y - downY) > touchSlop) {
                    isDragging = true
                    removeCallbacks(longPressRunnable)
                }
                if (isDragging) {
                    val dy = lastScrollRefY - event.y
                    scrollOffsetPx = (scrollOffsetPx + dy).coerceIn(0f, maxScrollPx())
                    updateScrolledUpFlag()
                    invalidate()
                }
                lastScrollRefY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                removeCallbacks(edgeScrollRunnable)
                val tracker = velocityTracker
                velocityTracker = null

                when {
                    draggingHandle != DragHandle.NONE || longPressTriggered -> {
                        tracker?.recycle()
                        draggingHandle = DragHandle.NONE
                        longPressTriggered = false
                        if (!hasSelection) {
                            clearSelection()
                        } else {
                            notifySelectionChanged()
                        }
                        invalidate()
                    }
                    isDragging && tracker != null -> {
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
                    }
                    else -> {
                        tracker?.recycle()
                        if (hasSelection) {
                            clearSelection()
                        } else {
                            performClick()
                        }
                    }
                }
                isDragging = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                removeCallbacks(edgeScrollRunnable)
                velocityTracker?.recycle()
                velocityTracker = null
                isDragging = false
                longPressTriggered = false
                draggingHandle = DragHandle.NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private var lastScrollRefY = 0f

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            lastScrollRefY = event.y
        }
        return super.dispatchTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTapTerminal?.invoke()
        return true
    }

    private fun remapSelectionAfterSnapshotUpdate(lines: List<TerminalStyledLine>) {
        if (startRow < 0 || endRow < 0) return
        if (lines.isEmpty()) {
            clearSelection()
            return
        }
        val mappedStart = if (startLineId > 0L) lines.indexOfFirst { it.id == startLineId } else startRow
        val mappedEnd = if (endLineId > 0L) lines.indexOfFirst { it.id == endLineId } else endRow
        if (mappedStart < 0 && mappedEnd < 0) {
            clearSelection()
            return
        }
        val prevNorm = TerminalLineLayout.normalizeSelection(startRow, startCol, endRow, endCol)
        val newStartRow = if (mappedStart >= 0) mappedStart else 0
        val newEndRow = if (mappedEnd >= 0) mappedEnd else lines.lastIndex
        val newStartCol = if (mappedStart >= 0) {
            startCol.coerceIn(0, lines[newStartRow].plainText.length)
        } else {
            0
        }
        val newEndCol = if (mappedEnd >= 0) {
            endCol.coerceIn(0, lines[newEndRow].plainText.length)
        } else {
            lines[newEndRow].plainText.length
        }
        startRow = newStartRow
        startCol = newStartCol
        endRow = newEndRow
        endCol = newEndCol
        startLineId = lines[newStartRow].id
        endLineId = lines[newEndRow].id
        val newNorm = TerminalLineLayout.normalizeSelection(startRow, startCol, endRow, endCol)
        if (prevNorm != newNorm) {
            notifySelectionChanged()
        }
    }

    private fun beginSelectionAt(x: Float, y: Float) {
        val lines = snapshot.lines
        if (lines.isEmpty()) return
        val row = rowIndexForY(y, lines.size)
        val line = lines[row]
        if (line.plainText.isEmpty()) {
            startRow = row
            startCol = 0
            endRow = row
            endCol = 0
        } else {
            val charIdx = TerminalLineLayout.charIndexForX(
                line = line,
                targetX = x,
                startX = horizPadPx,
                measurer = textMeasurer,
                snapToNearestEdge = false
            )
            val wordRange = TerminalLineLayout.findWordRangeAt(line.plainText, charIdx)
            startRow = row
            startCol = wordRange.first
            endRow = row
            endCol = wordRange.last + 1
        }
        startLineId = lines[startRow].id
        endLineId = lines[endRow].id
        notifySelectionChanged()
    }

    private fun updateActiveDragTarget(x: Float, y: Float) {
        val lines = snapshot.lines
        if (lines.isEmpty()) return
        val row = rowIndexForY(y, lines.size)
        val col = TerminalLineLayout.charIndexForX(
            line = lines[row],
            targetX = x,
            startX = horizPadPx,
            measurer = textMeasurer,
            snapToNearestEdge = true
        )
        if (draggingHandle == DragHandle.START) {
            startRow = row
            startCol = col
            startLineId = lines[row].id
            if (startRow > endRow || (startRow == endRow && startCol > endCol)) {
                swapSelectionEndpoints()
                draggingHandle = DragHandle.END
            }
        } else {
            endRow = row
            endCol = col
            endLineId = lines[row].id
            if (draggingHandle == DragHandle.END &&
                (endRow < startRow || (endRow == startRow && endCol < startCol))
            ) {
                swapSelectionEndpoints()
                draggingHandle = DragHandle.START
            }
        }
        notifySelectionChanged()
    }

    private fun swapSelectionEndpoints() {
        val sr = startRow
        val sc = startCol
        val sid = startLineId
        startRow = endRow
        startCol = endCol
        startLineId = endLineId
        endRow = sr
        endCol = sc
        endLineId = sid
    }

    private fun maybeStartEdgeScroll() {
        val edgeBand = rowHeightPx * 1.5f
        if (lastY < edgeBand || lastY > height - edgeBand) {
            lastAutoScrollTimeMs = SystemClock.uptimeMillis()
            removeCallbacks(edgeScrollRunnable)
            postOnAnimation(edgeScrollRunnable)
        } else {
            removeCallbacks(edgeScrollRunnable)
        }
    }

    private fun handleDragYOffsetPx(): Float = rowHeightPx * 0.5f + handleRadiusPx

    private fun hitTestSelectionHandle(x: Float, y: Float): DragHandle {
        if (!hasSelection) return DragHandle.NONE
        val lines = snapshot.lines
        if (lines.isEmpty()) return DragHandle.NONE
        val norm = TerminalLineLayout.normalizeSelection(startRow, startCol, endRow, endCol)
        val firstRow = norm.startRow.coerceIn(0, lines.lastIndex)
        val lastRow = norm.endRow.coerceIn(firstRow, lines.lastIndex)

        val startCenter = handleCenterFor(lines[firstRow], firstRow, norm.startCol)
        val endCenter = handleCenterFor(lines[lastRow], lastRow, norm.endCol)
        val distStart = hypot(x - startCenter.first, y - startCenter.second)
        val distEnd = hypot(x - endCenter.first, y - endCenter.second)

        return when {
            distStart <= handleHitRadiusPx && distEnd <= handleHitRadiusPx ->
                if (distStart <= distEnd) DragHandle.START else DragHandle.END
            distStart <= handleHitRadiusPx -> DragHandle.START
            distEnd <= handleHitRadiusPx -> DragHandle.END
            else -> DragHandle.NONE
        }
    }

    private fun handleCenterFor(line: TerminalStyledLine, row: Int, col: Int): Pair<Float, Float> {
        val tipX = TerminalLineLayout.xForCharIndex(line, col, horizPadPx, textMeasurer)
        val rowBottom = vertPadPx + (row + 1) * rowHeightPx - scrollOffsetPx
        val cx = tipX.coerceIn(handleRadiusPx, (width - handleRadiusPx).coerceAtLeast(handleRadiusPx))
        val cy = rowBottom + handleRadiusPx
        return cx to cy
    }

    private fun rowIndexForY(y: Float, lineCount: Int): Int {
        val contentY = scrollOffsetPx + y - vertPadPx
        return floor(contentY / rowHeightPx).toInt().coerceIn(0, lineCount - 1)
    }

    private fun notifySelectionChanged() {
        val cb = onSelectionChanged ?: return
        if (!hasSelection) {
            cb(false, 0)
        } else {
            cb(true, getSelectedText().length)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val lines = snapshot.lines
        if (lines.isEmpty() || height <= 0 || width <= 0) return

        val topContentPx = (scrollOffsetPx - vertPadPx).coerceAtLeast(0f)
        val firstRow = floor(topContentPx / rowHeightPx).toInt().coerceIn(0, lines.lastIndex)
        val bottomContentPx = scrollOffsetPx - vertPadPx + height
        val lastRow = floor(bottomContentPx / rowHeightPx).toInt().coerceIn(firstRow, lines.lastIndex)

        val normSelection = if (hasSelection) {
            TerminalLineLayout.normalizeSelection(startRow, startCol, endRow, endCol)
        } else {
            null
        }

        val clipLeft = horizPadPx
        val clipRight = (width - horizPadPx).coerceAtLeast(clipLeft + 1f)
        val saveCount = canvas.save()
        canvas.clipRect(clipLeft, 0f, clipRight, height.toFloat())

        for (idx in firstRow..lastRow) {
            val rowTop = vertPadPx + idx * rowHeightPx - scrollOffsetPx
            val baselineY = rowTop + baselineOffsetPx
            val styled = lines[idx]
            val showCursor = rawMode && idx == snapshot.cursorLineIndex
            val selStartCol: Int
            val selEndCol: Int
            if (normSelection != null && idx in normSelection.startRow..normSelection.endRow) {
                selStartCol = if (idx == normSelection.startRow) normSelection.startCol else 0
                selEndCol = if (idx == normSelection.endRow) normSelection.endCol else styled.plainText.length
            } else {
                selStartCol = -1
                selEndCol = -1
            }
            drawLine(
                canvas = canvas,
                line = styled,
                rowTop = rowTop,
                baselineY = baselineY,
                showCursor = showCursor,
                cursorCol = snapshot.cursorCol,
                selStartCol = selStartCol,
                selEndCol = selEndCol,
                hasCrossLineSelectionAfter = normSelection != null && idx in normSelection.startRow until normSelection.endRow
            )
        }
        canvas.restoreToCount(saveCount)

        if (normSelection != null) {
            drawSelectionHandles(canvas, lines, normSelection, firstRow, lastRow)
        }
    }

    private fun drawSelectionHandles(
        canvas: Canvas,
        lines: List<TerminalStyledLine>,
        norm: NormalizedSelection,
        firstVisibleRow: Int,
        lastVisibleRow: Int
    ) {
        val rStart = norm.startRow.coerceIn(0, lines.lastIndex)
        val rEnd = norm.endRow.coerceIn(rStart, lines.lastIndex)
        handlePaint.color = selectionHandleColor
        handlePaint.style = Paint.Style.FILL

        if (rStart in (firstVisibleRow - 1)..(lastVisibleRow + 1)) {
            drawHandleAt(canvas, lines[rStart], rStart, norm.startCol)
        }
        if (rEnd in (firstVisibleRow - 1)..(lastVisibleRow + 1)) {
            drawHandleAt(canvas, lines[rEnd], rEnd, norm.endCol)
        }
    }

    private fun drawHandleAt(canvas: Canvas, line: TerminalStyledLine, row: Int, col: Int) {
        val tipX = TerminalLineLayout.xForCharIndex(line, col, horizPadPx, textMeasurer)
        val rowBottom = vertPadPx + (row + 1) * rowHeightPx - scrollOffsetPx
        val cx = tipX.coerceIn(handleRadiusPx, (width - handleRadiusPx).coerceAtLeast(handleRadiusPx))
        val cy = rowBottom + handleRadiusPx
        val stemLeft = tipX.coerceIn(0f, width.toFloat())
        canvas.drawRect(
            (stemLeft - dpToPx(1.5f)).coerceAtLeast(0f),
            rowBottom - rowHeightPx,
            (stemLeft + dpToPx(1.5f)).coerceAtMost(width.toFloat()),
            cy,
            handlePaint
        )
        canvas.drawCircle(cx, cy, handleRadiusPx, handlePaint)
    }

    private fun drawLine(
        canvas: Canvas,
        line: TerminalStyledLine,
        rowTop: Float,
        baselineY: Float,
        showCursor: Boolean,
        cursorCol: Int,
        selStartCol: Int,
        selEndCol: Int,
        hasCrossLineSelectionAfter: Boolean
    ) {
        if (line.spans.isEmpty()) {
            if (selStartCol >= 0 && (selEndCol > selStartCol || hasCrossLineSelectionAfter)) {
                bgPaint.color = selectionBgColor
                canvas.drawRect(horizPadPx, rowTop, horizPadPx + spaceWidthPx, rowTop + rowHeightPx, bgPaint)
            }
            if (showCursor) {
                val cx = horizPadPx + cursorCol * spaceWidthPx
                bgPaint.color = cursorBgColor
                canvas.drawRect(cx, rowTop, cx + spaceWidthPx, rowTop + rowHeightPx, bgPaint)
            }
            return
        }

        var x = horizPadPx
        var col = 0
        var plainOffset = 0
        val hasRowSelection = selStartCol >= 0 && selEndCol > selStartCol

        for (span in line.spans) {
            val text = span.text
            if (text.isEmpty()) continue
            val cols = TerminalBuffer.displayWidth(text)
            val spanWidth = textMeasurer.measure(text, 0, text.length, span.bold)
            val spanPlainEnd = plainOffset + text.length

            if (span.bgArgb != null) {
                bgPaint.color = span.bgArgb
                canvas.drawRect(x, rowTop, x + spanWidth, rowTop + rowHeightPx, bgPaint)
            }

            if (hasRowSelection && selEndCol > plainOffset && selStartCol < spanPlainEnd) {
                val localStart = TerminalLineLayout.snapClusterStart(
                    text,
                    (selStartCol - plainOffset).coerceIn(0, text.length)
                )
                val localEnd = TerminalLineLayout.snapClusterStart(
                    text,
                    (selEndCol - plainOffset).coerceIn(0, text.length)
                )
                if (localEnd > localStart) {
                    val sx1 = x + textMeasurer.measure(text, 0, localStart, span.bold)
                    val sx2 = x + textMeasurer.measure(text, 0, localEnd, span.bold)
                    bgPaint.color = selectionBgColor
                    canvas.drawRect(sx1, rowTop, sx2, rowTop + rowHeightPx, bgPaint)
                }
            }

            textPaint.color = span.fgArgb ?: defaultTextColor
            textPaint.isFakeBoldText = span.bold

            if (!showCursor) {
                canvas.drawText(text, 0, text.length, x, baselineY, textPaint)
            } else {
                drawSpanWithOptionalCursor(canvas, text, x, col, rowTop, baselineY, cursorCol, span.bold)
            }
            x += spanWidth
            plainOffset = spanPlainEnd
            col += cols
        }

        if (showCursor && cursorCol >= col) {
            val cx = x + (cursorCol - col) * spaceWidthPx
            bgPaint.color = cursorBgColor
            canvas.drawRect(cx, rowTop, cx + spaceWidthPx, rowTop + rowHeightPx, bgPaint)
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
        cursorCol: Int,
        bold: Boolean
    ) {
        val spanCols = TerminalBuffer.displayWidth(text)
        if (cursorCol !in startCol until (startCol + spanCols)) {
            canvas.drawText(text, 0, text.length, startX, baselineY, textPaint)
            return
        }
        var curCol = startCol
        var splitStart = TerminalLineLayout.prevClusterStart(text, text.length)
        var idx = 0
        while (idx < text.length) {
            val next = TerminalLineLayout.nextClusterEnd(text, idx)
            var clusterCols = 0
            for (k in idx until next) {
                clusterCols += TerminalBuffer.charWidth(text[k])
            }
            clusterCols = clusterCols.coerceAtLeast(1)
            if (cursorCol < curCol + clusterCols) {
                splitStart = idx
                break
            }
            curCol += clusterCols
            idx = next
        }
        val splitEnd = TerminalLineLayout.nextClusterEnd(text, splitStart)
        val beforeW = if (splitStart > 0) textMeasurer.measure(text, 0, splitStart, bold) else 0f
        val uptoEndW = textMeasurer.measure(text, 0, splitEnd, bold)
        if (splitStart > 0) {
            canvas.drawText(text, 0, splitStart, startX, baselineY, textPaint)
        }
        val cursorX = startX + beforeW
        val cursorW = (uptoEndW - beforeW).coerceAtLeast(spaceWidthPx)
        bgPaint.color = cursorBgColor
        canvas.drawRect(cursorX, rowTop, cursorX + cursorW, rowTop + rowHeightPx, bgPaint)
        val savedColor = textPaint.color
        textPaint.color = cursorTextColor
        canvas.drawText(text, splitStart, splitEnd, cursorX, baselineY, textPaint)
        textPaint.color = savedColor
        if (splitEnd < text.length) {
            canvas.drawText(text, splitEnd, text.length, startX + uptoEndW, baselineY, textPaint)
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
