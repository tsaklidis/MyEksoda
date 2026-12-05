package io.eksoda.feature.settings

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isCloseTo
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.core.model.Household
import io.eksoda.core.ui.text.AppLanguage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun theHouseholdLabelsLineUpWithTheSyncRow() {
        show()
        val sync = labelLeft(R.string.settings_sync)

        listOf(
            R.string.settings_household_name,
            R.string.settings_currency,
            R.string.settings_income,
        ).forEach { assertThat(labelLeft(it)).isCloseTo(sync, 0.5f) }
    }

    @Test
    fun theVersionLabelLinesUpWithTheLinksUnderIt() {
        show()

        assertThat(labelLeft(R.string.settings_version))
            .isCloseTo(labelLeft(R.string.settings_github), 0.5f)
        assertThat(labelLeft(R.string.settings_author))
            .isCloseTo(labelLeft(R.string.settings_github), 0.5f)
    }

    private fun labelLeft(label: Int): Float =
        rule.onNodeWithText(context.getString(label), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.left

    private fun show() {
        rule.setContent {
            EksodaTheme {
                SettingsScreen(
                    state = SettingsUiState(
                        household = Household("1", "Σπίτι", "EUR", "Europe/Athens"),
                    ),
                    language = AppLanguage.GREEK,
                    version = "0.1.0",
                    onBack = {},
                    onLanguageSelect = {},
                    onNotifyImportsChange = {},
                    onCategoriesClick = {},
                    onMerchantsClick = {},
                    onBudgetsClick = {},
                    onSyncClick = {},
                    onEvent = {},
                )
            }
        }
    }
}
