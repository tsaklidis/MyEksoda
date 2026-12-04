package io.eksoda.core.data.util

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NetworkMonitorTest {
    @Test
    fun `a missing connectivity service means the phone is offline`() {
        val context = object : ContextWrapper(null) {
            override fun <T : Any> getSystemService(serviceClass: Class<T>): T? = null
        }

        assertThat(NetworkMonitor(context).isOnline()).isFalse()
    }
}
