#pragma once

class Patches {
public:
	static void preApply();
	static void apply();

	// Potato graphics mode (maximum FPS)
	static void applyPotato();
	static void applyPotatoRuntime();

	// Max graphics mode (2x draw distance + high detail near the player)
	static void applyMax();
	static void applyMaxRuntime();

	// Dispatch to the runtime enforcement for the selected graphics mode.
	static void applyGraphicsRuntime();

	static void allocPlayers();
	static void initBetterPoolsSize();
};
