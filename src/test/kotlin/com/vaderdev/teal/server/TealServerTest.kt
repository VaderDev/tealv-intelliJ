package com.vaderdev.teal.server

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.vaderdev.teal.TealLuaRuntime
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.URI
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Integration test for the Teal server in `src/main/teal` (ADR 0001, third
 * amendment; compiled to Lua, ADR 0002), driven as a real `lua server.lua` process over
 * raw stdio. Finds lua the way the plugin does ([TealLuaRuntime]), so a Gradle
 * daemon started by an IDE still runs it; skipped only if no usable lua can be
 * found at all.
 */
@Timeout(30, unit = TimeUnit.SECONDS)
class TealServerTest {

    private val gson = Gson()
    private val nextId = AtomicInteger(1)
    private val incoming = LinkedBlockingQueue<JsonObject>()
    private lateinit var process: Process
    private lateinit var reader: Thread
    private val stderr = StringBuffer()

    /** Why the reader stopped before end of output; null while it runs or after a clean end. */
    @Volatile
    private var readerFailure: Throwable? = null
    private lateinit var projectRoot: File
    private lateinit var scriptDir: File

    @TempDir
    lateinit var tmp: File

    /** [prepare] writes project files before the server starts and reads tlconfig.lua. */
    private fun start(env: Map<String, String> = emptyMap(), prepare: (File) -> Unit = {}): JsonObject {
        val runtime = luaRuntime()

        projectRoot = File.createTempFile("teal-server-test", "").apply { delete(); mkdirs() }
        prepare(projectRoot)
        scriptDir = File.createTempFile("teal-server-scripts", "").apply { delete() }
        val script = TealServerScripts.extractTo(scriptDir)

        process = ProcessBuilder(runtime.lua, script.absolutePath)
            .apply { environment().putAll(runtime.environment + env) }
            .start()
        Thread({
            process.errorStream.bufferedReader().forEachLine { stderr.append(it).append('\n') }
        }, "teal-server-test-stderr").apply { isDaemon = true }.start()
        reader = Thread({
            try {
                while (true) {
                    val raw = LspFraming.readMessage(process.inputStream) ?: break
                    incoming.add(JsonParser.parseString(raw).asJsonObject)
                }
            } catch (e: Exception) {
                readerFailure = e
            }
        }, "teal-server-test-reader").apply { isDaemon = true; start() }

        val response = request("initialize", mapOf(
            "processId" to null,
            // As LSP4IJ sends it: a directory URI ends in "/".
            "rootUri" to fileUri(projectRoot) + "/",
            "capabilities" to mapOf("workspace" to mapOf(
                "didChangeWatchedFiles" to mapOf("dynamicRegistration" to true),
                "semanticTokens" to mapOf("refreshSupport" to true),
            )),
        ))
        notify("initialized", emptyMap<String, Any>())
        return response
    }

    @AfterEach
    fun tearDown() {
        if (::process.isInitialized) process.destroy()
        if (::projectRoot.isInitialized) projectRoot.deleteRecursively()
        if (::scriptDir.isInitialized) scriptDir.deleteRecursively()
    }

    @Test
    fun `initialize advertises full sync with save notifications and reports the tl version`() {
        val result = start().getAsJsonObject("result")
        val sync = result.getAsJsonObject("capabilities").getAsJsonObject("textDocumentSync")
        assertEquals(1, sync.get("change").asInt, "expected full-document sync")
        assertTrue(sync.get("openClose").asBoolean)
        assertTrue(sync.has("save"), "expected save notifications, which trigger env rebuilds")
        assertTrue(
            result.getAsJsonObject("serverInfo").get("version").asString.startsWith("tl "),
            "expected the tl version in serverInfo",
        )
    }

    @Test
    fun `initialize works with the bundled tl`() {
        val result = start(mapOf("TEAL_SERVER_TL" to "bundled")).getAsJsonObject("result")
        assertEquals("tl $bundledTlVersion", result.getAsJsonObject("serverInfo").get("version").asString)
    }

    @Test
    fun `--check reports the Lua and the bundled tl`() {
        val (exitCode, output) = runCheck(mapOf("TEAL_SERVER_TL" to "bundled"))
        assertEquals(0, exitCode, output)
        assertTrue(Regex("""Lua 5\.\d; tl \Q$bundledTlVersion\E \(bundled\)""").matches(output.trim()), output)
    }

    @Test
    fun `an installed tl older than the bundled one is passed over for it`() {
        val path = "${fakeTl("0.0.1").parent}/?.lua;;"
        // Lua 5.2+ reads LUA_PATH_5_x ahead of LUA_PATH, so a machine's own versioned one would win.
        val luaPaths = (listOf("LUA_PATH") + (1..5).map { "LUA_PATH_5_$it" }).associateWith { path }
        val (exitCode, output) = runCheck(luaPaths + ("TEAL_SERVER_TL" to "auto"))
        assertEquals(0, exitCode, output)
        assertTrue(output.contains("tl $bundledTlVersion (bundled; installed tl 0.0.1 is older than"), output)
    }

    @Test
    fun `a chosen tl file older than the bundled one is refused`() {
        val tl = fakeTl("0.0.1")
        val (exitCode, output) = runCheck(mapOf("TEAL_SERVER_TL" to tl.absolutePath))
        assertEquals(1, exitCode, output)
        assertTrue(output.contains("tl 0.0.1 at ${tl.absolutePath} is too old"), output)
    }

    @Test
    fun `a type error is published with its range, and clears once fixed`() {
        start()
        val uri = open("main.tl", "local x: integer = \"nope\"\nprint(x)\n")

        val errors = diagnosticsFor(uri)
        assertEquals(1, errors.size(), "expected one diagnostic, got $errors")
        val error = errors[0].asJsonObject
        assertEquals(1, error.get("severity").asInt)
        assertTrue(error.get("message").asString.contains("expected integer"), "got: $error")
        assertRange(error, line = 0, start = 19, end = 25) // the "nope" literal, quotes included

        change(uri, "local x: integer = 1\nprint(x)\n", version = 2)
        assertEquals(0, diagnosticsFor(uri).size())
    }

    @Test
    fun `an edit leaves none of the file's earlier globals behind`() {
        start()
        val uri = open("main.tl", "global x: integer = 1\nglobal function foo() end\n")
        assertEquals(0, diagnosticsFor(uri).size())

        change(uri, "global x: string = \"a\"\nglobal function bar() end\nfoo()\n", version = 2)
        val messages = diagnosticsFor(uri).map { it.asJsonObject.get("message").asString }
        assertEquals(listOf("unknown variable: foo"), messages, "no redeclared x, no foo")
        val labels = at("textDocument/completion", uri, line = 2, character = 0).asJsonArray
            .map { it.asJsonObject.get("label").asString }
        assertTrue("bar" in labels && "foo" !in labels, "got: $labels")
    }

    @Test
    fun `a syntax error is published as a parse error`() {
        start()
        val uri = open("main.tl", "local x = \n")

        val errors = diagnosticsFor(uri)
        assertEquals(1, errors.size(), "got $errors")
        assertEquals(1, errors[0].asJsonObject.get("severity").asInt)
        assertTrue(errors[0].asJsonObject.get("message").asString.contains("expected an expression"))
    }

    @Test
    fun `a lex error is published with tl's message`() {
        start()
        val uri = open("main.tl", "local y = 1 $ 2\n")

        val errors = diagnosticsFor(uri)
        assertEquals(1, errors.size(), "got $errors")
        val error = errors[0].asJsonObject
        assertEquals("invalid token '$'", error.get("message").asString)
        assertEquals(12, error.getAsJsonObject("range").getAsJsonObject("start").get("character").asInt)
    }

    // Comments and \u{...} reach table.move and utf8.char in tl.lua, which Lua 5.1 and 5.2 lack.
    @Test
    fun `a file with comments and unicode escapes checks clean on every Lua`() {
        start()
        val uri = open("main.tl", "-- a comment\nlocal s = \"\\u{48}\\u{e9}\\u{20AC}\\u{1F600}\" -- trailing\nprint(s)\n")

        assertEquals(0, diagnosticsFor(uri).size())
    }

    @Test
    fun `an unused variable is published as a warning`() {
        start()
        val uri = open("main.tl", "local unused = 1\n")

        val warnings = diagnosticsFor(uri)
        assertEquals(1, warnings.size(), "got $warnings")
        val warning = warnings[0].asJsonObject
        assertEquals(2, warning.get("severity").asInt)
        assertTrue(warning.get("message").asString.contains("unused variable"))
        assertRange(warning, line = 0, start = 6, end = 12)
    }

    @Test
    fun `saving re-checks dependents against a changed dependency`() {
        start()
        writeDependency(returning = "integer")
        val uri = open("main.tl", MAIN_USING_DEP)
        assertEquals(0, diagnosticsFor(uri).size())

        writeDependency(returning = "string")
        change(uri, MAIN_USING_DEP, version = 2)
        assertEquals(0, diagnosticsFor(uri).size(), "the env still holds the old dependency until a save")

        notify("textDocument/didSave", mapOf("textDocument" to mapOf("uri" to fileUri(File(projectRoot, "dep.tl")))))
        val errors = diagnosticsFor(uri)
        assertEquals(1, errors.size(), "expected the saved dependency's new type to break main.tl, got $errors")
        assertTrue(errors[0].asJsonObject.get("message").asString.contains("got string"))
    }

    @Test
    fun `saving any file picks up a closed module changed on disk`() {
        // A client that doesn't watch files reports only saves of open ones; a closed file written
        // by a rename shows on the next of them.
        start()
        writeDependency(returning = "integer")
        val uri = open("main.tl", MAIN_USING_DEP)
        assertEquals(0, diagnosticsFor(uri).size())

        File(projectRoot, "dep.tl").writeText("local M = {}\nfunction M.renamed(): integer\n  return 1\nend\nreturn M\n")
        val renamed = MAIN_USING_DEP.replace("dep.value", "dep.renamed")
        change(uri, renamed, version = 2)
        assertEquals(1, diagnosticsFor(uri).size(), "the env still holds the old dependency until a save")

        notify("textDocument/didSave", mapOf("textDocument" to mapOf("uri" to uri)))
        assertEquals(0, diagnosticsFor(uri).size())
    }

    @Test
    fun `saving a new module re-checks the files that could not find it`() {
        start()
        val uri = open("main.tl", MAIN_USING_DEP)
        assertTrue(diagnosticsFor(uri).toString().contains("module not found"))

        writeDependency(returning = "integer")
        notify("textDocument/didSave", mapOf("textDocument" to mapOf("uri" to fileUri(File(projectRoot, "dep.tl")))))
        assertEquals(0, diagnosticsFor(uri).size())
    }

    @Test
    fun `the server asks to watch tl files, tlconfig lua, and anything created or deleted`() {
        start()
        val request = next { it.get("method")?.asString == "client/registerCapability" }
        val registration = request.getAsJsonObject("params").getAsJsonArray("registrations").single().asJsonObject
        assertEquals("workspace/didChangeWatchedFiles", registration.get("method").asString)
        val watchers = registration.getAsJsonObject("registerOptions").getAsJsonArray("watchers")
            .map { it.asJsonObject.get("globPattern").asString to it.asJsonObject.get("kind")?.asInt }
        // Kind 5: created (1) or deleted (4), which covers folders moved with their files.
        assertEquals(listOf("**/*.tl" to null, "**/tlconfig.lua" to null, "**/*" to 5), watchers)
    }

    @Test
    fun `edits to an open module reach the files requiring it on teal settle`() {
        // The rename of ticket 06 with cart.tl open: both edits arrive as didChange, nothing is saved.
        start()
        val cartText = "local record Cart\n   total: integer\nend\nfunction Cart:add(price: integer)\n   self.total = self.total + price\nend\nreturn Cart\n"
        val main = "local Cart = require(\"shop.cart\")\nlocal cart: Cart = { total = 0 }\ncart:add(45)\n"
        writeFile("shop/cart.tl", cartText)
        val (mainUri, first) = openWorkspaceDocument("main.tl", main)
        assertEquals(emptyList<JsonObject>(), first)
        val cartUri = open("shop/cart.tl", cartText)
        diagnosticsFor(cartUri)

        val renamedCart = cartText.replace("Cart:add", "Cart:put")
        change(cartUri, renamedCart, version = 2)
        diagnosticsFor(cartUri)
        change(mainUri, main.replace("cart:add", "cart:put"), version = 2)
        assertEquals(1, diagnosticsFor(mainUri).size(), "an open module's edits wait for the settle")

        notify("teal/settle", null)
        assertEquals(0, diagnosticsOf(mainUri).size())
        next { it.get("method")?.asString == "workspace/semanticTokens/refresh" }

        // Its save now changes nothing the env loaded.
        File(projectRoot, "shop/cart.tl").writeText(renamedCart)
        notify("textDocument/didSave", mapOf("textDocument" to mapOf("uri" to cartUri)))
        assertEquals(emptyList<String>(), methodsSentBeforeAnswer())
    }

