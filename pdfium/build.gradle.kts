plugins {
    kotlin("multiplatform")
    `maven-publish`
}

group = "io.github.hshevin"
version = "0.1.0-SNAPSHOT"

val bridge = file("src/nativeInterop/cinterop")
kotlin {
    for (target in listOf(macosArm64(), linuxX64(), mingwX64())) {
        if (providers.gradleProperty("withPdfiumTests").isPresent) {
            val test = target.compilations["test"].defaultSourceSet.kotlin
            test.srcDir("src/withPdfiumTest/kotlin")
            test.srcDir(if (target.name == "mingwX64") "src/windowsHostTest/kotlin" else "src/posixHostTest/kotlin")
        }
        val main = target.compilations["main"]
        main.defaultSourceSet.kotlin.srcDir("src/bindingsMain/kotlin")
        val api = main.cinterops.create("markiPdf") {
            definitionFile.set(bridge.resolve("markiPdf.def"))
            includeDirs(bridge)
            extraOpts("-Xcompile-source", bridge.resolve("marki_pdf.c").absolutePath)
            for (arg in listOf("-xc", "-std=gnu11", "-O2", "-fvisibility=hidden", "-Wall", "-Wextra",
                "-Werror=implicit-function-declaration"))
                extraOpts("-Xsource-compiler-option", arg)
        }
        tasks.named(api.interopProcessingTaskName) {
            inputs.files(bridge.resolve("marki_pdf.h"), bridge.resolve("marki_pdf.c"))
        }
    }
    sourceSets {
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
