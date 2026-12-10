// i18n: pairing diagnostics are developer log lines, never translated.
package com.rrajath.grove.ui.settings

import com.flareins.app.lan.LanLog

/** Diagnostics for the QR pairing path, written to files/flareins/pairing.log. */
internal object PairingTrace {
    fun scanned(contents: String?) {
        LanLog.i("Pair", "scan result=$contents")
    }

    fun invalid() {
        LanLog.w("Pair", "invalid QR payload")
    }

    fun parsed(payload: QrPairPayload) {
        LanLog.i(
            "Pair",
            "parsed host=${payload.host} port=${payload.port} name=${payload.name} " +
                "codeLen=${payload.code.length}",
        )
    }

    fun connecting(payload: QrPairPayload) {
        LanLog.i("Pair", "connecting to ${payload.name} ${payload.host}:${payload.port}")
    }

    fun connected(status: String) {
        LanLog.i("Pair", "connectAndSync ok status=$status")
    }

    fun failed(status: String, error: Throwable?) {
        LanLog.e("Pair", "connectAndSync failed: $status", error)
    }
}