    @Test
    fun `rename across an unsaved rename of an open module reaches every file`() {
        // The scan must load the open module's editor text as the env does, or the calls of the unsaved
        // rename stop linking to the declaration: a second rename then edited only the call at the caret.
        start()
        val cartText = "local record Cart\n   total: integer\nend\nfunction Cart:add(price: integer)\n   self.total = self.total + price\nend\nreturn Cart\n"
        val main = "local Cart = require(\"shop.cart\")\nlocal cart: Cart = { total = 0 }\ncart:add(45)\ncart:add(12)\n"
        writeFile("shop/cart.tl", cartText)
        val (mainUri, _) = openWorkspaceDocument("main.tl", main)
        val cartUri = open("shop/cart.tl", cartText)
        diagnosticsFor(cartUri)

        change(cartUri, cartText.replace("Cart:add", "Cart:put"), version = 2)
        diagnosticsFor(cartUri)
        change(mainUri, main.replace("cart:add", "cart:put"), version = 2)
        diagnosticsFor(mainUri)
        notify("teal/settle", null)

        // "cart:put(45)" -> put at 2:5
        assertEquals(
            listOf(Triple("cart.tl", 3, 14), Triple("main.tl", 2, 5), Triple("main.tl", 3, 5)),
            renameEdits(mainUri, line = 2, character = 5, newName = "take"),
        )
    }

    @Test
    fun `teal settle with nothing changed re-checks nothing`() {
        start()
        writeDependency(returning = "integer")
        val uri = open("main.tl", MAIN_USING_DEP)
        diagnosticsFor(uri)

        notify("teal/settle", null)
        assertEquals(emptyList<String>(), methodsSentBeforeAnswer())
    }

    @Test
    fun `a closed module written by a rename re-checks its callers without a save`() {
        // .scratch/navigation/issues/06: the IDE applies a rename to the open caller as an unsaved edit
        // and writes the closed module to disk, which reaches the server only as a watched change.
        val legend = semanticLegend(start())
        val cart = writeFile("shop/cart.tl", "local record Cart\n   total: integer\nend\nfunction Cart:add(price: integer)\n   self.total = self.total + price\nend\nreturn Cart\n")
        val main = "local Cart = require(\"shop.cart\")\nlocal cart: Cart = { total = 0 }\ncart:add(45)\ncart:add(12)\n"
        val (uri, first) = openWorkspaceDocument("main.tl", main)
        assertEquals(emptyList<JsonObject>(), first)

        // "cart:add(45)" -> add at 2:5
        val changes = at("textDocument/rename", uri, line = 2, character = 5, mapOf("newName" to "put")).asJsonObject
            .getAsJsonObject("changes")
        val renamed = applyEdits(main, changes.getAsJsonArray(uri))
        change(uri, renamed, version = 2)
        assertEquals(2, diagnosticsFor(uri).size(), "the env still holds cart.tl as loaded")

        cart.writeText(applyEdits(cart.readText(), changes.getAsJsonArray(fileUri(cart))))
        watchedChange(cart)
        assertEquals(0, diagnosticsFor(uri).size())
        // Colors follow the type too, once the client asks again: "cart:put" is a method now.
        next { it.get("method")?.asString == "workspace/semanticTokens/refresh" }
        assertEquals("method", semanticTokens(uri, renamed, legend).at("put", 1)?.first)
    }

    @Test
    fun `a watched module created on disk re-checks the files that could not find it`() {
        start()
        val uri = open("main.tl", MAIN_USING_DEP)
        assertTrue(diagnosticsFor(uri).toString().contains("module not found"))

        writeDependency(returning = "integer")
        watchedChange(File(projectRoot, "dep.tl"), type = 1)
        assertEquals(0, diagnosticsFor(uri).size())
    }

    @Test
    fun `a changed tlconfig lua moves the module folders`() {
        start()
        writeFile("lib/dep.tl", "local M = {}\nfunction M.value(): integer\n  return 1\nend\nreturn M\n")
        val uri = open("main.tl", MAIN_USING_DEP)
        assertTrue(diagnosticsFor(uri).toString().contains("module not found"))

        val config = writeFile("tlconfig.lua", "return { include_dir = { \"lib\" } }\n")
        watchedChange(config)
        assertEquals(0, diagnosticsFor(uri).size())
    }

    @Test
    fun `the env is rebuilt after N edits even without a save`() {
        start(mapOf("TEAL_SERVER_REBUILD_EVERY" to "2"))
        writeDependency(returning = "integer")
        val uri = open("main.tl", MAIN_USING_DEP)
        assertEquals(0, diagnosticsFor(uri).size())

        writeDependency(returning = "string")
        change(uri, MAIN_USING_DEP, version = 2)
        assertEquals(0, diagnosticsFor(uri).size(), "one edit is below the threshold")

        change(uri, MAIN_USING_DEP, version = 3)
        assertEquals(1, diagnosticsFor(uri).size(), "the second edit rebuilds the env and sees the new dependency")
    }

    @Test
    fun `an unknown request gets a method-not-found error`() {
        start()
        val response = request("teal/noSuchRequest", emptyMap<String, Any>())
        assertEquals(-32601, response.getAsJsonObject("error").get("code").asInt)
    }

    @Test
    fun `shutdown then exit ends the process cleanly`() {
        start()
        request("shutdown", null)
        notify("exit", null)
        assertTrue(process.waitFor(5, TimeUnit.SECONDS), "expected the server to exit")
        assertEquals(0, process.exitValue())
    }

    // --- teal/breakpointLines -----------------------------------------------------

    @Test
    fun `breakpoint lines move off lines that never run, or say why they can't`() {
        start()
        val text = "local record Point\n   x: number\nend\nlocal function f(p: Point): number\n\n   return p.x\nend\n"
        val result = breakpointLines("cart.tl", text, listOf(5, 2, 4, 6, 7))
        assertEquals(
            """[{"message":"line 6 already has a breakpoint"},{"message":"type declaration, no code runs here"},""" +
                """{"message":"line 6 already has a breakpoint"},{"line":6},{"line":7}]""",
            result.toString(),
        )
    }

    @Test
    fun `breakpoint lines of a lua file, which is no open document`() {
        start()
        val text = "local function price(n)\n   -- net\n   return n * 2\nend\n\nprint(price(1))\n"
        assertEquals("""[{"line":3},{"line":6}]""", breakpointLines("pricing.lua", text, listOf(2, 5)).toString())
    }

    @Test
    fun `breakpoint lines of a text that doesn't parse are null`() {
        start()
        assertTrue(breakpointLines("broken.tl", "local x = = 1\n", listOf(1)).isJsonNull)
    }

    // --- teal/evaluatableExpression -----------------------------------------------

    @Test
    fun `a debugger hover over a literal evaluates the whole literal as written`() {
        start()
        val text = """
            local s = "he llo" .. 'x' .. [[long]] .. [==[two
            lines]==]
            local n = 399 + 1.5e-3 + 0x1F
            local b = true or false or nil
        """.trimIndent()
        val hovers = listOf(0 to 14, 0 to 23, 0 to 32, 0 to 43, 1 to 2, 2 to 11, 2 to 19, 2 to 27, 3 to 11, 3 to 20, 3 to 28)
        assertEquals(
            listOf(
                "\"he llo\" 0:10-0:18", "'x' 0:22-0:25", "[[long]] 0:29-0:37", "[==[two\nlines]==] 0:41-1:9",
                "[==[two\nlines]==] 0:41-1:9", "399 2:10-2:13", "1.5e-3 2:16-2:22", "0x1F 2:25-2:29",
                "true 3:10-3:14", "false 3:18-3:23", "nil 3:27-3:30",
            ),
            hovers.map { (line, character) -> evaluatable("cart.tl", text, line, character) },
        )
    }

    @Test
    fun `a debugger hover over an enum value evaluates the string, where declared and where used`() {
        start()
        val text = "local enum Direction\n   \"north\"\n   \"south\"\nend\nlocal d: Direction = \"south\"\n"
        assertEquals("\"north\" 1:3-1:10", evaluatable("compass.tl", text, 1, 5))
        assertEquals("\"south\" 4:21-4:28", evaluatable("compass.tl", text, 4, 24))
    }

    @Test
    fun `a debugger hover over a name evaluates the chain up to it, and nothing over what is no expression`() {
        start()
        val text = "cart.items:add(1) -- items left\nf().x = cart . total\n"
        val hovers = listOf(0 to 1, 0 to 6, 0 to 12, 1 to 4, 1 to 16, 0 to 14, 0 to 24, 1 to 6, 1 to 12, 1 to 25)
        assertEquals(
            listOf(
                "cart 0:0-0:4", "cart.items 0:0-0:10", "cart.items:add 0:0-0:14", "null", "cart.total 1:8-1:20",
                "null", "null", "null", "null", "null",
            ),
            hovers.map { (line, character) -> evaluatable("cart.tl", text, line, character) },
        )
    }

    @Test
    fun `debugger hover columns are UTF-16 units, in a lua file that is no open document`() {
        start()
        // "é" is two UTF-8 bytes and one UTF-16 unit, the emoji four bytes and two units
        val text = "local s = \"h\u00e9 \ud83d\ude00\" .. x\n"
        assertEquals("\"h\u00e9 \ud83d\ude00\" 0:10-0:17", evaluatable("pricing.lua", text, 0, 12))
        assertEquals("x 0:21-0:22", evaluatable("pricing.lua", text, 0, 21))
    }

    // --- formatting ----------------------------------------------------------------

    @Test
    fun `initialize advertises formatting of documents and ranges`() {
        val capabilities = start().getAsJsonObject("result").getAsJsonObject("capabilities")
        assertTrue(capabilities.get("documentFormattingProvider").asBoolean)
        assertTrue(capabilities.get("documentRangeFormattingProvider").asBoolean)
    }

    @Test
    fun `formatting indents with the editor's settings and fixes spacing`() {
        start()
        val text = "local function f(a ,b)\nif a>b then\nreturn a\nend\nreturn f( b,a )\nend\n"
        val uri = open("f.tl", text)
        val expected = "local function f(a, b)\n\tif a > b then\n\t\treturn a\n\tend\n\treturn f(b, a)\nend\n"
        assertEquals(expected, applyEdits(text, formatting(uri, insertSpaces = false)))
        assertEquals(
            expected.replace("\t", "  "),
            applyEdits(text, formatting(uri, tabSize = 2)),
        )
    }

    @Test
    fun `range formatting changes only the selected lines`() {
        start()
        val text = "local a=1\nlocal b=2\nlocal c=3\n"
        val uri = open("r.tl", text)
        // Whole lines 2 and 3 selected: the selection ends at column 0 of line 4.
        val edits = formatting(uri, range = listOf(1, 0, 3, 0))
        assertEquals("local a=1\nlocal b = 2\nlocal c = 3\n", applyEdits(text, edits))
    }

    @Test
    fun `formatting a text with a syntax error formats the statements around it`() {
        start()
        val text = "local x = = 1\nlocal y=2\n"
        val uri = open("broken.tl", text)
        assertEquals("local x = = 1\nlocal y = 2\n", applyEdits(text, formatting(uri)))
    }

    // --- on-type formatting ---------------------------------------------------------

    @Test
    fun `initialize advertises on-type formatting for Enter and closers`() {
        val provider = start().getAsJsonObject("result").getAsJsonObject("capabilities")
            .getAsJsonObject("documentOnTypeFormattingProvider")
        assertEquals("\n", provider.get("firstTriggerCharacter").asString)
        assertEquals(listOf("d", "e", "l", ")", "}", "]"), provider.getAsJsonArray("moreTriggerCharacter").map { it.asString })
    }

    @Test
    fun `Enter indents the new line from the unfinished code above`() {
        start()
        // The editor's own guess at the new line's indent, which the server replaces.
        assertEquals("local function f()\n   ", typed("local function f()\n|", "\n"))
        assertEquals("local function f()\n   local s = a ..\n         ", typed("local function f()\n   local s = a ..\n|", "\n"))
        assertEquals("local function f()\n   if a and\n         ", typed("local function f()\n   if a and\n  |", "\n"))
        assertEquals("local x = foo(a,\n      ", typed("local x = foo(a,\n|", "\n"))
        assertEquals("local t = {\n   a = 1,\n   ", typed("local t = {\n   a = 1,\n         |", "\n"))
        assertEquals(
            "local record R\n   f: function(self)\n   ",
            typed("local record R\n   f: function(self)\n|", "\n"),
        )
        // Code after the caret moves along: Enter inside a call.
        assertEquals("print(1)\nlocal y = g(a,\n      b)\n", typed("print(1)\nlocal y = g(a,\n|b)\n", "\n"))
    }

    @Test
    fun `Enter follows the editor's indent unit`() {
        start()
        assertEquals("if a then\n\t", typed("if a then\n|", "\n", insertSpaces = false))
    }

    @Test
    fun `a typed closer dedents its line, other letters change nothing`() {
        start()
        val body = "local function f()\n   if a then\n      b()\n"
        assertEquals("${body}   end", typed("$body      end|", "d"))
        assertEquals("${body}   else", typed("$body      else|", "e"))
        assertEquals("local t = {\n   a = 1,\n}", typed("local t = {\n   a = 1,\n   }|", "}"))
        assertEquals("$body      en", typed("$body      en|", "n"))
        assertEquals("$body      ende", typed("$body      ende|", "e"))
        assertEquals("$body      x = e", typed("$body      x = e|", "e"))
    }

