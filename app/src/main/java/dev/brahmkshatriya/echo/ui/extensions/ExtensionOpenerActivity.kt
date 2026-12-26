package dev.brahmkshatriya.echo.ui.extensions

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.net.toFile
import dev.brahmkshatriya.echo.MainActivity.Companion.getMainActivity
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.extensions.InstallationUtils.stageExtensionImport

class ExtensionOpenerActivity : Activity() {
    private var handled = false
    override fun onStart() {
        super.onStart()
        if (handled) return
        handled = true
        val uri = intent.data

        val file = runCatching {
            when (uri?.scheme) {
                "content" -> stageExtensionImport(uri)
                "file" -> stageExtensionImport(uri.toFile())
                else -> null
            }
        }.getOrNull()

        if (file == null) Toast.makeText(
            this, getString(R.string.could_not_find_the_file), Toast.LENGTH_SHORT
        ).show()

        finish()
        val startIntent = Intent(this, getMainActivity())
        startIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startIntent.data = file?.let { Uri.fromFile(it) }
        startActivity(startIntent)
    }

}
