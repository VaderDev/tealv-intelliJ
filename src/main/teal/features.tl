-- LSP request handlers for language features: hover, definition, type
-- definition, completion, signature help, highlight usages, Find Usages, Go to
-- Implementation and rename (the last three search the whole workspace). Each
-- takes the workspace, the document and an LSP position (0-based line,
-- character) and returns the LSP result, or nil for "nothing here";
-- resolve_completion takes the item instead. Hover and completion items
-- carry the declaration's doc comment (docs.lua), read wherever Go to
-- Definition lands.

local tl = require("tl")
local json = require("json")
local lsp = require("lsp")
local rpc = require("rpc")
local docs = require("docs")
local lookup = require("lookup")
local outline = require("outline")
local paths = require("paths")
local requires = require("requires")
local syntax = require("syntax")
local type Workspace = require("workspace")

local type Token = tl.Token
local type TypeReport = tl.TypeReport
local type TypeInfo = tl.TypeInfo
local type Document = Workspace.Document

local codes = tl.typecodes

local record features
end

-- LSP CompletionItemKind
local KIND: {string:integer} = { method = 2, ["function"] = 3, field = 5, variable = 6, class = 7, module = 9, enum = 13 }

-- LSP DocumentHighlightKind
local READ, WRITE = 2, 3

local function tl_pos(position: lsp.Position): integer, integer
   return position.line + 1, position.character + 1
end

