package com.ivy.legacy.data.model

import androidx.compose.runtime.Immutable
import com.ivy.data.model.Account
import com.ivy.data.model.CardDues
import com.ivy.wallet.domain.data.Reorderable

@Immutable
data class AccountData(
    val account: Account,
    val balance: Double,
    val balanceBaseCurrency: Double?,
    val monthlyExpenses: Double,
    val monthlyIncome: Double,
    /** For a credit card: what's owed on it, and by when. */
    val cardDues: CardDues?,
) : Reorderable {
    override fun getItemOrderNum() = account.orderNum

    override fun withNewOrderNum(newOrderNum: Double) = this.copy(
        account = account.copy(
            orderNum = newOrderNum
        )
    )
}
