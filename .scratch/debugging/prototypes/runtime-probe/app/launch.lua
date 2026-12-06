-- Usage, from this folder: lua launch.lua <folder with emmy_core> <folder with tl.lua>
local emmy_dir, tl_dir = assert(arg[1], "emmy_core folder"), assert(arg[2], "tl.lua folder")
package.cpath = emmy_dir .. "/?.dll;" .. emmy_dir .. "/?.so;" .. emmy_dir .. "/?.dylib;" .. package.cpath
package.path = tl_dir .. "/?.lua;" .. package.path

local dbg = require("emmy_core")
-- Not "localhost": emmylua_dap turns that into [::1], emmy_core binds whatever localhost resolves to first.
dbg.tcpListen("127.0.0.1", 9966)
print("waiting for the debug adapter on 127.0.0.1:9966")
dbg.waitIDE()

require("tl").loader()
require("main")
