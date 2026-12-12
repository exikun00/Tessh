package com.exikun00.tessh.domain.logic

import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.ResolvedEndpoint
import com.exikun00.tessh.domain.model.ViewerProtocol
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

data class ParsedViewerUri(
    val protocol: ViewerProtocol,
    val host: String,
    val port: Int,
    val useTls: Boolean = false,
    val password: CharArray? = null
) {
    fun clearSecrets() {
        password?.fill('\u0000')
    }
}

@Singleton
class EndpointResolver @Inject constructor() {

    fun resolve(host: HostConfig): ResolvedEndpoint = resolveEndpoint(host)

    companion object {
        const val DEFAULT_VNC_PORT = 5900
        const val DEFAULT_SPICE_PORT = 5900
        const val DEFAULT_SPICE_TLS_PORT = 5901
        const val PRIMARY_ROUTE_LABEL = "Principal"

        fun resolveEndpoint(host: HostConfig): ResolvedEndpoint {
            val primaryIp = host.primaryIp.trim()
            val primaryViewerUri = host.primaryViewerUri.trim()

            if (host.activeAddressIndex == -1 || host.activeAddressIndex !in host.alternativeAddresses.indices) {
                return ResolvedEndpoint(
                    ip = primaryIp,
                    sshPort = host.sshPort,
                    viewerUri = primaryViewerUri,
                    routeLabel = PRIMARY_ROUTE_LABEL,
                    activeAddressIndex = -1
                )
            }

            val alt = host.alternativeAddresses[host.activeAddressIndex]
            val effectiveIp = alt.ip.trim().ifBlank { primaryIp }
            val effectiveViewerUri = alt.viewerUri.trim().ifBlank { primaryViewerUri }
            val routeLabel = alt.label.trim().ifBlank { "Ruta ${host.activeAddressIndex + 1}" }

            return ResolvedEndpoint(
                ip = effectiveIp,
                sshPort = host.sshPort,
                viewerUri = effectiveViewerUri,
                routeLabel = routeLabel,
                activeAddressIndex = host.activeAddressIndex
            )
        }

        fun parseViewerScheme(viewerUri: String): ViewerProtocol? {
            val normalized = viewerUri.trim().lowercase()
            return when {
                normalized.startsWith("vnc://") -> ViewerProtocol.VNC
                normalized.startsWith("spice://") || normalized.startsWith("spice+tls://") ->
                    ViewerProtocol.SPICE
                else -> null
            }
        }

        fun isSpiceTlsUri(viewerUri: String): Boolean =
            viewerUri.trim().lowercase().startsWith("spice+tls://")

        fun parseViewerPassword(viewerUri: String): String? {
            val trimmed = viewerUri.trim()
            val queryIndex = trimmed.indexOf('?')
            if (queryIndex < 0 || queryIndex == trimmed.lastIndex) return null
            val query = trimmed.substring(queryIndex + 1).substringBefore('#')
            if (query.isEmpty()) return null
            for (part in query.split('&')) {
                if (part.isEmpty()) continue
                val eqIndex = part.indexOf('=')
                if (eqIndex <= 0) continue
                val key = part.substring(0, eqIndex).trim().lowercase()
                if (key == "password") {
                    val rawValue = part.substring(eqIndex + 1)
                    if (rawValue.isEmpty()) return null
                    return runCatching {
                        URLDecoder.decode(rawValue, StandardCharsets.UTF_8.name())
                    }.getOrDefault(rawValue)
                }
            }
            return null
        }

        fun parseViewerUri(viewerUri: String): ParsedViewerUri? {
            val protocol = parseViewerScheme(viewerUri) ?: return null
            val (host, port) = parseViewerHostAndPort(viewerUri) ?: return null
            val useTls = isSpiceTlsUri(viewerUri)
            val password = parseViewerPassword(viewerUri)?.toCharArray()
            return ParsedViewerUri(
                protocol = protocol,
                host = host,
                port = port,
                useTls = useTls,
                password = password
            )
        }

        fun parseViewerHostAndPort(viewerUri: String): Pair<String, Int>? {
            val protocol = parseViewerScheme(viewerUri) ?: return null
            val useTls = isSpiceTlsUri(viewerUri)
            val defaultPort = when (protocol) {
                ViewerProtocol.VNC -> DEFAULT_VNC_PORT
                ViewerProtocol.SPICE -> if (useTls) DEFAULT_SPICE_TLS_PORT else DEFAULT_SPICE_PORT
            }
            val withoutScheme = viewerUri.trim().substringAfter("://")
                .substringBefore("/")
                .substringBefore("?")
                .substringBefore("#")
                .trim()
            if (withoutScheme.isEmpty()) return null

            return if (withoutScheme.startsWith("[")) {
                val closeBracket = withoutScheme.indexOf(']')
                if (closeBracket <= 1) return null
                val host = withoutScheme.substring(1, closeBracket)
                val remainder = withoutScheme.substring(closeBracket + 1)
                val port = if (remainder.startsWith(":")) {
                    remainder.substring(1).toIntOrNull() ?: return null
                } else if (remainder.isEmpty()) {
                    defaultPort
                } else {
                    return null
                }
                if (port !in 1..65535) return null
                host to port
            } else {
                val colonIndex = withoutScheme.lastIndexOf(':')
                if (colonIndex > 0) {
                    val host = withoutScheme.substring(0, colonIndex).trim()
                    val port = withoutScheme.substring(colonIndex + 1).trim().toIntOrNull()
                        ?: return null
                    if (host.isEmpty() || port !in 1..65535) return null
                    host to port
                } else {
                    withoutScheme to defaultPort
                }
            }
        }
    }
}
