-- Formatting without moving code between lines. Each line's indentation
-- follows the block and bracket structure, and spacing is normalized between
-- two tokens on a line:
--   "a+b", "x=1"       -> "a + b", "x = 1"  (binary operators and `=`)
--   "f( a ,b )"        -> "f(a, b)"
--   "x :integer"       -> "x: integer"      (type annotations)
--   "a : m()", "{K : V}" -> "a:m()", "{K:V}"
--   "{a=1}", "{ }"     -> "{ a = 1 }", "{}" (tables)
--   "{ number }"       -> "{number}"        (table types)
--   "f (x)", "f { 1 }" -> "f(x)", "f{1}"    (a call's braces stand in for parentheses)
-- Where a rule asks for one space, excess spaces collapse to one.
-- Trailing whitespace goes. Everything else stays as written: line breaks,
-- the gap before or after a comment (alignment of trailing comments), long
-- strings and block comments, unary operators, `f<T>`, `<const>`, `[ ]`.

local tl = require("tl")
local lsp = require("lsp")
local syntax = require("syntax")

local record format
end

-- A token or a comment, in text order.
local record Item
   y: integer
   x: integer
   -- Line of its last character, and the column just past that character.
   last_y: integer
   end_x: integer
   -- Index into the tokens; nil for a comment.
   token: integer
end

local function new_item(y: integer, x: integer, text: string, token: integer): Item
   local it: Item = { y = y, x = x, last_y = y, end_x = x + #text, token = token }
   local last_newline: integer
   local newline = text:find("\n", 1, true)
   while newline do
      it.last_y = it.last_y + 1
      last_newline = newline
      newline = text:find("\n", newline + 1, true)
   end
   if last_newline then it.end_x = #text - last_newline + 1 end
   return it
end

local function items_of(tokens: {tl.Token}): {Item}
   local items: {Item} = {}
   for i, tk in ipairs(tokens) do
      for _, c in ipairs(tk.comments or {}) do table.insert(items, new_item(c.y, c.x, c.text, nil)) end
      if tk.kind ~= "$EOF$" then table.insert(items, new_item(tk.y, tk.x, tk.tk, i)) end
   end
   return items
end

-- What a `{` opens.
local enum Brace
   "table"
   "type"
   "call"
end

-- Padding inside non-empty braces on one line.
local BRACE_PADDING: {Brace:string} = { table = " ", type = "", call = "" }

-- What only the parse tree tells about tokens.
local record Shape
   -- `-` in "a - b", not in "-b"; `<` in "a < b", not in "f<T>" or "<const>".
   binary: {integer:boolean}
   -- Openers of `end` blocks the lexer can't tell apart: `function` (a
   -- function type has no body), `record`, `enum`, `interface` (also plain
   -- names), `macroexp`. True for a block holding statements, false for a
   -- type body.
   opens: {integer:boolean}
   statement_start: {integer:boolean}
   -- `:` of a method or a map type; a type annotation's is absent.
   tight_colons: {integer:boolean}
   braces: {integer:Brace}
   -- `(` or `{` taking a call's arguments, `(` of a parameter list.
   argument_opens: {integer:boolean}
   -- Index of the opening bracket, by its closing one's.
   openers: {integer:integer}
end

local TYPE_BLOCKS: {string:boolean} = { record = true, enum = true, interface = true }
-- Keyed by token kind, which for a bracket is its text.
local BRACKETS: {string:string} = { ["("] = ")", ["{"] = "}", ["["] = "]" }
local CLOSING_BRACKETS: {string:boolean} = { [")"] = true, ["}"] = true, ["]"] = true }

local function shape_of(tokens: {tl.Token}, ast: syntax.Node): Shape
   local at = syntax.index(tokens)
   local shape: Shape = {
      binary = {}, opens = {}, statement_start = {}, tight_colons = {}, braces = {}, argument_opens = {}, openers = {},
   }
   local function token_at(y: integer, x: integer): integer
      return at[y] and at[y][x]
   end
   local function_types: {integer:boolean} = {}
   local seen: {any:boolean} = {}
   local function visit(node: syntax.Node)
      seen[node] = true
      local kind, typename, op = node.kind, node.typename, node.op
      if typename == "function" then
         local i = token_at(node.y, node.x)
         if i then
            function_types[i] = true
            local params = i + 1
            if tokens[params].tk == "<" then
               repeat params = params + 1 until tokens[params].tk == ">" or tokens[params].kind == "$EOF$"
               params = params + 1
            end
            if tokens[params].kind == "(" then shape.argument_opens[params] = true end
         end
      elseif typename == "array" or typename == "tupletable" or typename == "map" then
         -- The bare `table` type is a map too, on its name.
         local brace = token_at(node.y, node.x)
         if brace and tokens[brace].kind == "{" then
            shape.braces[brace] = "type"
            -- The colon is the last one before the value type: "{K:(V)}".
            local i = typename == "map" and token_at(node.values.y, node.values.x)
            if i then
               repeat i = i - 1 until i <= brace or tokens[i].tk == ":"
               if i > brace then shape.tight_colons[i] = true end
            end
         end
      elseif TYPE_BLOCKS[typename] then
         -- On the declaration's first token: `local` in "local record R".
         local i = token_at(node.y, node.x)
         while i and tokens[i].y == node.y and tokens[i].tk ~= typename do i = i + 1 end
         if i and tokens[i].y == node.y then shape.opens[i] = false end
      elseif kind == "op" and op and op.arity == 2 then
         local i = token_at(op.y, op.x)
         if not i then
            -- A node of tl's own, in no text.
         elseif op.op == "@funcall" then
            local kind_at = tokens[i].kind
            if kind_at == "(" or kind_at == "{" then shape.argument_opens[i] = true end
            if kind_at == "{" then shape.braces[i] = "call" end
         elseif op.op == ":" then
            shape.tight_colons[i] = true
         elseif op.op ~= "." and op.op:sub(1, 1) ~= "@" then
            -- "a.b" is binary in the tree too, but never spaced.
            shape.binary[i] = true
         end
      elseif kind == "literal_table" then
         -- A call's argument may have been seen first.
         local i = token_at(node.y, node.x)
         if i then shape.braces[i] = shape.braces[i] or "table" end
      elseif kind == "argument_list" then
         local i = token_at(node.y, node.x)
         if i and tokens[i].kind == "(" then shape.argument_opens[i] = true end
      elseif kind == "record_function" and node.is_method and node.name then
         local i = token_at(node.name.y, node.name.x)
         if i and i > 1 and tokens[i - 1].tk == ":" then shape.tight_colons[i - 1] = true end
      elseif kind == "statements" then
         for _, stmt in ipairs(node) do shape.statement_start[syntax.first_token(tokens, at, stmt)] = true end
      elseif kind == "local_macroexp" then
         -- On its name, after the keyword.
         local i = token_at(node.y, node.x)
         if i and i > 1 and tokens[i - 1].tk == "macroexp" then shape.opens[i - 1] = true end
      elseif kind == "macroexp" and node.exp then
         -- The body is one `return`, kept as its expression alone.
         local i = syntax.first_token(tokens, at, node.exp) - 1
         if tokens[i].tk == "return" then shape.statement_start[i] = true end
      end
      for key, v in pairs(node as {any:any}) do
         -- A macroexp's body runs nowhere, but is laid out like any other.
         local walked = key == "macrodef" or not syntax.SKIP_FIELDS[key as string]
         if v is {any:any} and not seen[v] and walked then visit(v as syntax.Node) end
      end
   end
   visit(ast)
   local open_brackets: {integer} = {}
   for i, tk in ipairs(tokens) do
      if tk.kind == "keyword" and tk.tk == "function" and not function_types[i] then shape.opens[i] = true end
      if BRACKETS[tk.kind as string] then
         table.insert(open_brackets, i)
      elseif CLOSING_BRACKETS[tk.kind as string] then
         shape.openers[i] = table.remove(open_brackets)
      end
   end
   return shape
end

-- An open block or bracket.
local record Open
   closer: string
   -- Holds statements: a function or control block, not a type body or bracket.
   code: boolean
   -- Indent level of the line it opened on.
   base: integer
end

local CODE_OPENERS: {string:string} = { ["do"] = "end", ["then"] = "end", ["else"] = "end", ["repeat"] = "until" }
local CLOSERS: {string:string} = {
   ["end"] = "end", ["until"] = "until", ["else"] = "end", ["elseif"] = "end",
   [")"] = ")", ["}"] = "}", ["]"] = "]",
}

-- Keywords have kind "keyword", brackets their own text as kind.
local function is_syntax(tk: tl.Token): boolean
   return tk.kind == "keyword" or tk.kind as string == tk.tk
end

local function closer_of(tk: tl.Token): string
   return is_syntax(tk) and CLOSERS[tk.tk] or nil
end

local function opener_of(tokens: {tl.Token}, i: integer, shape: Shape): string, boolean
   local tk = tokens[i]
   if is_syntax(tk) and BRACKETS[tk.tk] then return BRACKETS[tk.tk], false end
   if tk.kind == "keyword" and CODE_OPENERS[tk.tk] then return CODE_OPENERS[tk.tk], true end
   local code = shape.opens[i]
   if code ~= nil then return "end", code end
   return nil, nil
end

-- Closers starting the line at token i: "end)" closes two blocks. `else`
-- and `elseif` end the run, since they open again.
local function leading_closers(tokens: {tl.Token}, i: integer): integer
   local count, y = 0, tokens[i].y
   while tokens[i].y == y and closer_of(tokens[i]) do
      count = count + 1
      if tokens[i].tk == "else" or tokens[i].tk == "elseif" then break end
      i = i + 1
   end
   return count
end

-- A line continuing an expression begun on an earlier line:
-- "local s = a\n      .. b" in a block, "{ x = a\n      .. b }" in brackets. A
-- line opening with `then` or `do` belongs to its `if`, `while` or `for`.
-- Type bodies separate fields by line breaks alone, so they never continue.
local function continues(tokens: {tl.Token}, i: integer, shape: Shape, top: Open): boolean
   local tk = tokens[i]
   if tk.kind == "hashbang" or (tk.kind == "keyword" and (tk.tk == "then" or tk.tk == "do")) then return false end
   if not top or top.code then return not shape.statement_start[i] end
   if top.closer == "end" then return false end
   local before = tokens[i - 1]
   return not (before.kind == "," or before.kind == ";" or BRACKETS[before.kind as string] ~= nil)
end

-- Two, so a wrapped condition stands apart from the body below it:
-- "if a\n      and b then\n   c()".
local CONTINUATION_LEVELS = 2

-- Indent level of each line starting with a token or comment; none for lines
-- inside a long string or comment. Nil when blocks don't balance.
local function levels_of(tokens: {tl.Token}, items: {Item}, shape: Shape): {integer:integer}
   local levels: {integer:integer} = {}
   local stack: {Open} = {}
   local level = 0
   -- Level of the statement the current line continues, if it does.
   local statement_level: integer
   local prev_last_y = 0
   for _, it in ipairs(items) do
      if it.y > prev_last_y then
         local top = stack[#stack]
         level = top and top.base + 1 or 0
         statement_level = nil
         if it.token then
            local closing = leading_closers(tokens, it.token)
            if closing > #stack then return nil end
            if closing > 0 then
               level = stack[#stack - closing + 1].base
            elseif continues(tokens, it.token, shape, top) then
               statement_level = level
               level = level + CONTINUATION_LEVELS
            end
         end
         levels[it.y] = level
      end
      prev_last_y = it.last_y
      if it.token then
         local tk = tokens[it.token]
         local closer = closer_of(tk)
         if closer then
            local open = table.remove(stack)
            if not open or open.closer ~= closer then return nil end
         end
         local expected, code = opener_of(tokens, it.token, shape)
         if expected then
            -- "if a\n   and b then": the body indents from the `if`.
            local heads_statement = tk.kind == "keyword" and (tk.tk == "then" or tk.tk == "do")
            local base = heads_statement and statement_level or level
            table.insert(stack, { closer = expected, code = code, base = base })
         end
      end
   end
   if #stack > 0 then return nil end
   return levels
end

-- The space between two tokens on one line; nil keeps it.
local function gap(tokens: {tl.Token}, i: integer, j: integer, shape: Shape): string
   local a, b = tokens[i], tokens[j]
   if shape.argument_opens[j] then return "" end
   if a.kind == "{" and b.kind == "}" then return "" end
   if a.kind == "{" then return BRACE_PADDING[shape.braces[i]] end
   if b.kind == "}" then return BRACE_PADDING[shape.braces[shape.openers[j]]] end
   if shape.tight_colons[i] or shape.tight_colons[j] then return "" end
   if b.kind == ":" then return "" end
   if a.kind == ":" then return " " end
   if b.kind == "," then return "" end
   if a.kind == "," then return " " end
   if a.kind == "(" or b.kind == ")" then return "" end
   if shape.binary[i] or shape.binary[j] or (a.kind == "op" and a.tk == "=") or (b.kind == "op" and b.tk == "=") then
      return " "
   end
   return nil
end

-- Line contents without terminators, and the terminators ("\n", "\r\n", ""
-- for the last line).
local function split_lines(text: string): {string}, {string}
   local lines, terminators: {string}, {string} = {}, {}
   local pos = 1
   while true do
      local newline = text:find("\n", pos, true)
      if not newline then
         table.insert(lines, text:sub(pos))
         table.insert(terminators, "")
         return lines, terminators
      end
      local line, terminator = text:sub(pos, newline - 1), "\n"
      if line:sub(-1) == "\r" then line, terminator = line:sub(1, -2), "\r\n" end
      table.insert(lines, line)
      table.insert(terminators, terminator)
      pos = newline + 1
   end
end

local function lex(text: string, path: string): {tl.Token}
   -- tl.lex drops a comment on the last line when no newline follows it.
   local tokens, errs = tl.lex(text:sub(-1) == "\n" and text or text .. "\n", path)
   if #errs > 0 then return nil end
   return tokens
end

local function same_tokens(a: {tl.Token}, b: {tl.Token}): boolean
   if #a ~= #b then return false end
   for i = 1, #a do
      if a[i].tk ~= b[i].tk or a[i].kind ~= b[i].kind then return false end
      local ca, cb = a[i].comments or {}, b[i].comments or {}
      if #ca ~= #cb then return false end
      for k = 1, #ca do
         if ca[k].text ~= cb[k].text then return false end
      end
   end
   return true
end

-- A replacement within one line: bytes [from, to) become `text`.
local record Splice
   from: integer
   to: integer
   text: string
end

local function apply(line: string, splices: {Splice}): string
   local out: {string} = {}
   local pos = 1
   for _, s in ipairs(splices) do
      table.insert(out, line:sub(pos, s.from - 1))
      table.insert(out, s.text)
      pos = s.to
   end
   table.insert(out, line:sub(pos))
   return table.concat(out)
end

-- `text` formatted with `indent` per level ("   ", "\t"), or nil when it
-- doesn't parse. `.lua` paths parse as Lua.
function format.text(text: string, path: string, indent: string): string
   local tokens = lex(text, path)
   if not tokens then return nil end
   local errs: {tl.Error} = {}
   local is_lua = path:lower():sub(-4) == ".lua"
   -- The parser inserts a `;` of its own before a line opening with `(`;
   -- that token is in no text.
   local parsed: {tl.Token} = {}
   for i, tk in ipairs(tokens) do parsed[i] = tk end
   local ast = tl.parse_program(parsed, errs, path, is_lua and "lua" or "tl")
   if #errs > 0 or not ast then return nil end
   local ok, result = pcall(shape_of, tokens, ast as syntax.Node)
   if not ok then return nil end
   local shape = result as Shape

   local items = items_of(tokens)
   local levels = levels_of(tokens, items, shape)
   if not levels then return nil end

   local lines, terminators = split_lines(text)
   local splices: {integer:{Splice}} = {}
   -- Rejects a splice over anything but blanks: a sign that the items missed text.
   local function splice(y: integer, from: integer, to: integer, new_text: string): boolean
      if not lines[y]:sub(from, to - 1):match("^[ \t]*$") then return false end
      splices[y] = splices[y] or {}
      table.insert(splices[y], { from = from, to = to, text = new_text })
      return true
   end

   -- Lines ending inside a long string or comment, and where each line's last
   -- item ends.
   local open_past: {integer:boolean} = {}
   local line_end: {integer:integer} = {}
   local prev: Item
   for _, it in ipairs(items) do
      local level = levels[it.y]
      if level and (not prev or it.y > prev.last_y) then
         if not splice(it.y, 1, it.x, indent:rep(level)) then return nil end
      elseif prev and prev.token and it.token and it.y == prev.last_y then
         local new_gap = gap(tokens, prev.token, it.token, shape)
         if new_gap and not splice(it.y, prev.end_x, it.x, new_gap) then return nil end
      end
      for y = it.y, it.last_y - 1 do open_past[y] = true end
      line_end[it.last_y] = it.end_x
      prev = it
   end
   for y, line in ipairs(lines) do
      local blank_from = line:find("[ \t]+$")
      if blank_from and not open_past[y] and blank_from >= (line_end[y] or 1) then
         splices[y] = splices[y] or {}
         table.insert(splices[y], { from = blank_from, to = #line + 1, text = "" })
      end
   end

   local out: {string} = {}
   for y, line in ipairs(lines) do
      out[y] = (splices[y] and apply(line, splices[y]) or line) .. terminators[y]
   end
   local formatted = table.concat(out)
   local relexed = lex(formatted, path)
   if not relexed or not same_tokens(tokens, relexed) then return nil end
   return formatted
end

-- LSP columns count UTF-16 units: one per character, two past U+FFFF
-- (four UTF-8 bytes).
local function utf16_length(s: string): integer
   local n = 0
   for i = 1, #s do
      local b = s:byte(i)
      if b < 0x80 or b >= 0xC0 then n = n + 1 end
      if b >= 0xF0 then n = n + 1 end
   end
   return n
end

-- Edits turning `old` into `new`, which has the same lines (format.text
-- never adds or removes one); only lines first..last (1-based) when given.
-- One edit per changed line, spanning the changed part only, so carets and
-- markers elsewhere on the line stay put.
function format.edits(old: string, new: string, first?: integer, last?: integer): {lsp.TextEdit}
   local old_lines = split_lines(old)
   local new_lines = split_lines(new)
   local edits: {lsp.TextEdit} = {}
   for y = first or 1, math.min(last or #old_lines, #old_lines) do
      local a, b = old_lines[y], new_lines[y]
      if a ~= b then
         -- Changes are blanks inserted or removed, so the first and last
         -- differing bytes are ASCII on one side, and both cuts fall on
         -- character boundaries.
         local prefix = 0
         while prefix < #a and prefix < #b and a:byte(prefix + 1) == b:byte(prefix + 1) do prefix = prefix + 1 end
         local suffix = 0
         while suffix < #a - prefix and suffix < #b - prefix and a:byte(#a - suffix) == b:byte(#b - suffix) do
            suffix = suffix + 1
         end
         table.insert(edits, {
            range = {
               start = { line = y - 1, character = utf16_length(a:sub(1, prefix)) },
               ["end"] = { line = y - 1, character = utf16_length(a:sub(1, #a - suffix)) },
            },
            newText = b:sub(prefix + 1, #b - suffix),
         })
      end
   end
   return edits
end

return format
