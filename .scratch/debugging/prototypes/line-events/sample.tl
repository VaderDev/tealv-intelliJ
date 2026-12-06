local record Point
   x: number

   y: number
end
local type Pair = {number, number}
local enum Color
   "red"
   "green"
end

-- a comment line
local function add(a: number, b: number): number
   local sum = a + b

   -- comment inside
   local unused: number
   if sum > 10 then
      sum = sum - 1

   elseif sum > 5 then
      sum = sum + 1
   else
      sum = sum * 2
   end

   for i = 1, 2 do
      sum = sum + i

   end
   local p: Point = {
      x = 1,

      y = 2,
   }
   local s = "a" ..
      "b"
   return sum + p.x
      + p.y

end

local function noreturn(c: Color)
   local x = c

end

local t = {}
function t.method(self: {string:any}): Pair
   return {1, 2}
end

local function oneliner(): number return 1 end

noreturn("red")
print(add(1, 2), add(7, 1), add(30, 0), t.method({}), oneliner())
