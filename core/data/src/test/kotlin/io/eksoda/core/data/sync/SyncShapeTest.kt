package io.eksoda.core.data.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.data.db.WriteCoordinator
import io.eksoda.core.database.EksodaDatabase
import io.eksoda.engine.sync.SyncSchema
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock

/**
 * Phones sync when their [SyncSchema.SHAPE] is equal, not their database version, so it must
 * change whenever what is synced does. The synced columns of today's database, local ones left
 * out, are those of the exported schema numbered SHAPE (core/database/schemas): a synced column
 * added, removed or changed without raising SHAPE fails here.
 */
@RunWith(AndroidJUnit4::class)
class SyncShapeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val database = Room.inMemoryDatabaseBuilder(context, EksodaDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    @After
    fun tearDown() = database.close()

    /** A column as both sides describe it: name, type, NOT NULL. */
    private data class Column(val name: String, val type: String, val notNull: Boolean)

    @Test
    fun `what is synced is still the shape of its schema version`() {
        val exported = exportedColumns()
        for (table in SyncSchema.TABLES.map { it.name } + SyncSchema.TOMBSTONE) {
            val local = SyncSchema.TABLES.firstOrNull { it.name == table }?.localColumns.orEmpty()
            assertThat(current(table).filterNot { it.name in local }.toSet(), name = table)
                .isEqualTo(exported.getValue(table).filterNot { it.name in local }.toSet())
        }
    }

    @Test
    fun `a phone sends the version of what is synced, not of its database`() {
        val db = database.openHelper.writableDatabase
        assertThat(SnapshotStore.read(db).schema).isEqualTo(SyncSchema.SHAPE)
        val merger = SyncMerger(database, WriteCoordinator(database), Clock.systemUTC())
        assertThat(merger.schema).isEqualTo(SyncSchema.SHAPE)
    }

    private fun current(table: String): Set<Column> =
        database.openHelper.readableDatabase.query("PRAGMA table_info(`$table`)").use { cursor ->
            buildSet {
                while (cursor.moveToNext()) {
                    add(
                        Column(
                            name = cursor.getString(cursor.getColumnIndexOrThrow("name")),
                            type = cursor.getString(cursor.getColumnIndexOrThrow("type")),
                            notNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull")) != 0,
                        ),
                    )
                }
            }
        }

    /** The columns of each table in the exported schema numbered [SyncSchema.SHAPE]. */
    private fun exportedColumns(): Map<String, Set<Column>> {
        val path = "${EksodaDatabase::class.java.name}/${SyncSchema.SHAPE}.json"
        val schema = context.assets.open(path).bufferedReader().use { it.readText() }
        val entities = Json.parseToJsonElement(schema).jsonObject.getValue("database")
            .jsonObject.getValue("entities").jsonArray
        return entities.associate { entity ->
            val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
            table to entity.jsonObject.getValue("fields").jsonArray.map { field ->
                val column = field.jsonObject
                Column(
                    name = column.getValue("columnName").jsonPrimitive.content,
                    type = column.getValue("affinity").jsonPrimitive.content,
                    // Room leaves the key out of a nullable column.
                    notNull = column["notNull"]?.jsonPrimitive?.boolean ?: false,
                )
            }.toSet()
        }
    }
}
