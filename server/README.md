# AlynWeb — server-side API (SA-MP 0.3.7)

Server-driven HTML/CSS/JS UI for the **Alyn SA-MP Mobile** Android client.
The server sends HTML to the client, the client renders it in a hardened
system WebView overlay, and JS events travel back to the server over the
**existing SA-MP RakNet connection** (no extra port, no HTTP server).

```
 Pawn script ── Web_Create/Web_Send/... ──► RPC 208 ──► Alyn client (WebView)
     ▲                                                          │
     └──────────── OnWebEvent/OnWebClosed ◄── RPC 209 ◄── window.alynweb.emit()
```

> Legacy SA-MP 0.3.7 only. open.mp is not supported at the moment.

---

## 1. Requirements

| Component | Version |
|---|---|
| SA-MP server | 0.3.7 (R1/R2/R3, Linux or Windows) |
| [Pawn.RakNet](https://github.com/katursis/Pawn.RakNet) | 1.6+ (**use the 1.6.x releases, not the `omp` branch** — that one targets open.mp) |
| Alyn SA-MP Mobile | build that includes AlynWeb (RPC 208/209) |

Pawn.RakNet is used instead of a dedicated native plugin, so there is no
memory signature scanning and nothing to compile for the server.

## 2. Installation

1. Install the Pawn.RakNet plugin into your server:
   - copy `Pawn.RakNet.so` (Linux) or `Pawn.RakNet.dll` (Windows) to `plugins/`
   - add `plugins Pawn.RakNet` to `server.cfg`
   - copy `Pawn.RakNet.inc` to `pawno/include/`
2. Copy [`alynweb.inc`](alynweb.inc) to `pawno/include/`.
3. Include it **after** Pawn.RakNet in your script:

```pawn
#include <a_samp>
#include <Pawn.RakNet>
#include <alynweb>
```

4. Implement the forwards (optional, but without them events are dropped):

```pawn
public OnWebEvent(playerid, viewid, const event[], const payload[])
{
    if (!strcmp(event, "ping"))
    {
        Web_Send(playerid, viewid, "pong", "hello");
    }
    return 1;
}

public OnWebClosed(playerid, viewid)
{
    Web_Destroy(playerid, viewid);
    return 1;
}
```

5. Compile and load — see [`examples/webtest.pwn`](examples/webtest.pwn) for a
   complete filterscript (`filterscripts webtest` in `server.cfg`).

   The example filterscript adds in-game commands:

   | Command | What it does |
   |---|---|
   | `/webui` | Opens the server-driven demo page (alias: `/webtest`, which is intercepted by the Alyn client's built-in offline page) |
   | `/webping` | Server → page ping: the page answers `pong` and the chat + page show the measured round-trip |
   | `/webclose` | Destroys the page |
   | `/webpass` | Toggles display-only mode: the page stays visible on top but all touches reach the game behind it |
   | `/webresize` | Moves/resizes the page live (3 preset rectangles), without reloading the HTML |

   The view is opened only on demand with `/webui`; it is not opened
   automatically on spawn (a live WebView overlay costs GPU time on low-end
   devices).

   Pressing `+1` in the page fires `OnWebEvent("inc")`; the server increments a
   per-player counter and replies via `Web_Send`, so the round-trip is visible
   in the page without touching the gamemode.

   > Example filterscripts must define `FILTERSCRIPT` before including
   > Pawn.RakNet, otherwise the plugin logs a warning at load.

## 3. API

All coordinates are **normalized** to the screen (`0.0`–`1.0`), independent of
the device resolution.

| Function | Description |
|---|---|
| `Web_Create(playerid, viewid, const html[], Float:x, Float:y, Float:w, Float:h, bool:interactive)` | Creates or replaces a view. `html` may be a full document or a fragment. |
| `Web_Destroy(playerid, viewid)` | Destroys the view and frees its WebView content. |
| `Web_DestroyAll(playerid)` | Destroys the current view. |
| `Web_Show(playerid, viewid, bool:show)` | Shows/hides without reloading. |
| `Web_SetBounds(playerid, viewid, Float:x, Float:y, Float:w, Float:h)` | Moves/resizes an existing view live; HTML/JS state is preserved. |
| `Web_SetInteractive(playerid, viewid, bool:interactive)` | Runtime touch mode. `false` = display-only overlay: visible on top, but touches (even inside its rect) pass through to the game. |
| `Web_Execute(playerid, viewid, const js[])` | Runs arbitrary JS in the page (e.g. update a value). |
| `Web_Send(playerid, viewid, const event[], const payload[])` | Dispatches an event to `alynweb.on(event, cb)`. |
| `Web_Pause(playerid, bool:paused)` | Pauses/resumes WebView timers and rendering. |

`viewid` is chosen by the server (1–65535). A client renders one view at a
time; creating a new view replaces the current one.

### Browser-side JS API

The client injects this shim into every page before the page's own scripts run:

```js
alynweb.on(event, callback)  // receive server events
alynweb.emit(event, payload) // send an event to OnWebEvent
alynweb.close()              // hide view + fire OnWebClosed
```

`payload` may be a string or a JSON-serializable object; objects are sent as
JSON. Keep payloads small — this is an event channel, not a file transfer.

Minimal page:

```html
<div id="out">waiting…</div>
<button onclick="alynweb.emit('ping','1')">Ping</button>
<script>
  alynweb.on('pong', function (p) {
    document.getElementById('out').textContent = 'pong: ' + p;
  });
</script>
```

## 4. Wire protocol

RPC IDs are outside the SA-MP 0.3.7 range (the client registers the same IDs)
and below Pawn.RakNet's 256-handler limit (needed by the `ICustomRPC` handler):

- **208** — server → client
- **209** — client → server

| Direction | Opcode | Payload |
|---|---|---|
| S2C | `1 CREATE` | `uint16 view, uint8 interactive, float x,y,w,h, string32 html` |
| S2C | `2 DESTROY` | `uint16 view` |
| S2C | `3 VISIBLE` | `uint16 view, uint8 visible` |
| S2C | `4 EXECUTE` | `uint16 view, string32 js` |
| S2C | `5 EVENT` | `uint16 view, string32 event, string32 payload` |
| S2C | `6 PAUSE` | `uint8 paused` |
| S2C | `7 DESTROY_ALL` | — |
| C2S | `1 EVENT` | `uint16 view, string8 event, string32 payload` |
| C2S | `2 CLOSED` | `uint16 view` |

`string8`/`string32` = length prefix (1 or 4 bytes) followed by raw UTF-8 bytes,
matching Pawn.RakNet's `BS_WriteString8/32`.

## 5. Security & limits

- The server is treated as **untrusted** by the client:
  - pages load from a sandboxed `https://alynweb.local/` base URL, never `file://`
  - navigation outside `about:` / `data:` / the base URL is blocked
  - mixed content is disabled; file and content access are disabled
  - the only JS→native surface is the minimal `AlynBridge` (`emit`, `close`)
- Payload cap: **8193 bytes** per string field (`ALYNWEB_MAX_PAYLOAD`); the
  client drops oversized fields (1 MB hard cap).
- Event names are capped at 255 bytes client-side.
- Sanitize/escape any dynamic values you interpolate into HTML (player names,
  chat text, …). Treat it like any other untrusted string.
- Views are destroyed automatically when the client disconnects.

## 6. Notes & compatibility

- This include targets **Pawn.RakNet 1.6.0 / the `0.3.7` branch**. There the RPC id
  is the handler name, so the incoming handler is declared as:

  ```pawn
  ICustomRPC:209(playerid, BitStream:bs)
  ```

  If you port to the newer `omp` branch (open.mp only), the syntax becomes
  `ICustomRPC:AlynWeb_Incoming(playerid, BitStream:bs)<209>`.
- RPC handlers receive the BitStream **without** the RPC ID byte, starting at
  the payload.
- `BS_Delete(bs)` is called after every `PR_SendRPC` — do not remove it.
- If several scripts/filesystems send to the same view, keep one owner of each
  `viewid` to avoid races.

## 7. Testing

[`examples/rpctest.pwn`](examples/rpctest.pwn) is a filterscript that exercises
the include without an Android device. It builds the exact C2S wire format from
`WebRPC.cpp` and dispatches it through the registered handler.

```text
[19:10:41] [rpctest] filterscript loaded
[19:10:41] [rpctest] OnWebEvent: player=0 view=77 event='ping' payload='{"t":12345}'
[19:10:41] [rpctest] dispatch EVENT -> 1
[19:10:41] [rpctest] OnWebClosed: player=0 view=77
[19:10:41] [rpctest] dispatch CLOSED -> 1
```

Why not `PR_EmulateIncomingRPC`? On Pawn.RakNet 1.6.0 (`0.3.7` branch) that
native looks the id up in its table of **original** SA-MP RPC handlers and
throws `Invalid rpcid` for custom ids such as 209. Custom RPCs are dispatched
through the public registered by `PR_RegHandler` — for `ICustomRPC:209` that
public is named `pr_icr_209`, which is what the test calls.

Compile flags: the examples work with the usual
`-d3 -;+ -(+ -Z+`. **YSI-based gamemodes must not use `-;+`** (YSI requires
semicolons, and the flag causes duplicate `y_hooks` symbols); use the server's
`-r -w203` instead. `alynweb.inc` itself is flag-agnostic.

## 8. Roadmap

- [ ] Dedicated native server plugin (no Pawn.RakNet dependency)
- [ ] Multiple simultaneous views per player
- [ ] Binary asset transfer (images/fonts) over the same channel
- [ ] JavaScript API typings (`alynweb.d.ts`)

## 9. License

GPL-3.0, same as the Alyn client project.
