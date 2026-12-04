/*
 * alynweb.inc — server-driven HTML/JS UI for the Alyn SA-MP Mobile Android client.
 *
 * Transport: custom RakNet RPCs over the existing SA-MP connection.
 *   server -> client : RPC 208
 *   client -> server : RPC 209
 *
 * Requires: Pawn.RakNet (https://github.com/katursis/Pawn.RakNet) 1.6+
 * License: GPL-3.0 (same as the client project)
 *
 * QUICK START (everything you must know):
 *   1. #include <Pawn.RakNet> and #include <alynweb> in the SAME script.
 *   2. Your script MUST implement BOTH callbacks (they are called directly,
 *      so a missing implementation is a compile error, not a silent skip):
 *        public OnWebEvent(playerid, viewid, const event[], const payload[])
 *        public OnWebClosed(playerid, viewid)
 *   3. Build the page HTML with strcat() (max ALYNWEB_MAX_PAYLOAD - 1 = 8192
 *      chars incl. null), append the JS shim with AlynWeb_AppendShim(),
 *      put your own <script> AFTER the shim, then Web_Create() it.
 *   4. Web_Create() automatically makes the view visible — the client's
 *      CREATE opcode alone never shows anything (client bug), the include
 *      sends the VISIBLE opcode for you. Use Web_Show(..., false) to hide.
 *   5. pawnraknet.dll must be the official 1.6.0 win32 build
 *      (458.752 bytes, SHA256 0512D246...) and listed FIRST in server.cfg
 *      plugins, with "InterceptIncomingRPC = true" in pawnraknet.cfg.
 */

#if defined _alynweb_included
    #endinput
#endif
#define _alynweb_included

#if !defined PAWNRAKNET_INC_
    #error "alynweb.inc requires <Pawn.RakNet> to be included first"
#endif

#define ALYNWEB_RPC_S2C             (208)
#define ALYNWEB_RPC_C2S             (209)

#define ALYNWEB_MAX_PAYLOAD         (8193)

enum
{
    ALYNWEB_OP_CREATE = 1,
    ALYNWEB_OP_DESTROY,
    ALYNWEB_OP_VISIBLE,
    ALYNWEB_OP_EXECUTE,
    ALYNWEB_OP_EVENT,
    ALYNWEB_OP_PAUSE,
    ALYNWEB_OP_DESTROY_ALL,
    ALYNWEB_OP_BOUNDS,
    ALYNWEB_OP_INTERACTIVE
};

enum
{
    ALYNWEB_C2S_EVENT = 1,
    ALYNWEB_C2S_CLOSED
};

/*
 * JS -> server
 *   event   : window.alynweb.emit("event", "payload")
 *   payload : free-form string (JSON is recommended)
 */
forward OnWebEvent(playerid, viewid, const event[], const payload[]);

/* JS -> server, when the user presses a close button handled by alynweb.close() */
forward OnWebClosed(playerid, viewid);

/*
 * Creates (or replaces) a browser view for a player and SHOWS it.
 * x/y/w/h are normalized screen coordinates (0.0 - 1.0).
 * interactive = false lets touches pass through to the game controls.
 *
 * staticview = true: the view gets a DEDICATED WebView pinned to this viewid.
 *   Its DOM/JS state survives Web_Show(false) — perfect for HUD-like panels
 *   (map, stats) that the server refreshes every minute with Web_Send() or
 *   Web_Execute() instead of reloading the whole page. Destroyed only by
 *   Web_Destroy(viewid) / Web_DestroyAll().
 * staticview = false (default): the view borrows a WebView from a pre-warmed
 *   pool. Fast to open, and its state is discarded on Web_Destroy.
 *
 * Client quirk handled here: the CREATE opcode alone leaves the view
 * invisible (the client's WebUI.create() defaults visible=false), so this
 * always sends VISIBLE right after CREATE. You never need to call
 * Web_Show() after Web_Create() — only to hide it again.
 */
