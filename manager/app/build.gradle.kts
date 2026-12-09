@file:Suppress("UnstableApiUsage")

import com.google.protobuf.gradle.id

plugins {
    alias(libs.plugins.agp.app)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.lsplugin.apksign)
    alias(libs.plugins.protobuf)
    alias(libs.plugins.compose.screenshot)
    alias(libs.plugins.paparazzi)
    id("kotlin-parcelize")
}

val androidCompileSdkVersion = rootProject.extra["androidCompileSdkVersion"] as Int
val androidCompileSdkVersionMinor = rootProject.extra["androidCompileSdkVersionMinor"] as Int
val androidCompileNdkVersion = rootProject.extra["androidCompileNdkVersion"] as String
val androidBuildToolsVersion = rootProject.extra["androidBuildToolsVersion"] as String
val androidMinSdkVersion = rootProject.extra["androidMinSdkVersion"] as Int
val androidTargetSdkVersion = rootProject.extra["androidTargetSdkVersion"] as Int
val androidSourceCompatibility = rootProject.extra["androidSourceCompatibility"] as JavaVersion
val androidTargetCompatibility = rootProject.extra["androidTargetCompatibility"] as JavaVersion
val managerVersionCode = rootProject.extra["managerVersionCode"] as Int
val managerVersionName = rootProject.extra["managerVersionName"] as String

val isPrBuild = project.findProperty("IS_PR_BUILD")?.toString()?.toBoolean() ?: false
val defaultManagerPackageName = if (isPrBuild) "me.weishu.claudsu.pr" else "me.weishu.claudsu"
val defaultManagerName = if (isPrBuild) "LumiSU PR" else "LumiSU"
val managerPackageName = project.findProperty("CSU_PACKAGE_NAME")?.toString() ?: defaultManagerPackageName
val managerName = project.findProperty("CSU_NAME")?.toString() ?: defaultManagerName

apksign {
    storeFileProperty = "KEYSTORE_FILE"
    storePasswordProperty = "KEYSTORE_PASSWORD"
    keyAliasProperty = "KEY_ALIAS"
    keyPasswordProperty = "KEY_PASSWORD"
}

protobuf {
    protoc {
        artifact = libs.protobuf.protoc.get().toString()
    }
    generateProtoTasks {
        ofNonTest().forEach { task ->
            task.builtins {
                id("java") {
                    option("lite")
                }
                id("kotlin") {
                    option("lite")
                }
            }
        }
    }
}

val baseCFlags = listOf(
    "-Wall", "-Qunused-arguments", "-fvisibility=hidden", "-fvisibility-inlines-hidden",
    "-fno-exceptions", "-fno-stack-protector", "-fomit-frame-pointer",
    "-Wno-builtin-macro-redefined", "-Wno-unused-value", "-D__FILE__=__FILE_NAME__"
)
val baseCppFlags = baseCFlags + "-fno-rtti"

android {
    namespace = "me.weishu.claudsu"

    // Offline UI verification: the screenshot test source set renders @Preview composables with
    // layoutlib, so the whole UI matrix can be checked without a device.
    experimentalProperties["android.experimental.enableScreenshotTest"] = true

    buildTypes {
        debug {
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DCMAKE_CXX_FLAGS_DEBUG=-Og", "-DCMAKE_C_FLAGS_DEBUG=-Og")
                }
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            vcsInfo.include = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            externalNativeBuild {
                cmake {
                    arguments += "-DDEBUG_SYMBOLS_PATH=${layout.buildDirectory.get().asFile.absolutePath}/symbols"
                    arguments += "-DCMAKE_BUILD_TYPE=Release"

                    val releaseFlags = listOf(
                        "-flto", "-ffunction-sections", "-fdata-sections", "-Wl,--gc-sections",
                        "-fno-unwind-tables", "-fno-asynchronous-unwind-tables", "-Wl,--exclude-libs,ALL"
                    )
                    val configFlags = listOf("-Oz", "-DNDEBUG").joinToString(" ")

                    cppFlags += releaseFlags
                    cFlags += releaseFlags

                    arguments += listOf(
                        "-DCMAKE_CXX_FLAGS_RELEASE=$configFlags",
                        "-DCMAKE_C_FLAGS_RELEASE=$configFlags",
                        "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,--icf=all -s -Wl,--hash-style=sysv -Wl,-z,norelro"
                    )
                }
            }
        }
    }

    buildFeatures {
        aidl = true
        buildConfig = true
        resValues = true
        compose = true
        prefab = true
    }

    packaging {
        dex {
            useLegacyPackaging = true
        }
        jniLibs {
            useLegacyPackaging = true
            excludes += "lib/*/libandroidx.graphics.path.so"
            // The temporary-root page ships third-party ELFs (a kernel-race engine
            // and its ksud) inside jniLibs. AGP would strip their sections, which
            // changes their bytes: the engine hard-codes ksud size 6402736, and the
            // asset catalogue pins every payload's sha256. Keep them intact.
            keepDebugSymbols += "**/libcve98260.so"
            keepDebugSymbols += "**/libksud.so"
            keepDebugSymbols += "**/libksu_*.so"
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    androidResources {
        generateLocaleConfig = true
    }
    compileSdk {
        version =
            release(androidCompileSdkVersion) {
                minorApiLevel = androidCompileSdkVersionMinor
            }
    }
    buildToolsVersion = androidBuildToolsVersion
    ndkVersion = androidCompileNdkVersion

    defaultConfig {
        minSdk = androidMinSdkVersion
        targetSdk = androidTargetSdkVersion
        versionCode = managerVersionCode
        versionName = managerVersionName
        applicationId = managerPackageName

        buildConfigField("boolean", "IS_PR_BUILD", isPrBuild.toString())
        val payloadBuild = groovy.json.JsonSlurper().parse(rootProject.projectDir.parentFile.resolve("claudsu-build.json")) as Map<*, *>
        // The module's own counter, not the manager's: an APK-only release must not look
        // like a kernel that needs re-flashing.
        val payloadVersion = ((payloadBuild["kernel_version_code"] ?: payloadBuild["version_code"]) as Number).toLong()
        buildConfigField("long", "EMBEDDED_KERNEL_VERSION_CODE", "${payloadVersion}L")
        // The source tree hash the bundled module was built from.  It cannot live in
        // claudsu-build.json: that file is part of the hash, so writing the hash back
        // would change the hash.  build-apk.ps1 passes it in after computing it.
        val embeddedSourceHash = project.findProperty("csuSourceHash")?.toString().orEmpty()
        buildConfigField("String", "EMBEDDED_KERNEL_SOURCE_HASH", "\"$embeddedSourceHash\"")
        val channel = rootProject.extra["managerChannel"] as String
        buildConfigField("String", "CHANNEL", "\"$channel\"")
        // The update server comes from claudsu-build.json, so a fork points at its own.
        buildConfigField(
            "String",
            "UPDATE_API_BASE",
            "\"${rootProject.extra["managerUpdateApi"]}\"",
        )
        // The GitHub repository whose releases double as the update feed. The version code,
        // checksum and size travel in the release body, so nothing here references itself.
        buildConfigField(
            "String",
            "UPDATE_API_GITHUB",
            "\"${rootProject.extra["managerUpdateApiGitHub"]}\"",
        )
        resValue("string", "app_name", managerName)

        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=none"
                cFlags += baseCFlags + "-std=c2x"
                cppFlags += baseCppFlags + "-std=c++2b"
            }
        }

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = androidSourceCompatibility
        targetCompatibility = androidTargetCompatibility
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) {
        it.packaging.resources.excludes.addAll(listOf("META-INF/**", "kotlin/**", "**.bin"))
    }
}

