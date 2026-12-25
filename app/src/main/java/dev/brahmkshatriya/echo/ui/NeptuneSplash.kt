package dev.brahmkshatriya.echo.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.*
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import dev.brahmkshatriya.echo.R
import kotlin.math.*

/** Overlay inside the activity. Leaves startup and data loading independent. */
class NeptuneSplash(activity: Activity) : View(activity) {
    private val stars = BitmapFactory.decodeResource(resources, R.drawable.neptune_stars)
    private val planet = BitmapFactory.decodeResource(resources, R.drawable.neptune_planet)
    private val title = BitmapFactory.decodeResource(resources, R.drawable.neptune_title)
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val orbit = Path()
    private val bars = intArrayOf(12,25,48,31,78,56,110,66,35,58,27,19,10)
    private var t = 0f
    private val cutout = Path()
    private var elapsed = 0f
    private var ready = false
    private var leaving = false
    private var closed = false
    private val fallback = Runnable { markHomeReady() }
    // Only count frames visible to the user. Startup work and permission
    // dialogs must never consume the animation before the first draw.
    private var frameAt = 0L
    private var introElapsed = 0L
    private var armed = false
    private var systemReady = android.os.Build.VERSION.SDK_INT < 31
    private val reveal = Runnable {
        systemReady = true
        invalidate()
    }
    private val frame = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(timeNanos: Long) {
            armed = false
            if (closed || leaving || !isShown || !hasWindowFocus() || windowVisibility != VISIBLE) {
                frameAt = 0L
                return
            }
            if (frameAt != 0L) introElapsed += (timeNanos - frameAt).coerceIn(0L, 40_000_000L)
            frameAt = timeNanos
            t = (introElapsed / 1_000_000_000f).coerceAtMost(1.8f)
            invalidate()
            beginExitIfReady()
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        frameAt = 0L
        if (hasWindowFocus) {
            invalidate()
            beginExitIfReady()
        }
    }

    private val outro = ValueAnimator.ofFloat(0f, 1.1f).apply {
        duration = 1100L
        interpolator = LinearInterpolator()
        addUpdateListener {
            elapsed = it.animatedValue as Float
            invalidate()
            if (it.animatedFraction >= 1f) post { dismiss() }
        }
    }

    fun markHomeReady() {
        ready = true
        beginExitIfReady()
    }

    private fun beginExitIfReady() {
        if (!hasWindowFocus() || closed || leaving || !ready || t < 1.8f || parent == null) return
        leaving = true
        removeCallbacks(fallback)
        outro.start()
    }

    init {
        contentDescription = "Echo Neptune"
        isClickable = true
    }

