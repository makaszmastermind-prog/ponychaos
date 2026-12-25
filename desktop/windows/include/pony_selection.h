#pragma once

#include <algorithm>
#include <cstddef>
#include <vector>

// Resolve candidate sprite indices into a unique ordered selection. The
// caller should cap the requested visible count to spriteCount first.
inline std::vector<std::size_t> PonyUniqueSpriteIndices(
    const std::vector<std::size_t>& candidates,
    std::size_t spriteCount) {
    std::vector<std::size_t> result;
    if (spriteCount == 0) return result;
    result.reserve((std::min)(candidates.size(), spriteCount));

    for (const std::size_t candidate : candidates) {
        if (result.size() >= spriteCount) break;
        std::size_t index = candidate % spriteCount;
        std::size_t probes = 0;
        while (probes < spriteCount &&
               std::find(result.begin(), result.end(), index) != result.end()) {
            index = (index + 1U) % spriteCount;
            ++probes;
        }
        if (probes < spriteCount) result.push_back(index);
    }
    return result;
}
