-- Usage: lua line_drift.lua <tl.lua dir> <file.tl>...
-- Each identifier in the Lua that tl.loader() would generate must appear on the same line of the .tl source.
local tl_dir = arg[1]
package.path = tl_dir .. "/?.lua;" .. package.path
local tl = require("tl")

local function identifiers_by_line(code)
   local tokens = tl.lex(code)
   local by_line = {}
   for _, t in ipairs(tokens) do
      if t.kind == "identifier" then
         by_line[t.y] = by_line[t.y] or {}
         by_line[t.y][t.tk] = true
      end
   end
   return tokens
      , by_line
end

local total_files, total_ids, total_bad = 0, 0, 0
for i = 2, #arg do
   local path = arg[i]
   local fd = assert(io.open(path, "rb"))
   local src = fd:read("*a")
   fd:close()
   local program, errs = tl.parse(src, path)
   assert(#errs == 0, path .. ": parse error")
   -- same options tl.loader() and tl run use
   local env = tl.new_env({ defaults = { feat_lax = "on", gen_target = "5.1", gen_compat = "off" } })
   tl.check(program, path, env.defaults, env)
   local code = assert(tl.generate(program, "5.1", { preserve_indent = false, preserve_newlines = true }))
   local _, src_ids = identifiers_by_line(src)
   local lua_tokens = identifiers_by_line(code)
   -- Generated names (nested record tables on the record line, `type` from `is`) are expected; a line
   -- sharing no identifier at all with its .tl line is drift.
   local hits, seen = {}, {}
   for _, t in ipairs(lua_tokens) do
      if t.kind == "identifier" and not t.tk:match("^_tl_") then
         total_ids = total_ids + 1
         seen[t.y] = true
         if src_ids[t.y] and src_ids[t.y][t.tk] then
            hits[t.y] = true
         end
      end
   end
   local bad, first_bad = 0, nil
   for y in pairs(seen) do
      if not hits[y] then
         bad = bad + 1
         first_bad = (first_bad and first_bad < y) and first_bad or y
      end
   end
   local src_lines = select(2, src:gsub("\n", "")) + 1
   local lua_lines = select(2, code:gsub("\n", "")) + 1
   total_files, total_bad = total_files + 1, total_bad + bad
   if bad > 0 or lua_lines > src_lines then
      print(("%s: %d drifted lines (first %s), lines tl=%d lua=%d"):format(path, bad, tostring(first_bad), src_lines, lua_lines))
   end
end
print(("%d files, %d identifiers, %d drifted lines"):format(total_files, total_ids, total_bad))
