package com.exikun00.tessh.core.network.viewer

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Callback interface invoked from native `libspice-client-glib` (`Main`, `Display`, `Inputs`,
 * `Cursor`, `vdagent`) channel handlers.
 */
interface SpiceNativeCallback {
    fun onMainChannelConnected(desktopName: String)
    fun onDisplayPrimaryCreated(width: Int, height: Int)
    fun onDisplayAreaInvalidated(width: Int, height: Int, argbPixels: IntArray)
    fun onCursorShapeChanged(width: Int, height: Int, hotSpotX: Int, hotSpotY: Int)
    fun onVdagentClipboardReceived(text: String)
    fun onDisconnected(reason: String?)
    fun onError(code: Int, message: String)
}

/**
 * Decoupled JNI bridge abstraction targeting `libspice-client-glib` (`Main`, `Display`, `Inputs`,
 * `Cursor`, `vdagent`).
 *
 * Designed so the application compiles, runs, and unit-tests cleanly even when native SPICE
 * `.so` binaries are not bundled in the APK.
 */
interface SpiceNativeBridge {
    val isNativeLibraryLoaded: Boolean
    val loadErrorMessage: String?

    fun createSession(
        host: String,
        port: Int,
        password: CharArray?,
        timeoutSec: Int,
        callback: SpiceNativeCallback
    ): Long

    fun connect(nativeHandle: Long): Int
    fun setDisplayPaused(nativeHandle: Long, paused: Boolean)
    fun requestDisplayUpdate(nativeHandle: Long)
    fun sendPointerPosition(nativeHandle: Long, x: Int, y: Int, buttonMask: Int)
    fun sendKeyScancode(nativeHandle: Long, xtScancode: Int, pressed: Boolean)
    fun sendVdagentClipboard(nativeHandle: Long, text: String)
    fun disconnect(nativeHandle: Long)
    fun destroySession(nativeHandle: Long)
}

/**
 * Default JNI implementation of [SpiceNativeBridge].
 * Safely catches [UnsatisfiedLinkError] / [SecurityException] when `libspice-client-glib` or
 * `libtessh_spice_jni.so` is absent.
 */
@Singleton
class JniSpiceNativeBridge @Inject constructor() : SpiceNativeBridge {

    override val isNativeLibraryLoaded: Boolean
    override val loadErrorMessage: String?

    init {
        var loaded = false
        var error: String? = null
        try {
            System.loadLibrary("spice-client-glib-2.0")
            System.loadLibrary("tessh_spice_jni")
            loaded = true
        } catch (e: UnsatisfiedLinkError) {
            error = e.message ?: "libspice-client-glib native library not bundled"
        } catch (e: SecurityException) {
            error = e.message ?: "Security manager blocked loading native SPICE library"
        }
        isNativeLibraryLoaded = loaded
        loadErrorMessage = error
    }

    override fun createSession(
        host: String,
        port: Int,
        password: CharArray?,
        timeoutSec: Int,
        callback: SpiceNativeCallback
    ): Long {
        if (!isNativeLibraryLoaded) return 0L
        return nativeCreateSession(host, port, password, timeoutSec, callback)
    }

    override fun connect(nativeHandle: Long): Int {
        if (!isNativeLibraryLoaded || nativeHandle == 0L) return ERR_NATIVE_UNAVAILABLE
        return nativeConnect(nativeHandle)
    }

    override fun setDisplayPaused(nativeHandle: Long, paused: Boolean) {
        if (!isNativeLibraryLoaded || nativeHandle == 0L) return
        nativeSetDisplayPaused(nativeHandle, paused)
    }

    override fun requestDisplayUpdate(nativeHandle: Long) {
        if (!isNativeLibraryLoaded || nativeHandle == 0L) return
        nativeRequestDisplayUpdate(nativeHandle)
    }

    override fun sendPointerPosition(nativeHandle: Long, x: Int, y: Int, buttonMask: Int) {
        if (!isNativeLibraryLoaded || nativeHandle == 0L) return
        nativeSendPointerPosition(nativeHandle, x, y, buttonMask)
    }

    override fun sendKeyScancode(nativeHandle: Long, xtScancode: Int, pressed: Boolean) {
        if (!isNativeLibraryLoaded || nativeHandle == 0L) return
        nativeSendKeyScancode(nativeHandle, xtScancode, pressed)
    }

    override fun sendVdagentClipboard(nativeHandle: Long, text: String) {
        if (!isNativeLibraryLoaded || nativeHandle == 0L) return
        nativeSendVdagentClipboard(nativeHandle, text)
    }

    override fun disconnect(nativeHandle: Long) {
        if (!isNativeLibraryLoaded || nativeHandle == 0L) return
        nativeDisconnect(nativeHandle)
    }

    override fun destroySession(nativeHandle: Long) {
        if (!isNativeLibraryLoaded || nativeHandle == 0L) return
        nativeDestroySession(nativeHandle)
    }

    // Native JNI bindings targeting libspice-client-glib channels (Main, Display, Inputs, Cursor, vdagent)
    private external fun nativeCreateSession(
        host: String,
        port: Int,
        password: CharArray?,
        timeoutSec: Int,
        callback: SpiceNativeCallback
    ): Long

    private external fun nativeConnect(nativeHandle: Long): Int
    private external fun nativeSetDisplayPaused(nativeHandle: Long, paused: Boolean)
    private external fun nativeRequestDisplayUpdate(nativeHandle: Long)
    private external fun nativeSendPointerPosition(nativeHandle: Long, x: Int, y: Int, buttonMask: Int)
    private external fun nativeSendKeyScancode(nativeHandle: Long, xtScancode: Int, pressed: Boolean)
    private external fun nativeSendVdagentClipboard(nativeHandle: Long, text: String)
    private external fun nativeDisconnect(nativeHandle: Long)
    private external fun nativeDestroySession(nativeHandle: Long)

    companion object {
        const val RESULT_OK = 0
        const val ERR_NATIVE_UNAVAILABLE = -1
        const val ERR_AUTH_FAILED = -2
        const val ERR_TIMEOUT = -3
        const val ERR_UNREACHABLE = -4
    }
}
