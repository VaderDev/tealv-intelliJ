-- The Teal language server: a minimal LSP server over stdio, built on `tl`
-- as a library (ADR 0001, third amendment). Run it as `lua server.lua`; it
-- needs nothing but the interpreter, since a copy of tl comes bundled.
-- `lua server.lua --check` loads everything, prints the Lua and tl in use
-- ("Lua 5.4; tl 0.24.8 (bundled)") and exits; a failure goes to stderr.
--
-- The loop is single-threaded and blocking: it reads one message, handles it
-- to completion, then reads the next. An edit's check waits for the next
-- message, unless that is another edit or an on-type request: the editor
-- blocks on those (LSP4IJ, up to 500 ms) and they read the text alone, so a
-- keystroke never waits for a check (tl.tl takes 600 ms), and a burst of
-- edits is checked once. The plugin's teal/settle comes once typing pauses,
-- so the last edit always gets its check.
--
-- Environment:
--   TEAL_SERVER_TL             which tl to load: auto, bundled or a tl.lua path (tl_select)
--   TEAL_SERVER_REBUILD_EVERY  edits between env rebuilds (default 100)

local script_dir = (arg and arg[0] or ""):match("^(.*)[/\\]") or "."
package.path = script_dir .. "/?.lua;" .. package.path

local function log(...: string)
   io.stderr:write("teal-server: ", table.concat({ ... }), "\n")
end

-- Every module below requires tl, so it has to be picked first.
local tl_version, tl_origin = require("tl_select").load(os.getenv("TEAL_SERVER_TL"), script_dir .. "/bundled/tl.lua")
if not tl_version then
   log(tl_origin)
   os.exit(1)
end

local json = require("json")
local lsp = require("lsp")
local rpc = require("rpc")
local uri = require("uri")
local breakpoints = require("breakpoints")
local diagnostics = require("diagnostics")
local evaluatable = require("evaluatable")
local features = require("features")
local format = require("format")
local semantic = require("semantic")
local symbols = require("symbols")
local Workspace = require("workspace")

local in_use = "tl " .. tl_version .. " (" .. tl_origin .. ")"
if arg[1] == "--check" then
   io.write(_VERSION, "; ", in_use, "\n")
   os.exit(0)
end
log(in_use)

-- A JSON-RPC message as it comes off the wire. `params` is cast to its LSP
-- record by the handler for `method`.
local record Message
   method: string
   id: rpc.Id
   params: any
   error: any -- in a response to the server's own request
end

-- Handlers take the decoded params and return the result (requests) or
-- nothing (notifications).
local type Handler = function(params: any): any

local workspace: Workspace
local shutdown_requested = false
-- The client can watch files for the server (workspace/didChangeWatchedFiles).
local can_watch_files = false
-- The client re-requests semantic tokens on workspace/semanticTokens/refresh.
local can_refresh_tokens = false

local function publish(doc: Workspace.Document)
   local check = workspace:check(doc)
   rpc.notify("textDocument/publishDiagnostics", {
      uri = doc.uri,
      version = doc.version,
      diagnostics = diagnostics.from_check(check, doc.path, workspace),
   })
end

-- Re-checks every open document. The client asks for semantic tokens only as
-- a document changes, so colors that follow a type need the refresh.
local function publish_all()
   for _, doc in pairs(workspace.documents) do publish(doc) end
   if can_refresh_tokens then rpc.request("workspace/semanticTokens/refresh") end
end

-- Open documents edited since their last check, by uri; true for all when
-- an edit rebuilt the env.
local unchecked: {string:boolean} = {}
local recheck_all = false
-- Messages that leave the checks owed by earlier edits for later.
local DEFERRING: {string:boolean} = { ["textDocument/didChange"] = true, ["textDocument/onTypeFormatting"] = true }

local function check_edits()
   if recheck_all then
      publish_all()
   else
      for u in pairs(unchecked) do
         local doc = workspace.documents[u]
         if doc then publish(doc) end
      end
   end
   unchecked, recheck_all = {}, false
end