    @Test
    fun `Enter re-indents the line it leaves when it grew from a closer`() {
        start()
        // "end" dedented as typed, then became "ending".
        assertEquals(
            "local function f()\n   if a then\n      ending = 1\n      ",
            typed("local function f()\n   if a then\n   ending = 1\n|", "\n"),
        )
    }

    @Test
    fun `Enter before a bracket closer indents for what is typed there, the closer following`() {
        start()
        assertEquals("cart:add(\"cheese\",\n      )", typed("cart:add(\"cheese\",\n|)", "\n"))
        assertEquals("cart:add(\n      )", typed("cart:add(\n|)", "\n"))
        assertEquals("local function f()\n   cart:add(\n         )", typed("local function f()\n   cart:add(\n|)", "\n"))
        assertEquals("local x = cart[\n      ]", typed("local x = cart[\n|]", "\n"))
        // A statement tl's recovery drops whole: its first line still starts it, it continues nothing.
        assertEquals("x = 1\nadd[\n      ]", typed("x = 1\nadd[\n|]", "\n"))
        assertEquals("local function f()\n   add[\n         ]", typed("local function f()\n   add[\n|]", "\n"))
        assertEquals("local t = { a = 1,\n      }", typed("local t = { a = 1,\n|}", "\n"))
        // Only brackets: a carried `end` still takes its block's level.
        assertEquals("if a then\nend", typed("if a then\n   |end", "\n"))
    }

    @Test
    fun `Enter below a doc comment line continues it`() {
        start()
        assertEquals("---\n--- ", typed("---\n|", "\n"))
        assertEquals("local function f()\n   --- Sums.\n   --- ", typed("local function f()\n   --- Sums.\n      |", "\n"))
        assertEquals("--- a\n--- b", typed("--- a\n|b", "\n"))
        // A rule of dashes and a plain comment are no doc comments; neither is a line of a long string.
        assertEquals("----\n", typed("----\n|", "\n"))
        assertEquals("-- a\n", typed("-- a\n|", "\n"))
        assertEquals("local s = [[\n---\n", typed("local s = [[\n---\n|", "\n"))
    }

    @Test
    fun `Enter between braces the plugin split indents the empty line and the closer below`() {
        start()
        // As the plugin leaves "{|}" before the Enter: closer on its own line, at the opener line's indent.
        assertEquals("local function f()\n   local x = {\n      \n   }", typed("local function f()\n   local x = {\n|\n   }", "\n"))
        assertEquals("local x = foo({\n   \n})", typed("local x = foo({\n|\n   })", "\n"))
        // Only below a blank new line: Enter that carried code along leaves the closer as written.
        assertEquals("local t = {\n   a = 1,\n   b = 2\n  }", typed("local t = {\n   a = 1,\n|b = 2\n  }", "\n"))
    }

    @Test
    fun `Enter below a block header adds its missing closer`() {
        start()
        assertEquals("local function add(x: any)\n   \nend\n", typed("local function add(x: any)\n|\n", "\n"))
        assertEquals("if a then\n   \nend\n", typed("if a then\n|\n", "\n"))
        assertEquals("for i = 1, 3 do\n   \nend\n", typed("for i = 1, 3 do\n|\n", "\n"))
        assertEquals("repeat\n   \nuntil\n", typed("repeat\n|\n", "\n"))
        assertEquals("local record R\n   \nend\n", typed("local record R\n|\n", "\n"))
        assertEquals("if a then\n   b()\nelse\n   \nend\n", typed("if a then\n   b()\nelse\n|\n", "\n"))
        assertEquals("local f = function()\n   \nend\nlocal y = 1\n", typed("local f = function()\n|\nlocal y = 1\n", "\n"))
        // The `end` at the header line's indent, not the wrapped line's.
        assertEquals("if a\n      and b then\n   \nend\n", typed("if a\n      and b then\n|\n", "\n"))
        // An `end` further left closes the enclosing function, not the new `if`.
        assertEquals(
            "local function f()\n   if a then\n      \n   end\nend\n",
            typed("local function f()\n   if a then\n|\nend\n", "\n"),
        )
    }

    @Test
    fun `Enter adds no closer to a closed block, an unfinished header or a function type`() {
        start()
        assertEquals("local function f()\n   \n   x()\nend\n", typed("local function f()\n|\n   x()\nend\n", "\n"))
        assertEquals("if a then\n   \nelse\nend\n", typed("if a then\n|\nelse\nend\n", "\n"))
        // A comment further left is no code.
        assertEquals("if a then\n   \n-- note\nend\n", typed("if a then\n|\n-- note\nend\n", "\n"))
        assertEquals("local function f(a,\n      \n", typed("local function f(a,\n|\n", "\n"))
        assertEquals("if a and\n      \n", typed("if a and\n|\n", "\n"))
        assertEquals("local f: function(x: integer)\n\n", typed("local f: function(x: integer)\n|\n", "\n"))
        // Only below the header line, and only on a blank new line.
        assertEquals("local function f()\n   \n   \nend\n", typed("local function f()\n   \n|\nend\n", "\n"))
        assertEquals("if a then\n   b()\n", typed("if a then\n|b()\n", "\n"))
        // No line below: an edit at the caret would carry the caret past it, so the plugin adds the line first.
        assertEquals("local function f()\n   ", typed("local function f()\n|", "\n"))
    }

    @Test
    fun `Enter inside a long string changes nothing`() {
        start()
        assertEquals("local s = [[\n  abc\n", typed("local s = [[\n  abc\n|", "\n"))
    }

    @Test
    fun `Enter takes the code above from the edited text, not a statement start found before`() {
        start()
        val uri = open("typed.tl", "")
        val above = "local a = 1\nlocal function f()\n   if x then\n"
        assertEquals("$above      ", typed("$above|", "\n", uri = uri, version = 2))
        assertEquals("$above      y()\n      ", typed("$above      y()\n|", "\n", uri = uri, version = 3))
        // The long string now swallows `local function f()`, where the code was taken from so far.
        val swallowed = "local a = [[\nlocal function f()\n   if x then\n      y()\n"
        assertEquals(swallowed, typed("$swallowed|", "\n", uri = uri, version = 4))
    }

    @Test
    fun `an edit is checked at the next message, not before an on-type request`() {
        start()
        val uri = open("t.tl", "local x = 1\n")
        diagnosticsFor(uri)
        notify("textDocument/didChange", mapOf(
            "textDocument" to mapOf("uri" to uri, "version" to 2),
            "contentChanges" to listOf(mapOf("text" to "local x: string = 1\n")),
        ))
        val id = nextId.getAndIncrement()
        send(mapOf("jsonrpc" to "2.0", "id" to id, "method" to "textDocument/onTypeFormatting", "params" to mapOf(
            "textDocument" to mapOf("uri" to uri),
            "position" to mapOf("line" to 1, "character" to 0),
            "ch" to "\n",
            "options" to mapOf("tabSize" to 3, "insertSpaces" to true),
        )))
        val first = next { true }
        assertEquals(id, first.get("id")?.asInt, "expected the on-type answer before any check, got $first")
        notify("teal/settle", null)
        val messages = diagnosticsOf(uri).map { it.asJsonObject.get("message").asString }
        assertTrue(messages.any { "string" in it }, "expected the edit's type error, got $messages")
    }

    // --- hover, definition, type definition ---------------------------------------

    @Test
    fun `hover on a local shows its type`() {
        val uri = startWithGeometry()
        val hover = hoverText(uri, line = 3, character = 6) // p
        assertTrue(hover.contains("p: Point") && hover.contains("x: number"), "got: $hover")
    }

    @Test
    fun `hover on a function shows its parameter names`() {
        val uri = startWithGeometry()
        val hover = hoverText(uri, line = 1, character = 19) // make
        assertTrue(hover.contains("function make(x: number, y: number): Point"), "got: $hover")
    }

    @Test
    fun `hover on a record member shows the member's type`() {
        val uri = startWithGeometry()
        assertTrue(hoverText(uri, line = 3, character = 8).contains("x: number")) // p.x
    }

    @Test
    fun `hover still works while a later line doesn't parse`() {
        val uri = startWithGeometry()
        change(uri, GEOMETRY_MAIN + "local broken = \n", version = 2)
        diagnosticsFor(uri)
        assertTrue(hoverText(uri, line = 3, character = 6).contains("p: Point"))
    }

    @Test
    fun `hover on a keyword returns null`() {
        val uri = startWithGeometry()
        assertTrue(at("textDocument/hover", uri, line = 0, character = 0).isJsonNull)
    }

    @Test
    fun `definition on a local jumps to its declaration`() {
        val uri = startWithGeometry()
        assertLocation(at("textDocument/definition", uri, line = 3, character = 6), uri, line = 1, character = 6)
    }

    @Test
    fun `definition on a required module's function jumps into that module`() {
        val uri = startWithGeometry()
        // "function M.make" -> make at 5:11
        assertLocation(at("textDocument/definition", uri, line = 1, character = 19), geometryUri(), line = 5, character = 11)
    }

    @Test
    fun `definition on a standard library global returns null`() {
        val uri = startWithGeometry()
        assertTrue(at("textDocument/definition", uri, line = 3, character = 0).isJsonNull) // print
    }

    @Test
    fun `type definition on a variable jumps to its record type`() {
        val uri = startWithGeometry()
        assertLocation(at("textDocument/typeDefinition", uri, line = 3, character = 6), geometryUri(), line = 0, character = 0)
    }

    @Test
    fun `definition and hover on a type annotation reach the global type in another file`() {
        val uri = startWithGeometry()
        File(projectRoot, "shapes.tl").writeText("global record Shape\n   sides: integer\nend\n")
        change(uri, GEOMETRY_MAIN + "require(\"shapes\")\nlocal sq: Shape = { sides = 4 }\nprint(sq)\n", version = 2)
        assertEquals(0, diagnosticsFor(uri).size())

        // "local sq: Shape" -> Shape at 5:10. Its `:` is an annotation, not a method call.
        val location = at("textDocument/definition", uri, line = 5, character = 10).asJsonObject
        assertEquals(fileUri(File(projectRoot, "shapes.tl")), location.get("uri").asString)
        assertEquals(0, location.getAsJsonObject("range").getAsJsonObject("start").get("line").asInt)

        val hover = hoverText(uri, line = 5, character = 10)
        assertTrue(hover.contains("record Shape") && hover.contains("sides: integer"), "got: $hover")
    }

    @Test
    fun `completion in a type annotation offers type names`() {
        val uri = startWithGeometry()
        File(projectRoot, "shapes.tl").writeText("global record Shape\n   sides: integer\nend\n")
        change(uri, GEOMETRY_MAIN + "require(\"shapes\")\nlocal sq: Sh", version = 2)
        diagnosticsFor(uri)

        val labels = at("textDocument/completion", uri, line = 5, character = 12).asJsonArray
            .map { it.asJsonObject.get("label").asString }
        assertTrue("Shape" in labels, "got: $labels")
    }

    @Test
    fun `definition on a field being assigned jumps to the field, not the assigned value`() {
        start()
        val uri = open("main.tl", """
            local record Box
               items: {string}
            end
            local b: Box = { items = {} }
            local items: {string} = {}
            b.items = items
        """.trimIndent() + "\n")
        diagnosticsFor(uri)

        // "b.items = items" -> the field `items` at 5:2, declared at 1:3.
        val location = at("textDocument/definition", uri, line = 5, character = 2).asJsonObject
        assertEquals(1, location.getAsJsonObject("range").getAsJsonObject("start").get("line").asInt)
    }

    @Test
    fun `completion on an empty table doesn't offer string methods`() {
        start()
        val uri = open("main.tl", "local M = {}\nM.")
        diagnosticsFor(uri)

        val labels = at("textDocument/completion", uri, line = 1, character = 2).asJsonArray
            .map { it.asJsonObject.get("label").asString }
        assertTrue("upper" !in labels, "tl gives empty tables and strings the same typecode; got: $labels")
    }

    // --- doc comments ---------------------------------------------------------------

    @Test
    fun `hover shows the doc comment under the signature, Doxygen tags rendered`() {
        val uri = startWithDocs()
        val hover = hoverText(uri, line = 22, character = 23) // add(1, 2)
        assertTrue(hover.contains(
            "function add(a: number, b: number): number\n```\n\n---\n\nAdds two numbers.\n\n**Params:**\n- `a` - the first",
        ), "got: $hover")
        assertTrue(hoverText(uri, line = 2, character = 15).contains("Adds two numbers."), "on the declaration itself")
    }

    @Test
    fun `hover on a field shows its comments, and a trailing one stays on its own field`() {
        val uri = startWithDocs()
        assertTrue(hoverText(uri, line = 26, character = 8).endsWith("Horizontal.\n\ngrows right"), "p.x")
        assertEquals("```teal\ny: number\n```", hoverText(uri, line = 26, character = 13), "p.y has no doc")
    }

