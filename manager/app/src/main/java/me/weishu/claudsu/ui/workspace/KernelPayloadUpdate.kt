package me.weishu.claudsu.ui.workspace

/**
 * Manager releases and embedded LKM releases are independent version streams.
 *
 * The version code alone is not enough: rebuilding the kernel hooks without bumping the
 * embedded kernel version leaves the phone running a module that is older than the one
 * inside the APK, and the update banner never appears. The source hash catches exactly
 * that case. Both hashes have to be known before it is used, so a kernel that cannot
 * report its hash keeps the version-only behaviour.
 */
fun hasNewerBundledKernel(
    isManager: Boolean,
    lkmMode: Boolean?,
    bundled: Boolean,
    runningVersion: Long?,
    embeddedVersion: Long?,
    lateLoad: Boolean,
    uapiMismatch: Boolean,
    runningSourceHash: String? = null,
    embeddedSourceHash: String? = null,
): Boolean {
    if (!isManager || lkmMode != true || !bundled || lateLoad || uapiMismatch) return false
    if (runningVersion == null || runningVersion <= 0) return false
    if (embeddedVersion == null || embeddedVersion <= 0) return false
    if (embeddedVersion > runningVersion) return true
    return runningSourceHash != null && embeddedSourceHash != null && runningSourceHash != embeddedSourceHash
}
