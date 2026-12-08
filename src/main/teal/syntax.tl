-- tl's parse tree, as the server's modules walk it. tl exports Node as an
-- opaque record; the records here mirror the fields read from its private one.

local tl = require("tl")

local record syntax
   -- An operator on its own token: `+` in `a + b`, the `(` of a call
   -- (`@funcall`), the `.` of a field access.
   record Operator
      y: integer
      x: integer
      arity: integer
      op: string
   end

   -- Type nodes carry `typename` instead of `kind`.
   record Node
      is {Node}
      kind: string
      typename: string
      -- An identifier's text.
      tk: string
      y: integer
      x: integer
      yend: integer
      xend: integer
      body: Node
      exp: Node
      -- A declaration's or assignment's values: an `expression_list`.
      exps: Node
      var: Node
      op: Operator
      elide_type: boolean
      -- `function a:m()`; the `name` node is `m`.
      is_method: boolean
      name: Node
      -- `a.b` of `function a.b.c()`: a `type_identifier`, or a "." `op`
      -- node with `e1` and `e2`.
      fn_owner: Node
      e1: Node
      e2: Node
      -- A `local`/`global` declaration's names.
      vars: Node
      -- A map type's value type: `V` in `{K:V}`.
      values: Node
      -- A union type's members: `A`, `B` in `A | B`.
      types: {Node}
      -- A table constructor item's key; "short" for `x = v`, whose key is a
      -- string node at the name.
      key: Node
      key_parsed: string
   end

   -- Token index by start position: at[y][x].
   type Index = {integer:{integer:integer}}

   -- Fields pointing back up the tree or into types, never walked.
   SKIP_FIELDS: {string:boolean}
end

syntax.SKIP_FIELDS = {
   if_parent = true, fn_owner = true, macrodef = true, expanded = true, expected = true,
   expected_context = true, known = true, receiver = true, comments = true, unattached_comments = true,
}

local SCOPE_KEYWORDS: {string:boolean} = { ["local"] = true, global = true }
local DECLARATION_KEYWORDS: {string:boolean} = {
   record = true, enum = true, interface = true, type = true, macroexp = true,
}

function syntax.is_lua(path: string): boolean
   return path:lower():sub(-4) == ".lua"
end

-- tl's parse tree for `tokens` (`.lua` paths parse as Lua) and the errors it
-- recovered from. A parser crash is one more error, at 1:1, with no tree.
-- Parses a copy: tl's parser inserts tokens of its own (a `;` before a line
-- opening with `(`, a guessed closer after an error) that are in no text, and
-- each parse of the same list would add them again.
function syntax.parse(tokens: {tl.Token}, path: string): syntax.Node, {tl.Error}
   local copy: {tl.Token} = {}
   for i, tk in ipairs(tokens) do copy[i] = tk end
   local errs: {tl.Error} = {}
   local is_lua = syntax.is_lua(path)
   -- A closure, so the language literals meet tl's enum, which tl doesn't export.
   local ok, ast = pcall(function(): tl.Node
      return (tl.parse_program(copy, errs, path, is_lua and "lua" or "tl"))
   end)
   if ok then return ast as syntax.Node, errs end
   table.insert(errs, { y = 1, x = 1, filename = path, msg = "tl could not parse this file: " .. tostring(ast) })
   return nil, errs
end

function syntax.index(tokens: {tl.Token}): syntax.Index
   local at: syntax.Index = {}
   for i, tk in ipairs(tokens) do
      at[tk.y] = at[tk.y] or {}
      at[tk.y][tk.x] = i
   end
   return at
end

-- Code nodes below `node`; type nodes have positions too, but no `kind`.
function syntax.children(node: syntax.Node): {syntax.Node}
   local out: {syntax.Node} = {}
   for key, v in pairs(node as {any:any}) do
      if v is {any:any} and not syntax.SKIP_FIELDS[key as string] then
         local child = v as syntax.Node
         if child.typename == nil then table.insert(out, child) end
      end
   end
   return out
end

-- Short table keys (`x` in `{ x = 1 }`), from a fresh parse: key token
-- index -> index of its constructor's `{`. tl parses each into a string node;
-- the tokens alone can't tell one from the `x` of `a, x = 1, 2`.
function syntax.table_keys(tokens: {tl.Token}, path: string): {integer:integer}
   local out: {integer:integer} = {}
   local root = syntax.parse(tokens, path)
   if not root then return out end
   local at = syntax.index(tokens)
   local function visit(node: syntax.Node)
      if node.kind == "literal_table" then
         local brace = at[node.y] and at[node.y][node.x]
         for _, item in ipairs(node) do
            local key = item.key_parsed == "short" and item.key
            local k = key and at[key.y] and at[key.y][key.x]
            if k and brace then out[k] = brace end
         end
      end
      for _, child in ipairs(syntax.children(node)) do visit(child) end
   end
   visit(root)
   return out
end

-- A lookup of a statement's first token index: the smallest token position in
-- its subtree. An assignment's own node sits on its `=`, a call's on its `(`.
-- Each subtree is walked once, not once per statement enclosing it.
function syntax.first_tokens(tokens: {tl.Token}, at: syntax.Index): function(syntax.Node): integer
   -- 0 for a subtree without tokens.
   local smallest: {syntax.Node:integer} = {}
   local function smallest_in(n: syntax.Node): integer
      local known = smallest[n]
      if known then return known end
      local row = n.kind and at[n.y]
      local first = row and row[n.x] or 0
      for _, child in ipairs(syntax.children(n)) do
         local i = smallest_in(child)
         if i > 0 and (first == 0 or i < first) then first = i end
      end
      smallest[n] = first
      return first
   end
   return function(node: syntax.Node): integer
      local first = smallest_in(node)
      if first == 0 then error("no token for a " .. tostring(node.kind) .. " statement at line " .. tostring(node.y), 0) end
      -- Declarations sit on their name: `local x`, `local record R`, `::l::`.
      local function before(k: integer): string
         return tokens[first - k] and tokens[first - k].tk
      end
      if DECLARATION_KEYWORDS[before(1)] and SCOPE_KEYWORDS[before(2)] then
         first = first - 2
      elseif SCOPE_KEYWORDS[before(1)] or (node.kind == "label" and before(1) == "::") then
         first = first - 1
      end
      return first
   end
end

-- A lookup of a statement's last token index: the largest token position in
-- its subtree, a block's closing `end` included. Type nodes aren't walked, so
-- `local x: T` ends at `x`. 0 for a subtree without tokens.
function syntax.last_tokens(at: syntax.Index): function(syntax.Node): integer
   local largest: {syntax.Node:integer} = {}
   -- The token covering y:x; yend/xend sit on a block's last character.
   local function covering(y: integer, x: integer): integer
      local row = at[y]
      if not row then return 0 end
      for col = x, 1, -1 do
         if row[col] then return row[col] end
      end
      return 0
   end
   local function largest_in(n: syntax.Node): integer
      local known = largest[n]
      if known then return known end
      local row = n.kind and at[n.y]
      local last = row and row[n.x] or 0
      if n.kind and n.yend then last = math.max(last, covering(n.yend, n.xend)) end
      for _, child in ipairs(syntax.children(n)) do
         last = math.max(last, largest_in(child))
      end
      largest[n] = last
      return last
   end
   return largest_in
end

return syntax
