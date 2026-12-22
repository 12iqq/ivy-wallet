package com.ivy.assistant.data

import android.content.Context
import android.content.SharedPreferences
import com.ivy.base.di.KotlinxSerializationModule
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.Test

class AssistantSettingsStoreTest {

    /** As 1.2.4 saved them, each one changed from its default. */
    private val saved = """{"cardReminders":false,"reminderDaysBefore":5,"budgetAlerts":false,"backupAlerts":false,""" +
        """"backupFrequency":"Daily","backupUri":"content://backup","backupFileName":"ivy.json",""" +
        """"lastBackupAtMillis":1790000000000,"lastBackupError":"Offline","sentKeys":["card|2026-12-25"]}"""

    @Test
    fun `an update keeps the reminders and the automatic backup`() {
        val prefs = mockk<SharedPreferences> { every { getString("settings", null) } returns saved }
        val context = mockk<Context> {
            every { getSharedPreferences("assistant", Context.MODE_PRIVATE) } returns prefs
        }

        AssistantSettingsStore(context, KotlinxSerializationModule.provideJson()).current() shouldBe
            AssistantSettings(
                cardReminders = false,
                reminderDaysBefore = 5,
                budgetAlerts = false,
                backupAlerts = false,
                backupFrequency = BackupFrequency.Daily,
                backupUri = "content://backup",
                backupFileName = "ivy.json",
                lastBackupAtMillis = 1_790_000_000_000,
                lastBackupError = "Offline",
                sentKeys = setOf("card|2026-12-25"),
            )
    }
}
