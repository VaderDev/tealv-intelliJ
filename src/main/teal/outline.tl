-- The declarations of a file as a tree, the way Structure view and Go to
-- Symbol show them: types with their members, functions with the functions
-- and types their bodies declare, and the file's own variables. Read from
-- tl's parse tree and the tokens; no type check, so it costs one parse.
--
-- Locals show at the file's top level only; inside a function or a block
-- they are the code's own business. Globals show wherever declared. A method
-- body (`function Player:update()`) stays where the text has it, beside its
-- record, not under it: children always lie inside their parent's range.

local tl = require("tl")
local lookup = require("lookup")
local syntax = require("syntax")

local record outline
   enum Kind
      "record"
      "interface"
      "enum"
      "type"
      "function"
      "method"
      "field"
      "variable"
      "enum_value"
   end

   record Symbol
      -- As the declaration spells it: `update` of `function Player:update()`,
      -- `"idle"` (quotes kept) for an enum value.
      name: string
      kind: Kind
      global: boolean
      -- The table a function is declared on: "Player" for `function
      -- Player:update()`, "a.b" for `function a.b.c()`; nil otherwise.
      container: string
      -- The name's position, 1-based as tl counts.
      y: integer
      x: integer
      -- The whole declaration, first token to last; end_x is the column past
      -- the last character.
      start_y: integer
      start_x: integer
      end_y: integer
      end_x: integer
      children: {Symbol}
   end
end

local type Node = syntax.Node
local type Symbol = outline.Symbol
local type Token = tl.Token

local BODY_KINDS: {string:outline.Kind} = { record = "record", interface = "interface", enum = "enum" }
local OPEN_BRACKETS: {string:boolean} = { ["("] = true, ["{"] = true, ["["] = true }
local CLOSE_BRACKETS: {string:boolean} = { [")"] = true, ["}"] = true, ["]"] = true }

-- "a.b" for the owner node tl builds from `function a.b.c()`.
local function dotted(owner: Node): string
   if owner.kind == "op" then return dotted(owner.e1) .. "." .. dotted(owner.e2) end
   return owner.tk
end

-- Where a token ends; a long string spanning lines ends on its last one.
local function token_end(tk: Token): integer, integer
   local lines = 0
   for _ in tk.tk:gmatch("\n") do lines = lines + 1 end
   if lines == 0 then return tk.y, tk.x + #tk.tk end
   return tk.y + lines, #tk.tk:match("[^\n]*$") + 1
end

-- `name: function(self ...)` in a record body: a method, as tl counts one.
local function takes_self(tokens: {Token}, colon: integer): boolean
   local k = colon + 1
   if not tokens[k] or tokens[k].tk ~= "function" then return false end
   k = k + 1
   if tokens[k] and tokens[k].tk == "<" then
      while tokens[k] and tokens[k].tk ~= ">" do k = k + 1 end
      k = k + 1
   end
   return tokens[k] ~= nil and tokens[k].tk == "(" and tokens[k + 1] ~= nil and tokens[k + 1].tk == "self"
end

-- Every symbol below `symbols`, parents before their children; `parent` is
-- nil for a top-level one.
function outline.visit(symbols: {Symbol}, f: function(symbol: Symbol, parent: Symbol), parent?: Symbol)
   for _, s in ipairs(symbols) do
      f(s, parent)
      outline.visit(s.children, f, s)
   end
end

