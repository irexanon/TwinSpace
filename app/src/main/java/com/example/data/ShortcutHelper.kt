package com.example.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.domain.AccountColor
import com.example.domain.AccountSlot

/**
 * Creates pinned Android home screen shortcuts for switching directly to a specific account.
 */
object ShortcutHelper {

    const val EXTRA_SWITCH_PACKAGE = "twinspace_switch_pkg"
    const val EXTRA_SWITCH_SLOT = "twinspace_switch_slot"

    fun pinAccountShortcut(
        context: Context,
        packageName: String,
        appLabel: String,
        slot: AccountSlot
    ): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra(EXTRA_SWITCH_PACKAGE, packageName)
            putExtra(EXTRA_SWITCH_SLOT, slot.id)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val iconBitmap = buildMonogramBadge(
            letter = slot.name.firstOrNull()?.uppercaseChar()?.toString() ?: "A",
            argb = AccountColor.fromKey(slot.colorKey).argb.toInt()
        )
        val shortcutId = "ts_${packageName}_${slot.id}".take(64)
        val shortLabel = "${slot.name} · $appLabel".take(24)
        val info = ShortcutInfoCompat.Builder(context, shortcutId)
            .setShortLabel(shortLabel)
            .setLongLabel("$appLabel — ${slot.name}")
            .setIcon(IconCompat.createWithBitmap(iconBitmap))
            .setIntent(intent)
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, info, null)
    }

    private fun buildMonogramBadge(letter: String, argb: Int): Bitmap {
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, bgPaint)
        val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 84f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val yPos = (canvas.height / 2f) - ((txtPaint.descent() + txtPaint.ascent()) / 2f)
        canvas.drawText(letter, canvas.width / 2f, yPos, txtPaint)
        return bmp
    }
}
