package com.example.glassproductivity

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Receives a note handed over by Bo2ga's "إرسال لوقت" and adds it to today's
 * journal entry once the user confirms. Nothing is written before that.
 *
 * It lives in its own activity so the handoff needs no change to the main
 * screen; Waqt opens normally afterwards. The card follows Waqt's own look:
 * warm bronze glass, gold accent button, cream text.
 */
class IncomingNoteActivity : Activity() {

    private companion object {
        const val EXTRA_BEHIND_SHOWN = "behind_shown"
    }

    private val colorCardTop = Color.parseColor("#554437")
    private val colorCardBottom = Color.parseColor("#3B3028")
    private val colorAccent = Color.parseColor("#C99562")
    private val colorAccentLight = Color.parseColor("#E8C49A")
    private val colorTextPrimary = Color.parseColor("#FFF7EC")
    private val colorTextSecondary = Color.parseColor("#D0C1AF")
    private val colorButtonText = Color.parseColor("#2A1E16")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shared = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            else -> intent?.data?.getQueryParameter("text")
        }?.trim().orEmpty()
        if (shared.isBlank()) {
            finish()
            return
        }
        val isArabic = getSharedPreferences("waqt_prefs", Context.MODE_PRIVATE)
            .getBoolean("is_arabic", true)

        // The card belongs over the journal, not over whatever app was open, so
        // Waqt is opened behind it first and the card comes back on top. The
        // second pass arrives with the flag set and only draws the card.
        if (!intent.getBooleanExtra(EXTRA_BEHIND_SHOWN, false)) {
            val opened = try {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                true
            } catch (_: Exception) {
                false
            }
            if (opened) {
                Handler(Looper.getMainLooper()).postDelayed({
                    startActivity(
                        Intent(this, IncomingNoteActivity::class.java).apply {
                            action = Intent.ACTION_SEND
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, shared)
                            putExtra(EXTRA_BEHIND_SHOWN, true)
                        }
                    )
                    finish()
                }, 900)
                return
            }
        }
        showConfirm(shared, isArabic)
    }

    private fun showConfirm(note: String, isArabic: Boolean) {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isArabic) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(24), dp(24), dp(24), dp(8))
        }

        column.addView(TextView(this).apply {
            text = if (isArabic) "ملاحظة جاية من بُؤجة" else "A note from Bo2ga"
            textSize = 21f
            setTextColor(colorTextPrimary)
            setTypeface(typeface, Typeface.BOLD)
        })
        column.addView(TextView(this).apply {
            text = if (isArabic) "تتضاف على تدوينة النهاردة؟" else "Add it to today's journal?"
            textSize = 15f
            setTextColor(colorTextSecondary)
            setPadding(0, dp(8), 0, dp(18))
        })

        val notePanel = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(Color.argb(140, 33, 28, 24))
            setStroke(dp(1), Color.argb(26, 232, 196, 154))
        }
        column.addView(TextView(this).apply {
            text = note
            textSize = 16f
            setTextColor(colorTextPrimary)
            movementMethod = ScrollingMovementMethod()
            maxHeight = dp(260)
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = notePanel
        })

        val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setView(column)
            .setNegativeButton(if (isArabic) "إلغاء" else "Cancel") { _, _ -> finish() }
            .setPositiveButton(if (isArabic) "أضفها للتدوينة" else "Add to journal") { _, _ ->
                appendToToday(note, isArabic)
            }
            .create()
        dialog.setOnDismissListener { finish() }
        dialog.show()

        dialog.window?.let { window ->
            window.setBackgroundDrawable(
                GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(colorCardTop, colorCardBottom)
                ).apply {
                    cornerRadius = dp(26).toFloat()
                    setStroke(dp(1), Color.argb(41, 232, 196, 154))
                }
            )
            window.decorView.layoutDirection =
                if (isArabic) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            val width = (resources.displayMetrics.widthPixels * 0.92f).toInt()
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(colorAccent, colorAccentLight)
            ).apply { cornerRadius = dp(22).toFloat() }
            setTextColor(colorButtonText)
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(22), dp(12), dp(22), dp(12))
            gravity = Gravity.CENTER
            layoutParams = (layoutParams as ViewGroup.MarginLayoutParams).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
        }
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(Color.argb(26, 208, 193, 175))
                setStroke(dp(1), Color.argb(56, 208, 193, 175))
            }
            setTextColor(colorTextSecondary)
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(22), dp(12), dp(22), dp(12))
            layoutParams = (layoutParams as ViewGroup.MarginLayoutParams).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
                bottomMargin = dp(8)
            }
        }
    }

    private fun appendToToday(note: String, isArabic: Boolean) {
        val dateKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val prefs = getSharedPreferences("waqt_daily_journal", Context.MODE_PRIVATE)
        val existing = prefs.getString(dateKey, "").orEmpty().trim()
        val updated = if (existing.isBlank()) note else "$existing\n\n$note"
        prefs.edit().putString(dateKey, updated).apply()
        Toast.makeText(
            this,
            if (isArabic) "اتضافت لتدوينة النهاردة" else "Added to today's journal",
            Toast.LENGTH_SHORT
        ).show()
        try {
            startActivity(Intent(this, MainActivity::class.java))
        } catch (_: Exception) {
            // Opening Waqt is a convenience; the note is already saved.
        }
        finish()
    }
}
