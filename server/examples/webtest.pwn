/*
 * webtest.pwn — AlynWeb example filterscript (SA-MP 0.3.7 server).
 *
 * Requirements:
 *   - Pawn.RakNet plugin + include (https://github.com/katursis/Pawn.RakNet)
 *   - alynweb.inc from this repository (copy to pawno/include/)
 *
 * Build:  pawncc webtest.pwn -o webtest.amx
 * Load:   filterscripts webtest  (in server.cfg)
 *
 * Demo:
 *   - on spawn, a server-driven HTML panel is created for the player
 *   - pressing "ping" in the page fires OnWebEvent("ping") -> server replies "pong"
 *   - pressing "info" fires OnWebEvent("info") -> server demonstrates Web_Execute()
 *   - pressing "close" fires OnWebClosed -> the view is destroyed server-side
 */

#include <a_samp>
#include <Pawn.RakNet>
#include <alynweb>

#define WEBTEST_VIEW_ID     (1)

static const g_WebTestHtml[] = "<div style='font-family:Segoe UI,Arial,sans-serif;font-size:14px;color:#eee;'><div style='background:rgba(0,20,40,0.92);border:1px solid #00e0ff;border-radius:10px;padding:16px;max-width:360px;margin:40px auto;'><h3 style='color:#00e0ff;margin:0 0 8px 0;letter-spacing:2px;'>ALYNWEB</h3><p style='color:#9ab;margin:0 0 12px 0;'>Server-driven UI test. Press a button.</p><button onclick=\"alynweb.emit('ping',{t:Date.now()})\">Ping</button> <button onclick=\"alynweb.emit('info',{})\">Info</button> <button onclick=\"alynweb.close()\">Close</button><p id='out' style='color:#7dffb2;min-height:18px;'></p></div></div><script>alynweb.on('pong',function(p){document.getElementById('out').textContent='pong '+p;});alynweb.on('server',function(p){document.getElementById('out').textContent=p;});</script>";

public OnFilterScriptInit()
{
    print("\n-- AlynWeb webtest filterscript loaded --");
    return 1;
}

public OnFilterScriptExit()
{
    // clean up for everyone still connected
    for (new i = 0; i < MAX_PLAYERS; i++)
    {
        if (IsPlayerConnected(i))
        {
            Web_Destroy(i, WEBTEST_VIEW_ID);
        }
    }
    return 1;
}

public OnPlayerSpawn(playerid)
{
    // centered half-screen interactive panel
    Web_Create(playerid, WEBTEST_VIEW_ID, g_WebTestHtml, 0.25, 0.25, 0.5, 0.5, true);
    Web_Send(playerid, WEBTEST_VIEW_ID, "server", "Hello from the SA-MP server!");
    return 1;
}

public OnPlayerDisconnect(playerid, reason)
{
    // the client destroys its views on disconnect anyway; nothing to do here
    return 1;
}

public OnWebEvent(playerid, viewid, const event[], const payload[])
{
    printf("[webtest] player %d view %d event '%s' payload '%s'", playerid, viewid, event, payload);

    if (!strcmp(event, "ping"))
    {
        // answer the JS handler registered with alynweb.on('pong', ...)
        new reply[64];
        format(reply, sizeof(reply), "%d ms", GetTickCount());
        Web_Send(playerid, viewid, "pong", reply);
    }
    else if (!strcmp(event, "info"))
    {
        // demonstrate running arbitrary JS in the page from the server
        new js[128];
        format(js, sizeof(js),
            "document.getElementById('out').textContent='server tick %d'",
            GetTickCount());
        Web_Execute(playerid, viewid, js);
    }
    return 1;
}

public OnWebClosed(playerid, viewid)
{
    printf("[webtest] player %d closed view %d", playerid, viewid);

    // the client already hid the view; free it server-side too
    Web_Destroy(playerid, viewid);
    return 1;
}
