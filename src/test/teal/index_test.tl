-- Unit tests for index.tl, run by TealServerLuaTest as
-- `lua index_test.lua <server scripts dir> <empty temp dir>`.
-- Exits non-zero on the first failure, printing which check failed.

local scripts, root = arg[1], arg[2]
package.path = scripts .. "/?.lua;" .. package.path
assert(require("tl_select").load(os.getenv("TEAL_SERVER_TL"), scripts .. "/bundled/tl.lua"))
local Index = require("index")
local outline = require("outline")

local SEP = package.config:sub(1, 1)
local WINDOWS = SEP == "\\"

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

local function at(path: string): string
   return root .. SEP .. path:gsub("/", SEP)
end

local function write(path: string, text: string): string
   local full = at(path)
   local dir = full:match("^(.*)[/\\]")
   os.execute((WINDOWS and 'mkdir "' .. dir .. '" 2>nul' or "mkdir -p '" .. dir .. "'"))
   local f = assert(io.open(full, "w"))
   f:write(text)
   f:close()
   return full
end

local function remove_dir(path: string)
   os.execute((WINDOWS and 'rmdir /s /q "' .. at(path) .. '"' or "rm -rf '" .. at(path) .. "'"))
end

-- Root-relative, "/"-separated, comma-joined.
local function rel(list: {string}): string
   local out: {string} = {}
   for k, p in ipairs(list) do out[k] = (p:sub(#root + 2):gsub("\\", "/")) end
   return table.concat(out, ",")
end

-- As Workspace:contains has it: a .tl file under root, outside hidden
-- directories and build/.
local function contains(path: string): boolean
   local prefix = root .. SEP
   if path:sub(-3) ~= ".tl" or path:sub(1, #prefix) ~= prefix then return false end
   local r = path:sub(#prefix + 1)
   return not (SEP .. r):find(SEP .. ".", 1, true) and r:sub(1, 6) ~= "build" .. SEP
end

-- Open documents' text, by path; the rest from disk.
local open: {string:string} = {}
local function text_of(path: string): string
   if open[path] then return open[path] end
   local f = io.open(path, "rb")
   if not f then return nil end
   local text = f:read("*a")
   f:close()
   return text
end

-- files, mentioning
write("src/player.tl", "global record Player\n  name: string\nend\n")
write("src/stats.tl", "global record PlayerStats\nend\n")
write("src/doc.tl", "-- a Player, in a comment\n")
write("src/digits.tl", "local x = 1Player\n")
write(".scratch/player.tl", "global record Player\nend\n")
write("build/player.tl", "global record Player\nend\n")
write("src/notes.txt", "Player\n")
local index = Index.new(root, contains, text_of, true)
eq("lists the workspace's .tl files, sorted, skipping hidden dirs and what contains refuses",
      "src/digits.tl,src/doc.tl,src/player.tl,src/stats.tl", rel(index:files()))
eq("finds whole words, comments included, not longer words or a digit run's tail",
      "src/doc.tl,src/player.tl", rel(index:mentioning("Player")))

-- declarations
local decls = write("src/decls.tl", [[
global record Player
   name: string
end
local enum Kind
   "a"
end
local type Alias = string
global type Shape = record
   sides: integer
end
local type Box<T> = record
   item: T
end
global interface Named
   name: string
end
local function helper(): integer return 1 end
global function run() end
function Player:update() end
function Player.new(): Player return {} end
function M.sub.f() end
local M, N = {}, 1
global count: integer = 0
do
   global hidden = 1
end
return M
]])
index:changed({ decls })
local listed: {string} = {}
outline.visit(index:outline(decls), function(d: outline.Symbol, parent: outline.Symbol)
   listed[#listed + 1] = (parent and parent.name .. " > " or "") .. (d.global and "global " or "local ") .. d.kind .. " "
         .. (d.container and d.container .. "." or "") .. d.name .. " " .. d.y .. ":" .. d.x
end)
eq("the outline: kind, scope, container and the name's position, members under their type", table.concat({
   "global record Player 1:15", "Player > local field name 2:4", "local enum Kind 4:12",
   'Kind > local enum_value "a" 5:4', "local type Alias 7:12", "global record Shape 8:13",
   "Shape > local field sides 9:4", "local record Box 11:12", "Box > local field item 12:4",
   "global interface Named 14:18", "Named > local field name 15:4", "local function helper 17:16",
   "global function run 18:17", "local method Player.update 19:17", "local function Player.new 20:17",
   "local function M.sub.f 21:16", "local variable M 22:7", "local variable N 22:10", "global variable count 23:8",
   "global variable hidden 25:11",
}, ", "), table.concat(listed, ", "))
eq("no outline outside the workspace", nil, index:outline(at(".scratch/player.tl")))

-- Kept current by what the client reports
write("src/doc.tl", "-- nothing here\n")
eq("an unreported write isn't read again", "src/decls.tl,src/doc.tl,src/player.tl", rel(index:mentioning("Player")))
index:changed({ at("src/doc.tl") })
eq("a reported write is", "src/decls.tl,src/player.tl", rel(index:mentioning("Player")))

local created = write("src/new.tl", "global record Player\nend\n")
index:changed({ created })
eq("a reported new file joins", "src/decls.tl,src/new.tl,src/player.tl", rel(index:mentioning("Player")))
os.remove(created)
index:changed({ created })
eq("a reported deleted file leaves", "src/decls.tl,src/player.tl", rel(index:mentioning("Player")))

open[at("src/stats.tl")] = "local p: Player\n"
index:changed({ at("src/stats.tl") })
eq("an open document counts with its own text", "src/decls.tl,src/player.tl,src/stats.tl", rel(index:mentioning("Player")))
open[at("src/stats.tl")] = nil
index:changed({ at("src/stats.tl") })

write("lib/inner/a.tl", "local a = 1\n")
write("lib/b.tl", "local b = 1\n")
index:changed({ at(".git/index.lock"), at("build/out.lua") })
eq("a change outside the workspace's folders walks nothing", "src/decls.tl,src/digits.tl,src/doc.tl,src/player.tl,src/stats.tl",
      rel(index:files()))
index:changed({ at("lib") })
eq("a folder created with its files is walked", "lib/b.tl,lib/inner/a.tl,src/decls.tl,src/digits.tl,src/doc.tl,src/player.tl,src/stats.tl",
      rel(index:files()))
remove_dir("lib")
index:changed({ at("lib") })
eq("a deleted folder takes its files along", "src/decls.tl,src/digits.tl,src/doc.tl,src/player.tl,src/stats.tl", rel(index:files()))

-- A client that reports no file changes
local unwatched = Index.new(root, contains, text_of, false)
eq("unwatched, it starts the same", "src/decls.tl,src/player.tl", rel(unwatched:mentioning("Player")))
write("src/late.tl", "local p: Player\n")
eq("unwatched, every use walks and reads again", "src/decls.tl,src/late.tl,src/player.tl", rel(unwatched:mentioning("Player")))
