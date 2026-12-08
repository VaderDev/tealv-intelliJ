-- The workspace: the project's tlconfig.lua, the open documents, and the one
-- `tl` env they are all checked against.
--
-- Env policy (ADR 0001, third amendment): the env is reused across checks
-- because building one costs tens of milliseconds. Every check leaves types
-- behind in it, and it caches every required module as it was loaded: an open
-- document's editor text, else the file. So it is rebuilt when it settles and
-- a require it answered would now load something else (on a save, a watched
-- file change, or the client's teal/settle once typing pauses), when
-- tlconfig.lua changes, and after `rebuild_every` edits (a memory bound for
-- long unsaved sessions). A rebuild re-checks every open document. Several
-- changes at once (a rename, a checkout) cost one rebuild: it reloads them
-- all, the later notifications find nothing new.
--
-- The project index (index.tl) knows the workspace files and what each
-- mentions and declares, with open documents' editor text.
--
-- Requests that search every file (Find Usages, rename) check the workspace
-- files mentioning the name in a second env, the scan, so the globals of
-- files the open documents don't require never leak into their diagnostics.
-- The scan is built on demand and dropped whenever any text it saw may have
-- changed. A recheck tries texts nobody has written yet (a rename's edits) in
-- a copy of an env, which keeps every module the new texts can't affect.

local tl = require("tl")
local Index = require("index")
local paths = require("paths")
local uri = require("uri")
local lsp = require("lsp")
local syntax = require("syntax")

local type Token = tl.Token

local record Workspace
   -- The tlconfig.lua fields the server reads. The file is user code, so
   -- nothing guarantees these types; tl gets the values as they are.
   record Config
      source_dir: string
      build_dir: string
      include_dir: {string}
      global_env_def: string
      gen_compat: tl.GenCompat
      gen_target: tl.GenTarget
      disable_warnings: {string}
      warning_error: {string}
   end

   -- The outcome of checking one document. `result` is nil only when lexing
   -- failed (or when a file with parse errors made tl's check fail).
   record Check
      tokens: {Token}
      lex_errors: {tl.Error}
      parse_errors: {tl.Error}
      result: tl.Result
      -- syntax.table_keys of the tokens, parsed on first use (features.tl).
      table_keys: {integer:integer}
   end

   record Document
      uri: string
      path: string
      text: string
      version: integer
      check: Check
      -- The last non-empty semantic tokens, kept by semantic.tl so colors
      -- survive a check that classifies nothing.
      semantic_tokens: lsp.SemanticTokens
   end

   record Options
      rebuild_every: integer
      -- The client reports file changes (workspace/didChangeWatchedFiles).
      watched: boolean
   end

   -- What tl found for a required module name: the file, and the text tl was
   -- handed (an open document's, else the file's). Both nil when nothing was
   -- found.
   record Module
      path: string
      text: string
   end

   -- Documents checked together in an env of their own: a scan (the
   -- workspace files that mention some names, open documents with their
   -- editor text) or a recheck. Its documents are copies, sorted by path.
   record Scan
      env: tl.Env
      documents: {Document}
      -- The workspace as these documents read: tokens, locations and module
      -- loads through it see their texts.
      view: Workspace
   end

   root: string
   config: Config
   -- Project folders searched for required modules, in tl's order: include_dir
   -- entries, source_dir, the root. Empty without a root.
   module_dirs: {string}
   rebuild_every: integer
   documents: {string:Document} -- by uri
   index: Index
   edits_since_rebuild: integer
   env: tl.Env
   -- Tokens of files read from disk, as of this env; false if unreadable.
   disk_tokens: {string:{Token} | boolean}
   -- Every module name the env's requires looked up, by name, with what the
   -- latest lookup found. Found ones stay cached in the env; missing ones are
   -- looked up again by every check that requires them.
   modules: {string:Module}
   scanned: Scan
   scanned_words: string -- the names `scanned` was narrowed to, space-separated

   rebuild_env: function(self: Workspace)
   document_at: function(self: Workspace, path: string): Document
   contains: function(self: Workspace, path: string): boolean
end

local Workspace_mt: metatable<Workspace> = { __index = Workspace }

local SEP, join, file_key = paths.SEP, paths.join, paths.key

-- Binary like tl's own reads, so a text compares equal to what tl loaded
-- (a native Windows Lua drops the "\r" of "\r\n" in text mode).
local function read(path: string): string
   local f = io.open(path, "rb")
   if not f then return nil end
   local text = f:read("*a")
   f:close()
   return text
end

local function load_config(root: string): Workspace.Config
   local chunk = loadfile(join(root, "tlconfig.lua"))
   if not chunk then return {} end
   local ok, cfg = pcall(chunk)
   if not ok or not cfg is table then return {} end
   return cfg as Workspace.Config
end

local function module_dirs(root: string, cfg: Workspace.Config): {string}
   local dirs: {string} = {}
   for _, dir in ipairs(cfg.include_dir or {}) do dirs[#dirs + 1] = join(root, dir) end
   if cfg.source_dir then dirs[#dirs + 1] = join(root, cfg.source_dir) end
   dirs[#dirs + 1] = root
   return dirs
end

-- tl finds required modules through `tl.path`, a package.path-style template
-- list. The interpreter's own package.path stays last so declaration files
-- from installed rocks are still found.
local function module_path(dirs: {string}): string
   local entries: {string} = {}
   for _, dir in ipairs(dirs) do
      entries[#entries + 1] = dir .. SEP .. "?.lua"
      entries[#entries + 1] = dir .. SEP .. "?" .. SEP .. "init.lua"
   end
   entries[#entries + 1] = package.path
   return table.concat(entries, ";")
end

-- Reads tlconfig.lua and points tl at the module folders it names.
function Workspace:configure()
   local root = self.root
   self.config = root and load_config(root) or {}
   self.module_dirs = root and module_dirs(root, self.config) or {}
   if root then tl.path = module_path(self.module_dirs) end
end

function Workspace.new(root: string, opts?: Workspace.Options): Workspace
   local self = setmetatable({} as Workspace, Workspace_mt)
   self.root = root and paths.directory(root)
   self.rebuild_every = opts and opts.rebuild_every or 100
   self.documents = {}
   self:configure()
   self.index = Index.new(self.root,
      function(path: string): boolean return self:contains(path) end,
      function(path: string): string
         local doc = self:document_at(path)
         if doc then return doc.text end
         return read(path)
      end,
      opts and opts.watched)
   self:rebuild_env()
   return self
end

-- While `serve` runs: the workspace whose open documents answer module
-- lookups, and where the lookups are recorded (nil for scans and rechecks, which
-- nothing compares later). Both nil otherwise.
local serving: Workspace
local recording: {string:Workspace.Module}

local search_module = tl.search_module

-- What a require of `name` would load now: an open document's editor text,
-- else the file's.
local function lookup(ws: Workspace, name: string): Workspace.Module, {string}
   local path, fd, tried = search_module(name, true)
   if not fd then return {}, tried end
   local doc = ws:document_at(path)
   local text = doc and doc.text or fd:read("*a")
   fd:close()
   return { path = path, text = text }, tried
end

-- tl.check_file reads the file it was handed whole, then closes it.
local function text_file(text: string): FILE
   local file = {
      read = function(): string return text end,
      close = function() end,
   }
   return file as FILE
end

-- Every require tl resolves goes through tl.search_module (tl.path, then
-- package.path; `search_all` is the require's lookup). Answering it from text
-- read here serves open modules' editor text, and records exactly what the
-- env loaded: a write landing in the middle of a check still shows as a
-- difference afterwards.
tl.search_module = function(name: string, search_all: boolean): string, FILE, {string}
   if not serving or not search_all then return search_module(name, search_all) end
   local m, tried = lookup(serving, name)
   if recording then recording[name] = m end
   if not m.path then return nil, nil, tried end
   return m.path, text_file(m.text), tried
end

-- Every env of a workspace loads modules through here, so the env and the
-- scan agree on an open module's text: a scan reading the disk instead would
-- not link an unsaved rename's calls to their declaration.
local function serve<T>(ws: Workspace, record: {string:Workspace.Module}, run: function(): T): T
   serving, recording = ws, record
   local ok, result = pcall(run)
   serving, recording = nil, nil
   if not ok then error(result as any, 0) end
   return result
end

local function new_env(cfg: Workspace.Config): tl.Env
   local env, err = tl.new_env({
      defaults = { gen_compat = cfg.gen_compat, gen_target = cfg.gen_target },
      predefined_modules = { cfg.global_env_def },
   })
   if not env then error("could not create tl env: " .. tostring(err), 0) end
   env.report_types = true
   -- Loads the predefined modules (global_env_def) up front, so the first
   -- real check doesn't pay for it.
   tl.check_string("", env, "bootstrap.tl")
   return env
end

-- The predefined modules (global_env_def) load in new_env, so they are
-- recorded like any require.
function Workspace:rebuild_env()
   self.modules = {}
   self.env = serve(self, self.modules, function(): tl.Env return new_env(self.config) end)
   self.edits_since_rebuild = 0
   self.disk_tokens = {}
   self.scanned = nil
end

-- A check adds the file's globals to the env and nothing takes them out: kept,
-- `global x: integer` edited to `string` reads as a redeclaration, and a
-- renamed global stays defined (and completed) under its old name. A global
-- is the file's when its type was written there; one another file declares
-- with such a type (`global y = require("m").y`) goes too, until a settle.
local function forget_globals(env: tl.Env, path: string)
   local report = env.reporter and env.reporter:get_report()
   for name, var in pairs(env.globals) do
      if var.t and var.t.f == path then
         env.globals[name] = nil
         if report then report.globals[name] = nil end
      end
   end
end

-- Lexes, parses and type-checks one document's current text against the
-- shared env, and keeps the outcome as `doc.check` for request handlers.
--
-- A file with parse errors is still type-checked: tl checks whatever it could
-- parse, so the type report stays current while the user is mid-edit. Its
-- type errors are not reported (see diagnostics.lua). Checking a partial AST
-- is not something tl promises to handle, hence the pcall.
local function check_in(env: tl.Env, doc: Workspace.Document): Workspace.Check
   local tokens, lex_errors = tl.lex(doc.text, doc.path)
   local out: Workspace.Check = { tokens = tokens, lex_errors = lex_errors or {}, parse_errors = {} }
   doc.check = out
   if #out.lex_errors > 0 then return out end

   local ast, parse_errors = syntax.parse(tokens, doc.path)
   out.parse_errors = parse_errors
   if not ast then return out end
   local opts: tl.CheckOptions = { feat_lax = syntax.is_lua(doc.path) and "on" or "off", feat_arity = "on" }
   forget_globals(env, doc.path)
   local ok, result = pcall(tl.check, ast as tl.Node, doc.path, opts, env)
   if ok then
      out.result = result as tl.Result
   elseif #out.parse_errors == 0 then
      error(result, 0)
   end
   return out
end

function Workspace:check(doc: Workspace.Document): Workspace.Check
   local out = serve(self, self.modules, function(): Workspace.Check return check_in(self.env, doc) end)
   -- Only a tl that loads modules without tl.search_module leaves any: their
   -- text as on disk after the check, and missing ones go unrecorded.
   for name, path in pairs(self.env.module_filenames) do
      if not self.modules[name] then self.modules[name] = { path = path, text = read(path) } end
   end
   return out
end

-- Rebuilds the env when a require it answered would now load another file or
-- text, a module that was missing included; true when it did, so every open
-- document needs a re-check. Edits to an open module count only from here on:
-- a rebuild per keystroke would cost a reload of every module.
function Workspace:settle(): boolean
   for name, m in pairs(self.modules) do
      local now = lookup(self, name)
      if now.path ~= m.path or now.text ~= m.text then
         self:rebuild_env()
         return true
      end
   end
   return false
end

-- Records that the files at `changed` may differ on disk now: saved, written
-- by a rename or another tool, created, deleted. Settles whichever files
-- changed: a client without file watching reports only saves of open files.
-- A changed tlconfig.lua is read again. Returns true when the env was rebuilt.
function Workspace:disk_changed(changed: {string}): boolean
   self.disk_tokens = {}
   self.scanned = nil
   self.index:changed(changed)
   local config = self.root and file_key(join(self.root, "tlconfig.lua"))
   for _, path in ipairs(changed) do
      if file_key(path) == config then
         self:configure()
         self:rebuild_env()
         return true
      end
   end
   return self:settle()
end

function Workspace:type_report(): tl.TypeReport
   return self.env.reporter:get_report()
end

function Workspace:open(u: string, path: string, text: string, version: integer): Workspace.Document
   local doc: Workspace.Document = { uri = u, path = path, text = text, version = version }
   self.documents[u] = doc
   self.scanned = nil
   self.index:changed({ path })
   return doc
end

-- Records an edit. Returns true when this edit crossed the rebuild threshold
-- and the env was rebuilt, meaning every open document needs a re-check.
function Workspace:change(u: string, text: string, version: integer): boolean
   local doc = self.documents[u]
   if not doc then return false end
   doc.text, doc.version = text, version
   self.scanned = nil
   self.index:changed({ doc.path })
   self.edits_since_rebuild = self.edits_since_rebuild + 1
   if self.edits_since_rebuild >= self.rebuild_every then
      self:rebuild_env()
      return true
   end
   return false
end

function Workspace:close(u: string)
   local doc = self.documents[u]
   if not doc then return end
   self.documents[u] = nil
   self.scanned = nil
   self.index:changed({ doc.path })
end

local function exists(path: string): boolean
   local f = io.open(path, "r")
   if f then f:close() end
   return f ~= nil
end

function Workspace:document_at(path: string): Workspace.Document
   local key = file_key(path)
   for _, doc in pairs(self.documents) do
      if file_key(doc.path) == key then return doc end
   end
   return nil
end

-- tl reports "" for the file being checked, and the paths it found modules
-- at otherwise (absolute, since tl.path is built from absolute directories).
function Workspace:absolute(file: string, from_doc: Workspace.Document): string
   if file == nil then return nil end
   if file == "" then return from_doc.path end
   if self.root then return join(self.root, file) end
   return file
end

-- Tokens of any file: an open document's current ones, or the file as it is
-- on disk (lexed once per env, like the modules tl caches in it).
function Workspace:tokens_of(file: string, from_doc?: Workspace.Document): {Token}
   local path = self:absolute(file, from_doc)
   local doc = path and self:document_at(path)
   if doc then return doc.check and doc.check.tokens end
   if not path then return nil end
   local cached = self.disk_tokens[path]
   if cached == nil then
      local text = read(path)
      cached = text and tl.lex(text, path) or false
      self.disk_tokens[path] = cached
   end
   if cached is {Token} then return cached end
   return nil
end

-- An LSP Location for a tl position, or nil if the file isn't a real one
-- (tl reports "stdlib.d.tl" for standard library declarations).
function Workspace:location(file: string, y: integer, x: integer, from_doc: Workspace.Document): lsp.Location
   if not y or not x then return nil end
   local path = self:absolute(file, from_doc)
   if not path then return nil end
   local doc = self:document_at(path)
   local target: string
   if doc then
      target = doc.uri
   elseif exists(path) then
      target = uri.from_path(path)
   else
      return nil
   end
   local pos: lsp.Position = { line = y - 1, character = x - 1 }
   return { uri = target, range = { start = pos, ["end"] = pos } }
end

-- True for a .tl file (.d.tl included) of the workspace: under the root,
-- outside hidden directories and the config's build_dir. The file need not
-- exist.
function Workspace:contains(path: string): boolean
   if not self.root or not path or path:sub(-3) ~= ".tl" then return false end
   local prefix = self.root .. SEP
   if path:sub(1, #prefix) ~= prefix then return false end
   local rel = path:sub(#prefix + 1)
   if (SEP .. rel):find(SEP .. ".", 1, true) then return false end
   local build = self.config.build_dir
   local skip = build is string and join(self.root, build) .. SEP
   return not skip or path:sub(1, #skip) ~= skip
end

-- Checks `documents` into `env`, modules loading as `ws` reads them. A file
-- tl can't check still contributes what it could.
local function check_all(ws: Workspace, env: tl.Env, documents: {Workspace.Document})
   serve(ws, nil, function(): boolean
      for _, d in ipairs(documents) do pcall(check_in, env, d) end
      return true
   end)
end

-- The scan for identifiers `words`: the open documents whose text has one of
-- them as a whole word, with that text, and the workspace files the index
-- says mention one, as on disk. A file without them holds no occurrence, and
-- what the others require still loads through tl.path; only code that leans
-- on globals of files it never requires resolves differently.
function Workspace:scan(...: string): Workspace.Scan
   local words = { ... }
   local key = table.concat(words, " ")
   if self.scanned and self.scanned_words == key then return self.scanned end
   local docs: {Workspace.Document} = {}
   local taken: {string:boolean} = {}
   local function take(u: string, path: string, text: string, version?: integer)
      taken[file_key(path)] = true
      docs[#docs + 1] = { uri = u, path = path, text = text, version = version }
   end
   for _, word in ipairs(words) do
      local pattern = "%f[%w_]" .. word .. "%f[^%w_]"
      for _, d in pairs(self.documents) do
         if not taken[file_key(d.path)] and d.text:find(pattern) then take(d.uri, d.path, d.text, d.version) end
      end
      for _, path in ipairs(self.index:mentioning(word)) do
         local text = not taken[file_key(path)] and not self:document_at(path) and read(path)
         if text then take(uri.from_path(path), path, text) end
      end
   end
   table.sort(docs, function(a: Workspace.Document, b: Workspace.Document): boolean return a.path < b.path end)

   local env = serve(self, nil, function(): tl.Env return new_env(self.config) end)
   check_all(self, env, docs)
   self.scanned, self.scanned_words = { env = env, documents = docs, view = self }, key
   return self.scanned
end

-- `ws` with `documents` open in place of whatever it has at their paths.
local function view_of(ws: Workspace, documents: {Workspace.Document}): Workspace
   local view = setmetatable({} as Workspace, { __index = ws } as metatable<Workspace>)
   view.documents = {}
   local replaced: {string:boolean} = {}
   for _, d in ipairs(documents) do
      replaced[file_key(d.path)] = true
      view.documents[d.uri] = d
   end
   for u, d in pairs(ws.documents) do
      if not replaced[file_key(d.path)] then view.documents[u] = d end
   end
   return view
end

-- Adds to `stale` (path keys) every file `env` loaded that requires a stale
-- one, directly or not.
local function spread_stale(env: tl.Env, stale: {string:boolean})
   local grew = true
   while grew do
      grew = false
      for filename, result in pairs(env.loaded) do
         if not stale[file_key(filename)] then
            for _, dependency in pairs(result.dependencies or {}) do
               if stale[file_key(dependency)] then
                  stale[file_key(filename)] = true
                  grew = true
                  break
               end
            end
         end
      end
   end
end

-- A copy of `base` without what came from `stale` files: their modules,
-- checks and globals. It shares the rest, types included, so a check in the
-- copy finds those modules loaded; its type report is its own.
local function fork(base: tl.Env, stale: {string:boolean}): tl.Env
   local env: tl.Env = {
      modules = {},
      module_filenames = {},
      loaded = {},
      loaded_order = {},
      globals = {},
      defaults = base.defaults,
      report_types = base.report_types,
      keep_going = base.keep_going,
   }
   for name, t in pairs(base.modules) do
      local file = base.module_filenames[name]
      if not (file and stale[file_key(file)]) then
         env.modules[name], env.module_filenames[name] = t, file
      end
   end
   for _, filename in ipairs(base.loaded_order) do
      if not stale[file_key(filename)] then
         env.loaded[filename] = base.loaded[filename]
         env.loaded_order[#env.loaded_order + 1] = filename
      end
   end
   for name, var in pairs(base.globals) do
      if not (var.t and var.t.f and stale[file_key(var.t.f)]) then env.globals[name] = var end
   end
   return env
end

-- What-if checks (a rename's edits): `documents` hold texts as they would
-- be, `changed` the path keys of those whose check in `base` no longer holds.
-- Checks those and the documents requiring one, directly or not, in a fork
-- of `base`: everything else stays loaded, so a recheck costs the changed
-- part of the program, not the tl.tl behind every require("tl").
function Workspace:recheck(base: tl.Env, documents: {Workspace.Document}, changed: {string:boolean}): Workspace.Scan
   local stale: {string:boolean} = {}
   for k in pairs(changed) do stale[k] = true end
   spread_stale(base, stale)
   local checked: {Workspace.Document} = {}
   for _, d in ipairs(documents) do
      if stale[file_key(d.path)] then checked[#checked + 1] = d end
   end
   local view = view_of(self, checked)
   local env = fork(base, stale)
   check_all(view, env, checked)
   return { env = env, documents = checked, view = view }
end

return Workspace
