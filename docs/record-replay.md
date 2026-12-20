# Record & Replay

## Record & Replay

A driven run can become a regression test. Record the actions while Claude works:

```
fx_record_start(name="checkout")
fx_set_text(selector="nameField", text="Sample Inc.")
fx_assert(selector="nameField", text="Sample Inc.")
fx_click(selector="okButton")
fx_assert(selector="resultLabel", text="Saved")
fx_record_stop(file="fxpilot/checkout.json")
```

Replay the plan against a running app, via the agent or from a normal shell (exit code 0 = pass, 1 = fail):

```bat
java -jar fxpilot.jar --replay fxpilot\checkout.json
java -jar fxpilot.jar --replay fxpilot\checkout.json --port 8766 --delay 500 --continue-on-error
```

Or as an MCP tool: `fx_replay(file="fxpilot/checkout.json")`.

Replay supports variables and CI-friendly reporting:

```bat
java -jar fxpilot.jar --replay fxpilot\checkout.json --var customer="Sample Inc." --retry 3 --screenshot-on-failure --report fxpilot\replay.xml
```

`--var key=value` replaces `${key}` in step arguments, `--retry` retries a failing step, `--screenshot-on-failure` writes `fxpilot/failure-step-N.png`, and `--report` writes a JUnit XML file.

Text entered into a `PasswordField` with `fx_set_text`, `fx_type`, `fx_text` or `fx_exec` is not written to the plan. The recording stores `${<fx:id>}` instead (`${password}` if the field has no usable id, `${password2}` for a second, different text) and lists these names under `secrets`. Secrets in ordinary text fields (a PIN, an API key) are marked by the caller: `fx_set_text(selector="pin", text="4711", sensitive=true)` records `${password}` the same way. A replay without all of them fails before the first step: pass them with `--var password=...` or `fx_replay(variables={"password": "..."})`. The same holds for every other `${name}` in the plan, so a forgotten `--var` never types a literal placeholder into the application.

Check a plan without touching the application, e.g. in a CI job before the app is up:

```bat
java -jar fxpilot.jar --replay fxpilot\checkout.json --dry-run --var customer=x
java -jar fxpilot.jar --replay fxpilot\checkout.json --list-steps
```

`fx_replay` accepts the same as `dryRun` and `listSteps`, and returns its result also as `structuredContent` (`status`, `passed`, `failed`, `durationMs` and the failing steps).

- Recorded are mutating tools (`fx_click`, `fx_set_text`, `fx_select`, `fx_set_value`, `fx_press_key`, ...), `fx_wait_for`, `fx_screenshot_diff` and passing `fx_assert` calls. Reads and plain screenshots are not recorded.
- The plan stores selectors and arguments, not node references, so it survives UI rebuilds as long as the selectors stay valid. If an `fx:id` changes, re-record.
- The `port` argument is not recorded, so one plan runs against any app instance; `--port` overrides the target for replay.
- `fx_robot_click` and `fx_robot_drag` record absolute scene coordinates and are sensitive to window position and display scaling.
- Default delay between steps is 300 ms. Use `--delay 0` / `delayMs: 0` only for fully synchronous UIs.
- Plan format: `{"fxpilot":"<version>","planVersion":1,"name":"...","createdAt":"...","steps":[{"tool":"fx_click","args":{...}}]}`. Plans without `planVersion` (recorded by 1.0 and 1.1) are version 1; a plan with a newer `planVersion` is rejected instead of being half understood.
- **Recordings contain the text you type, including passwords.** Do not record credentials and do not commit plans with sensitive data.

