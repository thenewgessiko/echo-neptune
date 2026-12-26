package dev.brahmkshatriya.echo.utils.ui.prefs

import android.content.Context
import android.view.View
import androidx.preference.PreferenceViewHolder
import java.lang.ref.WeakReference
import androidx.preference.ListPreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.brahmkshatriya.echo.R

class MaterialListPreference(context: Context) : ListPreference(context) {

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

    internal fun applyChoice(choice: String) {
        val index = entryValues.indexOfFirst { it.toString() == choice }
        if (index >= 0 && callChangeListener(choice)) {
            setValueIndex(index)
            updateSummary()
        }
    }

    override fun onClick() {
        if (NeptunePreferencePicker.open(this, anchor?.get(), entries, entryValues,
                setOfNotNull(value), multiple = false)) return
        // Compatibility fallback for a preference embedded outside a Fragment.
        MaterialAlertDialogBuilder(context)
            .setSingleChoiceItems(entries, entryValues.indexOf(value)) { dialog, index ->
                applyChoice(entryValues[index].toString())
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel) { dialog, _ -> dialog.dismiss() }.setTitle(title)
            .create()
            .show()
    }

    private fun updateSummary() {
        val value = context.getString(R.string.value)
        val entry = entry.takeIf { !it.isNullOrEmpty() } ?: context.getString(R.string.value_not_set)
        val sum = customSummary?.let { "\n\n$it" } ?: ""
        summary = "$value : $entry$sum"
    }
}