package dev.brahmkshatriya.echo.utils.ui.prefs

import android.content.Context
import android.view.View
import androidx.preference.PreferenceViewHolder
import java.lang.ref.WeakReference
import androidx.preference.MultiSelectListPreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.brahmkshatriya.echo.R

class MaterialMultipleChoicePreference(context: Context) : MultiSelectListPreference(context) {

    private var customSummary: CharSequence? = null
    private var anchor: WeakReference<View>? = null

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        anchor = WeakReference(holder.itemView)
    }

    override fun onSetInitialValue(defaultValue: Any?) {
        super.onSetInitialValue(defaultValue)
        customSummary = summary
        updateSummary()
    }

    internal fun applyChoices(choices: Set<String>) {
        val valid = choices.intersect(entryValues.map { it.toString() }.toSet())
        if (callChangeListener(valid)) {
            setValues(valid)
            updateSummary()
        }
    }

    override fun onClick() {
        if (NeptunePreferencePicker.open(this, anchor?.get(), entries, entryValues,
                values.toSet(), multiple = true)) return
        val draft = values.toMutableSet()
        val selectedIndices = BooleanArray(entries.size) { index ->
            entryValues.getOrNull(index)?.toString()?.let(draft::contains) == true
        }

        MaterialAlertDialogBuilder(context)
            .setMultiChoiceItems(entries, selectedIndices) { _, which, isChecked ->
                val value = entryValues.getOrNull(which)
                if (isChecked && value != null) {
                    draft.add(value.toString())
                } else {
                    value?.toString()?.let(draft::remove)
                }
            }
            .setPositiveButton(R.string.okay) { dialog, _ ->
                applyChoices(draft)
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel) { dialog, _ -> dialog.dismiss() }
            .setTitle(title)
            .create()
            .show()
    }

    private fun updateSummary() {
        val value = context.getString(R.string.value)
        val entry = values.takeIf { it.isNotEmpty() }?.joinToString(", ") { v ->
            val index = entryValues.indexOf(v)
            if (index >= 0) entries.getOrNull(index).toString() else v
        } ?: context.getString(R.string.value_not_set)
        val sum = customSummary?.let { "\n\n$it" } ?: ""
        summary = "$value : $entry$sum"
    }
}