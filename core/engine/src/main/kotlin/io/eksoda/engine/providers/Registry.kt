package io.eksoda.engine.providers

import io.eksoda.engine.providers.aadefhm.AADE_FHM
import io.eksoda.engine.providers.entersoft.ENTERSOFT
import io.eksoda.engine.providers.epsilon.EPSILON
import io.eksoda.engine.providers.eskap.ESKAP
import io.eksoda.engine.providers.impact.IMPACT
import io.eksoda.engine.providers.iview.IVIEW
import io.eksoda.engine.providers.parochos.PAROCHOS
import io.eksoda.engine.providers.pegasus.PEGASUS
import io.eksoda.engine.providers.primer.PRIMER
import io.eksoda.engine.providers.rapidsign.RAPIDSIGN
import io.eksoda.engine.providers.s1ecos.S1ECOS

// Registered receipt sources. Adding a source: a package under providers/ with Urls, Parser and
// Sanitize files and a Provider value, an entry below, and a sanitized sample page with its
// expected JSON under testdata/fixtures/<provider>/.

public val REGISTRY: ProviderRegistry =
    ProviderRegistry(
        listOf(
            IMPACT, ENTERSOFT, AADE_FHM, EPSILON, S1ECOS, PAROCHOS, RAPIDSIGN, IVIEW, PRIMER,
            PEGASUS, ESKAP,
        ),
    )
