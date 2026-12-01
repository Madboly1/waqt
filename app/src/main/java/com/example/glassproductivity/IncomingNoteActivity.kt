package com.example.glassproductivity

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.widget.Button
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
 * screen; Waqt opens normally afterwards.
 */
class IncomingNoteActivity : Activity() {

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
        showConfirm(shared, isArabic)
    }

    private fun showConfirm(note: String, isArabic: Boolean) {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(6))
        }
        column.addView(TextView(this).apply {
            text = if (isArabic) "ملاحظة جاية من بُؤجة" else "A note from Bo2ga"
            textSize = 17f
            setTextColor(Color.parseColor("#F3F4F7"))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        column.addView(TextView(this).apply {
            text = if (isArabic) "تتضاف على تدوينة النهاردة؟" else "Add it to today's journal?"
            textSize = 13f
            setTextColor(Color.parseColor("#A4A8B3"))
            setPadding(0, dp(4), 0, dp(10))
        })
        column.addView(TextView(this).apply {
            text = note
            textSize = 14f
            setTextColor(Color.parseColor("#E8EAEE"))
            movementMethod = ScrollingMovementMethod()
            maxHeight = dp(260)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(Color.parseColor("#1C242A"))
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
        dialog.window?.setBackgroundDrawable(
            android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#1C242A"))
                cornerRadius = dp(24).toFloat()
            }
        )
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.apply {
            setTextColor(Color.parseColor("#E0A060"))
            setGravity(Gravity.CENTER)
        }
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)
            ?.setTextColor(Color.parseColor("#A4A8B3"))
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
