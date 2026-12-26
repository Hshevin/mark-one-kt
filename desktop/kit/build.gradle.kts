plugins { kotlin("multiplatform") }

kotlin {
    macosArm64()
    mingwX64()
    linuxX64()
    sourceSets {
        commonMain {
            kotlin.srcDir("../../shared/src/commonMain/kotlin")
            kotlin.include("com/rheniumnote/kit/**",
                "com/rheniumnote/core/geometry/Pt.kt", "com/rheniumnote/core/geometry/Rect.kt",
                "com/rheniumnote/core/model/Rgba.kt")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
