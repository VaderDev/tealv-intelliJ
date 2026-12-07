-- Unit tests for paths.tl and uri.tl as a native Windows Lua sees them, run by
-- TealServerLuaTest as `lua paths_test.lua <server scripts dir> <empty temp dir>`
-- on any OS. Exits non-zero on the first failure, printing which check failed.

local scripts = arg[1]
package.path = scripts .. "/?.lua;" .. package.path

-- Both modules read the separator from package.config's first character at
-- load time, so this makes them behave as on Windows.
package.config = "\\" .. package.config:sub(2)
local paths = require("paths")
local uri = require("uri")

local function eq(name: string, expected: any, actual: any)
   if expected ~= actual then
      io.stderr:write("FAIL: ", name, " -- expected ", tostring(expected), ", got ", tostring(actual), "\n")
      os.exit(1)
   end
   print("ok: " .. name)
end

eq("windows detected", true, paths.WINDOWS)
-- A URI path must compare equal to the same file as `dir /s /b` lists it.
eq("uri to native path", "C:\\Users\\a b\\x.tl", uri.to_path("file:///C:/Users/a%20b/x.tl"))
eq("native path to uri", "file:///C:/Users/a%20b/x.tl", uri.from_path("C:\\Users\\a b\\x.tl"))
eq("config entry joins natively", "C:\\p\\build\\gen", paths.join("C:\\p", "build/gen"))
eq("absolute drive entry kept", "D:\\x", paths.join("C:\\p", "D:/x"))
eq("rooted entry kept", "\\x", paths.join("C:\\p", "/x"))
-- LSP4IJ sends the project root as "file:///C:/p/".
eq("root uri loses its trailing slash", "C:\\p", paths.directory(uri.to_path("file:///C:/p/")))
eq("drive root keeps its separator", "C:\\", paths.directory("C:\\"))
eq("bare drive gets one", "C:\\", paths.directory("C:"))
