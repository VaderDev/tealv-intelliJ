-- Document symbols (Structure view, breadcrumbs, File Structure popup) and
-- workspace symbols (Go to Symbol, Search Everywhere), both from the project
-- index's outlines.

local json = require("json")
local lsp = require("lsp")
local outline = require("outline")
local uri = require("uri")
local type Workspace = require("workspace")

local record symbols
end

-- LSP SymbolKind
local KIND: {outline.Kind:integer} = {
   record = 5, interface = 11, enum = 10, type = 26, ["function"] = 12, method = 6, field = 8,
   variable = 13, enum_value = 22,
}

local function range(y: integer, x: integer, end_y: integer, end_x: integer): lsp.Range
   return {
      start = { line = y - 1, character = x - 1 },
      ["end"] = { line = end_y - 1, character = end_x - 1 },
   }
end

-- `Player:update`, `M.helper` for a function declared on a table.
local function qualified(s: outline.Symbol): string
   if not s.container then return s.name end
   return s.container .. (s.kind == "method" and ":" or ".") .. s.name
end

local function document_symbol(s: outline.Symbol): lsp.DocumentSymbol
   local children: {lsp.DocumentSymbol} = json.array()
   for _, child in ipairs(s.children) do children[#children + 1] = document_symbol(child) end
   return {
      name = qualified(s),
      kind = KIND[s.kind],
      range = range(s.start_y, s.start_x, s.end_y, s.end_x),
      selectionRange = range(s.y, s.x, s.y, s.x + #s.name),
      children = children,
   }
end

-- The declarations of an open document, nested as the text nests them. A
-- file outside the workspace has no index entry and gets parsed here.
function symbols.document(workspace: Workspace, doc: Workspace.Document): {lsp.DocumentSymbol}
   local tree = workspace.index:outline(doc.path) or outline.of(doc.text, doc.path)
   local out: {lsp.DocumentSymbol} = json.array()
   for _, s in ipairs(tree) do out[#out + 1] = document_symbol(s) end
   return out
end

-- True when the characters of `needle` (lowercase) occur in `name` in order,
-- ignoring case: `pup` finds `playerUpdate`. Looser than the IDE's matcher on
-- purpose; the IDE matches what comes back again and ranks it, so this only
-- has to keep every name it would show.
local function matches(name: string, needle: string): boolean
   local lower, at = name:lower(), 1
   for k = 1, #needle do
      at = lower:find(needle:sub(k, k), at, true)
      if not at then return false end
      at = at + 1
   end
   return true
end

-- The declarations of every workspace file whose name matches `query`; enum
-- values (string literals) are left out. An empty query matches all. No cap:
-- the order here is the text's, so a cut could drop the IDE's best match.
function symbols.workspace(workspace: Workspace, query: string): {lsp.SymbolInformation}
   -- Letters and digits only: `*` and spaces are the IDE's pattern syntax,
   -- and its matcher may skip separators (`_`, `.`).
   local needle = query:lower():gsub("[^%w]", "")
   local out: {lsp.SymbolInformation} = json.array()
   for _, path in ipairs(workspace.index:files()) do
      local doc = workspace:document_at(path)
      local target = doc and doc.uri or uri.from_path(path)

      -- `container`: the enclosing symbols, `Player.Stats` for the fields of
      -- Player's nested Stats.
      local function add(list: {outline.Symbol}, container: string)
         for _, s in ipairs(list) do
            if s.kind ~= "enum_value" and matches(s.name, needle) then
               out[#out + 1] = {
                  name = s.name,
                  kind = KIND[s.kind],
                  location = { uri = target, range = range(s.y, s.x, s.y, s.x + #s.name) },
                  containerName = s.container or container,
               }
            end
            -- The table a function is declared on replaces what encloses it.
            add(s.children, s.container and qualified(s) or container and container .. "." .. s.name or s.name)
         end
      end

      add(workspace.index:outline(path) or {}, nil)
   end
   return out
end

return symbols