base {
    archivesName.set(
        "${managerName.replace(" ", "_")}_${managerVersionName}_${managerVersionCode}"
    )
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.splashscreen)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)

    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)

    screenshotTestImplementation(platform(libs.androidx.compose.bom))
    screenshotTestImplementation(libs.androidx.compose.ui.tooling)
    screenshotTestImplementation(libs.androidx.compose.ui.tooling.preview)

    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.robolectric)
    testImplementation(libs.paparazzi)
    testImplementation(libs.junit)

    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigationevent.compose)

    implementation(libs.com.github.topjohnwu.libsu.core)
    implementation(libs.com.github.topjohnwu.libsu.service)
    implementation(libs.com.github.topjohnwu.libsu.io)

    implementation(libs.dev.rikka.rikkax.parcelablelist)

    // Temporary-root page: the exploit engine has to run as shell uid (2000);
    // the app's own untrusted_app domain + seccomp blocks kernel-race payloads.
    implementation(libs.dev.rikka.shizuku.api)
    implementation(libs.dev.rikka.shizuku.provider)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    implementation(libs.commonmark.ext.autolink)
    implementation(libs.commonmark.ext.task.list.items)

    implementation(libs.androidx.webkit)

    // Liquid glass: the glass skin draws its controls with this project's backdrop,
    // not with a hand-rolled translucent rectangle.
    implementation(libs.kyant.backdrop)
    implementation(libs.kyant.shapes)

    implementation(libs.lsposed.cxx)

    implementation(libs.hiddenapibypass)

    implementation(libs.miuix.ui)
    implementation(libs.miuix.icons)
    implementation(libs.miuix.nav)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.blur)

    // COUI backs the fourth theme. coui-blur is intentionally absent: its AAR is minSdk 33
    // and this app ships 31. See the note in gradle/libs.versions.toml.
    implementation(libs.coui.ui)
    implementation(libs.coui.preference)
    implementation(libs.coui.icons)
    implementation(libs.coui.nav)

    implementation(platform(libs.okhttp.bom))
    implementation(libs.okhttp)

    implementation(libs.material.kolor)

    implementation(libs.appiconloader)

    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.protobuf.kotlin.lite)

    testImplementation(libs.junit)
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
        )
    }
}

// No bypass: an APK may never silently include an old/precompiled LKM daemon.
val verifyClaudSuLkm by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir.parentFile)
    commandLine("python3", "scripts/verify_lkm_provenance.py", "--arch", "aarch64", "--jni", "manager/app/src/main/jniLibs/arm64-v8a/libcsud.so")
    outputs.upToDateWhen { false }
    // The daemon, the 16 LKMs and both csuinit builds are pinned to a hash of the
    // whole source tree, so *any* manager edit makes this task stale until the Rust
    // side is rebuilt (csuinit -> all LKM -> csud). That is the point of the gate.
    // Local builds on a machine without the Rust toolchain can opt out explicitly
    // with -PcsuSkipProvenance; nothing shipped that way may be called verified.
    val skip = project.hasProperty("csuSkipProvenance")
    if (skip) {
        logger.warn("WARNING: -PcsuSkipProvenance is set. The LKM provenance gate is SKIPPED; " +
            "libcsud.so and the bundled modules were NOT validated against this source tree.")
    }
    onlyIf { !skip }
}
tasks.configureEach {
    if (name.startsWith("merge") && (name.endsWith("NativeLibs") || name.endsWith("JniLibFolders")) || name.startsWith("package") && (name.endsWith("Debug") || name.endsWith("Release"))) {
        dependsOn(verifyClaudSuLkm)
    }
}