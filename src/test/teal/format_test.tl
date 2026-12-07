-- Unit tests for format.tl, run by TealServerLuaTest as
-- `lua format_test.lua <server scripts dir> <empty temp dir>`.
-- Exits non-zero on the first failure, printing which check failed.

local scripts = arg[1]
package.path = scripts .. "/?.lua;" .. package.path
assert(require("tl_select").load(os.getenv("TEAL_SERVER_TL"), scripts .. "/bundled/tl.lua"))
local format = require("format")

local function check(name: string, cond: any, detail?: string)
   if not cond then
      io.stderr:write("FAIL: ", name, detail and (" -- " .. detail) or "", "\n")
      os.exit(1)
   end
   print("ok: " .. name)
end

local function eq(name: string, expected: any, actual: any)
   check(name, expected == actual, "expected\n" .. tostring(expected) .. "\ngot\n" .. tostring(actual))
end

local function formats(name: string, input: string, expected: string)
   local out = format.text(input, "t.tl", "   ")
   eq(name, expected, out)
   eq(name .. " (stays put)", expected, format.text(expected, "t.tl", "   "))
end

-- Spacing ---------------------------------------------------------------------

formats("binary operators and = get one space",
      "local x=a+b*c//d..e\nx=x  ==  y and z~=1\n",
      "local x = a + b * c // d .. e\nx = x == y and z ~= 1\n")

formats("unary operators hug their operand; not is a word",
      "local x = - a + #  t + - b * ~ c\nlocal y = not   x or not(y)\nlocal z = - -a + - (b)\n",
      "local x = -a + #t + -b * ~c\nlocal y = not x or not (y)\nlocal z = - -a + -(b)\n")

formats("two words, or two statements, take one space",
      [=[
local   function   f  (a)   return  a  end
local record   R   is   S
   type   T = integer
end
global   g: integer = 1
for i = 1, 2 do  goto   skip  end
::skip::
local s = f  "x" .. f[[y]] .. ...
]=],
      [=[
local function f(a) return a end
local record R is S
   type T = integer
end
global g: integer = 1
for i = 1, 2 do goto skip end
::skip::
local s = f "x" .. f [[y]] .. ...
]=])

formats("semicolons space like commas",
      "local t = { a = 1 ; b = 2 }\nx = 1 ;y = 2\n",
      "local t = { a = 1; b = 2 }\nx = 1; y = 2\n")

formats("a union type's bar takes one space",
      "local type U = string|integer\nlocal x: {integer}   |   nil\n",
      "local type U = string | integer\nlocal x: {integer} | nil\n")

formats("generics and attributes are no comparisons",
      "local function f<K,V>(m: {K:V}): K end\nlocal c <const> = 1\nlocal t: Map<K, V>\n",
      "local function f<K, V>(m: {K:V}): K end\nlocal c <const> = 1\nlocal t: Map<K, V>\n")

formats("commas and parentheses",
      "f( a ,b,c )\nlocal t = { 1,2 }\n",
      "f(a, b, c)\nlocal t = { 1, 2 }\n")

formats("indexing takes no spaces; a table key keeps its outer ones",
      "local x = foo [ 2 ]\nt[ k ][ 1 ] = f() [ i + 1 ]\nlocal u = { [ \"a\" ] = 1, [k]=2; [ 3 ] = 3 }\n",
      "local x = foo[2]\nt[k][1] = f()[i + 1]\nlocal u = { [\"a\"] = 1, [k] = 2; [3] = 3 }\n")

formats("a long string as an index keeps the space that keeps it one",
      "local x = t[ [[s]] ]\nlocal y = t[ [=[s]=]]\n",
      "local x = t[ [[s]]]\nlocal y = t[ [=[s]=]]\n")

formats("member access takes no spaces; calls stay tight",
      "a . b:c(d)\nlocal s = (\"x\"):rep(2)\nlocal v = t. u .w\nlocal n: m . T = x .. y\n",
      "a.b:c(d)\nlocal s = (\"x\"):rep(2)\nlocal v = t.u.w\nlocal n: m.T = x .. y\n")

formats("a method colon takes no spaces",
      "a : c(d)\ns  :rep(2)\nfunction R : m() end\nfunction a.b :m() end\n",
      "a:c(d)\ns:rep(2)\nfunction R:m() end\nfunction a.b:m() end\n")

