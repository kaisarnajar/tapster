package com.kaisarnajar.tapster.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** One task you gave Tapster, start to finish. */
@Entity(tableName = "runs", indices = [Index("startedAt"), Index("evalBatch")])
data class RunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val task: String,
    val provider: String,
    val startedAt: Long,
    val finishedAt: Long? = null,
    /** A [com.kaisarnajar.tapster.agent.RunStatus] name, or RUNNING. */
    val status: String = "RUNNING",
    val summary: String? = null,
    val steps: Int = 0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val costUsd: Double = 0.0,
    val durationMs: Long = 0,
    /** Set when the run was part of an eval batch. */
    val evalId: String? = null,
    val evalBatch: String? = null,
    /** The eval's own check, which may disagree with the agent's "done". */
    val evalPassed: Boolean? = null,
    val evalNote: String? = null
)

/** One step of a run: what the agent saw, what it chose and what happened. */
@Entity(
    tableName = "steps",
    foreignKeys = [ForeignKey(entity = RunEntity::class, parentColumns = ["id"], childColumns = ["runId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("runId")]
)
data class StepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: Long,
    val number: Int,
    val at: Long,
    val packageName: String?,
    val screenText: String,
    val usedScreenshot: Boolean,
    val prompt: String,
    val modelReply: String,
    val thought: String,
    val action: String,
    val gate: String,
    val result: String,
    val ok: Boolean,
    val screenChanged: Boolean,
    val inputTokens: Long,
    val outputTokens: Long,
    val costUsd: Double,
    val latencyMs: Long,
    val elementBounds: String?
)
