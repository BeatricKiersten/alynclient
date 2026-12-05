#include "../Game/Game.h"
#include "NetGame.h"

extern Game* pGame;

CObjectPool::CObjectPool()
{
	for (OBJECTID ObjectID = 0; ObjectID < MAX_OBJECTS; ObjectID++) {
		m_bObjectSlotState[ObjectID] = false;
		m_pObjects[ObjectID] = nullptr;
	}
	m_iObjectCount = 0;
}

CObjectPool::~CObjectPool()
{
	for (OBJECTID ObjectID = 0; ObjectID < MAX_OBJECTS; ObjectID++) {
		Delete(ObjectID);
	}
}

/**
 * @param ObjectID
 * @param iModel
 * @param vecPos
 * @param vecRot
 * @param fDrawDistance
 * @return
 */
bool CObjectPool::New(OBJECTID ObjectID, int iModel, sa::CVector vecPos, sa::CVector vecRot, float fDrawDistance)
{
	spdlog::info("obj id: {} modelid: {}", ObjectID, iModel);

	if (m_pObjects[ObjectID] != nullptr) {
		Delete(ObjectID);
	}

	m_pObjects[ObjectID] = pGame->NewObject(iModel, vecPos, vecRot, fDrawDistance);
	if (!m_pObjects[ObjectID]) return false;

	m_bObjectSlotState[ObjectID] = true;

	sa::CEntity* pEntity = m_pObjects[ObjectID]->m_entity;
	if (pEntity) {
		m_entityToId[pEntity] = ObjectID;
	}

	return true;
}

bool CObjectPool::Delete(OBJECTID ObjectID)
{
	if (ObjectID < MAX_OBJECTS && m_bObjectSlotState[ObjectID]) {
		CObject* pObject = m_pObjects[ObjectID];
		if (pObject) {
			sa::CEntity* pEntity = pObject->m_entity;
			if (pEntity) {
				// Only drop the mapping if it still points at this slot; a
				// recycled GTA entity address may already belong to a newer
				// object.
				auto it = m_entityToId.find(pEntity);
				if (it != m_entityToId.end() && it->second == ObjectID) {
					m_entityToId.erase(it);
				}
			}

			delete m_pObjects[ObjectID];
			m_pObjects[ObjectID] = nullptr;
			m_bObjectSlotState[ObjectID] = false;
		}
	}

	return true;
}

OBJECTID CObjectPool::FindIDFromGtaPtr(sa::CEntity* pGtaObject)
{
	if (!pGtaObject) {
		return INVALID_OBJECT_ID;
	}

	auto it = m_entityToId.find(pGtaObject);
	if (it == m_entityToId.end()) {
		return INVALID_OBJECT_ID;
	}

	OBJECTID ObjectID = it->second;
	if (ObjectID < MAX_OBJECTS && m_bObjectSlotState[ObjectID] && m_pObjects[ObjectID]) {
		return ObjectID;
	}

	m_entityToId.erase(it);
	return INVALID_OBJECT_ID;
}

/**
 * @param pGtaObject
 * @return
 */
CObject* CObjectPool::FindObjectFromGtaPtr(sa::CEntity* pGtaObject)
{
	if (!pGtaObject) {
		return nullptr;
	}

	auto it = m_entityToId.find(pGtaObject);
	if (it == m_entityToId.end()) {
		return nullptr;
	}

	OBJECTID ObjectID = it->second;
	if (ObjectID < MAX_OBJECTS && m_bObjectSlotState[ObjectID] && m_pObjects[ObjectID]) {
		return m_pObjects[ObjectID];
	}

	m_entityToId.erase(it);
	return nullptr;
}

void CObjectPool::Process()
{
	static uint32_t s_dwLastTick = 0;

	if (s_dwLastTick == 0) {
		s_dwLastTick = GetTickCount();
	}

	uint32_t dwThisTick = GetTickCount();
	float fElapsedTime = (dwThisTick - s_dwLastTick) / 1000.0f;

	for (OBJECTID i = 0; i < MAX_OBJECTS; i++) {
		if (m_bObjectSlotState[i]) {
			m_pObjects[i]->Process(fElapsedTime);
		}
	}

	s_dwLastTick = dwThisTick;
}

void CObjectPool::ProcessMaterialText()
{
	// Called every frame from the CGame::Process hook. Generating a material
	// text texture is a one-shot, expensive operation per object; polling the
	// whole pool at ~4 Hz instead of every frame is visually indistinguishable
	// but keeps it off the hot path.
	static uint32_t s_dwLastProcessTick = 0;
	uint32_t dwNow = GetTickCount();

	if (s_dwLastProcessTick != 0 && (dwNow - s_dwLastProcessTick) < 250) {
		return;
	}

	s_dwLastProcessTick = dwNow;

	for (OBJECTID ObjectID = 0; ObjectID < MAX_OBJECTS; ObjectID++) {
		if (m_pObjects[ObjectID] && m_bObjectSlotState[ObjectID]) {
			m_pObjects[ObjectID]->ProcessMaterialText();
		}
	}
}
