---
name: mcpywrap-test
description: Test Nukkit-MOT with a NetEase Minecraft China development client via mcpywrap (mcpy). Use for live login and spawn checks, reproducing player or UI interactions, inspecting server-delivered packs, screenshots and two-player sync. 中文触发：网易客户端进服测试、中国版真机联调、用 mcpy 复现交互。Skip routine Java edits, protocol review and standalone Addon packaging.
---

# NetEase client tests with mcpywrap

Choose the observable result first. Use the smoke test for a fresh MOT build, or keep a client connected for interactions. For an existing test server use its authorized endpoint directly. Use `mcpy connect` for MOT. `mcpy run` normally opens a local game world.

## Prepare the client

Use Python 3.9+ and the full [mcpywrap CLI](https://github.com/EaseCation/mcpywrap) on PATH. Install with `uv tool install mcpywrap` or `python -m pip install mcpywrap` in a virtual environment if needed. An activated source installation works too. No source checkout, Addon project or separate skill installation is required.

```sh
mcpy --version
mcpy --local doctor --capabilities --json
mcpy connect --help
```

Check for `network-sessions`, client Python (`py`), `--player-name` and `--background`. The game needs a graphical session and GPU even in background mode. Use authorized game resources. The skill includes no client binaries, assets or credentials.

- Windows uses the MC Studio development engine. Check `mcpy --local doctor --json`.
- Apple Silicon macOS uses the launcher and developer APK. Check `mcpy --local engine doctor --json`. First use may download large resources. Prepare them separately with `mcpy --local --non-interactive engine install --json` if needed.
- For a configured Windows worker, replace `--local` throughout the manual workflow with `--remote <worker-http-url>`. Use a test server reachable from the worker. Its loopback address belongs to the worker. Keep the disposable server on loopback.

## Verify login and spawn

Run from the MOT root with JDK 21. Rebuild after source changes and stop on build failure. On Windows use the installed Python 3 command in place of `python3`.

```sh
mvn package -Pskip-tests
python3 .agents/skills/mcpywrap-test/scripts/run.py
```

The [launcher](scripts/run.py) uses the Maven shaded JAR, a temporary flat world and a random loopback UDP port. It enables `netease-settings.client-support` and `only-allow-netease-client` in the temporary `nukkit-mot.yml`, disables NetherNet and Xbox authentication, and connects a background offline player. Keep these settings confined to the disposable server. MOT may still check for updates.

Require exit code zero and `PASS NetEase join and client HUD`. Check the MOT login line for the actual protocol and NetEase version. The launcher waits for `MotProbe joined the game`, a valid client level ID and `hud_screen`, then stops the session and server. Neither `running` nor the MOT player list alone proves spawn. This covers one development client and one protocol. Account login, pack contents and gameplay need separate checks.

## Reproduce an interaction

1. For a temporary MOT server run `python3 .agents/skills/mcpywrap-test/scripts/run.py --server` with stdin open. Use the address and log printed at readiness. Enter console commands such as `list` without a slash. For an existing server skip the launcher and keep its configuration unchanged.
2. Create an empty session directory outside the repository. Substitute its absolute path, the game host and UDP port below. Keep the same route and directory for every command. Save the returned `session` as `<sid>`. Check exit codes and JSON `ok`, `error` and `hint`.

```text
mcpy --local --project "<dir>" --non-interactive connect <host> --port <port> --background --detach --json
mcpy --local --project "<dir>" --non-interactive status --session <sid> --json
mcpy --local --project "<dir>" --non-interactive logs --session <sid> --source game --tail 100 --json
```

3. Wait for the MOT join message and check the HUD. After loading, install the session's temporary debugging tools once. Query supported actions and observe before sending input. For example, on clear terrain record the position, walk briefly and check again after release.

```text
mcpy --local --project "<dir>" --non-interactive runtime install --session <sid> --json
mcpy --local --project "<dir>" --non-interactive runtime input capabilities --session <sid> --json
mcpy --local --project "<dir>" --non-interactive runtime input observe --session <sid> --json
mcpy --local --project "<dir>" --non-interactive runtime input key W --duration-ms 500 --session <sid> --json
mcpy --local --project "<dir>" --non-interactive runtime input status --session <sid> --operation <operation_id> --details --json
```

4. Poll the original operation to a terminal state, then repeat `observe`. Compare client observations with server evidence or another player's view. Report rubber-banding or missing confirmation. For other tasks use these checks.

- **UI and rendering** — Refresh the UI snapshot after each screen change. Capture the game with `screenshot --session <sid> --background-only --output "<new.png>" --json` using the same global options.
- **Resource packs and Mod events** — Connect to a test server serving the intended packs. Check the pack version, client initialization logs and the corresponding MOT event or visible effect. Reconnect after a server pack change. Network sessions do not deploy local Addons. Use `runtime py --side client --session <sid> --file "<probe.py>" --json` for client diagnostics only.
- **Two players** — When supported locally, add `--clients 2` to `connect`. Save the group and both member IDs even on partial failure. Check `status --group <group> --json`, distinct players in MOT and the effect on the second client. Target individual sessions for input and screenshots.

## Recover and finish

- If login fails, compare the engine version and MOT login or disconnect log with the NetEase entries in `GameVersion.java` and the server protocol range. Use `logs` with `--source engine` or `--source worker` for startup failures.
- On a lost launch response or unconfirmed stop, use `status --list --json` with the printed project directory and original route. Recover the session before retrying. For uncertain input query the original operation ID.
- Release active input with `runtime input stop --session <sid> --json`. Stop only sessions created for this test with `stop --session <sid> --json` or `stop --group <group> --json`. Confirm exit before deleting temporary client data. Enter `stop` in the disposable MOT console. Its world and log are removed on exit.
- Report build, CLI, engine, protocol, steps, observed results and untested cases. Redact machine paths, session IDs, addresses and credentials from shared evidence. Keep captures and logs outside Git.
