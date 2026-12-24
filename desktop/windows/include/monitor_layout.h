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

inline bool PonyRectContainsRect(const RECT& outer, const RECT& inner) {
    return outer.left <= inner.left && outer.top <= inner.top &&
           outer.right >= inner.right && outer.bottom >= inner.bottom;
}

inline bool PonySameRect(const RECT& a, const RECT& b) {
    return a.left == b.left && a.top == b.top &&
           a.right == b.right && a.bottom == b.bottom;
}
