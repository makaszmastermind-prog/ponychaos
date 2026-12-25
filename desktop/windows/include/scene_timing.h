#pragma once

#include <cmath>
#include <climits>

inline unsigned int PonyTimerEpoch(double elapsedSeconds,
                                   unsigned int intervalSeconds) noexcept {
    if (intervalSeconds == 0U || !std::isfinite(elapsedSeconds) ||
        elapsedSeconds <= 0.0) {
        return 0U;
    }

    const double epoch = std::floor(
        elapsedSeconds / static_cast<double>(intervalSeconds));
    if (epoch >= static_cast<double>(UINT_MAX)) return UINT_MAX;
    return static_cast<unsigned int>(epoch);
}
