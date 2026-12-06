-- Unit tests for docs.tl, run by TealServerLuaTest as
-- `lua docs_test.lua <server scripts dir> <empty temp dir>`.
-- Exits non-zero on the first failure, printing which check failed.

local scripts = arg[1]
package.path = scripts .. "/?.lua;" .. package.path
assert(require("tl_select").load(os.getenv("TEAL_SERVER_TL"), scripts .. "/bundled/tl.lua"))
local tl = require("tl")
local docs = require("docs")

local function check(name: string, cond: any, detail?: string)
   if not cond then
      io.stderr:write("FAIL: ", name, detail and (" -- " .. detail) or "", "\n")
      os.exit(1)
   end
   print("ok: " .. name)
end

local function eq(name: string, expected: string, actual: string)
   check(name, expected == actual, "expected:\n" .. tostring(expected) .. "\ngot:\n" .. tostring(actual))
end

local FIXTURE = [===[
--- Module doc.
local record M
   -- Field a doc.
   a: integer -- trailing on a
   b: string
   --[[
      long doc
        indented
   ]]
   c: boolean
   --[==[ level two ]==]
   d: boolean
   --[[ too far ]]

   e: boolean
   ---< after-marker
   f: boolean
   --! bang marker
   g: boolean
end

-- Unrelated header

-- Adds two numbers.
-- Second line.
local function add(x: integer, y: integer): integer -- and trailing
   return x + y
end

--- Method doc.
function M.go(self: M)
end

local x = 1 -- trailing x
local y = 2
local z = 3
-- dangling at the end
]===]

local tokens = tl.lex(FIXTURE, "fixture.tl")

local function doc(y: integer): string
   local lines = docs.lines(tokens, y)
   return lines and table.concat(lines, "\n")
end

-- docs.lines
eq("`---` on the first line documents the record below", "Module doc.", doc(2))
eq("a field's own comment, then its trailing one", "Field a doc.\n\ntrailing on a", doc(4))
eq("the previous field's trailing comment doesn't leak", nil, doc(5))
eq("long comment ending right above, dedented", "long doc\n  indented", doc(10))
eq("long comment with a level, text on the opening line", "level two", doc(12))
eq("a blank line cuts a long comment off", nil, doc(15))
eq("Doxygen's member-after marker is dropped", "after-marker", doc(17))
eq("Doxygen's `--!` marker is dropped", "bang marker", doc(19))
eq("consecutive line comments; a header above a blank line is not included",
      "Adds two numbers.\nSecond line.\n\nand trailing", doc(26))
eq("a method body's doc sits on `function`", "Method doc.", doc(31))
eq("a trailing comment documents its own line", "trailing x", doc(34))
eq("...and never the next one", nil, doc(35))
eq("no comment, no doc", nil, doc(36))
eq("a comment after the last statement documents nothing", nil, doc(38))
eq("a line with no tokens", nil, doc(22))

-- docs.markdown
local function md(text: string): string
   local lines: {string} = {}
   for line in (text .. "\n"):gmatch("(.-)\n") do lines[#lines + 1] = line end
   return docs.markdown(lines)
end

eq("plain lines run on, markdown as written", "Adds `x`.\n\n- a list", md("Adds `x`.\n\n- a list"))
eq("an unknown command stays as written", "@foo bar", md("@foo bar"))
eq("an email address is no command", "mail a@b.c", md("mail a@b.c"))
eq("inline commands style the next word, punctuation stays outside",
      "Use `x`, **bold** and *em*.", md("Use \\c x, @b bold and \\e em."))
eq("an inline command with nothing after it stays", "trailing \\c", md("trailing \\c"))
eq("@brief drops its marker", "Short.\n\nLonger.", md("@brief Short.\n\nLonger."))
eq("params as a list, a continuation line joins its entry, a direction shows",
      "Adds.\n\n**Params:**\n- `x` - the first, which goes on\n- `y` (in, out) - the second\n- `z`",
      md("Adds.\n@param x the first, which\n   goes on\n@param[in,out] y the second\n\\param z"))
eq("a blank line ends a command's text",
      "back in the description\n\n**Params:**\n- `x` - one",
      md("@param x one\n\nback in the description"))
eq("type parameters", "**Type parameters:**\n- `T` - the element", md("@tparam T the element"))
eq("one return is inline", "**Returns:** the sum", md("@return the sum"))
eq("several returns and retvals are a list",
      "**Returns:**\n- the sum\n- `nil` - on overflow",
      md("@returns the sum\n@retval nil on overflow"))
eq("throws", "**Throws:** on a bad index", md("@throws on a bad index"))
eq("deprecated goes first", "**Deprecated.** use `plus`\n\nAdds.", md("Adds.\n@deprecated use \\c plus"))
eq("labelled paragraphs keep their order",
      "**Warning:** slow\n\n**Note:** pure", md("@warning slow\n@note pure"))
eq("trailer lines break apart",
      "**See also:** sub, `mul`  \n**Since:** 0.1", md("@since 0.1\n@see sub\n@sa \\c mul"))
eq("@code becomes a teal fence, blank lines and commands inside kept",
      "Example:\n```teal\nlocal x = 1\n\n-- @param no\n```",
      md("Example:\n@code\nlocal x = 1\n\n-- @param no\n@endcode"))
eq("@code takes a language", "```lua\nprint(1)\n```", md("@code{.lua}\nprint(1)\n@endcode"))
eq("@verbatim is a plain fence", "```\n\\c raw\n```", md("@verbatim\n\\c raw\n@endverbatim"))
eq("an unclosed code block is closed", "```teal\nx\n```", md("@code\nx"))
eq("a markdown fence of the comment's own is left alone",
      "```\n@param x \\c y\n```", md("```\n@param x \\c y\n```"))
eq("...a tilde one too", "~~~\n\\c y\n~~~", md("~~~\n\\c y\n~~~"))
eq("all blank is no doc", nil, md(""))

-- docs.at
eq("the rendered doc of a declaration", "Field a doc.\n\ntrailing on a", docs.at(tokens, 4))
eq("nil without tokens", nil, docs.at(nil, 1))
