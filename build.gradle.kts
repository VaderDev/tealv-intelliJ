import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.4.20"
    id("org.jetbrains.intellij.platform") version "2.19.0"
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

// For a second OS building the same checkout (a Linux container on a Windows folder): its
// outputs can't share build/ with the host's. The other per-project dirs have stock properties.
providers.gradleProperty("tealBuildDir").orNull?.let { layout.buildDirectory = file(it) }

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

val lsp4ij = providers.gradleProperty("lsp4ijVersion").map { "com.redhat.devtools.lsp4ij:$it" }

dependencies {
    intellijPlatform {
        create(providers.gradleProperty("platformType"), providers.gradleProperty("platformVersion"))
        plugin(lsp4ij)
        bundledPlugin("org.jetbrains.plugins.textmate")
    }

    testImplementation(platform("org.junit:junit-bom:5.10.2"))
    // The server tests build and read JSON-RPC messages.
    testImplementation("com.google.code.gson:gson:2.11.0")
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // The platform's test logger (2025.1+) loads JUnit 4's TestRule even under JUnit 5
    testRuntimeOnly("junit:junit:4.13.2")
}

tasks.test {
    useJUnitPlatform()
    // Full message on the console: a server test's failure carries the server's stderr.
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Every forked JVM (tests, buildSearchableOptions, runIde) runs the platform's own system class loader, so CDS
// can't archive app classes and prints a warning saying so on each start. Nothing to fix.
tasks.configureEach {
    if (this is JavaForkOptions) jvmArgs("-Xlog:cds=off")
}

/**
 * Type-checks a Teal source set and compiles it to Lua (ADR 0002) with the vendored `tl`,
 * through scripts/teal-build.lua. Needs only `lua`.
 */
abstract class CompileTeal @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    /** scripts/teal-build.lua. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val driver: RegularFileProperty

    /** The vendored `tl`: tl.lua runs the build, tl.tl types `require("tl")`. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val tlDir: DirectoryProperty

    /** tlconfig.lua, for the compiler options. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val config: RegularFileProperty

    /** Every `.tl` file under it is checked; all but `.d.tl` compiled. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDir: DirectoryProperty

    /** Module search dirs besides [sourceDir]: checked when required, never compiled. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val includeDirs: ConfigurableFileCollection

    /** The resource root; the compiled modules land in its `teal-server/`, mirroring [sourceDir]. */
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Internal
    abstract val projectDir: DirectoryProperty

    /**
     * For the server itself: also write `tl_pin.lua` (the vendored tl version, the minimum
     * the server accepts at startup), `bundled/tl.lua`, and `files.txt` (every file under
     * `teal-server/`, which TealServerScripts extracts).
     */
    @get:Input
    abstract val serverFiles: Property<Boolean>

    private val windows = System.getProperty("os.name").startsWith("Windows")

    init {
        serverFiles.convention(false)
    }

    @TaskAction
    fun compile() {
        // Wiped first so a removed source leaves no stale Lua behind.
        val serverDir = outputDir.get().dir("teal-server").asFile
        serverDir.deleteRecursively()
        serverDir.mkdirs()

        val sourceRoot = sourceDir.get().asFile
        val sources = sourceRoot.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".tl") }
            .map { it.relativeTo(sourceRoot).invariantSeparatorsPath }
            .sorted()
            .toList()
        // The driver cannot create directories in plain Lua.
        sources.forEach { serverDir.resolve(it).parentFile.mkdirs() }

        val args = mutableListOf(
            relative(driver.get().asFile),
            "--tl", relative(tlDir.get().asFile),
            "--config", relative(config.get().asFile),
            "--source", relative(sourceRoot),
            "--output", serverDir.absolutePath,
        )
        includeDirs.forEach { args += listOf("--include", relative(it)) }
        if (serverFiles.get()) args += listOf("--pin", "tl_pin.lua")
        args += "--"
        args += sources
        // TL_PATH would override the driver's module search path.
        val env = toolEnvironment("lua").filterKeys { !it.equals("TL_PATH", ignoreCase = windows) }
        run(env, "lua", args, hint = "install Lua (5.1 to 5.5, or LuaJIT as `lua`)")

        if (serverFiles.get()) {
            tlDir.get().file("tl.lua").asFile.copyTo(serverDir.resolve("bundled/tl.lua"))
            val files = serverDir.walkTopDown()
                .filter { it.isFile }
                .map { it.relativeTo(serverDir).invariantSeparatorsPath }
                .sorted()
                .toList()
            serverDir.resolve("files.txt").writeText(files.joinToString("\n", postfix = "\n"))
        }
    }

    /** Driver arguments are project-relative, so diagnostics read `src/main/teal/x.tl:3:5: ...`. */
    private fun relative(file: File): String = file.relativeTo(projectDir.get().asFile).invariantSeparatorsPath

    /**
     * The environment to run [tool] with. A Gradle daemon started by an IDE launched from
     * the macOS Dock gets a minimal PATH (no /opt/homebrew/bin). When [tool] isn't on this
     * process's PATH, take PATH from a login shell, the way the plugin finds lua at runtime
     * (TealLuaRuntime).
     */
    private fun toolEnvironment(tool: String): Map<String, String> {
        val own = System.getenv()
        // No login shell to ask on Windows; the daemon's PATH is all there is.
        if (windows || find(tool, own) != null) return own
        val shell = loginShellEnvironment() ?: return own
        return own + shell.filterKeys { it == "PATH" }
    }

    /** The tool's path on [env]'s PATH. Windows tries each PATHEXT extension: `lua` -> lua.exe. */
    private fun find(tool: String, env: Map<String, String>): String? {
        val names = if (windows) {
            val extensions = variable(env, "PATHEXT")?.split(';')?.filter { it.isNotBlank() }
            (extensions ?: listOf(".exe", ".bat", ".cmd")).map { tool + it }
        } else {
            listOf(tool)
        }
        return variable(env, "PATH").orEmpty().split(File.pathSeparator)
            .flatMap { dir -> names.map { File(dir, it) } }
            .firstOrNull { it.isFile && it.canExecute() }
            ?.absolutePath
    }

    // Windows variable names are case-insensitive, but the System.getenv() map keeps
    // the system's spelling ("Path"); only System.getenv(name) ignores case.
    private fun variable(env: Map<String, String>, name: String): String? =
        env.entries.firstOrNull { it.key.equals(name, ignoreCase = windows) }?.value

    private fun loginShellEnvironment(): Map<String, String>? {
        val shell = System.getenv("SHELL")?.takeIf { it.isNotBlank() } ?: "/bin/zsh"
        return try {
            val process = ProcessBuilder(shell, "-lc", "env").redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val output = process.inputStream.bufferedReader().readText()
            if (!process.waitFor(10, TimeUnit.SECONDS) || process.exitValue() != 0) return null
            output.lineSequence().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        } catch (e: Exception) {
            null
        }
    }

    // ProcessBuilder resolves a bare command name against this process's PATH,
    // not the child's, so the tool is resolved against `env` here.
    // A .bat runs as is: CreateProcess wraps it in cmd.exe itself, an explicit `cmd /c` only adds a quoting layer.
    private fun run(env: Map<String, String>, tool: String, args: List<String>, hint: String) {
        val path = find(tool, env)
            ?: throw GradleException("`$tool` not found on PATH: $hint")
        val out = ByteArrayOutputStream()
        val result = try {
            exec.exec {
                commandLine(listOf(path) + args)
                environment = env
                workingDir = projectDir.get().asFile
                standardOutput = out
                errorOutput = out
                isIgnoreExitValue = true
            }
        } catch (e: Exception) {
            throw GradleException("cannot run $path: ${e.message}", e)
        }
        if (result.exitValue != 0) {
            throw GradleException("`${(listOf(tool) + args).joinToString(" ")}` failed:\n$out")
        }
    }
}

