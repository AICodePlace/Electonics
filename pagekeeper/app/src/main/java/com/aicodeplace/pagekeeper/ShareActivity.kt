package com.aicodeplace.pagekeeper

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * The entry Chrome's "Share" (and "Save to PageKeeper") lands on. It pulls the URL out of the
 * shared text, queues the save, shows a toast and finishes at once, so the browser comes back.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = extractUrl(intent)
        if (url == null) {
            Toast.makeText(this, "No web link found to save", Toast.LENGTH_SHORT).show()
            finish(); return
        }
        val id = Store.newId()
        Store.createPending(this, id, url, intent.getStringExtra(Intent.EXTRA_SUBJECT))
        SaveWorker.enqueue(this, id, url)
        MainActivity.notifyChanged(this)
        Toast.makeText(this, "Saving page to PageKeeper…", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun extractUrl(intent: Intent?): String? {
        if (intent == null) return null
        intent.data?.toString()?.let { d ->
            if (d.startsWith("pagekeeper:")) firstUrl(d.substringAfter("pagekeeper:").removePrefix("//"))?.let { return it }
        }
        val candidates = listOf(
            intent.getStringExtra(Intent.EXTRA_TEXT),
            intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString(),
            intent.getStringExtra(Intent.EXTRA_SUBJECT),
        )
        for (c in candidates) firstUrl(c)?.let { return it }
        return null
    }

    private fun firstUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val m = Regex("https?://[^\\s]+").find(text) ?: return null
        return m.value.trimEnd('.', ',', ')', '"', '\'', ']')
    }
}
