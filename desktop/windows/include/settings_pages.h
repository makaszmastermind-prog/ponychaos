#pragma once

constexpr int PonySettingsPageCount = 4;

inline int PonyNormalizeSettingsPage(int page) noexcept {
    if (page < 0) return 0;
    if (page >= PonySettingsPageCount) return PonySettingsPageCount - 1;
    return page;
}

inline bool PonySettingsPageIsVisible(int controlPage, int activePage) noexcept {
    return controlPage >= 0 && controlPage < PonySettingsPageCount &&
        controlPage == activePage;
}
