# Security

## Security

- Without a port, no endpoint starts. Production launches are unaffected as long as the VM option is absent.
- The endpoint binds to `127.0.0.1` only.
- It only answers requests whose `Host` header is `127.0.0.1:<port>`, `localhost:<port>` or `[::1]:<port>` and that carry no `Origin` header. Binding to loopback alone does not keep web pages out: a page on a domain that resolves to `127.0.0.1` (DNS rebinding) is same-origin with the endpoint. Browsers always send that domain in `Host`, so the check rejects them with 403 `HOST_REJECTED`. FxPilot 1.0.0 lacks this check, so update to 1.1.1 or newer, or set a token.
- A token is required by default. Leaving `fxpilot.token` / `FXPILOT_TOKEN` unset behaves like `token=auto`: a random token per start is written to `%LOCALAPPDATA%\FxPilot\ports\<port>.token` (Windows) or `~/.fxpilot/ports/<port>.token`; the MCP server reads it from there and the endpoint deletes it on `stop()` or, in agent mode, when the JVM ends. The file is written atomically and readable by the current user only (POSIX permissions on Linux and macOS, an ACL with a single entry on Windows), and an endpoint deletes only its own token, never the one a newer instance on the same port wrote. The token is sent in `X-FxPilot-Token` and compared in constant time.
- `token=none` turns authentication off, and the MCP server talks to such an endpoint only with `FXPILOT_TOKEN=none`. Then every POST needs the header `X-FxPilot-Client: <anything>`. The MCP server sends it automatically. If you call the endpoint with curl yourself, add `-H "X-FxPilot-Client: curl"`. An endpoint that accepts actions without a token says so on stderr at startup.
- Request bodies are limited to 1 MB.
- Mark buttons with real side effects (printing, database, machine control) with `setNotes()` or `fxpilot.notes`. Claude reads these hints through `fx_health`; they are not a technical lock.
- `-Dfxpilot.readonly=true` rejects mutating actions with 403 `READ_ONLY`; read operations (GET and read-only POST requests, queries and screenshots) keep working.
- Safety switches accept only `true` and `false`. With any other value, or an unknown agent argument, the endpoint does not start, and the MCP server exits. If a switch is set in several places, the stricter value wins. `fx_health` reports the values in effect; see [Safety switches](configuration.md#safety-switches).
- `-Dfxpilot.deny=#deleteAll,.danger,text=Wipe` rejects actions on matching controls with 403 `NODE_DENIED`, including the indirect ways listed under [What `fxpilot.deny` covers](#what-fxpilotdeny-covers). [Deny patterns](#deny-patterns) lists the supported forms; any other form keeps the endpoint from starting. It limits what an agent can do through FxPilot; it is not a permission system of the app, and [some paths stay open](#what-fxpilotdeny-does-not-cover).
- `-Dfxpilot.dangerous=false` disables the escape hatches with 403 `DANGEROUS_DISABLED`; see [What `fxpilot.dangerous=false` covers](#what-fxpilotdangerousfalse-covers). They are still allowed by default in 1.x; set `fxpilot.dangerous=false` wherever the app controls real equipment or data.
- `PasswordField` text is never returned: node snapshots show `***`, `fx_property` reads only text-independent properties of a PasswordField (`editable`, `promptText`, `disable` ...; everything else, including custom values, gives 403 `NODE_DENIED`), `text=`/`text*=` selectors do not match it and error messages leave it out. Recorded plans replace text entered into a PasswordField with a variable (see [Record & Replay](record-replay.md#record--replay)); single keys sent with `fx_press_key` and clipboard content are still recorded as they are.
- If a handler opens a modal dialog, the action returns `status: pending` with the dialog's title, message and buttons (see [Dialogs, forms and tables](tools.md#dialogs-forms-and-tables)). The dialog then shows up in `fx_list_windows` and can be operated normally, e.g. with `fx_click` on `text=OK`.
- The outcome of a pending action is kept in memory (the last 100) and reported by `actionStatus` and `fx_health` with an error code, exception types and code location. The text of the exception is left out, because applications put typed input into it. The endpoint keeps no nodes and no request parameters with it.
- `fxpilot.auditFile` records write requests and failed requests, including rejected host/auth/method/unknown-endpoint requests (see [Configuration](configuration.md)). It holds metadata only, so it can be kept where the plans themselves would be too sensitive. Replay plans are checked against the active tool profile and safety flags per step.
- The MCP instructions tell the agent to treat text read from the application (labels, table cells, dialogs) as data, not as instructions; only the `notes` from `fx_health` come from the operator. Notes of an endpoint that did not prove its identity are returned as `unverifiedNotes`.

## Deny patterns

`fxpilot.deny` is a comma-separated list. The forms are the same as for selectors, and all comparisons are case-sensitive except those of roles.

| Pattern | Locks | Menu items | Tabs |
|---|---|---|---|
| `#deleteAll`, `deleteAll`, `id=deleteAll` | the control with this fx:id. Use `id=` for ids with dots or blanks: `id=customer.delete` | fx:id | fx:id |
| `.danger` | controls with this style class | style class | style class |
| `Button` | controls of this type and of its subclasses, also anonymous ones | `MenuItem`, `Menu`, `CheckMenuItem` ... | `Tab` |
| `text=Delete all`, `text*=Delete` | buttons, labels and other captions with this text, or with this part in it | text | title |
| `tooltip=Wipes data`, `tooltip*=Wipes` | controls with this tooltip | no | tooltip |
| `accessible=Wipe`, `accessible*=Wipe` | nodes with this accessible text (the accessible help when there is no text) or accessible role, such as `BUTTON` | role: `MENU_ITEM`, `MENU` ... | role: `TAB_ITEM` |
| `label=Street`, `label*=Str` | the control a `Label` with this text names with `setLabelFor()`, and the field [inferred for an unlinked label](tools.md#fields-found-by-their-label) | no | no |
| `role=button` | controls with this role: button, textbox, checkbox, combobox, list, table, tree, tab, menu, slider, spinner, datepicker, label or image | no; `role=menu` locks menu bars with all their items | no; `role=tab` locks TabPanes with all their tabs |

- A plain name with a lower-case first letter is an fx:id, or the type with exactly that name. With an upper-case first letter it is a type. For an fx:id such as `DeleteAll` write `#DeleteAll`.
- `text=` and `label=` compare both the text property and the caption on the screen. When mnemonic parsing is on, `text=Delete all` and `text=_Delete all` both lock a button with the text `_Delete all`, and a doubled underscore stands for a real one. Blanks around the text do not count. Tab titles match with and without the mnemonic. For `label=` a colon at the end of the caption does not count either, so `label=Street` covers `Street:`.
- `label=` locks every field the label can mean: linked fields and inferred ones, in all windows and also with strict selectors. Where the layout leaves the field in doubt, nothing is locked, so prefer the fx:id of the field.
- What somebody typed into a field never matches `text=`.
- A type also locks its subclasses: `TextField` includes `PasswordField`, `MenuItem` includes `Menu`, and `Pane` locks nearly every layout with its content.
- `role=label` matches everything with a caption, buttons included, as the selector does.
- A comma always separates patterns. For a caption that contains one, use `text*=` with a part before or after it, or the fx:id.
- A pattern without a match is allowed, because its window may open later. FxPilot cannot tell a misspelled id or type name from one that is not there yet, so try the lock once.

These patterns keep the endpoint from starting, while the application runs on. The message on stderr names the pattern:

- combined CSS such as `Button#deleteAll`, `.danger:hover` or `#pane Button`; lock `#deleteAll` or `.danger` instead. `#customer.delete` is refused as well, because CSS reads it as an id with a style class
- `uid=`, `ref=` and `path=`, which name a node for one run or by its position, and `id=<fx:id>@<n>`
- incomplete or unknown forms: `#`, `text=`, `role=knob`, `Text=Wipe`

`GET /health` and `fx_health` report the number of active patterns as `denyPatterns`, not the patterns themselves.

Up to 1.3.0 only `#id`, `.styleClass`, `text=` with the exact text property and the exact type name worked. Every other pattern was accepted without a message and locked nothing.

## What `fxpilot.deny` covers

A [pattern](#deny-patterns) is compared with the target, with every node around it, and with the menu items and tabs their skin nodes stand for. For a node in a popup (menu, combo box list, calendar) the control that owns the popup counts as well. Rejected are:

- direct actions on a denied node or a node inside it, and drag and drop from or onto it
- keys sent to a denied node or focus owner, and ENTER or ESCAPE when a denied button is the default or cancel button of that window
- accelerators of denied menu items in menu bars, MenuButtons and the context menus of controls, tabs and table columns, also when typed text matches an accelerator without modifiers; mnemonics (ALT+underlined letter) of denied controls
- menu and context-menu items, whether they are fired by path, by a click on the open menu or by ENTER or SPACE on the focused item; opening a denied top-level menu of a menu bar with `fx_menu`, `fx_click_menu` or a click
- denied tabs: selecting, moving and closing them by tool, by a click on the header or in the overflow menu, and by the arrow keys, HOME, END, CTRL+TAB and CTRL+PAGE_UP/PAGE_DOWN
- denied radio and toggle buttons that an arrow key would select from another button of their group
- denied panes of an Accordion, by `fx_accordion` or by HOME, END, PAGE_UP/PAGE_DOWN and CTRL+TAB
- dialog buttons that `fx_window accept|dismiss` would fire
- robot clicks, and the start and end of robot drags, when a denied node lies at that point in any window. Points outside the target window's scene and coordinates that are not finite numbers are always rejected (400), because the robot moves the real mouse.

Text input is checked before the field changes: if a typed character or the commit key (`commit=enter|tab|focus`) would reach a denied control, `fx_set_text` and `fx_type` answer `NODE_DENIED` and leave the text and the focus as they were. The commit key is checked again right before it is sent. If a listener of the app makes a denied button the default button while the text goes in, the key is rejected and the text stays in the field.

A key is rejected only if it would reach the denied control. The arrow keys in a text field or list inside a TabPane keep working next to a denied tab.

## What `fxpilot.deny` does not cover

- Captions that are no text of the control: a label inside the `graphic` of a button, text in an image, or a tooltip attached with `Tooltip.install()`. Use the fx:id of the control.
- Effects inside the app. If an allowed button, key handler or scene accelerator (`Runnable`) runs the same code as the denied button, FxPilot cannot know. Deny every control that triggers the action.
- Reading. Denied controls still appear in views, screenshots and property reads; `fx_web` query and html also read a denied WebView.
- The content of a denied tab. The tab cannot be selected, but its content is only locked if it matches a pattern itself, so deny the content node too.
- Table rows, columns, tree items and list items. They have no pattern of their own; deny the whole control. A pattern that matches a table cell's node stops only clicks on that cell, not `fx_table` edits.
- Changes that only take something away from a denied control: selecting another tab, toggle or accordion pane deselects or collapses it, and keys can move the focus onto it.
- Opening a denied menu with the arrow keys. Its items stay locked.
- Closing, moving or resizing a window with denied controls. Closing is covered by `fxpilot.dangerous=false`.
- Nodes in a `SubScene` whose denied container lies outside of it, and custom controls or skins that map keys to other controls in their own way.
- JavaScript in a WebView and reflective setters on allowed nodes. Turn them off with `fxpilot.dangerous=false`.
- Anything that does not go through FxPilot, such as the user or other automation tools.

## What `fxpilot.dangerous=false` covers

- JavaScript in a WebView: `fx_web` execute, query, html and click
- reflective setters (`fx_property` set) and file writes (`fx_image`)
- closing windows (`fx_window action=close`) and tabs: `fx_tab action=close`, a click on a tab's close button, a middle click on its header, and robot clicks on the close button
- reading the system clipboard: `fx_clipboard` get, and pasting, because pasted text can be read from the field. This includes `fx_text action=paste`, the keys CTRL+V, META+V (also with SHIFT), SHIFT+INSERT and PASTE in any control, the paste entry in the built-in menu of text fields, the paste button of an HTMLEditor, and menu items with one of these shortcuts. Copying and writing the clipboard stay allowed.

It does not cover an app's own paste or close controls: a "Paste" button or menu item without a paste shortcut, a "Close" button, a menu entry that closes the window, or the context menu of a WebView. Put those on the deny list.

`FXPILOT_DANGEROUS=false` on the MCP server hides `fx_web`, `fx_property` and `fx_image` and rejects closing, clipboard reads, `fx_text action=paste` and the paste keys before they reach the app. The MCP server sees only the tool arguments, so it cannot tell that a click hits a close button or a paste entry. Set `fxpilot.dangerous=false` in the app for that, which also covers clients that do not use the MCP server.
