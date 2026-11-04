package com.ivy.autocapture.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ivy.autocapture.data.CaptureProcessor
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

/** A category picked on an auto-add notification, when it couldn't tell which of two it was. */
@AndroidEntryPoint
class CategoryChoiceReceiver : BroadcastReceiver() {

    @Inject
    lateinit var processor: CaptureProcessor

    override fun onReceive(context: Context, intent: Intent) {
        val capturedId = intent.uuid(EXTRA_CAPTURED_ID)
        val categoryId = intent.uuid(EXTRA_CATEGORY_ID)
        if (capturedId == null || categoryId == null) return

        val pending = goAsync()
        scope.launch {
            try {
                processor.chooseCategory(capturedId, categoryId)
            } catch (e: Exception) {
                Timber.e(e, "Failed to set the category")
            } finally {
                pending.finish()
            }
        }
    }

    private fun Intent.uuid(key: String): UUID? =
        getStringExtra(key)?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    companion object {
        const val EXTRA_CAPTURED_ID = "captured_id"
        const val EXTRA_CATEGORY_ID = "category_id"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
