import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    kotlin("multiplatform")
    `maven-publish`
}

group = "io.github.hshevin"
version = "0.1.0-SNAPSHOT"

val bridge = file("src/nativeInterop/cinterop")
val winVersion = "1.0.2903.40"
val packageHash = "ef128016dd1e51c59178c827ed5b8aa3322c57afa8675d930f8109505542ad74"
val localPackage = providers.gradleProperty("webView2Sdk").map { file(it) }
val sdk = layout.buildDirectory.dir("webview2/$winVersion")
val offline = gradle.startParameter.isOffline
val linuxRoot = providers.gradleProperty("linuxSysroot").map { file(it).absolutePath }.orElse("").get()

fun gtkIncludes(): List<String> {
    if (linuxRoot.isNotEmpty()) {
        val headers = listOf("gtk-3.0", "glib-2.0", "cairo", "pango-1.0", "harfbuzz", "gdk-pixbuf-2.0", "atk-1.0")
        return headers.map { "-I$linuxRoot/usr/include/$it" } +
            listOf("--sysroot=$linuxRoot", "-I$linuxRoot/usr/lib/x86_64-linux-gnu/glib-2.0/include")
    }
    if (!System.getProperty("os.name").startsWith("Linux")) return emptyList()
    val flags = providers.exec { commandLine("pkg-config", "--cflags", "gtk+-3.0") }.standardOutput.asText.get()
    return listOf("--sysroot=/") + flags.trim().split(Regex("\\s+"))
}

// Only the optional Windows target needs this SDK. The runtime is supplied by the operating environment.
val prepareWebView2 by tasks.registering {
    inputs.property("sha256", packageHash)
    if (localPackage.isPresent) inputs.file(localPackage)
    outputs.dir(sdk)
    doLast {
        val base = "https://api.nuget.org/v3-flatcontainer/microsoft.web.webview2/$winVersion"
        val archive = localPackage.orNull ?: temporaryDir.resolve("sdk.nupkg").also { destination ->
            if (offline && !destination.exists()) error("Pass -PwebView2Sdk=/path/to/microsoft.web.webview2.$winVersion.nupkg for an offline Windows build")
            if (!offline) {
                val url = URI("$base/microsoft.web.webview2.$winVersion.nupkg").toURL()
                url.openStream().use { source -> destination.outputStream().use { source.copyTo(it) } }
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(archive.readBytes()).joinToString("") { "%02x".format(it) }
        check(digest == packageHash) { "Unexpected Microsoft.Web.WebView2 SDK archive" }
        val directory = sdk.get().asFile.apply { mkdirs() }
        ZipFile(archive).use { zip ->
            for (path in listOf("build/native/include/WebView2.h", "build/native/x64/WebView2Loader.dll", "LICENSE.txt")) {
                zip.getInputStream(zip.getEntry(path)).use { source ->
                    directory.resolve(path.substringAfterLast('/')).outputStream().use { source.copyTo(it) }
                }
            }
        }
    }
}

kotlin {
    for ((target, file) in listOf(macosArm64() to "apple.m", linuxX64() to "gtk.c", mingwX64() to "windows.cpp")) {
        val main = target.compilations["main"]
        main.defaultSourceSet.kotlin.srcDir("src/bindingsMain/kotlin")
        val lang = when (file) {
            "apple.m" -> listOf("-xobjective-c", "-fobjc-arc", "-fblocks")
            "windows.cpp" -> listOf("-std=c++17", "-fms-extensions", "-fno-rtti", "-fno-exceptions", "-I${sdk.get().asFile}")
            else -> listOf("-xc", "-std=gnu11", "-fPIC", "-Werror=implicit-function-declaration") + gtkIncludes()
        }
        if (file == "gtk.c") target.binaries.all {
            linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-Wl,--gc-sections",
                "-L$linuxRoot/usr/lib/x86_64-linux-gnu", "-L$linuxRoot/usr/lib64", "-L$linuxRoot/usr/lib")
        }
        val api = main.cinterops.create("engine") {
            definitionFile.set(bridge.resolve("web.def"))
            includeDirs(bridge)
            extraOpts("-Xcompile-source", bridge.resolve(file).absolutePath)
            for (flag in lang + listOf("-I$bridge", "-O2", "-Wall", "-Wextra", "-fvisibility=hidden"))
                extraOpts("-Xsource-compiler-option", flag)
        }
        tasks.named(api.interopProcessingTaskName) {
            inputs.files(bridge.resolve("web.h"), bridge.resolve(file))
            if (file == "windows.cpp") {
                dependsOn(prepareWebView2)
                inputs.files(bridge.resolve("EventToken.h"), sdk.map { it.file("WebView2.h") })
            }
        }
    }
    sourceSets {
        commonMain.dependencies { api("io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT") }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