tasks.withType<CompileTeal>().configureEach {
    driver = layout.projectDirectory.file("scripts/teal-build.lua")
    tlDir = layout.projectDirectory.dir("third_party/tl")
    config = layout.projectDirectory.file("tlconfig.lua")
    projectDir = layout.projectDirectory
}

val compileTeal = tasks.register<CompileTeal>("compileTeal") {
    sourceDir = layout.projectDirectory.dir("src/main/teal")
    outputDir = layout.buildDirectory.dir("generated/teal")
    serverFiles = true
}

// The Lua unit tests, compiled against the server sources.
val compileTealTest = tasks.register<CompileTeal>("compileTealTest") {
    sourceDir = layout.projectDirectory.dir("src/test/teal")
    includeDirs.from(layout.projectDirectory.dir("src/main/teal"))
    outputDir = layout.buildDirectory.dir("generated/teal-test")
}

sourceSets.main {
    resources.srcDir(compileTeal)
}

sourceSets.test {
    resources.srcDir(compileTealTest)
}

intellijPlatform {
    // Plugin folder and zip name; rootProject.name is the display name and has spaces.
    projectName = "tealv-intellij"
    // Indexing settings pages starts a headless IDE, which needs system fonts; a bare container
    // has none, so it opts out with tealSearchableOptions=false (settings search then misses the page).
    buildSearchableOptions = providers.gradleProperty("tealSearchableOptions").map(String::toBoolean).orElse(true)
    pluginConfiguration {
        version = providers.gradleProperty("pluginVersion")
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            // No upper bound, so new IDE releases can install the plugin without a re-upload.
            untilBuild = provider { null }
        }
        changeNotes = """
            <ul>
                <li>0.12.0: Structure view, breadcrumbs and File Structure (Ctrl+F12) show a <code>.tl</code> file's records with their fields and nested types, its functions and methods, and its variables. Go to Symbol and Search Everywhere find them across the project. Rename refuses a new name that would change what another name means (shadowing it, or being shadowed) and says where. The add-require quick fix also finds a global type declared inside a block.</li>
                <li>0.11.1: Reformat Code spaces more: <code>a . b</code> -&gt; <code>a.b</code>, one space between words (<code>f "x"</code>) and between statements sharing a line, <code>-a</code> and <code>#t</code> hug their operand, <code>not (x)</code>, <code>a; b</code>, <code>string | integer</code> and <code>b?: T</code>.</li>
                <li>0.11.0: Enter below a block's header (<code>function f()</code>, <code>if a then</code>, <code>for ... do</code>, <code>record R</code>...) adds its <code>end</code> (<code>until</code> after <code>repeat</code>) when the block has none. Find Usages, rename and the add-require quick fix no longer read every project file on each use. Fixed: a renamed or retyped global kept its old definition.</li>
                <li>0.10.0: Debugging: a new Teal run configuration attaches to a host application running Teal and Lua under emmy_core, waiting for it to start if need be, with breakpoints, stepping and variables in <code>.tl</code> and <code>.lua</code> files; a breakpoint on a line where no code runs moves to the line that does. The debug adapter, emmylua_dap, is downloaded on first Debug. New Reformat Code (file or selection) for indentation and spacing, also in files with syntax errors, and the same indentation while typing: Enter indents the new line (between braces it opens an empty line inside them; below a <code>---</code> line it continues the doc comment), and <code>end</code>, <code>else</code>, <code>until</code> or a closing bracket typed on its own line moves back to its block. Hover and the completion popup show the declaration's doc comment, with Doxygen tags such as <code>@param</code> rendered. New highlight usages and rename across the project. Edits to other files, a checkout or a <code>tlconfig.lua</code> change reach diagnostics and colors without a save. Fixed: Find Usages missed closed files, and clicking inside a call's arguments highlighted the whole list as a brace.</li>
                <li>0.9.1: Built-in types (<code>string</code>, <code>integer</code>, <code>metatable&lt;T&gt;</code>...) and the standard library (<code>ipairs</code>, <code>setmetatable</code>...) get colors of their own, set on the new Settings | Editor | Color Scheme | Teal page. Type names take Class reference except where declared, and <code>require</code> shows as a keyword.</li>
                <li>0.9.0: Now Teal V by VaderDev, a fork of Spacylab's Teal plugin; uninstall that one, as both open <code>.tl</code> files. Needs only a Lua interpreter: <code>tl</code> 0.24.8 comes bundled, LuaRocks is no longer needed, and Lua 5.1 to 5.5 and LuaJIT all work, on Windows too. New Settings | Languages &amp; Frameworks | Teal page picks the interpreter and the <code>tl</code> library and shows which are in use. Go to definition on a <code>require</code> string and the add-require quick fix follow <code>tlconfig.lua</code>'s <code>include_dir</code> and <code>source_dir</code>, and "module not found" lists the folders searched.</li>
                <li>0.8.1: Installs on IDE 2026.3 (263) and later releases.</li>
                <li>0.8.0: Find Usages now searches every <code>.tl</code> file in the project, not just the open one, and works from a record field's declaration (Cmd+click on the field's name lists its uses). Go to definition on a field lands on its name instead of its type. New Go to Implementation (Cmd+Alt+B) on a record field or method call lists the method bodies that implement it, in any file.</li>
                <li>0.7.0: The language server is now written in Teal and type-checked against the <code>tl</code> library it runs on. It needs <code>tl</code> 0.24.8 or newer (<code>luarocks install tl</code>), and says so at startup instead of failing later. Lex errors, such as a stray character or an unterminated string, now show <code>tl</code>'s own message instead of "unexpected token 'nil'".</li>
                <li>0.6.0: Richer highlighting. Declared function names, parameters and types get their own colors as you type, and the language server now tells locals, parameters, globals, <code>&lt;const&gt;</code> locals, the standard library and fields apart. Colors come from your scheme's standard Language Defaults, like Lua files.</li>
                <li>0.5.1: Fixed the Teal file icon.</li>
                <li>0.5.0: Teal support now comes from a language server bundled with the plugin, built on the <code>tl</code> compiler. It needs Lua and <code>luarocks install tl</code>; teal-language-server is no longer needed. Adds completion, signature help and type definition, better hover and go-to-definition, Find Usages on record fields, and spell-checking limited to comments and strings.</li>
                <li>0.4.0: Cmd/Ctrl+Click on a <code>require("...")</code> string opens the required module's file.</li>
                <li>0.3.0: Quick fix for <code>unknown type X</code> errors: Alt+Enter adds the <code>require</code> of the module that declares the global type.</li>
                <li>0.2.0: Find Usages for .tl files (current document), implemented in the plugin itself since teal-language-server doesn't support it.</li>
                <li>0.1.0: Initial release &mdash; syntax highlighting, inline diagnostics, hover, and go-to-definition for .tl files, plus a distinct file icon in the project tree.</li>
            </ul>
        """.trimIndent()
    }
}

// A sandboxed CLion beside the IntelliJ Community of runIde: either the installed one at tealClionPath
// (set it in ~/.gradle/gradle.properties, nothing to download) or clionVersion, downloaded once.
intellijPlatformTesting.runIde.register("runClion") {
    val installed = providers.gradleProperty("tealClionPath")
    if (installed.isPresent) {
        localPath = file(installed.get())
    } else {
        type = IntelliJPlatformType.CLion
        version = providers.gradleProperty("clionVersion")
    }
    // A custom run task doesn't inherit the project's plugin dependencies.
    plugins {
        plugin(lsp4ij)
    }
}

tasks.buildSearchableOptions {
    // Only this plugin and its dependencies: the other bundled ones add nothing to its index, just startup
    // warnings (Kotlin's duplicate registry key, the missing JDK shared index)
    systemProperty("idea.load.plugins.id", "com.vaderdev.teal")
    systemProperty("java.util.logging.config.file", layout.projectDirectory.file("gradle/headless-ide-logging.properties").asFile.absolutePath)
}

kotlin {
    jvmToolchain(21)
}
