package net.sitekings.hermeshq.chat

/** A code block's language as its card's label says it (upstream `CodeLanguage`): "py" → "Python"; plain text, none. */
object CodeLanguage {
    private val names = mapOf(
        "py" to "Python",
        "python" to "Python",
        "js" to "JavaScript",
        "javascript" to "JavaScript",
        "jsx" to "JSX",
        "ts" to "TypeScript",
        "typescript" to "TypeScript",
        "tsx" to "TSX",
        "sh" to "Shell",
        "bash" to "Shell",
        "zsh" to "Shell",
        "shell" to "Shell",
        "console" to "Shell",
        "json" to "JSON",
        "yaml" to "YAML",
        "yml" to "YAML",
        "toml" to "TOML",
        "html" to "HTML",
        "css" to "CSS",
        "sql" to "SQL",
        "md" to "Markdown",
        "markdown" to "Markdown",
        "swift" to "Swift",
        "go" to "Go",
        "rust" to "Rust",
        "rs" to "Rust",
        "rb" to "Ruby",
        "ruby" to "Ruby",
        "java" to "Java",
        "kotlin" to "Kotlin",
        "kt" to "Kotlin",
        "c" to "C",
        "cpp" to "C++",
        "c++" to "C++",
        "cs" to "C#",
        "csharp" to "C#",
        "php" to "PHP",
        "diff" to "Diff",
        "xml" to "XML",
        "dockerfile" to "Dockerfile",
        "make" to "Makefile",
        "makefile" to "Makefile",
        "graphql" to "GraphQL",
        "lua" to "Lua",
        "r" to "R",
        "ini" to "INI",
        "env" to "Env",
        "hcl" to "HCL",
        "tf" to "Terraform",
        "terraform" to "Terraform",
        "csv" to "CSV",
        "tsv" to "TSV",
        "objective-c" to "Objective-C",
        "objectivec" to "Objective-C",
        "objc" to "Objective-C",
        "objective-c++" to "Objective-C++",
        "objc++" to "Objective-C++",
        "objcpp" to "Objective-C++",
        "hpp" to "C++",
        "cc" to "C++",
        "cxx" to "C++",
        "scss" to "SCSS",
        "sass" to "Sass",
        "less" to "Less",
        "vue" to "Vue",
        "svelte" to "Svelte",
        "jsonc" to "JSONC",
        "json5" to "JSON5",
        "jsonl" to "JSONL",
        "ndjson" to "NDJSON",
        "mjs" to "JavaScript",
        "cjs" to "JavaScript",
        "mts" to "TypeScript",
        "cts" to "TypeScript",
        "powershell" to "PowerShell",
        "ps1" to "PowerShell",
        "pwsh" to "PowerShell",
        "bat" to "Batch",
        "cmd" to "Batch",
        "proto" to "Protocol Buffers",
        "protobuf" to "Protocol Buffers",
        "gql" to "GraphQL",
        "svg" to "SVG",
        "tex" to "LaTeX",
        "latex" to "LaTeX",
        "cmake" to "CMake",
        "ocaml" to "OCaml",
        "ml" to "OCaml",
        "matlab" to "MATLAB",
        "fs" to "F#",
        "fsharp" to "F#",
        "vb" to "VB",
        "asm" to "Assembly",
        "wasm" to "WebAssembly",
        "wat" to "WebAssembly",
        "http" to "HTTP",
        "applescript" to "AppleScript",
        "kts" to "Kotlin",
        "hs" to "Haskell",
        "ex" to "Elixir",
        "exs" to "Elixir",
        "erl" to "Erlang",
        "clj" to "Clojure",
        "sol" to "Solidity",
        "erb" to "ERB",
        "ejs" to "EJS",
        "mdx" to "MDX",
        "rst" to "reStructuredText",
        "adoc" to "AsciiDoc",
        "psql" to "SQL",
        "pgsql" to "SQL",
        "mysql" to "SQL",
        "plsql" to "PL/SQL",
        "tsql" to "T-SQL",
        "jsonnet" to "Jsonnet",
        "nginx" to "Nginx",
        "regex" to "Regex",
    )
    private val plain = setOf("text", "plain", "plaintext", "txt", "none", "output", "log")
    private val shape = Regex("^[a-z][\\w+#.-]{0,15}$")

    fun label(raw: String?): String? {
        val tag = (raw ?: "").trim().split(' ').firstOrNull()?.lowercase() ?: ""
        if (tag.isEmpty() || tag in plain) return null
        names[tag]?.let { return it }
        return if (shape.matches(tag)) tag.replaceFirstChar { it.uppercase() } else null
    }
}

/** A light syntax colouring for code cards: comments, strings, numbers and common keywords. */
object CodeHighlight {
    enum class Kind { KEYWORD, STRING, COMMENT, NUMBER }
    data class Span(val start: Int, val end: Int, val kind: Kind)

    private val keywords = setOf(
        "if", "else", "elif", "for", "while", "do", "return", "func", "function", "def", "class", "struct", "enum", "let", "var", "val",
        "const", "import", "from", "export", "package", "public", "private", "protected", "static", "final", "try", "catch", "except",
        "finally", "throw", "throws", "raise", "new", "in", "is", "as", "async", "await", "fun", "object", "interface", "extends",
        "implements", "true", "false", "null", "nil", "None", "True", "False", "self", "this", "switch", "case", "default", "break",
        "continue", "then", "fi", "done", "esac", "echo", "export", "with", "yield", "lambda", "pass", "and", "or", "not", "SELECT",
        "FROM", "WHERE", "INSERT", "UPDATE", "DELETE", "JOIN", "ORDER", "BY", "GROUP", "LIMIT", "select", "from", "where",
    )
    private val hashComments = setOf("Python", "Shell", "Ruby", "YAML", "TOML", "R", "Makefile", "Dockerfile", "PowerShell", "Perl", "Elixir", "INI", "Env", "Nginx")

    fun spans(code: String, language: String?): List<Span> {
        if (code.length > 40_000) return emptyList()
        val out = ArrayList<Span>()
        val hash = language in hashComments
        val slash = !hash || language == null
        var i = 0
        val n = code.length
        while (i < n) {
            val c = code[i]
            when {
                (hash && c == '#') || (slash && c == '/' && i + 1 < n && code[i + 1] == '/') || (language == "SQL" && c == '-' && i + 1 < n && code[i + 1] == '-') -> {
                    val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                    out += Span(i, end, Kind.COMMENT); i = end
                }
                slash && c == '/' && i + 1 < n && code[i + 1] == '*' -> {
                    val end = code.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                    out += Span(i, end, Kind.COMMENT); i = end
                }
                c == '"' || c == '\'' || c == '`' -> {
                    var j = i + 1
                    while (j < n && code[j] != c && code[j] != '\n') { if (code[j] == '\\') j++; j++ }
                    val end = (j + 1).coerceAtMost(n)
                    out += Span(i, end, Kind.STRING); i = end
                }
                c.isDigit() && (i == 0 || !code[i - 1].isLetterOrDigit() && code[i - 1] != '_') -> {
                    var j = i
                    while (j < n && (code[j].isLetterOrDigit() || code[j] == '.' || code[j] == '_')) j++
                    out += Span(i, j, Kind.NUMBER); i = j
                }
                c.isLetter() || c == '_' -> {
                    var j = i
                    while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                    if (code.substring(i, j) in keywords) out += Span(i, j, Kind.KEYWORD)
                    i = j
                }
                else -> i++
            }
        }
        return out
    }
}
