plugins {
    alias(libs.plugins.agp.app) apply false
    alias(libs.plugins.kotlin) apply false
    alias(libs.plugins.compose.compiler) apply false
}

extra["androidMinSdkVersion"] = 31
extra["androidTargetSdkVersion"] = 37
extra["androidCompileSdkVersion"] = 37
extra["androidCompileSdkVersionMinor"] = 0
extra["androidBuildToolsVersion"] = "37.0.0"
extra["androidCompileNdkVersion"] = libs.versions.ndk.get()
extra["androidSourceCompatibility"] = JavaVersion.VERSION_21
extra["androidTargetCompatibility"] = JavaVersion.VERSION_21
val claudBuild = groovy.json.JsonSlurper()
    .parse(rootDir.resolve("../claudsu-build.json")) as Map<*, *>

// The manager and the kernel module carry separate counters on purpose. The APK is
// versioned by channel - test builds are 1.0.x, stable builds are 0.1.x - while the
// module keeps `kernel_version_code`, so publishing a new manager never tells the owner
// to re-flash a boot image that is already current.
fun getVersionCode(): Int =
    ((claudBuild["manager_version_code"] ?: claudBuild["version_code"]) as Number).toInt()

fun getVersionName(): String = claudBuild["version_name"] as String

fun getChannel(): String = (claudBuild["channel"] as? String) ?: "test"

/** Where this build asks about updates. Empty means "this build has no update server". */
fun getUpdateApi(): String = (claudBuild["update_api"] as? String) ?: ""

/** `owner/repo` of the GitHub repository whose releases are the update feed. Empty means none. */
fun getUpdateApiGitHub(): String = (claudBuild["update_api_github"] as? String) ?: ""

fun getGitCommitCount(): Int {
    val process = Runtime.getRuntime().exec(arrayOf("git", "rev-list", "--count", "HEAD"))
    return process.inputStream.bufferedReader().use { it.readText().trim().toInt() }
}

fun getGitDescribe(): String {
    val process = Runtime.getRuntime().exec(arrayOf("git", "describe", "--tags", "--always"))
    return process.inputStream.bufferedReader().use { it.readText().trim() }
}

extra["managerVersionCode"] = getVersionCode()
extra["managerVersionName"] = getVersionName()
extra["managerChannel"] = getChannel()
extra["managerUpdateApi"] = getUpdateApi()
extra["managerUpdateApiGitHub"] = getUpdateApiGitHub()