    @Test
    fun `hover on a method call shows the field's doc, on a method body's call the body's`() {
        val uri = startWithDocs()
        assertTrue(hoverText(uri, line = 24, character = 2).endsWith("Steps the counter."), "c:step()")
        assertTrue(hoverText(uri, line = 25, character = 2).endsWith("Goes."), "M.go()")
    }

    @Test
    fun `hover reads the doc from a module that isn't open`() {
        val uri = startWithDocs()
        assertTrue(hoverText(uri, line = 22, character = 42).endsWith("Doubles `n`."), "lib.double")
    }

    @Test
    fun `completion items resolve to their doc comment`() {
        val uri = startWithDocs()
        change(uri, DOCS_MAIN + "p.", version = 2)
        diagnosticsFor(uri)
        val fields = at("textDocument/completion", uri, line = 27, character = 2).asJsonArray
            .associateBy { it.asJsonObject.get("label").asString }
        assertEquals("Horizontal.\n\ngrows right", documentation(resolve(fields.getValue("x").asJsonObject)))
        assertEquals(null, documentation(resolve(fields.getValue("y").asJsonObject)))

        change(uri, DOCS_MAIN + "ad", version = 3)
        diagnosticsFor(uri)
        val names = at("textDocument/completion", uri, line = 27, character = 2).asJsonArray
            .associateBy { it.asJsonObject.get("label").asString }
        assertEquals("Adds two numbers.\n\n**Params:**\n- `a` - the first", documentation(resolve(names.getValue("add").asJsonObject)))
        val print = resolve(names.getValue("print").asJsonObject)
        assertEquals(null, documentation(print), "the standard library has no doc to read")
        assertEquals("print", print.get("label").asString, "the item comes back whole")
    }

    @Test
    fun `completion items are resolvable`() {
        val capabilities = start().getAsJsonObject("result").getAsJsonObject("capabilities")
        assertTrue(capabilities.getAsJsonObject("completionProvider").get("resolveProvider").asBoolean)
    }

    // --- completion, signature help ------------------------------------------------

    @Test
    fun `completion after a dot lists the record's fields, even though the line doesn't parse`() {
        val uri = startWithGeometry()
        change(uri, GEOMETRY_MAIN + "p.", version = 2)
        assertTrue(diagnosticsFor(uri).size() > 0, "expected `p.` to be a parse error")

        val items = at("textDocument/completion", uri, line = 4, character = 2).asJsonArray.map { it.asJsonObject }
        assertEquals(listOf("x" to "number", "y" to "number"), items.map { it.get("label").asString to it.get("detail").asString })
    }

    @Test
    fun `completion after a colon on a string lists string methods`() {
        val uri = startWithGeometry()
        change(uri, GEOMETRY_MAIN + "s:", version = 2)
        diagnosticsFor(uri)

        val items = at("textDocument/completion", uri, line = 4, character = 2).asJsonArray.map { it.asJsonObject }
        assertTrue(items.any { it.get("label").asString == "upper" }, "got: $items")
        assertTrue(items.all { it.get("kind").asInt == 2 }, "expected only methods after `:`")
    }

    @Test
    fun `completion of a bare name lists locals in scope and globals`() {
        val uri = startWithGeometry()
        change(uri, GEOMETRY_MAIN + "ge", version = 2)
        diagnosticsFor(uri)

        val labels = at("textDocument/completion", uri, line = 4, character = 2).asJsonArray
            .map { it.asJsonObject.get("label").asString }
        assertTrue(labels.containsAll(listOf("geometry", "p", "s", "print")), "got: $labels")
        assertTrue("..." !in labels)
    }

    @Test
    fun `signature help shows the callee's signature and the active parameter`() {
        val uri = startWithGeometry()
        change(uri, GEOMETRY_MAIN + "geometry.make(1, ", version = 2)
        diagnosticsFor(uri)

        val help = at("textDocument/signatureHelp", uri, line = 4, character = 17).asJsonObject
        val signature = help.getAsJsonArray("signatures")[0].asJsonObject
        assertEquals("make(x: number, y: number): Point", signature.get("label").asString)
        assertEquals(1, help.get("activeParameter").asInt)
    }

    // --- references (Find Usages) ------------------------------------------------

    @Test
    fun `references of a local variable find its usages, excluding the declaration by default`() {
        start()
        val uri = open("refs.tl", """
            local function f(): number
              local x = 1
              return x
            end
            local function g(): number
              local x = 2
              return x + x
            end
        """.trimIndent())
        diagnosticsFor(uri)

        // "  local x = 1" -> 'x' at 1:8
        val locations = references(uri, line = 1, character = 8, includeDeclaration = false)
        assertEquals(listOf(2), locations.map { it.first }, "expected only the usage inside f, not g's unrelated x")
    }

    @Test
    fun `references include the declaration when asked`() {
        start()
        val uri = open("refs.tl", "local x = 1\nprint(x)\n")
        diagnosticsFor(uri)

        assertEquals(listOf(0 to 6, 1 to 6), references(uri, line = 1, character = 6, includeDeclaration = true))
    }

    @Test
    fun `references of an unused local function are empty, not just the declaration`() {
        start()
        val uri = open("refs.tl", """
            local function f(): number
              return 1
            end
            local function unused(): number
              return 2
            end
            return f
        """.trimIndent())
        diagnosticsFor(uri)

        assertEquals(emptyList<Pair<Int, Int>>(), references(uri, line = 3, character = 15, includeDeclaration = false))
    }

    @Test
    fun `references of a field access find the same field on the same type only, constructor keys included`() {
        start()
        val uri = open("refs.tl", """
            local record Point
              x: number
            end
            local record Other
              x: number
            end
            local p: Point = { x = 1 }
            local o: Other = { x = 2 }
            print(p.x, o.x, p.x)
        """.trimIndent())
        diagnosticsFor(uri)

        // "print(p.x, o.x, p.x)" -> the first p.x at 8:8; Point's key at 6:19, not Other's at 7:19
        assertEquals(listOf(6 to 19, 8 to 8, 8 to 18), references(uri, line = 8, character = 8, includeDeclaration = false))
    }

    // --- field declarations and method bodies (.scratch/navigation, ticket 01) --------

    private fun startWithFields(): String {
        start()
        val uri = open("fields.tl", FIELDS)
        diagnosticsFor(uri)
        return uri
    }

    @Test
    fun `definition on a method body's name lands on the field declaration's name`() {
        val uri = startWithFields()
        // "function Session:draw" -> draw at 7:17, declared as "draw: function(...)" at 5:3
        assertLocation(at("textDocument/definition", uri, line = 7, character = 17), uri, line = 5, character = 3)
    }

    @Test
    fun `definition on a non-function field's use lands on its name, not the record or a nested record's field`() {
        val uri = startWithFields()
        // "self.w" -> w at 8:14, declared at 4:3 (Options also has a w, at 2:6)
        assertLocation(at("textDocument/definition", uri, line = 8, character = 14), uri, line = 4, character = 3)
    }

    @Test
    fun `definition on a field declaration's name is the declaration itself`() {
        val uri = startWithFields()
        assertLocation(at("textDocument/definition", uri, line = 5, character = 3), uri, line = 5, character = 3)
        assertLocation(at("textDocument/definition", uri, line = 4, character = 3), uri, line = 4, character = 3)
        assertLocation(at("textDocument/definition", uri, line = 2, character = 6), uri, line = 2, character = 6)
    }

    @Test
    fun `a parameter of a function-typed field is not a field declaration`() {
        val uri = startWithFields()
        // "draw: function(self, x: number)" -> x at 5:24
        val location = at("textDocument/definition", uri, line = 5, character = 24)
        assertTrue(location.isJsonNull || location.asJsonObject.getAsJsonObject("range")
            .getAsJsonObject("start").get("line").asInt != 5, "got $location")
    }

    @Test
    fun `references of a function-typed field are the same from its declaration, its method body and a call`() {
        val uri = startWithFields()
        val expected = listOf(5 to 3, 7 to 17, 11 to 2)
        assertEquals(expected, references(uri, line = 5, character = 3, includeDeclaration = true))
        assertEquals(expected, references(uri, line = 7, character = 17, includeDeclaration = true))
        assertEquals(expected, references(uri, line = 11, character = 2, includeDeclaration = true))
        assertEquals(listOf(7 to 17, 11 to 2), references(uri, line = 5, character = 3, includeDeclaration = false))
    }

    @Test
    fun `references of a non-function field skip a nested record's field of the same name`() {
        val uri = startWithFields()
        // "{ w = 1 }" -> the key at 10:21 sets Session's w
        assertEquals(listOf(4 to 3, 8 to 14, 10 to 21, 11 to 9), references(uri, line = 4, character = 3, includeDeclaration = true))
    }

    // --- workspace-wide references (.scratch/navigation, ticket 02) -------------------

    private fun startWithShapes(): String {
        start { root ->
            File(root, "shapes.tl").writeText("global record Shape\n   sides: integer\nend\n")
            File(root, "other.tl").writeText(
                "require(\"shapes\")\nlocal function area(s: Shape): integer return s.sides end\nreturn area\n")
            File(root, "build").mkdirs()
            File(root, "build/copy.tl").writeText("require(\"shapes\")\nlocal c: Shape = nil\nreturn c\n")
            File(root, "tlconfig.lua").writeText("return { build_dir = \"build\" }\n")
        }
        val uri = open("main.tl", "require(\"shapes\")\nlocal sq: Shape = { sides = 4 }\nprint(sq.sides)\n")
        diagnosticsFor(uri)
        return uri
    }

    @Test
    fun `references of a global type reach files that were never opened, but not the build dir`() {
        val uri = startWithShapes()
        // "local sq: Shape" -> Shape at 1:10
        assertEquals(
            listOf(Triple("main.tl", 1, 10), Triple("other.tl", 1, 23), Triple("shapes.tl", 0, 14)),
            referencesAcross(uri, line = 1, character = 10, includeDeclaration = true),
        )
    }

    @Test
    fun `references of a field reach its declaration and uses in other files`() {
        val uri = startWithShapes()
        // "print(sq.sides)" -> sides at 2:9
        assertEquals(
            listOf(Triple("main.tl", 1, 20), Triple("main.tl", 2, 9), Triple("other.tl", 1, 48), Triple("shapes.tl", 1, 3)),
            referencesAcross(uri, line = 2, character = 9, includeDeclaration = true),
        )
    }

    @Test
    fun `references follow unsaved edits to the open file and files saved since`() {
        val uri = startWithShapes()
        referencesAcross(uri, line = 1, character = 10, includeDeclaration = true)

        change(uri, "\nrequire(\"shapes\")\nlocal sq: Shape = { sides = 4 }\nprint(sq.sides)\n", version = 2)
        diagnosticsFor(uri)
        watchedChange(writeFile("third.tl", "require(\"shapes\")\nlocal t: Shape = nil\nreturn t\n"), type = 1)

        assertEquals(
            listOf(Triple("main.tl", 2, 10), Triple("other.tl", 1, 23), Triple("shapes.tl", 0, 14), Triple("third.tl", 1, 9)),
            referencesAcross(uri, line = 2, character = 10, includeDeclaration = true),
        )
    }

    // --- highlight usages and rename (.scratch/navigation, tickets 04, 05) --------------

    @Test
    fun `initialize advertises highlight usages and rename with prepare`() {
        val capabilities = start().getAsJsonObject("result").getAsJsonObject("capabilities")
        assertEquals(true, capabilities.get("documentHighlightProvider").asBoolean)
        assertEquals(true, capabilities.getAsJsonObject("renameProvider").get("prepareProvider").asBoolean)
    }

    @Test
    fun `highlight usages marks declarations and assignments as writes, skipping a same-named local elsewhere`() {
        start()
        val uri = open("hl.tl", """
            local x = 1
            x = x + 1
            print(x)
            local function g(): number
              local x = 2
              return x
            end
            return g
        """.trimIndent())
        diagnosticsFor(uri)

        val write = 3
        val read = 2
        assertEquals(
            listOf(Triple(0, 6, write), Triple(1, 0, write), Triple(1, 4, read), Triple(2, 6, read)),
            highlights(uri, line = 2, character = 6),
        )
    }

    @Test
    fun `highlight usages of a field marks its declaration and method body as writes`() {
        val uri = startWithFields()
        val write = 3
        val read = 2
        assertEquals(
            listOf(Triple(5, 3, write), Triple(7, 17, write), Triple(11, 2, read)),
            highlights(uri, line = 11, character = 2),
        )
    }

    @Test
    fun `highlight usages on a keyword is null`() {
        start()
        val uri = open("hl.tl", "local x = 1\nreturn x\n")
        diagnosticsFor(uri)
        assertTrue(at("textDocument/documentHighlight", uri, line = 1, character = 2).isJsonNull)
    }

    @Test
    fun `prepare rename gives the name's range, null off a name`() {
        start()
        val uri = open("rn.tl", "local count = 1\nreturn count\n")
        diagnosticsFor(uri)

        val range = at("textDocument/prepareRename", uri, line = 1, character = 9).asJsonObject
        assertEquals(1 to 7, range.getAsJsonObject("start").let { it.get("line").asInt to it.get("character").asInt })
        assertEquals(1 to 12, range.getAsJsonObject("end").let { it.get("line").asInt to it.get("character").asInt })
        assertTrue(at("textDocument/prepareRename", uri, line = 1, character = 2).isJsonNull)
    }

