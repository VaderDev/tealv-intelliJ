-- Unit tests for syntax.tl, run by TealServerLuaTest as
-- `lua syntax_test.lua <server scripts dir> <empty temp dir>`.
-- Exits non-zero on the first failure, printing which check failed.

local scripts = arg[1]
package.path = scripts .. "/?.lua;" .. package.path
assert(require("tl_select").load(os.getenv("TEAL_SERVER_TL"), scripts .. "/bundled/tl.lua"))
local tl = require("tl")
local syntax = require("syntax")

local function check(name: string, cond: any, detail?: string)
   if not cond then
      io.stderr:write("FAIL: ", name, detail and (" -- " .. detail) or "", "\n")
      os.exit(1)
   end
   print("ok: " .. name)
end

local function parse_twice(name: string, text: string, path: string): integer
   local tokens = tl.lex(text, path)
   local count = #tokens
   syntax.parse(tokens, path)
   local ast, errs = syntax.parse(tokens, path)
   check(name .. ": the caller's tokens stay as lexed", #tokens == count, #tokens .. " tokens, lexed " .. count)
   return ast and #errs or -1
end

-- tl inserts a `;` before a line opening with `(`, in .tl only.
check("call on the next line parses", parse_twice("call", "local f = print\n(f)(1)\n", "a.tl") == 0)
-- Error recovery inserts the closer it guessed.
check("unclosed call reports an error", parse_twice("unclosed", "local t = f(1,\nlocal y = 2\n", "a.tl") > 0)

check(".lua parses as Lua", syntax.is_lua("x/a.LUA") and not syntax.is_lua("a.tl"))
local _, lua_errs = syntax.parse(tl.lex("local x <const> = 1\n", "a.lua"), "a.lua")
check("Lua 5.4 attributes parse in .lua", #lua_errs == 0)
