package fr.dansmonchat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.PersistableBundle
import fr.dansmonchat.data.BATCH_REQUEST_GAP_MILLIS
import fr.dansmonchat.data.OfflineSchedule
import fr.dansmonchat.model.OfflinePhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal class AndroidOfflineSchedule(private val context: Context) : OfflineSchedule {
    private val jobs = context.getSystemService(JobScheduler::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    override fun schedule(id: Long, allowMetered: Boolean): Boolean {
        val network = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .apply { if (!allowMetered) addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }
            .build()
        val extras = PersistableBundle().apply {
            putLong(BATCH_ID, id)
            putBoolean(METERED, allowMetered)
        }
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, OfflineTransferJob::class.java))
            .setUserInitiated(true)
            .setRequiredNetwork(network)
            .setBackoffCriteria(BATCH_REQUEST_GAP_MILLIS, JobInfo.BACKOFF_POLICY_LINEAR)
            .setExtras(extras)
            .build()
        return try {
            jobs.schedule(job) == JobScheduler.RESULT_SUCCESS
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    override fun scheduled(): Long? = jobs.getPendingJob(JOB_ID)?.extras?.getLong(BATCH_ID)

    override fun cancel() = jobs.cancel(JOB_ID)

    override fun initialPhase(allowMetered: Boolean): OfflinePhase {
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        return when {
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true -> OfflinePhase.WaitingNetwork
            !allowMetered && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> OfflinePhase.Metered
            else -> OfflinePhase.Queued
        }
    }
}

class OfflineTransferJob : JobService() {
    private class Transfer(val params: JobParameters) {
        val network = MutableStateFlow<Network?>(params.network)
        var phaseOnStop = OfflinePhase.Interrupted
        lateinit var work: Job
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var current: Transfer? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val application = application as ReaderApplication
        val transfer = Transfer(params)
        current = transfer
        setNotification(params, JOB_ID, notification(), JOB_END_NOTIFICATION_POLICY_REMOVE)
        transfer.work = scope.launch(start = CoroutineStart.LAZY) {
            var reschedule = false
            try {
                reschedule = application.prepareOffline(
                    params.extras.getLong(BATCH_ID),
                    transfer.network,
                    params.extras.getBoolean(METERED),
                ) { transfer.phaseOnStop }
            } finally {
                if (current === transfer) {
                    current = null
                    jobFinished(params, reschedule)
                }
            }
        }
        transfer.work.start()
        return true
    }

    override fun onNetworkChanged(params: JobParameters) {
        current?.takeIf { it.params.jobId == params.jobId }?.network?.value = params.network
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val transfer = current?.takeIf { it.params.jobId == params.jobId } ?: return false
        current = null
        val restrictedNetwork = params.stopReason == JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY
        if (restrictedNetwork) {
            transfer.phaseOnStop = AndroidOfflineSchedule(this).initialPhase(params.extras.getBoolean(METERED))
                .takeUnless { it == OfflinePhase.Queued } ?: OfflinePhase.WaitingNetwork
        }
        transfer.work.cancel()
        return restrictedNetwork
    }

    override fun onDestroy() {
        current = null
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.offline_notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.offline_notification_channel))
            .setSmallIcon(R.drawable.ic_reader_mark)
            .setContentIntent(open)
            .setProgress(0, 0, true)
            .setOngoing(true)
            .build()
    }
}

private const val JOB_ID = 301
private const val CHANNEL_ID = "offline_download"
private const val BATCH_ID = "batch_id"
private const val METERED = "allow_metered"