local function root_from(params: lsp.InitializeParams): string
   local root_uri = params.rootUri
   if root_uri == json.null then root_uri = nil end
   if not root_uri and type(params.workspaceFolders) == "table" and params.workspaceFolders[1] then
      root_uri = params.workspaceFolders[1].uri
   end
   if root_uri then return uri.to_path(root_uri) end
   if type(params.rootPath) == "string" then return params.rootPath end
   return nil
end

local requests: {string:Handler} = {}
local notifications: {string:Handler} = {}

-- A client capability flag by its path of keys; any level may be missing.
local function client_supports(params: lsp.InitializeParams, ...: string): boolean
   local node = params.capabilities
   for _, key in ipairs({ ... }) do
      if type(node) ~= "table" then return false end
      node = (node as {string:any})[key]
   end
   return node == true
end

requests["initialize"] = function(params: any): any
   local p = params as lsp.InitializeParams
   can_watch_files = client_supports(p, "workspace", "didChangeWatchedFiles", "dynamicRegistration")
   workspace = Workspace.new(root_from(p), {
      rebuild_every = tonumber(os.getenv("TEAL_SERVER_REBUILD_EVERY")) as integer,
      watched = can_watch_files,
   })
   can_refresh_tokens = client_supports(p, "workspace", "semanticTokens", "refreshSupport")
   return {
      capabilities = {
         textDocumentSync = {
            openClose = true,
            change = 1, -- full document
            save = { includeText = false },
         },
         hoverProvider = true,
         definitionProvider = true,
         typeDefinitionProvider = true,
         completionProvider = { triggerCharacters = { ".", ":" }, resolveProvider = true },
         signatureHelpProvider = { triggerCharacters = { "(", "," } },
         referencesProvider = true,
         documentHighlightProvider = true,
         renameProvider = { prepareProvider = true },
         implementationProvider = true,
         documentSymbolProvider = true,
         workspaceSymbolProvider = true,
         codeActionProvider = { codeActionKinds = { "quickfix" } },
         documentFormattingProvider = true,
         documentRangeFormattingProvider = true,
         documentOnTypeFormattingProvider = { firstTriggerCharacter = "\n", moreTriggerCharacter = { "d", "e", "l", ")", "}", "]" } },
         semanticTokensProvider = {
            legend = { tokenTypes = semantic.TOKEN_TYPES, tokenModifiers = semantic.TOKEN_MODIFIERS },
            full = true,
         },
      },
      serverInfo = { name = "teal-server", version = "tl " .. tl_version },
   }
end

requests["shutdown"] = function(): any
   shutdown_requested = true
   return json.null
end

local function document(td: lsp.TextDocumentIdentifier): Workspace.Document
   return td and workspace.documents[td.uri]
end

-- Requests about a position in an open document; `params` carries the rest of
-- the request. A document the client never opened has nothing to answer with.
local type Positional = function(Workspace, Workspace.Document, lsp.Position, params: any): any

local function positional(feature: Positional): Handler
   return function(params: any): any
      local p = params as lsp.TextDocumentPositionParams
      local doc = document(p.textDocument)
      if not doc or type(p.position) ~= "table" then return json.null end
      local result = feature(workspace, doc, p.position, params)
      if result == nil then return json.null end
      return result
   end
end

requests["textDocument/hover"] = positional(features.hover)
requests["textDocument/definition"] = positional(features.definition)
requests["textDocument/typeDefinition"] = positional(features.type_definition)
requests["textDocument/implementation"] = positional(features.implementation)
requests["textDocument/completion"] = positional(features.completion)
requests["textDocument/signatureHelp"] = positional(features.signature_help)
requests["textDocument/documentHighlight"] = positional(features.highlights)
requests["textDocument/prepareRename"] = positional(features.prepare_rename)

requests["completionItem/resolve"] = function(params: any): any
   if type(params) ~= "table" then return json.null end
   return features.resolve_completion(workspace, params as lsp.CompletionItem)
end

requests["textDocument/references"] = positional(function(ws: Workspace, doc: Workspace.Document, position: lsp.Position, params: any): any
   local context = (params as lsp.ReferenceParams).context
   return features.references(ws, doc, position, type(context) == "table" and context.includeDeclaration == true)
end)

