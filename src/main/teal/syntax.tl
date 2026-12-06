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
      y: integer
      x: integer
      yend: integer
      xend: integer
      body: Node
      exp: Node
      var: Node
      op: Operator
      elide_type: boolean
      -- `function a:m()`; the `name` node is `m`.
      is_method: boolean
      name: Node
      -- A map type's value type: `V` in `{K:V}`.
      values: Node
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

-- Index of a statement's first token: the smallest token position in its
-- subtree. An assignment's own node sits on its `=`, a call's on its `(`.
function syntax.first_token(tokens: {tl.Token}, at: syntax.Index, node: syntax.Node): integer
   local first: integer
   local function visit(n: syntax.Node)
      local row = n.kind and at[n.y]
      local i = row and row[n.x]
      if i and (not first or i < first) then first = i end
      for _, child in ipairs(syntax.children(n)) do visit(child) end
   end
   visit(node)
   if not first then error("no token for a " .. tostring(node.kind) .. " statement at line " .. tostring(node.y), 0) end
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

return syntax
