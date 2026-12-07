-- Where a breakpoint stops when it sits on a line Lua fires no line event for
-- (rule: debugging ticket 08). emmy_core matches a breakpoint's line exactly,
-- so one on a blank line, an `else` or a block's `end` would never be hit; the
-- debug adapter client asks here and moves it.
--
-- Lines that run come from tl's AST, not from compiled code: a statement's
-- own line, continuation lines holding an operator, call or literal, `elseif`
-- lines, a function's `end` (closure creation, and its fall-through return).
-- Probed on Lua 5.1 to 5.5 and LuaJIT; breakpoints_test.tl holds the rule
-- against each one's `activelines`. Lines
-- inside a table constructor count as not running on purpose: PUC Lua fires
-- them, LuaJIT doesn't, and the server can't know the host's Lua. A type
-- declaration's first line runs only when tl emits code for it (a record used
-- as a value -> `local Cart = {}`), which takes a type check to know.

local tl = require("tl")
local syntax = require("syntax")

local record breakpoints
   -- Where one requested breakpoint goes: `line` where it stops (may equal the
   -- requested line), or `message` saying why it can't stop anywhere.
   record Target
      line: integer
      message: string
   end
end

local TYPE_DECLARATION = "type declaration, no code runs here"
local EMPTY_BLOCK = "no code runs in this block"

local type Node = syntax.Node

-- Nodes whose own line holds no code of theirs.
-- Lists sit on their next token, which may be a line with no code (`return`
-- alone: its list sits on the `end` after it). A variable is loaded only by
-- the operation using it: in "c\n:bump()" only the `:` line fires. `if`,
-- `do` and `repeat` keywords emit nothing (LuaJIT's `repeat` does; counted as
-- not running, like table fields).
local NO_OWN_CODE: {string:boolean} = {
   statements = true, expression_list = true, variable_list = true, argument_list = true,
   variable = true, identifier = true, type_identifier = true, argument = true, cast = true, paren = true,
   ["if"] = true, ["do"] = true, ["repeat"] = true,
}

local FUNCTIONS: {string:boolean} = {
   ["function"] = true, local_function = true, global_function = true, record_function = true,
}

local TYPE_DECLARATIONS: {string:boolean} = { local_type = true, global_type = true }

-- Generate no code: macro definitions are expanded where used.
local NO_CODE: {string:boolean} = { local_macroexp = true, macroexp = true, label = true, pragma = true }

