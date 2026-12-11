package me.weishu.claudsu.data.zygisk

/** Configured next-boot setting is not the same as observed runtime status. */
internal enum class BuiltinZygiskRuntime {
    Off, Pending, MonitorReady, LoaderReported, Conflict, Skipped, Failed
}

/**
 * Why a request never reached the boot daemon. These are local prerequisites, so
 * they can be reported even when the socket is unreachable -- previously every
 * one of them collapsed into a single "unavailable" line, which told the user
 * nothing about what to fix.
 */
internal enum class BuiltinZygiskBlocker {
    /** This process is not the crowned manager, so the socket refuses it. */
    NotManager,

    /** The running kernel predates the built-in engine. */
    KernelTooOld,

    /** Temporary-root loads have no boot monitor, so the engine is skipped. */
    LateLoad,

    /** Manager and kernel disagree on the supercall UAPI. */
    UapiMismatch,

    /** No daemon listening: userspace is missing or boot has not finished. */
    NoService,

    /** Something answered, but it was not the root-owned daemon. */
    RejectedPeer,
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

/** Result of one protocol exchange, keeping "never asked" separate from "answered". */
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

    /** Payload length carried by a detail reply header, clamped by the daemon. */
    fun detailLength(header: ByteArray): Int {
        if (header.size != REPLY_SIZE || header[1].toInt() != VERSION) return 0
        return (header[2].toInt() and 0xff) or ((header[3].toInt() and 0xff) shl 8)
    }

    fun decode(bytes: ByteArray): BuiltinZygiskReply? {
        if (bytes.size != REPLY_SIZE || bytes[1].toInt() != VERSION || bytes[0].toInt() !in 0..3) return null
        if (bytes[2].toInt() !in 0..1 || bytes[3].toInt() !in 0..1) return null
        val runtime = BuiltinZygiskRuntime.entries.getOrNull(bytes[4].toInt()) ?: return null
        return BuiltinZygiskReply(bytes[0].toInt(), BuiltinZygiskState(bytes[2].toInt() == 1, bytes[3].toInt() == 1, runtime))
    }
}