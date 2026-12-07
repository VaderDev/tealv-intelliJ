package com.vaderdev.teal.server

import com.vaderdev.teal.TealLuaRuntime
import org.junit.jupiter.api.Assumptions.assumeTrue

/** The runtime the plugin would start the server with, found the same way; skips the calling test without one. */
fun luaRuntime(): TealLuaRuntime.Runtime {
    val result = TealLuaRuntime.resolve()
    assumeTrue(result is TealLuaRuntime.Result.Found, "no usable lua here ($result); skipping")
    return (result as TealLuaRuntime.Result.Found).runtime
}
