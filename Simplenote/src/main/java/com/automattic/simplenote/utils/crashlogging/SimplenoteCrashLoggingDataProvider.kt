package com.automattic.simplenote.utils.crashlogging

import com.automattic.android.tracks.crashlogging.CrashLoggingDataProvider
import com.automattic.android.tracks.crashlogging.CrashLoggingUser
import com.automattic.android.tracks.crashlogging.EventLevel
import com.automattic.android.tracks.crashlogging.ExtraKnownKey
import com.automattic.android.tracks.crashlogging.PerformanceMonitoringConfig
import com.automattic.android.tracks.crashlogging.ReleaseName
import com.automattic.simplenote.BuildConfig
import com.automattic.simplenote.Simplenote
import com.automattic.simplenote.repositories.PreferencesRepository
import com.automattic.simplenote.utils.locale.LocaleProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import java.util.Locale
import javax.inject.Inject
import javax.inject.Provider

class SimplenoteCrashLoggingDataProvider @Inject constructor(
    private val app: Simplenote,
    private val localeProvider: LocaleProvider,
    private val preferencesRepository: Provider<PreferencesRepository>,
) : CrashLoggingDataProvider {

    override val buildType = BuildConfig.BUILD_TYPE
    override val enableCrashLoggingLogs = false
    override val sentryDSN: String = BuildConfig.SENTRY_DSN

    override val locale: Locale?
        get() = localeProvider.provideLocale()

    override val releaseName: ReleaseName = if (BuildConfig.DEBUG) {
        ReleaseName.SetByApplication(DEBUG_RELEASE_NAME)
    } else {
        ReleaseName.SetByTracksLibrary
    }

    override val user: Flow<CrashLoggingUser?>
        get() = provideUser()

    override val applicationContextProvider: Flow<Map<String, String>> = emptyFlow()

    override val performanceMonitoringConfig: PerformanceMonitoringConfig
        get() = PerformanceMonitoringConfig.Disabled

    override fun crashLoggingEnabled(): Boolean {
        if (BuildConfig.DEBUG) {
            return false
        }

        return analyticsEnabledForCrashLogging()
    }

    // This provider is built during application field injection, before the injected bucket holder
    // is assigned, so the repository (a Provider: the binding is unscoped, and a cached instance
    // would freeze the snapshot) can only be resolved once the holder exists. Until then, preserve
    // the legacy pre-init default of enabled analytics.
    internal fun analyticsEnabledForCrashLogging(): Boolean {
        if (!app.bucketsAreInitialized()) {
            return true
        }

        return preferencesRepository.get().analyticsEnabledSnapshot()
    }

    override fun extraKnownKeys(): List<ExtraKnownKey> {
        return emptyList()
    }

    override fun provideExtrasForEvent(
        currentExtras: Map<ExtraKnownKey, String>,
        eventLevel: EventLevel
    ): Map<ExtraKnownKey, String> {
        return emptyMap()
    }

    override fun shouldDropWrappingException(module: String, type: String, value: String): Boolean {
        return false
    }

    private fun provideUser(): Flow<CrashLoggingUser?> = flowOf(null)

    companion object {
        private const val DEBUG_RELEASE_NAME = "debug"
    }
}
