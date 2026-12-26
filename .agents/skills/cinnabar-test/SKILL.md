---
name: cinnabar-test
description: Test a local Nukkit-MOT server with the Cinnabar Bedrock client. Use for live login, spawn, chunk delivery and chat regression tests, or to reproduce interactions and inspect movement, inventory, mob AI and rendering through Cinnabar MCP. Skip routine Java edits, JUnit runs and work on cinnabar blocks unless client testing is requested.
---

# Cinnabar integration tests

Define the action to observe and the expected result before testing. Use the Go core smoke test for login, spawn, terrain delivery and chat. Use the full client for prediction, input or visual checks. For mob AI, identify the entity, trigger and expected behavior, then observe them with the full client.

## Get Cinnabar

Cinnabar is not vendored. Clone the official source outside this repository; the launcher reads `../cinnabar` by default, and `CINNABAR_DIR` selects another checkout.

```sh
git clone --branch v0.3.5 --depth 1 https://github.com/cinnabar-mc/cinnabar.git ../cinnabar
```

`v0.3.5` targets Bedrock 1.26.70 / wire 2259, matching MOT's `CURRENT_PROTOCOL`; `TestMOTSmoke` passes against it (verified 2026-12-14). A newer checkout must keep `wire_protocol` in `assets/bedrock-target.json` inside MOT's `ProtocolInfo.SUPPORTED_PROTOCOLS` and still compile the probe. [Release builds](https://github.com/cinnabar-mc/cinnabar/releases/latest) are for manual play only: the probe compiles into `core/proxy`, and the full client needs `developer-control` and `cinnabar-mcp` built from source. A source clone contains no Minecraft assets; the client fetches them on first launch only after the user accepts the Minecraft EULA.

## Prepare the local server

Run commands from the Nukkit-MOT root. Keep the reference checkout read-only. Record `git rev-parse --short HEAD` and relevant uncommitted changes in both repositories. Compare `game_version` and `wire_protocol` in Cinnabar's `assets/bedrock-target.json` with MOT's `ProtocolInfo.SUPPORTED_PROTOCOLS` and the login log. Limit conclusions to the versions tested.

Use JDK 21, Python 3, a Go version compatible with Cinnabar's `core/go.mod` ([download](https://go.dev/dl/)), and for the full client the Rust toolchain from `rust-toolchain.toml` ([rustup](https://rustup.rs/)). Rebuild if the source has changed or the JAR's origin is unclear. Stop if the build fails to avoid testing a stale JAR.

```sh
mvn package -Pskip-tests
python3 .agents/skills/cinnabar-test/scripts/run.py
```

The [launcher](scripts/run.py) creates a temporary flat world, disables Xbox authentication and NetherNet, and binds to a random IPv4 loopback port. Keep these settings confined to the disposable server. MOT may still check GitHub for updates at startup. On exit, the launcher stops the Java process, prints the end of the log and removes the temporary world. To retain results, redirect output outside the workspace and check the exit code.

## Evaluate the smoke test

The [Go test](scripts/mot_smoke_test.go) uses `-overlay` to compile into Cinnabar's `core/proxy` test package. It reuses the offline test identity, session bridge and RakNet implementation. The first build may download pinned dependencies. If test helpers or types are missing, check for API changes in Cinnabar's `core/proxy/session_test.go` and `core/proxy/proxy_test.go`.

- Require exit code zero and an explicit `PASS` for `TestMOTSmoke`. Verify the version, player join and chat in MOT's log. A successful build or a `logged in` message alone is insufficient.
- Check for a valid `StartGame`, full 3×3 landing columns around spawn, matching nonempty `SubChunk` responses at section Y=0 for all 16 surrounding columns, `PLAYER_SPAWN` and a chat echo after initialization. The test retries `ChunkNotFound` up to eight times per offset. Report retries and the final outcome separately so first-request failures remain visible.
- On failure, record the last stage reached, missing coordinates, disconnect reason and corresponding server logs. The test checks selected packet decoding and nonempty terrain payloads. Rust rendering, full terrain contents, NetherNet, Microsoft sign-in, NetEase clients and other versions require separate evidence.

## Exercise the full client

Use a separate writable Cinnabar checkout and authorized game assets. Check `docs/agents/client-mcp.md` in that checkout for version-specific requirements. Prepare a client with `developer-control`, the matching `bedrock-core` and `cinnabar-mcp` in the test checkout.

```sh
make play-build PROFILE=dev CLIENT_FEATURES='--features developer-control'
cargo build --locked -p cinnabar-mcp
```

Leave any game asset EULA acceptance decision to the user. If the full client is unavailable, run the core test where applicable and list the interaction checks that remain untested.

1. From the MOT root, run `python3 .agents/skills/cinnabar-test/scripts/run.py --server` with stdin open. Record the address and log path printed after `MOT ready`. Enter MOT console commands such as `list` without a leading slash.
2. From the test checkout, keep a single `target/debug/cinnabar-mcp --repo "$PWD"` stdio session open. Inspect `tools/list` for available tools and arguments. Check each call for errors. Call `launch_client` with `headless: true` and set `CINNABAR_USER_ROOT` in `env` to a fresh temporary directory. No cached account or remote connection is needed.
3. Call `connect` with only `address` set to the reported `127.0.0.1:port`. Avoid `local_server` because it starts Dragonfly. Call `wait_for` first with `{"condition":"in_world","timeout_ms":30000}` and then with `{"condition":{"chunks_loaded":{"radius":1}},"timeout_ms":30000}`. Cross-check `state` against `list` in the MOT console to confirm the player joined the intended server.
4. Capture `state` and server evidence before and after each action. Report client prediction and server confirmation separately.
   - For movement, use `hold` and `release` with `input`. Check the final position and any rubber-banding after release.
   - For inventory changes, choose an input method from `tools/list`, wait for `inventory_settled` and verify item counts.
   - For mob AI, use `summon` in the console as needed. Track the same entity's position and distance to the player, monitor player health and compare with a run without the trigger.
   - For visual checks, save `screenshot` output outside the workspace.
5. On success or failure, call `input` with `{"release_all":true}`, call `quit`, enter `stop` in the MOT console and confirm shutdown. Report the steps, expected and observed results, evidence and gaps in coverage. Keep temporary worlds, user data, logs and game assets out of version control.

## Third-party licensing

[Cinnabar](https://github.com/cinnabar-mc/cinnabar) is an optional external Bedrock client licensed under the [PolyForm Noncommercial License 1.0.0](https://polyformproject.org/licenses/noncommercial/1.0.0). Obtain Cinnabar separately. This skill bundles no Cinnabar binaries or game assets.

The Go overlay compiles the integration test locally with Cinnabar's internal test infrastructure. Use of Cinnabar and the resulting test binary must comply with Cinnabar's license. If you distribute any part of Cinnabar, include the license text or its URL and any `Required Notice:` lines supplied by the licensor. Contact the Cinnabar maintainers for a commercial license.

The Nukkit-MOT license grants no additional rights to Cinnabar or its components.
