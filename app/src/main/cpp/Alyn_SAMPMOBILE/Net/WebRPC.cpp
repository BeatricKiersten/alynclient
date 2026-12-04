#include "WebRPC.h"

#include "../Client.h"
#include "../Game/Game.h"
#include "NetGame.h"
#include "../Java/Java.h"

#include <spdlog/spdlog.h>

#include <chrono>
#include <cstdint>
#include <cstring>
#include <string>

extern NetGame* pNetGame;
extern Java* g_java;

namespace
{
	constexpr uint32_t kMaxStringSize = 1024 * 1024; // 1 MB guard per string field

	enum WebS2COpcode : uint8_t
	{
		WEB_OP_CREATE = 1,
		WEB_OP_DESTROY = 2,
		WEB_OP_VISIBLE = 3,
		WEB_OP_EXECUTE = 4,
		WEB_OP_EVENT = 5,
		WEB_OP_PAUSE = 6,
		WEB_OP_DESTROY_ALL = 7,
		WEB_OP_BOUNDS = 8,
		WEB_OP_INTERACTIVE = 9,
	};

	enum WebC2SOpcode : uint8_t
	{
		WEB_C2S_EVENT = 1,
		WEB_C2S_CLOSED = 2,
	};

	bool readString(RakNet::BitStream& bs, std::string& out)
	{
		uint32_t length = 0;
		if (!bs.Read(length)) return false;
		if (length > kMaxStringSize) {
			spdlog::warn("WebRPC: string too long ({} bytes), dropping", length);
			return false;
		}

		out.resize(length);
		if (length > 0 && !bs.Read(&out[0], static_cast<unsigned int>(length))) return false;

		return true;
	}

	uint64_t nowMs()
	{
		return std::chrono::duration_cast<std::chrono::milliseconds>(
			std::chrono::steady_clock::now().time_since_epoch()).count();
	}

	void handleWebS2C(RPCParameters* rpcParams)
	{
		if (!g_java) return;

		auto data = reinterpret_cast<unsigned char*>(rpcParams->input);
		int bitLength = rpcParams->numberOfBitsOfData;
		RakNet::BitStream bsData(data, (bitLength / 8) + 1, false);

		uint8_t opcode = 0;
		if (!bsData.Read(opcode)) return;

		switch (opcode)
		{
			case WEB_OP_CREATE:
			{
				uint16_t viewId = 0;
				uint8_t interactive = 0;
				float x = 0.0f, y = 0.0f, w = 1.0f, h = 1.0f;
				std::string html;

				if (!bsData.Read(viewId) || !bsData.Read(interactive) ||
					!bsData.Read(x) || !bsData.Read(y) || !bsData.Read(w) || !bsData.Read(h) ||
					!readString(bsData, html))
				{
					return;
				}

				// Optional trailing state flag: 0 = shared (pooled WebView, the
				// default), 1 = static (dedicated WebView pinned to this viewid,
				// keeps its DOM/JS state for cheap Web_Send/Web_Execute updates).
				// Old servers do not send it, so a failed read is not an error.
				uint8_t state = 0;
				bsData.Read(state);

				spdlog::info("WebRPC: CREATE view {} (html {} bytes, state {}) t={}",
					viewId, html.size(), (int) state, nowMs());
				g_java->webCreate(viewId, x, y, w, h, interactive != 0, (int) state);
				g_java->webLoadHtml(viewId, html.c_str());
				break;
			}

			case WEB_OP_DESTROY:
			{
				uint16_t viewId = 0;
				if (!bsData.Read(viewId)) return;

				spdlog::info("WebRPC: DESTROY view {}", viewId);
				g_java->webDestroy(viewId);
				break;
			}

			case WEB_OP_VISIBLE:
			{
				uint16_t viewId = 0;
				uint8_t visible = 0;
				if (!bsData.Read(viewId) || !bsData.Read(visible)) return;

				spdlog::info("WebRPC: VISIBLE view {} show={} t={}", viewId, visible, nowMs());
				g_java->webSetVisible(viewId, visible != 0);
				break;
			}

			case WEB_OP_EXECUTE:
			{
				uint16_t viewId = 0;
				std::string js;

				if (!bsData.Read(viewId) || !readString(bsData, js)) return;

				g_java->webExecuteJs(viewId, js.c_str());
				break;
			}

			case WEB_OP_EVENT:
			{
				uint16_t viewId = 0;
				std::string event, payload;

				if (!bsData.Read(viewId) || !readString(bsData, event) || !readString(bsData, payload)) return;

				g_java->webSendEvent(viewId, event.c_str(), payload.c_str());
				break;
			}

			case WEB_OP_PAUSE:
			{
				uint8_t paused = 0;
				if (!bsData.Read(paused)) return;

				g_java->webPause(paused != 0);
				break;
			}

			case WEB_OP_DESTROY_ALL:
			{
				g_java->webDestroyAll();
				break;
			}

			case WEB_OP_BOUNDS:
			{
				uint16_t viewId = 0;
				float x = 0.0f, y = 0.0f, w = 1.0f, h = 1.0f;

				if (!bsData.Read(viewId) ||
					!bsData.Read(x) || !bsData.Read(y) || !bsData.Read(w) || !bsData.Read(h))
				{
					return;
				}

				g_java->webSetBounds(viewId, x, y, w, h);
				break;
			}

			case WEB_OP_INTERACTIVE:
			{
				uint16_t viewId = 0;
				uint8_t interactive = 1;
				if (!bsData.Read(viewId) || !bsData.Read(interactive)) return;

				g_java->webSetInteractive(viewId, interactive != 0);
				break;
			}

			default:
				spdlog::warn("WebRPC: unknown opcode {}", opcode);
				break;
		}
	}
}

