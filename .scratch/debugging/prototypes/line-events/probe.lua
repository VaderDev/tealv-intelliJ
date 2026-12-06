-- Usage: lua probe.lua <tl dir> <file.tl>: prints each source line and whether Lua has a line event for it
table.move = table.move or function(a1, f, e, t, a2) a2 = a2 or a1; if e >= f then if t > e or t <= f or a1 ~= a2 then for i = 0, e - f do a2[t + i] = a1[f + i] end else for i = e - f, 0, -1 do a2[t + i] = a1[f + i] end end end return a2 end
package.path = arg[1] .. "/?.lua;" .. package.path
local tl = require("tl")
local path = arg[2]
local src = assert(io.open(path, "rb")):read("*a")
local program, errs = tl.parse(src, path)
assert(#errs == 0, "parse error")
local env = tl.new_env({ defaults = { feat_lax = "on", gen_target = "5.1", gen_compat = "off" } })
tl.check(program, path, env.defaults, env)
local code = assert(tl.generate(program, "5.1", { preserve_indent = false, preserve_newlines = true }))
local f = assert((loadstring or load)(code, "@" .. path))
local active, fired = {}, {}
local function collect(info)
   if info.source == "@" .. path and info.activelines then
      for l in pairs(info.activelines) do active[l] = true end
   end
end
collect(debug.getinfo(f, "SL"))
debug.sethook(function(ev, line)
   local info = debug.getinfo(2, "SL")
   if info.source ~= "@" .. path then return end
   if ev == "call" then collect(info) else fired[line] = true end
end, "cl")
local out = io.stdout
io.stdout = nil
local real_print = print
print = function() end
f()
print = real_print
debug.sethook()
local n = 0
for line in (src .. "\n"):gmatch("(.-)\n") do
   n = n + 1
   real_print(("%2d %s%s | %s"):format(n, active[n] and "A" or ".", fired[n] and "F" or ".", line))
end
