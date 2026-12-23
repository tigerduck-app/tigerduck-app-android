package org.ntust.app.tigerduck.files

/**
 * The language a source file is written in, by its name: the iPhone's table (tigerduck-app#1238),
 * under highlight.js's names for the languages. No web page is one: `FileViewing` shares those.
 * Markdown isn't one here, as Android renders it.
 */
object SourceLanguages {

    /** The language [fileName] says, or null for a file that isn't known source code by its name. */
    fun named(fileName: String): String? {
        val name = fileName.lowercase()
        return BY_NAME[name] ?: BY_EXTENSION[name.substringAfterLast('.', missingDelimiterValue = "")]
    }

    /** [named], with [text] deciding what the name leaves open. */
    fun of(fileName: String, text: String): String? =
        named(fileName).let { if (it == "matlab" && isObjectiveC(text)) "objectivec" else it }

    /** MATLAB and Objective-C share `.m`; course files are mostly MATLAB. */
    private fun isObjectiveC(text: String): Boolean {
        val head = text.take(4_000)
        return listOf("#import", "#include", "@interface", "@implementation").any { it in head }
    }

    private val BY_NAME = mapOf("makefile" to "makefile", "gnumakefile" to "makefile", "dockerfile" to "dockerfile")

    private val BY_EXTENSION: Map<String, String> = listOf(
        "c" to "c h",
        "cpp" to "cpp cc cxx c++ hpp hh hxx",
        "arduino" to "ino", "csharp" to "cs", "java" to "java", "kotlin" to "kt kts", "scala" to "scala",
        "swift" to "swift", "matlab" to "m", "objectivec" to "mm", "go" to "go", "rust" to "rs", "dart" to "dart",
        "python" to "py pyw", "ruby" to "rb", "php" to "php", "perl" to "pl pm", "lua" to "lua",
        "r" to "r", "julia" to "jl", "haskell" to "hs", "elixir" to "ex exs", "erlang" to "erl",
        "clojure" to "clj", "lisp" to "lisp lsp el", "elm" to "elm", "nix" to "nix", "awk" to "awk",
        "javascript" to "js mjs cjs jsx", "typescript" to "ts tsx", "css" to "css", "scss" to "scss", "less" to "less",
        "json" to "json ipynb", "yaml" to "yaml yml", "toml" to "toml", "xml" to "xml",
        "bash" to "sh bash zsh", "sql" to "sql", "graphql" to "graphql", "protobuf" to "proto",
        "latex" to "tex", "diff" to "diff patch",
        "gradle" to "gradle", "vbnet" to "vb", "basic" to "bas", "delphi" to "pas", "applescript" to "applescript",
    ).flatMap { (language, extensions) -> extensions.split(' ').map { it to language } }.toMap()

    /** Every language a name can say, for the check that each has a grammar. */
    val all: Set<String> = BY_EXTENSION.values.toSet() + BY_NAME.values + "objectivec"
}
