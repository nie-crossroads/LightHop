package com.lighthop.app.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.lighthop.app.config.BuildExtraCatalog
import com.lighthop.app.core.rules.BuiltinCatalog
import com.lighthop.app.core.rules.BuiltinCatalogLoader
import com.lighthop.app.core.time.AppClock
import com.lighthop.app.data.SystemAppClock
import com.lighthop.app.data.local.AppPolicyDao
import com.lighthop.app.data.local.LightHopDatabase
import com.lighthop.app.data.local.ManualAppDao
import com.lighthop.app.data.local.RuleDao
import com.lighthop.app.data.local.StatsDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): LightHopDatabase =
        Room.databaseBuilder(context, LightHopDatabase::class.java, LightHopDatabase.NAME)
            .addMigrations(LightHopDatabase.MIGRATION_1_2, LightHopDatabase.MIGRATION_2_3).build()

    @Provides
    fun providePolicyDao(db: LightHopDatabase): AppPolicyDao = db.appPolicyDao()

    @Provides
    fun provideRuleDao(db: LightHopDatabase): RuleDao = db.ruleDao()

    @Provides
    fun provideStatsDao(db: LightHopDatabase): StatsDao = db.statsDao()

    @Provides
    fun provideManualAppDao(db: LightHopDatabase): ManualAppDao = db.manualAppDao()

    @Provides
    @Singleton
    fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            // A damaged preferences file is not trusted: it becomes an empty document, then
            // InstallGuard sees a missing generation and wipes restored or residual data.
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
        ) {
            context.preferencesDataStoreFile("light_hop_settings")
        }

    @Provides
    @Singleton
    fun provideBuiltinCatalog(@ApplicationContext context: Context): BuiltinCatalog {
        val main = context.assets.open("builtin_rules.json").bufferedReader().use { it.readText() }
        return BuiltinCatalogLoader.parse(main).merge(BuildExtraCatalog.extra(context))
    }

    @Provides
    @Singleton
    fun provideClock(): AppClock = SystemAppClock()

    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
