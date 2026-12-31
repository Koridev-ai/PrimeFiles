package com.neykoor.files

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.abs

class SwipePager(context: Context) : FrameLayout(context) {

    private companion object {
        const val MAX_ZOOM = 5f
        const val DOUBLE_TAP_ZOOM = 2.5f
    }

    val pages = List(3) { ImageView(context) }
    var canMove: (Int) -> Boolean = { false }
    var onMoveStart: () -> Unit = {}
    var onMoved: (Int) -> Unit = {}
    var onTap: (Float, Float) -> Unit = { _, _ -> }
    var canZoom: () -> Boolean = { false }
    var onZoomStart: () -> Unit = {}

    private var startX = 0f
    private var drag = 0f
    private var dragging = false
    private var animating = false
    private var tracker: VelocityTracker? = null
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var focusX = 0f
    private var focusY = 0f
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var panning = false
    private var multiTouch = false
    private var zoomAnimator: ValueAnimator? = null

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            zoomAnimator?.cancel()
            focusX = detector.focusX
            focusY = detector.focusY
            if (zoom == 1f) onZoomStart()
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            panX += detector.focusX - focusX
            panY += detector.focusY - focusY
            focusX = detector.focusX
            focusY = detector.focusY
            zoomAround((zoom * detector.scaleFactor).coerceIn(1f, MAX_ZOOM), focusX, focusY)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    init {
        pages.forEach {
            it.scaleType = ImageView.ScaleType.FIT_CENTER
            addView(it, LayoutParams(MATCH, MATCH))
        }
    }

    fun place(offset: Float = 0f) {
        drag = offset
        pages.forEachIndexed { index, page -> page.translationX = (index - 1) * width + offset }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clipBounds = Rect(0, 0, w, h)
        resetZoom()
        place()
    }

    fun resetZoom() {
        zoomAnimator?.cancel()
        zoom = 1f
        panX = 0f
        panY = 0f
        pages.forEach {
            it.scaleX = 1f
            it.scaleY = 1f
            it.translationY = 0f
        }
        pages[1].translationX = drag
    }

    fun toggleZoom(x: Float, y: Float) {
        if (!canZoom()) return
        val zoomingIn = zoom == 1f
        if (zoomingIn) onZoomStart()
        zoomAnimator?.cancel()
        zoomAnimator = ValueAnimator.ofFloat(zoom, if (zoomingIn) DOUBLE_TAP_ZOOM else 1f).apply {
            duration = 180
            addUpdateListener { zoomAround(it.animatedValue as Float, x, y) }
            start()
        }
    }

    private fun zoomAround(target: Float, x: Float, y: Float) {
        val ratio = target / zoom
        val offsetX = x - width / 2f
        val offsetY = y - height / 2f
        panX = offsetX - (offsetX - panX) * ratio
        panY = offsetY - (offsetY - panY) * ratio
        zoom = target
        applyZoom()
    }

    private fun applyZoom() {
        val page = pages[1]
        val image = page.drawable ?: return
        val imageWidth = image.intrinsicWidth
        val imageHeight = image.intrinsicHeight
        if (imageWidth <= 0 || imageHeight <= 0) return
        val fit = minOf(width.toFloat() / imageWidth, height.toFloat() / imageHeight)
        val limitX = maxOf(0f, (imageWidth * fit * zoom - width) / 2)
        val limitY = maxOf(0f, (imageHeight * fit * zoom - height) / 2)
        panX = panX.coerceIn(-limitX, limitX)
        panY = panY.coerceIn(-limitY, limitY)
        page.scaleX = zoom
        page.scaleY = zoom
        page.translationX = panX
        page.translationY = panY
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = true

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (animating) return true
        if (canZoom()) scaler.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                lastX = event.x
                lastY = event.y
                dragging = false
                panning = false
                multiTouch = false
                tracker = VelocityTracker.obtain()
                tracker?.addMovement(event)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
                if (dragging) {
                    dragging = false
                    place()
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val remaining = if (event.actionIndex == 0) 1 else 0
                lastX = event.getX(remaining)
                lastY = event.getY(remaining)
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(event)
                if (zoom > 1f) {
                    pan(event)
                } else if (!multiTouch) {
                    val distance = event.x - startX
                    if (!dragging && abs(distance) > context.dp(10)) {
                        dragging = true
                        onMoveStart()
                    }
                    if (dragging) {
                        val direction = if (distance < 0) 1 else -1
                        place(if (canMove(direction)) distance else distance / 4)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) release() else if (!panning && !multiTouch) onTap(event.x, event.y)
                if (multiTouch && zoom < 1.05f) resetZoom()
                recycleTracker()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) settle(0)
                recycleTracker()
            }
        }
        return true
    }

    private fun pan(event: MotionEvent) {
        if (event.pointerCount > 1) return
        if (!panning && (abs(event.x - startX) > context.dp(10) || abs(event.y - startY) > context.dp(10))) {
            panning = true
            onMoveStart()
        }
        if (panning || multiTouch) {
            panX += event.x - lastX
            panY += event.y - lastY
            applyZoom()
        }
        lastX = event.x
        lastY = event.y
    }

    private fun recycleTracker() {
        tracker?.recycle()
        tracker = null
    }

    private fun release() {
        tracker?.computeCurrentVelocity(1000)
        val speed = tracker?.xVelocity ?: 0f
        val direction = if (drag < 0) 1 else -1
        val flung = abs(speed) > context.dp(500) && (speed < 0) == (drag < 0)
        val far = abs(drag) > width / 4
        settle(if ((far || flung) && canMove(direction)) direction else 0)
    }

    private fun settle(direction: Int) {
        animating = true
        val animator = ValueAnimator.ofFloat(drag, (-direction * width).toFloat())
        animator.duration = 200
        animator.addUpdateListener { place(it.animatedValue as Float) }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                animating = false
                if (direction != 0) onMoved(direction)
                place()
            }
        })
        animator.start()
    }
}
