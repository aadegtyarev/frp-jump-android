package ru.adsrv.frpjump.ui.web

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudWebProfileTest {
    @Test fun accountProfilesAndDefaultHaveIsolatedCookies() {
        assertTrue(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val cleared = CountDownLatch(1)
        lateinit var first: WebView
        lateinit var second: WebView
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            first = WebView(context)
            second = WebView(context)
            WebViewCompat.setProfile(first, "wb-cloud-test-a")
            WebViewCompat.setProfile(second, "wb-cloud-test-b")
            val a = WebViewCompat.getProfile(first)
            val b = WebViewCompat.getProfile(second)
            val default = CookieManager.getInstance()
            val host = "https://synthetic.invalid"
            a.cookieManager.setCookie(host, "wbA=one")
            b.cookieManager.setCookie(host, "wbB=two")
            default.setCookie(host, "wbDefault=three")
            assertFalse(a.cookieManager.getCookie(host).orEmpty().contains("wbB=two"))
            assertFalse(b.cookieManager.getCookie(host).orEmpty().contains("wbA=one"))
            assertFalse(default.getCookie(host).orEmpty().contains("wbA=one"))
            clearCloudData(a) { cleared.countDown() }
        }
        assertTrue(cleared.await(5, TimeUnit.SECONDS))
        instrumentation.runOnMainSync {
            val host = "https://synthetic.invalid"
            assertNull(WebViewCompat.getProfile(first).cookieManager.getCookie(host))
            assertTrue(WebViewCompat.getProfile(second).cookieManager.getCookie(host).orEmpty().contains("wbB=two"))
            assertTrue(CookieManager.getInstance().getCookie(host).orEmpty().contains("wbDefault=three"))
            clearCloudData(WebViewCompat.getProfile(second)) {}
            first.destroy()
            second.destroy()
        }
    }
}
