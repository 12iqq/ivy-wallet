package com.ivy.autocapture.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.ivy.autocapture.data.CaptureProcessor
import com.ivy.autocapture.parser.UaeBanks
import com.ivy.base.model.TransactionType
import com.ivy.data.db.dao.write.CapturedTransactionDao
import com.ivy.data.db.entity.CapturedTransactionEntity
import com.ivy.data.model.Category
import com.ivy.data.repository.CategoryRepository
import com.ivy.legacy.datamodel.Account
import com.ivy.ui.ComposeViewModel
import com.ivy.wallet.domain.action.account.AccountsAct
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@Immutable
data class ReviewItem(
    val captured: CapturedTransactionEntity,
    val bankName: String,
    /** For a transfer, where the money left. */
    val account: Account?,
    /** Money moving between your own accounts: no category, and [toAccount] is where it went. */
    val isTransfer: Boolean,
    val toAccount: Account?,
    val category: Category?,
    val title: String?,
    /** Your own words for the description, e.g. typed in reply to the notification */
    val note: String?,
    /** The card isn't linked yet: adding this links it to the account you chose for it. */
    val linksCardTo: Account?,
    val possibleDuplicate: Boolean,
    /** Foreign currency without an exchange rate yet: adding would use a wrong amount. */
    val missingRate: Boolean,
) {
    val canAdd: Boolean
        get() = account != null && !missingRate && (!isTransfer || toAccount != null && toAccount.id != account.id)
}

@Immutable
data class AutoCaptureReviewState(
    val items: ImmutableList<ReviewItem>,
    val accounts: ImmutableList<Account>,
    val categories: ImmutableList<Category>,
)

@Suppress("DataClassTypedIDs")
sealed interface AutoCaptureReviewEvent {
    data class Add(val item: ReviewItem) : AutoCaptureReviewEvent
    data class Skip(val item: ReviewItem) : AutoCaptureReviewEvent
    data object AddAll : AutoCaptureReviewEvent
    data class SetAccount(val capturedId: UUID, val account: Account) : AutoCaptureReviewEvent
    data class SetToAccount(val capturedId: UUID, val account: Account) : AutoCaptureReviewEvent
    data class SetTransfer(val capturedId: UUID, val isTransfer: Boolean) : AutoCaptureReviewEvent
    data class SetCategory(val capturedId: UUID, val category: Category?) : AutoCaptureReviewEvent
    data class SetTitle(val capturedId: UUID, val title: String) : AutoCaptureReviewEvent
    data class SetNote(val capturedId: UUID, val note: String) : AutoCaptureReviewEvent
    data object Refresh : AutoCaptureReviewEvent
}

