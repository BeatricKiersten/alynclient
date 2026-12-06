#include "Cull.h"
#include "Game.h"
#include "../Net/NetGame.h"
#include "../Settings.h"
#include "../Client.h"

#include <cfloat>
#include <cmath>

extern NetGame* pNetGame;

namespace {
	sa::CVector g_refPos = {0.0f, 0.0f, 0.0f};

	float g_objectRenderSq = FLT_MAX;
	float g_objectOutSq = FLT_MAX;
	float g_objectInSq = FLT_MAX;
	float g_pedOutSq = FLT_MAX;
	float g_pedInSq = FLT_MAX;

	float currentFarClip()
	{
		// Cache the resolved symbol, but only once the symbol table is ready.
		// g_saSym may still be null on an early call; caching that would disable
		// culling for the whole session.
		static float* pFarClip = nullptr;
		if (!pFarClip) {
			if (!g_saSym) {
				return 0.0f;
			}
			pFarClip = g_saSym->GetSymbol<float*>("_ZN9CRenderer16ms_fFarClipPlaneE");
			if (!pFarClip) {
				return 0.0f;
			}
		}

		float value = *pFarClip;
		if (value < 40.0f || value > 1000.0f) {
			return 0.0f;
		}

		return value;
	}

	float sq(float value)
	{
		return value * value;
	}

	sa::CCamera* theCamera()
	{
		// Resolve lazily and cache once the symbol table is ready. Never
		// dereference the symbol before that.
		static sa::CCamera* camera = nullptr;
		if (!camera && g_saSym) {
			camera = g_saSym->GetSymbol<sa::CCamera*>("TheCamera");
		}
		return camera;
	}
}

void Cull::Update()
{
	// Reference: local player, or the camera while spectating / driving an RC
	// vehicle. This mirrors CEntity::GetDistanceFromLocalPlayerPed().
	bool useCamera = false;

	if (pNetGame && pNetGame->GetPlayerPool()) {
		CLocalPlayer* pLocalPlayer = pNetGame->GetPlayerPool()->GetLocalPlayer();
		if (pLocalPlayer && (pLocalPlayer->IsSpectating() || pLocalPlayer->IsInRCMode())) {
			useCamera = true;
		}
	}

	// Resolve the reference position without ever calling Game::FindPlayerPed().
	// That helper lazily constructs a CPlayerPed, whose constructor calls into
	// the scripting VM; doing that during early startup (before the game and
	// scripting are initialized) crashes. GamePool_FindPlayerPed() only reads
	// the real ped from CWorld::Players and returns null while it does not exist.
	bool haveRef = false;

	if (useCamera) {
		sa::CCamera* camera = theCamera();
		if (camera) {
			g_refPos = camera->m_mCameraMatrix.m_pos;
			haveRef = true;
		}
	}
	else {
		sa::CPed* pLocalPed = GamePool_FindPlayerPed();
		if (pLocalPed && !IsEntityPlaceable(pLocalPed)) {
			g_refPos = pLocalPed->GetPosition();
			haveRef = true;
		}
	}

	float farClip = currentFarClip();
	if (!haveRef || farClip <= 0.0f) {
		// Renderer not ready yet: keep culling disabled instead of deleting the
		// whole world at startup.
		g_objectRenderSq = FLT_MAX;
		g_objectOutSq = FLT_MAX;
		g_objectInSq = FLT_MAX;
		g_pedOutSq = FLT_MAX;
		g_pedInSq = FLT_MAX;
		return;
	}

	const bool aggressive = Settings::potato();

	float objectRender;
	float objectOut;
	float objectIn;
	float pedOut;
	float pedIn;

	if (aggressive) {
		// Potato: props outside 75% of the far clip are not submitted to the
		// renderer, and objects/peds beyond the far clip are removed from the
		// world entirely. World geometry is untouched.
		objectRender = farClip * 0.75f;
		objectOut = farClip;
		objectIn = objectRender * 1.15f;
		pedOut = farClip * 1.15f;
		pedIn = farClip;
	}
	else {
		// Normal: only cull what is already outside the far clip. No visible
		// change, but far entities stop being simulated.
		objectRender = farClip * 1.10f;
		objectOut = farClip * 1.30f;
		objectIn = farClip * 1.15f;
		pedOut = farClip * 1.30f;
		pedIn = farClip * 1.15f;
	}

	if (objectIn >= objectOut) {
		objectIn = objectOut - 10.0f;
	}
	if (pedIn >= pedOut) {
		pedIn = pedOut - 10.0f;
	}

	g_objectRenderSq = sq(objectRender);
	g_objectOutSq = sq(objectOut);
	g_objectInSq = sq(objectIn);
	g_pedOutSq = sq(pedOut);
	g_pedInSq = sq(pedIn);
}

float Cull::DistanceSqTo(float x, float y, float z)
{
	const float dx = x - g_refPos.x;
	const float dy = y - g_refPos.y;
	const float dz = z - g_refPos.z;

	return dx * dx + dy * dy + dz * dz;
}

float Cull::ObjectRenderDistanceSq()
{
	return g_objectRenderSq;
}

float Cull::ObjectStreamOutDistanceSq()
{
	return g_objectOutSq;
}

float Cull::ObjectStreamInDistanceSq()
{
	return g_objectInSq;
}

float Cull::PedStreamOutDistanceSq()
{
	return g_pedOutSq;
}

float Cull::PedStreamInDistanceSq()
{
	return g_pedInSq;
}
