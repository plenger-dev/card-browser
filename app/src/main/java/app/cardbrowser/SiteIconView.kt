package app.cardbrowser

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import java.net.URI
import kotlin.math.min

/** Ikon tab custom: tile gelap timbul, logo situs menonjol dengan warna aslinya. */
class SiteIconView(
    context: Context,
    private val url: String,
    private val title: String,
    private val active: Boolean = false
) : View(context) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.DEFAULT,
            android.graphics.Typeface.BOLD
        )
    }

    init {
        contentDescription = title.ifBlank { host() }
        isClickable = true
        isFocusable = true
    }

    private fun host(): String = try {
        URI(url).host?.lowercase() ?: ""
    } catch (_: Exception) {
        ""
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = dp(3f)
        val rect = RectF(pad, pad, w - pad, h - pad)
        val radius = min(w, h) * 0.30f

        // Bayangan tile
        fillPaint.color = Color.argb(150, 0, 0, 0)
        canvas.drawRoundRect(
            RectF(rect.left, rect.top + dp(4f), rect.right, rect.bottom + dp(4f)),
            radius, radius, fillPaint
        )

        // Badan tile gelap timbul
        tilePaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(Color.parseColor("#3A4245"), Color.parseColor("#22282B"), Color.parseColor("#191E20")),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, tilePaint)
        tilePaint.shader = null

        // Garis cahaya tepi atas + cincin mint bila tab aktif
        strokePaint.strokeWidth = if (active) dp(2.4f) else dp(1f)
        strokePaint.color = if (active) Color.parseColor("#9FE8C9")
        else Color.argb(70, 255, 255, 255)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)

        val cx = w / 2f
        val cy = h / 2f
        val s = min(w, h)
        when {
            host().contains("instagram") -> drawInstagram(canvas, cx, cy, s)
            host().contains("muse.ai") || title.equals("Muse", true) -> drawMuse(canvas, cx, cy, s)
            host().contains("pr.social") -> drawPrSocial(canvas, cx, cy, s)
            else -> drawLetter(canvas, cx, cy, s)
        }
    }

    private fun shadowedText(
        canvas: Canvas, text: String, cx: Float, cy: Float,
        size: Float, color: Int
    ) {
        textPaint.textSize = size
        textPaint.color = Color.argb(170, 0, 0, 0)
        canvas.drawText(text, cx + dp(1.6f), cy + size * 0.36f + dp(2f), textPaint)
        textPaint.color = color
        canvas.drawText(text, cx, cy + size * 0.36f, textPaint)
    }

    private fun drawInstagram(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val box = s * 0.56f
        val r = RectF(cx - box / 2, cy - box / 2, cx + box / 2, cy + box / 2)
        strokePaint.strokeWidth = s * 0.065f
        // Bayangan logo
        strokePaint.color = Color.argb(160, 0, 0, 0)
        canvas.save()
        canvas.translate(dp(1.6f), dp(2.2f))
        canvas.drawRoundRect(r, box * 0.30f, box * 0.30f, strokePaint)
        canvas.drawCircle(cx, cy, box * 0.21f, strokePaint)
        canvas.restore()
        // Logo warna khas Instagram
        strokePaint.shader = LinearGradient(
            r.left, r.bottom, r.right, r.top,
            intArrayOf(
                Color.parseColor("#F9CE34"), Color.parseColor("#EE2A7B"),
                Color.parseColor("#6228D7")
            ),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(r, box * 0.30f, box * 0.30f, strokePaint)
        canvas.drawCircle(cx, cy, box * 0.21f, strokePaint)
        strokePaint.shader = null
        fillPaint.color = Color.parseColor("#EE2A7B")
        canvas.drawCircle(r.right - box * 0.16f, r.top + box * 0.16f, s * 0.035f, fillPaint)
    }

    private fun drawMuse(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        // Huruf M biru terang melengkung seperti tulisan tangan
        val path = Path().apply {
            moveTo(cx - s * 0.30f, cy + s * 0.24f)
            cubicTo(
                cx - s * 0.26f, cy - s * 0.05f,
                cx - s * 0.20f, cy - s * 0.26f,
                cx - s * 0.14f, cy - s * 0.26f
            )
            cubicTo(
                cx - s * 0.07f, cy - s * 0.26f,
                cx - s * 0.06f, cy + s * 0.08f,
                cx, cy + s * 0.08f
            )
            cubicTo(
                cx + s * 0.06f, cy + s * 0.08f,
                cx + s * 0.07f, cy - s * 0.26f,
                cx + s * 0.14f, cy - s * 0.26f
            )
            cubicTo(
                cx + s * 0.22f, cy - s * 0.26f,
                cx + s * 0.25f, cy + s * 0.02f,
                cx + s * 0.30f, cy + s * 0.22f
            )
        }
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeWidth = s * 0.115f
        strokePaint.color = Color.argb(170, 0, 0, 0)
        canvas.save()
        canvas.translate(dp(1.6f), dp(2.4f))
        canvas.drawPath(path, strokePaint)
        canvas.restore()
        strokePaint.color = Color.parseColor("#0082FB")
        canvas.drawPath(path, strokePaint)
        strokePaint.strokeCap = Paint.Cap.BUTT
    }

    private fun drawPrSocial(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        // PR putih, titik oranye
        textPaint.textSize = s * 0.38f
        val prWidth = textPaint.measureText("PR")
        textPaint.color = Color.argb(170, 0, 0, 0)
        canvas.drawText("PR", cx - s * 0.045f + dp(1.6f), cy + s * 0.14f + dp(2f), textPaint)
        textPaint.color = Color.WHITE
        canvas.drawText("PR", cx - s * 0.045f, cy + s * 0.14f, textPaint)
        fillPaint.color = Color.parseColor("#FF7A1A")
        canvas.drawCircle(
            cx - s * 0.045f + prWidth / 2 + s * 0.075f,
            cy + s * 0.105f, s * 0.045f, fillPaint
        )
    }

    private fun drawLetter(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val source = title.ifBlank { host().removePrefix("www.") }
        val letter = source.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
        shadowedText(canvas, letter, cx, cy, s * 0.42f, Color.parseColor("#DCE9E2"))
    }
}
