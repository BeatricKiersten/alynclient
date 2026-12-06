#include "HudTexture.h"

#include <jni.h>
#include <android/log.h>

#include <cstring>
#include <map>
#include <mutex>
#include <vector>

#include <SA.h>
#include <RenderWare/rw.h>

#define HUD_TAG "HudTexture"
#define HUD_LOGI(...) __android_log_print(ANDROID_LOG_INFO, HUD_TAG, __VA_ARGS__)
#define HUD_LOGW(...) __android_log_print(ANDROID_LOG_WARN, HUD_TAG, __VA_ARGS__)

/*
 * Offscreen HTML -> RwRaster, drawn below the native touch widgets.
 * See HudTexture.h for the experiment contract.
 *
 * Threading:
 *  - Java (UI thread) only fills pending pixel buffers under the mutex.
 *  - The render thread (Render2dStuff hook) creates/uploads/destroys rasters
 *    and draws the quads, so every RenderWare/GL call stays on one thread.
 */

namespace
{
	struct Entry
	{
		float x = 0.0f, y = 0.0f, w = 1.0f, h = 1.0f;
		bool visible = true;

		int pendingW = 0, pendingH = 0;
		std::vector<uint8_t> pending;
		bool dirty = false;

		int texW = 0, texH = 0;
		RwRaster* raster = nullptr;

		// UV range of the used (image) area inside the raster. The raster is
		// padded to power-of-two, so 1.0 no longer maps to the image edge.
		float uMax = 1.0f, vMax = 1.0f;

		bool loggedGeom = false;
		bool removePending = false;
	};

	std::mutex g_mutex;
	std::map<int, Entry> g_entries;
	bool g_enabled = (HUDTEXTURE_EXPERIMENT != 0);

	void destroyRaster(Entry& entry)
	{
		if (entry.raster)
		{
			RwRasterDestroy(entry.raster);
			entry.raster = nullptr;
		}
		entry.texW = 0;
		entry.texH = 0;
		entry.dirty = false;
	}

	int nextPow2(int v)
	{
		int p = 1;
		while (p < v)
		{
			p <<= 1;
		}
		return p;
	}

	// Copy the pending w x h RGBA buffer into a (possibly larger) RwImage.
	// Rows beyond the image content (POT padding) stay zero = transparent.
	bool fillImage(RwImage* image, const uint8_t* src, int w, int h)
	{
		if (!image || !image->cpPixels)
		{
			return false;
		}

		// RwImageAllocatePixels does not guarantee zeroed memory; the padding
		// must be fully transparent or it would render as garbage. alpha-test
		// (GREATER 2) discards those pixels when drawn.
		memset(image->cpPixels, 0, static_cast<size_t>(image->stride) * static_cast<size_t>(image->height));

		uint8_t* dst = image->cpPixels;
		for (int row = 0; row < h; ++row)
		{
			memcpy(dst, src, static_cast<size_t>(w) * 4u);
			dst += image->stride;
			src += static_cast<size_t>(w) * 4u;
		}
		return true;
	}

