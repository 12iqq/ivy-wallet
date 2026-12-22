package com.ivy.data.db.dao.fake

import com.ivy.data.db.dao.write.CapturedTransactionDao
import com.ivy.data.db.entity.CapturedTransactionEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.annotations.VisibleForTesting
import java.time.Instant
import java.util.UUID

@VisibleForTesting
class FakeCapturedTransactionDao : CapturedTransactionDao {
    private val items = mutableMapOf<UUID, CapturedTransactionEntity>()

    override suspend fun save(value: CapturedTransactionEntity) {
        items[value.id] = value
    }

    override fun pendingFlow(): Flow<List<CapturedTransactionEntity>> = flowOf(pending())

    override suspend fun findPending(): List<CapturedTransactionEntity> = pending()

    override fun pendingCountFlow(): Flow<Int> = flowOf(pending().size)

    override suspend fun findById(id: UUID): CapturedTransactionEntity? = items[id]

    override suspend fun findAdded(): List<CapturedTransactionEntity> = items.values.filter {
        it.transactionId != null
    }

    override suspend fun findReceivedBetween(from: Instant, to: Instant): List<CapturedTransactionEntity> =
        items.values.filter { !it.receivedAt.isBefore(from) && !it.receivedAt.isAfter(to) }

    override suspend fun countByFingerprint(fingerprint: String): Int =
        items.values.count { it.fingerprint == fingerprint }

    override suspend fun countByFingerprintBetween(fingerprint: String, from: Instant, to: Instant): Int =
        findReceivedBetween(from, to).count { it.fingerprint == fingerprint }

    override suspend fun claimPending(id: UUID, status: String): Int {
        val item = items[id]?.takeIf { it.status == CapturedTransactionEntity.STATUS_PENDING } ?: return 0
        items[id] = item.copy(status = status)
        return 1
    }

    override suspend fun updatePendingAccount(id: UUID, accountId: UUID) {
        items[id]?.takeIf { it.status == CapturedTransactionEntity.STATUS_PENDING }?.let {
            items[id] = it.copy(accountId = accountId)
        }
    }

    override suspend fun updateStatus(id: UUID, status: String, transactionId: UUID?) {
        items[id]?.let { items[id] = it.copy(status = status, transactionId = transactionId) }
    }

    override suspend fun countFromSourceBetween(
        source: String,
        amount: Double,
        currency: String,
        last4: String?,
        from: Instant,
        to: Instant,
    ): Int = findReceivedBetween(from, to).count { item ->
        val digits = item.last4
        item.source == source && item.amount == amount && item.currency == currency &&
            (last4 == null || digits == null || digits.endsWith(last4) || last4.endsWith(digits))
    }

    override suspend fun deleteHandledBefore(before: Instant) {
        items.values.removeAll { it.status != CapturedTransactionEntity.STATUS_PENDING && it.receivedAt < before }
    }

    private fun pending(): List<CapturedTransactionEntity> =
        items.values.filter { it.status == CapturedTransactionEntity.STATUS_PENDING }
}
