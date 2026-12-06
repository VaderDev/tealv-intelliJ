-- Picks the tl library behind every require("tl") of the server, per
-- TEAL_SERVER_TL:
--   unset, "auto"  the interpreter's own tl if it loads and is at least
--                  tl_pin, else the bundled copy
--   "bundled"      the bundled copy, never the installed one
--   anything else  path of a tl.lua; refused when older than tl_pin
--
-- The server is type-checked against the tl_pin version (ADR 0002). An older
-- tl may lack what it relies on, so it never gets to load; newer is fine.

local pinned = require("tl_pin")

-- All this module needs of tl; the rest is typed where it is used.
local record Tl
   version: function(): string
end

-- The numeric parts of a version string: "0.24.8" -> {0, 24, 8}.
local function version_parts(v: string): {integer}
   local parts: {integer} = {}
   for n in v:gmatch("%d+") do parts[#parts + 1] = tonumber(n) as integer end
   return parts
end

local function older(a: string, b: string): boolean
   local pa, pb = version_parts(a), version_parts(b)
   for k = 1, math.max(#pa, #pb) do
      local x, y = pa[k] or 0, pb[k] or 0
      if x ~= y then return x < y end
   end
   return false
end

local function as_tl(ok: boolean, loaded: any): Tl, string
   if not ok then return nil, tostring(loaded) end
   if type(loaded) ~= "table" or type((loaded as Tl).version) ~= "function" then
      return nil, "not the tl library"
   end
   return loaded as Tl
end

-- Below Lua 5.3, tl.lua takes table.move and utf8.char from the compat53 rock
-- when it is installed. Those two are all it calls at run time, so the
-- bundled tl needs no rock: these stand in, and only where missing.
local function backfill_lua53()
   if not table.move then
      (table as {string:any}).move = function(a1: {any}, f: integer, e: integer, t: integer, a2?: {any}): {any}
         a2 = a2 or a1
         if e >= f then
            if t > e or t <= f or a1 ~= a2 then
               for i = 0, e - f do a2[t + i] = a1[f + i] end
            else
               for i = e - f, 0, -1 do a2[t + i] = a1[f + i] end
            end
         end
         return a2
      end
   end
   if not utf8 then
      local function encode(cp: integer): string
         local floor = math.floor
         if cp < 0x80 then return string.char(cp) end
         if cp < 0x800 then return string.char(0xC0 + floor(cp / 0x40), 0x80 + cp % 0x40) end
         if cp < 0x10000 then
            return string.char(0xE0 + floor(cp / 0x1000), 0x80 + floor(cp / 0x40) % 0x40, 0x80 + cp % 0x40)
         end
         return string.char(0xF0 + floor(cp / 0x40000), 0x80 + floor(cp / 0x1000) % 0x40,
               0x80 + floor(cp / 0x40) % 0x40, 0x80 + cp % 0x40)
      end
      rawset(_G as {string:any}, "utf8", {
         char = function(...: integer): string
            local out: {string} = {}
            for i = 1, select("#", ...) do out[i] = encode((select(i, ...))) end
            return table.concat(out)
         end,
      })
   end
end

local function from_file(path: string): Tl, string
   local chunk, err = loadfile(path)
   if not chunk then return nil, err end
   return as_tl(pcall(chunk, "tl"))
end

-- The file the installed tl came from; nil when it was not loaded from one.
local function location(tl: Tl): string
   return debug.getinfo(tl.version, "S").source:match("^@(.+)")
end

local function use(tl: Tl, origin: string): string, string
   package.loaded["tl"] = tl
   return tl.version(), origin
end

local record tl_select
end

-- Loads the tl that `setting` (TEAL_SERVER_TL) picks, ahead of any
-- require("tl"). Returns its version and where it came from ("bundled",
-- "file /x/tl.lua"...); nil and the reason when nothing usable loads.
function tl_select.load(setting: string, bundled_path: string): string, string
   if setting == "" then
      return nil, "no tl.lua file given (TEAL_SERVER_TL is empty)"
   end
   backfill_lua53()
   local passed_over: string
   if not setting or setting == "auto" then
      local installed = as_tl(pcall(require, "tl"))
      if installed and not older(installed.version(), pinned) then
         local at = location(installed)
         return use(installed, at and ("installed at " .. at) or "installed")
      end
      if installed then
         passed_over = "installed tl " .. installed.version() .. " is older than " .. pinned
      end
   elseif setting ~= "bundled" then
      local chosen, err = from_file(setting)
      if not chosen then
         return nil, "cannot load tl from " .. setting .. ": " .. err
      end
      if older(chosen.version(), pinned) then
         return nil, "tl " .. chosen.version() .. " at " .. setting .. " is too old, this server needs tl " .. pinned .. " or newer"
      end
      return use(chosen, "file " .. setting)
   end
   local bundled, err = from_file(bundled_path)
   if not bundled then
      return nil, "cannot load the bundled tl: " .. err
   end
   return use(bundled, passed_over and ("bundled; " .. passed_over) or "bundled")
end

return tl_select
