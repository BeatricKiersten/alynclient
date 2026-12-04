#pragma once

#include <cstdint>

/*
 * EXPERIMENT: offscreen HTML -> RwRaster texture ("Ultralight style").
 *
 * A dedicated, non-interactive WebView renders a server page offscreen into
 * a Bitmap (see OffscreenHud.java). The RGBA pixels are pushed to this
 * module through JNI and drawn with RwIm2D *before* the game's 2D pass, so
 * the HTML is composited BELOW the native touch widgets (punch / sprint).
 *
 * This module is completely separate from WebUI (the on-screen WebView
 * path). Nothing here is required by toll/menu/dialog UI.
 *
 * Reserved view ids: 60000..60999 (see OffscreenHud.java). Servers that use
 * those ids get the offscreen renderer instead of a visible WebView overlay.
 *
 * Kill switch:
 *   - runtime: client command /hudtex (toggles drawing, keeps the WebView)
 *   - full:    stop using the reserved view id range on the server
 *   - compile: set HUDTEXTURE_EXPERIMENT to 0
 */
#define HUDTEXTURE_EXPERIMENT 1

namespace HudTexture
{
	bool enabled();
	void setEnabled(bool value);

	void setVisible(int id, bool visible);
	void destroy(int id);
	void destroyAll();

	// Called on the render thread, right before the game's 2D/HUD pass.
	// Uploads pending frames and draws the HUD quads.
	void render();
}
