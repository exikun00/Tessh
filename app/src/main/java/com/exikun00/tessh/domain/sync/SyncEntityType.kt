package com.exikun00.tessh.domain.sync

import kotlinx.serialization.Serializable

@Serializable
enum class SyncEntityType {
    HOST,
    SSH_KEY,
    SNIPPET,
    KNOWN_HOST
}

@Serializable
enum class SyncCategory(val label: String, val subtitle: String) {
    HOSTS("Equipos", "Servidores, direcciones alternativas y URIs de Viewer"),
    PASSWORDS("Contraseñas", "Contraseñas guardadas en la bóveda cifrada"),
    SSH_KEYS("Claves SSH", "Claves públicas y privadas de la bóveda"),
    SNIPPETS("Snippets", "Comandos rápidos de la terminal"),
    KNOWN_HOSTS("Hosts conocidos", "Huellas SSH de confianza (TOFU)"),
    SETTINGS("Ajustes", "Preferencias de red, terminal, viewer y seguridad")
}
