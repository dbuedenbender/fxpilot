# ControlsFX sampler with FxPilot

The ControlsFX sampler (FXSampler with the ControlsFX samples) is the showcase of the most widely used JavaFX
control library. It is a useful second target besides the FxPilot demo, because nobody wrote it with FxPilot in
mind: its controls have no `fx:id`s, the navigation is a TreeView of model objects, it uses custom controls
(`ToggleSwitch`, `CheckListView`, `ListSelectionView`, `TableView2` with nested columns), anonymous subclasses,
JavaFX and ControlsFX dialogs and a wizard, and it runs fully on the module path.

The sampler is **not part of the FxPilot distribution**. The build scripts download it and JavaFX 17 from Maven
Central at pinned versions with a checked SHA-256 and assemble it locally.

## Licenses

- ControlsFX, ControlsFX samples and FXSampler: BSD 3-Clause license (see the poms on Maven Central).
- OpenJFX: GPL v2 with the Classpath Exception.

Check these terms yourself before you pass the downloaded jars on to others. The scripts only fetch them for local
use.

## Build

Needs only network access to Maven Central; nothing is compiled.

```bat
examples\third-party\controlsfx\buildControlsFX.bat
```

```sh
examples/third-party/controlsfx/buildControlsFX.sh
```

The argument selects the JavaFX platform: `win` (default of the `.bat`), `linux`, `linux-aarch64`, `mac` or
`mac-aarch64`; the `.sh` detects it. The result is `build/lib/` (ControlsFX 11.2.2, the samples, FXSampler 1.0.11),
`build/javafx/` (JavaFX 17.0.21 base, graphics, controls, media and web for the platform) and the java argument file
`build/controlsfx.args` with the module path, the `--add-exports` ControlsFX needs and the main module.
`build/buildControlsFX.log` records the last Windows run.

On Windows the PowerShell scripts `buildControlsFX.ps1`, `startControlsFX.ps1` and `testControlsFX.ps1` do the work.
Each has a `.bat` file of the same name that starts it with `-ExecutionPolicy Bypass` and passes the arguments on,
so the scripts also run where the execution policy is `AllSigned` and *Run with PowerShell* refuses unsigned
scripts. Double-click the `.bat` files: the window stays open after the build, after the test summary, and for
`startControlsFX.bat` when the sampler fails. Explorer passes on the environment it started with, so the scripts
read missing variables such as `JAVA_HOME` from the registry. They are tested with Windows PowerShell 5.1.

The `.sh` passes `--ssl-revoke-best-effort` to the curl of Git for Windows, whose certificate revocation check
fails behind many company proxies (`CRYPT_E_REVOCATION_OFFLINE`); the SHA-256 check protects the downloads either
way.

## Run with the agent

Any Java 11 or newer runtime works (JavaFX 17 needs 11). On Windows `startControlsFX.bat` starts it read-only on
port 8767:

```bat
examples\third-party\controlsfx\startControlsFX.bat -Java C:\path\to\jdk-11\bin\java.exe -FxPilotJar C:\FxPilot\fxpilot.jar
```

Without `-FxPilotJar` it uses `target\fxpilot.jar` of a source build. `-Port` and `-ReadOnly false` change port and
mode. Each parameter can also come from an environment variable: `JAVA`, `FXPILOT_JAR`, `FXPILOT_PORT`,
`FXPILOT_READONLY`. `FXPILOT_READONLY=true` wins over `-ReadOnly false`. Elsewhere, the same call by hand:

```sh
java -javaagent:fxpilot.jar=port=8767,token=auto -Dfxpilot.readonly=true @examples/third-party/controlsfx/build/controlsfx.args
```

Port 8767 keeps it apart from the demo on 8765; pass `port=8767` to the fx tools. Then ask the agent, for example:
*"Call fx_health on port 8767, search the ControlsFX sampler for ToggleSwitch and switch the first one on."*

## Plans

