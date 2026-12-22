package com.ivy.autocapture.di

import com.ivy.autocapture.data.LinkedCardCosts
import com.ivy.domain.cards.CardCostsSource
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
interface AutoCaptureBindings {
    @Binds
    fun cardCosts(impl: LinkedCardCosts): CardCostsSource
}
