#pragma once

// Distance-based culling helpers.
//
// The renderer itself already frustum-culls. These helpers target a different
// cost: entities that are outside the visible range but are still simulated by
// the game world (and, for SA-MP objects, still submitted to CObject::Render).
//
// Thresholds are derived from the current CRenderer far clip, so the helper
// itself never changes the view distance: Full leaves the player's setting
// alone, Max raises the far clip in Patches (2x) and these thresholds follow
// it automatically, and Potato tightens the object render distance further.
namespace Cull {
	// Refresh the reference position and thresholds. Call once per game frame.
	void Update();

	// Squared distance from the cached reference (local player, or camera while
	// spectating / RC mode).
	float DistanceSqTo(float x, float y, float z);

	// Squared thresholds. "Out" is where an entity is removed from the world,
	// "In" is where it is added back. The gap acts as hysteresis.
	float ObjectRenderDistanceSq();
	float ObjectStreamOutDistanceSq();
	float ObjectStreamInDistanceSq();
	float PedStreamOutDistanceSq();
	float PedStreamInDistanceSq();
}
