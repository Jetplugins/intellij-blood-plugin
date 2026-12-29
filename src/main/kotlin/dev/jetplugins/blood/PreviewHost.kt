package dev.jetplugins.blood

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.UUID

internal class PreviewHost(resources: Map<String, ByteArray>, size: Pair<Int, Int>?) :
    AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 8)
    private val prefix = "/${UUID.randomUUID()}/"
    private val authority = "127.0.0.1:${server.address.port}"
    val url = "http://$authority${prefix}index.html"

    init {
        val width = size?.let { "${it.first}px" } ?: "100%"
        val height = size?.let { "${it.second}px" } ?: "100%"
        val page =
            """<!doctype html><html lang="en"><meta charset="utf-8">
<title>Blood UI</title><style>
body {margin:0;background:#151619;color:#eee;font:14px system-ui}
#surface {position:relative;overflow:hidden;user-select:none;touch-action:none;background:#1b1b1d;width:$width;height:$height;transform-origin:top left}
#frame {position:absolute;inset:16px;overflow:hidden;border-radius:9px;box-shadow:0 0 0 1px #ffffff18}
#error {position:absolute;inset:12px;white-space:pre-wrap;background:#151619;padding:16px}
</style>
<div id="frame"><div id="surface" tabindex="0" role="group" aria-label="Blood UI preview">
<canvas id="back" aria-hidden="true"></canvas><canvas id="labels" aria-hidden="true"></canvas><div id="access"></div>
</div></div><span hidden id="status"></span><pre hidden id="error"></pre>
<script src="fit.js"></script><script type="module" src="host.js"></script></html>"""
        val script =
            """const surfaceEl=document.getElementById('surface'), box=surfaceEl.parentElement;
function fit(){
 const w=surfaceEl.offsetWidth,h=surfaceEl.offsetHeight;
 const k=Math.min(1,box.clientWidth/w,box.clientHeight/h);
 const x=Math.max(0,(box.clientWidth-w*k)/2), y=Math.max(0,(box.clientHeight-h*k)/2);
 surfaceEl.style.transform='translate('+x+'px,'+y+'px) scale('+k+')';
}
new ResizeObserver(fit).observe(box);fit();
const state=document.getElementById('status');
new MutationObserver(()=>document.title=state.textContent).observe(state,{childList:true});
window.addEventListener('error',e=>{document.title='Preview error: '+e.message});"""
        val files =
            resources + mapOf("index.html" to page.toByteArray(), "fit.js" to script.toByteArray())
        server.createContext(prefix) { e ->
            e.use {
                val name = e.requestURI.rawPath.removePrefix(prefix)
                val data = files[name]
                if (
                    data == null ||
                        e.requestMethod != "GET" ||
                        e.requestHeaders.getFirst("Host") != authority ||
                        e.requestHeaders.getFirst("Sec-Fetch-Site") == "cross-site"
                ) {
                    e.sendResponseHeaders(404, -1)
                } else {
                    val mime =
                        when (name.substringAfterLast('.')) {
                            "html" -> "text/html; charset=utf-8"
                            "js" -> "text/javascript"
                            "wasm" -> "application/wasm"
                            else -> "text/plain"
                        }
                    e.responseHeaders.set("Content-Type", mime)
                    e.responseHeaders.set("Cache-Control", "no-store")
                    e.responseHeaders.set(
                        "Content-Security-Policy",
                        "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'",
                    )
                    e.sendResponseHeaders(200, data.size.toLong())
                    e.responseBody.write(data)
                }
            }
        }
        server.start()
    }

    override fun close() = server.stop(0)
}
