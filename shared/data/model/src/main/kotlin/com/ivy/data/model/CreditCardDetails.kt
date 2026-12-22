package com.ivy.data.model

/**
 * Extra details of a credit card account. Days are days of the month (1-31);
 * a day past the end of a short month means its last day.
 */
data class CreditCardDetails(
    val creditLimit: Double?,
    val statementDay: Int?,
    val paymentDueDay: Int?,
)
