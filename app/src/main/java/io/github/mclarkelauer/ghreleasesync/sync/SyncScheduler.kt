package io.github.mclarkelauer.ghreleasesync.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.mclarkelauer.ghreleasesync.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Schedules background release checks and runs one on demand. */
@Singleton
class SyncScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsStore: SettingsStore,
) {
    private val workManager: WorkManager get() = WorkManager.getInstance(context)

    /**
     * Keeps the periodic check in step with the interval setting for as long as [scope] lives.
     * Called once from the Application.
     */
    fun start(scope: CoroutineScope) {
        settingsStore.settings
            .map { it.checkIntervalHours }
            .distinctUntilChanged()
            .onEach { schedulePeriodic(it) }
            .launchIn(scope)
    }

    /** (Re)schedules the periodic check. UPDATE keeps the existing schedule when nothing changed. */
    fun schedulePeriodic(intervalHours: Long) {
        val request = PeriodicWorkRequestBuilder<ReleaseCheckWorker>(intervalHours.coerceAtLeast(1L), TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /**
     * Checks all repos now. A check already queued or running is kept, not started twice.
     * No network constraint, so an offline check ends at once instead of waiting unseen.
     */
    fun checkNow() {
        val request = OneTimeWorkRequestBuilder<ReleaseCheckWorker>()
            .setInputData(workDataOf(ReleaseCheckWorker.KEY_MANUAL to true))
            .build()
        workManager.enqueueUniqueWork(ONE_TIME_WORK, ExistingWorkPolicy.KEEP, request)
    }

    /** True while a "Check now" is queued or running, or a periodic check is running. */
    // A getter, not a field: WorkManager must not be touched while Hilt is still injecting the Application.
    val checkRunning: Flow<Boolean> get() = combine(
        workManager.getWorkInfosForUniqueWorkFlow(ONE_TIME_WORK)
            .map { infos -> infos.any { !it.state.isFinished } },
        workManager.getWorkInfosForUniqueWorkFlow(PERIODIC_WORK)
            .map { infos -> infos.any { it.state == WorkInfo.State.RUNNING } },
    ) { manual, periodic -> manual || periodic }.distinctUntilChanged()

    private companion object {
        const val PERIODIC_WORK = "release-check"
        const val ONE_TIME_WORK = "release-check-now"
        const val BACKOFF_MINUTES = 15L
    }
}
