package com.flareins.engine

/**
 * Typed error for every Engine failure. Callers branch on `code`, never on strings.
 * Error messages stay in English inside the Engine; the App layer localizes presentation.
 */
class EngineError(
    val code: Code,
    val detail: String = "",
) : Exception(if (detail.isEmpty()) code.raw else "$code: $detail") {

    enum class Code(val raw: String) {
        INVALID_PATH("invalidPath"),
        ABSOLUTE_PATH("absolutePath"),
        PATH_ESCAPES_VAULT("pathEscapesVault"),
        SYMLINK_REJECTED("symlinkRejected"),
        PATH_OUTSIDE_READ_SCOPE("pathOutsideReadScope"),
        PATH_OUTSIDE_WRITE_SCOPE("pathOutsideWriteScope"),
        NOTE_NOT_FOUND("noteNotFound"),
        NOTE_EXISTS("noteExists"),
        BLOCK_NOT_FOUND("blockNotFound"),
        IO_FAILED("ioFailed"),
        PARSE_FAILED("parseFailed"),
        INDEX_FAILED("indexFailed"),
        INVALID_QUERY("invalidQuery"),
        SYNC_FAILED("syncFailed"),
        UNSUPPORTED("unsupported"),
    }
}
