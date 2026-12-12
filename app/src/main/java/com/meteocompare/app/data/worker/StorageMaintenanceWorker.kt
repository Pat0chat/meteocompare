package com.meteocompare.app.data.worker

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.meteocompare.app.BuildConfig
import com.meteocompare.app.data.storage.StorageMaintenance
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

internal object StorageMaintenanceScheduler {
    private const val DAILY = "meteocompare_storage_daily"
    private const val AFTER_DELETE = "meteocompare_storage_after_delete"
    private const val COMPACT = "meteocompare_storage_compact"
    internal const val COMPACT_ONLY = "compact_only"

    fun schedule(context: Context) {
        if (BuildConfig.BUILD_TYPE == "benchmark") return
        val work = WorkManager.getInstance(context)
        // First pass after startup has settled; subsequent passes are daily, even offline.
        work.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<StorageMaintenanceWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(10, TimeUnit.MINUTES).build())
        work.enqueueUniquePeriodicWork(COMPACT, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<StorageMaintenanceWorker>(7, TimeUnit.DAYS)
                .setInitialDelay(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresCharging(true).setRequiresDeviceIdle(true).build())
                .setInputData(workDataOf(COMPACT_ONLY to true)).build())
    }

    fun requestSoon(context: Context) {
        if (BuildConfig.BUILD_TYPE == "benchmark") return
        WorkManager.getInstance(context).enqueueUniqueWork(AFTER_DELETE, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<StorageMaintenanceWorker>().setInitialDelay(15, TimeUnit.SECONDS).build())
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface StorageMaintenanceEntryPoint {
    fun storageMaintenance(): StorageMaintenance
}

internal class StorageMaintenanceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val maintenance = EntryPointAccessors.fromApplication(applicationContext, StorageMaintenanceEntryPoint::class.java).storageMaintenance()
        if (inputData.getBoolean(StorageMaintenanceScheduler.COMPACT_ONLY, false)) maintenance.compactIfWorthwhile()
        else maintenance.prune()
        Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w("MeteoCompare/Storage", "Local maintenance failed; will retry", error)
        Result.retry()
    }
}
