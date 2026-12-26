plugins { kotlin("multiplatform") }

kotlin {
    for (target in listOf(macosArm64(), mingwX64(), linuxX64())) {
        target.binaries.executable {
            baseName = "KitSample"
            entryPoint = "sample.main"
        }
    }
    sourceSets {
        commonMain.dependencies { implementation(project(":")) }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
