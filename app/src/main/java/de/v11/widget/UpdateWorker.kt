package de.v11.widget

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val anzeige = withContext(Dispatchers.IO) { Daten.holen(applicationContext) }
        V11Widget.zeichnen(applicationContext, anzeige)
        if (Vermoegen.aktiv(applicationContext)) {
            try {
                val v = withContext(Dispatchers.IO) { Vermoegen.holen(applicationContext) }
                VermoegenWidget.zeichnen(applicationContext, v)
                V11Widget.zeichnen(applicationContext, anzeige)   // grosse Fassung zeigt das Vermoegen mit
            } catch (e: Exception) {
                Daten.fehlerMerken(applicationContext, e)
            }
        }
        return Result.success()
    }
}

object Planer {
    private const val REGELMAESSIG = "v11_widget_regelmaessig"
    private const val SOFORT = "v11_widget_sofort"

    private val netz = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Alle 15 Minuten (kuerzer erlaubt Android fuer Hintergrundarbeit nicht). */
    fun regelmaessig(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<UpdateWorker>(15, TimeUnit.MINUTES).setConstraints(netz).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(REGELMAESSIG, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun sofort(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<UpdateWorker>().setConstraints(netz).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(SOFORT, ExistingWorkPolicy.REPLACE, req)
    }

    fun stoppen(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork(REGELMAESSIG)
    }
}