	bool uploadPending(Entry& entry)
	{
		const int w = entry.pendingW;
		const int h = entry.pendingH;
		const size_t needed = static_cast<size_t>(w) * static_cast<size_t>(h) * 4u;

		if (w <= 0 || h <= 0 || entry.pending.size() < needed)
		{
			return false;
		}

		// RenderWare on this build clamps non-power-of-two texture rasters
		// DOWN to POT (measured: 902x144 request -> 512x128 raster), so the
		// image was cropped to its top-left 512x128 and then stretched over
		// the full quad (content zoomed ~1.76x, right/bottom cut off).
		// Request POT dimensions ourselves and map the quad to the used area
		// with UVs, so any driver behaviour ends up correct.
		const int potW = nextPow2(w);
		const int potH = nextPow2(h);

		if (entry.raster && (entry.texW != potW || entry.texH != potH))
		{
			destroyRaster(entry);
		}

		if (!entry.raster)
		{
			RwImage* image = RwImageCreate(potW, potH, 32);
			if (!image)
			{
				HUD_LOGW("RwImageCreate failed (%dx%d)", potW, potH);
				return false;
			}

			if (!RwImageAllocatePixels(image) || !fillImage(image, entry.pending.data(), w, h))
			{
				HUD_LOGW("RwImageAllocatePixels failed (%dx%d)", potW, potH);
				RwImageDestroy(image);
				return false;
			}

			RwInt32 rw = 0, rh = 0, depth = 0, flags = 0;
			RwImageFindRasterFormat(image, rwRASTERTYPETEXTURE, &rw, &rh, &depth, &flags);
			entry.raster = RwRasterCreate(rw, rh, depth, flags);
			if (!entry.raster)
			{
				HUD_LOGW("RwRasterCreate failed (request %dx%d -> %dx%d)", potW, potH, rw, rh);
				RwImageDestroy(image);
				return false;
			}

			RwRasterSetFromImage(entry.raster, image);
			RwImageDestroy(image);

			entry.texW = potW;
			entry.texH = potH;

			HUD_LOGI("raster %dx%d created (image %dx%d, pot %dx%d, flags 0x%x)",
				entry.raster->width, entry.raster->height, w, h, potW, potH, (unsigned) flags);
		}
		else
		{
			RwImage* image = RwImageCreate(potW, potH, 32);
			if (!image)
			{
				return false;
			}
			if (!RwImageAllocatePixels(image) || !fillImage(image, entry.pending.data(), w, h))
			{
				RwImageDestroy(image);
				return false;
			}

			RwRasterSetFromImage(entry.raster, image);
			RwImageDestroy(image);
		}

		if (entry.raster->width < w || entry.raster->height < h)
		{
			HUD_LOGW("raster %dx%d smaller than image %dx%d, HUD will crop",
				entry.raster->width, entry.raster->height, w, h);
		}

		// UVs from the raster's real dimensions: whatever the driver actually
		// created, the image sits in the top-left w x h texels.
		entry.uMax = static_cast<float>(w) / static_cast<float>(entry.raster->width);
		entry.vMax = static_cast<float>(h) / static_cast<float>(entry.raster->height);

		entry.dirty = false;
		return true;
	}

