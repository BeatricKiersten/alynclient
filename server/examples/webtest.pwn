/*
 * webtest.pwn — AlynWeb example filterscript (SA-MP 0.3.7 server).
 *
 * Requirements:
 *   - Pawn.RakNet plugin + include (https://github.com/katursis/Pawn.RakNet)
 *   - alynweb.inc from this repository (copy to pawno/include/)
 *
 * Build:  pawncc webtest.pwn -o webtest.amx -i../pawno/include
 * Load:   filterscripts webtest  (in server.cfg)
 *
 * In-game commands (note: the Alyn client itself reserves /webtest for its
 * built-in offline page, so /webui is the server-driven equivalent):
 *   /webui       show the server-driven demo page (alias of /webtest)
 *   /webping     send a server -> page event ("pong")
 *   /webclose    destroy the page
 *   /webpass     toggle display-only mode (see-through + click-through)
 *   /webresize   move/resize the page live, without reloading the HTML
 *
 * The view is opened only on demand (/webui). It is deliberately not opened
 * automatically on spawn: a live WebView overlay costs GPU time and hurts the
 * frame rate on low-end devices.
 *
 * Page -> server events handled in OnWebEvent:
 *   inc   +1 counter, server replies with "count"
 *   ping  server replies with "pong"
 *   info  server demonstrates Web_Execute() (runs JS directly)
 */

#define FILTERSCRIPT

#include <a_samp>
#include <Pawn.RakNet>
#include <alynweb>

#define WEBTEST_VIEW_ID     (1)

static g_WebCount[MAX_PLAYERS];
static g_WebPass[MAX_PLAYERS];
static g_WebSizeStep[MAX_PLAYERS];
static g_WebPingTick[MAX_PLAYERS];
static g_WebTestHtml[3072];

// Opens the demo view (also used by /webui).
static OpenWebTest(playerid)
{
    g_WebCount[playerid] = 0;

    // centered 70% x 60% interactive panel
    Web_Create(playerid, WEBTEST_VIEW_ID, g_WebTestHtml, 0.15, 0.2, 0.7, 0.6, true);
    Web_Send(playerid, WEBTEST_VIEW_ID, "count", "0");

    printf("[webtest] player %d opened the demo view", playerid);
}

static BuildWebTestHtml()
{
    g_WebTestHtml[0] = '\0';

    strcat(g_WebTestHtml, "<div style='font-family:Segoe UI,Arial,sans-serif;font-size:14px;color:#eee;'>");
    strcat(g_WebTestHtml, "<div style='background:rgba(0,20,40,0.92);border:1px solid #00e0ff;border-radius:10px;");
    strcat(g_WebTestHtml, "padding:16px;max-width:360px;margin:24px auto;'>");
    strcat(g_WebTestHtml, "<h3 style='color:#00e0ff;margin:0 0 8px 0;letter-spacing:2px;'>ALYNWEB</h3>");
    strcat(g_WebTestHtml, "<p style='color:#9ab;margin:0 0 12px 0;'>Server-driven UI test. Press a button.</p>");
    strcat(g_WebTestHtml, "<button onclick=\"alynweb.emit('inc',{})\">+1</button> ");
    strcat(g_WebTestHtml, "<button onclick=\"alynweb.emit('ping',{t:Date.now()})\">Ping</button> ");
    strcat(g_WebTestHtml, "<button onclick=\"alynweb.emit('info',{})\">Info</button> ");
    strcat(g_WebTestHtml, "<button onclick=\"alynweb.close()\">Close</button>");
    strcat(g_WebTestHtml, "<p id='out' style='color:#7dffb2;min-height:18px;margin:12px 0 0 0;'>count: 0</p>");
    strcat(g_WebTestHtml, "</div></div>");
    strcat(g_WebTestHtml, "<script>");
    strcat(g_WebTestHtml, "alynweb.on('count',function(p){document.getElementById('out').textContent='count: '+p;});");
    strcat(g_WebTestHtml, "alynweb.on('pong',function(p){document.getElementById('out').textContent='pong '+p;});");
    strcat(g_WebTestHtml, "alynweb.on('server',function(p){document.getElementById('out').textContent=p;});");
    // server -> page ping: answer immediately, the server measures the RTT
    strcat(g_WebTestHtml, "alynweb.on('ping',function(p){alynweb.emit('pong',String(Date.now()));});");
    strcat(g_WebTestHtml, "alynweb.on('rtt',function(p){document.getElementById('out').textContent='RTT: '+p+' ms';});");
    strcat(g_WebTestHtml, "</script>");
}

