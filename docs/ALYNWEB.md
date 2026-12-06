# AlynWeb — architecture & protocol

Server-driven HTML/CSS/JS UI for the Alyn SA-MP Mobile Android client
(SA-MP 0.3.7 servers). It replaces what samp-cef does on Windows desktop,
but tuned for Android:

| | samp-cef (desktop) | AlynWeb (this client) |
|---|---|---|
| Renderer | bundled CEF (Chromium), off-screen software | system WebView, hardware-composited overlay |
| APK size | +100–300 MB | +0 MB |
| Transport | custom packets | custom RakNet RPCs (208/209) on the existing connection |
| Platform | Windows x86 | Android armv7/arm64 |

## 1. Components

```
┌─────────── SA-MP 0.3.7 server ───────────┐
│ pawn script ─ alynweb.inc (Pawn.RakNet)  │
└──────────────┬───────────────────────────┘
               │ RakNet RPC 208 (S2C) / 209 (C2S)
┌──────────────┴────────────────────────────────────────────┐
│ Alyn client (C++)                                         │
│  Net/WebRPC.cpp  – S2C dispatch, C2S senders              │
│  Java/Java.cpp   – JNI bridge: webCreate/webLoadHtml/...  │
├───────────────────────────────────────────────────────────┤
│ Alyn client (Java)                                        │
│  ui/UI.java      – web* methods (runOnUiThread)           │
│  ui/widgets/WebUI.java – WebView overlay + AlynBridge     │
│  launcher/WebViewTestActivity.java – offline smoke test   │
│  assets/webui/index.html – offline /webtest page          │
└───────────────────────────────────────────────────────────┘
```

### Data flow, server → page

1. `Web_Create/Web_Send/...` in Pawn builds a BitStream and calls
   `PR_SendRPC(bs, playerid, 208)`.
2. The client's `handleWebS2C` (registered on `RPC_WebS2C`) runs during
   `NetGame::Process()` on the game thread, parses the opcode and fields.
3. `Java::web*` JNI calls forward to `UI.web*`, which hop to the UI thread.
4. `WebUI` creates/sizes the WebView overlay (`FrameLayout` added via
   `addContentView`, transparent, hardware layer) and loads HTML with
   `loadDataWithBaseURL("https://alynweb.local/", ...)` after injecting the
   `window.alynweb` bridge shim.
5. `Web_Send` becomes `evaluateJavascript("window.__alynwebDispatch(...)")`,
   which fans out to handlers registered with `alynweb.on(...)`.

### Data flow, page → server

1. Page JS calls `alynweb.emit("event", payload)` → the shim stringifies the
   payload and calls `AlynBridge.emit(event, payload)` (`@JavascriptInterface`).
2. `WebUI.Listener._webEvent` (`UI`) calls the native
   `UI.sendWebEvent` (JNI export in `Java.cpp`).
3. `WebRPC::SendEventToServer` writes opcode 1 + view id + strings into a
   BitStream and sends RPC 209 (guarded on `GAMESTATE_CONNECTED`).
4. Pawn.RakNet fires the RPC-209 handler (`ICustomRPC:209`) in `alynweb.inc`,
   which calls the
   script's `OnWebEvent`.

## 2. Wire protocol

RPC IDs sit above SA-MP 0.3.7's used range (client registers the same IDs):

- `RPC_WebS2C = 208` (server → client)
- `RPC_WebC2S = 209` (client → server)

Handlers receive the BitStream at the payload (no RPC ID byte), matching both
this client's RakNet fork and Pawn.RakNet.

### S2C (208)

| Opcode | Meaning | Payload |
|---|---|---|
| 1 | CREATE | `uint16 view, uint8 interactive, float x,y,w,h, string32 html` |
| 2 | DESTROY | `uint16 view` |
| 3 | VISIBLE | `uint16 view, uint8 visible` |
| 4 | EXECUTE | `uint16 view, string32 js` |
| 5 | EVENT | `uint16 view, string32 event, string32 payload` |
| 6 | PAUSE | `uint8 paused` |
| 7 | DESTROY_ALL | — |
| 8 | BOUNDS | `uint16 view, float x,y,w,h` (live move/resize, no reload) |
| 9 | INTERACTIVE | `uint16 view, uint8 interactive` (runtime touch pass-through) |

### C2S (209)

| Opcode | Meaning | Payload |
|---|---|---|
| 1 | EVENT | `uint16 view, string8 event, string32 payload` |
| 2 | CLOSED | `uint16 view` |

String encoding = `uint8`/`uint32` length prefix + raw UTF-8 bytes
(Pawn.RakNet `BS_WriteString8/32` compatible).

## 3. Coordinate system

`x, y, w, h` are normalized to the screen (0.0–1.0) so a single layout works
across every Android resolution/aspect ratio. The client multiplies by the
container size when sizing the overlay.

- `Web_Create(..., x, y, w, h, interactive)` sets the initial rectangle.
- `Web_SetBounds(playerid, viewid, x, y, w, h)` moves/resizes it live without
  reloading the HTML (page state is preserved), e.g. for slide-in panels or
  resizing a HUD.
- `Web_SetInteractive(playerid, viewid, false)` makes a view display-only:
  see-through *and* click-through (see below). `true` restores input.

## 3.1 Touch pass-through (display-only overlays)

`interactive = false` (or `Web_SetInteractive(..., false)`) is the "show it but
let the player keep playing" mode:

