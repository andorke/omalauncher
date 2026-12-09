package dev.omalauncher.system.devicecontrol;

import android.view.Surface;

interface IVirtualScreenService {
    int createDisplay(in Surface surface, int width, int height, int densityDpi) = 0;
    void releaseDisplay(boolean evacuate) = 1;
    boolean tap(int x, int y) = 2;
    boolean swipe(int x1, int y1, int x2, int y2, long durationMs) = 3;
    boolean key(int keyCode) = 4;
    boolean pasteText(String text) = 5;
    boolean setClipboard(String text) = 6;
    void destroy() = 16777114;
}
