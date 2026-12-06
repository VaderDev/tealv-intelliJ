-- Type-checks a Teal source set with the vendored tl and compiles it to Lua (ADR 0002).
-- Run by CompileTeal in build.gradle.kts. Plain Lua on purpose: it runs before anything
-- is compiled, on any of Lua 5.1 to 5.5 or LuaJIT.
--
--   lua scripts/teal-build.lua --tl <dir> --config <tlconfig.lua> --source <dir>
--       --output <dir> [--include <dir>]... [--pin <file>] -- <file>...
--
-- --tl       holds tl.lua, which runs the build, and tl.tl, which types require("tl")
-- --include  module search dirs besides --source: checked when required, never compiled
-- --pin      also writes <output>/<file>, returning the tl version
-- <file>     every .tl file of the source set, relative to --source, "/"-separated;
--            plain Lua cannot list a directory. "a/b.tl" -> <output>/a/b.lua, and the
--            output's subdirectories must exist already. .d.tl files are checked only.
--
-- From the config: gen_target, gen_compat, feat_arity, global_env_def, include_dir,
-- warning_error. Nothing is written unless every file checks clean, the way `cyan build`
-- behaves; `tl gen` would emit code despite type errors.

local function die(msg)
   io.stderr:write("teal-build: ", msg, "\n")
   os.exit(1)
end

local single_options = { tl = true, config = true, source = true, output = true, pin = true }