	void drawQuad(RwRaster* raster, float x, float y, float w, float h,
		float uMax, float vMax)
	{
		if (!raster || w <= 0.0f || h <= 0.0f)
		{
			return;
		}

		// The raster may be padded beyond the image area (POT); clamp so a
		// bad upload can never sample outside the used region.
		uMax = (uMax > 0.0f && uMax <= 1.0f) ? uMax : 1.0f;
		vMax = (vMax > 0.0f && vMax <= 1.0f) ? vMax : 1.0f;

		const RwReal nearScreenZ = getNearScreenZ();
		const RwReal recipNearClip = getRecipNearClip();

		RwIm2DVertex verts[4];

		// 0 = top-left, 1 = top-right, 2 = bottom-right, 3 = bottom-left
		RwIm2DVertexSetScreenX(&verts[0], x);
		RwIm2DVertexSetScreenY(&verts[0], y);
		RwIm2DVertexSetU(&verts[0], 0.0f, recipNearClip);
		RwIm2DVertexSetV(&verts[0], 0.0f, recipNearClip);

		RwIm2DVertexSetScreenX(&verts[1], x + w);
		RwIm2DVertexSetScreenY(&verts[1], y);
		RwIm2DVertexSetU(&verts[1], uMax, recipNearClip);
		RwIm2DVertexSetV(&verts[1], 0.0f, recipNearClip);

		RwIm2DVertexSetScreenX(&verts[2], x + w);
		RwIm2DVertexSetScreenY(&verts[2], y + h);
		RwIm2DVertexSetU(&verts[2], uMax, recipNearClip);
		RwIm2DVertexSetV(&verts[2], vMax, recipNearClip);

		RwIm2DVertexSetScreenX(&verts[3], x);
		RwIm2DVertexSetScreenY(&verts[3], y + h);
		RwIm2DVertexSetU(&verts[3], 0.0f, recipNearClip);
		RwIm2DVertexSetV(&verts[3], vMax, recipNearClip);

		for (auto& vert : verts)
		{
			RwIm2DVertexSetScreenZ(&vert, nearScreenZ);
			RwIm2DVertexSetRecipCameraZ(&vert, recipNearClip);
			RwIm2DVertexSetIntRGBA(&vert, 255, 255, 255, 255);
		}

		static const RwImVertexIndex indices[6] = { 0, 1, 2, 0, 2, 3 };

		RwRenderStateSet(rwRENDERSTATEZTESTENABLE, (void*) 0);
		RwRenderStateSet(rwRENDERSTATEZWRITEENABLE, (void*) 0);
		RwRenderStateSet(rwRENDERSTATEVERTEXALPHAENABLE, (void*) 1);
		// WebView bitmaps are premultiplied, so blend with ONE / INVSRCALPHA.
		RwRenderStateSet(rwRENDERSTATESRCBLEND, (void*) rwBLENDONE);
		RwRenderStateSet(rwRENDERSTATEDESTBLEND, (void*) rwBLENDINVSRCALPHA);
		RwRenderStateSet(rwRENDERSTATEFOGENABLE, (void*) 0);
		RwRenderStateSet(rwRENDERSTATECULLMODE, (void*) rwCULLMODECULLNONE);
		RwRenderStateSet(rwRENDERSTATEBORDERCOLOR, (void*) 0);
		RwRenderStateSet(rwRENDERSTATEALPHATESTFUNCTION, (void*) rwALPHATESTFUNCTIONGREATER);
		RwRenderStateSet(rwRENDERSTATEALPHATESTFUNCTIONREF, (void*) 2);
		RwRenderStateSet(rwRENDERSTATETEXTUREFILTER, (void*) rwFILTERLINEAR);
		RwRenderStateSet(rwRENDERSTATETEXTUREADDRESS, (void*) rwTEXTUREADDRESSCLAMP);

		RwRenderStateSet(rwRENDERSTATETEXTURERASTER, raster);
		RwIm2DRenderIndexedPrimitive(rwPRIMTYPETRILIST, verts, 4, (RwImVertexIndex*) indices, 6);
		RwRenderStateSet(rwRENDERSTATETEXTURERASTER, (void*) 0);
	}
}

namespace HudTexture
{
	bool enabled()
	{
		std::lock_guard<std::mutex> lock(g_mutex);
		return g_enabled;
	}

	void setEnabled(bool value)
	{
		std::lock_guard<std::mutex> lock(g_mutex);
		g_enabled = value;
		HUD_LOGI("offscreen HUD %s", value ? "ENABLED" : "DISABLED");
	}

	void setVisible(int id, bool visible)
	{
		std::lock_guard<std::mutex> lock(g_mutex);
		Entry& entry = g_entries[id];
		entry.visible = visible;
		entry.removePending = false;
		if (!visible)
		{
			entry.dirty = false;
		}
	}

	void destroy(int id)
	{
		std::lock_guard<std::mutex> lock(g_mutex);
		auto it = g_entries.find(id);
		if (it != g_entries.end())
		{
			it->second.removePending = true;
			it->second.visible = false;
		}
	}

	void destroyAll()
	{
		std::lock_guard<std::mutex> lock(g_mutex);
		for (auto& pair : g_entries)
		{
			pair.second.removePending = true;
			pair.second.visible = false;
		}
	}

