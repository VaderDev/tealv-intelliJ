local enum Mood
   "calm"
   "angry"
end

local record Counter
   name: string
   hits: integer
   mood: Mood
end

local record util
   Counter: Counter
end

function util.new(name: string): Counter
   return { name = name, hits = 0, mood = "calm" }
end

function util.bump(c: Counter, by: integer): integer
   local total = c.hits
      + by
      + (c.mood == "angry" and 10 or 0)
   c.hits = total
   if total > 3 then
      c.mood = "angry"
   end
   return total
end

return util
