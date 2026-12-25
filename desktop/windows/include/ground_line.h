#pragma once

#include <cmath>
#include <vector>

// Detect a strong colour transition in the lower part of a panorama. The
// caller supplies normalized row positions so skipped transparent rows do not
// shift the detected location. If no clear horizon exists, keep the fallback.
inline float PonyDetectGroundLineFraction(
    const std::vector<float>& rowLuminance,
    const std::vector<float>& rowFractions,
    float fallbackFraction = 0.905f,
    float minimumDelta = 2.0f) {
    if (rowLuminance.size() < 2 ||
        rowLuminance.size() != rowFractions.size()) {
        return fallbackFraction;
    }

    float largestDelta = minimumDelta;
    std::size_t bestIndex = rowLuminance.size();
    for (std::size_t i = 1; i < rowLuminance.size(); ++i) {
        const float delta = std::fabs(rowLuminance[i] - rowLuminance[i - 1]);
        if (std::isfinite(delta) && delta > largestDelta) {
            largestDelta = delta;
            bestIndex = i;
        }
    }

    if (bestIndex >= rowFractions.size()) return fallbackFraction;
    const float detected = rowFractions[bestIndex];
    if (!std::isfinite(detected)) return fallbackFraction;
    return detected < 0.60f || detected > 0.95f
        ? fallbackFraction : detected;
}
