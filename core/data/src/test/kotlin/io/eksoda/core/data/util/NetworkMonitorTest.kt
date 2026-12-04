package io.eksoda.core.data.util

import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NetworkMonitorTest {
    @Test
    fun `a missing connectivity service means the phone is offline`() {
        val context = object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
            override fun getSystemService(name: String): Any? = null
        }

        assertThat(NetworkMonitor(context).isOnline()).isFalse()
    }
}
