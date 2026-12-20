package com.kaisarnajar.tapster.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(entities = [RunEntity::class, StepEntity::class], version = 1, exportSchema = true)
abstract class TapsterDatabase : RoomDatabase() {
    abstract fun runDao(): RunDao
}
