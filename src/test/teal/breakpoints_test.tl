-- Unit tests for breakpoints.tl, run by TealServerLuaTest as
-- `lua breakpoints_test.lua <server scripts dir> <empty temp dir>`.
-- Exits non-zero on the first failure, printing which check failed.

local scripts = arg[1]
package.path = scripts .. "/?.lua;" .. package.path
assert(require("tl_select").load(os.getenv("TEAL_SERVER_TL"), scripts .. "/bundled/tl.lua"))
local tl = require("tl")
local breakpoints = require("breakpoints")

local function check(name: string, cond: any, detail?: string)
   if not cond then
      io.stderr:write("FAIL: ", name, detail and (" -- " .. detail) or "", "\n")
      os.exit(1)
   end
   print("ok: " .. name)
end

local function eq(name: string, expected: any, actual: any)
   check(name, expected == actual, "expected " .. tostring(expected) .. ", got " .. tostring(actual))
end

local function describe(targets: {breakpoints.Target}): string
   if not targets then return "nil" end
   local out: {string} = {}
   for k, t in ipairs(targets) do out[k] = t.line and tostring(t.line) or t.message end
   return table.concat(out, "; ")
end

-- Lines 1 to 56 are the line-events probe's sample (ticket 08's numbers).
local FIXTURE = [[
local record Point
   x: number

   y: number
end
local type Pair = {number, number}
local enum Color
   "red"
   "green"
end

-- a comment line
local function add(a: number, b: number): number
   local sum = a + b

   -- comment inside
   local unused: number
   if sum > 10 then
      sum = sum - 1

   elseif sum > 5 then
      sum = sum + 1
   else
      sum = sum * 2
   end

   for i = 1, 2 do
      sum = sum + i

   end
   local p: Point = {
      x = 1,

      y = 2,
   }
   local s = "a" ..
      "b"
   return sum + p.x
      + p.y

end

local function noreturn(c: Color)
   local x = c

end

local t = {}
function t.method(self: {string:any}): Pair
   return {1, 2}
end

local function oneliner(): number return 1 end

noreturn("red")
print(add(1, 2), add(7, 1), add(30, 0), t.method({}), oneliner())
local record Counter
   n: integer
end
function Counter.new(): Counter
   return setmetatable({ n = 0 }, { __index = Counter })
end
function Counter:bump(by: integer)
   self.n = self.n + by
end

local function loops(n: integer): integer
   local total = 0
   while total < n do
      total = total + 1

   end
   repeat
      total = total - 1
   until total < 2
   do
      local inner = total

      total = inner
   end
   for _, v in ipairs({ 1, 2 }) do
      if v == 2 then break end
      total = total + v
   end
   local sorted = { 3, 1 }
   table.sort(sorted,
      function(a: integer, b: integer): boolean
         return a < b
      end)
   local sum = math.max(
      total,
      sorted[1]
   )
   local c = Counter.new()
   c:bump(1)
   c
      :bump(2)
   if sum > 100 then
      sum = 0
   end
   return sum + c.n
end

local function empty()

end

empty()
print(loops(3))
]]

local TYPE = "type declaration, no code runs here"
local EMPTY = "no code runs in this block"

-- With an env, the fixture is type-checked: `Counter` (57) is used as a value
-- and emits code, `Point` (1) only as a type.
local env = tl.new_env({ defaults = { feat_lax = "off" } })

-- Each line in a request of its own, out of the way of collisions.
local function each(text: string, path: string, lines: {integer}, with_env?: tl.Env): string
   local out: {string} = {}
   for k, line in ipairs(lines) do out[k] = describe(breakpoints.place(text, path, { line }, with_env)) end
   return table.concat(out, "; ")
end

local function at(line: integer, with_env?: tl.Env): string
   return each(FIXTURE, "fixture.tl", { line }, with_env)
end

