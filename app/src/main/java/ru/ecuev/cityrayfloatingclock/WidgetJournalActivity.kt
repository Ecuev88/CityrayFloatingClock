package ru.ecuev.cityrayfloatingclock

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle

class WidgetJournalActivity : Activity() {
    companion object {
        private const val DESTINATION = "journalDestination"

        internal fun intent(context: Context, destination: JournalDestination) =
            Intent(context, WidgetJournalActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(DESTINATION, destination.name)
    }

    private var opened = false
    private var journal: QuickJournal? = null
    private val update = object : Runnable {
        override fun run() {
            journal?.refresh()
            if (journal != null) window.decorView.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (!JournalStore.enabled(this)) finish()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || opened || isFinishing) return
        opened = true
        val destination = JournalDestination.entries.firstOrNull { it.name == intent.getStringExtra(DESTINATION) }
            ?: JournalDestination.OVERVIEW
        val popup = QuickJournal(this, activityWindow = true, onClose = { finish() }) {
            startActivity(MainActivity.journalIntent(this, destination))
        }
        journal = popup
        if (popup.open(window.decorView, null, destination)) {
            window.decorView.post(update)
        } else {
            startActivity(MainActivity.journalIntent(this, destination))
            finish()
        }
    }

    override fun onDestroy() {
        window.decorView.removeCallbacks(update)
        journal?.dismiss(notify = false)
        journal = null
        super.onDestroy()
    }
}
