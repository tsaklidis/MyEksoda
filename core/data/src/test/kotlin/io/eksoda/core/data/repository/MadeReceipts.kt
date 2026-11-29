package io.eksoda.core.data.repository

import io.eksoda.core.data.imports.Fixtures
import io.eksoda.core.data.imports.ImportHarness
import io.eksoda.engine.canonical.Branch
import io.eksoda.engine.canonical.CanonicalReceipt
import io.eksoda.engine.canonical.Identity
import io.eksoda.engine.canonical.Line
import io.eksoda.engine.mydata.DocumentKind
import io.eksoda.engine.validation.ValidationIssue
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId

/**
 * Receipts made for a test, each a receipt of its own: copies of MYMARKET's parsed receipt,
 * issued at the instant asked, with the total, kind, merchant, branch and lines asked, stored
 * through the real Persister in the household's zone (Athens), as an import would store them.
 */
internal class MadeReceipts private constructor(
    private val app: ImportHarness,
    private val base: CanonicalReceipt,
) {
    private var made = 0

    /**
     * Stores one receipt issued at [at] (an ISO instant, "2026-03-28T22:00:00Z") and returns its
     * id. Without [lines] it has none (a receipt read without its lines); [warning] stores one
     * validation warning; [vat] and [name] make it another merchant's.
     */
    @Suppress("LongParameterList")
    suspend fun store(
        at: String,
        total: String = "10.00",
        kind: DocumentKind = DocumentKind.SALE,
        vat: String = base.issuer.vatNumber,
        name: String = base.issuer.legalName,
        branch: String? = null,
        lines: List<String> = emptyList(),
        cancelled: Boolean = false,
        warning: Boolean = false,
    ): String {
        val issuedAt = Instant.parse(at).atZone(ZONE).toOffsetDateTime()
        val number = made++
        val receipt = base.copy(
            identity = Identity(
                mark = "49${number.toString().padStart(BASE_MARK_DIGITS, '0')}",
                cancellationMark = if (cancelled) "40000000000$number" else null,
            ),
            issuer = base.issuer.copy(vatNumber = vat, legalName = name),
            branch = branch?.let { Branch(number = it) },
            document = base.document.copy(
                kind = kind,
                issuedAt = issuedAt,
                issuedDate = issuedAt.toLocalDate(),
            ),
            totals = base.totals.copy(gross = BigDecimal(total)),
            lines = lines.mapIndexed { index, description ->
                Line(lineNumber = index + 1, description = description, gross = BigDecimal(total))
            },
        )
        val issues = if (warning) listOf(ValidationIssue("total_mismatch", "test")) else emptyList()
        return app.coordinator.write { app.persister.persist(receipt, issues, ZONE) }.receiptId
    }

    companion object {
        val ZONE: ZoneId = ZoneId.of("Europe/Athens")
        private const val BASE_MARK_DIGITS = 13

        /** Reads MYMARKET once (served by the harness) as the base of every receipt made. */
        suspend fun of(app: ImportHarness): MadeReceipts {
            app.fetcher.serve(ImportHarness.MYMARKET)
            val parsed = app.engine.read(app.engine.resolve(Fixtures.url(ImportHarness.MYMARKET)))
            return MadeReceipts(app, parsed.receipt)
        }
    }
}
