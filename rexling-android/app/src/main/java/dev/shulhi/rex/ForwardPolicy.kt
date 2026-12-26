package dev.shulhi.rex

import java.net.URI

internal enum class PortConflictPolicy(val label: String) {
    ASK("Ask each time"),AUTO("Choose another phone port"),REPLACE("Stop the other Rexling forward");
    companion object {fun decode(value: String?)=entries.firstOrNull {it.name==value} ?: ASK}
}
internal enum class LinkRoute { BROWSER, FORWARD, SERVER_LOCAL, ASK }

internal data class ForwardLink(private val source: URI,val host: String,val port: Int) {
    val original get()=source.toString()
    val scheme get()=source.scheme.lowercase()
    val target get()=if(':' in host) "[$host]:$port" else "$host:$port"
    val loopback get()=host=="127.0.0.1" || host=="::1"
    fun serverLocal()=copy(host="127.0.0.1")

    // Compare names only. The phone and the Rex server may have different DNS views.
    fun tapRoute(endpoint: String,running: Boolean): LinkRoute {
        if(loopback || running) return LinkRoute.FORWARD
        if(port==defaultPort(source)) return LinkRoute.BROWSER
        val serverHost=URI(endpoint).host?.removeSurrounding("[","]")
        return if(host.equals(serverHost,ignoreCase=true)) LinkRoute.SERVER_LOCAL else LinkRoute.ASK
    }

    fun forwarded(address: String): String {
        return "${source.scheme}://$address${source.rawPath.orEmpty().ifEmpty {"/"}}"+
            (source.rawQuery?.let {"?$it"} ?: "")+(source.rawFragment?.let {"#$it"} ?: "")
    }
    companion object {
        private fun defaultPort(uri: URI)=if(uri.scheme.equals("https",true)) 443 else 80
        fun parse(value: String): ForwardLink? {
            val uri=runCatching {URI(value)}.getOrNull() ?: return null
            if(uri.scheme?.lowercase() !in listOf("http","https") || uri.rawUserInfo!=null) return null
            val host=when(val name=uri.host?.removeSurrounding("[","]")?.lowercase() ?: return null) {
                "localhost","0.0.0.0"->"127.0.0.1"
                "::"->"::1"
                else->name
            }
            val port=if(uri.port<0) defaultPort(uri) else uri.port
            if(port !in 1..65535) return null
            return ForwardLink(uri,host,port)
        }
    }
}
