// Cheap feedback even before compiling all native targets. The workspace and Core
// share a package: forbid references to workspace declarations without imports too.
val sources = fileTree("src") { include("*Main/kotlin/**/*.kt") }

tasks.register("checkMarkILayers") {
    group = "verification"
    description = "Check dependency direction between Core, Design, Workspace and Integration."
    inputs.files(sources)
    doLast {
        val root = "io.github.hshevin.marki"
        fun layer(file: File): String {
            val path = file.invariantSeparatorsPath.substringAfter("/kotlin/io/github/hshevin/marki/")
            return when {
                path.startsWith("design/") -> "Design"
                path.startsWith("integration/") -> "Integration"
                path.startsWith("workspace/") -> "Workspace"
                path.startsWith("documents/") -> "Documents"
                else -> "Core"
            }
        }
        val declaration = Regex("""(?m)^(?:(?:internal|public|enum|data|sealed|abstract|value) )*(?:class|interface|object|typealias) (\w+)""")
        val workspace = sources.files.filter { layer(it) == "Workspace" }
            .flatMap { file -> declaration.findAll(file.readText()).map { it.groupValues[1] } }
            .plus(listOf("snapDrag", "snapGuides")).toSet()
        val owner = Regex("""\b(""" + workspace.joinToString("|") + """|workspace(?=\s*[({]))\b""")
        val comments = Regex("""(?s)/\*.*?\*/|//[^\n]*""")
        for (source in sources) {
            val from = layer(source)
            val code = source.readText().replace(comments, "")
            if (from == "Integration") continue
            check("$root.integration" !in code) { "$from cannot depend on Integration: $source" }
            if (from != "Design") check("$root.design" !in code) { "$from cannot depend on Design: $source" }
            if (from != "Workspace") {
                val reference = owner.find(code)
                check(reference == null) { "$from cannot reference Workspace symbol ${reference?.value}: $source" }
            }
        }
    }
}