- the WebView keeps rendering on top of the game and stays fully visible;
- it does not receive any touch events — even inside its rectangle — so taps,
  swipes and the on-screen controls go to the game view underneath;
- there is no dimming or input capture, so it is suitable for passive HUDs,
  kill feeds, scoreboards, subtitles, status bars, etc.

The implementation is a host `FrameLayout` whose `dispatchTouchEvent()` returns
`false` while non-interactive, so Android's normal hit-testing skips the whole
overlay and continues with the sibling game/launcher view.

A server can flip a single view between interactive and display-only at
runtime: e.g. a passive minimap panel while driving, then
`Web_SetInteractive(..., true)` when the player opens its settings popup.

## 4. Security model

The server is untrusted:

- HTML never touches the filesystem: base URL is a non-resolvable
  `https://alynweb.local/`, and `allowFileAccess`, `allowContentAccess`,
  `allowFileAccessFromFileURLs`, `allowUniversalAccessFromFileURLs` are all off.
- Navigation is blocked unless the target is `about:`, `data:`, or the base
  URL; mixed content is `MIXED_CONTENT_NEVER_ALLOW`.
- The JS→native surface is only `AlynBridge.emit` / `AlynBridge.close`
  (`@Keep` + `@JavascriptInterface`).
- All decoded strings are length-capped (payload ≤ 1 MB hard cap in the client;
  event names ≤ 255 bytes) and oversized input is dropped, not truncated.
- On disconnect / RPC teardown, all views are destroyed (`webDestroyAll`).

## 5. Testing without a server

Two ways to verify the WebView stack on a real device with **no SA-MP
connection at all**:

1. **Launcher overlay** — Home tab → `Test WebView (no server)`. `MainActivity`
   adds the same `WebUI` overlay via `addContentView`, so the page floats on
   top of the launcher at ~88% × 80%; outside that rectangle the launcher still
   receives touches. The page's `Touch-through` button demonstrates
   `Web_SetInteractive(..., false)`: the panel stays visible on top while every
   touch goes to the launcher underneath for 8 seconds (a real server can keep
   it display-only as long as it wants). `Resize` demonstrates
   `Web_SetBounds(...)`: the panel moves/resizes live without reloading the
   page. Long-press the button for the isolated fullscreen harness
   (`WebViewTestActivity`).
2. **In-game chat command** — typing `/webtest` in the client toggles the
   same page from `ClientCmds.cpp`; useful once the game activity is running.

Because no Pawn script is involved, the activity simulates the server side in
`_webEvent`:

- `Ping` → `AlynBridge.emit("ping")` → activity replies
  `sendEvent("pong", "local … ms")` → badge turns `CONNECTED`, footer shows
  the pong, log shows `tx` then `rx`.
- `Info` → replies with a `server` event and shows an “AlynBridge ok” toast.
- `Close` → `AlynBridge.close()` → `_webClosed` → view destroyed, activity
  finishes.

This exercises HTML/CSS/JS rendering, the JS→native bridge, the native→JS
dispatch (`evaluateJavascript`), and view lifecycle — everything except the
RakNet transport, which the Pawn self-test covers instead (see
`server/examples/rpctest.pwn`).

### Layering (and why not CEF-style textdraws)

The system WebView is a **separate Android view layer**: it is always composited
above the game surface inside its rectangle, including SA-MP's own HUD, chat and
textdraws. It can be transparent, positioned/resized with normalized
coordinates, and hidden instantly, but it is not part of the RenderWare frame —
so it cannot be interleaved like a textdraw (under the HUD, in the 3D world,
masked or rotated with the camera). Those cases need offscreen rendering into a
GL texture (CEF/Ultralight-style), not a system WebView.

For regular screen-space UI (menus, shop, dialogs, HUD panels) the overlay is
the intended model, and it does not cover the screen unless the server asks for
`x=0, y=0, w=1, h=1`. Interactive views only capture touches inside their
rectangle; display-only views (`interactive = false`) capture none at all, so
the player can keep playing while the page is visible on top.

## 6. Performance notes

- The overlay is a separate hardware-composited layer; the game never re-renders
  because of the WebView, so the 60–120 FPS target is unaffected.
- `Web_Pause` (and the automatic pause hook in `UI.setPauseState`) call
  `WebView.onPause()` + `pauseTimers()` so background pages cost ~0.
- RPC payloads are `RELIABLE_ORDERED`; keep pages small (tens of KB), this is
  a UI/event channel, not an asset pipe.

## 7. Files

| File | Role |
|---|---|
| `app/src/main/cpp/Alyn_SAMPMOBILE/Net/WebRPC.{h,cpp}` | client protocol implementation |
| `app/src/main/cpp/Alyn_SAMPMOBILE/Java/Java.{h,cpp}` | JNI bridge (`web*` methods, send exports) |
| `app/src/main/java/com/rawside/client/game/ui/widgets/WebUI.java` | WebView overlay, bridge, shim |
| `app/src/main/java/com/rawside/client/game/ui/UI.java` | UI thread dispatch |
| `app/src/main/java/com/rawside/client/launcher/WebViewTestActivity.java` | offline WebView smoke test (Home button) |
| `app/src/main/assets/webui/index.html` | `/webtest` offline demo page |
| `server/alynweb.inc` | Pawn API + RPC 209 handler |
| `server/examples/webtest.pwn` | example filterscript |
| `server/README.md` | server-side usage |
