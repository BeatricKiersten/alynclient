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

	bool uploadPending(Entry& entry)
	{
		const int w = entry.pendingW;
		const int h = entry.pendingH;
		const size_t needed = static_cast<size_t>(w) * static_cast<size_t>(h) * 4u;

		if (w <= 0 || h <= 0 || entry.pending.size() < needed)
		{
			return false;
		}

		if (entry.raster && (entry.texW != w || entry.texH != h))
		{
			destroyRaster(entry);
		}

		if (!entry.raster)
		{
			RwImage* image = RwImageCreate(w, h, 32);
			if (!image)
			{
				HUD_LOGW("RwImageCreate failed (%dx%d)", w, h);
				return false;
			}

			if (!RwImageAllocatePixels(image))
			{
				HUD_LOGW("RwImageAllocatePixels failed (%dx%d)", w, h);
				RwImageDestroy(image);
				return false;
			}

			// Copy row by row: the RwImage stride can be padded.
			const uint8_t* src = entry.pending.data();
			uint8_t* dst = image->cpPixels;
			for (int row = 0; row < h; ++row)
			{
				memcpy(dst, src, static_cast<size_t>(w) * 4u);
				dst += image->stride;
				src += static_cast<size_t>(w) * 4u;
			}

			RwInt32 rw = 0, rh = 0, depth = 0, flags = 0;
			RwImageFindRasterFormat(image, rwRASTERTYPETEXTURE, &rw, &rh, &depth, &flags);
			entry.raster = RwRasterCreate(rw, rh, depth, flags);
			if (!entry.raster)
			{
				HUD_LOGW("RwRasterCreate failed (%dx%d)", w, h);
				RwImageDestroy(image);
				return false;
			}

			RwRasterSetFromImage(entry.raster, image);
			RwImageDestroy(image);

			entry.texW = w;
			entry.texH = h;
		}
		else
		{
			RwImage* image = RwImageCreate(w, h, 32);
			if (!image)
			{
				return false;
			}
			if (!RwImageAllocatePixels(image))
			{
				RwImageDestroy(image);
				return false;
			}

			const uint8_t* src = entry.pending.data();
			uint8_t* dst = image->cpPixels;
			for (int row = 0; row < h; ++row)
			{
				memcpy(dst, src, static_cast<size_t>(w) * 4u);
				dst += image->stride;
				src += static_cast<size_t>(w) * 4u;
			}

			RwRasterSetFromImage(entry.raster, image);
			RwImageDestroy(image);
		}

		entry.dirty = false;
		return true;
	}

	void drawQuad(RwRaster* raster, float x, float y, float w, float h)
	{
		if (!raster || w <= 0.0f || h <= 0.0f)
		{
			return;
		}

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
		RwIm2DVertexSetU(&verts[1], 1.0f, recipNearClip);
		RwIm2DVertexSetV(&verts[1], 0.0f, recipNearClip);

		RwIm2DVertexSetScreenX(&verts[2], x + w);
		RwIm2DVertexSetScreenY(&verts[2], y + h);
		RwIm2DVertexSetU(&verts[2], 1.0f, recipNearClip);
		RwIm2DVertexSetV(&verts[2], 1.0f, recipNearClip);

		RwIm2DVertexSetScreenX(&verts[3], x);
		RwIm2DVertexSetScreenY(&verts[3], y + h);
		RwIm2DVertexSetU(&verts[3], 0.0f, recipNearClip);
		RwIm2DVertexSetV(&verts[3], 1.0f, recipNearClip);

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
				entry.h * static_cast<float>(screenH));
		}

		float zeroRect[4] = { 0.0f, 0.0f, 0.0f, 0.0f };
		setScissorRect(zeroRect);
	}
}

/* ------------------------------------------------------------------------- */
/* JNI bridge: OffscreenHud.java (offscreen WebView -> pixels)                */
/* ------------------------------------------------------------------------- */

extern "C" JNIEXPORT void JNICALL
Java_ro_alynsampmobile_game_ui_widgets_OffscreenHud_nativePush(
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
Java_ro_alynsampmobile_game_ui_widgets_OffscreenHud_nativeSetVisible(
	JNIEnv*, jclass, jint id, jboolean visible)
{
	HudTexture::setVisible(id, visible != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_ro_alynsampmobile_game_ui_widgets_OffscreenHud_nativeDestroy(
	JNIEnv*, jclass, jint id)
{
	HudTexture::destroy(id);
}

extern "C" JNIEXPORT void JNICALL
Java_ro_alynsampmobile_game_ui_widgets_OffscreenHud_nativeDestroyAll(
	JNIEnv*, jclass)
{
	HudTexture::destroyAll();
}
