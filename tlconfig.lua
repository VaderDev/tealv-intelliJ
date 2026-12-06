-- Build config for the Teal server (ADR 0002). `./gradlew` compiles with
-- scripts/teal-build.lua, which takes its compiler options from here, and the
-- Teal server reads it when this repo is open in the IDE. source_dir and
-- build_dir are for the IDE; they mirror compileTeal in build.gradle.kts.
return {
   source_dir = "src/main/teal",
   build_dir = "build/generated/teal/teal-server",
   -- The vendored tl.tl types require("tl"); no rock provides it.
   include_dir = { "third_party/tl" },
   -- Plain Lua 5.1 runs on every interpreter the server supports (5.1 to 5.5,
   -- LuaJIT) without compat53.
   gen_target = "5.1",
   gen_compat = "off",
   warning_error = { "branch", "debug", "hint", "redeclaration", "unknown", "unread", "unused" },
}
