package com.flareins.app.lan

object SyncCodePolicy {
    private val weakCodes = setOf(
        "12345678",
        "123456789",
        "password",
        "password1",
        "flareins",
        "localsend",
        "qwertyui",
        "00000000",
        "11111111",
        "88888888",
    )

    fun validate(value: String): String? {
        val code = value.trim()
        return when {
            code.length < 8 -> "Use at least 8 characters"
            code.length > 64 -> "Use at most 64 characters"
            code.lowercase() in weakCodes -> "This connection code is too common"
            code.toSet().size < 4 -> "Use at least 4 different characters"
            else -> null
        }
    }
}
