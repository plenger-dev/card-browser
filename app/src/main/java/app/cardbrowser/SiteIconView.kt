package app.cardbrowser

import android.content.Context
import android.graphics.Bitmap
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
    private val active: Boolean = false,
    private val avatar: Bitmap? = null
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
        val pad = dp(2f)
        val rect = RectF(pad, pad, w - pad, h - pad)
        val radius = min(w, h) * 0.30f

        // Badan tile gelap timbul
        tilePaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(Color.parseColor("#213F38"), Color.parseColor("#152822"), Color.parseColor("#101F1C")),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, tilePaint)
        tilePaint.shader = null

        // Garis cahaya tepi atas + cincin mint bila tab aktif
        strokePaint.strokeWidth = if (active) dp(2.4f) else dp(1f)
        strokePaint.color = if (active) Color.parseColor("#9FE8C9")
        else Color.argb(80, 159, 232, 201)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)

        val cx = w / 2f
        val cy = h / 2f
        val s = min(w, h)
        if (avatar != null) {
            // Avatar profil akun (mis. Muse) memenuhi tile, dipotong
            // mengikuti sudut membulat tile.
            val clip = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clip)
            val srcSide = min(avatar.width, avatar.height)
            val src = android.graphics.Rect(
                (avatar.width - srcSide) / 2, (avatar.height - srcSide) / 2,
                (avatar.width + srcSide) / 2, (avatar.height + srcSide) / 2
            )
            canvas.drawBitmap(avatar, src, rect, fillPaint)
            canvas.restore()
            strokePaint.strokeWidth = if (active) dp(2.4f) else dp(1f)
            strokePaint.color = if (active) Color.parseColor("#9FE8C9")
            else Color.argb(80, 159, 232, 201)
            canvas.drawRoundRect(rect, radius, radius, strokePaint)
            return
        }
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
        textPaint.color = Color.argb(130, 0, 0, 0)
        canvas.drawText(text, cx + dp(1f), cy + size * 0.36f + dp(1.3f), textPaint)
        textPaint.color = color
        canvas.drawText(text, cx, cy + size * 0.36f, textPaint)
    }

    private fun drawInstagram(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val box = s * 0.56f
        val r = RectF(cx - box / 2, cy - box / 2, cx + box / 2, cy + box / 2)
        strokePaint.strokeWidth = s * 0.065f
        // Bayangan logo
        strokePaint.color = Color.argb(120, 0, 0, 0)
        canvas.save()
        canvas.translate(dp(1f), dp(1.4f))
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
        strokePaint.color = Color.argb(130, 0, 0, 0)
        canvas.save()
        canvas.translate(dp(1f), dp(1.4f))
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
        textPaint.color = Color.argb(130, 0, 0, 0)
        canvas.drawText("PR", cx - s * 0.045f + dp(1f), cy + s * 0.14f + dp(1.3f), textPaint)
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


/** Ikon navigasi vektor: home, reload, back, forward. Digambar sendiri
 *  supaya tajam dan seragam, tidak bergantung glyph font. */
class NavIconView(
    context: Context,
    private val kind: String,
    private val enabledLook: Boolean = true
) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    init {
        isClickable = true
        isFocusable = true
        elevation = dp(6f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = dp(1.5f)
        val rect = RectF(pad, pad, w - pad, h - pad)
        val radius = min(w, h) * 0.34f
        bgPaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(Color.parseColor("#23453C"), Color.parseColor("#13261F")),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        bgPaint.shader = null
        strokePaint.strokeWidth = dp(1f)
        strokePaint.color = Color.argb(90, 159, 232, 201)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)

        val cx = w / 2f
        val cy = h / 2f
        val s = min(w, h)
        val main = if (enabledLook) Color.parseColor("#EEFAF4")
        else Color.argb(90, 238, 250, 244)
        val accent = if (enabledLook) Color.parseColor("#9FE8C9")
        else Color.argb(90, 159, 232, 201)
        strokePaint.strokeWidth = s * 0.085f
        when (kind) {
            "home" -> {
                val roof = Path().apply {
                    moveTo(cx - s * 0.27f, cy - s * 0.02f)
                    lineTo(cx, cy - s * 0.28f)
                    lineTo(cx + s * 0.27f, cy - s * 0.02f)
                }
                strokePaint.color = accent
                canvas.drawPath(roof, strokePaint)
                val body = Path().apply {
                    moveTo(cx - s * 0.19f, cy - s * 0.08f)
                    lineTo(cx - s * 0.19f, cy + s * 0.25f)
                    lineTo(cx + s * 0.19f, cy + s * 0.25f)
                    lineTo(cx + s * 0.19f, cy - s * 0.08f)
                }
                strokePaint.color = main
                canvas.drawPath(body, strokePaint)
                fillPaint.color = accent
                canvas.drawCircle(cx, cy + s * 0.10f, s * 0.055f, fillPaint)
            }
            "reload" -> {
                val r = s * 0.26f
                val arc = RectF(cx - r, cy - r, cx + r, cy + r)
                strokePaint.color = main
                canvas.drawArc(arc, -55f, 285f, false, strokePaint)
                // Kepala panah di ujung atas arc
                val tipX = cx + r * 0.57f
                val tipY = cy - r * 0.82f
                val head = Path().apply {
                    moveTo(tipX - s * 0.16f, tipY - s * 0.02f)
                    lineTo(tipX + s * 0.03f, tipY - s * 0.03f)
                    lineTo(tipX + s * 0.01f, tipY + s * 0.16f)
                    close()
                }
                fillPaint.color = accent
                canvas.drawPath(head, fillPaint)
            }
            "back", "forward" -> {
                val dir = if (kind == "back") -1f else 1f
                val path = Path().apply {
                    moveTo(cx - dir * s * 0.13f, cy - s * 0.24f)
                    lineTo(cx + dir * s * 0.15f, cy)
                    lineTo(cx - dir * s * 0.13f, cy + s * 0.24f)
                }
                strokePaint.color = if (enabledLook) accent else main
                strokePaint.strokeWidth = s * 0.11f
                canvas.drawPath(path, strokePaint)
            }
        }
    }
}
