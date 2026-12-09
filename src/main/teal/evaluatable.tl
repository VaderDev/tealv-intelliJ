-- What a debugger hover evaluates. LSP4IJ's own pick, the word under the
-- mouse, knows no tokens: over `"north"` it sends the global `north` (nil),
-- over the `1` of `1.5` just `1`. This one picks whole tokens: a literal as
-- written, quotes and long brackets included, or the name chain ending at the
-- name under the mouse (`cart.items` over `items`, `cart` over `cart`).

local tl = require("tl")
local lookup = require("lookup")
local lsp = require("lsp")

local record evaluatable
end

local LITERAL_KINDS: {string:boolean} = { string = true, number = true, integer = true }

local LITERAL_KEYWORDS: {string:boolean} = { ["true"] = true, ["false"] = true, ["nil"] = true }

-- Indices of the first and last token of the expression covering y:x; nil
-- over anything else (an operator, a keyword, a comment, a member of a call
-- result: `f().x`).
local function expression_tokens(tokens: {tl.Token}, y: integer, x: integer): integer, integer
   local i = lookup.token_at(tokens, y, x)
   if not i then return nil end
   local tk = tokens[i]
   if LITERAL_KINDS[tk.kind] or (tk.kind == "keyword" and LITERAL_KEYWORDS[tk.tk]) then return i, i end
   if tk.kind ~= "identifier" then return nil end
   local first = lookup.chain_start(tokens, i)
   if not first then return nil end
   return first, i
end

local function lines_of(text: string): {string}
   local lines: {string} = {}
   for line in (text .. "\n"):gmatch("([^\n]*)\n") do table.insert(lines, line) end
   return lines
end

-- The expression at `position` of `text` (a .tl or .lua file at `path`), or
-- nil where there is none worth evaluating.
function evaluatable.at(text: string, path: string, position: lsp.Position): lsp.EvaluatableExpression
   local lines = lines_of(text)
   local y = position.line + 1
   if not lines[y] then return nil end
   local tokens = tl.lex(text, path)
   local first, last = expression_tokens(tokens, y, lsp.byte_column(lines[y], position.character))
   if not first then return nil end
   local parts: {string} = {}
   for k = first, last do table.insert(parts, tokens[k].tk) end
   local start = tokens[first]
   local end_y, end_x = lookup.token_end(tokens[last])
   return {
      range = {
         start = { line = start.y - 1, character = lsp.utf16_length(lines[start.y]:sub(1, start.x - 1)) },
         ["end"] = { line = end_y - 1, character = lsp.utf16_length(lines[end_y]:sub(1, end_x - 1)) },
      },
      expression = table.concat(parts),
   }
end

return evaluatable