    @Test
    fun `rename refuses a symbol declared outside the project, or not by name`() {
        start()
        val uri = open("rn.tl", """
            local record R
              n: number
            end
            function R:get(): number
              return self.n
            end
            print(R)
        """.trimIndent())
        diagnosticsFor(uri)

        // "print(R)" -> print at 6:0; "return self.n" -> self at 4:9
        for ((line, character) in listOf(6 to 0, 4 to 9)) {
            val error = renameError("textDocument/prepareRename", uri, line, character)
            assertTrue(error.contains("not declared by name in the project"), error)
        }
    }

    @Test
    fun `rename of a global type edits every workspace file, but not the build dir`() {
        val uri = startWithShapes()
        // "local sq: Shape" -> Shape at 1:10
        assertEquals(
            listOf(Triple("main.tl", 1, 10), Triple("other.tl", 1, 23), Triple("shapes.tl", 0, 14)),
            renameEdits(uri, line = 1, character = 10, newName = "Polygon"),
        )
    }

    @Test
    fun `rename of a module function reaches its callers in other files`() {
        start { root ->
            File(root, "util.tl").writeText("local M = {}\nfunction M.twice(n: integer): integer return n * 2 end\nreturn M\n")
            File(root, "unrelated.tl").writeText("local M = {}\nreturn M\n")
        }
        val uri = open("main.tl", "local util = require(\"util\")\nprint(util.twice(2))\n")
        diagnosticsFor(uri)

        // "print(util.twice(2))" -> twice at 1:11, declared at "function M.twice" 1:11
        assertTrue(at("textDocument/prepareRename", uri, line = 1, character = 11).isJsonObject)
        assertEquals(
            listOf(Triple("main.tl", 1, 11), Triple("util.tl", 1, 11)),
            renameEdits(uri, line = 1, character = 11, newName = "double"),
        )
    }

    @Test
    fun `rename of a local leaves a table key of the same name alone`() {
        start()
        val uri = open("rn.tl", """
            local record P
              x: number
            end
            local x = 1
            local p: P = { x = x }
            print(p.x, x)
        """.trimIndent())
        diagnosticsFor(uri)

        assertEquals(
            listOf(Triple("rn.tl", 3, 6), Triple("rn.tl", 4, 19), Triple("rn.tl", 5, 11)),
            renameEdits(uri, line = 3, character = 6, newName = "y"),
        )
    }

    @Test
    fun `rename of a local exported under its own name reaches the field's users`() {
        val util = "local function twice(n: integer): integer return n * 2 end\nreturn { twice = twice }\n"
        start { root ->
            File(root, "util.tl").writeText(util)
            File(root, "main.tl").writeText("local util = require(\"util\")\nprint(util.twice(2))\n")
        }
        val uri = open("util.tl", util)
        diagnosticsFor(uri)

        assertEquals(
            listOf(Triple("main.tl", 1, 11), Triple("util.tl", 0, 15), Triple("util.tl", 1, 9), Triple("util.tl", 1, 17)),
            renameEdits(uri, line = 0, character = 15, newName = "double"),
        )
    }

    @Test
    fun `rename of a local stays in its file`() {
        // other.tl's field `twice` holds util's function, so the scan resolves it to that local.
        val util = "local function twice() end\nreturn { run = twice }\n"
        start { root ->
            File(root, "util.tl").writeText(util)
            File(root, "other.tl").writeText("local util = require(\"util\")\nlocal t = { twice = util.run }\nt.twice()\n")
        }
        val uri = open("util.tl", util)
        diagnosticsFor(uri)

        assertEquals(
            listOf(Triple("util.tl", 0, 15), Triple("util.tl", 1, 15)),
            renameEdits(uri, line = 0, character = 15, newName = "double"),
        )
    }

    @Test
    fun `rename of a field edits its declaration, method body, uses and constructor keys`() {
        val uri = startWithFields()
        assertEquals(
            listOf(Triple("fields.tl", 4, 3), Triple("fields.tl", 8, 14), Triple("fields.tl", 10, 21), Triple("fields.tl", 11, 9)),
            renameEdits(uri, line = 10, character = 21, newName = "width"),
        )
    }

    @Test
    fun `rename refuses a new name that isn't one identifier`() {
        start()
        val uri = open("rn.tl", "local count = 1\nreturn count\n")
        diagnosticsFor(uri)
        for (bad in listOf("end", "a b", "1x", "", "x.y")) {
            val error = renameError("textDocument/rename", uri, line = 1, character = 9, newName = bad)
            assertTrue(error.contains("not a valid Teal name"), error)
        }
    }

    // --- rename conflict check (.scratch/navigation, ticket 07) ----------------------

    private val scopes = """
        local x = 1
        do
           local y = 2
           print(x, y)
        end
        local function f(): integer
           local w = 1
           return w
        end
        local function g(): integer
           local b = 2
           return b
        end
        print(x, f(), g())
    """.trimIndent() + "\n"

    @Test
    fun `rename refuses a new name an inner declaration would shadow the renamed local with`() {
        start()
        val uri = open("rn.tl", scopes)
        diagnosticsFor(uri)
        // "local x = 1" -> x at 0:6; "print(x, y)" in the do block would reach the inner y
        assertEquals(
            "Can't rename `x` to `y`: the `x` at rn.tl:4 would then mean the `y` declared at rn.tl:3",
            renameError("textDocument/rename", uri, line = 0, character = 6, newName = "y"),
        )
    }

    @Test
    fun `rename refuses a new name whose uses the renamed local would capture`() {
        start()
        val uri = open("rn.tl", scopes)
        diagnosticsFor(uri)
        // "local y = 2" -> y at 2:9; the x of "print(x, y)" would reach it
        assertEquals(
            "Can't rename `y` to `x`: `x` at rn.tl:4 would then mean the renamed `y`",
            renameError("textDocument/rename", uri, line = 2, character = 9, newName = "x"),
        )
    }

    @Test
    fun `rename refuses a local name already declared in the same scope`() {
        start()
        val uri = open("rn.tl", "local a = 1\nlocal b = 2\nprint(b)\n")
        diagnosticsFor(uri)
        val error = renameError("textDocument/rename", uri, line = 0, character = 6, newName = "b")
        assertTrue(error.startsWith("Can't rename `a` to `b`: tl would then report at rn.tl:2: variable shadows"), error)
    }

    @Test
    fun `rename refuses a field or method name the record already has`() {
        start()
        val uri = open("rn.tl", """
            local record R
               n: integer
               m: integer
            end
            function R:a(): integer return self.n end
            function R:b(): integer return self.m end
            local r: R = { n = 1, m = 2 }
            print(r:a(), r:b())
            return R
        """.trimIndent())
        diagnosticsFor(uri)

        // "n: integer" -> n at 1:3
        val field = renameError("textDocument/rename", uri, line = 1, character = 3, newName = "m")
        assertTrue(field.startsWith("Can't rename `n` to `m`: tl would then report at rn.tl:3: attempt to redeclare field 'm'"), field)
        // "function R:a()" -> a at 4:11
        assertEquals(
            "Can't rename `a` to `b`: `b` at rn.tl:6 would then mean the renamed `a`",
            renameError("textDocument/rename", uri, line = 4, character = 11, newName = "b"),
        )
    }

    @Test
    fun `rename refuses a global name another file declares`() {
        start { root ->
            File(root, "util.tl").writeText("global function helper(): integer return 1 end\n")
            File(root, "other.tl").writeText("global function assist(): string return \"\" end\n")
        }
        val uri = open("main.tl", "require(\"util\")\nrequire(\"other\")\nprint(helper(), assist())\n")
        diagnosticsFor(uri)

        // "print(helper(), ...)" -> helper at 2:6
        assertEquals(
            "Can't rename `helper` to `assist`: the `helper` at main.tl:3 would then mean the `assist` declared at other.tl:1",
            renameError("textDocument/rename", uri, line = 2, character = 6, newName = "assist"),
        )
        assertEquals(
            listOf(Triple("main.tl", 2, 6), Triple("util.tl", 0, 16)),
            renameEdits(uri, line = 2, character = 6, newName = "aid"),
        )
    }

    @Test
    fun `rename goes through when the new name only coincides with another function's local or another record's field`() {
        start()
        val uri = open("rn.tl", scopes)
        diagnosticsFor(uri)
        // "local w = 1" -> w at 6:9; g has its own b
        assertEquals(
            listOf(Triple("rn.tl", 6, 9), Triple("rn.tl", 7, 10)),
            renameEdits(uri, line = 6, character = 9, newName = "b"),
        )

        val shapes = open("shapes.tl", """
            local record Square
               side: integer
            end
            local record Polygon
               side: integer
               corners: integer
            end
            local s: Square = { side = 2 }
            local p: Polygon = { side = 3, corners = 3 }
            print(s.side, p.side, p.corners)
        """.trimIndent())
        diagnosticsFor(shapes)
        // "side: integer" of Square -> side at 1:3
        assertEquals(
            listOf(Triple("shapes.tl", 1, 3), Triple("shapes.tl", 7, 20), Triple("shapes.tl", 9, 8)),
            renameEdits(shapes, line = 1, character = 3, newName = "corners"),
        )
    }

    // --- Go to Implementation (.scratch/navigation, ticket 03) ------------------------

    private val api = "global record Api\n   run: function(n: integer)\n   count: integer\nend\n"
    private val bodyA = "require(\"api\")\nfunction Api.run(n: integer) print(n) end\n"
    private val bodyB = "require(\"api\")\nApi.run = function(n: integer) print(n + 1) end\n"

    private fun startWithApi(): String {
        start { root ->
            File(root, "api.tl").writeText(api)
            File(root, "a.tl").writeText(bodyA)
            File(root, "b.tl").writeText(bodyB)
        }
        val uri = open("main.tl", "require(\"api\")\nApi.run(Api.count)\n")
        diagnosticsFor(uri)
        return uri
    }

    /** Implementations as (file name, line, character), sorted. */
    private fun implementations(uri: String, line: Int, character: Int): List<Triple<String, Int, Int>> =
        at("textDocument/implementation", uri, line, character).asJsonArray.map {
            val obj = it.asJsonObject
            val start = obj.getAsJsonObject("range").getAsJsonObject("start")
            Triple(File(URI(obj.get("uri").asString)).name, start.get("line").asInt, start.get("character").asInt)
        }.sortedWith(compareBy({ it.first }, { it.second }, { it.third }))

    @Test
    fun `initialize advertises implementation`() {
        val capabilities = start().getAsJsonObject("result").getAsJsonObject("capabilities")
        assertEquals(true, capabilities.get("implementationProvider").asBoolean)
    }

    @Test
    fun `implementation of a field lists its method bodies in every file, from a call, the declaration or a body`() {
        val main = startWithApi()
        val expected = listOf(Triple("a.tl", 1, 13), Triple("b.tl", 1, 4))
        // "Api.run(Api.count)" -> run at 1:4
        assertEquals(expected, implementations(main, line = 1, character = 4))

        val declaration = open("api.tl", api)
        diagnosticsFor(declaration)
        assertEquals(expected, implementations(declaration, line = 1, character = 3))

        val body = open("b.tl", bodyB)
        diagnosticsFor(body)
        assertEquals(expected, implementations(body, line = 1, character = 4))
    }

    @Test
    fun `implementation of a method declared with a colon lands on its body's name`() {
        val uri = startWithFields()
        assertEquals(listOf(Triple("fields.tl", 7, 17)), implementations(uri, line = 5, character = 3))
        assertEquals(listOf(Triple("fields.tl", 7, 17)), implementations(uri, line = 11, character = 2))
    }

    @Test
    fun `implementation of a record name or a non-function field is empty`() {
        val main = startWithApi()
        assertEquals(emptyList<Triple<String, Int, Int>>(), implementations(main, line = 1, character = 12)) // count
        assertEquals(emptyList<Triple<String, Int, Int>>(), implementations(main, line = 1, character = 0)) // Api
    }

    // --- missing-require quick fix ---------------------------------------------------

    @Test
    fun `offers one add-require action for a global record declared in another module`() {
        start()
        writeFile("src/engine/types.tl", "global record Unrelated\nend\n")
        writeFile("src/entities/player.tl", PLAYER_RECORD)
        val (uri, diagnostics) = openWorkspaceDocument("src/engine/run.tl", USES_PLAYER)

        val actions = codeActions(uri, unknownTypeDiagnostic(diagnostics))

        assertEquals(1, actions.size)
        val action = actions[0]
        assertEquals("Add require(\"src.entities.player\")", action.get("title").asString)
        assertEquals("quickfix", action.get("kind").asString)
        val edit = singleEdit(action, uri)
        assertEquals("require(\"src.entities.player\")\n", edit.get("newText").asString)
        // Right after the last real require (line 0); the commented-out one doesn't count.
        assertEquals(1, edit.getAsJsonObject("range").getAsJsonObject("start").get("line").asInt)
    }

