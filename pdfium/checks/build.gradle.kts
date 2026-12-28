plugins { kotlin("multiplatform") }

kotlin {
    for (target in listOf(macosArm64(), linuxX64(), mingwX64())) {
        val source = target.compilations["main"].defaultSourceSet
        if (target.name != "mingwX64") source.kotlin.srcDir("src/posixMain/kotlin")
        target.binaries.executable {
            if (target.name == "mingwX64") linkerOpts("-lshell32")
            baseName = "PdfConsumer"
            entryPoint = "consumer.main"
        }
    }
    sourceSets {
        commonMain.dependencies { implementation("io.github.hshevin:mark-one-kt-pdfium:0.1.0-SNAPSHOT") }
    }
}
