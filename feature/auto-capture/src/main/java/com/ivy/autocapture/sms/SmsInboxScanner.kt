package com.ivy.autocapture.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.ivy.autocapture.data.AutoCaptureSettingsStore
import com.ivy.autocapture.data.CaptureProcessor
import com.ivy.autocapture.parser.StatementWordings
import com.ivy.data.db.entity.CapturedTransactionEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.Duration
import java.time.Instant
import javax.inject.Inject

/** Reads SMS already in the inbox: to catch up on the last 30 days, or for scheduled checks. */
class SmsInboxScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val processor: CaptureProcessor,
    private val store: AutoCaptureSettingsStore,
) {
    fun hasPermission(): Boolean = listOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        .all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** @return number of new transactions found */
    suspend fun scan(days: Long = 30): Int = scanSince(Instant.now().minus(Duration.ofDays(days))).size

    /**
     * Picks up bank SMS that arrived since the last check (scheduled checks and opening
     * the app) and shows one notification for the ones waiting for review.
     * @return number of new transactions found
     */
    suspend fun checkNew(): Int {
        if (!hasPermission()) return 0
        val now = Instant.now()
        // a little overlap: messages already captured are recognized and skipped
        val since = store.current().lastSmsCheckMillis
            ?.let { Instant.ofEpochMilli(it).minus(CheckOverlap) }
            ?: now.minus(FirstCheck)
        val found = scanSince(since)
        store.update { it.copy(lastSmsCheckMillis = now.toEpochMilli()) }
        processor.notifyFound(found)
        return found.size
    }

    /**
     * Card statements are read with a list of wordings, which grows as banks are added. Then the
     * statements of the last weeks are read again, once, so the ones not understood before become
     * planned payments. Only statements: transactions aren't added again.
     */
    suspend fun catchUpCardStatements() {
        if (!hasPermission() || store.current().cardStatementWordings >= StatementWordings.VERSION) return
        forEachMessage(Instant.now().minus(StatementCatchUp)) { sender, body, receivedAt ->
            processor.onCardStatement(sender, body, receivedAt)
        }
        store.update { it.copy(cardStatementWordings = StatementWordings.VERSION) }
    }

    private suspend fun scanSince(since: Instant): List<CapturedTransactionEntity> {
        val found = mutableListOf<CapturedTransactionEntity>()
        forEachMessage(since) { sender, body, receivedAt ->
            processor.onMessage(sender = sender, body = body, receivedAt = receivedAt, notify = false)
                ?.let(found::add)
        }
        return found
    }

    /** Each SMS in the inbox since [since], oldest first. */
    private suspend fun forEachMessage(
        since: Instant,
        action: suspend (sender: String, body: String, receivedAt: Instant) -> Unit,
    ) {
        if (!hasPermission()) return
        withContext(Dispatchers.IO) { readInbox(since, action) }
    }

    private suspend fun readInbox(
        since: Instant,
        action: suspend (sender: String, body: String, receivedAt: Instant) -> Unit,
    ) {
        try {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(since.toEpochMilli().toString()),
                "${Telephony.Sms.DATE} ASC"
            )?.use { cursor ->
                val addressIndex = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyIndex = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateIndex = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
                while (cursor.moveToNext()) {
                    action(
                        cursor.getString(addressIndex).orEmpty(),
                        cursor.getString(bodyIndex).orEmpty(),
                        Instant.ofEpochMilli(cursor.getLong(dateIndex)),
                    )
                }
            }
        } catch (e: SecurityException) {
            Timber.e(e, "No SMS permission")
        }
    }

    private companion object {
        val CheckOverlap: Duration = Duration.ofMinutes(10)
        val FirstCheck: Duration = Duration.ofDays(1)

        /** Long enough to include last month's statement, which can be due weeks after it came. */
        val StatementCatchUp: Duration = Duration.ofDays(35)
    }
}