local record Block
   stmts: {Stmt}
   is_function: boolean
   -- Line of the token opening the block (`then`, `do`, a function's `)`);
   -- nil for the main chunk.
   opener: integer
   -- Line of `end`, `else`, `elseif`, `until` or the end of file.
   terminator: integer
end

local record Stmt
   block: Block
   -- Position in `block.stmts`.
   index: integer
   -- Lines of its first and last token.
   first: integer
   last: integer
   -- Lines with code of its own; nested blocks keep theirs.
   runs: {integer:boolean}
   -- Bodies, and function literals within it.
   blocks: {Block}
   is_type: boolean
end

local record Model
   tokens: {tl.Token}
   at: syntax.Index
   first_token: function(Node): integer
   -- Token index by the position of its last character.
   ending_at: {integer:{integer:integer}}
   -- Innermost block and statement holding each line; no statement for a line
   -- between statements (blank, comment).
   block_of: {integer:Block}
   stmt_of: {integer:Stmt}
   -- Lines of type declarations tl emits code for, by their name's position
   -- emitted[y][x]; nil when the text wasn't type-checked.
   emitted: {integer:{integer:boolean}}
end

local function token_last_line(tk: tl.Token): integer
   local _, newlines = tk.tk:gsub("\n", "")
   return tk.y + newlines
end

-- A block found inside a statement, built once the statement claimed its
-- lines so the body's lines go to the body.
local record Nested
   node: Node
   is_function: boolean
end

-- Lines of `stmt`'s own code, walking `node` within it; bodies and function
-- literals go to `nested`.
local function collect(stmt: Stmt, node: Node, in_table: boolean, nested: {Nested})
   local kind = node.kind
   local function run(line: integer)
      if line and not in_table then stmt.runs[line] = true end
   end
   if kind == "statements" then
      table.insert(nested, { node = node, is_function = false })
      return
   elseif FUNCTIONS[kind] then
      -- `function t.m` fires on its header (the `t` lookup); a local or
      -- literal function only where its closure is made, the `end`.
      if kind ~= "function" and kind ~= "local_function" then run(node.y) end
      run(node.body.yend)
      table.insert(nested, { node = node.body, is_function = true })
      return
   elseif kind == "if_block" then
      if node.exp then run(node.y) end -- `else` fires nothing
   elseif kind == "literal_table" then
      run(node.y)
      in_table = true
   elseif kind and not NO_OWN_CODE[kind] then
      run(node.y)
   end
   for _, child in ipairs(syntax.children(node)) do collect(stmt, child, in_table, nested) end
end

local function build_block(m: Model, node: Node, is_function: boolean, lo: integer, hi: integer): Block
   local b: Block = { stmts = {}, is_function = is_function, terminator = node.yend }
   for line = lo, hi do
      m.block_of[line] = b
      m.stmt_of[line] = nil
   end
   local starts: {integer} = {}
   for k, child in ipairs(node) do starts[k] = m.first_token(child) end
   local terminator = m.ending_at[node.yend][node.xend]
   for k, child in ipairs(node) do
      local last = (starts[k + 1] or terminator) - 1
      local s: Stmt = {
         block = b, index = k, runs = {}, blocks = {},
         first = m.tokens[starts[k]].y, last = token_last_line(m.tokens[last]),
         is_type = TYPE_DECLARATIONS[child.kind],
      }
      b.stmts[k] = s
      for line = s.first, s.last do
         m.block_of[line] = b
         m.stmt_of[line] = s
      end
      if s.is_type then
         -- tl emits code only for a type used as a value.
         local row = m.emitted and m.emitted[child.var.y]
         if row and row[child.var.x] then s.runs[s.first] = true end
      elseif not NO_CODE[child.kind] then
         local nested: {Nested} = {}
         collect(s, child, false, nested)
         for _, n in ipairs(nested) do
            local start = m.at[n.node.y][n.node.x]
            local opener = start > 1 and token_last_line(m.tokens[start - 1]) or n.node.y
            local inner = build_block(m, n.node, n.is_function, opener + 1, n.node.yend - 1)
            inner.opener = opener
            table.insert(s.blocks, inner)
         end
      end
   end
   return b
end

local first_running_block: function(b: Block): integer

local function first_running(s: Stmt): integer
   local first: integer
   for line in pairs(s.runs) do
      if not first or line < first then first = line end
   end
   for _, b in ipairs(s.blocks) do
      if not b.is_function then
         local line = first_running_block(b)
         if line and (not first or line < first) then first = line end
      end
   end
   return first
end

first_running_block = function(b: Block): integer
   for _, s in ipairs(b.stmts) do
      local line = first_running(s)
      if line then return line end
   end
   return nil
end

-- The first running line of the first statement from `after` on that runs,
-- else of the last one up to `before`.
local function around(b: Block, after: integer, before: integer): integer
   for k = after, #b.stmts do
      local line = first_running(b.stmts[k])
      if line then return line end
   end
   for k = before, 1, -1 do
      local line = first_running(b.stmts[k])
      if line then return line end
   end
   return nil
end

local function target(line: integer, message?: string): breakpoints.Target
   if line then return { line = line } end
   return { message = message }
end

local function place(m: Model, line: integer): breakpoints.Target
   local b, s = m.block_of[line], m.stmt_of[line]
   if not b then return { line = line } end -- past the end of the text
   if s and s.runs[line] then return { line = line } end
   if s and s.is_type then return { message = TYPE_DECLARATION } end
   if s and (next(s.runs) or #s.blocks > 0) then
      for _, nested in ipairs(s.blocks) do
         -- `else`, `do`, a function's header: into the block opened here.
         if nested.opener == line then return target(first_running_block(nested), EMPTY_BLOCK) end
      end
      for _, nested in ipairs(s.blocks) do
         -- A block's own `end` or `until`: past the compound statement.
         if not nested.is_function and nested.terminator == line and s.last == line then
            return target(around(b, s.index + 1, s.index), EMPTY_BLOCK)
         end
      end
      -- Inside the statement (a table field, a closing bracket): its start.
      return target(first_running(s), EMPTY_BLOCK)
   end
   if s then return target(around(b, s.index + 1, s.index - 1), EMPTY_BLOCK) end
   -- Between statements.
   local after = #b.stmts + 1
   for k, st in ipairs(b.stmts) do
      if st.first > line then
         after = k
         break
      end
   end
   return target(around(b, after, after - 1), EMPTY_BLOCK)
end

-- Two breakpoints ending on one line: the one placed there wins, else the one
-- moved the shortest way (the earlier on a tie).
local function resolve_collisions(lines: {integer}, targets: {breakpoints.Target})
   local winner: {integer:integer} = {}
   for k, t in ipairs(targets) do
      if t.line then
         local w = winner[t.line]
         local distance = math.abs(lines[k] - t.line)
         if not w or distance < math.abs(lines[w] - t.line) then winner[t.line] = k end
      end
   end
   for k, t in ipairs(targets) do
      if t.line and winner[t.line] ~= k then
         targets[k] = { message = ("line %d already has a breakpoint"):format(t.line) }
      end
   end
end

local function line_count(text: string): integer
   local _, newlines = text:gsub("\n", "")
   return newlines + 1
end

-- Type declarations tl emits code for (a record used as a value ->
-- `local Cart = {}`), from a check of a parse of their own: checking links
-- the AST into types and expands macros, which the line walk must not see.
local function emitted_types(text: string, path: string, env: tl.Env): {integer:{integer:boolean}}
   local ast, errs = tl.parse(text, path)
   if #errs > 0 or not pcall(tl.check, ast, path, { feat_lax = "off" }, env) then return nil end
   local emitted: {integer:{integer:boolean}} = {}
   local seen: {any:boolean} = {}
   local function visit(node: Node)
      seen[node] = true
      if TYPE_DECLARATIONS[node.kind] and node.var and not node.var.elide_type then
         emitted[node.var.y] = emitted[node.var.y] or {}
         emitted[node.var.y][node.var.x] = true
      end
      for _, child in ipairs(syntax.children(node)) do
         if not seen[child] then visit(child) end
      end
   end
   visit(ast as Node)
   return emitted
end

-- Where breakpoints requested on `lines` (1-based) of `text` stop, in the
-- order given. `.lua` paths parse as Lua. With `env`, a `.tl` text is
-- type-checked in it to know which type declarations emit code; without, they
-- all count as not running. Nil when the text doesn't parse.
function breakpoints.place(text: string, path: string, lines: {integer}, env?: tl.Env): {breakpoints.Target}
   local is_lua = syntax.is_lua(path)
   local tokens, lex_errors = tl.lex(text, path)
   if #lex_errors > 0 then return nil end
   local ast, errs = syntax.parse(tokens, path)
   if #errs > 0 or not ast then return nil end
   local at = syntax.index(tokens)
   local m: Model = {
      tokens = tokens, at = at, first_token = syntax.first_tokens(tokens, at),
      ending_at = {}, block_of = {}, stmt_of = {},
      emitted = env and not is_lua and emitted_types(text, path, env) or nil,
   }
   for i, tk in ipairs(tokens) do
      local last_x = tk.x + #tk.tk - 1
      m.ending_at[tk.y] = m.ending_at[tk.y] or {}
      m.ending_at[tk.y][last_x] = m.ending_at[tk.y][last_x] or i
   end
   build_block(m, ast, true, 1, line_count(text))

   local targets: {breakpoints.Target} = {}
   for k, line in ipairs(lines) do targets[k] = place(m, line) end
   resolve_collisions(lines, targets)
   return targets
end

return breakpoints
