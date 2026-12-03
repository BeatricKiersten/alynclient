#pragma once

//
// AlynWeb — server-driven HTML/JS UI over custom RakNet RPCs.
//
// Wire protocol (RPC 208 = server -> client, RPC 209 = client -> server):
//
//   S2C (208):
//     uint8  opcode
//     CREATE     (1): uint16 viewId, uint8 interactive, float x, float y, float w, float h,
//                      uint32 htmlLen,  uint8[htmlLen] html
//     DESTROY    (2): uint16 viewId
//     VISIBLE    (3): uint16 viewId, uint8 visible
//     EXECUTE    (4): uint16 viewId, uint32 jsLen, uint8[jsLen] js
//     EVENT      (5): uint16 viewId, uint32 evLen, uint8[evLen] event,
//                      uint32 payLen, uint8[payLen] payload
//     PAUSE      (6): uint8 paused (all views)
//     DESTROY_ALL(7): -
//
//   C2S (209):
//     EVENT  (1): uint16 viewId, uint8 evLen, uint8[evLen] event,
//                 uint32 payLen, uint8[payLen] payload
//     CLOSED (2): uint16 viewId
//

#include <RakNet/RakClientInterface.h>

void RegisterWebRPCs(RakClientInterface* pRakClient);
void UnregisterWebRPCs(RakClientInterface* pRakClient);

namespace WebRPC
{
	void SendEventToServer(uint16_t viewId, const char* event, const char* payload);
	void SendClosedToServer(uint16_t viewId);
}