requests["textDocument/rename"] = positional(function(ws: Workspace, doc: Workspace.Document, position: lsp.Position, params: any): any
   local new_name = (params as lsp.RenameParams).newName
   if type(new_name) ~= "string" then return nil end
   return features.rename(ws, doc, position, new_name)
end)

requests["textDocument/codeAction"] = function(params: any): any
   local p = params as lsp.CodeActionParams
   local doc = document(p.textDocument)
   if not doc then return json.array() end
   return features.code_action(workspace, doc, p.context)
end

requests["textDocument/documentSymbol"] = function(params: any): any
   local doc = document((params as lsp.TextDocumentParams).textDocument)
   if not doc then return json.array() end
   return symbols.document(workspace, doc)
end

requests["workspace/symbol"] = function(params: any): any
   local query = (params as lsp.WorkspaceSymbolParams).query
   return symbols.workspace(workspace, type(query) == "string" and query or "")
end

requests["textDocument/semanticTokens/full"] = function(params: any): any
   local doc = document((params as lsp.TextDocumentParams).textDocument)
   if not doc then return { data = json.array() } end
   return semantic.full(workspace, doc)
end

-- One indent level as the editor's settings for the file have it.
local function indent_of(options: lsp.FormattingOptions): string
   if type(options) ~= "table" then options = {} end
   return options.insertSpaces == false and "\t" or (" "):rep(tonumber(options.tabSize) as integer or 4)
end

local function formatting(params: any): any
   local p = params as lsp.DocumentFormattingParams
   local doc = document(p.textDocument)
   if not doc then return json.null end
   local indent = indent_of(p.options)
   local formatted = format.text(doc.text, doc.path, indent)
   local first, last: integer, integer
   if type(p.range) == "table" then
      local range = p.range
      first, last = range.start.line + 1, range["end"].line + 1
      -- A selection of whole lines ends at column 0 of the line after.
      if range["end"].character == 0 and last > first then last = last - 1 end
   end
   local edits = format.edits(doc.text, formatted, first, last)
   return #edits > 0 and edits or json.array()
end

requests["textDocument/formatting"] = formatting
requests["textDocument/rangeFormatting"] = formatting

-- Enter, and the last letter of `end`, `else` and `until`, or a closing
-- bracket: most keystrokes answer at once with nothing to do.
requests["textDocument/onTypeFormatting"] = positional(function(_: Workspace, doc: Workspace.Document, position: lsp.Position, params: any): any
   local p = params as lsp.DocumentOnTypeFormattingParams
   if type(p.ch) ~= "string" then return nil end
   local edits = format.on_type(doc.text, doc.path, position.line + 1, position.character, p.ch, indent_of(p.options))
   return #edits > 0 and edits or json.array()
end)

-- The text comes with the request: a .lua file is no document here, and a
-- breakpoint must land where the gutter shows it, unsaved edits included.
-- Null when the text doesn't parse; the client then leaves lines as they are.
requests["teal/breakpointLines"] = function(params: any): any
   local p = params as lsp.BreakpointLinesParams
   if type(p.uri) ~= "string" or type(p.text) ~= "string" or type(p.lines) ~= "table" then return json.null end
   local path = uri.to_path(p.uri) or p.uri
   local targets = breakpoints.place(p.text, path, p.lines, workspace.env)
   if not targets then return json.null end
   return #targets > 0 and targets or json.array()
end

-- Text with the request too, as for breakpoints. Null where nothing under the
-- position is worth evaluating; the hover then shows nothing.
requests["teal/evaluatableExpression"] = function(params: any): any
   local p = params as lsp.EvaluatableExpressionParams
   if type(p.uri) ~= "string" or type(p.text) ~= "string" or type(p.position) ~= "table" then return json.null end
   local path = uri.to_path(p.uri) or p.uri
   return evaluatable.at(p.text, path, p.position) or json.null
end

-- Files change on disk without a didSave: a rename writes the closed files it
-- edits, so do a checkout and other tools. Registered, not announced in
-- initialize: LSP has no static capability for it. LSP4IJ matches a folder's
-- creation or deletion by the folder's own path, which no "*.tl" matches, so
-- the project index hears of moved folders through the catch-all.
local WATCH_CREATE_DELETE = 5 -- LSP WatchKind Create (1) + Delete (4)

