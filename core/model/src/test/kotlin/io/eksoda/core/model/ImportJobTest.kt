package io.eksoda.core.model

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import java.time.Instant

class ImportJobTest {
    private fun job(status: ImportStatus, errorCode: String?) = ImportJob(
        id = "job",
        status = status,
        outcome = null,
        providerCode = "impact",
        sourceHost = "receipts.example.gr",
        createdAt = Instant.EPOCH,
        finishedAt = null,
        receiptId = null,
        errorCode = errorCode,
        nextAttemptAt = Instant.EPOCH,
        merchantName = null,
        total = null,
    )

    @Test
    fun `only a pending job whose last attempt failed is waiting`() {
        val waiting = mapOf(
            job(ImportStatus.PENDING, "receipt_not_found") to true,
            // A first attempt, running or waiting for a connection.
            job(ImportStatus.PENDING, null) to false,
            job(ImportStatus.FAILED, "provider_refused") to false,
            job(ImportStatus.COMPLETED, null) to false,
        )
        for ((job, expected) in waiting) {
            assertThat(job.waiting, name = "${job.status} ${job.errorCode}").isEqualTo(expected)
        }
    }

    @Test
    fun `no counts are zero`() {
        assertThat(ImportCounts()).isEqualTo(ImportCounts(importing = 0, waiting = 0))
    }
}