namespace WebRPC
{
	void SendEventToServer(uint16_t viewId, const char* event, const char* payload)
	{
		if (!pNetGame || pNetGame->GetGameState() != GAMESTATE_CONNECTED) return;

		RakClientInterface* pRakClient = pNetGame->GetRakClient();
		if (!pRakClient) return;

		const char* eventText = event ? event : "";
		const char* payloadText = payload ? payload : "";

		size_t eventLength = strlen(eventText);
		size_t payloadLength = strlen(payloadText);
		if (eventLength > 255 || payloadLength > kMaxStringSize) {
			spdlog::warn("WebRPC: outgoing event dropped (ev {} / payload {})", eventLength, payloadLength);
			return;
		}

		RakNet::BitStream bsSend;
		bsSend.Write(static_cast<uint8_t>(WEB_C2S_EVENT));
		bsSend.Write(viewId);
		bsSend.Write(static_cast<uint8_t>(eventLength));
		if (eventLength > 0) bsSend.Write(eventText, static_cast<unsigned int>(eventLength));
		bsSend.Write(static_cast<uint32_t>(payloadLength));
		if (payloadLength > 0) bsSend.Write(payloadText, static_cast<unsigned int>(payloadLength));

		pRakClient->RPC(&RPC_WebC2S, &bsSend, HIGH_PRIORITY, RELIABLE_ORDERED, 0, false, UNASSIGNED_NETWORK_ID, nullptr);
	}

	void SendClosedToServer(uint16_t viewId)
	{
		if (!pNetGame || pNetGame->GetGameState() != GAMESTATE_CONNECTED) return;

		RakClientInterface* pRakClient = pNetGame->GetRakClient();
		if (!pRakClient) return;

		RakNet::BitStream bsSend;
		bsSend.Write(static_cast<uint8_t>(WEB_C2S_CLOSED));
		bsSend.Write(viewId);

		pRakClient->RPC(&RPC_WebC2S, &bsSend, HIGH_PRIORITY, RELIABLE_ORDERED, 0, false, UNASSIGNED_NETWORK_ID, nullptr);
	}
}

void RegisterWebRPCs(RakClientInterface* pRakClient)
{
	spdlog::info("Registering web RPC's..");

	pRakClient->RegisterAsRemoteProcedureCall(&RPC_WebS2C, handleWebS2C);
}

void UnregisterWebRPCs(RakClientInterface* pRakClient)
{
	// hide any server-driven web UI before tearing the connection down
	if (g_java) g_java->webDestroyAll();

	pRakClient->UnregisterAsRemoteProcedureCall(&RPC_WebS2C);
}