@Stable
@HiltViewModel
class AutoCaptureReviewViewModel @Inject constructor(
    private val capturedDao: CapturedTransactionDao,
    private val processor: CaptureProcessor,
    private val accountsAct: AccountsAct,
    private val categoryRepository: CategoryRepository,
) : ComposeViewModel<AutoCaptureReviewState, AutoCaptureReviewEvent>() {

    private var items by mutableStateOf<ImmutableList<ReviewItem>>(persistentListOf())
    private var accounts by mutableStateOf<ImmutableList<Account>>(persistentListOf())
    private var categories by mutableStateOf<ImmutableList<Category>>(persistentListOf())

    // choices the user made on screen before pressing "Add"
    private val chosenAccounts = mutableMapOf<UUID, Account>()
    private val chosenToAccounts = mutableMapOf<UUID, Account>()
    private val chosenTransfer = mutableMapOf<UUID, Boolean>()
    private val chosenCategories = mutableMapOf<UUID, Category?>()
    private val chosenTitles = mutableMapOf<UUID, String>()
    private val chosenNotes = mutableMapOf<UUID, String>()

    init {
        viewModelScope.launch {
            accounts = accountsAct(Unit)
            categories = categoryRepository.findAll().toImmutableList()
            capturedDao.pendingFlow().collect { pending ->
                items = pending.map { it.toReviewItem() }.toImmutableList()
            }
        }
    }

    @Composable
    override fun uiState(): AutoCaptureReviewState = AutoCaptureReviewState(
        items = items,
        accounts = accounts,
        categories = categories,
    )

    override fun onEvent(event: AutoCaptureReviewEvent) {
        when (event) {
            is AutoCaptureReviewEvent.Add -> viewModelScope.launch { add(event.item) }
            is AutoCaptureReviewEvent.Skip -> viewModelScope.launch {
                processor.dismiss(event.item.captured.id)
            }

            AutoCaptureReviewEvent.AddAll -> viewModelScope.launch {
                items.filter { it.canAdd && !it.possibleDuplicate }.forEach {
                    // re-check: an item added a moment ago may duplicate this one (SMS + Wallet)
                    if (!processor.isPossibleDuplicate(it.captured)) add(it)
                }
            }

            is AutoCaptureReviewEvent.SetAccount -> {
                chosenAccounts[event.capturedId] = event.account
                refresh(event.capturedId)
            }

            is AutoCaptureReviewEvent.SetToAccount -> {
                chosenToAccounts[event.capturedId] = event.account
                refresh(event.capturedId)
            }

            is AutoCaptureReviewEvent.SetTransfer -> {
                chosenTransfer[event.capturedId] = event.isTransfer
                refresh(event.capturedId)
            }

            is AutoCaptureReviewEvent.SetCategory -> {
                chosenCategories[event.capturedId] = event.category
                refresh(event.capturedId)
            }

            AutoCaptureReviewEvent.Refresh -> viewModelScope.launch {
                accounts = accountsAct(Unit)
                categories = categoryRepository.findAll().toImmutableList()
                items = capturedDao.findPending().map { it.toReviewItem() }.toImmutableList()
            }

            is AutoCaptureReviewEvent.SetTitle -> {
                chosenTitles[event.capturedId] = event.title
                refresh(event.capturedId)
            }

            is AutoCaptureReviewEvent.SetNote -> {
                chosenNotes[event.capturedId] = event.note
                refresh(event.capturedId)
            }
        }
    }

    private suspend fun add(item: ReviewItem) {
        val account = item.account ?: return
        processor.add(
            captured = item.captured,
            accountId = account.id,
            categoryId = item.category?.id?.value.takeUnless { item.isTransfer },
            title = item.title,
            toAccountId = item.toAccount?.id.takeIf { item.isTransfer },
            note = item.note,
        )
    }

    private fun refresh(capturedId: UUID) {
        viewModelScope.launch {
            items = items.map {
                if (it.captured.id == capturedId) it.captured.toReviewItem() else it
            }.toImmutableList()
        }
    }

    private suspend fun CapturedTransactionEntity.toReviewItem(): ReviewItem {
        val accountsNow = accounts.ifEmpty { accountsAct(Unit).also { accounts = it } }
        val categoriesNow = categories.ifEmpty {
            categoryRepository.findAll().toImmutableList().also { categories = it }
        }
        val transfer = chosenTransfer[id] ?: (type == TransactionType.TRANSFER || isTransfer)
        // the card first, then the category, then the name: each goes by the one before
        val (account, toAccount) = accountsOf(this, transfer, accountsNow)
        val category = if (transfer) null else categoryOf(this, account, categoriesNow)
        val title = chosenTitles[id] ?: if (transfer) {
            null
        } else {
            processor.suggestedTitle(copy(accountId = account?.id, categoryId = category?.id?.value))
        }
        // the account the text is about: where a card's payment arrived, else where the money left
        val own = if (transfer && type == TransactionType.INCOME) toAccount else account
        return ReviewItem(
            captured = this,
            bankName = UaeBanks.byId(bankId)?.displayName ?: bankId,
            account = account,
            isTransfer = transfer,
            toAccount = toAccount,
            category = category,
            title = title,
            note = chosenNotes[id] ?: note,
            linksCardTo = own?.takeIf { processor.remembersCard(this, it.id) },
            possibleDuplicate = processor.isPossibleDuplicate(this),
            missingRate = processor.missingRate(this, account?.id),
        )
    }

    /** Its account and, for a [transfer], the one it goes to: the ones you chose, else what the text says. */
    private fun accountsOf(
        captured: CapturedTransactionEntity,
        transfer: Boolean,
        accounts: List<Account>,
    ): Pair<Account?, Account?> {
        // a card's "payment received" is the end of a transfer: the money came from elsewhere
        val (fromId, toId) = when {
            !transfer -> captured.accountId to null
            captured.type == TransactionType.TRANSFER -> captured.accountId to captured.toAccountId
            captured.type == TransactionType.INCOME -> null to captured.accountId
            else -> captured.accountId to null
        }
        val account = chosenAccounts[captured.id] ?: accounts.firstOrNull { it.id == fromId }
        val toAccount = chosenToAccounts[captured.id] ?: accounts.firstOrNull { it.id == toId }
        return account to toAccount.takeIf { transfer }
    }

    /** The category you chose, also "none", else what you use [account] for there. */
    private suspend fun categoryOf(
        captured: CapturedTransactionEntity,
        account: Account?,
        categories: List<Category>,
    ): Category? {
        if (captured.id in chosenCategories) return chosenCategories[captured.id]
        val suggested = processor.suggestedCategory(captured, account?.id)
        return categories.firstOrNull { it.id.value == suggested }
    }
}