formats("a type annotation colon: none before, one after",
      [[
local x :integer = 1
local y    :   string
local function f(a:integer, b ?:string, ...  :any) :  boolean end
local record R
n :number
g: function(integer) :string
end
local t = { k :integer = 1 }
]],
      [[
local x: integer = 1
local y: string
local function f(a: integer, b?: string, ...: any): boolean end
local record R
   n: number
   g: function(integer): string
end
local t = { k: integer = 1 }
]])

formats("a map type's colon takes no spaces",
      "local m: {string:integer}\nlocal n: {string : {K: (V)}}\nlocal o: table\n",
      "local m: {string:integer}\nlocal n: {string:{K:(V)}}\nlocal o: table\n")

formats("tables get one space inside their braces, types none",
      [=[
local t = {a=1,  b = {  }}
local u: { number } = {1}
local v: {  string , integer } = {
x = { 1 }, --[[c]] }
local w = {}
]=],
      [=[
local t = { a = 1, b = {} }
local u: {number} = { 1 }
local v: {string, integer} = {
   x = { 1 }, --[[c]] }
local w = {}
]=])

formats("a call's parentheses and braces sit on its name",
      [[
foo { 0, 1 }
foo {name = "x"}
f (x)
a:m (x) (y)
local function g (n: integer) end
local h = function (n) end
local k: function (integer) = g
local l: function<T> (T) = g
require "x"
if (a) then end
]],
      [[
foo{0, 1}
foo{name = "x"}
f(x)
a:m(x)(y)
local function g(n: integer) end
local h = function(n) end
local k: function(integer) = g
local l: function<T>(T) = g
require "x"
if (a) then end
]])

formats("one space means exactly one",
      "local x  =   a  +  b\nf(a,   b)\nlocal y:      integer\n",
      "local x = a + b\nf(a, b)\nlocal y: integer\n")

formats("the gap next to a comment is kept",
      "local a = 1    -- one\nlocal bb = 2   -- two\nf(--[[x]] a)\n",
      "local a = 1    -- one\nlocal bb = 2   -- two\nf(--[[x]] a)\n")

formats("strings keep their contents",
      "local s = \"a+b , ( c )\"\n",
      "local s = \"a+b , ( c )\"\n")

formats("trailing blanks go, blank lines stay empty",
      "local a = 1   \n   \nlocal b = 2\t\n",
      "local a = 1\n\nlocal b = 2\n")

formats("CRLF line ends are kept",
      "if x then\r\ny=1\r\nend\r\n",
      "if x then\r\n   y = 1\r\nend\r\n")

formats("a last line without newline, ending in a comment",
      "local a=1 -- c",
      "local a = 1 -- c")

-- Indentation -----------------------------------------------------------------

formats("control blocks",
      [[
local function f(n: integer): integer
if n > 0 then
return 1
elseif n < 0 then
return -1
else
for i = 1, n do
while true do
repeat
n = n - 1
until n < i
end
end
end
return 0
end
]],
      [[
local function f(n: integer): integer
   if n > 0 then
      return 1
   elseif n < 0 then
      return -1
   else
      for i = 1, n do
         while true do
            repeat
               n = n - 1
            until n < i
         end
      end
   end
   return 0
end
]])

formats("a function passed to a call indents once, and end) lines up with it",
      [[
pcall(function()
work()
end)
local t = setmetatable({}, {
__index = function(_, k)
return k
end,
})
]],
      [[
pcall(function()
   work()
end)
local t = setmetatable({}, {
   __index = function(_, k)
      return k
   end,
})
]])

formats("type bodies, a function type and `record` as a plain name",
      [[
local record R
x: function(integer): string
record Inner
record: integer
end
enum E
"a"
end
end
local type F = function(): integer
local interface I is R
end
local t = { record = 1 }
]],
      [[
local record R
   x: function(integer): string
   record Inner
      record: integer
   end
   enum E
      "a"
   end
end
local type F = function(): integer
local interface I is R
end
local t = { record = 1 }
]])

formats("continuation lines indent twice",
      [[
local s = "a"
.. "b"
local t = {
x = a
and b,
y = 2,
}
f(a,
b)
]],
      [[
local s = "a"
      .. "b"
local t = {
   x = a
         and b,
   y = 2,
}
f(a,
      b)
]])

formats("parentheses, index brackets and hanging braces indent twice, a brace ending its line once",
      [[
cart:add("cheese",
399, 5)
local t = { a = 1,
b = 2 .. c
.. d }
g(
a,
b)
local x = t[
i + 1]
local u = {
a = 1,
}
local function h(a: integer,
b: integer)
end
if f(a,
b) then
c()
end
pcall(function() if a then
b()
end end)
]],
      [[
cart:add("cheese",
      399, 5)
local t = { a = 1,
      b = 2 .. c
      .. d }
g(
      a,
      b)
local x = t[
      i + 1]
local u = {
   a = 1,
}
local function h(a: integer,
      b: integer)
end
if f(a,
      b) then
   c()
end
pcall(function() if a then
   b()
end end)
]])

