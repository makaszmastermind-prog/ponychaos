#pragma once

#include <algorithm>
#include <cmath>
#include <limits>

inline unsigned int PonyTimerEpoch(double elapsedSeconds,
                                   unsigned int intervalSeconds) noexcept {
    if (intervalSeconds == 0U || !std::isfinite(elapsedSeconds) ||
        elapsedSeconds <= 0.0) return 0U;
    const double epoch = std::floor(
        elapsedSeconds / static_cast<double>(intervalSeconds));
    return static_cast<unsigned int>(std::min(epoch,
        static_cast<double>(std::numeric_limits<unsigned int>::max())));
}
