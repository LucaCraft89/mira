package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode

/** Read-only view of the user preferences the scanner needs. Real DataStore settings land later. */
interface SettingsReader {
    /** "Open links in Custom Tab". */
    val openLinksInCustomTab: Boolean

    /** Haptic tick on new codes. */
    val hapticsEnabled: Boolean
}

/** Default, process-local settings. */
class InMemorySettings(
    override var openLinksInCustomTab: Boolean = false,
    override var hapticsEnabled: Boolean = true,
) : SettingsReader

/** Hook for the history layer. Called once per new scan that is allowed to be persisted (never OTP / passkeys). */
fun interface ScanSink {
    fun onNewScan(code: DockedCode)

    companion object {
        val NoOp = ScanSink { }
    }
}

/** One-line user messages (snackbar). Mapped to string resources in the UI layer. */
enum class ScanMessage {
    NO_APP_FOR_ACTION,
    COPIED,
    PASSWORD_COPIED,
    WEP_PASSWORD_COPIED,
    WIFI_FAILED,
    NO_AUTHENTICATOR,
    NO_PASSKEY_HANDLER,
    LINK_BLOCKED,
    NO_CODE_IN_IMAGE,
    IMAGE_FAILED,
}