    @Test
    fun `offers one action per module when several declare the same global`() {
        start()
        writeFile("src/engine/types.tl", "")
        writeFile("src/entities/player.tl", PLAYER_RECORD)
        writeFile("src/legacy/player.tl", PLAYER_RECORD)
        val (uri, diagnostics) = openWorkspaceDocument("src/engine/run.tl", USES_PLAYER)

        assertEquals(
            listOf("Add require(\"src.entities.player\")", "Add require(\"src.legacy.player\")"),
            codeActions(uri, unknownTypeDiagnostic(diagnostics)).map { it.get("title").asString },
        )
    }

    @Test
    fun `offers nothing for a local record returned by its module, or from a hidden directory`() {
        start()
        writeFile("src/engine/types.tl", "")
        writeFile("src/entities/player.tl", "local record Player\n  name: string\nend\nreturn Player\n")
        writeFile(".scratch/player.tl", PLAYER_RECORD)
        val (uri, diagnostics) = openWorkspaceDocument("src/engine/run.tl", USES_PLAYER)

        assertEquals(0, codeActions(uri, unknownTypeDiagnostic(diagnostics)).size)
    }

    @Test
    fun `offers a module declaring the global inside a block`() {
        start()
        writeFile("src/engine/types.tl", "")
        writeFile("src/entities/player.tl", "do\n  global record Player\n    name: string\n  end\nend\n")
        val (uri, diagnostics) = openWorkspaceDocument("src/engine/run.tl", USES_PLAYER)

        assertEquals(
            listOf("Add require(\"src.entities.player\")"),
            codeActions(uri, unknownTypeDiagnostic(diagnostics)).map { it.get("title").asString },
        )
    }

    @Test
    fun `offers a module created after the first ask once the watcher reports it`() {
        start()
        writeFile("src/engine/types.tl", "")
        val (uri, diagnostics) = openWorkspaceDocument("src/engine/run.tl", USES_PLAYER)
        val diagnostic = unknownTypeDiagnostic(diagnostics)
        assertEquals(0, codeActions(uri, diagnostic).size)

        watchedChange(writeFile("src/entities/player.tl", PLAYER_RECORD), type = 1)
        assertEquals(listOf("Add require(\"src.entities.player\")"), codeActions(uri, diagnostic).map { it.get("title").asString })
    }

    @Test
    fun `follows a folder moved on disk, reported as the folder alone`() {
        start()
        writeFile("src/engine/types.tl", "")
        writeFile("src/entities/player.tl", PLAYER_RECORD)
        val (uri, diagnostics) = openWorkspaceDocument("src/engine/run.tl", USES_PLAYER)
        val diagnostic = unknownTypeDiagnostic(diagnostics)
        assertEquals(listOf("Add require(\"src.entities.player\")"), codeActions(uri, diagnostic).map { it.get("title").asString })

        val old = File(projectRoot, "src/entities")
        val moved = File(projectRoot, "src/actors")
        assertTrue(old.renameTo(moved))
        // As LSP4IJ reports a folder move: the folder's paths only, which no "*.tl" glob matches.
        watchedChange(old, type = 3)
        watchedChange(moved, type = 1)
        assertEquals(listOf("Add require(\"src.actors.player\")"), codeActions(uri, diagnostic).map { it.get("title").asString })
    }

    @Test
    fun `offers a module whose global is declared in its unsaved editor text`() {
        start()
        writeFile("src/engine/types.tl", "")
        writeFile("src/entities/player.tl", "")
        val (uri, diagnostics) = openWorkspaceDocument("src/engine/run.tl", USES_PLAYER)
        val player = open("src/entities/player.tl", "")
        change(player, PLAYER_RECORD, version = 2)

        assertEquals(
            listOf("Add require(\"src.entities.player\")"),
            codeActions(uri, unknownTypeDiagnostic(diagnostics)).map { it.get("title").asString },
        )
    }

    @Test
    fun `does not offer a module the file already requires`() {
        start()
        writeFile("src/engine/types.tl", "")
        writeFile("src/entities/player.tl", PLAYER_RECORD)
        val (uri, _) = openWorkspaceDocument(
            "src/engine/run.tl",
            USES_PLAYER.replace("-- require(\"src.entities.player\")", "require(\"src.entities.player\")"),
        )
        // The file now type-checks, so feed a synthetic diagnostic: the module
        // must still be skipped because it is already required.
        val synthetic = gson.toJsonTree(mapOf(
            "range" to mapOf(
                "start" to mapOf("line" to 3, "character" to 24),
                "end" to mapOf("line" to 3, "character" to 30),
            ),
            "message" to "unknown type Player",
        )).asJsonObject

        assertEquals(0, codeActions(uri, synthetic).size)
    }

    @Test
    fun `applying the action clears the unknown type diagnostic`() {
        start()
        writeFile("src/engine/types.tl", "")
        writeFile("src/entities/player.tl", PLAYER_RECORD)
        val (uri, diagnostics) = openWorkspaceDocument("src/engine/run.tl", USES_PLAYER)
        val edit = singleEdit(codeActions(uri, unknownTypeDiagnostic(diagnostics))[0], uri)

        val lines = USES_PLAYER.lines().toMutableList()
        lines.add(edit.getAsJsonObject("range").getAsJsonObject("start").get("line").asInt, edit.get("newText").asString.removeSuffix("\n"))
        change(uri, lines.joinToString("\n"), version = 2)

        val after = diagnosticsFor(uri).map { it.asJsonObject.get("message").asString }
        assertTrue(after.none { it.startsWith("unknown type") }, "got: $after")
    }

    // --- go to require target ----------------------------------------------------------

    @Test
    fun `definition on a require string jumps to the top of the required module`() {
        start()
        val target = writeFile("src/engine/run.tl", "local M = {}\nreturn M\n")
        val text = "local run = require(\"src.engine.run\")\nreturn run\n"
        val (uri, _) = openWorkspaceDocument("src/main.tl", text)

        assertLocation(at("textDocument/definition", uri, line = 0, character = text.indexOf("engine")), fileUri(target), 0, 0)
        // The quotes count as part of the string.
        assertLocation(at("textDocument/definition", uri, line = 0, character = text.indexOf('"')), fileUri(target), 0, 0)
    }

    @Test
    fun `definition on a no-parens require resolves the init file`() {
        start()
        val target = writeFile("src/engine/init.tl", "global record Engine\nend\n")
        val text = "require \"src.engine\"\n"
        val (uri, _) = openWorkspaceDocument("src/main.tl", text)

        assertLocation(at("textDocument/definition", uri, line = 0, character = text.indexOf('"')), fileUri(target), 0, 0)
    }

    @Test
    fun `require targets resolve in priority order`() {
        start()
        writeFile("a/b.lua", "")
        writeFile("a/b/init.tl", "")
        val dtl = writeFile("a/b.d.tl", "")
        val text = "require(\"a.b\")\n"
        val (uri, _) = openWorkspaceDocument("main.tl", text)

        assertLocation(at("textDocument/definition", uri, line = 0, character = 10), fileUri(dtl), 0, 0)
    }

    @Test
    fun `definition on an unresolvable require returns null`() {
        start()
        val text = "local s = require(\"not.here\")\nreturn s\n"
        val (uri, _) = openWorkspaceDocument("src/main.tl", text)

        assertTrue(at("textDocument/definition", uri, line = 0, character = text.indexOf("not")).isJsonNull)
    }

    // --- module folders (tlconfig.lua include_dir) -------------------------------------

    @Test
    fun `module not found names the folders searched and include_dir`() {
        start()
        writeFile("scripts/shop/cart.tl", "return {}\n")
        val (_, diagnostics) = openWorkspaceDocument("scripts/main.tl", "local cart = require(\"shop.cart\")\nreturn cart\n")

        assertEquals(
            listOf("module not found: 'shop.cart' (project folders searched: the root; add others to include_dir in tlconfig.lua)"),
            diagnostics.map { it.get("message").asString },
        )
    }

    @Test
    fun `include_dir folders serve requires, require targets and quick-fix module names`() {
        start { root ->
            File(root, "tlconfig.lua").writeText("return { include_dir = { \"scripts\" } }\n")
            File(root, "scripts/shop").mkdirs()
            File(root, "scripts/shop/cart.tl").writeText("local record Cart\n  total: integer\nend\nreturn Cart\n")
            File(root, "scripts/shop/player.tl").writeText(PLAYER_RECORD)
        }
        val text = "local Cart = require(\"shop.cart\")\nlocal function greet(p: Player): string\n  return p.name\nend\nreturn { Cart, greet }\n"
        val (uri, diagnostics) = openWorkspaceDocument("scripts/main.tl", text)

        val messages = diagnostics.map { it.get("message").asString }
        assertTrue(messages.none { it.startsWith("module not found") }, "got: $messages")
        assertLocation(
            at("textDocument/definition", uri, line = 0, character = text.indexOf("shop")),
            fileUri(File(projectRoot, "scripts/shop/cart.tl")), 0, 0,
        )
        assertEquals(
            listOf("Add require(\"shop.player\")"),
            codeActions(uri, unknownTypeDiagnostic(diagnostics)).map { it.get("title").asString },
        )
    }

    @Test
    fun `definition on a string that is not a require argument returns null`() {
        start()
        val text = "print(\"src.engine.run\")\n"
        val (uri, _) = openWorkspaceDocument("src/main.tl", text)

        assertTrue(at("textDocument/definition", uri, line = 0, character = 10).isJsonNull)
    }

    // --- document symbols (Structure view) ------------------------------------------------

    @Test
    fun `initialize advertises document symbols`() {
        val capabilities = start().getAsJsonObject("result").getAsJsonObject("capabilities")
        assertEquals(true, capabilities.get("documentSymbolProvider").asBoolean)
    }

    @Test
    fun `document symbols nest type members and the functions a body declares, methods beside their record`() {
        start()
        val uri = open("player.tl", """
            local record Player
              enum State
                "idle"
              end
              name: string
              update: function(self: Player, dt: number)
            end
            function Player:update(dt: number)
              local speed = 2
              local function step() end
            end
            local M = {}
            M.make = function(): Player return {} end
            global count = 0
            return M
        """.trimIndent())

        assertEquals(
            listOf(
                "Player Class 0:0-6:3 @0:13",
                "  State Enum 1:2-3:5 @1:7",
                "    \"idle\" EnumMember 2:4-2:10 @2:4",
                "  name Field 4:2-4:14 @4:2",
                "  update Method 5:2-5:44 @5:2",
                "Player:update Method 7:0-10:3 @7:16",
                "  step Function 9:2-9:27 @9:17",
                "M Variable 11:0-11:12 @11:6",
                "M.make Function 12:0-12:41 @12:2",
                "count Variable 13:0-13:16 @13:7",
            ),
            documentSymbols(uri),
        )
    }

    @Test
    fun `document symbols follow unsaved edits and keep what a broken file still declares`() {
        start()
        val uri = open("edit.tl", "local function a() end\n")
        assertEquals(listOf("a Function 0:0-0:22 @0:15"), documentSymbols(uri))

        change(uri, "local function a() end\nlocal function b(\n", version = 2)
        assertEquals("a Function 0:0-0:22 @0:15", documentSymbols(uri).first())
    }

    // Each symbol as "name Kind start-end @selection start", children indented below it.
    private fun documentSymbols(uri: String): List<String> {
        val kinds = mapOf(5 to "Class", 6 to "Method", 8 to "Field", 10 to "Enum", 11 to "Interface", 12 to "Function",
            13 to "Variable", 22 to "EnumMember", 26 to "TypeParameter")
        fun pos(p: JsonObject) = "${p.get("line").asInt}:${p.get("character").asInt}"
        val out = mutableListOf<String>()
        fun walk(symbols: JsonArray, indent: String) {
            for (element in symbols) {
                val symbol = element.asJsonObject
                val range = symbol.getAsJsonObject("range")
                out += indent + symbol.get("name").asString + " " + kinds.getValue(symbol.get("kind").asInt) + " " +
                    pos(range.getAsJsonObject("start")) + "-" + pos(range.getAsJsonObject("end")) +
                    " @" + pos(symbol.getAsJsonObject("selectionRange").getAsJsonObject("start"))
                walk(symbol.getAsJsonArray("children"), "$indent  ")
            }
        }
        walk(request("textDocument/documentSymbol", mapOf("textDocument" to mapOf("uri" to uri)))
            .getAsJsonArray("result"), "")
        return out
    }

    // --- workspace symbols (Go to Symbol) ------------------------------------------------

    @Test
    fun `initialize advertises workspace symbols`() {
        val capabilities = start().getAsJsonObject("result").getAsJsonObject("capabilities")
        assertEquals(true, capabilities.get("workspaceSymbolProvider").asBoolean)
    }

    private fun startWithPlayerSymbols(): String {
        start { root ->
            File(root, "player.tl").writeText("""
                local record Player
                  record Stats
                    hp: integer
                  end
                  enum State
                    "idle"
                  end
                  update: function(self: Player, dt: number)
                end
                function Player:update(dt: number)
                  local function step() end
                end
                return Player
            """.trimIndent() + "\n")
            File(root, "main.tl").writeText("local function stale() end\n")
        }
        return open("main.tl", "local function fresh() end\n")
    }

