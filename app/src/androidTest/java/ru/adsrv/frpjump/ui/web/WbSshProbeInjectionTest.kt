package ru.adsrv.frpjump.ui.web

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import ru.adsrv.frpjump.wbcloud.WbWebKind
import ru.adsrv.frpjump.wbcloud.WbWebTarget

@RunWith(AndroidJUnit4::class)
class WbSshProbeInjectionTest {
    @Test fun documentStartObservesFirstNonemptyBinaryMessageOnMatchingSocket() {
        assumeTrue(WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
        assumeTrue(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val events = LinkedBlockingQueue<ProbeEvent>()
        val origin = "https://fixture.ssh.wirenboard.cloud"
        lateinit var web: WebView
        instrumentation.runOnMainSync {
            web = WebView(instrumentation.targetContext)
            web.settings.javaScriptEnabled = true
            web.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val html = if (request.url.toString() == "$origin/") """
                        <!doctype html><body><script>
                          document.title = ("wbSshProbe" in window) ? "visible" : "hidden";
                          const child = document.createElement('iframe');
                          document.body.append(child);
                          document.title += ('wbSshProbe' in child.contentWindow) ? ' visible' : ' hidden';
                          child.onload = () => {
                            document.title += ('wbSshProbe' in child.contentWindow) ? ' visible' : ' hidden';
                            new WebSocket('wss://other.ssh.wirenboard.cloud/ws');
                            new WebSocket('wss://fixture.ssh.wirenboard.cloud/other');
                            new WebSocket('wss://fixture.ssh.wirenboard.cloud:8443/ws');
                            new WebSocket('wss://fixture.ssh.wirenboard.cloud/ws?synthetic=1');
                          };
                          child.src = '/child';
                        </script></body>
                    """.trimIndent() else ""
                    return WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(html.toByteArray()))
                }
            }
            WebViewCompat.addDocumentStartJavaScript(web, """
                window.WebSocket = class extends EventTarget {
                  constructor(url) {
                    super();
                    this.url = new URL(url, location.href).href;
                    const bytes = url === 'wss://fixture.ssh.wirenboard.cloud/ws?synthetic=1' ? 7 : 13;
                    setTimeout(() => {
                      this.dispatchEvent(new Event('open'));
                      this.dispatchEvent(new MessageEvent('message', {data: 'text'}));
                      this.dispatchEvent(new MessageEvent('message', {data: new ArrayBuffer(0)}));
                      this.dispatchEvent(new MessageEvent('message', {data: new ArrayBuffer(bytes)}));
                      this.dispatchEvent(new MessageEvent('message', {data: new Blob(['second binary message'])}));
                    }, 0);
                  }
                };
            """.trimIndent(), setOf(origin))
            val target = WbWebTarget("fixture-profile", "fixture", "Fixture", "$origin/", WbWebKind.SSH_PROBE)
            installSshProbe(web, target) { events.add(it) }
            web.loadUrl("$origin/")
        }
        try {
            assertEquals(ProbeEvent.Connected, events.poll(15, TimeUnit.SECONDS))
            assertEquals(ProbeEvent.Bytes(7), events.poll(5, TimeUnit.SECONDS))
            assertNull(events.poll(1, TimeUnit.SECONDS))
            instrumentation.runOnMainSync { assertEquals("hidden hidden hidden", web.title) }
        } finally {
            instrumentation.runOnMainSync { web.stopLoading(); web.destroy() }
        }
    }
}
