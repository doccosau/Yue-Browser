package vn.tp.yue.ai

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.PersistableBundle

/**
 * Background JobService that runs ChatGPT-style scheduled AI tasks safely outside the
 * ~10s `BroadcastReceiver.goAsync()` window. Zero foreground-service permissions required.
 */
class YueScheduledTaskJob : JobService() {

    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val id = params.extras.getLong(EXTRA_TASK_ID, -1L)
        if (id <= 0L) return false
        worker = Thread {
            try {
                YueReminders.executeScheduledAiTask(applicationContext, id, forceRun = true)
            } finally {
                jobFinished(params, false)
            }
        }.apply {
            name = "yue-scheduled-task-$id"
            start()
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt()
        return true
    }

    companion object {
        const val JOB_ID_BASE = 0x5B0000
        const val EXTRA_TASK_ID = "task_id"

        fun extrasFor(taskId: Long): PersistableBundle = PersistableBundle().apply {
            putLong(EXTRA_TASK_ID, taskId)
        }
    }
}
