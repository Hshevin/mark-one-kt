import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest

plugins {
    kotlin("multiplatform")
    `maven-publish`
}

allprojects {
    group = "io.github.hshevin"
    version = "0.1.0-SNAPSHOT"
}

val linuxRoot = providers.gradleProperty("linuxSysroot").map { file(it).absolutePath }.orElse("").get()
val framework = listOf("core", "design", "workspace", "documents", "integration")

// Sibling KLIBs use a shared implementation protocol. Reject mixed releases at
// resolution time, including when an application brings a second module transitively.
// Constraints never introduce a dependency on an otherwise unused feature.
val family = framework.map { "marki-$it" } + name
for (member in listOf(project) + framework.map { project(":marki-$it") }) {
    member.plugins.withId("org.jetbrains.kotlin.multiplatform") {
        val revision = member.version.toString()
        for (sibling in family) if (sibling != member.name) {
            member.dependencies.constraints.add("commonMainApi", "${member.group}:$sibling") {
                version { strictly(revision) }
                because("MarkI modules share a versioned implementation protocol")
            }
        }
    }
}

// Keep the original project and Maven coordinate as the distribution. Its own
// tests use only the same published Kotlin contracts as an application.
kotlin {
    for (target in listOf(macosArm64(), mingwX64(), linuxX64())) {
        target.binaries.withType<TestExecutable>().configureEach {
            outputDirectoryProperty.set(layout.buildDirectory.dir("bin/${target.name}/assemblyTest"))
        }
        val suffix = target.name.replaceFirstChar(Char::uppercaseChar)
        tasks.named("linkDebugTest$suffix") { dependsOn(":marki-core:linkDebugTest$suffix") }
        // Keep :<target>Test --tests filters and the original test binary for
        // white-box regressions. The distribution suite is also runnable on its own.
        val suite = layout.buildDirectory.file("bin/${target.name}/debugTest/test." +
            if (target.name == "mingwX64") "exe" else "kexe")
        target.testRuns.create("assembly") { setExecutionSourceFrom(target.binaries.getTest(NativeBuildType.DEBUG)) }
        tasks.withType<KotlinNativeTest>().matching { it.name == "${target.name}Test" }.configureEach {
            dependsOn("linkDebugTest$suffix")
            executable(suite.map { it.asFile })
        }
    }
    sourceSets {
        configureEach { kotlin.setSrcDirs(listOf("modules/distribution/src/$name/kotlin")) }
        commonMain.dependencies { for (layer in framework) api(project(":marki-$layer")) }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

// A caller publishing only the root coordinate must still get the entire local graph.
tasks.named("publishToMavenLocal") {
    dependsOn(framework.map { ":marki-$it:publishToMavenLocal" })
}

// The linker searches the consumer's sysroot. No absolute library paths are stored in the klib.
for (consumer in listOf(project, project(":marki-core"), project(":sample"))) {
    consumer.plugins.withId("org.jetbrains.kotlin.multiplatform") {
        consumer.extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> {
            targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
                if (name == "linuxX64") binaries.all {
                    linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-Wl,--gc-sections",
                        "-L$linuxRoot/usr/lib/x86_64-linux-gnu", "-L$linuxRoot/usr/lib64", "-L$linuxRoot/usr/lib")
                }
            }
        }
    }
}

apply(from = "gradle/layers.gradle.kts")

// Check the production inputs actually assigned to each compiler. A new file must
// neither fall between source roots nor silently be compiled in multiple modules.
val layerSources = framework.associateWith { layer ->
    val selected = objects.fileCollection()
    val module = project(":marki-$layer")
    module.plugins.withId("org.jetbrains.kotlin.multiplatform") {
        module.extensions.getByType<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension>()
            .sourceSets.configureEach { if (name.endsWith("Main")) selected.from(kotlin) }
    }
    selected
}
val checkMarkIBoundary by tasks.registering {
    dependsOn("checkMarkILayers")
    group = "verification"
    description = "Check MarkI and standalone sample for dependencies on application code."
    val production = fileTree("src") { include("*Main/kotlin/**/*.kt") }
    val sources = files(production, fileTree("sample/src") { include("*Main/kotlin/**/*.kt") },
        fileTree("modules/distribution/src") { include("*Main/kotlin/**/*.kt") })
    inputs.files(sources)
    for ((name, files) in layerSources) inputs.files(files).withPropertyName(name)
    val base = file("src").canonicalFile.toPath()
    doLast {
        val remaining = production.files.mapTo(mutableSetOf()) { it.canonicalFile }
        for ((layer, owned) in layerSources) for (file in owned.files) {
            val source = file.canonicalFile
            check(source.toPath().startsWith(base) && remaining.remove(source)) {
                "Duplicate or external production source in $layer: $source"
            }
        }
        check(remaining.isEmpty()) { "Unassigned production sources: $remaining" }
        val prefixes = listOf("kotlin.", "kotlinx.cinterop.", "platform.", "io.github.hshevin.marki.")
        // Reject the retired Core declarations, not strings, comments or Ui.button.
        val retiredType = Regex("""^(?:public |open |data |sealed )*(?:class|interface|object|typealias) (?:ListView|MenuState|Colors|TabStrip|TabStripStyle|TabItem|TabSlot|TabHit|SplitPane)\b""")
        val retiredAction = Regex("""^(?:public )?fun (Scene\.)?(?:button|submitButton)\s*\(""")
        for (source in sources.files) {
            val lines = source.readLines()
            if (lines.any { it == "package io.github.hshevin.marki" }) {
                for (line in lines) {
                    val action = retiredAction.find(line.trimStart())
                    check(!retiredType.containsMatchIn(line) &&
                        (action == null || source.name != "Scene.kt" && action.groupValues[1].isEmpty())) {
                        "Retired Core control in $source: ${line.trim()}"
                    }
                }
            }
            val imports = lines.map { it.trim() }.filter { it.startsWith("import ") }
            for (line in imports) {
                val name = line.removePrefix("import ").substringBefore(' ')
                check(prefixes.any { name.startsWith(it) }) {
                    "Unexpected import in ${source.name}: $name"
                }
            }
        }
    }
}
tasks.named("check") { dependsOn(checkMarkIBoundary) }
allprojects {
    tasks.matching { it.name.startsWith("compileKotlin") }.configureEach { dependsOn(checkMarkIBoundary) }
}