    @Test
    fun `workspace symbols cover closed files and open ones as edited, members with their container, no enum values`() {
        val uri = startWithPlayerSymbols()
        assertEquals(
            listOf(
                "fresh Function - main.tl@0:15-20",
                "Player Class - player.tl@0:13-19",
                "Stats Class Player player.tl@1:9-14",
                "hp Field Player.Stats player.tl@2:4-6",
                "State Enum Player player.tl@4:7-12",
                "update Method Player player.tl@7:2-8",
                "update Method Player player.tl@9:16-22",
                "step Function Player:update player.tl@10:17-21",
            ),
            workspaceSymbols(""),
        )
        assertEquals(uri, workspaceSymbolsJson("fresh").single().getAsJsonObject("location").get("uri").asString)
    }

    @Test
    fun `workspace symbols keep the names a query's letters spell in order, ignoring case and pattern syntax`() {
        startWithPlayerSymbols()
        assertEquals(
            listOf("update Method Player player.tl@7:2-8", "update Method Player player.tl@9:16-22"),
            workspaceSymbols("*uPd"),
        )
        assertEquals(listOf("Stats Class Player player.tl@1:9-14"), workspaceSymbols("sts"))
        assertEquals(emptyList<String>(), workspaceSymbols("nothing"))
    }

    private fun workspaceSymbolsJson(query: String): List<JsonObject> =
        request("workspace/symbol", mapOf("query" to query)).getAsJsonArray("result").map { it.asJsonObject }

    // Each symbol as "name Kind container file@line:start-end", "-" for no container.
    private fun workspaceSymbols(query: String): List<String> {
        val kinds = mapOf(5 to "Class", 6 to "Method", 8 to "Field", 10 to "Enum", 12 to "Function", 13 to "Variable")
        return workspaceSymbolsJson(query).map { symbol ->
            val location = symbol.getAsJsonObject("location")
            val range = location.getAsJsonObject("range")
            val start = range.getAsJsonObject("start")
            symbol.get("name").asString + " " + kinds.getValue(symbol.get("kind").asInt) + " " +
                (symbol.get("containerName")?.asString ?: "-") + " " + File(URI(location.get("uri").asString)).name +
                "@" + start.get("line").asInt + ":" + start.get("character").asInt + "-" +
                range.getAsJsonObject("end").get("character").asInt
        }
    }

    // --- semantic highlighting ----------------------------------------------------------

    @Test
    fun `initialize advertises full semantic tokens with the legend`() {
        val provider = start().getAsJsonObject("result").getAsJsonObject("capabilities")
            .getAsJsonObject("semanticTokensProvider")
        assertTrue(provider.get("full").asBoolean)
        val legend = provider.getAsJsonObject("legend")
        assertTrue(legend.getAsJsonArray("tokenTypes").map { it.asString }.containsAll(
            listOf("class", "parameter", "variable", "property", "function", "method", "keyword"),
        ))
        assertTrue(legend.getAsJsonArray("tokenModifiers").map { it.asString }.containsAll(
            listOf("declaration", "readonly", "defaultLibrary", "global"),
        ))
    }

    @Test
    fun `semantic tokens classify each kind of identifier`() {
        val tokens = startWithSemantic()
        fun check(word: String, occurrence: Int, type: String, vararg modifiers: String) =
            assertEquals(type to modifiers.toSet(), tokens.at(word, occurrence), "$word #$occurrence")

        check("require", 1, "keyword")
        check("Player", 1, "class", "declaration")
        check("name", 1, "property", "declaration")
        check("update", 1, "method", "declaration")
        check("LIMIT", 1, "variable", "declaration", "readonly")
        check("counter", 1, "variable", "declaration", "global")
        check("heal", 1, "function", "declaration")
        check("p", 1, "parameter", "declaration")
        check("Player", 3, "class")
        check("total", 1, "variable", "declaration")
        check("amount", 2, "parameter")
        check("LIMIT", 2, "variable", "readonly")
        check("counter", 2, "variable", "global")
        check("print", 1, "function", "global", "defaultLibrary")
        check("p", 2, "parameter")
        check("name", 2, "property")
        check("string", 1, "type", "defaultLibrary")
        check("number", 1, "type", "defaultLibrary")
        check("integer", 1, "type", "defaultLibrary")
        check("boolean", 1, "type", "defaultLibrary")
        check("string", 2, "variable", "global", "defaultLibrary")
        check("format", 1, "function")
        check("update", 2, "method")
        check("Player", 4, "class")
        check("grow", 1, "method", "declaration")
        check("self", 2, "parameter")
        check("love", 1, "variable", "global")
        check("graphics", 1, "property")
        check("Image", 1, "class")
        check("metatable", 1, "type", "defaultLibrary")
        check("FILE", 1, "type", "defaultLibrary")
        check("setmetatable", 1, "function", "global", "defaultLibrary")
    }

    @Test
    fun `semantic tokens still classify the valid part of a file that doesn't parse`() {
        val tokens = startWithSemantic(SEMANTIC_MAIN + "local broken = \n")
        assertEquals("function" to setOf("declaration"), tokens.at("heal", 1))
        assertEquals("variable" to setOf("readonly"), tokens.at("LIMIT", 2))
        assertEquals("property", tokens.at("name", 2)?.first)
    }

    // --- helpers -----------------------------------------------------------------

    private companion object {
        val SEMANTIC_LIB = """
            global type love = record
               type graphics = record
                  type Image = record
                     width: number
                  end
                  getDimensions: function(): number, number
               end
            end
        """.trimIndent() + "\n"

        val SEMANTIC_MAIN = """
            require("lib")
            local record Player
              name: string
              update: function(self: Player, dt: number)
            end
            local LIMIT <const> = 10
            global counter: integer = 0
            local function heal(p: Player, amount: number): boolean
              local total = amount + LIMIT + counter
              print(p.name, string.format("%d", total))
              p:update(1)
              return true
            end
            function Player:grow(x: number): number
              return x + #self.name
            end
            local w, _h = love.graphics.getDimensions()
            local function width(img: love.graphics.Image): number
              return img.width + w
            end
            print(heal, width)
            local Player_mt: metatable<Player> = { __index = Player }
            local f: FILE = io.stdout
            print(setmetatable({ name = "x" }, Player_mt), f)
        """.trimIndent() + "\n"

        const val MAIN_USING_DEP = "local dep = require(\"dep\")\nlocal n: integer = dep.value()\nprint(n)\n"

        val GEOMETRY = """
            local record Point
               x: number
               y: number
            end
            local M = {}
            function M.make(x: number, y: number): Point
               return { x = x, y = y }
            end
            return M
        """.trimIndent() + "\n"

        val FIELDS = """
            local record Session
               record Options
                  w: number
               end
               w: number
               draw: function(self, x: number)
            end
            function Session:draw(x: number)
               print(self.w, x)
            end
            local s: Session = { w = 1 }
            s:draw(s.w)
        """.trimIndent() + "\n"

        val GEOMETRY_MAIN = """
            local geometry = require("geometry")
            local p = geometry.make(1, 2)
            local s = "hi"
            print(p.x, s:upper())
        """.trimIndent() + "\n"

        /** Lines 22 to 26 use what 0 to 19 declare. */
        val DOCS_MAIN = """
            -- Adds two numbers.
            -- @param a the first
            local function add(a: number, b: number): number
               return a + b
            end

            local record Point
               -- Horizontal.
               x: number -- grows right
               y: number
            end

            local record Counter
               --- Steps the counter.
               step: function(self: Counter)
            end

            local M = {}
            --- Goes.
            function M.go() end

            local lib = require("lib")
            local p: Point = { x = add(1, 2), y = lib.double(2) }
            local c: Counter = {}
            c:step()
            M.go()
            print(p.x, p.y)
        """.trimIndent() + "\n"

        val DOCS_LIB = """
            local M = {}
            --- Doubles \c n.
            function M.double(n: integer): integer
               return n * 2
            end
            return M
        """.trimIndent() + "\n"
    }

    private val PLAYER_RECORD = "global record Player\n  name: string\nend\n"

    private val USES_PLAYER = """
        require("src.engine.types")
        -- require("src.entities.player")

        local function greet(p: Player): string
          return p.name
        end
        return greet
    """.trimIndent()

    private class SemanticTokens(private val text: String, private val byStart: Map<Pair<Int, Int>, Pair<String, Set<String>>>) {
        /** Type and modifiers of the [occurrence]-th (1-based) `\bword\b` in the text, or null if unclassified. */
        fun at(word: String, occurrence: Int): Pair<String, Set<String>>? {
            val match = Regex("\\b${Regex.escape(word)}\\b").findAll(text).elementAtOrNull(occurrence - 1)
                ?: error("'$word' #$occurrence not in the text")
            val before = text.substring(0, match.range.first)
            return byStart[before.count { it == '\n' } to match.range.first - (before.lastIndexOf('\n') + 1)]
        }
    }

    private fun startWithSemantic(text: String = SEMANTIC_MAIN): SemanticTokens {
        val legend = semanticLegend(start())
        File(projectRoot, "lib.d.tl").writeText(SEMANTIC_LIB)
        val uri = open("main.tl", text)
        diagnosticsFor(uri)
        return semanticTokens(uri, text, legend)
    }

    private fun semanticLegend(initializeResponse: JsonObject): JsonObject =
        initializeResponse.getAsJsonObject("result").getAsJsonObject("capabilities")
            .getAsJsonObject("semanticTokensProvider").getAsJsonObject("legend")

    /** The semantic tokens of the open document [uri], whose current text is [text]. */
    private fun semanticTokens(uri: String, text: String, legend: JsonObject): SemanticTokens {
        val types = legend.getAsJsonArray("tokenTypes").map { it.asString }
        val modifiers = legend.getAsJsonArray("tokenModifiers").map { it.asString }
        val response = request("textDocument/semanticTokens/full", mapOf("textDocument" to mapOf("uri" to uri)))
        val data = response.getAsJsonObject("result").getAsJsonArray("data").map { it.asInt }
        val byStart = mutableMapOf<Pair<Int, Int>, Pair<String, Set<String>>>()
        var line = 0
        var char = 0
        for (k in data.indices step 5) {
            if (data[k] > 0) char = 0
            line += data[k]
            char += data[k + 1]
            val mods = modifiers.indices.filter { data[k + 4] and (1 shl it) != 0 }.map { modifiers[it] }.toSet()
            byStart[line to char] = types[data[k + 3]] to mods
        }
        return SemanticTokens(text, byStart)
    }

    private fun writeFile(path: String, text: String): File =
        File(projectRoot, path).apply { parentFile.mkdirs(); writeText(text) }

    // Like open, but the file also exists on disk under the workspace, so
    // requires and workspace scans see it; returns its first diagnostics too.
    private fun openWorkspaceDocument(path: String, text: String): Pair<String, List<JsonObject>> {
        writeFile(path, text)
        val uri = open(path, text)
        return uri to diagnosticsFor(uri).map { it.asJsonObject }
    }

    private fun unknownTypeDiagnostic(diagnostics: List<JsonObject>): JsonObject =
        diagnostics.singleOrNull { it.get("message").asString == "unknown type Player" }
            ?: error("expected exactly one 'unknown type Player' diagnostic, got: $diagnostics")

    private fun codeActions(uri: String, diagnostic: JsonObject): List<JsonObject> {
        val response = request("textDocument/codeAction", mapOf(
            "textDocument" to mapOf("uri" to uri),
            "range" to diagnostic.get("range"),
            "context" to mapOf("diagnostics" to listOf(diagnostic)),
        ))
        return response.getAsJsonArray("result").map { it.asJsonObject }
    }

    private fun singleEdit(action: JsonObject, uri: String): JsonObject =
        action.getAsJsonObject("edit").getAsJsonObject("changes").getAsJsonArray(uri).single().asJsonObject

    /** References as (file name, line, character), sorted. */
    private fun referencesAcross(uri: String, line: Int, character: Int, includeDeclaration: Boolean): List<Triple<String, Int, Int>> {
        val response = request("textDocument/references", mapOf(
            "textDocument" to mapOf("uri" to uri),
            "position" to mapOf("line" to line, "character" to character),
            "context" to mapOf("includeDeclaration" to includeDeclaration),
        ))
        return response.getAsJsonArray("result").map {
            val obj = it.asJsonObject
            val start = obj.getAsJsonObject("range").getAsJsonObject("start")
            Triple(File(URI(obj.get("uri").asString)).name, start.get("line").asInt, start.get("character").asInt)
        }.sortedWith(compareBy({ it.first }, { it.second }, { it.third }))
    }

    /** Highlights as (line, character, kind), sorted. */
    private fun highlights(uri: String, line: Int, character: Int): List<Triple<Int, Int, Int>> =
        at("textDocument/documentHighlight", uri, line, character).asJsonArray.map {
            val obj = it.asJsonObject
            val start = obj.getAsJsonObject("range").getAsJsonObject("start")
            Triple(start.get("line").asInt, start.get("character").asInt, obj.get("kind").asInt)
        }.sortedWith(compareBy({ it.first }, { it.second }))

