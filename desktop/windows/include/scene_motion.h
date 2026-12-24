#pragma once

#include <algorithm>
#include <cmath>

inline float PonyPositiveLoopOffset(float seconds, float speedPixelsPerSecond,
                                    float loopWidth) {
    if (!std::isfinite(seconds) || !std::isfinite(speedPixelsPerSecond) ||
        !std::isfinite(loopWidth) || loopWidth <= 0.0f) return 0.0f;
    const float raw = std::fmod(std::max(0.0f, seconds) *
                                std::max(0.0f, speedPixelsPerSecond), loopWidth);
    return raw < 0.0f ? raw + loopWidth : raw;
}

inline float PonySnowTravel(float seconds, float speedPixelsPerSecond,
                            float parallaxFactor) {
    if (!std::isfinite(seconds) || !std::isfinite(speedPixelsPerSecond) ||
        !std::isfinite(parallaxFactor)) return 0.0f;
    return std::max(0.0f, seconds) * std::max(0.0f, speedPixelsPerSecond) *
           std::max(0.0f, parallaxFactor);
}

inline int PonyIntegerScale(int sourceHeight, int targetHeight) {
    if (sourceHeight <= 0 || targetHeight <= 0) return 1;
    return std::max(1, (targetHeight + sourceHeight / 2) / sourceHeight);
}