	void render()
	{
		std::lock_guard<std::mutex> lock(g_mutex);

		// Rasters are only ever created/destroyed here (render thread).
		for (auto it = g_entries.begin(); it != g_entries.end();)
		{
			if (it->second.removePending)
			{
				destroyRaster(it->second);
				it = g_entries.erase(it);
			}
			else
			{
				++it;
			}
		}

		if (!g_enabled)
		{
			for (auto& pair : g_entries)
			{
				destroyRaster(pair.second);
			}
			return;
		}

		const int screenW = sa::RsGlobal ? sa::RsGlobal->screenWidth : 0;
		const int screenH = sa::RsGlobal ? sa::RsGlobal->screenHeight : 0;
		if (screenW <= 0 || screenH <= 0)
		{
			return;
		}

		static bool s_loggedScreen = false;
		if (!s_loggedScreen)
		{
			s_loggedScreen = true;
			HUD_LOGI("RsGlobal screen %dx%d", screenW, screenH);
		}

		// The 3D pass (or a previous ImGui frame) may have left a scissor
		// behind. Make sure the HUD quad is not clipped away. Same memory
		// layout ImGui passes to CWidget::SetScissor (left, bottom, right, top).
		float fullScreen[4] = { 0.0f, static_cast<float>(screenH), static_cast<float>(screenW), 0.0f };
		setScissorRect(fullScreen);

		for (auto& pair : g_entries)
		{
			Entry& entry = pair.second;

			if (entry.dirty)
			{
				uploadPending(entry);
			}

			if (!entry.visible || !entry.raster)
			{
				continue;
			}

			drawQuad(entry.raster,
				entry.x * static_cast<float>(screenW),
				entry.y * static_cast<float>(screenH),
				entry.w * static_cast<float>(screenW),
				entry.h * static_cast<float>(screenH),
				entry.uMax, entry.vMax);
		}

		float zeroRect[4] = { 0.0f, 0.0f, 0.0f, 0.0f };
		setScissorRect(zeroRect);
	}
}

/* ------------------------------------------------------------------------- */
/* JNI bridge: OffscreenHud.java (offscreen WebView -> pixels)                */
/* ------------------------------------------------------------------------- */

extern "C" JNIEXPORT void JNICALL
Java_com_rawside_client_game_ui_widgets_OffscreenHud_nativePush(
	JNIEnv* env, jclass, jint id, jint w, jint h, jobject buffer, jint length,
	jfloat x, jfloat y, jfloat boundsW, jfloat boundsH)
{
	if (!buffer || w <= 0 || h <= 0 || length <= 0)
	{
		return;
	}

	const size_t expected = static_cast<size_t>(w) * static_cast<size_t>(h) * 4u;
	if (static_cast<size_t>(length) < expected)
	{
		HUD_LOGW("nativePush view %d: bad length %d (need %zu)", id, length, expected);
		return;
	}

	auto* pixels = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
	const jlong capacity = env->GetDirectBufferCapacity(buffer);
	if (!pixels || capacity < expected)
	{
		HUD_LOGW("nativePush view %d: direct buffer missing/short", id);
		return;
	}

	std::lock_guard<std::mutex> lock(g_mutex);
	Entry& entry = g_entries[id];
	entry.removePending = false;
	entry.x = x;
	entry.y = y;
	entry.w = boundsW;
	entry.h = boundsH;
	entry.pendingW = w;
	entry.pendingH = h;
	entry.pending.assign(pixels, pixels + expected);
	entry.dirty = true;

	if (!entry.loggedGeom)
	{
		entry.loggedGeom = true;
		HUD_LOGI("view %d: first frame %dx%d, bounds x=%.3f y=%.3f w=%.3f h=%.3f",
			id, w, h, x, y, boundsW, boundsH);
	}
}

extern "C" JNIEXPORT void JNICALL
Java_com_rawside_client_game_ui_widgets_OffscreenHud_nativeSetVisible(
	JNIEnv*, jclass, jint id, jboolean visible)
{
	HudTexture::setVisible(id, visible != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_rawside_client_game_ui_widgets_OffscreenHud_nativeDestroy(
	JNIEnv*, jclass, jint id)
{
	HudTexture::destroy(id);
}

extern "C" JNIEXPORT void JNICALL
Java_com_rawside_client_game_ui_widgets_OffscreenHud_nativeDestroyAll(
	JNIEnv*, jclass)
{
	HudTexture::destroyAll();
}