    /** Rename edits as (file name, line, character), sorted; each must replace the old name with [newName]. */
    private fun renameEdits(uri: String, line: Int, character: Int, newName: String): List<Triple<String, Int, Int>> {
        val edit = at("textDocument/rename", uri, line, character, mapOf("newName" to newName)).asJsonObject
        return edit.getAsJsonObject("changes").entrySet().flatMap { (target, edits) ->
            edits.asJsonArray.map {
                val obj = it.asJsonObject
                assertEquals(newName, obj.get("newText").asString)
                val start = obj.getAsJsonObject("range").getAsJsonObject("start")
                Triple(File(URI(target)).name, start.get("line").asInt, start.get("character").asInt)
            }
        }.sortedWith(compareBy({ it.first }, { it.second }, { it.third }))
    }

    /** The error message of a rename or prepareRename the server refuses. */
    private fun renameError(method: String, uri: String, line: Int, character: Int, newName: String = "renamed"): String {
        val response = request(method, mapOf(
            "textDocument" to mapOf("uri" to uri),
            "position" to mapOf("line" to line, "character" to character),
            "newName" to newName,
        ))
        assertTrue(response.has("error"), "expected an error, got $response")
        return response.getAsJsonObject("error").get("message").asString
    }

    private fun references(uri: String, line: Int, character: Int, includeDeclaration: Boolean): List<Pair<Int, Int>> {
        val response = request("textDocument/references", mapOf(
            "textDocument" to mapOf("uri" to uri),
            "position" to mapOf("line" to line, "character" to character),
            "context" to mapOf("includeDeclaration" to includeDeclaration),
        ))
        return response.getAsJsonArray("result").map {
            val start = it.asJsonObject.getAsJsonObject("range").getAsJsonObject("start")
            start.get("line").asInt to start.get("character").asInt
        }
    }

    private fun startWithGeometry(): String {
        start()
        File(projectRoot, "geometry.tl").writeText(GEOMETRY)
        val uri = open("main.tl", GEOMETRY_MAIN)
        assertEquals(0, diagnosticsFor(uri).size(), "the fixture should type-check cleanly")
        return uri
    }

    private fun geometryUri() = fileUri(File(projectRoot, "geometry.tl"))

    private fun startWithDocs(): String {
        start()
        writeFile("lib.tl", DOCS_LIB)
        val uri = open("main.tl", DOCS_MAIN)
        assertEquals(0, diagnosticsFor(uri).size(), "the fixture should type-check cleanly")
        return uri
    }

    private fun resolve(item: JsonObject): JsonObject =
        request("completionItem/resolve", item).getAsJsonObject("result")

    private fun documentation(item: JsonObject): String? =
        item.getAsJsonObject("documentation")?.get("value")?.asString

    private fun at(method: String, uri: String, line: Int, character: Int, extra: Map<String, Any> = emptyMap()): JsonElement {
        val response = request(method, mapOf(
            "textDocument" to mapOf("uri" to uri),
            "position" to mapOf("line" to line, "character" to character),
        ) + extra)
        assertTrue(response.has("result"), "expected a result, got $response")
        return response.get("result")
    }

    private fun hoverText(uri: String, line: Int, character: Int): String {
        val hover = at("textDocument/hover", uri, line, character)
        assertTrue(hover.isJsonObject, "expected a hover at $line:$character")
        return hover.asJsonObject.getAsJsonObject("contents").get("value").asString
    }

    private fun assertLocation(location: JsonElement, uri: String, line: Int, character: Int) {
        assertTrue(location.isJsonObject, "expected a location, got $location")
        val obj = location.asJsonObject
        assertEquals(uri, obj.get("uri").asString)
        val start = obj.getAsJsonObject("range").getAsJsonObject("start")
        assertEquals(line to character, start.get("line").asInt to start.get("character").asInt)
    }

    private fun writeDependency(returning: String) {
        val value = if (returning == "integer") "1" else "\"one\""
        File(projectRoot, "dep.tl").writeText(
            "local M = {}\nfunction M.value(): $returning\n  return $value\nend\nreturn M\n",
        )
    }

    private fun open(name: String, text: String): String {
        val uri = fileUri(File(projectRoot, name))
        notify("textDocument/didOpen", mapOf(
            "textDocument" to mapOf("uri" to uri, "languageId" to "teal", "version" to 1, "text" to text),
        ))
        return uri
    }

    // The server checks an edit when the next message comes; the nudge, a notification it ignores,
    // stands in for the client's next request.
    private fun change(uri: String, text: String, version: Int) {
        notify("textDocument/didChange", mapOf(
            "textDocument" to mapOf("uri" to uri, "version" to version),
            "contentChanges" to listOf(mapOf("text" to text)),
        ))
        notify("\$/tealTestNudge", null)
    }

    /**
     * [marked] with its caret at "|", just after typing [ch], as the editor leaves it; the text once
     * the server's on-type edits are applied. Opens the document under a fresh name, or changes the open
     * [uri] to it as [version].
     */
    private fun typed(marked: String, ch: String, insertSpaces: Boolean = true, uri: String? = null, version: Int = 1): String {
        val caret = marked.indexOf('|')
        val text = marked.removeRange(caret, caret + 1)
        val before = text.substring(0, caret)
        val target = uri?.also { change(it, text, version) } ?: open("typed${nextId.get()}.tl", text)
        val response = request("textDocument/onTypeFormatting", mapOf(
            "textDocument" to mapOf("uri" to target),
            "position" to mapOf("line" to before.count { it == '\n' }, "character" to caret - (before.lastIndexOf('\n') + 1)),
            "ch" to ch,
            "options" to mapOf("tabSize" to 3, "insertSpaces" to insertSpaces),
        ))
        assertTrue(response.get("result")?.isJsonArray == true, "expected edits, got $response; stderr:\n$stderr")
        return applyEdits(text, response.getAsJsonArray("result"))
    }

    /** A workspace/didChangeWatchedFiles for [file]; [type] is LSP's FileChangeType, 1 created, 2 changed, 3 deleted. */
    private fun watchedChange(file: File, type: Int = 2) {
        notify("workspace/didChangeWatchedFiles", mapOf(
            "changes" to listOf(mapOf("uri" to fileUri(file), "type" to type)),
        ))
    }

    /** The next diagnostics published for [uri], skipping other documents' (a re-check of all comes in any order). */
    private fun diagnosticsOf(uri: String): JsonArray =
        next { it.get("method")?.asString == "textDocument/publishDiagnostics" && it.getAsJsonObject("params").get("uri").asString == uri }
            .getAsJsonObject("params").getAsJsonArray("diagnostics")

    /** The methods of what the server sends ahead of answering a request sent now: what it did with earlier messages. */
    private fun methodsSentBeforeAnswer(): List<String> {
        val id = nextId.getAndIncrement()
        send(mapOf("jsonrpc" to "2.0", "id" to id, "method" to "teal/noSuchRequest", "params" to null))
        val sent = mutableListOf<String>()
        next { message ->
            val answer = message.has("id") && message.get("id").asInt == id && !message.has("method")
            if (!answer) sent += message.get("method")?.asString ?: "response"
            answer
        }
        return sent
    }

    private fun diagnosticsFor(uri: String): JsonArray {
        val message = next { it.get("method")?.asString == "textDocument/publishDiagnostics" }
        val params = message.getAsJsonObject("params")
        assertEquals(uri, params.get("uri").asString)
        return params.getAsJsonArray("diagnostics")
    }

    private fun assertRange(diagnostic: JsonObject, line: Int, start: Int, end: Int) {
        val range = diagnostic.getAsJsonObject("range")
        assertEquals(line, range.getAsJsonObject("start").get("line").asInt)
        assertEquals(start, range.getAsJsonObject("start").get("character").asInt)
        assertEquals(end, range.getAsJsonObject("end").get("character").asInt)
    }

    private fun breakpointLines(name: String, text: String, lines: List<Int>): JsonElement {
        val response = request("teal/breakpointLines", mapOf(
            "uri" to fileUri(File(projectRoot, name)), "text" to text, "lines" to lines,
        ))
        assertTrue(!response.has("error"), "unexpected error: $response; stderr:\n$stderr")
        return response.get("result")
    }

    /** The expression as "text startLine:startCharacter-endLine:endCharacter", or "null". */
    private fun evaluatable(name: String, text: String, line: Int, character: Int): String {
        val response = request("teal/evaluatableExpression", mapOf(
            "uri" to fileUri(File(projectRoot, name)), "text" to text,
            "position" to mapOf("line" to line, "character" to character),
        ))
        assertTrue(!response.has("error"), "unexpected error: $response; stderr:\n$stderr")
        val result = response.get("result")
        if (result.isJsonNull) return "null"
        val range = result.asJsonObject.getAsJsonObject("range")
        fun at(end: String) = range.getAsJsonObject(end).let { "${it.get("line").asInt}:${it.get("character").asInt}" }
        return "${result.asJsonObject.get("expression").asString} ${at("start")}-${at("end")}"
    }

    /** [range] as start line, start character, end line, end character. */
    private fun formatting(uri: String, tabSize: Int = 3, insertSpaces: Boolean = true, range: List<Int>? = null): JsonArray {
        val params = mutableMapOf<String, Any>(
            "textDocument" to mapOf("uri" to uri),
            "options" to mapOf("tabSize" to tabSize, "insertSpaces" to insertSpaces),
        )
        val method = if (range == null) "textDocument/formatting" else "textDocument/rangeFormatting"
        if (range != null) {
            params["range"] = mapOf(
                "start" to mapOf("line" to range[0], "character" to range[1]),
                "end" to mapOf("line" to range[2], "character" to range[3]),
            )
        }
        val response = request(method, params)
        assertTrue(response.get("result")?.isJsonArray == true, "expected edits, got $response; stderr:\n$stderr")
        return response.getAsJsonArray("result")
    }

    /** Applies LSP text edits, which never overlap, last first so earlier positions stay valid. */
    private fun applyEdits(text: String, edits: JsonArray): String {
        val lineStarts = listOf(0) + text.indices.filter { text[it] == '\n' }.map { it + 1 }
        fun offset(position: JsonObject) = lineStarts[position.get("line").asInt] + position.get("character").asInt
        val sorted = edits.map { it.asJsonObject }.sortedByDescending { offset(it.getAsJsonObject("range").getAsJsonObject("start")) }
        val out = StringBuilder(text)
        for (edit in sorted) {
            val range = edit.getAsJsonObject("range")
            out.replace(offset(range.getAsJsonObject("start")), offset(range.getAsJsonObject("end")), edit.get("newText").asString)
        }
        return out.toString()
    }

    private fun request(method: String, params: Any?): JsonObject {
        val id = nextId.getAndIncrement()
        send(mapOf("jsonrpc" to "2.0", "id" to id, "method" to method, "params" to params))
        return next { it.has("id") && it.get("id").asInt == id && !it.has("method") }
    }

    private fun notify(method: String, params: Any?) {
        send(mapOf("jsonrpc" to "2.0", "method" to method, "params" to params))
    }

    private fun send(message: Map<String, Any?>) {
        LspFraming.writeMessage(process.outputStream, gson.toJson(message))
    }

    // Gives up as soon as the reader has stopped (server gone, or output it can't parse), not
    // only at the timeout, and says why: a broken server otherwise costs every test the full wait.
    private fun next(matching: (JsonObject) -> Boolean): JsonObject {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val message = incoming.poll(100, TimeUnit.MILLISECONDS)
            if (message != null) {
                if (matching(message)) return message
            } else if (!reader.isAlive) {
                break
            }
        }
        val state = if (process.isAlive) "running" else "exited with ${process.exitValue()}"
        val readerState = readerFailure?.let { "reader failed: $it" } ?: if (reader.isAlive) "reader waiting" else "end of output"
        error("no matching server message; server $state, $readerState; stderr:\n$stderr")
    }

    // The shape LSP4IJ sends: D:\p\x.tl -> file:///D:/p/x.tl. URI rejects a path without a leading "/".
    private fun fileUri(file: File): String {
        val path = file.absolutePath.replace(File.separatorChar, '/')
        return URI("file", "", if (path.startsWith("/")) path else "/$path", null).toString()
    }

    /** Runs `server.lua --check` with [env] over the runtime's environment; the exit code and all output. */
    private fun runCheck(env: Map<String, String>): Pair<Int, String> {
        val runtime = luaRuntime()
        scriptDir = File.createTempFile("teal-server-scripts", "").apply { delete() }
        val script = TealServerScripts.extractTo(scriptDir)
        val process = ProcessBuilder(runtime.lua, script.absolutePath, "--check")
            .redirectErrorStream(true)
            .apply { environment().putAll(runtime.environment + env) }
            .start()
        process.outputStream.close()
        val output = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(10, TimeUnit.SECONDS))
        return process.exitValue() to output
    }

    private fun fakeTl(version: String): File =
        File(tmp, "fake/tl.lua").apply {
            parentFile.mkdirs()
            writeText("return { version = function() return \"$version\" end }\n")
        }

    // tl_pin.lua holds the bundled version: `return "0.24.8"`.
    private val bundledTlVersion: String by lazy {
        val pin = javaClass.getResource("/teal-server/tl_pin.lua")!!.readText()
        Regex(""""([^"]+)"""").find(pin)!!.groupValues[1]
    }
}
