package io.eksoda.engine.sync

import assertk.assertThat
import assertk.assertions.containsExactly
import io.eksoda.engine.sync.SyncRows.budget
import io.eksoda.engine.sync.SyncRows.item
import io.eksoda.engine.sync.SyncRows.mapping
import io.eksoda.engine.sync.SyncRows.merchant
import io.eksoda.engine.sync.SyncRows.product
import io.eksoda.engine.sync.SyncRows.receipt
import io.eksoda.engine.sync.SyncRows.snapshot
import io.eksoda.engine.sync.SyncRows.tombstone
import org.junit.jupiter.api.Test

/** Referential liveness during sync merge, including SQLite-style cascade and restrict behavior. */
class SyncMergeLivenessTest {
    @Test
    fun `a live receipt item keeps its deleted product and the product's cascade children`() {
        val local = snapshot(
            "merchant" to listOf(merchant("m1")),
            "product" to listOf(product("p1", "Milk")),
            "merchant_product_mapping" to listOf(mapping("map1", "m1", "code:1", "p1")),
            "receipt" to listOf(receipt("r1", mark = "1")),
            "receipt_item" to listOf(item("i1", receipt = "r1", line = 1, product = "p1")),
        )
        val remote = snapshot("tombstone" to listOf(tombstone("product", "p1", deletedAt = 2)))

        val merged = SyncMerge.merge(local, remote)

        // RESTRICT from the surviving receipt item resurrects the product. On the next
        // liveness pass its CASCADE mapping is alive again too.
        assertThat(merged.ids("product")).containsExactly("p1")
        assertThat(merged.ids("receipt_item")).containsExactly("i1")
        assertThat(merged.ids("merchant_product_mapping")).containsExactly("map1")
    }

    @Test
    fun `a deleted receipt cascades to its items`() {
        val local = snapshot(
            "merchant" to listOf(merchant("m1")),
            "receipt" to listOf(receipt("r1", mark = "1")),
            "receipt_item" to listOf(item("i1", receipt = "r1", line = 1)),
        )
        val remote = snapshot("tombstone" to listOf(tombstone("receipt", "r1", deletedAt = 2)))

        val merged = SyncMerge.merge(local, remote)

        assertThat(merged.ids("receipt")).containsExactly()
        assertThat(merged.ids("receipt_item")).containsExactly()
    }

    @Test
    fun `a cascade child with a missing parent is discarded`() {
        val local = snapshot(
            "budget" to listOf(budget("orphan", category = "missing-category", amount = 1_000)),
        )

        val merged = SyncMerge.merge(local, snapshot())

        assertThat(merged.ids("budget")).containsExactly()
    }
}
