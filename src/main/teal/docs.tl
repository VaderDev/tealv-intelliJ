-- Doc comments: the comments around a declaration, read off tl's tokens, and
-- their markdown with Doxygen-style commands rendered.
--
-- tl's lexer hands every comment to the token that follows it, so a
-- declaration's comments sit on the first token of its line (`local`,
-- `function`, a field name), and a trailing `x: T -- note` sits on the next
-- line's first token. Lines (y) are tl's, 1-based.

local tl = require("tl")

local type Token = tl.Token
local type Comment = tl.Comment

local record docs
end

local function newlines(s: string): integer
   local _, n = s:gsub("\n", "")
   return n
end

local function last_line(c: Comment): integer
   return c.y + newlines(c.text)
end

local function is_long(c: Comment): boolean
   return c.text:match("^%-%-%[=*%[") ~= nil
end

-- Comments directly above tokens[k], which starts its line: one long comment,
-- or a run of line comments with no blank line in between, ending on the line
-- above (tl's own attach rule). A comment sharing a line with the token
-- before (that line's trailing comment) is never part of it.
local function above(tokens: {Token}, k: integer): {Comment}
   local carrier = tokens[k]
   local comments = carrier.comments
   if not comments or #comments == 0 then return nil end
   local prev = tokens[k - 1]
   local floor = prev and prev.y + newlines(prev.tk) or 0

   local last = #comments
   local c = comments[last]
   local gap = carrier.y - last_line(c)
   if c.y <= floor or gap < 0 or gap > 1 then return nil end
   if is_long(c) then return { c } end

   local first = last
   while first > 1 do
      local p = comments[first - 1]
      if p.y <= floor or is_long(p) or comments[first].y - p.y > 1 then break end
      first = first - 1
   end
   local out: {Comment} = {}
   for n = first, last do out[#out + 1] = comments[n] end
   return out
end

-- The comment trailing line y, which tl gives to the first token of a later line.
local function trailing(tokens: {Token}, k: integer, y: integer): Comment
   local j = k
   while tokens[j] and tokens[j].y <= y do j = j + 1 end
   for _, c in ipairs(tokens[j] and tokens[j].comments or {}) do
      if c.y == y then return c end
   end
   return nil
end

-- Lines with their shared indentation removed, nil when all are blank.
local function dedent(lines: {string}): {string}
   local indent: integer
   for _, line in ipairs(lines) do
      if line:match("%S") then
         local n = #line:match("^%s*")
         if not indent or n < indent then indent = n end
      end
   end
   if not indent then return nil end
   local out: {string} = {}
   for k, line in ipairs(lines) do out[k] = line:sub(indent + 1):gsub("%s+$", "") end
   return out
end

-- A comment's text without its markers: `--`, `---`, Doxygen's `--!` and the
-- member-after `<` (`---< note`), one space after them; a long comment's
-- brackets and the blank lines just inside them.
local function text_lines(c: Comment, out: {string})
   local level = c.text:match("^%-%-%[(=*)%[")
   if level then
      local body = c.text:sub(#level + 5):gsub("%]" .. level .. "%]$", "")
      local lines: {string} = {}
      for line in (body .. "\n"):gmatch("(.-)\r?\n") do lines[#lines + 1] = line end
      -- Text right after `--[[` has its own indentation, unrelated to the lines below.
      local opener = lines[1]:match("^%s*(.-)%s*$")
      table.remove(lines, 1)
      while #lines > 0 and lines[#lines]:match("^%s*$") do table.remove(lines) end
      if opener ~= "" then out[#out + 1] = opener end
      for _, line in ipairs(dedent(lines) or {}) do out[#out + 1] = line end
   else
      local line = c.text:gsub("^%-%-+", ""):gsub("^!?<?", ""):gsub("^ ", ""):gsub("%s+$", "")
      out[#out + 1] = line
   end
end

-- The doc comment of the declaration starting on line y, as text lines: the
-- comments above that line, then (after a blank line) the one trailing it.
-- nil when there is none.
function docs.lines(tokens: {Token}, y: integer): {string}
   if not tokens then return nil end
   local k: integer
   for n, tk in ipairs(tokens) do
      if tk.y >= y then
         if tk.y == y and tk.kind ~= "$EOF$" then k = n end
         break
      end
   end
   if not k then return nil end

   local raw: {string} = {}
   for _, c in ipairs(above(tokens, k) or {}) do text_lines(c, raw) end
   local lines = dedent(raw) or {}
   local after = trailing(tokens, k, y)
   if after then
      local tail: {string} = {}
      text_lines(after, tail)
      tail = dedent(tail)
      if tail then
         if #lines > 0 then lines[#lines + 1] = "" end
         for _, line in ipairs(tail) do lines[#lines + 1] = line end
      end
   end
   return #lines > 0 and lines or nil
end

-- Doxygen ---------------------------------------------------------------------

-- Inline commands, each styling the word after it: `\c x`, `@b x`.
local INLINE: {string:string} = { c = "`", p = "`", b = "**", e = "*", em = "*", a = "*" }

local function inline(s: string): string
   local words: {{string, string}} = {}
   for space, word in s:gmatch("(%s*)(%S+)") do words[#words + 1] = { space, word } end
   local out: {string} = {}
   local k = 1
   while k <= #words do
      local space, word = words[k][1], words[k][2]
      local cmd = word:match("^[@\\](%a+)$")
      local mark = cmd and INLINE[cmd]
      local core, tail: string, string
      if mark and words[k + 1] then
         core, tail = words[k + 1][2]:match("^(.-)([%.,;:!%?%)]*)$")
      end
      if core and core ~= "" then
         out[#out + 1] = space .. mark .. core .. mark .. tail
         k = k + 2
      else
         out[#out + 1] = space .. word
         k = k + 1
      end
   end
   return table.concat(out)
end

-- Where a block command's text goes: a section of entries after the
-- description (`bullets` "always", or only when there is more than one), a
-- labelled paragraph of its own (note, warning...), or a trailer line.
local enum Place
   "deprecated"
   "section"
   "paragraph"
   "trailer"
end

local record Section
   title: string
   place: Place
   bullets: string -- "always", "multi" or nil
end

local DEPRECATED: Section = { title = "Deprecated", place = "deprecated" }
local PARAMS: Section = { title = "Params", place = "section", bullets = "always" }
local TPARAMS: Section = { title = "Type parameters", place = "section", bullets = "always" }
local RETURNS: Section = { title = "Returns", place = "section", bullets = "multi" }
local THROWS: Section = { title = "Throws", place = "section", bullets = "multi" }
local SEE: Section = { title = "See also", place = "trailer" }
local SINCE: Section = { title = "Since", place = "trailer" }
local AUTHOR: Section = { title = "Author", place = "trailer" }
local VERSION: Section = { title = "Version", place = "trailer" }

local function paragraph(title: string): Section
   return { title = title, place = "paragraph" }
end

local BLOCK: {string:Section} = {
   deprecated = DEPRECATED,
   param = PARAMS, tparam = TPARAMS,
   ["return"] = RETURNS, returns = RETURNS, retval = RETURNS,
   throws = THROWS, exception = THROWS,
   note = paragraph("Note"), warning = paragraph("Warning"),
   attention = paragraph("Attention"), todo = paragraph("Todo"),
   see = SEE, sa = SEE, since = SINCE, author = AUTHOR, version = VERSION,
}

-- Commands whose first word is a name: `@param x text`, `@retval nil text`.
local NAMED: {string:boolean} = { param = true, tparam = true, retval = true }

local SECTIONS: {Section} = { PARAMS, TPARAMS, RETURNS, THROWS }
local TRAILERS: {Section} = { SEE, SINCE, AUTHOR, VERSION }

local record Entry
   section: Section
   name: string     -- the first word of a NAMED command; nil otherwise
   dir: string      -- `@param[in]`'s "in"; nil when not given
   parts: {string}
end

local function entry_text(e: Entry): string
   return inline(table.concat(e.parts, " "))
end

local function bullet(e: Entry): string
   local text = entry_text(e)
   if not e.name then return text end
   local head = "`" .. e.name .. "`" .. (e.dir and (" (" .. e.dir .. ")") or "")
   return text ~= "" and (head .. " - " .. text) or head
end

local function render(section: Section, entries: {Entry}): string
   local label = "**" .. section.title .. ":**"
   if section.bullets == "always" or (section.bullets == "multi" and #entries > 1) then
      local lines = { label }
      for _, e in ipairs(entries) do lines[#lines + 1] = "- " .. bullet(e) end
      return table.concat(lines, "\n")
   end
   local texts: {string} = {}
   for k, e in ipairs(entries) do texts[k] = bullet(e) end
   return label .. " " .. table.concat(texts, ", ")
end

-- Markdown for doc lines. Lines run on as markdown does; Doxygen block
-- commands (`@param x text`, `\return text`) start at a line's beginning and
-- take the lines after them up to the next command or a blank line.
function docs.markdown(lines: {string}): string
   local description: {string} = {}
   local entries: {Section:{Entry}} = {}
   local paragraphs: {Entry} = {} -- note, warning, attention, todo, in order
   local current: Entry
   -- Inside a code block: the line pattern ending it, and the fence closing it.
   local closing, fence: string, string

   for _, line in ipairs(lines) do
      if closing then
         if line:match(closing) then
            description[#description + 1] = fence
            closing = nil
         else
            description[#description + 1] = line
         end
      elseif line:match("^%s*```") or line:match("^%s*~~~") then
         -- A markdown fence of the comment's own: passed through untouched.
         current = nil
         description[#description + 1] = line
         fence = line:match("^%s*([`~]+)")
         closing = "^%s*" .. fence
      else
         local cmd, rest = line:match("^%s*[@\\](%a+)(.*)$")
         if rest and not rest:match("^[%s%[{]") and rest ~= "" then cmd = nil end
         local section = cmd and BLOCK[cmd]
         if cmd == "code" or cmd == "verbatim" then
            current = nil
            local lang = cmd == "code" and (rest:match("^{%.?([%w_+-]+)}") or "teal") or ""
            description[#description + 1] = "```" .. lang
            fence = "```"
            closing = "^%s*[@\\]end" .. cmd .. "%s*$"
         elseif cmd == "brief" or cmd == "short" then
            current = nil
            description[#description + 1] = inline((rest:gsub("^%s+", "")))
         elseif section then
            local dir = rest:match("^%[([%w%s,]*)%]")
            if dir then
               rest = rest:sub(#dir + 3)
               dir = dir:gsub("%s", ""):gsub(",", ", ")
            end
            rest = rest:gsub("^%s+", "")
            current = { section = section, dir = dir, parts = {} }
            if NAMED[cmd] then
               current.name, rest = rest:match("^(%S*)%s*(.*)$")
            end
            if rest ~= "" then current.parts[1] = rest end
            if section.place == "paragraph" then
               paragraphs[#paragraphs + 1] = current
            else
               entries[section] = entries[section] or {}
               table.insert(entries[section], current)
            end
         elseif line:match("^%s*$") then
            current = nil
            description[#description + 1] = ""
         elseif current then
            current.parts[#current.parts + 1] = (line:gsub("^%s+", ""))
         else
            description[#description + 1] = inline(line)
         end
      end
   end
   if closing then description[#description + 1] = fence end

   local blocks: {string} = {}
   if entries[DEPRECATED] then
      local text = entry_text(entries[DEPRECATED][1])
      blocks[#blocks + 1] = "**Deprecated.**" .. (text ~= "" and (" " .. text) or "")
   end
   while #description > 0 and description[1] == "" do table.remove(description, 1) end
   while #description > 0 and description[#description] == "" do table.remove(description) end
   if #description > 0 then blocks[#blocks + 1] = table.concat(description, "\n") end
   for _, section in ipairs(SECTIONS) do
      if entries[section] then blocks[#blocks + 1] = render(section, entries[section]) end
   end
   for _, p in ipairs(paragraphs) do
      blocks[#blocks + 1] = "**" .. p.section.title .. ":** " .. entry_text(p)
   end
   local trailer: {string} = {}
   for _, section in ipairs(TRAILERS) do
      if entries[section] then trailer[#trailer + 1] = render(section, entries[section]) end
   end
   -- Two trailing spaces: a hard line break, so each stays on its own line.
   if #trailer > 0 then blocks[#blocks + 1] = table.concat(trailer, "  \n") end
   if #blocks == 0 then return nil end
   return table.concat(blocks, "\n\n")
end

-- The rendered doc comment of the declaration starting on line y, or nil.
function docs.at(tokens: {Token}, y: integer): string
   local lines = docs.lines(tokens, y)
   return lines and docs.markdown(lines)
end

return docs