-- Ticket 08's rule, row by row: line, where it stops, why.
local ROWS: {{string}} = {
   { "14", "14", "a line that runs stays" },
   { "37", "37", "continuation line of an expression" },
   { "15", "17", "blank: next line in the block" },
   { "16", "17", "comment: next line in the block" },
   { "20", "19", "blank at a branch's end: back, staying in the branch" },
   { "29", "28", "blank at a loop body's end: back, every pass" },
   { "40", "38", "blank at a function's end: its last statement, never the load" },
   { "32", "31", "table field: the statement's first line" },
   { "33", "31", "blank inside a statement" },
   { "35", "31", "closing brace" },
   { "2", TYPE, "record field" },
   { "6", TYPE, "local type" },
   { "8", TYPE, "enum value" },
   { "23", "24", "else: first line of its branch" },
   { "25", "27", "if's end: the statement after it" },
   { "30", "31", "loop's end: the statement after it" },
   { "100", "101", "if's end" },
   { "84", "85", "for-in's end" },
   { "72", "74", "while's end, onto the repeat's body" },
   { "73", "74", "repeat: its body" },
   { "75", "75", "until runs" },
   { "76", "77", "do: its body" },
   { "80", "81", "do's end" },
   { "13", "14", "local function header: first line of the body" },
   { "43", "44", "local function header" },
   { "104", EMPTY, "header of an empty function" },
   { "105", EMPTY, "blank in an empty function" },
   { "42", "46", "blank above a definition: its end, where the closure is made" },
   { "11", "41", "blank above a definition" },
   { "103", "106", "blank above an empty function's definition" },
   { "49", "49", "function t.m header fires at definition" },
   { "46", "46", "a function's end stays" },
   { "41", "41", "a function's end after a return stays" },
   { "53", "53", "one-line function" },
   { "87", "88", "header of a function literal: its body" },
   { "89", "89", "a function literal's end" },
   { "91", "90", "a variable alone on a line" },
   { "93", "90", "closing parenthesis" },
   { "96", "97", "a variable alone, chained call below" },
   { "47", "48", "blank between statements" },
   { "110", "109", "blank at the end of the file: back" },
   { "57", "57", "record used as a value emits code" },
   { "58", TYPE, "field of a record that emits code" },
   { "1", TYPE, "record used only as a type" },
}

for _, row in ipairs(ROWS) do
   eq(row[3] .. " (line " .. row[1] .. ")", row[2], at(tonumber(row[1]) as integer, env))
end

eq("without a check, no type declaration runs", TYPE, at(57))
eq("several lines, in request order", "17; 24; " .. TYPE,
      describe(breakpoints.place(FIXTURE, "fixture.tl", { 15, 23, 2 }, env)))

-- Collisions
eq("a breakpoint placed on the line wins", "line 17 already has a breakpoint; 17; line 17 already has a breakpoint",
      describe(breakpoints.place(FIXTURE, "fixture.tl", { 16, 17, 15 }, env)))
eq("else the one moved the shortest way", "line 17 already has a breakpoint; 17",
      describe(breakpoints.place(FIXTURE, "fixture.tl", { 15, 16 }, env)))

-- Lua text, parsed as Lua.
local LUA = "local record = 1\n\nlocal function f(t)\n  -- comment\n\n  return t\nend\n\nprint(f(record))\n"
eq(".lua text", "1; 7; 6; 6; 7; 9", each(LUA, "pricing.lua", { 1, 2, 3, 4, 7, 8 }, env))
eq("text that doesn't parse", "nil", describe(breakpoints.place("local x = = 1\n", "broken.tl", { 1 }, env)))

-- Cross-check against Lua: every line said to run is one Lua has code for.
-- Lines Lua has code for that count as not running, where a breakpoint moves
-- to a line that runs on every Lua:
local MOVED_ON_PURPOSE: {integer:string} = {
   [32] = "table field: PUC Lua has code, LuaJIT none",
   [34] = "table field",
   [73] = "repeat: LuaJIT only",
   [84] = "for-in end: Lua 5.5 only",
   [91] = "a variable alone: loaded where it's passed",
   [96] = "a variable alone: Lua 5.2 and 5.3 load it on its line",
}
local program = tl.parse(FIXTURE, "fixture.tl")
local gen_env = tl.new_env({ defaults = { feat_lax = "off", gen_target = "5.1", gen_compat = "off" } })
tl.check(program, "fixture.tl", gen_env.defaults, gen_env)
local code = assert(tl.generate(program, "5.1", { preserve_indent = false, preserve_newlines = true }))
-- Lua 5.1's load takes no string; loadstring is gone from 5.2 on.
local G = _G as {string:any}
local load_text = (G.loadstring or load) as function(string, string): function()
local chunk = assert(load_text(code, "@fixture.tl"))
local active: {integer:boolean} = {}
local function collect(info: debug.GetInfoTable)
   if info.source == "@fixture.tl" and info.activelines then
      for line in pairs(info.activelines) do active[line] = true end
   end
end
collect(debug.getinfo(chunk, "SL"))
-- Every function of the fixture runs, so each one's lines get collected.
debug.sethook(function()
   collect(debug.getinfo(2, "SL"))
end, "c")
local real_print = G.print
G.print = function() end
chunk()
G.print = real_print;
(debug.sethook as function())()

-- Lua 5.4.0 to 5.4.3 list a vararg function's VARARGPREP among its active
-- lines, though no line event fires for it; the main chunk's sits on line 1.
local probe = assert(load_text("\nlocal x = 1", "=probe"))
if (debug.getinfo(probe, "L").activelines as {integer:boolean})[1] then active[1] = nil end

local _, newlines = FIXTURE:gsub("\n", "")
for line = 1, newlines + 1 do
   local runs = at(line, env) == tostring(line)
   if runs then
      check("line " .. line .. " runs in " .. _VERSION, active[line])
   elseif active[line] then
      check("line " .. line .. " moves on purpose in " .. _VERSION, MOVED_ON_PURPOSE[line])
   end
end
