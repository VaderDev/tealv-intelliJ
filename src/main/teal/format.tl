-- Formatting without moving code between lines. Each line's indentation
-- follows the block and bracket structure, and spacing is normalized between
-- two tokens on a line:
--   "a+b", "x=1"       -> "a + b", "x = 1"  (binary operators and `=`, `|` of a union type)
--   "- a", "# t"       -> "-a", "#t"        (unary operators; "- -a" stays)
--   "function   f"     -> "function f"      (between two words, `f "x"` too)
--   "f( a ,b )"        -> "f(a, b)"
--   "a ;b"             -> "a; b"
--   "a . b"            -> "a.b"
--   "a ?: T"           -> "a?: T"
--   "x :integer"       -> "x: integer"      (type annotations)
--   "a : m()", "{K : V}" -> "a:m()", "{K:V}"
--   "{a=1}", "{ }"     -> "{ a = 1 }", "{}" (tables)
--   "{ number }"       -> "{number}"        (table types)
--   "f (x)", "f { 1 }" -> "f(x)", "f{1}"    (a call's braces stand in for parentheses)
--   "t [ k ]"          -> "t[k]"            (indexing; a table key "{ [k] = v }" keeps its outer spaces)
-- Where a rule asks for one space, excess spaces collapse to one.
-- Trailing whitespace goes. Everything else stays as written: line breaks,
-- the gap before or after a comment (alignment of trailing comments), long
-- strings and block comments, `f<T>`, `<const>`.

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
   -- Operand count of an operator token: `-` is 2 in "a - b", 1 in "-b";
   -- `|` of a union type is 2 too. Absent for `<` in "f<T>" or "<const>".
   arity: {integer:integer}
   -- Openers of `end` blocks the lexer can't tell apart: `function` (a
   -- function type has no body), `record`, `enum`, `interface` (also plain
   -- names), `macroexp`. True for a block holding statements, false for a
   -- type body.
   opens: {integer:boolean}
   statement_start: {integer:boolean}
   -- `:` of a method or a map type; a type annotation's is absent.
   tight_colons: {integer:boolean}
   braces: {integer:Brace}
   -- Brackets with no space before them: `(` or `{` taking a call's
   -- arguments, `(` of a parameter list, `[` of an index.
   tight_opens: {integer:boolean}
   -- Index of the opening bracket, by its closing one's.
   openers: {integer:integer}
end

local TYPE_BLOCKS: {string:boolean} = { record = true, enum = true, interface = true }
-- Keyed by token kind, which for a bracket is its text.
local BRACKETS: {string:string} = { ["("] = ")", ["{"] = "}", ["["] = "]" }
local CLOSING_BRACKETS: {string:boolean} = { [")"] = true, ["}"] = true, ["]"] = true }

