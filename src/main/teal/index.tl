-- The project index: the workspace files, and per file the words it mentions
-- and the names it declares. Built on first use, then kept current by what
-- the client reports (edits of open documents, watched files) rather than a
-- walk and a read of every file per request.
--
-- Words come from a pattern match over the text, not tl's lexer: seven times
-- cheaper (10 ms for this repo's 720 KB), and filtering needs no more.
-- Declarations take a parse, so they wait until asked for, per file.

local tl = require("tl")
local paths = require("paths")
local syntax = require("syntax")

local record Index
   enum DeclarationKind
      "record"
      "interface"
      "enum"
      "type"
      "function"
      "variable"
   end

   -- A name one of the file's top-level statements declares.
   record Declaration
      name: string
      kind: DeclarationKind
      global: boolean
      -- The table a function is declared on: "Player" for `function
      -- Player:update()`, "a.b" for `function a.b.c()`; nil otherwise.
      container: string
      -- The name's position, 1-based as tl counts.
      y: integer
      x: integer
   end

   record Entry
      path: string
      -- Nil while the text may have changed since they were read.
      words: {string:boolean}
      declarations: {Declaration}
   end

   root: string
   -- True for a path the workspace holds as a file.
   contains: function(path: string): boolean
   -- The text of a file as the server should see it, nil if there is none.
   text_of: function(path: string): string
   -- Whether the client reports file changes; without that every use walks
   -- and reads the workspace again.
   watched: boolean
   entries: {string:Entry} -- by paths.key
   stale: {string:boolean} -- keys whose entry needs reading
   walk_due: boolean
end

local Index_mt: metatable<Index> = { __index = Index }

local key, WINDOWS = paths.key, paths.WINDOWS

function Index.new(root: string, contains: function(string): boolean, text_of: function(string): string, watched: boolean): Index
   local self: Index = {
      root = root, contains = contains, text_of = text_of, watched = watched,
      entries = {}, stale = {}, walk_due = true,
   }
   return setmetatable(self, Index_mt)
end

local function shell_quote(s: string): string
   if WINDOWS then return '"' .. s .. '"' end
   return "'" .. s:gsub("'", "'\\''") .. "'"
end

-- Every .tl file under root, skipping hidden directories. Plain Lua can't
-- list directories, so this asks the OS.
local function walk(root: string): {string}
   local cmd: string
   if WINDOWS then
      cmd = "dir /s /b /a-d " .. shell_quote(root .. "\\*.tl") .. " 2>nul"
   else
      cmd = "find " .. shell_quote(root) .. " -mindepth 1 -name '.*' -prune -o -type f -name '*.tl' -print 2>/dev/null"
   end
   local files: {string} = {}
   local pipe = io.popen(cmd)
   if not pipe then return files end
   for path in pipe:lines() do
      local rel = path:sub(#root + 2)
      if not (WINDOWS and ("\\" .. rel):find("\\%.")) then files[#files + 1] = path end
   end
   pipe:close()
   return files
end

-- Every run of word characters, so a lookup agrees with `%f[%w_]name%f[^%w_]`
-- on the text. Comments and strings count too: the index narrows a search,
-- it doesn't settle one.
local function words_of(text: string): {string:boolean}
   local words: {string:boolean} = {}
   for word in text:gmatch("[%w_]+") do words[word] = true end
   return words
end

-- Records that the files at `changed` may differ now: edited, saved, created,
-- deleted. A path of no .tl file may be a folder created or deleted with its
-- files, so the next use walks the disk again; one outside the workspace's
-- folders (`.git`, the build dir) can't hold a workspace file.
function Index:changed(changed: {string})
   for _, path in ipairs(changed) do
      if path:sub(-3) == ".tl" then
         if self.contains(path) then
            local k = key(path)
            self.entries[k], self.stale[k] = { path = path }, true
         end
      elseif self.contains(path .. paths.SEP .. "x.tl") then
         self.walk_due = true
      end
   end
end

-- Walks the disk when its folders may have changed (every time, when nothing
-- reports changes), then reads the files that may have.
local function refresh(self: Index)
   if self.walk_due or not self.watched then
      local found: {string:Index.Entry} = {}
      for _, path in ipairs(self.root and walk(self.root) or {}) do
         if self.contains(path) then
            local k = key(path)
            local known = self.watched and self.entries[k]
            found[k] = known or { path = path }
            if not known then self.stale[k] = true end
         end
      end
      self.entries, self.walk_due = found, false
   end
   for k in pairs(self.stale) do
      local entry = self.entries[k]
      local text = entry and self.text_of(entry.path)
      if text then
         entry.words, entry.declarations = words_of(text), nil
      else
         self.entries[k] = nil
      end
   end
   self.stale = {}
end

local function sorted_paths(self: Index, keep: function(Index.Entry): boolean): {string}
   local out: {string} = {}
   for _, entry in pairs(self.entries) do
      if keep(entry) then out[#out + 1] = entry.path end
   end
   table.sort(out)
   return out
end

-- Every workspace file, sorted.
function Index:files(): {string}
   refresh(self)
   return sorted_paths(self, function(): boolean return true end)
end

-- The workspace files whose text has `word` as a whole word, sorted.
function Index:mentioning(word: string): {string}
   refresh(self)
   return sorted_paths(self, function(entry: Index.Entry): boolean return entry.words[word] end)
end

local BODY_KINDS: {string:Index.DeclarationKind} = { record = "record", interface = "interface", enum = "enum" }

-- `local type T = record ... end` is as much a record as `local record T`.
local function type_kind(tokens: {tl.Token}, at: syntax.Index, name: syntax.Node): Index.DeclarationKind
   local i = at[name.y] and at[name.y][name.x]
   if not i then return "type" end
   local before = tokens[i - 1] and BODY_KINDS[tokens[i - 1].tk]
   if before then return before end
   local j = i + 1
   if tokens[j].tk == "<" then
      while tokens[j] and tokens[j].tk ~= ">" do j = j + 1 end
      j = j + 1
   end
   local after = tokens[j] and tokens[j].tk == "=" and tokens[j + 1] and BODY_KINDS[tokens[j + 1].tk]
   return after or "type"
end

-- "a.b" for the owner node tl builds from `function a.b.c()`.
local function dotted(owner: syntax.Node): string
   if owner.kind == "op" then return dotted(owner.e1) .. "." .. dotted(owner.e2) end
   return owner.tk
end

-- Top-level statements only: a global declared inside a block is left out.
local function declarations_in(text: string, path: string): {Index.Declaration}
   local out: {Index.Declaration} = {}
   local tokens = tl.lex(text, path)
   local ast = syntax.parse(tokens, path)
   if not ast then return out end
   local at = syntax.index(tokens)
   local function add(name: syntax.Node, kind: Index.DeclarationKind, global: boolean, container?: string)
      if name and name.tk then
         out[#out + 1] = { name = name.tk, kind = kind, global = global, container = container, y = name.y, x = name.x }
      end
   end
   for _, node in ipairs(ast) do
      local k = node.kind
      if k == "local_type" or k == "global_type" then
         if node.var then add(node.var, type_kind(tokens, at, node.var), k == "global_type") end
      elseif k == "local_function" or k == "global_function" then
         add(node.name, "function", k == "global_function")
      elseif k == "record_function" then
         add(node.name, "function", false, node.fn_owner and dotted(node.fn_owner))
      elseif k == "local_declaration" or k == "global_declaration" then
         if node.vars then
            for _, var in ipairs(node.vars) do add(var, "variable", k == "global_declaration") end
         end
      end
   end
   return out
end

-- What the workspace file at `path` declares at its top level, in text order;
-- nil for a path outside the workspace.
function Index:declarations(path: string): {Index.Declaration}
   refresh(self)
   local entry = self.entries[key(path)]
   if not entry then return nil end
   if not entry.declarations then
      local text = self.text_of(entry.path)
      entry.declarations = text and declarations_in(text, entry.path) or {}
   end
   return entry.declarations
end

return Index
