package com.exikun00.tessh.domain.model

data class ResolvedEndpoint(
    val ip: String,
    val sshPort: Int,
    val viewerUri: String,
    val routeLabel: String = "Principal",
    val activeAddressIndex: Int = -1
) {
    val hasViewerUri: Boolean
        get() = viewerUri.isNotBlank()

    val hostAndPort: String
        get() = "$ip:$sshPort"
}
