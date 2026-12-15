package com.rusiru.parcelroute

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Offline pin plot: numbered pins drawn on a plain canvas from the
 * coordinates cached in the database, positioned relative to each other,
 * plus the blue dot for your live location. No map tiles are downloaded,
 * so this works with no internet at all — it shows the shape of your run,
 * and Google Maps (via the Navigate / Route buttons) does the street-level
 * driving directions.
 */
class MapView(context: Context) : View(context) {

    /** Open stops that have coordinates, in the order they should be numbered. */
    var pins: List<Stop> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    var myLat: Double? = null
        set(value) {
            field = value
            invalidate()
        }

    var myLng: Double? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Called with the tapped stop. */
    var onPinTap: ((Stop) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density

    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0c1119")
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1c2739")
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1f6feb")
        style = Paint.Style.FILL
    }
    private val pinBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val pinTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#552f81f7")
        style = Paint.Style.FILL
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2f81f7")
        style = Paint.Style.FILL
    }
    private val emptyTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9fb0c3")
        textAlign = Paint.Align.CENTER
        textSize = dp(15f)
    }

    // Screen positions from the last draw, for tap detection.
    private var pinPositions: List<Triple<Stop, Float, Float>> = emptyList()

    private data class Projection(
        val minX: Double,
        val minY: Double,
        val scale: Double,
        val offsetX: Double,
        val offsetY: Double,
        val lngFactor: Double
    )

    private fun projection(): Projection? {
        val lats = mutableListOf<Double>()
        val lngs = mutableListOf<Double>()
        for (stop in pins) {
            val lat = stop.lat
            val lng = stop.lng
            if (lat != null && lng != null) {
                lats.add(lat)
                lngs.add(lng)
            }
        }
        val myLatitude = myLat
        val myLongitude = myLng
        if (myLatitude != null && myLongitude != null) {
            lats.add(myLatitude)
            lngs.add(myLongitude)
        }
        if (lats.isEmpty() || width == 0 || height == 0) return null

        // Shrink longitude distances by cos(latitude) so the plot is not
        // stretched east-west (about 0.8 around Auckland).
        val meanLatRad = Math.toRadians(lats.average())
        val lngFactor = max(0.2, abs(cos(meanLatRad)))

        val pad = dp(36f).toDouble()
        val usableW = max(10.0, width - pad * 2)
        val usableH = max(10.0, height - pad * 2)

        var minX = lngs.min() * lngFactor
        var maxX = lngs.max() * lngFactor
        var minY = lats.min()
        var maxY = lats.max()
        // Give a single point (or a straight line of points) some span.
        if (maxX - minX < 0.002) {
            minX -= 0.001
            maxX += 0.001
        }
        if (maxY - minY < 0.002) {
            minY -= 0.001
            maxY += 0.001
        }
        val scale = min(usableW / (maxX - minX), usableH / (maxY - minY))
        val offsetX = pad + (usableW - (maxX - minX) * scale) / 2
        val offsetY = pad + (usableH - (maxY - minY) * scale) / 2
        return Projection(minX, minY, scale, offsetX, offsetY, lngFactor)
    }

    private fun project(proj: Projection, lat: Double, lng: Double): Pair<Float, Float> {
        val x = proj.offsetX + (lng * proj.lngFactor - proj.minX) * proj.scale
        // Latitude grows northwards, screen y grows downwards: flip it.
        val y = height - (proj.offsetY + (lat - proj.minY) * proj.scale)
        return Pair(x.toFloat(), y.toFloat())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backgroundPaint)

        // Faint grid so movement of the blue dot is easy to see.
        val step = dp(48f)
        var gx = step
        while (gx < width) {
            canvas.drawLine(gx, 0f, gx, height.toFloat(), gridPaint)
            gx += step
        }
        var gy = step
        while (gy < height) {
            canvas.drawLine(0f, gy, width.toFloat(), gy, gridPaint)
            gy += step
        }

        val proj = projection()
        if (proj == null) {
            pinPositions = emptyList()
            canvas.drawText(
                "No pins yet — add a parcel first.",
                width / 2f,
                height / 2f - dp(10f),
                emptyTextPaint
            )
            canvas.drawText(
                "A pin needs internet once to find the address;",
                width / 2f,
                height / 2f + dp(14f),
                emptyTextPaint
            )
            canvas.drawText(
                "after that it is saved on the phone.",
                width / 2f,
                height / 2f + dp(36f),
                emptyTextPaint
            )
            return
        }

        val positions = mutableListOf<Triple<Stop, Float, Float>>()
        val radius = dp(15f)
        pins.forEachIndexed { index, stop ->
            val lat = stop.lat
            val lng = stop.lng
            if (lat != null && lng != null) {
                val (x, y) = project(proj, lat, lng)
                positions.add(Triple(stop, x, y))
                canvas.drawCircle(x, y, radius, pinPaint)
                canvas.drawCircle(x, y, radius, pinBorderPaint)
                pinTextPaint.textSize = if (index + 1 >= 100) dp(11f) else dp(14f)
                val textY = y - (pinTextPaint.descent() + pinTextPaint.ascent()) / 2
                canvas.drawText((index + 1).toString(), x, textY, pinTextPaint)
            }
        }
        pinPositions = positions

        val myLatitude = myLat
        val myLongitude = myLng
        if (myLatitude != null && myLongitude != null) {
            val (x, y) = project(proj, myLatitude, myLongitude)
            canvas.drawCircle(x, y, dp(16f), haloPaint)
            canvas.drawCircle(x, y, dp(9f), dotPaint)
            canvas.drawCircle(x, y, dp(9f), pinBorderPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            performClick()
            var best: Stop? = null
            var bestDistance = dp(44f) // generous tap target
            for ((stop, x, y) in pinPositions) {
                val distance = hypot(event.x - x, event.y - y)
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = stop
                }
            }
            val tapped = best
            if (tapped != null) {
                onPinTap?.invoke(tapped)
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
