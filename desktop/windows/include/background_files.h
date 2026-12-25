#pragma once

#include <algorithm>
#include <cwctype>
#include <filesystem>
#include <string>

inline std::wstring PonyLowercaseFilename(const std::filesystem::path& path) {
    std::wstring filename = path.filename().wstring();
    std::transform(filename.begin(), filename.end(), filename.begin(),
        [](wchar_t ch) { return static_cast<wchar_t>(std::towlower(ch)); });
    return filename;
}

inline bool PonyIsSupportedBackgroundFile(const std::filesystem::path& path) {
    std::wstring extension = path.extension().wstring();
    std::transform(extension.begin(), extension.end(), extension.begin(),
        [](wchar_t ch) { return static_cast<wchar_t>(std::towlower(ch)); });
    return extension == L".png" || extension == L".jpg" ||
        extension == L".jpeg" || extension == L".jfif" ||
        extension == L".bmp" || extension == L".webp" ||
        extension == L".gif";
}

inline bool PonyIsSeamlessPanoramaFile(const std::filesystem::path& path) {
    const std::wstring filename = PonyLowercaseFilename(path);
    return filename == L"winter_pixel_art_seamless_no_sky_stars.jpg" ||
        filename == L"winter_pixel_art_seamless_no_sky_stars.png" ||
        filename == L"panorama.png" ||
        filename == L"winter_forest_panorama.jfif";
}
