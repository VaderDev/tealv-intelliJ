-- Document symbols (Structure view, breadcrumbs, File Structure popup) from
-- the project index's outline of a file.

local json = require("json")
local lsp = require("lsp")
local outline = require("outline")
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

return symbols
