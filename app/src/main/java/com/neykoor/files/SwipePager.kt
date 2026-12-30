package com.neykoor.files

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.abs

class SwipePager(context: Context) : FrameLayout(context) {

    val pages = List(3) { ImageView(context) }
    var canMove: (Int) -> Boolean = { false }
    var onMoveStart: () -> Unit = {}
    var onMoved: (Int) -> Unit = {}
    var onTap: () -> Unit = {}

    private var startX = 0f
    private var drag = 0f
    private var dragging = false
    private var animating = false
    private var tracker: VelocityTracker? = null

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
        place()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = true

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (animating) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                dragging = false
                tracker = VelocityTracker.obtain()
                tracker?.addMovement(event)
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(event)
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
            MotionEvent.ACTION_UP -> {
                if (dragging) release() else onTap()
                recycleTracker()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) settle(0)
                recycleTracker()
            }
        }
        return true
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