    fun show() {
        val root = (context as Activity).findViewById<ViewGroup>(android.R.id.content)
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            (context as Activity).splashScreen.setOnExitAnimationListener { splash ->
                splash.remove()
                removeCallbacks(reveal)
                reveal.run()
            }
        }
        root.addView(this, -1, -1)
        if (!systemReady) postOnAnimation { postDelayed(reveal, 400L) }
        postDelayed(fallback, 4500L)
        invalidate()
    }

    fun dismiss() {
        stopAnimations()
        (parent as? ViewGroup)?.removeView(this)
    }

    private fun stopAnimations() {
        closed = true
        removeCallbacks(reveal)
        removeCallbacks(fallback)
        android.view.Choreographer.getInstance().removeFrameCallback(frame)
        outro.cancel()
    }

    override fun onDetachedFromWindow() {
        stopAnimations()
        super.onDetachedFromWindow()
    }

    private fun ease(value: Float): Float {
        val k = value.coerceIn(0f, 1f)
        return k*k*(3f-2f*k)
    }

    private fun layer(c: Canvas, bitmap: Bitmap, y: Float, opacity: Float) {
        imagePaint.alpha = (255*opacity).roundToInt()
        c.drawBitmap(bitmap, -bitmap.width/2f, y-bitmap.height/2f, imagePaint)
    }

    override fun onDraw(canvas: Canvas) {
        if (systemReady && t < 1.8f && !armed && !closed && hasWindowFocus()) {
            armed = true
            android.view.Choreographer.getInstance().postFrameCallback(frame)
        }
        val scale = min(width/1080f, height/1400f)
        canvas.save()
        canvas.translate(width/2f, height/2f-170f*scale)
        canvas.scale(scale, scale)
        if (scale <= 0f) {
            canvas.restore()
            return
        }
        val progressOut = ((elapsed-.35f)/.75f).coerceIn(0f,1f)
        val far = hypot(width/scale/2f, height/scale/2f+170f) + 32f
        val radius = 11f + far*(1f-(1f-progressOut).pow(4)*(1f+4f*progressOut))
        if (elapsed >= .35f) {
            cutout.rewind()
            cutout.fillType = Path.FillType.EVEN_ODD
            cutout.addRect(-far,-far,far,far,Path.Direction.CW)
            cutout.addCircle(0f,0f,radius,Path.Direction.CW)
            canvas.clipPath(cutout)
        }
        canvas.drawColor(Color.rgb(8,6,16))
        layer(canvas, stars, 40f-36f*ease(t/1.65f), (.24f + .76f*ease(t/.72f)))
        if (elapsed >= .35f) {
            ink.style = Paint.Style.STROKE
            val strength = 1f-ease(progressOut/.7f)
            if (strength > 0f) {
                ink.strokeWidth = 56f*strength
                ink.color = 0xff6126c9.toInt()
                canvas.drawCircle(0f,0f,radius,ink)
                ink.strokeWidth = 18f*strength
                ink.color = 0xffb279ff.toInt()
                canvas.drawCircle(0f,0f,radius,ink)
                ink.strokeWidth = 7f*strength
                ink.color = 0xfff8e6ff.toInt()
                canvas.drawCircle(0f,0f,radius,ink)
            }
            canvas.restore()
            return
        }
        canvas.save()
        val shrink = 1f+.065f*sin(PI.toFloat()*min(elapsed/.21f,1f))-.96f*ease((elapsed-.085f)/.265f)
        canvas.scale(shrink,shrink)
        layer(canvas, planet, 54f*(1f-(.24f + .76f*ease(t/.72f))), (.27f + .73f*ease(t/.53f)))
        val progress = ease((t-.05f)/.84f)
        val amplitude = 11f*(1f-ease((t-.78f)/.6f))
        orbit.rewind()
        var x = 0f
        var y = 0f
        val n = (360*progress).roundToInt()
        for (i in 0..n) {
            val a = (-.87*PI + PI*i/180).toFloat()
            val radius = 278f + amplitude*sin(12*a-9*t)
            x = radius*cos(a)
            y = radius*sin(a)
            if (i == 0) orbit.moveTo(x,y) else orbit.lineTo(x,y)
        }
        ink.style = Paint.Style.STROKE
        ink.color = 0xffc7a6ff.toInt()
        ink.strokeWidth = 6f
        canvas.drawPath(orbit, ink)
        ink.style = Paint.Style.FILL
        ink.color = Color.WHITE
        if (n in 1..359) canvas.drawCircle(x,y,8f,ink)
        for (j in bars.indices) {
            val center = 26f*(j-6)
            val k = ease((t-.21f-abs(j-6)*.035f)/.37f)
            val h = k*bars[j]*(1f+.26f*sin(t*16+j*1.6f)*(1f-ease((t-.78f)/.68f)))
            ink.color = Color.rgb(245-6*j,161+4*j,255)
            if (h>1f) canvas.drawRoundRect(center-8,-8-h,center+8,8+h,8f,8f,ink)
        }
        val u = ease((t-.57f)/.55f)
        canvas.restore()
        layer(canvas, title, 410f+46f*(1-u)-50f*ease(elapsed/.35f), u*(1f-ease(elapsed/.22f)))
        val flash = ease((elapsed-.18f)/.17f)
        if (flash > 0f) {
            ink.shader = RadialGradient(0f,0f,150f*flash,
                intArrayOf(Color.WHITE,0xffd294ff.toInt(),0xbb6f23ff.toInt(),Color.TRANSPARENT),
                floatArrayOf(0f,.24f,.55f,1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(0f,0f,150f*flash,ink)
            ink.shader = null
        }
        canvas.restore()
    }
}
