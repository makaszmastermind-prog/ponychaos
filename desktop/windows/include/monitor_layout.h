#pragma once

#include <windows.h>

inline RECT PonyScreenRectToParentClient(const RECT& screenRect,
                                         POINT parentClientOriginOnScreen) {
    return RECT{
        screenRect.left - parentClientOriginOnScreen.x,
        screenRect.top - parentClientOriginOnScreen.y,
        screenRect.right - parentClientOriginOnScreen.x,
        screenRect.bottom - parentClientOriginOnScreen.y
    };
}

inline bool PonyRectIsValid(const RECT& rect) {
    return rect.right > rect.left && rect.bottom > rect.top;
}

inline bool PonyRectanglesOverlap(const RECT& a, const RECT& b) {
    return a.left < b.right && b.left < a.right &&
           a.top < b.bottom && b.top < a.bottom;
}
