package com.vixhub.ms

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkInfo
import androidx.lifecycle.LiveData
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.util.UUID

object AgentTeamWorkManager {
    private const val KEY_PROJECT = "agent_project"
    private const val KEY_TASK = "agent_task"

    private fun uniqueName(project: String): String =
        "vixhub_agent_" + project.replace(Regex("[^A-Za-z0-9_]"), "_").take(48) +
            "_" + project.hashCode().toString(16)

    fun enqueue(context: Context, project: String, task: String): UUID {
        require(project.isNotBlank()) { "Сначала выбери проект." }
        require(task.isNotBlank()) { "Опиши задачу для команды." }
        require(task.toByteArray(Charsets.UTF_8).size <= 8 * 1024) { "Задача слишком длинная. Максимум 8 КБ в UTF-8." }

        val request = OneTimeWorkRequestBuilder<AgentTeamWorker>()
            .setInputData(workDataOf(KEY_PROJECT to project, KEY_TASK to task))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .addTag("vixhub-agent-team")
            .build()

        AgentTeamCheckpointStore.clear(context.applicationContext.filesDir, project)
        AgentTeamRunner.markQueued(project, task, request.id.toString(), context.applicationContext.filesDir)
        try {
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(uniqueName(project), ExistingWorkPolicy.REPLACE, request)
        } catch (error: Throwable) {
            AgentTeamRunner.failQueued(
                project,
                request.id.toString(),
                error.message ?: "Не удалось поставить задачу в очередь.",
                context.applicationContext.filesDir
            )
            throw error
        }
        return request.id
    }

    fun cancel(context: Context, project: String) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(uniqueName(project))
        AgentTeamRunner.stop(project)
        AgentTeamCheckpointStore.clear(context.applicationContext.filesDir, project)
    }

    fun observe(context: Context, project: String): LiveData<List<WorkInfo>> =
        WorkManager.getInstance(context.applicationContext).getWorkInfosForUniqueWorkLiveData(uniqueName(project))

    internal fun projectKey() = KEY_PROJECT
    internal fun taskKey() = KEY_TASK
}

class AgentTeamWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val project = inputData.getString(AgentTeamWorkManager.projectKey()).orEmpty()
        val task = inputData.getString(AgentTeamWorkManager.taskKey()).orEmpty()
        if (project.isBlank() || task.isBlank()) {
            return Result.failure(workDataOf("error" to "Не удалось восстановить параметры задачи."))
        }

        var activeRunId = ""
        return try {
            setForeground(createForegroundInfo(project))
            val prefs = applicationContext.getSharedPreferences("vixhub", Context.MODE_PRIVATE)
            val profiles = AgentTeamStore.load(prefs, project)
            val fileStore = ProjectFileStore(applicationContext.filesDir)
            val provider = prefs.getString("provider", "OpenAI-compatible") ?: "OpenAI-compatible"
            val endpoint = prefs.getString("endpoint", "") ?: ""
            val model = prefs.getString("model", "") ?: ""
            val apiKey = SecretStore(prefs).read()
            val checkpoint = AgentTeamCheckpointStore.load(applicationContext.filesDir, project, task, id.toString())

            val runId = AgentTeamRunner.start(
                prefs, project, fileStore, task, profiles,
                provider, endpoint, model, apiKey,
                checkpointRoot = applicationContext.filesDir,
                resumeCheckpoint = checkpoint,
                workId = id.toString()
            )
            activeRunId = runId
            if (runId.isBlank()) {
                return Result.failure(workDataOf("error" to "Не удалось создать задачу агента."))
            }

            val completed = withTimeout(6 * 60 * 60 * 1000L) {
                AgentTeamRunner.states.first { states ->
                    states[project]?.let { it.runId == runId && !it.running } == true
                }[project]!!
            }
            if (completed.error.isNotBlank()) {
                val message = completed.error.take(1000)
                val retryable = listOf(
                    "SocketTimeoutException", "SocketException", "IOException",
                    "timeout", "timed out", "UnknownHostException",
                    "ConnectException", "connection abort", "software caused",
                    "connection reset", "connection shutdown", "HTTP 408",
                    "HTTP 425", "HTTP 429", "HTTP 5"
                ).any { message.contains(it, ignoreCase = true) } ||
                    completed.error.contains("java.io.IOException", ignoreCase = true) ||
                    completed.error.contains("java.net.SocketException", ignoreCase = true)
                if (retryable) Result.retry() else Result.failure(workDataOf("error" to message))
            } else {
                AgentTeamCheckpointStore.clear(applicationContext.filesDir, project)
                Result.success()
            }
        } catch (timeout: TimeoutCancellationException) {
            AgentTeamRunner.stop(project, activeRunId.ifBlank { id.toString() })
            Result.retry()
        } catch (cancelled: CancellationException) {
            AgentTeamRunner.stop(project, activeRunId.ifBlank { id.toString() })
            throw cancelled
        } catch (error: Throwable) {
            val message = error.message ?: error::class.java.simpleName
            if (activeRunId.isBlank()) AgentTeamRunner.failQueued(project, id.toString(), message, applicationContext.filesDir)
            else AgentTeamRunner.failRun(project, activeRunId, message, applicationContext.filesDir, id.toString())
            Result.failure(workDataOf("error" to (error.message ?: "Неизвестная ошибка").take(1000)))
        }
    }

    private fun createForegroundInfo(project: String): ForegroundInfo {
        val channelId = "vixhub_agent_tasks"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    "Задачи AI-агентов",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Показывает ход фоновой работы команды VixHub."
                    setShowBadge(false)
                }
            )
        }

        val notification: Notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("VixHub · команда агентов")
            .setContentText("Работа над проектом: $project")
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val notificationId = 42017 + (project.hashCode() and 0x3FFFFFFF)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }
}