public OnFilterScriptInit()
{
    BuildWebTestHtml();

    print("\n-- AlynWeb webtest filterscript loaded --");
    print("-- in game: /webui /webping /webclose /webpass /webresize --");
    print("-- /webtest is intercepted by the Alyn client's local demo page --");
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

public OnPlayerConnect(playerid)
{
    g_WebCount[playerid] = 0;
    g_WebPass[playerid] = 0;
    g_WebSizeStep[playerid] = 0;
    g_WebPingTick[playerid] = 0;
    return 1;
}

public OnPlayerSpawn(playerid)
{
    SendClientMessage(playerid, 0x00E0FFFF, "[AlynWeb] /webui opens the server demo page, /webping measures the round-trip.");
    return 1;
}

public OnPlayerCommandText(playerid, cmdtext[])
{
    if (!strcmp(cmdtext, "/webui", true) || (!strcmp(cmdtext, "/webtest", true)))
    {
        // NOTE: in the Alyn client /webtest is a built-in client command (the
        // offline page), so use /webui there; /webtest works on other clients.
        OpenWebTest(playerid);
        SendClientMessage(playerid, 0x00E0FFFF, "[AlynWeb] /webui: view created. /webclose to close.");
        return 1;
    }
    else if (!strcmp(cmdtext, "/webping", true))
    {
        // true round-trip: server -> page ("ping"), page replies ("pong"),
        // the server measures how long that took and tells the page + chat.
        g_WebPingTick[playerid] = GetTickCount();
        Web_Send(playerid, WEBTEST_VIEW_ID, "ping", "");

        SendClientMessage(playerid, 0x00E0FFFF, "[AlynWeb] /webping: ping sent to the page, waiting for pong...");
        return 1;
    }
    else if (!strcmp(cmdtext, "/webpass", true))
    {
        // display-only overlay: still rendered on top, but every touch
        // (even inside the view rect) reaches the game controls behind it.
        g_WebPass[playerid] = !g_WebPass[playerid];
        Web_SetInteractive(playerid, WEBTEST_VIEW_ID, g_WebPass[playerid] == 0);

        if (g_WebPass[playerid])
        {
            SendClientMessage(playerid, 0x00E0FFFF, "[AlynWeb] /webpass: click-through ON - the page is now display-only.");
        }
        else
        {
            SendClientMessage(playerid, 0x00E0FFFF, "[AlynWeb] /webpass: interactive again.");
        }
        return 1;
    }
    else if (!strcmp(cmdtext, "/webresize", true))
    {
        // live move/resize, HTML state (counter, handlers) is preserved
        g_WebSizeStep[playerid] = (g_WebSizeStep[playerid] + 1) % 3;

        switch (g_WebSizeStep[playerid])
        {
            case 1: Web_SetBounds(playerid, WEBTEST_VIEW_ID, 0.55, 0.40, 0.40, 0.55);
            case 2: Web_SetBounds(playerid, WEBTEST_VIEW_ID, 0.02, 0.02, 0.45, 0.35);
            default: Web_SetBounds(playerid, WEBTEST_VIEW_ID, 0.15, 0.20, 0.70, 0.60);
        }

        SendClientMessage(playerid, 0x00E0FFFF, "[AlynWeb] /webresize: view moved/resized (no reload).");
        return 1;
    }
    else if (!strcmp(cmdtext, "/webclose", true))
    {
        Web_Destroy(playerid, WEBTEST_VIEW_ID);
        printf("[webtest] player %d closed the demo view", playerid);
        SendClientMessage(playerid, 0x00E0FFFF, "[AlynWeb] /webclose: view destroyed.");
        return 1;
    }

    return 0; // not our command
}

public OnPlayerDisconnect(playerid, reason)
{
    g_WebCount[playerid] = 0;
    g_WebPingTick[playerid] = 0;
    return 1;
}

public OnWebEvent(playerid, viewid, const event[], const payload[])
{
    printf("[webtest] player %d view %d event '%s' payload '%s'", playerid, viewid, event, payload);

    if (!strcmp(event, "inc"))
    {
        g_WebCount[playerid]++;

        new reply[16];
        format(reply, sizeof(reply), "%d", g_WebCount[playerid]);
        Web_Send(playerid, viewid, "count", reply);
    }
    else if (!strcmp(event, "ping"))
    {
        // answer the JS handler registered with alynweb.on('pong', ...)
        new reply[64];
        format(reply, sizeof(reply), "%d ms", GetTickCount());
        Web_Send(playerid, viewid, "pong", reply);
    }
    else if (!strcmp(event, "pong"))
    {
        // the page answered our /webping -> report the measured round-trip
        new rtt = 0;
        if (g_WebPingTick[playerid] != 0)
        {
            rtt = GetTickCount() - g_WebPingTick[playerid];
            g_WebPingTick[playerid] = 0;
        }

        new msg[64];
        format(msg, sizeof(msg), "%d", rtt);
        Web_Send(playerid, viewid, "rtt", msg);

        format(msg, sizeof(msg), "[AlynWeb] pong! server <-> page round-trip: %d ms", rtt);
        SendClientMessage(playerid, 0x00E0FFFF, msg);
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
