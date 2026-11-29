package ru.adsrv.frpjump.ui.web

import android.webkit.WebView
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import ru.adsrv.frpjump.wbcloud.WbWebKind
import ru.adsrv.frpjump.wbcloud.WbWebTarget
import ru.adsrv.frpjump.wbcloud.validWbWebUrl

internal sealed interface ProbeEvent {
    data object Connected : ProbeEvent
    data class Bytes(val count: Int) : ProbeEvent
}

internal fun probeEvent(origin: String, mainFrame: Boolean, serial: String, message: String?): ProbeEvent? {
    if (!mainFrame || origin != "https://${serial.lowercase()}.${WbWebKind.SSH_PROBE.service}.wirenboard.cloud" ||
        !validWbWebUrl(serial, origin, WbWebKind.SSH_PROBE)) return null
    if (message == "open") return ProbeEvent.Connected
    if (message == null || !message.matches(Regex("bytes:[1-9][0-9]{0,9}"))) return null
    val count = message.substringAfter(':').toIntOrNull() ?: return null
    return ProbeEvent.Bytes(count)
}

internal fun installSshProbe(webView: WebView, cloud: WbWebTarget, onEvent: (ProbeEvent) -> Unit) {
    val origin = "https://${cloud.serial.lowercase()}.${WbWebKind.SSH_PROBE.service}.wirenboard.cloud"
    WebViewCompat.addWebMessageListener(webView, "wbSshProbe", setOf(origin)) { _, message, sourceOrigin, isMainFrame, _ ->
        if (message.type == WebMessageCompat.TYPE_STRING) probeEvent(sourceOrigin.toString(), isMainFrame, cloud.serial, message.data)?.let(onEvent)
    }
    WebViewCompat.addDocumentStartJavaScript(webView, SSH_PROBE_SCRIPT, setOf(origin))
}

internal val SSH_PROBE_SCRIPT = """
    (() => {
      const bridge = window.wbSshProbe;
      delete window.wbSshProbe;
      if (!bridge || 'wbSshProbe' in window || window !== window.top) return;
      const report = bridge.postMessage.bind(bridge);
      const NativeSocket = window.WebSocket;
      const apply = Reflect.apply;
      const listen = EventTarget.prototype.addEventListener;
      const dataOf = Object.getOwnPropertyDescriptor(MessageEvent.prototype, 'data').get;
      const blobSize = Object.getOwnPropertyDescriptor(Blob.prototype, 'size').get;
      const bufferSize = Object.getOwnPropertyDescriptor(ArrayBuffer.prototype, 'byteLength').get;
      let opened = false, received = false;
      window.WebSocket = new Proxy(NativeSocket, {
        construct(target, args, newTarget) {
          const socket = Reflect.construct(target, args, newTarget);
          let url;
          try { url = new URL(socket.url); } catch (_) { return socket; }
          if (url.protocol !== 'wss:' || url.host !== location.host || url.pathname !== '/ws' || url.username || url.password) return socket;
          apply(listen, socket, ['open', () => {
            if (!opened) { opened = true; report('open'); }
          }]);
          apply(listen, socket, ['message', event => {
            if (received) return;
            const data = apply(dataOf, event, []);
            const size = data instanceof Blob ? apply(blobSize, data, []) : data instanceof ArrayBuffer ? apply(bufferSize, data, []) : 0;
            if (size > 0 && size <= 2147483647) {
              received = true;
              report('bytes:' + size);
            }
          }]);
          return socket;
        }
      });
    })();
""".trimIndent()

internal fun probeSupported() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) &&
    WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
    WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
