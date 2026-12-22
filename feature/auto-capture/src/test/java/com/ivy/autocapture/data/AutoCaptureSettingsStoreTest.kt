package com.ivy.autocapture.data

import android.content.Context
import android.content.SharedPreferences
import com.ivy.base.di.KotlinxSerializationModule
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.Test

class AutoCaptureSettingsStoreTest {

    /** As 1.2.4 saved them, each one changed from its default. */
    private val saved = """{"mode":"Both","enabledBankIds":["dib","adib"],"extraSenders":{"dib":["DIB-NEW"]},""" +
        """"links":[{"bankId":"dib","last4":null,"accountId":"current"},""" +
        """{"bankId":"adib","last4":"1234","accountId":"card"}],"addWithoutReview":true,"planCardBills":false,""" +
        """"readWalletNotifications":true,"accountEndingsMoved":true,"bankDetailsMoved":true,""" +
        """"smsCheck":"Every6Hours","lastSmsCheckMillis":1790000000000,"cardStatementWordings":2}"""

    @Test
    fun `an update keeps the banks, the cards and the other settings`() {
        val prefs = mockk<SharedPreferences> { every { getString("config", null) } returns saved }
        val context = mockk<Context> {
            every { getSharedPreferences("auto_capture", Context.MODE_PRIVATE) } returns prefs
        }

        AutoCaptureSettingsStore(context, KotlinxSerializationModule.provideJson()).current() shouldBe
            AutoCaptureConfig(
                mode = AutoCaptureMode.Both,
                enabledBankIds = setOf("dib", "adib"),
                extraSenders = mapOf("dib" to listOf("DIB-NEW")),
                links = listOf(CardLink("dib", null, "current"), CardLink("adib", "1234", "card")),
                addWithoutReview = true,
                planCardBills = false,
                readWalletNotifications = true,
                accountEndingsMoved = true,
                bankDetailsMoved = true,
                smsCheck = SmsCheck.Every6Hours,
                lastSmsCheckMillis = 1_790_000_000_000,
                cardStatementWordings = 2,
            )
    }
}
