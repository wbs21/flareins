package com.flareins.app.lan

enum class DiagnosticStatus { PASSED, WARNING, FAILED }

enum class DiagnosticCheck {
    NETWORK,
    CODE,
    DISCOVERY,
    DEVICE,
    HANDSHAKE,
}

data class LanDiagnostic(
    val check: DiagnosticCheck,
    val status: DiagnosticStatus,
    val detail: String? = null,
)

data class FirstConnectTiming(
    val durationMs: Long,
)