local function token_range(tk: Token): lsp.Range
   return {
      start = { line = tk.y - 1, character = tk.x - 1 },
      ["end"] = { line = tk.y - 1, character = tk.x - 1 + #tk.tk },
   }
end

-- Formatting ------------------------------------------------------------------

local function type_str(tr: TypeReport, id: integer): string
   local t = id and tr.types[id]
   return t and t.str or "?"
end

-- Parameter labels for a function type: its argument types, prefixed with
-- the declared names when the declaration has them.
local function param_labels(workspace: Workspace, doc: Document, tr: TypeReport, fn: TypeInfo): {string}
   local args = fn.args or {}
   local names: {string}
   if fn.file and fn.y then
      local tokens = workspace:tokens_of(fn.file, doc)
      names = tokens and lookup.param_names(tokens, fn.y, fn.x)
      if names and #names ~= #args then names = nil end
   end
   local labels: {string} = {}
   for k, param in ipairs(args) do
      local ty = type_str(tr, param[1])
      local vararg = fn.vararg and k == #args
      if names then
         labels[k] = (vararg and "..." or names[k]) .. ": " .. ty
      else
         labels[k] = vararg and ("...: " .. ty) or ty
      end
   end
   return labels
end

local function returns_str(tr: TypeReport, fn: TypeInfo): string
   local rets: {string} = {}
   for k, ret in ipairs(fn.rets or {}) do
      rets[k] = type_str(tr, ret[1]) .. ((fn.varret and k == #fn.rets) and "..." or "")
   end
   if #rets == 0 then return "" end
   return ": " .. table.concat(rets, ", ")
end

-- `name(a: T, b: U): R`, plus each parameter's [start, end) offset in it.
local function signature(workspace: Workspace, doc: Document, tr: TypeReport, name: string, fn: TypeInfo, skip_self: boolean): string, {lsp.ParameterInformation}
   local labels = param_labels(workspace, doc, tr, fn)
   if skip_self then table.remove(labels, 1) end
   local label = name .. "("
   local params: {lsp.ParameterInformation} = json.array()
   for k, l in ipairs(labels) do
      if k > 1 then label = label .. ", " end
      params[k] = { label = json.array({ #label, #label + #l }) }
      label = label .. l
   end
   return label .. ")" .. returns_str(tr, fn), params
end

local function variants(tr: TypeReport, t: TypeInfo): {TypeInfo}
   if t.t == codes.POLY then
      local out: {TypeInfo} = {}
      for k, id in ipairs(t.types or {}) do out[k] = lookup.resolve(tr, id) end
      return out
   end
   return { t }
end

local function sorted_keys<V>(t: {string:V}): {string}
   local keys: {string} = {}
   for k in pairs(t) do keys[#keys + 1] = k end
   table.sort(keys)
   return keys
end

local function hover_text(workspace: Workspace, doc: Document, tr: TypeReport, name: string, id: integer, method_access: boolean): string
   local shown = tr.types[id]
   if not shown then return nil end
   local t = lookup.resolve(tr, id) or shown

   local blocks: {string} = {}
   if lookup.is_function(t) then
      for _, fn in ipairs(variants(tr, t)) do
         blocks[#blocks + 1] = "function " .. (signature(workspace, doc, tr, name, fn, method_access))
      end
   elseif t.t == codes.RECORD or t.t == codes.INTERFACE then
      local header = name .. ": " .. (shown.ref and shown.str or "record")
      if shown.str == name then header = "record " .. name end -- the type's own name
      local lines = { header }
      for _, field in ipairs(sorted_keys(t.fields or {})) do
         lines[#lines + 1] = "   " .. field .. ": " .. type_str(tr, t.fields[field])
      end
      blocks[1] = table.concat(lines, "\n")
   elseif t.t == codes.ENUM then
      local lines = { "enum " .. (shown.str or name) }
      for _, value in ipairs(t.enums or {}) do lines[#lines + 1] = '   "' .. value .. '"' end
      lines[#lines + 1] = "end"
      blocks[1] = table.concat(lines, "\n")
   else
      blocks[1] = name .. ": " .. (shown.str or t.str or "?")
   end

   local parts: {string} = {}
   for k, block in ipairs(blocks) do parts[k] = "```teal\n" .. block .. "\n```" end
   return table.concat(parts, "\nor\n")
end

-- Handlers --------------------------------------------------------------------

-- nil before the first check, or when lexing failed.
local function tokens_of(doc: Document): {Token}
   return doc.check and doc.check.tokens
end

local function identifier_at(doc: Document, position: lsp.Position): {Token}, integer
   local tokens = tokens_of(doc)
   if not tokens then return nil end
   local y, x = tl_pos(position)
   local i = lookup.token_at(tokens, y, x)
   if not i or tokens[i].kind ~= "identifier" then return nil end
   return tokens, i
end

-- Where a symbol was declared: an absolute path and tl position. The file
-- may not exist (tl's own `stdlib.d.tl`); `workspace:location` checks that.
local record Site
   path: string
   y: integer
   x: integer
   own: boolean -- false when only the record holding a field was found
end

local function site(workspace: Workspace, doc: Document, file: string, y: integer, x: integer, own?: boolean): Site
   local path = y and x and workspace:absolute(file, doc)
   if not path then return nil end
   return { path = path, y = y, x = x, own = own ~= false }
end

-- tl records some declarations at their first keyword (`local function f`
-- and `global record R` at `local`/`global`, `function M.f()` at
-- `function`): the site moves along its line to the name. The walk stops at the declaration's `(` or `=`, so an implicit
-- `self` never lands on a later use (`function R:f() return self end`).
local function on_name(workspace: Workspace, s: Site, name: string): Site
   if not s or not s.own then return s end
   local tokens = workspace:tokens_of(s.path)
   local d = tokens and lookup.token_at(tokens, s.y, s.x)
   while d and tokens[d].y == s.y and tokens[d].tk ~= name do
      if tokens[d].tk == "(" or tokens[d].tk == "=" then return s end
      d = d + 1
   end
   if d and tokens[d].y == s.y then s.x = tokens[d].x end
   return s
end

-- Where field `name` of the type `owner_id` was declared: its name in the
-- record body when the record declares it there, else where its type was
-- created (`x: Point`, `f: function()`, `function M.f()`). nil for a name
-- that isn't a field, or one whose type has no position (`x: number` outside
-- a record body).
local function field_site(workspace: Workspace, doc: Document, tr: TypeReport, owner_id: integer, name: string): Site
   local fields = lookup.fields_of(tr, owner_id)
   local field = fields and tr.types[fields[name] or -1]
   if not field then return nil end
   local owner = lookup.resolve(tr, owner_id)
   local rtokens = owner and owner.file and workspace:tokens_of(owner.file, doc)
   local j = rtokens and lookup.field_declaration(rtokens, owner.y, owner.x, name)
   if j then return site(workspace, doc, owner.file, rtokens[j].y, rtokens[j].x) end
   return site(workspace, doc, field.file, field.y, field.x)
end

-- Where a named type or a value of type `id` was declared. A named type is a
-- reference whose own position is wherever it was used, so it is followed to
-- the declaration.
local function type_site(workspace: Workspace, doc: Document, tr: TypeReport, id: integer): Site
   local t = tr.types[id or -1]
   if t and t.ref then t = lookup.resolve(tr, t.ref) end
   return t and site(workspace, doc, t.file, t.y, t.x)
end

-- Index of the constructor's `{` if tokens[i] is a short table key (`x` in
-- `{ x = 1 }`), else nil. The token test is cheap; the parse it falls back
-- on runs once per check.
local KEY_BEFORE: {string:boolean} = { ["{"] = true, [","] = true, [";"] = true }
local KEY_AFTER: {string:boolean} = { ["="] = true, [":"] = true }

local function constructor_of_key(doc: Document, i: integer): integer
   local check = doc.check
   local prev, nxt = check.tokens[i - 1], check.tokens[i + 1]
   if not prev or not nxt or not KEY_BEFORE[prev.tk] or not KEY_AFTER[nxt.tk] then return nil end
   check.table_keys = check.table_keys or syntax.table_keys(check.tokens, doc.path)
   return check.table_keys[i]
end

-- Where the identifier at tokens[i] was declared, as tl records it, or nil.
local function recorded_site(workspace: Workspace, doc: Document, tr: TypeReport, tokens: {Token}, i: integer): Site
   local tk = tokens[i]
   local member = lookup.is_member_op(tokens, i - 1)
   local parent = member and tokens[i - 2] and tokens[i - 2].kind == "identifier" and i - 2

   -- A short table key names a field of the record tl inferred for its
   -- constructor (recorded at the `{`), never a variable.
   local brace = not member and constructor_of_key(doc, i)
   if brace then
      local owner = lookup.by_pos(tr, doc.path, tokens[brace].y, tokens[brace].x)
      return owner and field_site(workspace, doc, tr, owner, tk.tk)
   end

   -- A field declaration's name (`x: T` in a record body) is its own
   -- definition, so Cmd+click on it shows its usages.
   if not member and lookup.field_declaration_owner(tokens, i) then
      return site(workspace, doc, doc.path, tk.y, tk.x)
   end

   if not member then
      local dy, dx = lookup.declaration(tr, doc.path, tk.tk, tk.y, tk.x)
      if dy then return site(workspace, doc, doc.path, dy, dx) end
   end

   if parent then
      -- A member of a named value, through the parent's type. tl's type at
      -- the `.` itself won't do: on the left of an assignment it is the
      -- assigned value's type.
      local parent_id = lookup.type_at_token(tr, doc.path, tokens, parent)
      local fields = lookup.fields_of(tr, parent_id)
      local found: Site
      if fields and fields[tk.tk] then
         found = field_site(workspace, doc, tr, parent_id, tk.tk)
      else
         -- Not a known field yet (`function M.f()` adding to `local M = {}`):
         -- tl's type at the `.` is then the value being declared.
         local t = tr.types[lookup.type_at_token(tr, doc.path, tokens, i) or -1]
         found = t and not t.ref and site(workspace, doc, t.file, t.y, t.x)
      end
      if found then return found end
      -- A field of a type with no position of its own (`x: number`): the
      -- record it belongs to.
      local record = lookup.resolve(tr, parent_id)
      return record and site(workspace, doc, record.file, record.y, record.x, false)
   end

   -- A global, a type name, or a member of an unnamed value (`f().x`): where
   -- its type was declared.
   return type_site(workspace, doc, tr, lookup.type_at_token(tr, doc.path, tokens, i))
end

-- Where the identifier at tokens[i] was declared, on the declaration's name
-- wherever its line spells it: every way of reaching one declaration lands
-- on the same spot, which Find Usages and rename compare.
local function declaration_site(workspace: Workspace, doc: Document, tr: TypeReport, tokens: {Token}, i: integer): Site
   return on_name(workspace, recorded_site(workspace, doc, tr, tokens, i), tokens[i].tk)
end

-- Where the identifier at tokens[i] was declared, as an LSP Location, or nil.
local function definition_at(workspace: Workspace, doc: Document, tr: TypeReport, tokens: {Token}, i: integer): lsp.Location
   local s = declaration_site(workspace, doc, tr, tokens, i)
   return s and workspace:location(s.path, s.y, s.x, doc)
end

-- The rendered doc comment at a declaration, or nil.
local function doc_comment(workspace: Workspace, s: Site): string
   return s and s.own and docs.at(workspace:tokens_of(s.path), s.y)
end

-- The type, as Teal, then the declaration's doc comment.
function features.hover(workspace: Workspace, doc: Document, position: lsp.Position): lsp.Hover
   local tokens, i = identifier_at(doc, position)
   if not tokens then return nil end
   local tr = workspace:type_report()
   local id = lookup.type_at_token(tr, doc.path, tokens, i)
   local method_access = lookup.is_member_op(tokens, i - 1) and tokens[i - 1].tk == ":"
   local text = id and hover_text(workspace, doc, tr, tokens[i].tk, id, method_access)
   if not text then return nil end
   local comment = doc_comment(workspace, declaration_site(workspace, doc, tr, tokens, i))
   if comment then text = text .. "\n\n---\n\n" .. comment end
   return { contents = { kind = "markdown", value = text }, range = token_range(tokens[i]) }
end

function features.definition(workspace: Workspace, doc: Document, position: lsp.Position): lsp.Location
   local all = tokens_of(doc)
   if not all then return nil end

   -- A require's string literal, quotes included: the top of the required
   -- module's file (ticket 05).
   local y, x = tl_pos(position)
   local at = lookup.token_at(all, y, x)
   local module = at and requires.module_at(all, at)
   if module then
      local file = requires.resolve(module)
      return file and workspace:location(file, 1, 1, doc)
   end

   local tokens, i = identifier_at(doc, position)
   if not tokens then return nil end
   return definition_at(workspace, doc, workspace:type_report(), tokens, i)
end

-- One occurrence of a symbol, in some checked document.
local record Occurrence
   doc: Document
   index: integer
   declaration: boolean
end

-- Every same-named identifier in `documents`, checked into the report `tr`,
-- that resolves to the same place as tokens[i] of `here`. The declaration is
-- the occurrence its own definition points at. nil when tokens[i] resolves to
-- nothing.
local function occurrences_in(workspace: Workspace, tr: TypeReport, documents: {Document}, here: Document, i: integer): {Occurrence}
   local name = here.check.tokens[i].tk
   local target = definition_at(workspace, here, tr, here.check.tokens, i)
   if not target then return nil end

   local out: {Occurrence} = {}
   for _, d in ipairs(documents) do
      for k, tk in ipairs(d.check and d.check.tokens or {}) do
         if tk.kind == "identifier" and tk.tk == name then
            local loc = definition_at(workspace, d, tr, d.check.tokens, k)
            if loc and loc.uri == target.uri
                  and loc.range.start.line == target.range.start.line
                  and loc.range.start.character == target.range.start.character then
               out[#out + 1] = {
                  doc = d,
                  index = k,
                  declaration = loc.uri == d.uri
                        and loc.range.start.line == tk.y - 1 and loc.range.start.character == tk.x - 1,
               }
            end
         end
      end
   end
   return out
end

-- The occurrences of a local in its own file (main env), or nil when the
-- symbol may be named elsewhere. symbols_by_file lists only `local`
-- declarations, and Lua scoping keeps other files from naming those. A table
-- key or `.name` resolving to the same declaration (`return { f = f }`, the
-- field takes the local's function) does carry it out of the file.
local function file_local_occurrences(workspace: Workspace, doc: Document, i: integer): {Occurrence}
   local tr = workspace:type_report()
   local found = occurrences_in(workspace, tr, { doc }, doc, i)
   if not found or #found == 0 then return nil end
   local tokens = doc.check.tokens
   for _, o in ipairs(found) do
      local tk = tokens[o.index]
      if lookup.is_member_op(tokens, o.index - 1) or constructor_of_key(doc, o.index)
            or not lookup.declaration(tr, doc.path, tk.tk, tk.y, tk.x) then
         return nil
      end
   end
   return found
end

-- Occurrences of the identifier at `position`, and the checked documents they
-- were found in: a local's in its file (main env), anything else across the
-- workspace scan, which also holds the files mentioning `also`.
local function workspace_occurrences(workspace: Workspace, doc: Document, position: lsp.Position, also?: string): {Occurrence}, Workspace.Scan
   local tokens, at = identifier_at(doc, position)
   if not tokens then return nil end
   local own = file_local_occurrences(workspace, doc, at)
   if own then return own, { env = workspace.env, documents = { doc }, view = workspace } end
   local scan = workspace:scan(tokens[at].tk, also)
   local here: Document
   for _, d in ipairs(scan.documents) do
      if d.uri == doc.uri then here = d end
   end
   -- The scan checked this document's current text, so its tokens are the same.
   if not here then return nil end
   local _, i = identifier_at(here, position)
   if not i then return nil end
   return occurrences_in(workspace, scan.env.reporter:get_report(), scan.documents, here, i), scan
end

-- Find Usages, across the workspace.
function features.references(workspace: Workspace, doc: Document, position: lsp.Position, include_declaration: boolean): {lsp.Location}
   local found = workspace_occurrences(workspace, doc, position)
   if not found then return nil end
   local out: {lsp.Location} = json.array()
   for _, o in ipairs(found) do
      if include_declaration or not o.declaration then
         out[#out + 1] = { uri = o.doc.uri, range = token_range(o.doc.check.tokens[o.index]) }
      end
   end
   return out
end

-- True if the field name at tokens[i] is where a method body gives the field
-- its function: `function R:f(`, `function a.b.f(`, or `R.f = function`.
local function is_method_body(tokens: {Token}, i: integer): boolean
   if not lookup.is_member_op(tokens, i - 1) then return false end
   local nxt, after = tokens[i + 1], tokens[i + 2]
   if nxt and nxt.tk == "=" and after and after.tk == "function" then return true end
   local s = i
   while lookup.is_member_op(tokens, s - 1) and tokens[s - 2] and tokens[s - 2].kind == "identifier" do
      s = s - 2
   end
   return tokens[s - 1] ~= nil and tokens[s - 1].tk == "function"
end

-- Go to Implementation: the method bodies of the field under the cursor, in
-- every workspace file. Empty for anything that isn't such a field.
function features.implementation(workspace: Workspace, doc: Document, position: lsp.Position): {lsp.Location}
   local out: {lsp.Location} = json.array()
   for _, o in ipairs(workspace_occurrences(workspace, doc, position) or {}) do
      local tokens = o.doc.check.tokens
      if is_method_body(tokens, o.index) then
         out[#out + 1] = { uri = o.doc.uri, range = token_range(tokens[o.index]) }
      end
   end
   return out
end

-- True if the occurrence gives its symbol a value: its declaration, a method
-- body, or the target of an assignment (`x = 1`, `p.x = 1`). The first name
-- of `a, b = 1, 2` counts as a read; telling it from a table constructor's
-- `{ a, b = 1 }` takes more than the next token.
local function is_write(o: Occurrence): boolean
   local tokens = o.doc.check.tokens
   local nxt = tokens[o.index + 1]
   return o.declaration or is_method_body(tokens, o.index) or (nxt ~= nil and nxt.tk == "=")
end

-- Highlight usages in the file, checked in the main env: a caret move must
-- not wait for a workspace scan.
function features.highlights(workspace: Workspace, doc: Document, position: lsp.Position): {lsp.DocumentHighlight}
   local _, i = identifier_at(doc, position)
   if not i then return nil end
   local found = occurrences_in(workspace, workspace:type_report(), { doc }, doc, i)
   if not found then return nil end
   local out: {lsp.DocumentHighlight} = json.array()
   for _, o in ipairs(found) do
      out[#out + 1] = { range = token_range(doc.check.tokens[o.index]), kind = is_write(o) and WRITE or READ }
   end
   return out
end

local function refuse_rename(name: string)
   rpc.refuse("Can't rename `" .. name .. "`: it is not declared by name in the project")
end

-- Refuses (rpc.refuse) the identifier at tokens[i] unless its declaration
-- spells its name in a workspace file. Not so for a stdlib or rock global, an
-- implicit `self`, a field of an inferred table: renaming the uses alone would
-- leave them dangling. Decided in the main env, without a scan, since
-- prepareRename blocks the IDE before its dialog opens.
local function check_renameable(workspace: Workspace, doc: Document, tokens: {Token}, i: integer)
   local name = tokens[i].tk
   local s = declaration_site(workspace, doc, workspace:type_report(), tokens, i)
   local declared = s and s.own and workspace:contains(s.path) and workspace:tokens_of(s.path)
   local d = declared and lookup.token_at(declared, s.y, s.x)
   if not d or declared[d].tk ~= name then refuse_rename(name) end
end

function features.prepare_rename(workspace: Workspace, doc: Document, position: lsp.Position): lsp.Range
   local tokens, i = identifier_at(doc, position)
   if not tokens then return nil end
   check_renameable(workspace, doc, tokens, i)
   return token_range(tokens[i])
end

-- "src/a.tl:12": the path as written under the root, then the line.
local function where(workspace: Workspace, path: string, y: integer): string
   local root = workspace.root
   local under_root = root and path:sub(1, #root + 1) == root .. paths.SEP
   return (under_root and path:sub(#root + 2) or path) .. ":" .. y
end

local function same_site(a: Site, b: Site): boolean
   if not a or not b then return a == b end
   return paths.key(a.path) == paths.key(b.path) and a.y == b.y and a.x == b.x
end

-- Columns of a rename's edits: `[path key][y]` lists the x of each.
local type Edits = {string:{integer:{integer}}}

-- `s` where it lands once `edits` change each name's length by `delta`.
local function moved(s: Site, edits: Edits, delta: integer): Site
   local line = s and edits[paths.key(s.path)] and edits[paths.key(s.path)][s.y]
   if not line then return s end
   local x = s.x
   for _, edited in ipairs(line) do
      if edited < s.x then x = x + delta end
   end
   return { path = s.path, y = s.y, x = x, own = s.own }
end

-- `doc`'s text with the tokens at `indexes` spelled `name`.
local function renamed_text(doc: Document, indexes: {integer:boolean}, name: string): string
   local tokens = doc.check.tokens
   local line_starts = { 1 }
   for start in doc.text:gmatch("\n()") do line_starts[#line_starts + 1] = start end
   local at: {integer} = {}
   for k in pairs(indexes) do at[#at + 1] = k end
   table.sort(at)
   local pieces: {string} = {}
   local from = 1
   for _, k in ipairs(at) do
      local offset = line_starts[tokens[k].y] + tokens[k].x - 1
      pieces[#pieces + 1] = doc.text:sub(from, offset - 1)
      pieces[#pieces + 1] = name
      from = offset + #tokens[k].tk
   end
   pieces[#pieces + 1] = doc.text:sub(from)
   return table.concat(pieces)
end

-- What a rename must not add to a file's report: type errors and tl's
-- "redeclaration" warning (a declaration shadowing another, a duplicate
-- method). Parse errors go first, on their own (refuse_conflicts).
local function problems(check: Workspace.Check, path: string): {tl.Error}
   local out: {tl.Error} = {}
   local result = check.result
   for _, e in ipairs(result and result.type_errors or {}) do
      if e.filename == path then out[#out + 1] = e end
   end
   for _, w in ipairs(result and result.warnings or {}) do
      if w.filename == path and w.tag == "redeclaration" then out[#out + 1] = w end
   end
   return out
end

-- The first problem of `after` on a line that had fewer `before`. By line,
-- since a rename moves no line and messages may quote the names.
local function added_problem(before: {tl.Error}, after: {tl.Error}): tl.Error
   local left: {integer:integer} = {}
   for _, e in ipairs(before) do left[e.y] = (left[e.y] or 0) + 1 end
   local first: tl.Error
   for _, e in ipairs(after) do
      left[e.y] = (left[e.y] or 0) - 1
      if left[e.y] < 0 and (not first or e.y < first.y) then first = e end
   end
   return first
end

-- Refuses (rpc.refuse) a rename that changes what a name means: the renamed
-- symbol shadowed (`x` resolving to an inner `y`), capturing (`y` resolving
-- to the renamed `x`), or clashing in its scope. Re-resolves rather than
-- modelling Lua's scoping: the edited texts are checked
-- (Workspace:recheck), every renamed identifier must still reach the renamed
-- declaration, every other one spelled like either name the place it reached
-- before, and tl must report nothing new. `before` holds the occurrences'
-- documents, checked; a local's is its one file.
local function refuse_conflicts(workspace: Workspace, before: Workspace.Scan, found: {Occurrence}, new_name: string)
   local renamed: {Document:{integer:boolean}} = {}
   local edits: Edits = {}
   local declaration: Site
   local old_name: string
   for _, o in ipairs(found) do
      local tk = o.doc.check.tokens[o.index]
      old_name = tk.tk
      renamed[o.doc] = renamed[o.doc] or {}
      renamed[o.doc][o.index] = true
      local key = paths.key(o.doc.path)
      edits[key] = edits[key] or {}
      edits[key][tk.y] = edits[key][tk.y] or {}
      table.insert(edits[key][tk.y], tk.x)
      if o.declaration then declaration = { path = o.doc.path, y = tk.y, x = tk.x, own = true } end
   end
   local delta = #new_name - #old_name
   declaration = moved(declaration, edits, delta)

   local texts: {Document} = {}
   local changed: {string:boolean} = {}
   local before_at: {string:Document} = {}
   for _, d in ipairs(before.documents) do
      local text = d.text
      if renamed[d] then
         text = renamed_text(d, renamed[d], new_name)
         changed[paths.key(d.path)] = true
      end
      before_at[paths.key(d.path)] = d
      texts[#texts + 1] = { uri = d.uri, path = d.path, text = text, version = d.version }
   end
   local after = workspace:recheck(before.env, texts, changed)

   local function refuse(detail: string)
      rpc.refuse("Can't rename `" .. old_name .. "` to `" .. new_name .. "`: " .. detail)
   end

   local function report(path: string, problem: tl.Error)
      if problem then refuse("tl would then report at " .. where(workspace, path, problem.y) .. ": " .. problem.msg) end
   end

   -- Names in a file that no longer parses resolve by guesswork, so a new
   -- parse error comes first (a record field declared twice). Then a name
   -- meaning another declaration, the clearest reason; one resolving to
   -- nothing says least, so tl's other reports go before it.
   for _, a in ipairs(after.documents) do
      report(a.path, added_problem(before_at[paths.key(a.path)].check.parse_errors, a.check.parse_errors))
   end
   local unresolved: string
   -- `what` names the identifier, now spelled `spelled`.
   local function check(what: string, spelled: string, place: string, now: Site, expected: Site)
      if same_site(now, expected) then return end
      if not now then
         unresolved = unresolved or what .. " at " .. place .. " would no longer resolve"
      elseif same_site(now, declaration) then
         refuse(what .. " at " .. place .. " would then mean the renamed `" .. old_name .. "`")
      else
         refuse(what .. " at " .. place .. " would then mean the `" .. spelled .. "` declared at "
               .. where(workspace, now.path, now.y))
      end
   end

   local before_report = before.env.reporter:get_report()
   local after_report = after.env.reporter and after.env.reporter:get_report()
   if not after_report then refuse("the renamed code doesn't check") end
   for _, a in ipairs(after.documents) do
      local b = before_at[paths.key(a.path)]
      local was_tokens, tokens = b.check.tokens, a.check.tokens
      for k, tk in ipairs(tokens) do
         if tk.kind == "identifier" and (tk.tk == new_name or tk.tk == old_name) then
            local now = declaration_site(after.view, a, after_report, tokens, k)
            local place = where(workspace, a.path, tk.y)
            if renamed[b] and renamed[b][k] then
               check("the `" .. old_name .. "`", tk.tk, place, now, declaration)
            else
               local was = declaration_site(before.view, b, before_report, was_tokens, k)
               check("`" .. tk.tk .. "`", tk.tk, place, now, moved(was, edits, delta))
            end
         end
      end
   end
   for _, a in ipairs(after.documents) do
      local b = before_at[paths.key(a.path)]
      report(a.path, added_problem(problems(b.check, b.path), problems(a.check, a.path)))
   end
   if unresolved then refuse(unresolved) end
end

-- Renames every occurrence across the workspace, unless that changes what a
-- name means (refuse_conflicts).
function features.rename(workspace: Workspace, doc: Document, position: lsp.Position, new_name: string): lsp.WorkspaceEdit
   local tokens, i = identifier_at(doc, position)
   if not tokens then return nil end
   check_renameable(workspace, doc, tokens, i)
   -- The lexer decides what a name is: one identifier token, keywords excluded.
   local lexed, errs = tl.lex(new_name, "")
   if #errs > 0 or #lexed ~= 2 or lexed[1].kind ~= "identifier" or lexed[1].tk ~= new_name then
      rpc.refuse("`" .. new_name .. "` is not a valid Teal name")
   end
   -- A scan resolves names on its own: should it find no declaration where
   -- the main env did, the uses alone are not renamed.
   local found, checked = workspace_occurrences(workspace, doc, position, new_name)
   local declared = false
   for _, o in ipairs(found or {}) do declared = declared or o.declaration end
   if not declared then refuse_rename(tokens[i].tk) end
   refuse_conflicts(workspace, checked, found, new_name)
   local changes: {string:{lsp.TextEdit}} = {}
   for _, o in ipairs(found) do
      local edits = changes[o.doc.uri]
      if not edits then
         edits = json.array()
         changes[o.doc.uri] = edits
      end
      edits[#edits + 1] = { range = token_range(o.doc.check.tokens[o.index]), newText = new_name }
   end
   return { changes = changes }
end

local TYPE_KINDS: {outline.Kind:boolean} = { record = true, interface = true, enum = true, type = true }

-- The workspace files other than doc's that declare a global type `name`.
local function global_type_files(workspace: Workspace, doc: Document, name: string): {string}
   local out: {string} = {}
   local here = paths.key(doc.path)
   for _, path in ipairs(workspace.index:mentioning(name)) do
      if paths.key(path) ~= here then
         local declares = false
         outline.visit(workspace.index:outline(path) or {}, function(s: outline.Symbol)
            declares = declares or (s.global and s.name == name and TYPE_KINDS[s.kind])
         end)
         if declares then out[#out + 1] = path end
      end
   end
   return out
end

-- The missing-require quick fix (ticket 04): for each `unknown type X`
-- diagnostic, one "Add require(...)" action per workspace module declaring a
-- global X that this file doesn't already require.
-- `context` comes straight from the client, so its shape is still checked.
function features.code_action(workspace: Workspace, doc: Document, context: lsp.CodeActionContext): {lsp.CodeAction}
   local actions: {lsp.CodeAction} = json.array()
   if not workspace.root or type(context) ~= "table" then return actions end

   local only = context.only
   if type(only) == "table" then
      local wanted = false
      for _, kind in ipairs(only) do
         if kind == "quickfix" or ("quickfix"):sub(1, #kind + 1) == kind .. "." then wanted = true end
      end
      if not wanted then return actions end
   end

   local already = requires.required_modules(doc.text)
   local line = requires.insertion_line(doc.text)
   local at: lsp.Position = { line = line, character = 0 }
   for _, diagnostic in ipairs(context.diagnostics or {}) do
      local name = type(diagnostic.message) == "string" and requires.unknown_type_name(diagnostic.message)
      if name then
         for _, file in ipairs(global_type_files(workspace, doc, name)) do
            local module = requires.module_name(workspace.module_dirs, file)
            if module and not already[module] then
               local statement = requires.statement(module)
               actions[#actions + 1] = {
                  title = "Add " .. statement,
                  kind = "quickfix",
                  diagnostics = json.array({ diagnostic }),
                  edit = { changes = { [doc.uri] = json.array({
                     { range = { start = at, ["end"] = at }, newText = statement .. "\n" },
                  }) } },
               }
            end
         end
      end
   end
   return actions
end

function features.type_definition(workspace: Workspace, doc: Document, position: lsp.Position): lsp.Location
   local tokens, i = identifier_at(doc, position)
   if not tokens then return nil end
   local tr = workspace:type_report()
   local t = lookup.resolve(tr, lookup.type_at_token(tr, doc.path, tokens, i))
   return t and workspace:location(t.file, t.y, t.x, doc)
end

-- `declared`, where the symbol was declared, lets completionItem/resolve find its doc comment.
local function completion_item(tr: TypeReport, name: string, id: integer, method_call: boolean, in_scope: boolean, declared: Site): lsp.CompletionItem
   local t = lookup.resolve(tr, id)
   local kind = in_scope and KIND.variable or KIND.field
   if lookup.is_function(t) then
      kind = method_call and KIND.method or KIND["function"]
   elseif t and (t.t == codes.RECORD or t.t == codes.INTERFACE) then
      kind = in_scope and KIND.module or KIND.class
   elseif t and t.t == codes.ENUM then
      kind = KIND.enum
   end
   local data: lsp.CompletionData
   if declared and declared.own then data = { path = declared.path, line = declared.y } end
   return { label = name, kind = kind, detail = type_str(tr, id), data = data }
end

function features.completion(workspace: Workspace, doc: Document, position: lsp.Position): {lsp.CompletionItem}
   local tokens = tokens_of(doc)
   if not tokens then return nil end
   local tr = workspace:type_report()
   local y, x = tl_pos(position)

   -- The token just left of the cursor: a partly typed name, or the `.`/`:`.
   local i = lookup.token_left_of(tokens, y, x)
   if tokens[i] and tokens[i].kind == "identifier" and lookup.touches_cursor(tokens[i], y, x) then
      i = i - 1
   end

   local items: {lsp.CompletionItem} = json.array()
   local op = tokens[i]
   -- Mid-edit, what follows a `:` can't tell a method call from a type
   -- annotation (see lookup.is_member_op), so every `:` is tried as a method
   -- call first. When that finds nothing, it is most likely an annotation
   -- (`local p: Po|`), and scope completion below offers the type names.
   if op and (op.tk == "." or op.tk == ":") then
      local object = tokens[i - 1]
      if not object or object.kind ~= "identifier" then return items end
      local owner = lookup.type_at_token(tr, doc.path, tokens, i - 1)
      local fields = lookup.fields_of(tr, owner)
      local method_call = op.tk == ":"
      for _, name in ipairs(sorted_keys(fields or {})) do
         local t = lookup.resolve(tr, fields[name])
         if not method_call or lookup.is_function(t) then
            local declared = field_site(workspace, doc, tr, owner, name)
            items[#items + 1] = completion_item(tr, name, fields[name], method_call, false, declared)
         end
      end
      if op.tk == "." or #items > 0 then return items end
   end

   local seen: {string:boolean} = { ["..."] = true } -- the chunk's varargs, not a name
   local declared = lookup.visible_declarations(tr, doc.path, y, x)
   for name, id in pairs(tl.symbols_in_scope(tr, y, x, doc.path)) do
      if not seen[name] then
         seen[name] = true
         local at = declared[name]
         local s = at and site(workspace, doc, doc.path, at[1], at[2])
         items[#items + 1] = completion_item(tr, name, id, false, true, s)
      end
   end
   for name, id in pairs(tr.globals) do
      if not seen[name] then
         items[#items + 1] = completion_item(tr, name, id, false, true, type_site(workspace, doc, tr, id))
      end
   end
   return items
end

-- completionItem/resolve: the item's doc comment, from the declaration its
-- `data` names. The item comes back from the client, so its shape is checked.
function features.resolve_completion(workspace: Workspace, item: lsp.CompletionItem): lsp.CompletionItem
   local data = item.data
   if type(data) == "table" and type(data.path) == "string" and type(data.line) == "number" then
      local text = docs.at(workspace:tokens_of(data.path), data.line)
      if text then item.documentation = { kind = "markdown", value = text } end
   end
   return item
end

-- The call the cursor is inside: scans left for an unclosed `(`, counting
-- top-level commas. Returns the index of the token before `(` and the comma
-- count, or nil.
local function enclosing_call(tokens: {Token}, i: integer): integer, integer
   local depth, commas = 0, 0
   local limit = math.max(1, i - 2000)
   while i >= limit do
      local tk = tokens[i].tk
      if tk == ")" or tk == "]" or tk == "}" then
         depth = depth + 1
      elseif tk == "(" or tk == "[" or tk == "{" then
         if depth == 0 then
            if tk == "(" then return i - 1, commas end
            return nil
         end
         depth = depth - 1
      elseif tk == "," and depth == 0 then
         commas = commas + 1
      elseif depth == 0 and (tk == "end" or tk == "then" or tk == "do" or tk == "local") then
         return nil
      end
      i = i - 1
   end
   return nil
end

function features.signature_help(workspace: Workspace, doc: Document, position: lsp.Position): lsp.SignatureHelp
   local tokens = tokens_of(doc)
   if not tokens then return nil end
   local y, x = tl_pos(position)

   local callee, commas = enclosing_call(tokens, lookup.token_left_of(tokens, y, x))
   if not callee or callee < 1 or tokens[callee].kind ~= "identifier" then return nil end

   local tr = workspace:type_report()
   local t = lookup.resolve(tr, lookup.type_at_token(tr, doc.path, tokens, callee))
   if not lookup.is_function(t) then return nil end

   local method_call = tokens[callee - 1] and tokens[callee - 1].tk == ":"
   local signatures: {lsp.SignatureInformation} = json.array()
   for _, fn in ipairs(variants(tr, t)) do
      local label, params = signature(workspace, doc, tr, tokens[callee].tk, fn, method_call)
      local active = commas
      if fn.vararg and #params > 0 and active >= #params then active = #params - 1 end
      signatures[#signatures + 1] = { label = label, parameters = params, activeParameter = active }
   end
   return { signatures = signatures, activeSignature = 0, activeParameter = commas }
end

return features
