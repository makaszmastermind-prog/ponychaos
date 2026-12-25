#pragma once

#include <algorithm>
#include <cwctype>
#include <filesystem>
#include <string>

inline bool PonyIsSupportedBackgroundFile(const std::filesystem::path& path) {
    std::wstring extension = path.extension().wstring();
    std::transform(extension.begin(), extension.end(), extension.begin(),
        [](wchar_t ch) { return static_cast<wchar_t>(std::towlower(ch)); });
    return extension == L".png" || extension == L".jpg" ||
        extension == L".jpeg" || extension == L".jfif" ||
        extension == L".bmp" || extension == L".webp" ||
        extension == L".gif";
}