formats("keywords: one space around control structures' and as; after local and return",
      [[
for k,v in(t)do end
for i = 1,(n)do end
while(x)do end
if(a)then return(b) end
if a then b()elseif(c)then d()else e() end
repeat x()until(c)
local   x = y  as  integer
do  local  z = 1 end
]],
      [[
for k, v in (t) do end
for i = 1, (n) do end
while (x) do end
if (a) then return (b) end
if a then b() elseif (c) then d() else e() end
repeat x() until (c)
local x = y as integer
do local z = 1 end
]])

formats("a wrapped condition: body indents from the if",
      [[
if a
and b then
c()
end
if a
then
c()
end
]],
      [[
if a
      and b then
   c()
end
if a
then
   c()
end
]])

formats("comments take the level of the block they're in",
      [[
local function f()
-- lead
g()
-- before end
end
]],
      [[
local function f()
   -- lead
   g()
   -- before end
end
]])

formats("a line opening with ( after a call",
      "local x = f()\n(g or h)()\n",
      "local x = f()\n(g or h)()\n")

formats("macroexp",
      [[
local macroexp m(x: integer): integer
return x+1
end
]],
      [[
local macroexp m(x: integer): integer
   return x + 1
end
]])

do
   local long = "local s = [[\n  kept   \n    as is]]\n--[[\n  comment  \n]]\nif x then\n--[[ a\n   b ]] y()\nend\n"
   local want = "local s = [[\n  kept   \n    as is]]\n--[[\n  comment  \n]]\nif x then\n   --[[ a\n   b ]] y()\nend\n"
   formats("long strings and block comments keep their lines", long, want)
end

check("tabs when asked", format.text("if x then\ny()\nend\n", "t.tl", "\t") == "if x then\n\ty()\nend\n")
check("a .lua path parses as Lua", format.text("local x=1\n", "t.lua", "   ") == "local x = 1\n")

-- Syntax errors ---------------------------------------------------------------

eq("a text that doesn't parse at all stays as written", "local x = = 1\n", format.text("local x = = 1\n", "t.tl", "   "))

eq("statements around a broken one format",
      "local function f(a: integer)\n   return a + 1\nend\nlocal x = = 1\nlocal y = 2\n",
      format.text("local function f(a:integer)\nreturn a+1\nend\nlocal x = = 1\nlocal y=2\n", "t.tl", "   "))

eq("a missing end costs its own statement only",
      [[
local function f(a: integer)
   if a>1 then
      print(a)
end
local function g(b: integer)
   return b * 2
end
]],
      format.text([[
local function f(a: integer)
   if a>1 then
      print(a)
end
local function g(b:integer)
return b*2
end
]], "t.tl", "   "))

eq("so does an unclosed bracket",
      "local t = {a=1,\nlocal function g()\n   return 2\nend\n",
      format.text("local t = {a=1,\nlocal function g()\nreturn 2\nend\n", "t.tl", "   "))

eq("a statement inside a broken one formats from its own first line",
      "local function f()\nif a then\n   b()\nend\n",
      format.text("local function f()\nif a then\nb()\nend\n", "t.tl", "   "))

eq("an unformatted statement spanning column-1 lines is found whole",
      "local x = = 1\nlocal function f()\n   g()\nend\n",
      format.text("local x = = 1\nlocal function f()\ng()\nend\n", "t.tl", "   "))

-- Edits -----------------------------------------------------------------------

do
   local old = "local s = \"\u{e9}\u{1F600}\"..x\nf( a )\nlocal y=1\n"
   local new = format.text(old, "t.tl", "   ")
   local edits = format.edits(old, new)
   eq("one edit per changed line", 3, #edits)
   local e = edits[1]
   -- `..` sits after 11 characters: `local s = "` (11 chars), é (1), 😀 (2 units), `"` (1) -> 15.
   eq("columns count UTF-16 units", 15, e.range.start.character)
   eq("an edit spans the changed part only", 17, e.range["end"].character)
   eq("an edit's text", " .. ", e.newText)
   local ranged = format.edits(old, new, 2, 2)
   eq("a range keeps edits to its lines", 1, #ranged)
   eq("the ranged edit's line", 1, ranged[1].range.start.line)
end