-- The declarations of the file `path` holding `text`, in text order. Code
-- that doesn't parse yields what tl's error recovery kept.
function outline.of(text: string, path: string): {Symbol}
   local tokens = tl.lex(text, path)
   local ast = syntax.parse(tokens, path)
   if not ast then return {} end
   local at = syntax.index(tokens)
   local first_token = syntax.first_tokens(tokens, at)
   local last_token = syntax.last_tokens(at)

   local function index_of(node: Node): integer
      return node and node.y and at[node.y] and at[node.y][node.x]
   end

   local function symbol(name: integer, kind: outline.Kind, first: integer, last: integer, global?: boolean, container?: string): Symbol
      local end_y, end_x = token_end(tokens[last])
      return {
         name = tokens[name].tk, kind = kind, global = global or false, container = container,
         y = tokens[name].y, x = tokens[name].x,
         start_y = tokens[first].y, start_x = tokens[first].x, end_y = end_y, end_x = end_x,
         children = {},
      }
   end

   -- Stage: type bodies, read from the tokens. tl keeps a field's type but
   -- not where its name is, and a nested alias sits on its aliased type.

   -- The members of the record, interface or enum body opened at tokens[k].
   -- Each spans to the next one's start, the last to the body's `end`.
   local members: function(k: integer, kind: outline.Kind): {Symbol}

   -- The symbol of a type declared from tokens[first] on, named by
   -- tokens[name], with its body's members when it has a body.
   local function type_symbol(name: integer, first: integer, last: integer, global?: boolean): Symbol
      local sym = symbol(name, "type", first, last, global)
      for k = first, last do
         if lookup.opens_block(tokens, k) then
            sym.kind = BODY_KINDS[tokens[k].tk]
            sym.children = members(k, sym.kind)
            break
         end
      end
      return sym
   end

   members = function(k: integer, kind: outline.Kind): {Symbol}
      local starts: {integer} = {}
      local depth, brackets, close = 0, 0, #tokens
      for j = k, #tokens do
         local tk = tokens[j]
         if CLOSE_BRACKETS[tk.tk] then
            brackets = brackets - 1
         elseif OPEN_BRACKETS[tk.tk] then
            brackets = brackets + 1
         elseif tk.tk == "end" then
            depth = depth - 1
            if depth == 0 then
               close = j
               break
            end
         elseif lookup.opens_block(tokens, j) then
            depth = depth + 1
            -- `type T = record ... end` started at its `type`.
            if depth == 2 and tokens[j - 1].tk ~= "=" then starts[#starts + 1] = j end
         elseif depth == 1 and brackets == 0 then
            if kind == "enum" then
               if tk.kind == "string" then starts[#starts + 1] = j end
            elseif tk.kind == "identifier" and lookup.before_annotation(tokens, j) then
               starts[#starts + 1] = tokens[j - 1].tk == "metamethod" and j - 1 or j
            elseif tk.tk == "type" and tokens[j + 1] and tokens[j + 1].kind == "identifier" then
               starts[#starts + 1] = j
            end
         end
      end

      local out: {Symbol} = {}
      for n, s in ipairs(starts) do
         local last = (starts[n + 1] or close) - 1
         local tk = tokens[s].tk
         if kind == "enum" then
            out[#out + 1] = symbol(s, "enum_value", s, s)
         elseif tk == "type" and tokens[s + 1].tk ~= ":" then
            out[#out + 1] = type_symbol(s + 1, s, last)
         elseif BODY_KINDS[tk] and tokens[s + 1].tk ~= ":" then
            out[#out + 1] = type_symbol(s + 1, s, last)
         else
            local name = tk == "metamethod" and s + 1 or s
            local field_kind: outline.Kind = "field"
            if tokens[name + 2] and tokens[name + 2].tk == "function" then
               field_kind = takes_self(tokens, name + 1) and "method" or "function"
            end
            out[#out + 1] = symbol(name, field_kind, s, last)
         end
      end
      return out
   end

   -- Stage: statements, read from the parse tree.

   local statements: function(block: Node, out: {Symbol}, file_level: boolean)

   local function function_symbol(name: Node, kind: outline.Kind, node: Node, body: Node, global: boolean, container?: string): Symbol
      local sym = symbol(index_of(name), kind, first_token(node), last_token(node), global, container)
      if body then statements(body, sym.children, false) end
      return sym
   end

   -- A block's declarations count as the enclosing one's; an anonymous
   -- function's (a callback's) are its own.
   local function inner_blocks(node: Node, out: {Symbol})
      for _, child in ipairs(syntax.children(node)) do
         if child.kind == "statements" then
            statements(child, out, false)
         elseif child.kind ~= "function" then
            inner_blocks(child, out)
         end
      end
   end

   statements = function(block: Node, out: {Symbol}, file_level: boolean)
      for _, node in ipairs(block) do
         local k = node.kind
         if k == "local_type" or k == "global_type" then
            local name = index_of(node.var)
            if name then out[#out + 1] = type_symbol(name, first_token(node), last_token(node), k == "global_type") end
         elseif k == "local_function" or k == "global_function" then
            if index_of(node.name) then
               out[#out + 1] = function_symbol(node.name, "function", node, node.body, k == "global_function")
            end
         elseif k == "record_function" then
            if index_of(node.name) then
               out[#out + 1] = function_symbol(node.name, node.is_method and "method" or "function", node, node.body,
                  false, node.fn_owner and dotted(node.fn_owner))
            end
         elseif k == "local_declaration" or k == "global_declaration" then
            local global = k == "global_declaration"
            for i, var in ipairs(node.vars or {}) do
               local exp = node.exps and node.exps[i]
               if not index_of(var) then
                  -- A name tl's error recovery made up.
               elseif exp and exp.kind == "function" then
                  out[#out + 1] = function_symbol(var, "function", node, exp.body, global)
               elseif file_level or global then
                  out[#out + 1] = symbol(index_of(var), "variable", first_token(node), last_token(node), global)
               end
            end
         elseif k == "assignment" and file_level then
            -- `M.f = function() end` reads as `function M.f()`.
            for i, var in ipairs(node.vars or {}) do
               local exp = node.exps and node.exps[i]
               if var.kind == "op" and var.op and var.op.op == "." and index_of(var.e2) and exp and exp.kind == "function" then
                  out[#out + 1] = function_symbol(var.e2, "function", node, exp.body, false, dotted(var.e1))
               end
            end
         else
            inner_blocks(node, out)
         end
      end
   end

   local out: {Symbol} = {}
   statements(ast, out, true)
   return out
end

return outline
