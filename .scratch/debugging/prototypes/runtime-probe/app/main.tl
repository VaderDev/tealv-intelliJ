local util = require("src.game.util")

local c = util.new("probe")
for i = 1, 5 do
   local total = util.bump(c, i)
   print(i, total, c.mood)
end
