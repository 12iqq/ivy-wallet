package com.ivy.base.legacy

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

@Deprecated("Use IvyWalletDataStore instead.")
class SharedPrefs @Inject constructor(
    @ApplicationContext
    appContext: Context
) {
    companion object {
        private const val PREFS_FILENAME = "ivy_wallet_prefs"

        const val ONBOARDING_COMPLETED = "onboarding_completed"

        // -------------------------------------- UX ------------------------------------------------
        const val LAST_SELECTED_ACCOUNT_ID = "last_selected_account_id"
        // -------------------------------------- UX ------------------------------------------------

        // ----------------------------- App Settings -----------------------------------------------
        const val APP_LOCK_ENABLED = "lock_app"
        const val START_DATE_OF_MONTH = "start_date_of_month"
        const val SHOW_NOTIFICATIONS = "show_notifications"
        const val HIDE_CURRENT_BALANCE = "hide_current_balance"
        const val HIDE_INCOME = "hide_income"
        const val TRANSFERS_AS_INCOME_EXPENSE = "transfers_as_inc_exp"
        const val SHOW_QUICK_ADD = "show_quick_add"
        const val NOTIFY_DETECTED_TRANSACTIONS = "notify_detected_transactions"

        // read utility bills (SEWA) from SMS for the utility bills report
        const val TRACK_UTILITY_BILLS = "track_utility_bills"

        // each new utility bill becomes a planned payment
        const val PLAN_UTILITY_BILLS = "plan_utility_bills"

        // Settings -> Transaction look
        const val ACCOUNT_TAG_TEXT_SIZE = "account_tag_text_size"
        const val CATEGORY_TAG_TEXT_SIZE = "category_tag_text_size"
        const val ACCOUNT_TAG_ON_RIGHT = "account_tag_on_right"

        // Settings -> Find duplicates: groups marked "not duplicates"
        const val IGNORED_DUPLICATES = "ignored_duplicates"

        // auto-add: card bills already made planned payments, so they aren't planned twice
        const val PLANNED_CARD_BILLS = "planned_card_bills"

        // auto-add: what each planned card bill would cost if missed (see CardBillTermsStore)
        const val CARD_BILL_TERMS = "card_bill_terms"

        // Reports -> Recurring charges: ones marked "not recurring"
        const val HIDDEN_RECURRING_CHARGES = "hidden_recurring_charges"
        // ----------------------------- App Settings -----------------------------------------------

        // -------------------------------- Customer Journey ----------------------------------------
        const val _CARD_DISMISSED = "_cj_dismissed"
        // -------------------------------- Customer Journey ----------------------------------------

        // ----------------------------- Others -----------------------------------------------
        const val CATEGORY_SORT_ORDER = "categorySortOrder"
        const val DATA_BACKUP_COMPLETED = "data_backup_completed"
    }

    private val preferences = appContext.getSharedPreferences(PREFS_FILENAME, Context.MODE_PRIVATE)

    fun has(key: String): Boolean {
        return preferences.contains(key)
    }

    val all: Map<String, *>
        get() = preferences.all

    fun putInt(key: String, value: Int) {
        val editor = preferences.edit()
        editor.putInt(key, value)
        editor.apply()
    }

    fun putFloat(key: String, value: Float) {
        val editor = preferences.edit()
        editor.putFloat(key, value)
        editor.apply()
    }

    fun putDouble(key: String, value: Double) {
        val editor = preferences.edit()
        editor.putFloat(key, value.toFloat())
        editor.apply()
    }

    fun putLong(key: String, value: Long) {
        val editor = preferences.edit()
        editor.putLong(key, value)
        editor.apply()
    }

    fun putString(key: String, value: String?) {
        val editor = preferences.edit()
        editor.putString(key, value)
        editor.apply()
    }

    fun putBoolean(key: String, value: Boolean) {
        val editor = preferences.edit()
        editor.putBoolean(key, value)
        editor.apply()
    }

    fun getLong(key: String, defValue: Long): Long {
        return preferences.getLong(key, defValue)
    }

    fun getInt(key: String, defValue: Int): Int {
        return preferences.getInt(key, defValue)
    }

    fun getFloat(key: String, defValue: Float): Float {
        return preferences.getFloat(key, defValue)
    }

    fun getBoolean(key: String, defValue: Boolean): Boolean {
        return preferences.getBoolean(key, defValue)
    }

    fun getString(key: String): String {
        return preferences.getString(key, null)
            ?: throw IllegalStateException("SharePrefs key '$key' cannot be null")
    }

    fun getString(key: String, defValue: String?): String? {
        return preferences.getString(key, defValue)
    }

    fun remove(key: String) {
        preferences.edit().remove(key).apply()
    }

    fun removeAll() {
        preferences.edit().clear().apply()
    }
}
