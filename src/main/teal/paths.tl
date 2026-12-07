-- Filesystem paths inside the server are native: "\" separators on a native
-- Windows Lua, "/" elsewhere. `dir` and tl's module search produce that form,
-- so paths from URIs and config entries convert on the way in; mixed forms
-- name the same file but compare unequal.

local record paths
   -- package.config's first line: "\" on a native Windows build (MSYS2 and
   -- Cygwin builds say "/").
   SEP: string
   WINDOWS: boolean
end

paths.SEP = package.config:sub(1, 1)
paths.WINDOWS = paths.SEP == "\\"

-- "C:/p/build" -> "C:\p\build" on Windows; unchanged elsewhere.
function paths.native(p: string): string
   if paths.WINDOWS then return (p:gsub("/", "\\")) end
   return p
end

-- What paths compare by: Windows names ignore case, a URI may spell the drive
-- "d:" for "D:", and tl joins a dotted module's path with "/" ("C:\p\a/b.tl").
function paths.key(p: string): string
   p = paths.native(p)
   return paths.WINDOWS and p:lower() or p
end

-- A directory without trailing separators: "/p/" -> "/p", "C:\p\" -> "C:\p".
-- A filesystem root keeps its own ("/", "C:\"). LSP4IJ ends every directory
-- URI with "/", and `dir .. SEP .. name` must not double it.
function paths.directory(p: string): string
   local trimmed = p:gsub("[/\\]+$", "")
   if trimmed == "" or trimmed:match("^%a:$") then return trimmed .. paths.SEP end
   return trimmed
end

-- `b` under `a`, unless `b` is absolute. Config entries are written with "/"
-- ("build/out") and come back native.
function paths.join(a: string, b: string): string
   b = paths.native(b)
   if b:match("^[/\\]") or b:match("^%a:[/\\]") then return b end
   return a .. paths.SEP .. b
end

return paths
