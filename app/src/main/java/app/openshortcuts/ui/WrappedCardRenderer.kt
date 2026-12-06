package app.openshortcuts.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import app.openshortcuts.engine.WrappedStats
import kotlin.math.min
import kotlin.random.Random

/** The three looks a Wrapped card comes in. */
enum class WrappedStyle(val label: String) { PixelForest("Pixel Forest"), Scrapbook("Scrapbook"), Bento("Bento") }

/**
 * Draws a Wrapped story card (1080×1920) with plain Canvas calls. Everything readable stays out of the
 * top and bottom [SAFE] px, where Instagram puts its header and reply bar; decoration may bleed there.
 */
object WrappedCardRenderer {
    const val W = 1080
    const val H = 1920
    const val SAFE = 220
    private const val M = 72f

    /** [logo] is a one-colour wordmark drawn in place of the brand text, tinted to each style. */
    @Synchronized
    fun render(style: WrappedStyle, s: WrappedStats, scale: Float = 1f, logo: Bitmap? = null): Bitmap {
        val bmp = Bitmap.createBitmap((W * scale).toInt(), (H * scale).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)
        this.logo = logo
        when (style) {
            WrappedStyle.PixelForest -> pixelForest(c, s)
            WrappedStyle.Scrapbook -> scrapbook(c, s)
            WrappedStyle.Bento -> bento(c, s)
        }
        return bmp
    }

    // ---- shared pieces ----

    private var logo: Bitmap? = null