stock Web_Create(playerid, viewid, const html[], Float:x = 0.0, Float:y = 0.0, Float:w = 1.0, Float:h = 1.0, bool:interactive = true, bool:staticview = false)
{
    new BitStream:bs = BS_New();

    BS_WriteUint8(bs, ALYNWEB_OP_CREATE);
    BS_WriteUint16(bs, viewid);
    BS_WriteUint8(bs, interactive ? 1 : 0);
    BS_WriteFloat(bs, x);
    BS_WriteFloat(bs, y);
    BS_WriteFloat(bs, w);
    BS_WriteFloat(bs, h);
    BS_WriteString32(bs, html);
    // trailing state flag: 0 = shared (default), 1 = static/dedicated.
    // Old clients ignore this byte, so it stays backward compatible.
    BS_WriteUint8(bs, staticview ? 1 : 0);

    new result = PR_SendRPC(bs, playerid, ALYNWEB_RPC_S2C);

    BS_Delete(bs);

    new BitStream:bsv = BS_New();

    BS_WriteUint8(bsv, ALYNWEB_OP_VISIBLE);
    BS_WriteUint16(bsv, viewid);
    BS_WriteUint8(bsv, 1);

    result &= PR_SendRPC(bsv, playerid, ALYNWEB_RPC_S2C);

    BS_Delete(bsv);
    return result;
}

/*
 * Appends the AlynWeb JS shim (a complete <script>...</script>) to a page
 * you are building with strcat().
 *
 * The released Android client does NOT inject the shim into server pages,
 * so every page MUST define window.alynweb itself — without it the page
 * still renders (CSS) but ALL JavaScript dies silently: no touch handlers,
 * no events, nothing. Put your own <script> AFTER the shim.
 *
 *      new html[ALYNWEB_MAX_PAYLOAD];
 *      strcat(html, "<div id='o'>hello</div>");
 *      AlynWeb_AppendShim(html);
 *      strcat(html, "<script>alynweb.emit('ready','');</script>");
 *      Web_Create(playerid, 1, html, 0.3, 0.3, 0.4, 0.3);
 */
stock AlynWeb_AppendShim(dest[], destsize = sizeof dest)
{
    static const shim[] = "<script>if(!window.alynweb){var H={};__alynwebDispatch=function(n,p){var a=H[n]||[];for(var i=0;i<a.length;i++){try{a[i](p)}catch(e){}}};window.alynweb={on:function(n,f){(H[n]=H[n]||[]).push(f)},emit:function(n,p){if(AlynBridge)AlynBridge.emit(''+n,typeof p=='string'?p:JSON.stringify(p||{}))},close:function(){if(AlynBridge)AlynBridge.close()}};}</script>";
    return strcat(dest, shim, destsize);
}

stock Web_Destroy(playerid, viewid)
{
    new BitStream:bs = BS_New();

    BS_WriteUint8(bs, ALYNWEB_OP_DESTROY);
    BS_WriteUint16(bs, viewid);

    new result = PR_SendRPC(bs, playerid, ALYNWEB_RPC_S2C);

    BS_Delete(bs);
    return result;
}

stock Web_DestroyAll(playerid)
{
    new BitStream:bs = BS_New();

    BS_WriteUint8(bs, ALYNWEB_OP_DESTROY_ALL);

    new result = PR_SendRPC(bs, playerid, ALYNWEB_RPC_S2C);

    BS_Delete(bs);
    return result;
}

stock Web_Show(playerid, viewid, bool:show = true)
{
    new BitStream:bs = BS_New();

    BS_WriteUint8(bs, ALYNWEB_OP_VISIBLE);
    BS_WriteUint16(bs, viewid);
    BS_WriteUint8(bs, show ? 1 : 0);

    new result = PR_SendRPC(bs, playerid, ALYNWEB_RPC_S2C);

    BS_Delete(bs);
    return result;
}

/*
 * Moves/resizes an existing view WITHOUT reloading its HTML.
 * x/y/w/h are normalized screen coordinates (0.0 - 1.0), relative to the
 * current container size, so the page keeps its state (JS variables, scroll,
 * form input). Useful for open/close animations or repositioning HUD panels.
 */
stock Web_SetBounds(playerid, viewid, Float:x, Float:y, Float:w, Float:h)
{
    new BitStream:bs = BS_New();

    BS_WriteUint8(bs, ALYNWEB_OP_BOUNDS);
    BS_WriteUint16(bs, viewid);
    BS_WriteFloat(bs, x);
    BS_WriteFloat(bs, y);
    BS_WriteFloat(bs, w);
    BS_WriteFloat(bs, h);

    new result = PR_SendRPC(bs, playerid, ALYNWEB_RPC_S2C);

    BS_Delete(bs);
    return result;
}

