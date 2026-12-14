package me.weishu.claudsu.data.identity

import me.weishu.claudsu.ui.util.getRootShell

/** Construction is side-effect free; the caller supplies the APK native-library path. */
class RootDeviceIdentityTransport(private val daemonPath: String) : DeviceIdentityTransport {
    override fun execute(arguments: List<String>): DeviceIdentityCommandResult {
        // Android toybox bounds the child process, rather than merely timing out a waiting coroutine.
        val command = listOf("/system/bin/toybox", "timeout", "20").joinToString(" ") {
            DeviceIdentityProtocol.shellQuote(it)
        } + " " + DeviceIdentityProtocol.command(daemonPath, arguments)
        // The optional cpuinfo mount must be visible outside the manager private mount namespace.
        val shell = getRootShell(globalMnt = true)
        if (!shell.isRoot) throw DeviceIdentityRootRequiredException()
        val out = ArrayList<String>()
        val err = ArrayList<String>()
        val result = shell.newJob().add(command).to(out, err).exec()
        return DeviceIdentityCommandResult(result.code, out.joinToString("\n"), err.joinToString("\n"))
    }
}
