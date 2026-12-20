package com.kaisarnajar.tapster.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RunDao {
    @Insert suspend fun insertRun(run: RunEntity): Long
    @Update suspend fun updateRun(run: RunEntity)
    @Insert suspend fun insertStep(step: StepEntity): Long

    @Query("SELECT * FROM runs WHERE id = :id") suspend fun run(id: Long): RunEntity?
    @Query("SELECT * FROM runs WHERE id = :id") fun observeRun(id: Long): Flow<RunEntity?>
    @Query("SELECT * FROM runs ORDER BY startedAt DESC LIMIT :limit") fun recentRuns(limit: Int = 200): Flow<List<RunEntity>>
    @Query("SELECT * FROM steps WHERE runId = :runId ORDER BY number, id") fun steps(runId: Long): Flow<List<StepEntity>>
    @Query("SELECT * FROM steps WHERE runId = :runId ORDER BY number, id") suspend fun stepsOnce(runId: Long): List<StepEntity>

    @Query("SELECT * FROM runs WHERE evalBatch = :batch ORDER BY startedAt") fun evalRuns(batch: String): Flow<List<RunEntity>>
    @Query("SELECT * FROM runs WHERE evalBatch = :batch ORDER BY startedAt") suspend fun evalRunsOnce(batch: String): List<RunEntity>
    @Query("SELECT DISTINCT evalBatch FROM runs WHERE evalBatch IS NOT NULL ORDER BY startedAt DESC") fun evalBatches(): Flow<List<String>>

    @Query("UPDATE runs SET evalId = :evalId, evalBatch = :batch, evalPassed = :passed, evalNote = :note WHERE id = :runId")
    suspend fun markEval(runId: Long, evalId: String, batch: String, passed: Boolean?, note: String?)

    @Query("DELETE FROM runs WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM runs") suspend fun deleteAll()
}