local function shape_of(tokens: {tl.Token}, ast: syntax.Node): Shape
   local at = syntax.index(tokens)
   local first_token = syntax.first_tokens(tokens, at)
   local shape: Shape = {
      arity = {}, opens = {}, statement_start = {}, tight_colons = {}, braces = {}, tight_opens = {}, openers = {},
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
            if tokens[params].kind == "(" then shape.tight_opens[params] = true end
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
      elseif typename == "union" then
         -- Members are base types, never parenthesized: `|` sits right before each.
         for k = 2, #node.types do
            local i = token_at(node.types[k].y, node.types[k].x)
            if i and tokens[i - 1].tk == "|" then shape.arity[i - 1] = 2 end
         end
      elseif TYPE_BLOCKS[typename] then
         -- On the declaration's first token: `local` in "local record R".
         local i = token_at(node.y, node.x)
         while i and tokens[i].y == node.y and tokens[i].tk ~= typename do i = i + 1 end
         if i and tokens[i].y == node.y then shape.opens[i] = false end
      elseif kind == "op" and op and op.arity == 1 then
         local i = token_at(op.y, op.x)
         if i then shape.arity[i] = 1 end
      elseif kind == "op" and op and op.arity == 2 then
         local i = token_at(op.y, op.x)
         if not i then
            -- A node of tl's own, in no text.
         elseif op.op == "@funcall" then
            local kind_at = tokens[i].kind
            if kind_at == "(" or kind_at == "{" then shape.tight_opens[i] = true end
            if kind_at == "{" then shape.braces[i] = "call" end
         elseif op.op == "@index" then
            shape.tight_opens[i] = true
         elseif op.op == ":" then
            shape.tight_colons[i] = true
         elseif op.op ~= "." and op.op:sub(1, 1) ~= "@" then
            -- "a.b" is binary in the tree too, but never spaced.
            shape.arity[i] = 2
         end
      elseif kind == "literal_table" then
         -- A call's argument may have been seen first.
         local i = token_at(node.y, node.x)
         if i then shape.braces[i] = shape.braces[i] or "table" end
      elseif kind == "argument_list" then
         local i = token_at(node.y, node.x)
         if i and tokens[i].kind == "(" then shape.tight_opens[i] = true end
      elseif kind == "record_function" and node.is_method and node.name then
         local i = token_at(node.name.y, node.name.x)
         if i and i > 1 and tokens[i - 1].tk == ":" then shape.tight_colons[i - 1] = true end
      elseif kind == "statements" then
         for _, stmt in ipairs(node) do shape.statement_start[first_token(stmt)] = true end
      elseif kind == "local_macroexp" then
         -- On its name, after the keyword.
         local i = token_at(node.y, node.x)
         if i and i > 1 and tokens[i - 1].tk == "macroexp" then shape.opens[i - 1] = true end
      elseif kind == "macroexp" and node.exp then
         -- The body is one `return`, kept as its expression alone.
         local i = first_token(node.exp) - 1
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

-- The shape of the tree tl recovered past errors; nil when it has none.
local function recovered_shape(tokens: {tl.Token}, path: string): Shape
   local ast = syntax.parse(tokens, path)
   if not ast then return nil end
   local ok, result = pcall(shape_of, tokens, ast)
   return ok and result as Shape or nil
end

-- An open block or bracket.
local record Open
   closer: string
   -- Index of the token that opened it: `then`, `function`, `(`...
   token: integer
   -- Holds statements: a function or control block, not a type body or bracket.
   code: boolean
   -- Indent level of the line it opened on.
   base: integer
   -- Lines inside all at +2, none continuing further: `(` and `[` wherever
   -- they open ("f(\n      a)"), `{` with code after it on its line
   -- ("f({ a,\n      b })").
   wrapping: boolean
   -- Indent level of the lines inside it.
   inner: integer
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

local function is_keyword(tk: tl.Token, set: {string:boolean}): boolean
   return tk.kind == "keyword" and set[tk.tk]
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

local function heads_statement(tk: tl.Token): boolean
   return tk.kind == "keyword" and (tk.tk == "then" or tk.tk == "do")
end

-- Inside brackets, a line continues unless it follows the bracket, `,` or
-- `;`. Type bodies separate fields by line breaks alone, so they never
-- continue; a wrapping bracket's lines continue all alike, at its inner level.
local function continues_in(top: Open, before: tl.Token): boolean
   if top.closer == "end" or top.wrapping then return false end
   return not (before.kind == "," or before.kind == ";" or BRACKETS[before.kind as string] ~= nil)
end

local OPERATOR_KEYWORDS: {string:boolean} = { ["and"] = true, ["or"] = true, ["not"] = true }

-- No expression ends with `tk`: "a ..", "if a and", "local a,".
local function ends_nothing(tk: tl.Token): boolean
   local kind = tk.kind as string
   return kind == "op" or kind == "." or kind == ":" or kind == "," or is_keyword(tk, OPERATOR_KEYWORDS)
end

-- No statement starts with `tk`: "      .. b", "      :m()", "      { 1 }".
local function starts_nothing(tk: tl.Token): boolean
   local kind = tk.kind as string
   return ends_nothing(tk) or kind == "string" or kind == "number" or kind == "integer" or kind == "{" or kind == "["
end

-- A line continuing an expression begun on an earlier line:
-- "local s = a\n      .. b" in a block, "{\n   x = a\n         .. b }" in
-- brackets. A line opening with `then` or `do` belongs to its `if`, `while`
-- or `for`. In a block the tree decides, and the tokens around the break
-- must agree: a tree recovered past an error lacks the broken statement
-- ("add[" while typing), whose first line would otherwise continue.
local function continues(tokens: {tl.Token}, i: integer, shape: Shape, top: Open): boolean
   local tk = tokens[i]
   if tk.kind == "hashbang" or heads_statement(tk) then return false end
   if not top or top.code then
      return not shape.statement_start[i] and i > 1 and (ends_nothing(tokens[i - 1]) or starts_nothing(tk))
   end
   return continues_in(top, tokens[i - 1])
end

-- A line with no token yet continues after `last` when nothing could end
-- there in a block: "local s = a ..", "if a and", "local a,". No statement
-- start to go by, unlike `continues`.
local function continues_after(last: tl.Token, top: Open): boolean
   if top and not top.code then return continues_in(top, last) end
   return ends_nothing(last)
end

-- Two, so a wrapped condition stands apart from the body below it:
-- "if a\n      and b then\n   c()".
local CONTINUATION_LEVELS = 2

-- Indent level of each line starting with a token or comment; none for lines
-- inside a long string or comment. Also the blocks still open at the end.
-- Nil when a closer meets no opener or another kind's.
local function levels_of(tokens: {tl.Token}, items: {Item}, shape: Shape): {integer:integer}, {Open}
   local levels: {integer:integer} = {}
   local stack: {Open} = {}
   local level = 0
   local prev_last_y = 0
   for _, it in ipairs(items) do
      if it.y > prev_last_y then
         local top = stack[#stack]
         level = top and top.inner or 0
         if it.token then
            local closing = leading_closers(tokens, it.token)
            if closing > #stack then return nil end
            if closing > 0 then
               level = stack[#stack - closing + 1].base
            elseif continues(tokens, it.token, shape, top) then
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
            local base = level
            if heads_statement(tk) then
               -- On a wrapped line, the body still indents from the statement:
               -- "if a\n      and b then\n   c()". Lower when the statement
               -- itself opened mid-line: "pcall(function() if a then".
               local top = stack[#stack]
               base = math.min(level, top and top.inner or 0)
            end
            local next_tk = tokens[it.token + 1]
            local hanging = next_tk.kind ~= "$EOF$" and next_tk.y == tk.y
            -- Arguments and indices continue an expression; a table's fields
            -- stand one level in, like a block's statements.
            local wrapping = expected == ")" or expected == "]" or (expected == "}" and hanging)
            local inner = base + (wrapping and CONTINUATION_LEVELS or 1)
            table.insert(stack, {
               closer = expected, token = it.token, code = code, base = base, wrapping = wrapping, inner = inner,
            })
         end
      end
   end
   return levels, stack
end

-- Control structures, one space on both sides: "for k in(t)do" -> "for k in (t) do",
-- "if(a)then" -> "if (a) then". Not `end` or `function`: "end)", "function(x)".
local SPACED_KEYWORDS: {string:boolean} = {
   ["if"] = true, ["then"] = true, ["elseif"] = true, ["else"] = true, ["while"] = true, ["for"] = true,
   ["in"] = true, ["do"] = true, ["repeat"] = true, ["until"] = true,
}
-- One space after: "return(x)" -> "return (x)", "not(a)" -> "not (a)".
local LEADING_KEYWORDS: {string:boolean} = { ["local"] = true, ["return"] = true, ["not"] = true }
-- Token kinds that would merge or read oddly without a space between two of
-- them: "function   f" -> "function f", "f'x'" -> "f 'x'".
local WORD_KINDS: {string:boolean} = {
   identifier = true, keyword = true, integer = true, number = true, string = true, ["..."] = true,
}

-- The space between two tokens on one line; nil keeps it.
local function gap(tokens: {tl.Token}, i: integer, j: integer, shape: Shape): string
   local a, b = tokens[i], tokens[j]
   if is_keyword(a, SPACED_KEYWORDS) or is_keyword(b, SPACED_KEYWORDS) then return " " end
   if is_keyword(a, LEADING_KEYWORDS) then return " " end
   -- Statements sharing a line: "f()   return x" -> "f() return x".
   if shape.statement_start[j] then return " " end
   if WORD_KINDS[a.kind as string] and WORD_KINDS[b.kind as string] then return " " end
   if shape.tight_opens[j] then return "" end
   if shape.arity[i] == 1 then
      -- "- -x" keeps its space: "--x" opens a comment.
      return (a.tk == "-" and b.tk:sub(1, 1) == "-") and " " or ""
   end
   if a.kind == "." or b.kind == "." then return "" end
   if a.kind == "{" and b.kind == "}" then return "" end
   if a.kind == "{" then return BRACE_PADDING[shape.braces[i]] end
   if b.kind == "}" then return BRACE_PADDING[shape.braces[shape.openers[j]]] end
   if shape.tight_colons[i] or shape.tight_colons[j] then return "" end
   if b.kind == ":" or b.kind == "?" then return "" end
   if a.kind == ":" then return " " end
   if b.kind == "," or b.kind == ";" then return "" end
   if a.kind == "," or a.kind == ";" then return " " end
   if a.kind == "(" or b.kind == ")" then return "" end
   -- "[ [[s]] ]" stays: "[[[s]]" would open a long string.
   if a.kind == "[" then return b.tk:sub(1, 1) ~= "[" and "" or nil end
   if b.kind == "]" then return "" end
   if shape.arity[i] == 2 or shape.arity[j] == 2 or (a.kind == "op" and a.tk == "=") or (b.kind == "op" and b.tk == "=") then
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

-- `text` formatted, or nil when it doesn't parse.
local function format_complete(text: string, path: string, indent: string): string
   local tokens = lex(text, path)
   if not tokens then return nil end
   local ast, errs = syntax.parse(tokens, path)
   if #errs > 0 or not ast then return nil end
   local ok, result = pcall(shape_of, tokens, ast)
   if not ok then return nil end
   local shape = result as Shape

   local items = items_of(tokens)
   local levels, open = levels_of(tokens, items, shape)
   if not levels or #open > 0 then return nil end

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

-- Block and bracket depth before each line's first token, and at the end.
-- Taken from a tree tl recovered past errors, so off near them.
local function depths_of(tokens: {tl.Token}, shape: Shape): {integer:integer}, integer
   local depths: {integer:integer} = {}
   local depth = 0
   for i, tk in ipairs(tokens) do
      if tk.kind == "$EOF$" then break end
      if not depths[tk.y] then depths[tk.y] = depth end
      if closer_of(tk) then depth = math.max(depth - 1, 0) end
      if opener_of(tokens, i, shape) then depth = depth + 1 end
   end
   return depths, depth
end

local STATEMENT_KEYWORDS: {string:boolean} = {
   ["local"] = true, ["function"] = true, ["return"] = true, ["if"] = true, ["for"] = true, ["while"] = true,
   ["repeat"] = true, ["do"] = true, ["goto"] = true, ["break"] = true,
}

-- Column 1 holds top-level statements only, in formatted code.
local function starts_top_level(tk: tl.Token): boolean
   return tk.x == 1 and (tk.kind == "identifier" or tk.kind == "::" or is_keyword(tk, STATEMENT_KEYWORDS))
end

-- A text that doesn't parse, formatted per top-level statement: one that
-- parses on its own is formatted, the others stay as written. A missing
-- `end` or bracket costs its statement only, not the rest of the file.
-- Each piece starts in column 1, so its first line never moves; one inside
-- a broken statement formats from there.
local function format_pieces(text: string, path: string, indent: string): string
   local lines, terminators = split_lines(text)
   -- Lex errors are fine here: only positions count.
   local tokens = tl.lex(text, path)
   local depths: {integer:integer} = {}
   local final_depth = 0
   local shape = recovered_shape(tokens, path)
   if shape then depths, final_depth = depths_of(tokens, shape) end

   local starts: {integer} = { 1 }
   for _, tk in ipairs(tokens) do
      if tk.y > 1 and starts_top_level(tk) then table.insert(starts, tk.y) end
   end
   local after_last = #lines + 1
   table.insert(starts, after_last)
   depths[after_last] = final_depth
   local function depth_at(y: integer): integer
      return depths[y] or 0
   end

   local function piece(from: integer, to: integer): string
      local parts: {string} = {}
      for y = from, to - 1 do table.insert(parts, lines[y] .. terminators[y]) end
      return table.concat(parts)
   end
   local out: {string} = {}
   local k = 1
   while k < #starts do
      local from, depth = starts[k], depth_at(starts[k])
      -- The statement ends where the depth comes back down to its own.
      local j = k + 1
      while j < #starts and depth_at(starts[j]) > depth do j = j + 1 end
      local formatted: string
      if depth_at(starts[j]) == depth then formatted = format_complete(piece(from, starts[j]), path, indent) end
      if formatted then
         table.insert(out, formatted)
         k = j
      else
         table.insert(out, piece(from, starts[k + 1]))
         k = k + 1
      end
   end
   return table.concat(out)
end

-- `text` formatted with `indent` per level ("   ", "\t"). `.lua` paths
-- parse as Lua. A text with syntax errors formats per top-level statement.
function format.text(text: string, path: string, indent: string): string
   return format_complete(text, path, indent) or format_pieces(text, path, indent)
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

-- A line a typed closer may have moved: one starting with a closer, or with
-- a word a closer begins ("end" before it grew into "ending").
local function starts_like_closer(line: string): boolean
   return line:match("^%s*end") ~= nil or line:match("^%s*else") ~= nil or line:match("^%s*until") ~= nil
      or line:match("^%s*[%)%]}]") ~= nil
end

-- Whether `line` up to column `x` (bytes) is closers alone, the last one
-- ending there: "   end", "end)"; not "   en", "endx" or "x = 1 end".
local function closes_at(line: string, x: integer, path: string): boolean
   local closed = false
   for _, tk in ipairs((tl.lex(line, path))) do
      if tk.kind == "$EOF$" or tk.x > x then break end
      if not closer_of(tk) then return false end
      closed = tk.x + #tk.tk - 1 == x
   end
   return closed
end

-- Byte offset of each line's start, lines 1..count at most.
local function line_offsets(text: string, count: integer): {integer}
   local offsets: {integer} = { 1 }
   while #offsets < count do
      local newline = text:find("\n", offsets[#offsets], true)
      if not newline then break end
      table.insert(offsets, newline + 1)
   end
   return offsets
end

-- Line `y` without its terminator; `offsets` reaches line y + 1 where there is one.
local function line_at(text: string, offsets: {integer}, y: integer): string
   local next_line = offsets[y + 1]
   local line = text:sub(offsets[y], next_line and next_line - 2 or #text)
   return line:sub(-1) == "\r" and line:sub(1, -2) or line
end

-- Where the code for the last typed levels started, and in which text.
-- Typing stays in one document, mostly in one statement, so its start comes
-- up again: still valid while the text up to it is the same, as lexing reads
-- forward only. Spares lexing all the code above it.
local record PieceStart
   path: string
   text: string
   y: integer
   offset: integer
end

local last_start: PieceStart

-- A known statement start above line `from`, else the start of the text.
local function piece_start(text: string, path: string, from: integer): integer, integer
   local s = last_start
   if s and s.path == path and s.y < from then
      -- Its own line too: an edit there may have made it no statement.
      local line_end = s.text:find("\n", s.offset, true)
      if line_end and text:sub(1, line_end) == s.text:sub(1, line_end) then return s.y, s.offset end
   end
   return 1, 1
end

-- Indent levels of lines `from`..`to`, each from the code above it alone,
-- blocks still open: what Reformat Code gives the text once it is finished.
-- The code taken starts at the last top-level statement above `from`, as in
-- format_pieces. A blank line gets the level of a line continuing there;
-- lines inside a long string or comment get none. Also the blocks still open
-- after line `to`, and the tokens the levels index into. Nil when that code
-- has a lex error or a closer without its opener. `offsets` reaches line
-- to + 1 where there is one.
local function typed_levels(text: string, path: string, from: integer, to: integer, offsets: {integer}): {integer:integer}, {Open}, {tl.Token}
   local start_y, start_offset = piece_start(text, path, from)
   local next_line = offsets[to + 1]
   local code = text:sub(start_offset, next_line and next_line - 1 or #text)
   -- Blank lines in place of the code above keep the token positions.
   local tokens, errs = tl.lex(("\n"):rep(start_y - 1) .. code, path)
   local first, last = 1, 0
   for i, tk in ipairs(tokens) do
      if tk.kind == "$EOF$" then break end
      if tk.y < from and starts_top_level(tk) then first = i end
      last = i
   end
   local first_y = math.min(tokens[first].y, from)
   for _, err in ipairs(errs) do
      if err.y >= first_y then return nil end
   end
   -- Not the first token of the text as such: its line may open inside a comment.
   local start = tokens[first]
   if start.y < from and starts_top_level(start) then
      last_start = { path = path, text = text, y = start.y, offset = offsets[start.y] }
   end

   -- The comments after the last token end the code.
   local piece: {tl.Token} = {}
   for i = first, last do table.insert(piece, tokens[i]) end
   table.insert(piece, { y = to + 1, x = 1, tk = "$EOF$", kind = "$EOF$", comments = tokens[last + 1].comments })

   local shape = recovered_shape(piece, path)
   if not shape then return nil end
   local items = items_of(piece)
   local levels, open = levels_of(piece, items, shape)
   if not levels then return nil end
   local last_item = items[#items]
   if not levels[to] and not (last_item and last_item.last_y >= to) then
      local top = open[#open]
      local level = top and top.inner or 0
      local last_token = piece[#piece - 1]
      if last_token and continues_after(last_token, top) then level = level + CONTINUATION_LEVELS end
      levels[to] = level
   end
   return levels, open, piece
end

local function leading_blanks(line: string): string
   return line:match("^[ \t]*")
end

-- Closers that end a `then` block or carry its `if` on.
local THEN_CLOSERS: {string:boolean} = { ["end"] = true, ["else"] = true, ["elseif"] = true }

-- The line Enter adds below the blank new line `y` to close the block whose
-- header ends line y - 1 ("   end", "until"), when that block has no closer
-- yet; nil otherwise. Indentation tells: the first code line below at the
-- block's indent or less closes it only as its closer at exactly that indent.
-- An `end` further left belongs to an enclosing block:
-- "function f()\n   if a then|\nend" gets one.
local function missing_closer(text: string, path: string, y: integer, offsets: {integer}, indent: string,
                              levels: {integer:integer}, open: {Open}, tokens: {tl.Token}): string
   local top = open[#open]
   if not top or (top.closer ~= "end" and top.closer ~= "until") then return nil end
   local opener = tokens[top.token]
   -- tokens[#tokens] is the $EOF$ ending them; "local f = function() return a .." isn't done.
   if opener.y ~= y - 1 or continues_after(tokens[#tokens - 1], top) then return nil end
   -- The block's indent is its header line's, unless that line continues a
   -- statement: "if a\n      and b then".
   local lead = levels[y - 1] == top.base and leading_blanks(line_at(text, offsets, y - 1)) or indent:rep(top.base)
   local closers: {string:boolean} = opener.tk == "then" and THEN_CLOSERS or { [top.closer] = true }
   local below = offsets[y + 1]
   local t, pos = y + 1, below
   while pos <= #text do
      local line_end = text:find("\n", pos, true) or #text + 1
      local line = text:sub(pos, line_end - 1)
      local line_lead = leading_blanks(line)
      if #line_lead <= #lead and line:find("[^ \t\r]", #line_lead + 1) then
         -- Code, unless the line is a comment or inside a long string.
         for _, tk in ipairs((tl.lex(text:sub(below, line_end), path))) do
            if tk.kind == "$EOF$" or tk.y > t - y then break end
            if tk.y == t - y and tk.x == #line_lead + 1 then
               if line_lead == lead and tk.kind == "keyword" and closers[tk.tk] then return nil end
               return lead .. top.closer
            end
         end
      end
      t, pos = t + 1, line_end + 1
   end
   return lead .. top.closer
end

-- Indent of a `---` doc comment line; nil for any other, a "----" rule too.
local function doc_comment_indent(line: string): string
   local indent, after = line:match("^([ \t]*)%-%-%-(.?)")
   if indent and after ~= "-" then return indent end
   return nil
end

-- Edits for a keystroke the editor reports: `ch` typed with the caret then
-- on line `y` (1-based), `character` UTF-16 units in. Enter indents the new
-- line for what is typed at the caret, a bracket closer it carried along
-- following ("f(\n      |)"); below a `---` line, it continues the doc
-- comment instead. A blank new line below a block's header gets the
-- block's missing closer under it, on a line of its own; only where a line
-- follows, since an edit at the caret would move the caret past it (the
-- plugin adds one at the end of the text). Enter also re-indents the line
-- it leaves when that starts like a closer, and the one below a blank new
-- line when that does: "{\n|\n}", braces the plugin split. A closer typed
-- first on its line (`end`, `else`, `until`, a bracket) re-indents that
-- line. Everything else stays as typed.
function format.on_type(text: string, path: string, y: integer, character: integer, ch: string, indent: string): {lsp.TextEdit}
   local offsets = line_offsets(text, y + 2)
   if not offsets[y] then return {} end
   local line = line_at(text, offsets, y)
   -- New leading blanks (or doc comment prefix), by line.
   local leading: {integer:string} = {}
   -- Inserted below line y, closing a block: "end".
   local closer_line: string
   local function indent_to(t: integer, levels: {integer:integer})
      if levels and levels[t] then leading[t] = indent:rep(levels[t]) end
   end

   if ch ~= "\n" then
      -- A closer is ASCII, so `character` counts bytes here.
      if starts_like_closer(line) and closes_at(line, character, path) then
         indent_to(y, (typed_levels(text, path, y, y, offsets)))
      end
   else
      local above = y > 1 and line_at(text, offsets, y - 1) or nil
      local leaves_closer = above and starts_like_closer(above)
      local doc_indent = above and doc_comment_indent(above)
      local at_line_start = line:sub(1, character):match("^[ \t]*$") ~= nil
      local blank = line:match("^[ \t]*$") ~= nil
      if leaves_closer or at_line_start then
         -- Levels of the text cut at the caret: a bracket closer after it
         -- doesn't count, the line is for what is typed before it.
         local cut = text
         if at_line_start and line:sub(character + 1):match("^[%)%]}]") then cut = text:sub(1, offsets[y] + character - 1) end
         local from = (leaves_closer or doc_indent ~= nil) and y - 1 or y
         local levels, open, tokens = typed_levels(cut, path, from, y, cut == text and offsets or line_offsets(cut, y + 1))
         if leaves_closer then indent_to(y - 1, levels) end
         -- A level for the `---` line: it is no line of a long string or comment.
         if at_line_start and doc_indent and levels and levels[y - 1] then
            leading[y] = doc_indent .. "--- "
         elseif at_line_start then
            indent_to(y, levels)
         end
         if blank and levels and offsets[y + 1] then
            closer_line = missing_closer(text, path, y, offsets, indent, levels, open, tokens)
         end
      end
      if not closer_line and offsets[y + 1] and blank and starts_like_closer(line_at(text, offsets, y + 1)) then
         indent_to(y + 1, (typed_levels(text, path, y + 1, y + 1, offsets)))
      end
   end

   local edits: {lsp.TextEdit} = {}
   for t = y - 1, y + 1 do
      local old = leading[t] and leading_blanks(line_at(text, offsets, t))
      if old and leading[t] ~= old then
         table.insert(edits, {
            range = { start = { line = t - 1, character = 0 }, ["end"] = { line = t - 1, character = #old } },
            newText = leading[t],
         })
      end
   end
   if closer_line then
      local below = { line = y, character = 0 }
      table.insert(edits, { range = { start = below, ["end"] = below }, newText = closer_line .. "\n" })
   end
   return edits
end

return format
