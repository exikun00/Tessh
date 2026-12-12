<div align="center">

# TESSH — Control VM & SSH

**Cliente nativo de Android para gestión de servidores físicos, máquinas virtuales, contenedores LXC, terminal SSH interactiva y escritorio remoto SPICE / VNC.**

[![Versión](https://img.shields.io/badge/Versión-1.0-2EA44F?style=for-the-badge)](app/build.gradle.kts)
[![Android Mínimo](https://img.shields.io/badge/Android_Mínimo-7.0_(API_24+)-2EA44F?style=for-the-badge&logo=android&logoColor=white)](app/build.gradle.kts)
[![Lenguaje](https://img.shields.io/badge/Lenguaje-Kotlin_2.2-2EA44F?style=for-the-badge&logo=kotlin&logoColor=white)](gradle/libs.versions.toml)
[![UI](https://img.shields.io/badge/UI-Jetpack_Compose-2EA44F?style=for-the-badge&logo=jetpackcompose&logoColor=white)](gradle/libs.versions.toml)
[![Target SDK](https://img.shields.io/badge/Target_SDK-API_37-2EA44F?style=for-the-badge)](app/build.gradle.kts)
[![Protocolos](https://img.shields.io/badge/Protocolos-SSH_·_SPICE_·_VNC_·_WoL-2EA44F?style=for-the-badge)](app/src/main/java/com/exikun00/tessh/core/network)

</div>

---

## Descripción General

**TESSH** es una aplicación Android moderna escrita íntegramente en **Kotlin** con **Jetpack Compose** y diseño oscuro adaptable (teléfonos y tablets). Permite centralizar el acceso, monitoreo y encendido de toda tu infraestructura desde un único lugar:

- **Equipos físicos y virtuales**: soporte para Servidores Físicos, Workstations, **QEMU/KVM**, **Proxmox VE**, **QEMU/SPICE** y **contenedores LXC**.
- **Rutas múltiples por equipo**: cambia con un toque entre la dirección principal y rutas alternativas (LAN, VPN, Tailscale, IP pública) sin duplicar hosts.
- **Terminal SSH completa**: emulador `xterm-256color` / VT100 multisesión con snippets personalizables, barra de teclas especiales con modificadores *sticky*, selección/copiado de texto y modo pantalla completa.
- **Remote Viewer integrado (SPICE y VNC)**: clientes puros en Kotlin para `spice://`, `spice+tls://` y `vnc://` con tunelización automática por SSH, modo trackpad o táctil directo, portapapeles bidireccional y telemetría de CPU/RAM en vivo.
- **Encendido remoto inteligente**: envío de paquetes mágicos **Wake-on-LAN (WoL)** para equipos físicos y ejecución remota sobre el nodo padre (`virsh start`, `qm start`, `pct start`, `lxc-start`) para VMs y contenedores, con sondeo automático hasta quedar en línea.
- **Bóveda cifrada y llaves SSH**: almacenamiento local cifrado con **Google Tink (AES-256-GCM)**, generador integrado de pares de claves (`Ed25519`, `RSA 4096`, `ECDSA`), verificación de huellas **TOFU** (*Known Hosts*) y bloqueo biométrico opcional.
- **Sincronización P2P cifrada (E2EE)**: sincroniza equipos, contraseñas, llaves SSH, snippets, hosts conocidos y ajustes entre tus dispositivos Android por Wi-Fi local (mDNS/NSD) o IP manual (Hotspot/VPN) con intercambio de claves **X25519**, cifrado **AES-256-GCM**, verificación SAS y resolución interactiva de conflictos.
- **Sesiones persistentes en segundo plano**: servicio en primer plano con notificación de sesiones activas, detección automática de cambios de red y botón rápido para desconectar todo.

---

## Capturas de Pantalla y Funciones

### 1. Panel de Equipos (Inicio)

<table>
<tr>
<td width="270" align="center">
  <img src="screenshots/home.png" alt="Pantalla principal de Equipos en TESSH" width="250" />
</td>
<td>

Vista principal para administrar toda tu infraestructura:

- **Búsqueda y filtros rápidos**: filtra equipos por nombre, IP o tipo (`Todas`, `En línea`, `Remote Viewer`, `Apagadas`).
- **Estado y telemetría en vivo**: comprobación periódica de conectividad TCP y lectura automática de uso de CPU/RAM mediante SSH.
- **Selector de rutas**: alterna entre la dirección `Principal` y rutas alternativas configuradas en cada tarjeta.
- **Acciones contextuales**: acceso directo a **Terminal SSH** y **Remote Viewer** cuando el host está en línea, o botón de **Encender** (WoL / hipervisor) cuando está apagado.
- **Navegación con indicadores**: barra inferior en móvil (y *Navigation Rail* en tablet) con contadores en tiempo real de sesiones SSH y Viewer activas.

</td>
</tr>
</table>

### 2. Autenticación Segura al Conectar

<table>
<tr>
<td width="270" align="center">
  <img src="screenshots/askpassword.png" alt="Diálogo de Autenticación Requerida en TESSH" width="250" />
</td>
<td>

Control flexible de acceso por equipo:

- **Modo bajo demanda**: solicita la contraseña al instante en los equipos configurados como *pedir al conectar*, indicando usuario, dirección efectiva, equipo y protocolo (`SSH` o `Remote Viewer`).
- **Guardado opcional en bóveda**: permite marcar *"Guardar contraseña para futuras conexiones"* para almacenarla cifrada localmente o mantenerla únicamente en memoria temporal (limpiando el buffer al terminar).
- **Protección contra MITM (TOFU)**: verifica la huella criptográfica SHA-256 de cada servidor y alerta ante cualquier cambio inesperado de clave del host.

</td>
</tr>
</table>

### 3. Terminal SSH Interactiva

<table>
<tr>
<td width="270" align="center">
  <img src="screenshots/terminal.png" alt="Terminal SSH interactiva en TESSH" width="250" />
</td>
<td>

Emulador de terminal completo diseñado para uso táctil y teclados físicos:

- **Multisesión por pestañas**: mantén múltiples consolas SSH abiertas simultáneamente con reconexión rápida y modo pantalla completa.
- **Snippets de comandos**: barra superior de atajos ejecutables con un toque (`clear`, `htop`, `ls` precargados + creación y eliminación de comandos propios).
- **Barra de teclas extra monocromática**: incluye `ESC`, `TAB`, `SHFT`, `CTRL`, `ALT` (con soporte *sticky*), `^C`, `|`, `/`, `~`, `-` y flechas de dirección (distribución 2×7 en móvil y 1×14 en tablet horizontal).
- **Emulación ANSI / VT100 (`xterm-256color`)**: soporta buffer alternativo (para `vim`, `htop`, `tmux`), scrollback configurable, redimensionamiento PTY dinámico y ajuste de tamaño de fuente.

</td>
</tr>
</table>

### 4. Remote Viewer (SPICE & VNC)

<table>
<tr>
<td width="270" align="center">
  <img src="screenshots/remoteview.png" alt="Remote Viewer conectado por SPICE a Fedora" width="250" />
</td>
<td>

Control gráfico completo para máquinas virtuales y escritorios remotos sin dependencias nativas externas:

- **Protocolos compatibles**: clientes nativos en Kotlin para **SPICE v2** (`spice://`, `spice+tls://`) y **VNC / RFB 3.8** (`vnc://`), con túnel SSH automático para endpoints en `localhost` o redes restringidas.
- **Modos de control**: alterna entre **Trackpad virtual** (con botones dedicados `Izq`, `Doble`, `Der`, `Scr ↑`, `Scr ↓`) y modo **Táctil directo**, además de soporte para teclado hardware.
- **HUD de control y telemetría**: muestra uso de **CPU** y **RAM** en vivo, selector de instancias compatibles (`+ Instancia`), teclado virtual con cinta de teclas especiales (`ESC`, `TAB`, `CTRL`, `SHIFT`, `ALT`, `WIN`, flechas), pantalla completa inmersiva y atajos (`Ctrl+Alt+Del`, `Alt+Tab`, portapapeles y escalado).

</td>
</tr>
</table>

### 5. Gestor de Credenciales y Llaves SSH

<table>
<tr>
<td width="270" align="center">
  <img src="screenshots/credentials.png" alt="Gestor de Credenciales y Llaves SSH" width="250" />
</td>
<td>

Administración centralizada de secretos en una bóveda cifrada local:

- **Contraseñas por equipo**: visualiza y edita el método de autenticación de cada host (*Pedir al conectar*, *Contraseña guardada* o *Llave SSH*).
- **Generador de llaves SSH integrado**: crea pares de claves **Ed25519**, **RSA 4096** o **ECDSA** directamente en el dispositivo, calcula su huella `SHA256` y permite copiar la clave pública OpenSSH con un toque.
- **Protección biométrica opcional**: requiere huella dactilar o credenciales del dispositivo para ver, editar o copiar credenciales sensibles.

</td>
</tr>
</table>

### 6. Sincronización P2P entre Dispositivos (E2EE)

<table>
<tr>
<td width="270" align="center">
  <img src="screenshots/syncdevices.png" alt="Sincronización P2P cifrada entre dispositivos" width="250" />
</td>
<td>

Sincronización directa y bidireccional entre tu móvil y tablet sin nube ni intermediarios:

- **Descubrimiento automático y conexión manual**: detecta otros dispositivos TESSH en la misma red Wi-Fi vía **mDNS / NSD** o permite conectar manualmente por IP y puerto sobre **Hotspot, VPN o Tailscale**.
- **Cifrado de extremo a extremo (E2EE)**: establece un canal efímero mediante intercambio de claves **X25519**, cifrado **AES-256-GCM** y código visual **SAS** para confirmar el emparejamiento en ambos equipos.
- **Sincronización selectiva y resolución de conflictos**: elige exactamente qué categorías sincronizar (`Equipos`, `Contraseñas`, `Claves SSH`, `Snippets`, `Hosts conocidos`, `Ajustes`) y resuelve diferencias campo por campo antes de aplicar cambios.

</td>
</tr>
</table>

---

## Dependencias en Linux para el Contador de Recursos (CPU y RAM)

TESSH obtiene la telemetría de **CPU y RAM en vivo** directamente a través de **SSH** leyendo `/proc/stat` y `/proc/meminfo` con utilidades estándar (`sh`, `head`, `sleep` y `grep`), sin necesidad de instalar agentes externos ni ejecutar como `root`.

> **Nota:** Para que el contador de recursos se actualice automáticamente en el panel de Equipos, el host debe tener **SSH activo** y configurado en TESSH con **contraseña guardada** o **llave SSH** (no en modo *pedir al conectar*). En instalaciones mínimas o contenedores LXC, asegúrate de instalar los siguientes paquetes:

### Fedora

```bash
sudo dnf install -y openssh-server coreutils grep
sudo systemctl enable --now sshd
sudo firewall-cmd --permanent --add-service=ssh && sudo firewall-cmd --reload
```

### Debian / Ubuntu

```bash
sudo apt update && sudo apt install -y openssh-server coreutils grep
sudo systemctl enable --now ssh
```

### openSUSE (Leap / Tumbleweed)

```bash
sudo zypper install -y openssh coreutils grep
sudo systemctl enable --now sshd
sudo firewall-cmd --permanent --add-service=ssh && sudo firewall-cmd --reload
```

---

## Cómo Generar el APK (Debug y Release)

### Requisitos Previos

- **Android Studio** (o herramientas de línea de comandos del Android SDK con **Compile SDK 37**).
- **JDK 17** o superior configurado en el entorno (`JAVA_HOME`).
- Clonar el repositorio y ubicarse en la raíz del proyecto:

```bash
git clone <url-del-repositorio>
cd Tessh
```

### Generar APK en modo Debug

Compila una versión de desarrollo lista para instalar y probar en un emulador o dispositivo físico:

- **Linux / macOS:**
  ```bash
  ./gradlew assembleDebug
  ```
- **Windows:**
  ```cmd
  gradlew.bat assembleDebug
  ```

El APK generado se guarda en:

```text
app/build/outputs/apk/debug/app-debug.apk
```

### Generar APK en modo Release

Compila la versión optimizada de producción:

- **Linux / macOS:**
  ```bash
  ./gradlew assembleRelease
  ```
- **Windows:**
  ```cmd
  gradlew.bat assembleRelease
  ```

El APK generado se guarda en el directorio:

```text
app/build/outputs/apk/release/
```

### Desde Android Studio

1. Abre el proyecto en **Android Studio** y espera a que finalice la sincronización de Gradle.
2. Abre la pestaña **Build Variants** y selecciona `debug` o `release` en el módulo `:app`.
3. En el menú superior selecciona **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
4. Al finalizar, haz clic en **locate** en la notificación para abrir la carpeta con el APK generado.

---

## Ejecutar Pruebas Unitarias

El proyecto incluye pruebas unitarias para el emulador ANSI, clientes VNC/SPICE, resolución de endpoints, Wake-on-LAN, telemetría, bóveda cifrada, sincronización P2P y ViewModels:

```bash
./gradlew testDebugUnitTest
```
