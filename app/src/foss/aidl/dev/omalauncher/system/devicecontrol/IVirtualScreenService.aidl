package dev.omalauncher.system.devicecontrol;

import android.view.Surface;

interface IVirtualScreenService {
    int createDisplay(in Surface surface, int width, int height, int densityDpi) = 0;
    void releaseDisplay(int displayId, boolean evacuate) = 1;
    boolean tap(int displayId, int x, int y) = 2;
    boolean swipe(int displayId, int x1, int y1, int x2, int y2, long durationMs) = 3;
    boolean key(int displayId, int keyCode) = 4;
    boolean pasteText(int displayId, String text) = 5;
    boolean setClipboard(String text) = 6;
    void releaseAll(boolean evacuate) = 7;
    boolean ensureDisplayAwake(int displayId) = 8;
    void setDisplayKeepAwake(int displayId, boolean awake) = 9;
    boolean grantTempDozeWhitelist(String packageName, long durationMs) = 10;
    boolean typeText(int displayId, String text) = 11;
    void destroy() = 16777114;
}
