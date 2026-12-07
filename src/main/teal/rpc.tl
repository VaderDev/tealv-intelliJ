-- LSP stdio framing (`Content-Length: N\r\n\r\n<N bytes of JSON>`) on top of
-- blocking reads from stdin. The server handles one message at a time, so
-- there is no reader thread and no queue.

local json = require("json")

local record rpc
   -- A JSON-RPC request or response id.
   type Id = integer | string

   -- A request a handler declines on purpose; the client shows `message` as is.
   record Refusal
      code: integer
      message: string
   end
end

-- LSP's RequestFailed: the request was valid, the server can't do it.
local REQUEST_FAILED = -32803

-- Every refusal raised, so one tells apart from any other error value.
local refusals: {any:boolean} = setmetatable({}, { __mode = "k" })

local input, output = io.stdin, io.stdout

-- A native Windows Lua (paths.WINDOWS) has stdout in text mode, which writes
-- every "\n" as "\r\n", and plain Lua can't switch it to binary. There "\n" is
-- what puts LSP's "\r\n" on the wire; "\r\n" would arrive as "\r\r\n".
-- MSYS2/Cygwin builds write bytes as they are. The JSON body has no raw
-- newline, so only the header is affected.
local EOL = require("paths").WINDOWS and "\n" or "\r\n"

-- Returns the decoded message, or nil at end of input.
function rpc.read(): any
   local length: integer
   while true do
      local line = input:read("*l")
      if line == nil then return nil end
      line = line:gsub("\r$", "")
      if line == "" then break end
      local value = line:match("^[Cc]ontent%-[Ll]ength:%s*(%d+)")
      if value then length = tonumber(value) as integer end
   end
   if not length then return nil end
   local body = input:read(length)
   if body == nil or #body < length then return nil end
   return json.decode(body)
end

function rpc.write(message: {string:any})
   message.jsonrpc = "2.0"
   local body = json.encode(message)
   output:write("Content-Length: ", #body, EOL, EOL, body)
   output:flush()
end

function rpc.respond(id: rpc.Id, result: any)
   rpc.write({ id = id, result = result == nil and json.null or result })
end

function rpc.respond_error(id: rpc.Id, code: integer, message: string)
   rpc.write({ id = id, error = { code = code, message = message } })
end

-- Ends the request being handled with an error response carrying `message`;
-- the dispatcher catches it (rpc.refusal) instead of logging a crash.
function rpc.refuse(message: string, code?: integer)
   local refusal: rpc.Refusal = { code = code or REQUEST_FAILED, message = message }
   refusals[refusal] = true
   error(refusal, 0)
end

-- The refusal an error value carries, or nil for any other error.
function rpc.refusal(err: any): rpc.Refusal
   return refusals[err] and err as rpc.Refusal or nil
end

function rpc.notify(method: string, params: any)
   rpc.write({ method = method, params = params })
end

local last_request_id = 0

-- Sends a request to the client. Its response arrives as an ordinary message,
-- one without a method.
function rpc.request(method: string, params?: any)
   last_request_id = last_request_id + 1
   rpc.write({ id = last_request_id, method = method, params = params })
end

return rpc
