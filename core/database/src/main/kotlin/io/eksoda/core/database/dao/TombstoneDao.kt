package io.eksoda.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import io.eksoda.core.database.entity.TombstoneEntity

@Dao
interface TombstoneDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(tombstone: TombstoneEntity)

    /**
     * When an [entity] row stored under one of [naturalKeys] (`SyncSchema.naturalKeys`) was last
     * deleted, on this phone or another, or null.
     */
    @Query(
        """SELECT MAX(deleted_at) FROM tombstone
           WHERE entity = :entity AND natural_key IN (:naturalKeys)""",
    )
    suspend fun latestDeletion(entity: String, naturalKeys: List<String>): Long?
}