    /**
     * The brand at [x] on text baseline [y]: the logo [h] tall when there is one, else [p]'s text.
     * Returns the width it took.
     */
    private fun brandMark(c: Canvas, text: String, x: Float, y: Float, h: Float, p: Paint): Float {
        val l = logo ?: run { c.drawText(text, x, y, p); return p.measureText(text) }
        val w = h * l.width / l.height
        val tint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = android.graphics.PorterDuffColorFilter(p.color, android.graphics.PorterDuff.Mode.SRC_IN)
        }
        // Sits on the baseline like a cap-height word, a touch below for the logo's own descender.
        val bottom = y + h * 0.12f
        c.drawBitmap(l, null, RectF(x, bottom - h, x + w, bottom), tint)
        return w
    }

    private fun face(weight: Int) = ShipFonts.typeface("spartan", weight)
    private fun serif(weight: Int) = ShipFonts.typeface("playfair", weight)
    private val mono: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
    private val monoBold: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    private fun paint(color: Int, size: Float, tf: Typeface, align: Paint.Align = Paint.Align.LEFT, italic: Boolean = false) =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.color = color; textSize = size; typeface = tf; textAlign = align
            if (italic) textSkewX = -0.16f
        }

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private fun stroke(color: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = w }

    /** Shrinks [p] until [text] fits [maxW]. */
    private fun fit(p: Paint, text: String, maxW: Float): Paint {
        while (p.measureText(text) > maxW && p.textSize > 12f) p.textSize *= 0.94f
        return p
    }

    /** Cuts [text] with "…" so it fits [maxW]. */
    private fun clip(p: Paint, text: String, maxW: Float): String {
        if (p.measureText(text) <= maxW) return text
        var t = text
        while (t.isNotEmpty() && p.measureText("$t…") > maxW) t = t.dropLast(1)
        return "$t…"
    }

    private fun num(v: Long) = "%,d".format(v)

    private fun spaced(p: Paint, em: Float) = p.apply { letterSpacing = em }

    /** A pill with text, outlined or filled; returns its width. */
    private fun pill(c: Canvas, text: String, x: Float, y: Float, h: Float, p: Paint, line: Int, fillColor: Int? = null): Float {
        val w = p.measureText(text) + h * 0.9f
        val r = RectF(x, y, x + w, y + h)
        fillColor?.let { c.drawRoundRect(r, h / 2, h / 2, fill(it)) }
        c.drawRoundRect(r, h / 2, h / 2, stroke(line, 3f))
        val fm = p.fontMetrics
        c.drawText(text, x + h * 0.45f, y + h / 2 - (fm.ascent + fm.descent) / 2, p)
        return w
    }

    /** Activity level 0–4 for a day, against the busiest day of the year. */
    private fun level(v: Int, max: Int): Int = when {
        v <= 0 || max <= 0 -> 0
        else -> ((v * 4 + max - 1) / max).coerceIn(1, 4)
    }

    /**
     * The year as GitHub-style weeks: 53 columns by 7 rows, fitted to [width]. Returns the grid's height.
     */
    private fun heatmap(c: Canvas, s: WrappedStats, x: Float, y: Float, width: Float, gap: Float, colors: IntArray, radius: Float): Float {
        val first = java.time.LocalDate.of(s.year, 1, 1)
        val offset = first.dayOfWeek.value % 7 // Sunday first
        val cols = (offset + s.calendar.size + 6) / 7
        val cell = (width - gap * (cols - 1)) / cols
        val max = s.calendar.maxOrNull() ?: 0
        val p = fill(0)
        for (i in s.calendar.indices) {
            val slot = i + offset
            val cx = x + (slot / 7) * (cell + gap)
            val cy = y + (slot % 7) * (cell + gap)
            p.color = colors[level(s.calendar[i], max)]
            c.drawRoundRect(RectF(cx, cy, cx + cell, cy + cell), radius, radius, p)
        }
        return 7 * cell + 6 * gap
    }

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    private fun monthLabels(c: Canvas, x: Float, y: Float, width: Float, p: Paint) {
        val step = width / 12f
        MONTHS.forEachIndexed { i, m -> c.drawText(m, x + i * step, y, p) }
    }

    /** A rectangle with ragged edges, like paper torn by hand. Same [seed], same tear. */
    private fun torn(r: RectF, seed: Int, jag: Float = 9f): Path {
        val rnd = Random(seed)
        val p = Path()
        val step = 22f
        fun j() = (rnd.nextFloat() - 0.5f) * 2 * jag
        p.moveTo(r.left, r.top + j())
        var x = r.left
        while (x < r.right) { x = min(r.right, x + step); p.lineTo(x, r.top + j()) }
        var y = r.top
        while (y < r.bottom) { y = min(r.bottom, y + step); p.lineTo(r.right + j() * 0.4f, y) }
        x = r.right
        while (x > r.left) { x = maxOf(r.left, x - step); p.lineTo(x, r.bottom + j()) }
        y = r.bottom
        while (y > r.top) { y = maxOf(r.top, y - step); p.lineTo(r.left + j() * 0.4f, y) }
        p.close()
        return p
    }

    /** Ranked names with bars and percentages; returns the height used. */
    private fun topRows(c: Canvas, s: WrappedStats, x: Float, y: Float, w: Float, name: Paint, pct: Paint, track: Int, bar: Int, rowH: Float): Float {
        val nameW = w * 0.42f
        val pctW = 90f
        s.top.forEachIndexed { i, t ->
            val by = y + i * rowH
            c.drawText(clip(name, t.name, nameW - 16f), x, by + rowH * 0.62f, name)
            val bx = x + nameW
            val bw = w - nameW - pctW
            val r = RectF(bx, by + rowH * 0.4f, bx + bw, by + rowH * 0.6f)
            c.drawRoundRect(r, 8f, 8f, fill(track))
            c.drawRoundRect(RectF(r.left, r.top, r.left + bw * t.pct / 100f, r.bottom), 8f, 8f, fill(bar))
            c.drawText("${t.pct}%", x + w, by + rowH * 0.62f, pct)
        }
        return s.top.size * rowH
    }

    // ---- Pixel Forest: deep green, pixel blocks, a white and lime headline, one giant number ----

    private fun pixelForest(c: Canvas, s: WrappedStats) {
        val lime = 0xFFB8E986.toInt()
        val white = 0xFFFFFFFF.toInt()
        val soft = 0xB3FFFFFF.toInt()
        val bg = Paint().apply { shader = LinearGradient(0f, 0f, W * 0.3f, H.toFloat(), 0xFF1D5A30.toInt(), 0xFF07170D.toInt(), Shader.TileMode.CLAMP) }
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), bg)

        // Pixel blocks in the top right corner (decoration, may sit in the safe area).
        val blocks = listOf(
            Triple(4, 0, 0xFF2E8B3E), Triple(3, 0, 0xFF1F6B2E), Triple(4, 1, 0xFFFFFFFF), Triple(3, 1, 0xFF7ED957),
            Triple(2, 1, 0xFF2E8B3E), Triple(4, 2, 0xFF2E8B3E), Triple(3, 2, 0xFFB8E986), Triple(4, 3, 0xFF7ED957),
            Triple(1, 0, 0xFF16512A), Triple(2, 0, 0xFF7ED957), Triple(3, 3, 0xFF16512A),
        )
        val bs = 66f
        blocks.forEach { (cx, cy, col) -> c.drawRect(W - (5 - cx) * bs, cy * bs + 40f, W - (4 - cx) * bs, (cy + 1) * bs + 40f, fill(col.toInt())) }

        var y = SAFE + 50f
        brandMark(c, s.brand.ifBlank { "Wrapped" }.lowercase(), M, y, 60f, paint(white, 52f, face(800)))
        y += 120f
        c.drawText("My ${s.year}", M, y, fit(paint(white, 112f, face(800)), "My ${s.year}", W - 2 * M))
        y += 130f
        val head = paint(lime, 132f, face(900))
        fit(head, s.headline + ".", W - 2 * M)
        c.drawText(s.headline, M, y, head)
        c.drawText(".", M + head.measureText(s.headline), y, paint(0xFF34C759.toInt(), head.textSize, face(900)))

        // Who
        y += 60f
        val ar = 46f
        c.drawCircle(M + ar, y + ar, ar, fill(0xFF2FB24C.toInt()))
        c.drawText(s.initials, M + ar, y + ar + 16f, paint(white, 40f, face(800), Paint.Align.CENTER))
        c.drawText(clip(paint(white, 40f, face(700)), "@${s.handle}", W - 2 * M - 130f), M + 2 * ar + 26f, y + 42f, paint(white, 40f, face(700)))
        c.drawText(s.persona, M + 2 * ar + 26f, y + 86f, paint(soft, 32f, face(500)))

        // The big number
        y += 400f
        val heroText = num(s.hero.value)
        val hero = fit(paint(0xFFE6F7D2.toInt(), 330f, face(900)), heroText, W - 2 * M)
        c.drawText(heroText, M - 8f, y, hero)
        y += 70f
        val lab = paint(lime, 46f, face(700))
        c.drawText(s.hero.label, M, y, lab)
        val lx = M + lab.measureText(s.hero.label) + 24f
        val pillP = paint(white, 28f, face(600))
        val pillText = "${num(s.contributions.toLong())} contributions"
        val pw = pillP.measureText(pillText) + 52f
        c.drawLine(lx, y - 14f, W - M - pw - 20f, y - 14f, stroke(0x66FFFFFF, 2f))
        pill(c, pillText, W - M - pw, y - 44f, 56f, pillP, 0x80FFFFFF.toInt())

        // Tiles
        y += 40f
        val gap = 22f
        val tw = (W - 2 * M - gap) / 2
        val th = 150f
        fun tile(col: Int, row: Int, label: String, value: String, sub: String?, filled: Boolean) {
            val x = M + col * (tw + gap); val ty = y + row * (th + gap)
            val r = RectF(x, ty, x + tw, ty + th)
            if (filled) c.drawRoundRect(r, 26f, 26f, fill(lime))
            else { c.drawRoundRect(r, 26f, 26f, fill(0x14FFFFFF)); c.drawRoundRect(r, 26f, 26f, stroke(0x33FFFFFF, 2f)) }
            val ink = if (filled) 0xFF0B2A14.toInt() else white
            c.drawText(label, x + 26f, ty + 44f, paint(if (filled) 0xCC0B2A14.toInt() else soft, 28f, face(500)))
            val vp = fit(paint(ink, if (sub != null) 64f else 56f, face(800)), value, tw - 52f)
            c.drawText(value, x + 26f, ty + 108f, vp)
            if (sub != null) c.drawText(sub, x + 26f + vp.measureText(value) + 14f, ty + 108f, paint(ink, 28f, face(500)))
        }
        tile(0, 0, "Streak", "${s.streak}", "days in a row", true)
        tile(1, 0, "Best month", s.bestMonth, null, false)
        tile(0, 1, "Best day", s.bestDay, null, false)
        val second = s.metrics.getOrNull(1)
        if (second != null) tile(1, 1, second.label, num(second.value), null, false)
        else tile(1, 1, "Active days", "${s.activeDays}", null, false)
        y += 2 * th + gap + 66f

        if (s.top.isNotEmpty()) {
            c.drawText(s.topTitle.uppercase(), M, y, spaced(paint(soft, 26f, face(700)), 0.12f))
            y += 14f
            y += topRows(c, s, M, y, W - 2 * M, paint(white, 32f, face(600)), paint(soft, 28f, face(600), Paint.Align.RIGHT), 0x26FFFFFF, lime, 50f)
            y += 16f
        }
        val greens = intArrayOf(0x1FFFFFFF, 0xFF1F6B2E.toInt(), 0xFF2E8B3E.toInt(), 0xFF5CC25A.toInt(), 0xFFB8E986.toInt())
        val gh = heatmap(c, s, M, y, W - 2 * M, 4f, greens, 3f)
        monthLabels(c, M, y + gh + 28f, W - 2 * M, paint(0x80FFFFFF.toInt(), 20f, face(500)))
    }

    // ---- Scrapbook: paper collage, a polaroid, torn paper and a highlighter ----

    private fun scrapbook(c: Canvas, s: WrappedStats) {
        val paper = 0xFFEDEBE4.toInt()
        val ink = 0xFF141414.toInt()
        val green = 0xFF2BA84A.toInt()
        val deep = 0xFF1C4A2A.toInt()
        val lime = 0xFF9BE15D.toInt()
        c.drawColor(paper)
        val dot = fill(0x1A000000)
        var gy = 12f
        while (gy < H) { var gx = 12f; while (gx < W) { c.drawCircle(gx, gy, 2f, dot); gx += 26f }; gy += 26f }

        // Torn corners (decoration).
        c.drawPath(torn(RectF(690f, -40f, 1120f, 250f), 3, 12f), fill(deep))
        val star = Path().apply {
            val cx = 980f; val cy = 140f
            for (i in 0 until 10) {
                val a = Math.toRadians((i * 36 - 90).toDouble()); val r = if (i % 2 == 0) 44.0 else 19.0
                val px = (cx + r * Math.cos(a)).toFloat(); val py = (cy + r * Math.sin(a)).toFloat()
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }
        c.drawPath(star, stroke(lime, 5f))
        c.drawPath(torn(RectF(700f, 1730f, 1120f, 1960f), 7, 12f), fill(green))
        c.save(); c.rotate(-8f, 900f, 1830f)
        c.drawText("Wrapped ${s.year}", 900f, 1840f, paint(0x55FFFFFF, 52f, serif(700), Paint.Align.CENTER, italic = true))
        c.restore()

        // Header
        var y = SAFE + 40f
        val b = paint(green, 44f, face(800))
        val wx = M + brandMark(c, s.brand.ifBlank { "my" }.lowercase(), M, y, 50f, b) + 16f
        val wp = paint(ink, 44f, face(800))
        c.drawText("Wrapped", wx, y, wp)
        val tx = wx + wp.measureText("Wrapped") + 18f
        val tagP = paint(ink, 34f, face(800), italic = true)
        val tagW = tagP.measureText("${s.year}") + 30f
        val tag = RectF(tx, y - 40f, tx + tagW, y + 10f)
        c.drawRect(tag, fill(lime)); c.drawRect(tag, stroke(ink, 3f))
        c.drawText("${s.year}", tx + 15f, y - 4f, tagP)

        // Polaroid
        y += 40f
        c.save(); c.rotate(-4f, M + 130f, y + 160f)
        val pol = RectF(M, y, M + 260f, y + 310f)
        c.drawRect(RectF(pol.left + 8f, pol.top + 10f, pol.right + 8f, pol.bottom + 10f), fill(0x22000000))
        c.drawRect(pol, fill(0xFFFFFFFF.toInt()))
        val ph = RectF(pol.left + 18f, pol.top + 18f, pol.right - 18f, pol.top + 236f)
        c.drawRect(ph, fill(0xFF1F6B35.toInt()))
        c.drawText(s.initials, ph.centerX(), ph.centerY() + 34f, paint(lime, 96f, face(800), Paint.Align.CENTER))
        val cap = paint(ink, 34f, serif(500), Paint.Align.CENTER, italic = true)
        c.drawText(clip(cap, s.name.ifBlank { s.handle }, 220f), pol.centerX(), pol.bottom - 26f, cap)
        c.restore()

        // Headline beside it
        val hx = M + 300f
        val hw = W - M - hx
        val my = paint(ink, 118f, face(900), italic = true)
        fit(my, "My ${s.year}", hw)
        c.drawText("My ${s.year}", hx, y + 110f, my)
        val inC = paint(ink, 118f, face(900), italic = true)
        fit(inC, s.headline + ".", hw - 30f)
        val iw = inC.measureText(s.headline)
        c.drawRect(RectF(hx - 8f, y + 140f, hx + iw + 18f, y + 250f), fill(lime))
        c.drawText(s.headline, hx, y + 228f, inC)
        c.drawText(".", hx + iw + 4f, y + 228f, paint(green, inC.textSize, face(900), italic = true))
        val hp = paint(ink, 36f, face(700))
        c.drawText(clip(hp, "@${s.handle}", hw), hx, y + 304f, hp)
        pill(c, s.persona, hx, y + 330f, 58f, paint(ink, 28f, face(600)), ink)

        // Hero on torn green, streak on torn white
        y += 440f
        val heroR = RectF(M, y, M + 560f, y + 230f)
        c.drawPath(torn(heroR, 11), fill(green))
        c.drawText(s.hero.label, heroR.left + 34f, heroR.top + 58f, paint(0xFFFFFFFF.toInt(), 36f, face(700)))
        val ht = num(s.hero.value)
        c.drawText(ht, heroR.left + 30f, heroR.bottom - 34f, fit(paint(0xFFFFFFFF.toInt(), 150f, face(900), italic = true), ht, heroR.width() - 60f))
        c.save(); c.rotate(2.5f, 820f, y + 120f)
        val stR = RectF(M + 590f, y + 6f, W - M, y + 236f)
        val tear = torn(stR, 17)
        c.save(); c.translate(6f, 8f); c.drawPath(tear, fill(0x22000000)); c.restore()
        c.drawPath(tear, fill(0xFFFFFFFF.toInt()))
        c.drawText("Streak", stR.left + 30f, stR.top + 54f, paint(ink, 34f, face(700)))
        c.drawText("${s.streak}", stR.left + 26f, stR.top + 170f, paint(ink, 120f, face(900), italic = true))
        c.drawText("days in a row", stR.left + 30f, stR.bottom - 22f, paint(ink, 30f, serif(500), italic = true))
        c.restore()

        // Three facts in columns
        y += 300f
        val second = s.metrics.getOrNull(1)
        val facts = listOf("Best month" to s.bestMonth, "Best day" to s.bestDay,
            (second?.label ?: "Active days") to (second?.let { num(it.value) } ?: "${s.activeDays}"))
        val colW = (W - 2 * M) / 3
        facts.forEachIndexed { i, (l, v) ->
            val fx = M + i * colW + if (i > 0) 26f else 0f
            if (i > 0) c.drawLine(M + i * colW, y - 34f, M + i * colW, y + 60f, stroke(0x55000000, 3f))
            c.drawText(l, fx, y, paint(0xFF555555.toInt(), 28f, face(600)))
            val vp = fit(paint(ink, 46f, face(900), italic = true), v, colW - 40f)
            c.drawText(v, fx, y + 58f, vp)
            if (i == 0) c.drawLine(fx, y + 72f, fx + vp.measureText(v), y + 72f, stroke(green, 5f))
        }

        // Top list on a dark torn band
        y += 120f
        if (s.top.isNotEmpty()) {
            val band = RectF(M, y, W - M, y + 92f + s.top.size * 52f)
            c.drawPath(torn(band, 23, 7f), fill(deep))
            c.drawText("</> ${s.topTitle}", band.left + 34f, band.top + 58f, paint(0xFFFFFFFF.toInt(), 34f, face(700)))
            topRows(c, s, band.left + 34f, band.top + 80f, band.width() - 68f,
                paint(0xFFFFFFFF.toInt(), 30f, face(600)), paint(0xCCFFFFFF.toInt(), 28f, face(600), Paint.Align.RIGHT), 0x33FFFFFF, lime, 52f)
            y = band.bottom + 40f
        }

        // Heatmap
        val day = paint(0xFF666666.toInt(), 22f, face(500))
        listOf("Mon" to 1, "Wed" to 3, "Fri" to 5).forEach { (t, r) -> c.drawText(t, M, y + r * 17.2f + 14f, day) }
        val shades = intArrayOf(0xFFDCE3D6.toInt(), 0xFFB5D9A1.toInt(), 0xFF7CC468.toInt(), 0xFF3E9E43.toInt(), 0xFF1E6B2E.toInt())
        val gh = heatmap(c, s, M + 70f, y, W - 2 * M - 70f, 3f, shades, 2f)
        monthLabels(c, M + 70f, y + gh + 30f, W - 2 * M - 70f, paint(0xFF555555.toInt(), 22f, face(500)))
    }

    // ---- Bento: a dark grid of colour tiles, numbers first ----

    private fun bento(c: Canvas, s: WrappedStats) {
        val bg = 0xFF0A0F0B.toInt()
        val white = 0xFFFFFFFF.toInt()
        val green = 0xFF34D058.toInt()
        val dark = 0xFF0B0F0C.toInt()
        c.drawColor(bg)

        var y = SAFE + 40f
        val b = paint(green, 44f, face(800))
        val markW = brandMark(c, s.brand.ifBlank { "my" }.lowercase(), M, y, 50f, b)
        c.drawText("Wrapped", M + markW + 16f, y, paint(white, 44f, face(800)))
        y += 210f
        c.drawText("My", M, y, paint(white, 190f, face(900)))
        y += 170f
        c.drawText("${s.year}", M, y, paint(green, 190f, face(900)))
        y += 70f
        val hp = paint(0xB3FFFFFF.toInt(), 30f, mono)
        c.drawText(clip(hp, "@${s.handle}", W - 2 * M), M, y, hp)
        y += 26f
        pill(c, s.persona, M, y, 58f, paint(white, 28f, face(600)), white)
        y += 96f

        val strip = intArrayOf(0xFF16241A.toInt(), 0xFF1B5E2B.toInt(), 0xFF239A3E.toInt(), 0xFF2FC24F.toInt(), 0xFF7CF08F.toInt())
        y += heatmap(c, s, M, y, W - 2 * M, 3f, strip, 2f) + 34f

        val gap = 20f
        val full = W - 2 * M
        fun tile(r: RectF, color: Int, label: String, value: String, sub: String?, ink: Int, big: Float) {
            c.drawRoundRect(r, 30f, 30f, fill(color))
            c.drawText(label.uppercase(), r.left + 26f, r.top + 46f, spaced(paint(ink and 0x00FFFFFF or 0xB3000000.toInt(), 22f, monoBold), 0.08f))
            val vp = fit(paint(ink, big, face(900)), value, r.width() - 52f)
            val vy = if (sub != null) r.bottom - 64f else r.bottom - 34f
            c.drawText(value, r.left + 24f, vy, vp)
            if (sub != null) c.drawText(sub, r.left + 26f, r.bottom - 26f, paint(ink, 28f, face(600)))
        }
        // Row 1: hero with monthly bars, streak
        val heroR = RectF(M, y, M + full * 0.62f, y + 250f)
        tile(heroR, green, s.hero.label, num(s.hero.value), null, dark, 130f)
        val maxM = (s.monthly.maxOrNull() ?: 0).coerceAtLeast(1)
        val bw = 11f
        s.monthly.forEachIndexed { i, v ->
            val bx = heroR.right - 30f - (12 - i) * (bw + 5f)
            val bh = 10f + 60f * v / maxM
            c.drawRect(bx, heroR.top + 90f - bh, bx + bw, heroR.top + 90f, fill(dark))
        }
        tile(RectF(heroR.right + gap, y, W - M, y + 250f), 0xFFFF5FA2.toInt(), "Streak", "${s.streak}", "days in a row", dark, 120f)
        y += 250f + gap

        // Row 2: three facts
        val third = (full - 2 * gap) / 3
        val second = s.metrics.getOrNull(1)
        tile(RectF(M, y, M + third, y + 170f), 0xFFB79CFF.toInt(), "Best month", s.bestMonth, null, dark, 46f)
        tile(RectF(M + third + gap, y, M + 2 * third + gap, y + 170f), 0xFFFF8A1F.toInt(), "Best day", s.bestDay, null, dark, 46f)
        tile(RectF(M + 2 * (third + gap), y, W - M, y + 170f), 0xFF3B5BFF.toInt(), second?.label ?: "Active days",
            second?.let { num(it.value) } ?: "${s.activeDays}", null, white, 60f)
        y += 170f + gap

        // Row 3: top list as one stacked bar
        if (s.top.isNotEmpty()) {
            val r = RectF(M, y, W - M, y + 180f)
            c.drawRoundRect(r, 30f, 30f, fill(0xFF161B17.toInt()))
            c.drawText(s.topTitle.uppercase(), r.left + 26f, r.top + 48f, spaced(paint(0x99FFFFFF.toInt(), 22f, monoBold), 0.08f))
            c.drawText(clip(paint(white, 32f, face(800)), s.top.first().name, r.width() * 0.5f), r.right - 26f, r.top + 50f, paint(white, 32f, face(800), Paint.Align.RIGHT))
            val cols = intArrayOf(0xFFF5D547.toInt(), 0xFF3B82F6.toInt(), 0xFFB79CFF.toInt())
            var bx = r.left + 26f
            val bwid = r.width() - 52f
            val total = s.top.sumOf { it.pct }.coerceAtLeast(1)
            s.top.forEachIndexed { i, t ->
                val w = bwid * t.pct / total
                c.drawRoundRect(RectF(bx, r.top + 78f, bx + w - 6f, r.top + 96f), 9f, 9f, fill(cols[i]))
                bx += w
            }
            var lx = r.left + 26f
            val lp = paint(0xCCFFFFFF.toInt(), 24f, mono)
            s.top.forEachIndexed { i, t ->
                c.drawRect(lx, r.top + 128f, lx + 18f, r.top + 146f, fill(cols[i]))
                val label = clip(lp, "${t.name.uppercase()} ${t.pct}%", (r.width() - 52f) / 3 - 40f)
                c.drawText(label, lx + 28f, r.top + 146f, lp)
                lx += (r.width() - 52f) / 3
            }
            y += 180f + 50f
        }
        if (s.peakMonthShort.isNotEmpty()) c.drawText("${s.peakMonthShort} PEAK · ${num(s.contributions.toLong())} CONTRIBUTIONS", M, y, spaced(paint(0x80FFFFFF.toInt(), 24f, mono), 0.1f))
    }
}
