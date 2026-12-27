plugins { kotlin("multiplatform") }

kotlin {
    for (target in listOf(macosArm64(), mingwX64(), linuxX64())) {
        target.binaries.executable {
            baseName = "MarkISample"
            entryPoint = "sample.main"
            if (target.name == "mingwX64") linkerOpts("-Wl,--subsystem,windows")
        }
        target.binaries.executable("workspace") {
            baseName = "MarkIStudio"
            entryPoint = "sample.workspace.main"
            if (target.name == "mingwX64") linkerOpts("-Wl,--subsystem,windows")
        }
    }
    sourceSets {
        commonMain.dependencies { implementation(project(":")) }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

tasks.register<Sync>("bundleMac") {
    dependsOn("linkReleaseExecutableMacosArm64")
    val app = layout.buildDirectory.dir("MarkI Notes.app")
    from("Info.plist") { into("Contents") }
    from(layout.buildDirectory.file("bin/macosArm64/releaseExecutable/MarkISample.kexe")) {
        into("Contents/MacOS")
        rename { "MarkISample" }
        filePermissions { unix("755") }
    }
    into(app)
    doLast {
        val path = app.get().asFile.absolutePath
        fun sign(vararg args: String) = check(ProcessBuilder("codesign", *args).inheritIO().start().waitFor() == 0)
        sign("--force", "--sign", "-", path)
        sign("--verify", "--strict", path)
    }
}
