package io.eksoda.feature.scan.imports

import android.content.Context
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.core.model.ImportJob
import io.eksoda.core.model.ImportRemedy
import io.eksoda.core.model.ImportStatus
import io.eksoda.feature.scan.R
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import io.eksoda.core.ui.R as UiR

// In Greek, the longer labels, on a Poco X5 Pro's screen (1080 px at 440 dpi), where a long
// label once put every action of a failed import on a line of its own. Native graphics measure
// text with real fonts (the legacy mode makes every label about as narrow as nothing).
@Config(qualifiers = "el-w393dp-h873dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(AndroidJUnit4::class)
class ImportListScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val events = mutableListOf<ImportListEvent>()

    @Test
    fun aFailedImportsActionsShareALineInsteadOfOnePerLine() {
        show(failed(ImportRemedy.SCAN_RIGHT_LINK))

        val scanAgain = top(R.string.imports_scan_again)
        assertThat(top(R.string.imports_open)).isEqualTo(scanAgain)
        // The day once also stood at the row's end, narrowing the actions: now only "Failed: …".
        assertThat(rule.onAllNodesWithText("1970", substring = true).fetchSemanticsNodes())
            .hasSize(1)
    }

    @Test
    fun theReceiptPageOpensOnlyAfterTheUserConfirms() {
        show(failed(ImportRemedy.RETRY))

        rule.onNodeWithText(context.getString(R.string.imports_open)).performClick()
        assertThat(events).containsExactly()
        rule.onNodeWithText(context.getString(UiR.string.receipt_link_open)).performClick()

        assertThat(events).containsExactly(ImportListEvent.OpenLink("failed"))
    }

    private fun top(label: Int) =
        rule.onNodeWithText(context.getString(label)).getUnclippedBoundsInRoot().top

    private fun show(job: ImportJob) {
        rule.setContent {
            EksodaTheme {
                ImportListScreen(
                    filter = ImportFilter.ALL,
                    // A StateFlow: its cached PagingData shows at once, without a collection.
                    items = MutableStateFlow(PagingData.from(listOf(job)))
                        .collectAsLazyPagingItems(),
                    onEvent = { events += it },
                    onBack = {},
                    onReceiptClick = {},
                )
            }
        }
    }

    private fun failed(remedy: ImportRemedy) = ImportJob(
        id = "failed",
        status = ImportStatus.FAILED,
        outcome = null,
        providerCode = "impact",
        sourceHost = "receipts.example.gr",
        createdAt = Instant.EPOCH,
        finishedAt = Instant.EPOCH,
        receiptId = null,
        errorCode = "delivery_note",
        nextAttemptAt = null,
        merchantName = null,
        total = null,
        remedy = remedy,
    )
}
