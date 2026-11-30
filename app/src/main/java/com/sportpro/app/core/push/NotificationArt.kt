package com.sportpro.app.core.push

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import com.sportpro.app.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Imágenes que se dibujan para las notificaciones (foto con insignia y cartel del partido). */
object NotificationArt {
    private const val SIZE = 256
    private val palette = intArrayOf(
        0xFF1E88E5.toInt(), 0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFFFB8C00.toInt(),
        0xFF8E24AA.toInt(), 0xFF00ACC1.toInt(), 0xFF6D4C41.toInt(), 0xFFD81B60.toInt(),
    )

    /** Foto recortada en círculo o, si no hay, las iniciales sobre su color (el mismo que usa la app). */
    fun avatar(name: String, photo: Bitmap?, size: Int = SIZE): Bitmap {
        val out = createBitmap(size, size)
        val c = Canvas(out)
        circle(c, size / 2f, size / 2f, size / 2f, name, photo)
        return out
    }

    private fun circle(c: Canvas, cx: Float, cy: Float, r: Float, name: String, photo: Bitmap?) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (photo != null) {
            val scale = 2 * r / min(photo.width, photo.height)
            paint.shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(cx - photo.width * scale / 2, cy - photo.height * scale / 2)
                })
            }
            c.drawCircle(cx, cy, r, paint)
        } else {
            paint.color = palette[abs(name.hashCode()) % palette.size]
            c.drawCircle(cx, cy, r, paint)
            val initials = name.split(" ", "-").filter { it.isNotBlank() && it.first().isLetter() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { "?" }
            val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                textAlign = Paint.Align.CENTER
                textSize = r * 0.78f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            c.drawText(initials, cx, cy - (t.descent() + t.ascent()) / 2, t)
        }
    }

    /** Foto con una insignia abajo a la derecha que dice qué pasó. Sin foto: solo el icono, grande. */
    fun badged(context: Context, avatar: Bitmap?, kind: String, accent: Int): Bitmap {
        val out = createBitmap(SIZE, SIZE)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (avatar == null) {
            p.shader = LinearGradient(0f, 0f, SIZE.toFloat(), SIZE.toFloat(), lighten(accent), accent, Shader.TileMode.CLAMP)
            c.drawCircle(SIZE / 2f, SIZE / 2f, SIZE / 2f, p)
            drawIcon(context, c, iconOf(kind), RectF(SIZE * 0.25f, SIZE * 0.25f, SIZE * 0.75f, SIZE * 0.75f))
            return out
        }
        val face = SIZE * 0.92f
        c.drawBitmap(avatar, null, RectF(0f, 0f, face, face), p)
        val r = SIZE * 0.20f
        val x = SIZE - r
        val y = SIZE - r
        // Hueco transparente alrededor: la insignia se separa de la foto sobre cualquier fondo
        p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
        c.drawCircle(x, y, r + SIZE * 0.03f, p)
        p.xfermode = null
        val color = badgeColor(kind, accent)
        p.shader = LinearGradient(x - r, y - r, x + r, y + r, lighten(color), color, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, p)
        drawIcon(context, c, iconOf(kind), RectF(x - r * 0.56f, y - r * 0.56f, x + r * 0.56f, y + r * 0.56f))
        return out
    }

    /** Cartel del partido en vivo: cancha nocturna, escudos, marcador y «EN VIVO». */
    fun matchBanner(home: String, away: String, homeScore: Int, awayScore: Int, homeCrest: Bitmap?, awayCrest: Bitmap?, live: String): Bitmap {
        val w = 1024
        val h = 512
        val out = createBitmap(w, h)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), intArrayOf(0xFF0B1B4D.toInt(), 0xFF1D4ED8.toInt(), 0xFF0B2A6F.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        // Luces del estadio
        for (x in listOf(0.08f, 0.92f)) {
            p.shader = RadialGradient(w * x, -20f, 430f, 0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        }
        p.shader = null
        // Líneas de la cancha
        p.style = Paint.Style.STROKE
        p.strokeWidth = 4f
        p.color = 0x2EFFFFFF
        c.drawLine(w / 2f, 0f, w / 2f, h.toFloat(), p)
        c.drawCircle(w / 2f, h / 2f + 14, 150f, p)
        c.drawRect(-10f, 130f, 110f, 410f, p)
        c.drawRect(w - 110f, 130f, w + 10f, 410f, p)
        p.style = Paint.Style.FILL
        // Escudos con aro blanco
        val cy = h / 2f - 8
        listOf(Triple(220f, home, homeCrest), Triple(w - 220f, away, awayCrest)).forEach { (cx, name, crest) ->
            p.color = 0x40000000
            c.drawCircle(cx, cy + 8, 116f, p)
            p.color = 0xFFFFFFFF.toInt()
            c.drawCircle(cx, cy, 112f, p)
            circle(c, cx, cy, 104f, name, crest)
            val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                textSize = 40f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            c.drawText(TextUtils.ellipsize(name, t, 360f, TextUtils.TruncateAt.END).toString(), cx, h - 52f, t)
        }
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 118f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
            setShadowLayer(12f, 0f, 6f, 0x55000000)
        }
        c.drawText("$homeScore - $awayScore", w / 2f, cy + 48, t)
        // EN VIVO
        t.textSize = 34f
        t.clearShadowLayer()
        val half = t.measureText(live) / 2 + 40
        p.color = 0xFFE02D3C.toInt()
        c.drawRoundRect(RectF(w / 2f - half, 40f, w / 2f + half, 102f), 31f, 31f, p)
        p.color = 0xFFFFFFFF.toInt()
        c.drawCircle(w / 2f - half + 28, 71f, 9f, p)
        c.drawText(live, w / 2f + 14, 83f, t)
        return out
    }

    /** Miniatura en formato 2:1 sin recortar: el sobrante se rellena con la misma foto, oscurecida. */
    fun framed(photo: Bitmap): Bitmap {
        val w = 1024
        val h = 512
        val out = createBitmap(w, h)
        val c = Canvas(out)
        val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val cover = max(w.toFloat() / photo.width, h.toFloat() / photo.height)
        // Reducida a 24 px y estirada: un desenfoque barato
        val tiny = Bitmap.createScaledBitmap(photo, 24, max(1, 24 * photo.height / photo.width), true)
        c.drawBitmap(tiny, null, centered(photo.width * cover, photo.height * cover, w, h), p)
        c.drawColor(0x66000000)
        val fit = min(w.toFloat() / photo.width, h.toFloat() / photo.height)
        c.drawBitmap(photo, Rect(0, 0, photo.width, photo.height), centered(photo.width * fit, photo.height * fit, w, h), p)
        return out
    }

    private fun centered(pw: Float, ph: Float, w: Int, h: Int) = RectF((w - pw) / 2, (h - ph) / 2, (w + pw) / 2, (h + ph) / 2)

    private fun drawIcon(context: Context, c: Canvas, @DrawableRes res: Int, box: RectF) {
        val d = ContextCompat.getDrawable(context, res)?.mutate() ?: return
        d.setTint(0xFFFFFFFF.toInt())
        d.setBounds(box.left.toInt(), box.top.toInt(), box.right.toInt(), box.bottom.toInt())
        d.draw(c)
    }

    private fun badgeColor(kind: String, accent: Int): Int = when (kind) {
        "post_like", "comment_like" -> 0xFFE02D3C.toInt()
        "post_comment" -> 0xFF0E9F6E.toInt()
        "mention" -> 0xFF7C3AED.toInt()
        else -> accent
    }

    /** Icono de cada tipo de aviso (también lo usa la lista dentro de la app). */
    @DrawableRes
    fun iconOf(kind: String): Int = when {
        kind == "post_like" || kind == "comment_like" -> R.drawable.ic_heart
        kind.startsWith("post_comment") -> R.drawable.ic_comment
        kind == "mention" -> R.drawable.ic_at
        kind == "chat_message" -> R.drawable.ic_send
        kind == "profile_follow" || kind == "player_follow" || kind.startsWith("team_join") || kind.startsWith("guardian_") || kind == "invite_used" -> R.drawable.ic_person_add
        kind == "callup" -> R.drawable.ic_ev_whistle
        kind.startsWith("match_") -> R.drawable.ic_ev_ball
        kind.startsWith("fee_") || kind.startsWith("subscription_") -> R.drawable.ic_money
        kind.startsWith("document_") -> R.drawable.ic_document
        kind.startsWith("moderation_") -> R.drawable.ic_shield
        else -> R.drawable.ic_notification
    }

    fun badgeColorOf(kind: String, accent: Int): Int = badgeColor(kind, accent)

    private fun lighten(color: Int): Int {
        fun ch(shift: Int) = ((color shr shift) and 0xFF).let { (it + (255 - it) * 0.28f).toInt() }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
