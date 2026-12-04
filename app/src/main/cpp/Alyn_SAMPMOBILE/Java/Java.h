//
// Created by ALYN on 2024/8/25.
//

#ifndef SA_MP_MOBILE_JAVA_H
#define SA_MP_MOBILE_JAVA_H

#include <jni.h>

class Java {
public:
	Java(JNIEnv* env, jobject sampObj, jobject uiObj);
	JNIEnv* getEnv();

	void setPauseState(bool pause);

	void showLoadingScreen(bool show);
	void showKeyboard(bool show);
	void showDialog(int dialog_id, int dialog_style, char* title, char* message, char* button1, char* button2);
	void showEditObject(bool show);

	void showWantedLevel(bool show);
	void setWantedLevel(int level);

	void exitGame();

	void webCreate(int viewId, float x, float y, float w, float h, bool interactive, int state);
	void webDestroy(int viewId);
	void webSetVisible(int viewId, bool visible);
	void webSetBounds(int viewId, float x, float y, float w, float h);
	void webSetInteractive(int viewId, bool interactive);
	void webLoadHtml(int viewId, const char* html);
	void webExecuteJs(int viewId, const char* js);
	void webSendEvent(int viewId, const char* event, const char* payload);
	void webPause(bool paused);
	void webShowTestPage();
	void webDestroyAll();

	jobject sampActivity() { return m_sampActivity; }
	jobject uiActivity() { return m_uiActivity; }

private:
	jobject m_sampActivity;
	jobject m_uiActivity;

	jmethodID m_setPauseState;

	jmethodID m_showLoadingScreen;
	jmethodID m_showKeyboard;
	jmethodID m_showDialog;
	jmethodID m_showEditObject;

	jmethodID m_showWantedLevel;
	jmethodID m_setWantedLevel;

	jmethodID m_exitGame;

	jmethodID m_webCreate;
	jmethodID m_webDestroy;
	jmethodID m_webSetVisible;
	jmethodID m_webSetBounds;
	jmethodID m_webSetInteractive;
	jmethodID m_webLoadHtml;
	jmethodID m_webExecuteJs;
	jmethodID m_webSendEvent;
	jmethodID m_webPause;
	jmethodID m_webShowTestPage;
	jmethodID m_webDestroyAll;
};

extern Java* g_java;

#endif //SA_MP_MOBILE_JAVA_H
