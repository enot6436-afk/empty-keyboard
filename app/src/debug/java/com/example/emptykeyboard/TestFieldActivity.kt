package com.example.emptykeyboard

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * Debug-only activity with stable input fields for instrumentation tests.
 * Not shipped in release (lives under src/debug).
 */
class TestFieldActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        root.addView(makeField(
            id = R_ID_PLAIN,
            hint = "plain",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL
        ))
        root.addView(makeField(
            id = R_ID_PASSWORD,
            hint = "password",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ))
        root.addView(makeField(
            id = R_ID_VISIBLE_PASSWORD,
            hint = "visible_password",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        ))
        root.addView(makeField(
            id = R_ID_NO_SUGGESTIONS,
            hint = "no_suggestions",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        ))
        root.addView(makeField(
            id = R_ID_NO_PERSONALIZED,
            hint = "no_personalized",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL,
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        ))

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private fun makeField(id: Int, hint: String, inputType: Int, imeOptions: Int = 0): EditText {
        return EditText(this).apply {
            this.id = id
            this.hint = hint
            this.inputType = inputType
            this.imeOptions = imeOptions
            this.isSingleLine = false
            this.minLines = 1
            contentDescription = hint
            // Stable resource-name-like tag for UiAutomator; actual id is view id.
            tag = hint
        }
    }

    companion object {
        // Fixed IDs so tests can reference them by resource id.
        const val R_ID_PLAIN = 1001
        const val R_ID_PASSWORD = 1002
        const val R_ID_VISIBLE_PASSWORD = 1003
        const val R_ID_NO_SUGGESTIONS = 1004
        const val R_ID_NO_PERSONALIZED = 1005

        const val FIELD_PLAIN = "plain"
        const val FIELD_PASSWORD = "password"
        const val FIELD_VISIBLE_PASSWORD = "visible_password"
        const val FIELD_NO_SUGGESTIONS = "no_suggestions"
        const val FIELD_NO_PERSONALIZED = "no_personalized"
    }
}
