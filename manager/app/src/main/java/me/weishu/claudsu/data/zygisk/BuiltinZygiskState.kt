package me.weishu.claudsu.data.zygisk

import java.nio.charset.CharacterCodingException

/** Configured next-boot setting is not the same as observed runtime status. */
internal enum class BuiltinZygiskRuntime {
    Off, Pending, MonitorReady, LoaderReported, Conflict, Skipped, Failed
}

/** Local prerequisites and observed failures of a configuration request. */
internal enum class BuiltinZygiskBlocker {
    /** This process is not the crowned manager, so the socket refuses it. */
    NotManager,

    /** The running kernel predates the built-in engine. */
    KernelTooOld,

    /** Temporary-root loads have no boot monitor, so the engine is skipped. */
    LateLoad,

    /** Manager and kernel disagree on the supercall UAPI. */
    UapiMismatch,

    /** Legacy reason retained for callers; transport failures use the stages below. */
    NoService,

    /** The connected peer did not have the required root UID. */
    RejectedPeer,

    /** The connection attempt failed; this does not identify its cause. */
    ConnectionFailed,

    /** I/O failed after the connection opened. */
    CommunicationFailed,

    /** The reply did not match the supported protocol, independently of peer identity. */
    InvalidResponse,
}

internal data class BuiltinZygiskState(
    val enabled: Boolean,
    val compatibilityMode: Boolean,
    val runtime: BuiltinZygiskRuntime,
) {
    val showsConfiguration get() = enabled
    val canEnable get() = runtime != BuiltinZygiskRuntime.Conflict && runtime != BuiltinZygiskRuntime.Skipped
}

internal data class BuiltinZygiskReply(val code: Int, val state: BuiltinZygiskState)

/** A valid protocol reply is distinct from a local prerequisite or transport failure. */
internal sealed interface BuiltinZygiskResult {
    data class Answered(val reply: BuiltinZygiskReply) : BuiltinZygiskResult
    data class Blocked(val blocker: BuiltinZygiskBlocker) : BuiltinZygiskResult
}

internal object BuiltinZygiskProtocol {
    const val SOCKET = "app.sync.config.v1"
    private const val VERSION = 1
    const val REPLY_SIZE = 5
    const val STATUS_OK = 0
    const val STATUS_INVALID = 1
    const val STATUS_UNAVAILABLE = 2
    const val STATUS_IO = 3

    fun request(operation: Int, enabled: Boolean = false): ByteArray {
        require(operation in 0..4)
        require(operation != 0 || !enabled)
        return byteArrayOf(VERSION.toByte(), operation.toByte(), if (enabled) 1 else 0, 0)
    }

    /** Request that answers with the runtime status file instead of the fixed state. */
    fun detailRequest(): ByteArray = request(3)

    /**
     * Request that answers with the environment report: which provider module is
     * in the way, Magisk, kernel version, boot-attempt flags, engine file modes
     * and the PLT engine the next boot will read. None of it is in the runtime
     * status file, and all of it is root-only, so the daemon has to compute it.
     *
     * A daemon from before this operation answers STATUS_INVALID, which reads as
     * "this daemon predates the query" rather than a save failure.
     */
    fun diagnosticsRequest(): ByteArray = request(4)

    const val MAX_DETAIL = 8192

    /** Invalid, reserved or oversized frames do not become an empty success. */
    fun detailLength(header: ByteArray): Int {
        if (header.size != REPLY_SIZE || header[0].toInt() != STATUS_OK ||
            header[1].toInt() != VERSION || header[4].toInt() != 0
        ) return 0
        val length = (header[2].toInt() and 0xff) or ((header[3].toInt() and 0xff) shl 8)
        return length.takeIf { it in 1..MAX_DETAIL } ?: 0
    }

    /** Decode only complete UTF-8 frames; replacement characters would hide corruption. */
    fun decodeDetail(header: ByteArray, body: ByteArray): String? {
        val length = detailLength(header)
        if (length == 0 || body.size != length) return null
        return try {
            body.decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            null
        }
    }

    fun decode(bytes: ByteArray): BuiltinZygiskReply? {
        if (bytes.size != REPLY_SIZE || bytes[1].toInt() != VERSION || bytes[0].toInt() !in 0..3) return null
        if (bytes[2].toInt() !in 0..1 || bytes[3].toInt() !in 0..1) return null
        val runtime = BuiltinZygiskRuntime.entries.getOrNull(bytes[4].toInt()) ?: return null
        return BuiltinZygiskReply(bytes[0].toInt(), BuiltinZygiskState(bytes[2].toInt() == 1, bytes[3].toInt() == 1, runtime))
    }
}