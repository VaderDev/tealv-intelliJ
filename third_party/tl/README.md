# tl 0.24.8

The Teal compiler, vendored so building needs no LuaRocks. MIT, see [LICENSE](LICENSE).

| File | Role | sha256 |
|------|------|--------|
| `tl.lua` | the library `scripts/teal-build.lua` runs; also shipped as the server's `bundled/tl.lua` | `ddb28d177f057ebe4face7aa69d92e9f8ad9bd17004fa88c53ec9370f1862c29` |
| `tl.tl` | its Teal source: what `require("tl")` in the server is type-checked against | `da394a0520fd359354bdfac8d1d023471f4dcc0babb574392fc5795eb1b94ffb` |
| `LICENSE` | | `fd7197574a01768847524cdec0c80bdc3b48c22b2057c854adab6b385b3ee69f` |

Source: tag [v0.24.8](https://github.com/teal-language/tl/tree/v0.24.8) of
https://github.com/teal-language/tl, fetched byte for byte from
`https://raw.githubusercontent.com/teal-language/tl/v0.24.8/<file>`. `.gitattributes` keeps git
off their line endings.

The vendored version is also the minimum `tl` the server accepts from a user's installation
(the generated `tl_pin.lua`).

## Updating

1. Replace the three files with the ones from the new tag; update this README (version, URLs, sha256).
2. `./gradlew test buildPlugin`.
3. Fix whatever the new type report breaks in `src/main/teal/`.
