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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock

/**
 * Phones sync when their [SyncSchema.SHAPE] is equal, not their database version, so it must
 * change whenever what is synced does. Each synced table of today's schema must equal the same
 * table in the exported schema numbered SHAPE (core/database/schemas), local columns left out:
 * its columns (name, type, NOT NULL, default), primary key, unique indices and foreign keys. A
 * change to any of them without raising SHAPE fails here. (The merge rules in `TableSpec` are
 * code, not schema: changing them also means raising SHAPE.)
 */
@RunWith(AndroidJUnit4::class)
class SyncShapeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val database = Room.inMemoryDatabaseBuilder(context, EksodaDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    @After
    fun tearDown() = database.close()

    @Test
    fun `what is synced is still the shape of its schema version`() {
        val current = schema(database.openHelper.readableDatabase.version)
        val shape = schema(SyncSchema.SHAPE)
        for (table in SyncSchema.TABLES.map { it.name } + SyncSchema.TOMBSTONE) {
            val local = SyncSchema.TABLES.firstOrNull { it.name == table }?.localColumns.orEmpty()
            assertThat(synced(current.getValue(table), local), name = table)
                .isEqualTo(synced(shape.getValue(table), local))
        }
    }

    @Test
    fun `a change to a synced table's keys is a change of shape`() {
        val receipt = schema(SyncSchema.SHAPE).getValue(SyncSchema.RECEIPT)
        val indices = receipt.getValue("indices").jsonArray
        val markKey = indices.single {
            it.jsonObject["columnNames"]?.jsonArray?.map { name -> name.jsonPrimitive.content } ==
                listOf("mark")
        }
        // Without the unique MARK key, phones would no longer find the same receipt by it.
        val withoutMarkKey = JsonObject(receipt + ("indices" to JsonArray(indices - markKey)))
        assertThat(synced(withoutMarkKey, emptySet()) == synced(receipt, emptySet()))
            .isEqualTo(false)
    }

    @Test
    fun `a phone sends the version of what is synced, not of its database`() {
        val db = database.openHelper.writableDatabase
        assertThat(SnapshotStore.read(db).schema).isEqualTo(SyncSchema.SHAPE)
        val merger = SyncMerger(database, WriteCoordinator(database), Clock.systemUTC())
        assertThat(merger.schema).isEqualTo(SyncSchema.SHAPE)
    }

    /** What sync depends on in a table's exported entity, without its [local] columns. */
    private fun synced(entity: JsonObject, local: Set<String>): Map<String, Any> {
        fun columns(element: JsonElement?): List<String> =
            element?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        val fields = entity.getValue("fields").jsonArray.map { it.jsonObject }
            .filterNot { it.text("columnName") in local }
            .map { field ->
                listOf(
                    field.text("columnName"),
                    field.text("affinity"),
                    // Room leaves the keys out of a nullable column and one without a default.
                    field["notNull"]?.jsonPrimitive?.booleanOrNull ?: false,
                    field["defaultValue"]?.jsonPrimitive?.content,
                )
            }
            .toSet()
        val uniques = entity["indices"]?.jsonArray.orEmpty().map { it.jsonObject }
            .filter { it["unique"]?.jsonPrimitive?.booleanOrNull == true }
            .map { columns(it["columnNames"]) }
            .filterNot { key -> key.any { it in local } }
            .toSet()
        val foreignKeys = entity["foreignKeys"]?.jsonArray.orEmpty().map { it.jsonObject }
            .map { key ->
                listOf(
                    key.text("table"),
                    columns(key["columns"]),
                    columns(key["referencedColumns"]),
                    key.text("onDelete"),
                    key.text("onUpdate"),
                )
            }
            .toSet()
        val primaryKey = columns(entity["primaryKey"]?.jsonObject?.get("columnNames"))
        return mapOf(
            "fields" to fields,
            "primaryKey" to primaryKey,
            "uniques" to uniques,
            "foreignKeys" to foreignKeys,
        )
    }

    /** Each table's entity in the exported schema numbered [version]. */
    private fun schema(version: Int): Map<String, JsonObject> {
        val path = "${EksodaDatabase::class.java.name}/$version.json"
        val text = context.assets.open(path).bufferedReader().use { it.readText() }
        val entities = Json.parseToJsonElement(text).jsonObject.getValue("database")
            .jsonObject.getValue("entities").jsonArray
        return entities.map { it.jsonObject }.associateBy { checkNotNull(it.text("tableName")) }
    }

    private fun JsonObject.text(key: String): String? = get(key)?.jsonPrimitive?.content
}
