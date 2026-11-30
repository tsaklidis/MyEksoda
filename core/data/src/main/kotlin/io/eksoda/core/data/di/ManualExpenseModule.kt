package io.eksoda.core.data.di

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.eksoda.core.data.repository.ManualExpenseRepository
import io.eksoda.core.data.repository.ManualExpenseRepositoryImpl
import io.eksoda.core.database.EksodaDatabase
import io.eksoda.core.database.dao.ManualExpenseDao

/** Expenses entered by hand (schema 10): their DAO and repository. */
@Module
@InstallIn(SingletonComponent::class)
object ManualExpenseDatabaseModule {
    @Provides
    fun manualExpenseDao(database: EksodaDatabase): ManualExpenseDao = database.manualExpenseDao()
}

@Module
@InstallIn(SingletonComponent::class)
interface ManualExpenseModule {
    @Binds
    fun bindManualExpenseRepository(
        implementation: ManualExpenseRepositoryImpl,
    ): ManualExpenseRepository
}
