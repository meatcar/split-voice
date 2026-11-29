package com.github.meatcar.splitvoice

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

object Ui {
    private const val CONTENT_MAX_WIDTH_DP = 600

    fun edgeToEdge(activity: Activity) {
        activity.findViewById<View>(R.id.scroll).setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val width = activity.resources.configuration.screenWidthDp
            val gutter = max(dp(activity, 16), dp(activity, width - CONTENT_MAX_WIDTH_DP) / 2)
            view.setPadding(bars.left + gutter, bars.top, bars.right + gutter, bars.bottom)
            insets
        }
    }

    fun screen(activity: Activity, title: CharSequence) {
        activity.setContentView(R.layout.screen)
        edgeToEdge(activity)
        activity.findViewById<View>(R.id.back).setOnClickListener { activity.finish() }
        activity.findViewById<TextView>(R.id.screen_title).text = title
    }

    fun section(activity: Activity, title: Int, hint: CharSequence?): LinearLayout {
        val content = activity.findViewById<ViewGroup>(R.id.content)
        val section = LayoutInflater.from(activity).inflate(R.layout.section, content, false)
        section.findViewById<TextView>(R.id.section_title).setText(title)
        section.findViewById<TextView>(R.id.section_hint).apply {
            text = hint
            visibility = if (hint == null) View.GONE else View.VISIBLE
        }
        content.addView(section)
        return section.findViewById(R.id.section_card)
    }

    fun row(card: ViewGroup, title: CharSequence, summary: CharSequence?, onClick: View.OnClickListener?): View {
        val row = LayoutInflater.from(card.context).inflate(R.layout.list_row, card, false)
        row.findViewById<TextView>(R.id.row_text).text =
            if (summary == null) title else twoLine(card.context, title, summary)
        if (onClick == null) {
            row.background = null
        } else {
            row.setOnClickListener(onClick)
            row.findViewById<View>(R.id.row_chevron).visibility = View.VISIBLE
        }
        card.addView(row)
        return row
    }

    fun action(card: ViewGroup, title: Int, onClick: View.OnClickListener): View {
        val row = row(card, card.context.getString(title), null, onClick)
        row.findViewById<TextView>(R.id.row_text).apply {
            setTextColor(card.context.getColor(R.color.primary))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_add, 0, 0, 0)
        }
        row.findViewById<View>(R.id.row_chevron).visibility = View.GONE
        return row
    }

    fun askName(activity: Activity, title: Int, initial: String, confirm: Int, onName: (String) -> Unit) {
        val name = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setHint(R.string.profile_name_hint)
            setSingleLine()
            setText(initial)
            setSelection(initial.length)
        }
        val frame = LinearLayout(activity).apply {
            setPadding(dp(activity, 24), dp(activity, 8), dp(activity, 24), 0)
            addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(activity).setTitle(title).setView(frame)
            .setPositiveButton(confirm) { _, _ -> onName(name.text.toString().trim()) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    fun twoLine(context: Context, title: CharSequence, summary: CharSequence): CharSequence {
        val text = SpannableStringBuilder(title).append('\n')
        val start = text.length
        text.append(summary)
        text.setSpan(RelativeSizeSpan(0.875f), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(ForegroundColorSpan(context.getColor(R.color.on_surface_variant)), start, text.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return text
    }

    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()
}