/*
 * Toggles touch handling at runtime.
 * interactive = false -> display-only overlay: the page is still rendered on
 * top, but every touch (even inside the view rect) reaches the game behind it.
 * Re-enable it (e.g. when the player opens a menu) with true.
 */
stock Web_SetInteractive(playerid, viewid, bool:interactive = true)
{
    new BitStream:bs = BS_New();

    BS_WriteUint8(bs, ALYNWEB_OP_INTERACTIVE);
    BS_WriteUint16(bs, viewid);
    BS_WriteUint8(bs, interactive ? 1 : 0);

    new result = PR_SendRPC(bs, playerid, ALYNWEB_RPC_S2C);

    BS_Delete(bs);
    return result;
}

stock Web_Execute(playerid, viewid, const js[])
{
    new BitStream:bs = BS_New();

    BS_WriteUint8(bs, ALYNWEB_OP_EXECUTE);
    BS_WriteUint16(bs, viewid);
    BS_WriteString32(bs, js);

    new result = PR_SendRPC(bs, playerid, ALYNWEB_RPC_S2C);

    BS_Delete(bs);
    return result;
}

/* server -> JS: window.alynweb.on(event, ...) receives payload */
stock Web_Send(playerid, viewid, const event[], const payload[])
{
    new BitStream:bs = BS_New();

    BS_WriteUint8(bs, ALYNWEB_OP_EVENT);
    BS_WriteUint16(bs, viewid);
    BS_WriteString32(bs, event);
    BS_WriteString32(bs, payload);

    new result = PR_SendRPC(bs, playerid, ALYNWEB_RPC_S2C);

    BS_Delete(bs);
    return result;
}

/* Pauses/resumes all WebView rendering and timers for this player. */
stock Web_Pause(playerid, bool:paused = true)
{
    new BitStream:bs = BS_New();

    BS_WriteUint8(bs, ALYNWEB_OP_PAUSE);
    BS_WriteUint8(bs, paused ? 1 : 0);

    new result = PR_SendRPC(bs, playerid, ALYNWEB_RPC_S2C);

    BS_Delete(bs);
    return result;
}

/*
 * Incoming events: on Pawn.RakNet 1.6.0 / the 0.3.7 branch the RPC id is the
 * handler name, so the handler must be declared as ICustomRPC:209(...).
 * (The newer `omp` branch uses ICustomRPC:AlynWeb_Incoming(playerid, bs)<209>
 *  instead, but that branch targets open.mp and is out of scope here.)
 */
ICustomRPC:209(playerid, BitStream:bs)
{
    new opcode;
    new viewid;
    new length;

    BS_ReadUint8(bs, opcode);
    BS_ReadUint16(bs, viewid);

    if (opcode == ALYNWEB_C2S_EVENT)
    {
        // Buffers are static: a 8 KB payload array on the stack overflows the
        // default 16 KB AMX stack (payload[ALYNWEB_MAX_PAYLOAD] = 32 KB).
        // SA-MP is single-threaded, so reuse is safe.
        static event[64];
        static payload[ALYNWEB_MAX_PAYLOAD];

        BS_ReadUint8(bs, length);
        if (length > sizeof(event) - 1) length = sizeof(event) - 1;
        BS_ReadString(bs, event, length);
        event[length] = '\0';

        BS_ReadUint32(bs, length);
        if (length > sizeof(payload) - 1) length = sizeof(payload) - 1;
        BS_ReadString(bs, payload, length);
        payload[length] = '\0';

        // Call the handler DIRECTLY instead of CallLocalFunction().
        //
        // Pawn.RakNet invokes this public with amx_Exec() outside of any SA-MP
        // callback, so SA-MP's "current script" pointer does not match the AMX
        // that is actually running. CallLocalFunction() then resolves the
        // string arguments against the wrong script and crashes the server
        // (exception in samp-server.exe, "ddss"/"OnWebEvent" on the stack).
        // A direct call stays inside the current AMX and is always correct.
        OnWebEvent(playerid, viewid, event, payload);
    }
    else if (opcode == ALYNWEB_C2S_CLOSED)
    {
        // Direct call, same reason as OnWebEvent above.
        OnWebClosed(playerid, viewid);
    }

    return 1;
}
