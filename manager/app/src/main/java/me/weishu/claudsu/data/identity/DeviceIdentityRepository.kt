package me.weishu.claudsu.data.identity

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A command exit code is not proof that every property or mount is active. */
data class DeviceIdentityCommandResult(val exitCode: Int, val stdout: String = "", val stderr: String = "") {
    fun requireSuccess() {
        if (exitCode != 0) throw DeviceIdentityCommandException(exitCode, stderr.ifBlank { stdout })
    }
}

class DeviceIdentityCommandException(val exitCode: Int, val detail: String) :
    Exception(detail.ifBlank { "identity command exited with $exitCode" })

class DeviceIdentityRootRequiredException : Exception("A root shell is required for device identity")

fun interface DeviceIdentityTransport {
    /** Called only from the repository IO dispatcher, including root-shell acquisition. */
    fun execute(arguments: List<String>): DeviceIdentityCommandResult
}

data class DeviceIdentityMutationResult(
    val status: DeviceIdentityStatus?,
    val commandError: Exception?,
    val statusError: Exception?,
) {
    val commandSucceeded: Boolean get() = commandError == null
}

class DeviceIdentityRepository(
    private val transport: DeviceIdentityTransport,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun status(): DeviceIdentityStatus = withContext(dispatcher) { readStatus() }

    suspend fun saveAndApply(config: DeviceIdentityConfig): DeviceIdentityMutationResult {
        val arguments = DeviceIdentityProtocol.setArguments(config)
        return mutate(arguments)
    }

    suspend fun disable(): DeviceIdentityMutationResult = mutate(listOf("disable"))

    private fun readStatus(): DeviceIdentityStatus {
        val result = transport.execute(listOf("status"))
        result.requireSuccess()
        return DeviceIdentityProtocol.parseStatus(result.stdout)
    }

    private suspend fun mutate(arguments: List<String>): DeviceIdentityMutationResult = withContext(dispatcher) {
        val commandError = captureError { transport.execute(arguments).requireSuccess() }
        var status: DeviceIdentityStatus? = null
        // Failed writes can still persist config or partially apply. Always read back independently.
        val statusError = captureError { status = readStatus() }
        DeviceIdentityMutationResult(status, commandError, statusError)
    }

    private inline fun captureError(block: () -> Unit): Exception? = try {
        block()
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        error
    }
}