local function parse_args(argv)
   local opts = { include = {}, files = {} }
   local i = 1
   while i <= #argv do
      if argv[i] == "--" then
         for j = i + 1, #argv do
            opts.files[#opts.files + 1] = argv[j]
         end
         break
      end
      local name, value = argv[i]:match("^%-%-(%a+)$"), argv[i + 1]
      if value == nil or not (name == "include" or single_options[name]) then
         die("unexpected argument " .. argv[i])
      end
      if name == "include" then
         opts.include[#opts.include + 1] = value
      else
         opts[name] = value
      end
      i = i + 2
   end
   for _, required in ipairs({ "tl", "config", "source", "output" }) do
      if not opts[required] then
         die("missing --" .. required)
      end
   end
   return opts
end

local function load_config(path)
   local chunk, load_err = loadfile(path)
   if not chunk then
      die(load_err)
   end
   local ok, config = pcall(chunk)
   if not ok then
      die(path .. ": " .. tostring(config))
   elseif type(config) ~= "table" then
      die(path .. " does not return a table")
   end
   return config
end

local function strip_slash(dir)
   return (dir:gsub("[/\\]+$", ""))
end

local opts = parse_args({ ... })
local config = load_config(opts.config)
local source_dir = strip_slash(opts.source)
local tl_dir = strip_slash(opts.tl)
-- Below Lua 5.3, tl.lua takes table.move and utf8.char from the compat53 rock; without it,
-- these stand in. Same rule as backfill_lua53 in src/main/teal/tl_select.tl, which the
-- server runs; this script runs before that is compiled, so it keeps its own copy.
if not table.move then
   table.move = function(a1, f, e, t, a2)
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
   local floor = math.floor
   local function encode(cp)
      if cp < 0x80 then return string.char(cp) end
      if cp < 0x800 then return string.char(0xC0 + floor(cp / 0x40), 0x80 + cp % 0x40) end
      if cp < 0x10000 then
         return string.char(0xE0 + floor(cp / 0x1000), 0x80 + floor(cp / 0x40) % 0x40, 0x80 + cp % 0x40)
      end
      return string.char(0xF0 + floor(cp / 0x40000), 0x80 + floor(cp / 0x1000) % 0x40,
         0x80 + floor(cp / 0x40) % 0x40, 0x80 + cp % 0x40)
   end
   utf8 = {
      char = function(...)
         local out = {}
         for i = 1, select("#", ...) do out[i] = encode((select(i, ...))) end
         return table.concat(out)
      end,
   }
end

local tl = dofile(tl_dir .. "/tl.lua")

-- tl.search_module() prefers TL_PATH over tl.path; CompileTeal leaves it out of the environment.
if os.getenv("TL_PATH") then
   die("TL_PATH is set and would override the module search path")
end

-- No package.path fallback: an installed tl rock must not stand in for the vendored types.
-- A required module's filename is <dir>/<name>.tl, the same string a source file gets
-- below, so env.loaded checks a required source file once and returns that result later.
local search_dirs = { source_dir }
for _, dir in ipairs(opts.include) do
   search_dirs[#search_dirs + 1] = strip_slash(dir)
end
for _, dir in ipairs(config.include_dir or {}) do
   search_dirs[#search_dirs + 1] = strip_slash(dir)
end
search_dirs[#search_dirs + 1] = tl_dir
local path_entries = {}
for _, dir in ipairs(search_dirs) do
   path_entries[#path_entries + 1] = dir .. "/?.lua"
   path_entries[#path_entries + 1] = dir .. "/?/init.lua"
end
tl.path = table.concat(path_entries, ";")

local promoted = {}
for _, kind in ipairs(config.warning_error or {}) do
   if not tl.warning_kinds[kind] then
      die(opts.config .. ": unknown warning kind in warning_error: " .. tostring(kind))
   end
   promoted[kind] = true
end

local env, env_err = tl.new_env({
   defaults = {
      feat_lax = "off",
      feat_arity = config.feat_arity,
      gen_target = config.gen_target,
      gen_compat = config.gen_compat,
   },
   predefined_modules = config.global_env_def and { config.global_env_def } or nil,
})
if not env then
   die(env_err)
end

local function report(diagnostic, filename, label)
   io.stderr:write(diagnostic.filename or filename, ":", diagnostic.y, ":", diagnostic.x, ": ",
      label, ": ", diagnostic.msg, "\n")
end

-- Stage: Checking
local failed = false
local checked = {}
local in_source_set = {}
for _, file in ipairs(opts.files) do
   local path = source_dir .. "/" .. file
   local result, check_err = tl.check_file(path, env)
   if not result then
      die(check_err)
   end
   for _, err in ipairs(result.syntax_errors or {}) do
      report(err, path, "syntax error")
      failed = true
   end
   for _, err in ipairs(result.type_errors or {}) do
      report(err, path, "error")
      failed = true
   end
   for _, warning in ipairs(result.warnings or {}) do
      if promoted[warning.tag] then
         report(warning, path, "error [" .. warning.tag .. "]")
         failed = true
      else
         report(warning, path, "warning [" .. warning.tag .. "]")
      end
   end
   checked[#checked + 1] = { file = file, path = path, result = result }
   in_source_set[path] = true
end

if failed then
   -- Errors in a required module outside the source set (an include dir, tl.tl) explain
   -- errors in its dependents; on their own they don't fail the build, as with cyan.
   for _, filename in ipairs(env.loaded_order) do
      local result = env.loaded[filename]
      if not in_source_set[filename] then
         for _, err in ipairs(result.syntax_errors or {}) do
            report(err, filename, "syntax error (dependency)")
         end
         for _, err in ipairs(result.type_errors or {}) do
            report(err, filename, "error (dependency)")
         end
      end
   end
   os.exit(1)
end

-- Stage: Generating
local outputs = {}
for _, entry in ipairs(checked) do
   if not entry.file:match("%.d%.tl$") then
      local code, gen_err = tl.generate(entry.result.ast, config.gen_target)
      if code then
         local lua_file = entry.file:gsub("%.tl$", ".lua")
         outputs[#outputs + 1] = { path = opts.output .. "/" .. lua_file, text = code .. "\n" }
      else
         io.stderr:write(entry.path, ": cannot generate Lua: ", tostring(gen_err), "\n")
         failed = true
      end
   end
end
if failed then
   os.exit(1)
end
if opts.pin then
   outputs[#outputs + 1] = { path = opts.output .. "/" .. opts.pin, text = string.format("return %q\n", tl.version()) }
end

-- Stage: Writing
for _, output in ipairs(outputs) do
   local fd, open_err = io.open(output.path, "wb")
   if not fd then
      die(open_err)
   end
   fd:write(output.text)
   fd:close()
end
