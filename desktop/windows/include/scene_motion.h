#pragma once

#include <cmath>

inline float PonyPositiveLoopOffset(float seconds, float speedPixelsPerSecond,
                                    float loopWidth) {
    if (!std::isfinite(seconds) || !std::isfinite(speedPixelsPerSecond) ||
        !std::isfinite(loopWidth) || loopWidth <= 0.0f) return 0.0f;
    const float safeSeconds = seconds > 0.0f ? seconds : 0.0f;
    const float safeSpeed = speedPixelsPerSecond > 0.0f ? speedPixelsPerSecond : 0.0f;
    const float raw = std::fmod(safeSeconds * safeSpeed, loopWidth);
    return raw < 0.0f ? raw + loopWidth : raw;
}

inline float PonySnowTravel(float seconds, float speedPixelsPerSecond,
                            float parallaxFactor) {
    if (!std::isfinite(seconds) || !std::isfinite(speedPixelsPerSecond) ||
        !std::isfinite(parallaxFactor)) return 0.0f;
    const float safeSeconds = seconds > 0.0f ? seconds : 0.0f;
    const float safeSpeed = speedPixelsPerSecond > 0.0f ? speedPixelsPerSecond : 0.0f;
    const float safeParallax = parallaxFactor > 0.0f ? parallaxFactor : 0.0f;
    return safeSeconds * safeSpeed * safeParallax;
}

inline int PonyIntegerScale(int sourceHeight, int targetHeight) {
    if (sourceHeight <= 0 || targetHeight <= 0) return 1;
    const int scale = (targetHeight + sourceHeight / 2) / sourceHeight;
    return scale < 1 ? 1 : scale;
}
