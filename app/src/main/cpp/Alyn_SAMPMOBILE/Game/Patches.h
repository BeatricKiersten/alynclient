#pragma once

class Patches {
public:
	static void preApply();
	static void apply();

	// Potato graphics mode (maximum FPS)
	static void applyPotato();
	static void applyPotatoRuntime();

	static void allocPlayers();
	static void initBetterPoolsSize();
};
