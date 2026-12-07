-- Text-level logic for requires: the missing-require quick fix's edit (an
-- `unknown type X` diagnostic -> add a bare require of each workspace module
-- declaring a global X; the project index finds those) and require targets
-- (a require's module name -> the file tl resolves it to). Line scans, not
-- parsing, as in tickets 04 and 05.

local tl = require("tl")

local record requires
end

local paths = require("paths")
local SEP = paths.SEP

-- `require("x")`, `require "x"`, `require('x')`; captures the module name.
local REQUIRE_CALL = "%f[%w_]require%s*%(?%s*[\"']([^\"']+)[\"']"

-- Naive: a "--" inside a string also cuts the line, which at worst hides a
-- require on that line.
local function strip_comment(line: string): string
   local at = line:find("--", 1, true)
   return at and line:sub(1, at - 1) or line
end

local function lines(text: string): {string}
   local out: {string} = {}
   for line in (text .. "\n"):gmatch("([^\n]*)\n") do out[#out + 1] = line end
   return out
end

-- The type name in a typechecker `unknown type X` message, or nil.
function requires.unknown_type_name(message: string): string
   return message:match("^%s*unknown type ([%a_][%w_]*)%s*$")
end

-- Module names passed to uncommented requires anywhere in text.
function requires.required_modules(text: string): {string:boolean}
   local found: {string:boolean} = {}
   for _, line in ipairs(lines(text)) do
      for module in strip_comment(line):gmatch(REQUIRE_CALL) do found[module] = true end
   end
   return found
end

-- The 0-based line for a new require: right after the last require of the
-- file's leading block of requires (blank and comment lines may be
-- interleaved), or 0 if the file doesn't start with any.
function requires.insertion_line(text: string): integer
   local last = -1
   for index, raw in ipairs(lines(text)) do
      local line = strip_comment(raw):match("^%s*(.-)%s*$")
      if line ~= "" then
         if line:find(REQUIRE_CALL) then last = index - 1 else break end
      end
   end
   return last + 1
end

function requires.statement(module: string): string
   return 'require("' .. module .. '")'
end

-- The name that requires path from the first of dirs containing it, nil if
-- none does: dirs {"<root>/scripts", "<root>"}, `<root>/scripts/shop/cart.tl`
-- -> `shop.cart`.
function requires.module_name(dirs: {string}, path: string): string
   for _, dir in ipairs(dirs) do
      local prefix = dir .. SEP
      if path:sub(1, #prefix) == prefix then
         local rel = path:sub(#prefix + 1):gsub("%.d%.tl$", ""):gsub("%.tl$", "")
         return (rel:gsub("[/\\]", "."))
      end
   end
   return nil
end

-- The module name of a require's string token, or nil if tokens[i] is not the
-- argument of a require (`require("x")` or `require "x"`).
function requires.module_at(tokens: {tl.Token}, i: integer): string
   local tk = tokens[i]
   if not tk or tk.kind ~= "string" then return nil end
   local prev = tokens[i - 1]
   if prev and prev.tk == "(" then prev = tokens[i - 2] end
   if not prev or prev.tk ~= "require" then return nil end
   return tk.tk:match("^[\"'](.*)[\"']$")
end

-- The file tl checks a require of module against, found through tl.path, so
-- also a rock's file; nil if there is none.
function requires.resolve(module: string): string
   local file, fd = tl.search_module(module, true)
   if fd then fd:close() end
   -- tl joins the module part with "/" whatever the platform.
   return file and paths.native(file)
end

return requires
