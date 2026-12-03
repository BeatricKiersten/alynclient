/*
 * alynweb.inc — server-driven HTML/JS UI for the Alyn SA-MP Mobile Android client.
 *
 * Transport: custom RakNet RPCs over the existing SA-MP connection.
 *   server -> client : RPC 208
 *   client -> server : RPC 209
 *
 * Requires: Pawn.RakNet (https://github.com/katursis/Pawn.RakNet) 1.6+
 * License: GPL-3.0 (same as the client project)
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
 * Creates (or replaces) a browser view for a player.
 * x/y/w/h are normalized screen coordinates (0.0 - 1.0).
 * interactive = false lets touches pass through to the game controls.
 */
stock Web_Create(playerid, viewid, const html[], Float:x = 0.0, Float:y = 0.0, Float:w = 1.0, Float:h = 1.0, bool:interactive = true)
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

    new result = PR_SendRPC(bs, playerid, ALYNWEB_RPC_S2C);

    BS_Delete(bs);
    return result;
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

        if (funcidx("OnWebEvent") != -1)
        {
            CallLocalFunction("OnWebEvent", "ddss", playerid, viewid, event, payload);
        }
    }
    else if (opcode == ALYNWEB_C2S_CLOSED)
    {
        if (funcidx("OnWebClosed") != -1)
        {
            CallLocalFunction("OnWebClosed", "dd", playerid, viewid);
        }
    }

    return 1;
}
