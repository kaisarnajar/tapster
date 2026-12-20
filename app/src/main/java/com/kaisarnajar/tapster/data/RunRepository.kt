package com.kaisarnajar.tapster.data

import com.kaisarnajar.tapster.agent.RunRecorder
import com.kaisarnajar.tapster.agent.RunResult
import com.kaisarnajar.tapster.agent.StepRecord
import com.kaisarnajar.tapster.data.db.RunDao
import com.kaisarnajar.tapster.data.db.RunEntity
import com.kaisarnajar.tapster.data.db.StepEntity
import javax.inject.Inject
import javax.inject.Singleton

/** Every run and every step goes to the database as it happens, for History and replay. */
@Singleton
class RunRepository @Inject constructor(private val dao: RunDao) : RunRecorder {

    override suspend fun start(task: String, provider: String): Long =
        dao.insertRun(RunEntity(task = task, provider = provider, startedAt = System.currentTimeMillis()))

    override suspend fun step(runId: Long, record: StepRecord) {
        dao.insertStep(
            StepEntity(
                runId = runId,
                number = record.number,
                at = System.currentTimeMillis(),
                packageName = record.packageName,
                screenText = record.screenText,
                usedScreenshot = record.usedScreenshot,
                prompt = record.prompt,
                modelReply = record.modelReply,
                thought = record.thought,
                action = record.action,
                gate = record.gate,
                result = record.result,
                ok = record.ok,
                screenChanged = record.screenChanged,
                inputTokens = record.usage.inputTokens,
                outputTokens = record.usage.outputTokens,
                costUsd = record.costUsd,
                latencyMs = record.latencyMs,
                elementBounds = record.elementBounds
            )
        )
        dao.run(runId)?.let { dao.updateRun(it.copy(steps = record.number)) }
    }

    override suspend fun finish(runId: Long, result: RunResult) {
        val run = dao.run(runId) ?: return
        dao.updateRun(
            run.copy(
                finishedAt = System.currentTimeMillis(),
                status = result.status.name,
                summary = result.summary,
                steps = result.steps,
                inputTokens = result.usage.inputTokens,
                outputTokens = result.usage.outputTokens,
                costUsd = result.costUsd,
                durationMs = result.durationMs
            )
        )
    }

    fun recent() = dao.recentRuns()
    fun observe(id: Long) = dao.observeRun(id)
    fun steps(id: Long) = dao.steps(id)
    suspend fun delete(id: Long) = dao.delete(id)
    suspend fun deleteAll() = dao.deleteAll()
}