The plans need actions, so start with `-ReadOnly false`. They leave the sampler as they found it and can run in any
order.

| Plan | What it does |
|---|---|
| `plans/controlsfx-navigation.json` | Filters the sample tree with the search field, opens ToggleSwitch, switches between the Sample and Source tabs and clears the filter |
| `plans/controlsfx-toggle-switch.json` | Switches ToggleSwitch controls on and off and checks the disabled one |
| `plans/controlsfx-checked.json` | CheckListView: checks items in the list and through the sample's own check box, reads the "Checked items" label |
| `plans/controlsfx-list-selection.json` | ListSelectionView: moves one item, then all items to the target list and back |
| `plans/controlsfx-textfields.json` | Clearable text and password fields (`--var-env password=NAME`), their clear buttons, "Toggle Editable" |
| `plans/controlsfx-tableview2.json` | TableView2 with the nested "Full Name" header: selects rows by content and index, switches the data off and on |
| `plans/controlsfx-dialogs.json` | JavaFX information, confirmation and text input dialogs |
| `plans/controlsfx-login.json` | ControlsFX login dialog with user name and password (`--var-env password=NAME`) |
| `plans/controlsfx-wizard.json` | ControlsFX linear wizard: fills the first page, pages through and finishes |

`SKILL.md` collects the selectors per sample and the pitfalls for agents.

```bat
java -jar fxpilot.jar --replay examples\third-party\controlsfx\plans\controlsfx-tableview2.json --port 8767
```

`testControlsFX.bat` starts a fresh sampler with actions enabled, replays all plans, stops it again and exits with
0 only when every plan passed. `-Java` (or `JAVA`) selects the runtime for the sampler (Java 11 or newer),
`-ReplayJava` (or `FXPILOT_JAVA`, else `JAVA_HOME`) the Java 11+ runtime for the replay, `-Password` (or
`TEST_PASSWORD`, else `secret`) the value of `${password}`:

```bat
examples\third-party\controlsfx\testControlsFX.bat -Java C:\path\to\jdk-11\bin\java.exe -ReplayJava C:\path\to\jdk-11\bin\java.exe
```

All nine plans passed three times in a row with the sampler on Java 21 and once on Java 25 (Windows, FxPilot 1.2.0).

The plans match JavaFX's English button labels in the wizard (`Next`, `Finish`). `startControlsFX.ps1` and
`testControlsFX.ps1` therefore start the sampler with `-Duser.language=en -Duser.country=US`, so the plans pass on a
non-English system as well. Start the sampler the same way when you replay the plans by hand.

## What the sampler shows about FxPilot

Writing the plans found six gaps in FxPilot, all fixed in 1.2.0 (see the changelog): ToggleSwitch could not be
switched with `fx_set_checked`, a type selector missed anonymous subclasses such as the second wizard page, tables
with nested column headers read `null` for the group column, a TableView whose items were switched off to `null`
caused an internal error, `fx_assert rowCount` and `selectedIndex` did not work on ListView and TabPane, and
`fx_window action=accept` right after a dialog opened could still land on the main window.

What stays a property of the application, and how the plans deal with it:

- The sample tree holds model objects, so `fx_select` on the TreeView by value does not work (`toString()` is
  `fxsampler.model.EmptySample@6b1d76b6`). The plans filter the tree with the search field (`.search-box`) and
  click the cell by its text, or select the visible row by index.
- Tree cells are reused by the virtual flow, so the order of the `TreeCell` matches is not the order on screen:
  `nth=last` picked the "Dialogs" category instead of the "Dialogs" sample in a fresh sampler.
- The tab of the last sample stays selected when you open another one; with "Source" selected the sample's
  controls are not in the scene graph. Every plan selects the "Sample" tab first.
- The wizard's finish button is labelled `"Finish "` with a trailing space, and selectors are trimmed, so
  `text=Finish ` finds nothing; use `text*=Finish` or `fx_window action=accept`.