notifications["initialized"] = function(): any
   if not can_watch_files then return end
   rpc.request("client/registerCapability", {
      registrations = { {
         id = "teal-watched-files",
         method = "workspace/didChangeWatchedFiles",
         registerOptions = { watchers = {
            { globPattern = "**/*.tl" },
            { globPattern = "**/tlconfig.lua" },
            { globPattern = "**/*", kind = WATCH_CREATE_DELETE },
         } },
      } },
   })
end

notifications["exit"] = function(): any
   os.exit(shutdown_requested and 0 or 1)
end

notifications["textDocument/didOpen"] = function(params: any): any
   local td = (params as lsp.DidOpenTextDocumentParams).textDocument
   local path = uri.to_path(td.uri) or td.uri
   publish(workspace:open(td.uri, path, td.text, td.version))
end

notifications["textDocument/didChange"] = function(params: any): any
   local p = params as lsp.DidChangeTextDocumentParams
   local td = p.textDocument
   local changes = p.contentChanges
   local text = changes[#changes] and changes[#changes].text
   if type(text) ~= "string" then return end
   if workspace:change(td.uri, text, td.version) then
      recheck_all = true
   elseif workspace.documents[td.uri] then
      unchecked[td.uri] = true
   end
end

-- A watched save reports the file once more; the second report finds nothing
-- new and re-checks nothing.
notifications["textDocument/didSave"] = function(params: any): any
   local u = (params as lsp.TextDocumentParams).textDocument.uri
   if workspace:disk_changed({ uri.to_path(u) }) then publish_all() end
end

-- The plugin's nudge once typing pauses, and every few seconds while it
-- doesn't: edits to an open module reach the files requiring it here. The
-- server has no clock of its own; it blocks on reading stdin.
notifications["teal/settle"] = function(): any
   if workspace:settle() then publish_all() end
end

notifications["workspace/didChangeWatchedFiles"] = function(params: any): any
   local changed: {string} = {}
   for _, change in ipairs((params as lsp.DidChangeWatchedFilesParams).changes or {}) do
      local path = type(change.uri) == "string" and uri.to_path(change.uri)
      if path then changed[#changed + 1] = path end
   end
   if workspace:disk_changed(changed) then publish_all() end
end

notifications["textDocument/didClose"] = function(params: any): any
   local u = (params as lsp.TextDocumentParams).textDocument.uri
   workspace:close(u)
   rpc.notify("textDocument/publishDiagnostics", { uri = u, diagnostics = json.array() })
end

local function handle(message: Message)
   local method, id, params = message.method, message.id, message.params
   if params == json.null then params = nil end
   params = params or {}

   if method == nil then -- a response to the server's own request
      if message.error ~= nil then log("request ", tostring(id), " failed: ", json.encode(message.error)) end
      return
   end
   if workspace and not DEFERRING[method] then check_edits() end

   if id ~= nil then
      local handler = requests[method]
      if not handler then
         rpc.respond_error(id, -32601, "method not found: " .. method)
      elseif not workspace and method ~= "initialize" then
         rpc.respond_error(id, -32002, "server not initialized")
      else
         local ok, result = pcall(handler, params)
         local refusal = not ok and rpc.refusal(result)
         if ok then
            rpc.respond(id, result)
         elseif refusal then
            rpc.respond_error(id, refusal.code, refusal.message)
         else
            log(method, " failed: ", tostring(result))
            rpc.respond_error(id, -32603, tostring(result))
         end
      end
      return
   end

   local handler = notifications[method]
   if handler and (workspace or method == "exit") then
      local ok, err = pcall(handler, params)
      if not ok then log(method, " failed: ", tostring(err)) end
   end
end

while true do
   local ok, message = pcall(rpc.read)
   if not ok then
      log("unreadable message: ", tostring(message))
   elseif message == nil then
      os.exit(shutdown_requested and 0 or 1)
   else
      handle(message as Message)
   end
end
