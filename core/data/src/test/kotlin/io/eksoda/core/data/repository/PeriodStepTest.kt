package io.eksoda.core.data.repository

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.model.PeriodStep
import org.junit.Test
import io.eksoda.engine.analytics.PeriodStep as EngineStep

class PeriodStepTest {
    @Test
    fun `the model's period steps are the engine's`() {
        assertThat(PeriodStep.entries.map { it.name })
            .isEqualTo(EngineStep.entries.map { it.name })
    }
}
