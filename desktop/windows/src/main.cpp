#define UNICODE
#define _UNICODE
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX

#include <windows.h>
#include <windowsx.h>
#include <commdlg.h>
#include <shlobj.h>
#include "monitor_layout.h"
#include "pony_selection.h"
#include "scene_motion.h"
#include "ground_line.h"
#include "scene_timing.h"
#include "background_files.h"
#include "settings_pages.h"
#include <shellapi.h>
#include <shlwapi.h>
#include <d2d1.h>
#include <d2d1helper.h>
#include <dwrite.h>
#include <wincodec.h>
#include <wrl/client.h>
#include <propvarutil.h>

#include <algorithm>
#include <atomic>
#include <cwctype>
#include <array>
#include <cmath>
#include <cwchar>
#include <cstring>
#include <filesystem>
#include <memory>
#include <limits>
#include <iomanip>
#include <sstream>
#include <string>
#include <vector>
#include <set>
#include <random>

#pragma comment(lib, "d2d1.lib")
#pragma comment(lib, "dwrite.lib")
#pragma comment(lib, "windowscodecs.lib")
#pragma comment(lib, "ole32.lib")
#pragma comment(lib, "shell32.lib")
#pragma comment(lib, "shlwapi.lib")
#pragma comment(lib, "advapi32.lib")
#pragma comment(lib, "propsys.lib")

using Microsoft::WRL::ComPtr;

namespace {
constexpr wchar_t kClassName[] = L"PonyChaosDesktopWindow";
constexpr wchar_t kSettingsPageClassName[] = L"PonyChaosDesktopSettingsPage";
constexpr int kSettingsPageContentTop = 54;
constexpr wchar_t kAppName[] = L"Pony Chaos Desktop";
constexpr wchar_t kRunValue[] = L"PonyChaosDesktop";
constexpr UINT_PTR kTimer = 1;
constexpr UINT_PTR kManagerTimer = 2;
constexpr UINT kTrayMessage = WM_APP + 17;
constexpr UINT kPauseCommand = 1001;
constexpr UINT kStartupCommand = 1002;
constexpr UINT kExitCommand = 1003;
constexpr UINT kSettingsCommand = 1004;
constexpr UINT kFrameMessage = WM_APP + 18;
constexpr int kSettingsApply = 3001;
constexpr int kSettingsBackground = 3002;
constexpr int kSettingsAddPonies = 3003;
constexpr int kSettingsOpenData = 3004;
constexpr int kSettingsClose = 3005;
constexpr int kSettingsShowFps = 3006;
constexpr int kSettingsFpsColor = 3007;
constexpr int kSettingsOpenPonies = 3008;
constexpr int kSettingsOpenBackgrounds = 3009;
constexpr int kSettingsOpenLibrary = 3010;
constexpr int kSettingsBgDown = 3011;
constexpr int kSettingsBgUp = 3012;
constexpr int kSettingsPonyDown = 3013;
constexpr int kSettingsPonyUp = 3014;
constexpr int kSettingsLineUp = 3015;
constexpr int kSettingsLineDown = 3016;
constexpr int kSettingsSceneReset = 3017;
constexpr int kSettingsSnow = 3018;
constexpr int kSettingsPonyCount = 3019;
constexpr int kSettingsPonyTimer = 3020;
constexpr int kSettingsCalibrationLine = 3021;
constexpr int kSettingsPageDisplay = 3022;
constexpr int kSettingsPagePonies = 3023;
constexpr int kSettingsPageBackgrounds = 3024;
constexpr int kSettingsPageFolders = 3025;
constexpr int kSettingsBackgroundCombo = 3026;
constexpr int kSettingsBackgroundHeightDown = 3027;
constexpr int kSettingsBackgroundHeightUp = 3028;
constexpr int kSettingsBackgroundRefresh = 3029;
constexpr int kSettingsCopyBackgroundProfile = 3030;
constexpr UINT kFpsNotConfigured = std::numeric_limits<UINT>::max();
constexpr int kDebugEditY = 2101;
constexpr int kDebugUp = 2102;
constexpr int kDebugDown = 2103;
constexpr int kDebugUp10 = 2104;
constexpr int kDebugDown10 = 2105;
constexpr int kDebugEditScale = 2106;
constexpr int kDebugScaleDown1 = 2107;
constexpr int kDebugScaleUp1 = 2108;
constexpr int kDebugScaleDown5 = 2109;
constexpr int kDebugScaleUp5 = 2110;
constexpr int kDebugReset = 2111;
constexpr int kDebugClose = 2112;
constexpr int kDebugCopy = 2113;
constexpr int kDebugBgDown1 = 2114;
constexpr int kDebugBgUp1 = 2115;
constexpr int kDebugBgDown5 = 2116;
constexpr int kDebugBgUp5 = 2117;
constexpr int kDebugBgReset = 2118;
constexpr int kDebugEditBackground = 2119;

bool CopyUnicodeText(HWND owner, const std::wstring& value) {
    if (!OpenClipboard(owner)) return false;
    if (!EmptyClipboard()) {
        CloseClipboard();
        return false;
    }
    const SIZE_T bytes = (value.size() + 1) * sizeof(wchar_t);
    HGLOBAL memory = GlobalAlloc(GMEM_MOVEABLE, bytes);
    if (!memory) {
        CloseClipboard();
        return false;
    }
    void* destination = GlobalLock(memory);
    if (!destination) {
        GlobalFree(memory);
        CloseClipboard();
        return false;
    }
    std::memcpy(destination, value.c_str(), bytes);
    GlobalUnlock(memory);
    if (!SetClipboardData(CF_UNICODETEXT, memory)) {
        GlobalFree(memory);
        CloseClipboard();
        return false;
    }
    CloseClipboard();
    return true;
}

D2D1_COLOR_F C(BYTE r, BYTE g, BYTE b, BYTE a = 255) {
    return D2D1::ColorF(r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f);
}

std::wstring ExePath() {
    std::wstring path(32768, L'\0');
    DWORD n = GetModuleFileNameW(nullptr, path.data(), static_cast<DWORD>(path.size()));
    if (!n || n >= path.size()) return {};
    path.resize(n);
    return path;
}

std::filesystem::path ApplicationRootDirectoryPath() {
    const std::filesystem::path executable(ExePath());
    return executable.empty() ? std::filesystem::path{} : executable.parent_path();
}

std::filesystem::path AssetDirectoryPath() {
    const auto root = ApplicationRootDirectoryPath();
    return root.empty() ? std::filesystem::path{} : root / L"assets";
}

std::filesystem::path BackgroundAssetDirectoryPath() {
    return AssetDirectoryPath() / L"backgrounds";
}

std::filesystem::path PreferredWinterPanoramaAssetPath() {
    const auto backgrounds = ApplicationRootDirectoryPath() / L"Backgrounds";
    const std::array<std::filesystem::path, 2> candidates{
        backgrounds / L"winter_pixel_art_seamless_no_sky_stars.jpg",
        backgrounds / L"winter_pixel_art_seamless_no_sky_stars.png"
    };
    for (const auto& candidate : candidates) {
        std::error_code ec;
        if (std::filesystem::is_regular_file(candidate, ec)) return candidate;
    }
    return {};
}

std::filesystem::path PanoramaAssetPath() {
    // Prefer the original winter panorama, preserving either shipped encoding.
    const auto winter = PreferredWinterPanoramaAssetPath();
    if (!winter.empty()) return winter;
    const auto panorama = ApplicationRootDirectoryPath() / L"Backgrounds" /
        L"panorama.png";
    std::error_code ec;
    if (std::filesystem::is_regular_file(panorama, ec)) return panorama;
    return {};
}

std::filesystem::path PonyLibraryDirectoryPath() {
    return AssetDirectoryPath() / L"pony-library";
}
std::filesystem::path UserDataDirectoryPath() {
    const auto directory = ApplicationRootDirectoryPath();
    if (directory.empty()) return {};

    // Migrate old Documents data once, preserving the original files.
    static bool migrationChecked = false;
    if (!migrationChecked) {
        migrationChecked = true;
        wchar_t documents[MAX_PATH]{};
        if (SUCCEEDED(SHGetFolderPathW(nullptr, CSIDL_PERSONAL | CSIDL_FLAG_CREATE,
                nullptr, SHGFP_TYPE_CURRENT, documents))) {
            const auto legacy = std::filesystem::path(documents) / L"Pony Chaos";
            const auto newSettings = directory / L"settings.ini";
            std::error_code ec;
            if (std::filesystem::exists(legacy, ec) &&
                !std::filesystem::exists(newSettings, ec)) {
                const auto oldSettings = legacy / L"settings.ini";
                if (std::filesystem::is_regular_file(oldSettings, ec)) {
                    std::filesystem::copy_file(oldSettings, newSettings,
                        std::filesystem::copy_options::skip_existing, ec);
                }
                for (const wchar_t* folderName : { L"Ponies", L"Backgrounds" }) {
                    const auto oldFolder = legacy / folderName;
                    const auto newFolder = directory / folderName;
                    if (std::filesystem::exists(oldFolder, ec)) {
                        std::filesystem::create_directories(newFolder, ec);
                        std::filesystem::copy(oldFolder, newFolder,
                            std::filesystem::copy_options::recursive |
                            std::filesystem::copy_options::skip_existing, ec);
                    }
                }
                if (std::filesystem::exists(newSettings, ec)) {
                    wchar_t oldPath[32768]{};
                    GetPrivateProfileStringW(L"Background", L"Path", L"",
                        oldPath, static_cast<DWORD>(std::size(oldPath)),
                        newSettings.c_str());
                    if (oldPath[0] != L'\0') {
                        const std::filesystem::path selected(oldPath);
                        const auto relative = selected.lexically_relative(legacy);
                        if (!relative.empty() && *relative.begin() != L"..") {
                            const auto migratedPath = directory / relative;
                            if (std::filesystem::is_regular_file(migratedPath, ec)) {
                                WritePrivateProfileStringW(L"Background", L"Path",
                                    migratedPath.c_str(), newSettings.c_str());
                            }
                        }
                    }
                }
            }
        }
    }
    return directory;
}

std::filesystem::path SettingsFilePath() {
    const auto root = UserDataDirectoryPath();
    return root.empty() ? std::filesystem::path{} : root / L"settings.ini";
}

std::filesystem::path UserPonyDirectoryPath() {
    const auto root = UserDataDirectoryPath();
    const auto directory = root.empty() ? std::filesystem::path{} : root / L"Ponies";
    if (!directory.empty()) {
        std::error_code ec;
        std::filesystem::create_directories(directory, ec);
    }
    return directory;
}

std::filesystem::path UserBackgroundDirectoryPath() {
    const auto root = UserDataDirectoryPath();
    const auto directory = root.empty() ? std::filesystem::path{} : root / L"Backgrounds";
    if (!directory.empty()) {
        std::error_code ec;
        std::filesystem::create_directories(directory, ec);
    }
    return directory;
}

std::filesystem::path SelectedPanoramaAssetPath() {
    const auto settings = SettingsFilePath();
    if (!settings.empty()) {
        wchar_t value[32768]{};
        wchar_t marker[16]{};
        GetPrivateProfileStringW(L"Background", L"Path", L"", value,
            static_cast<DWORD>(std::size(value)), settings.c_str());
        GetPrivateProfileStringW(L"Background", L"WinterDefaultApplied", L"0",
            marker, static_cast<DWORD>(std::size(marker)), settings.c_str());

        const std::filesystem::path selected(value);
        std::error_code ec;
        const bool selectedExists = value[0] != L'\0' &&
            std::filesystem::is_regular_file(selected, ec);
        const auto winter = PreferredWinterPanoramaAssetPath();
        const bool winterExists = !winter.empty();
        if (marker[0] != L'1') {
            const bool shouldUseWinter = !selectedExists ||
                selected.filename() == L"panorama.png";
            if (winterExists && shouldUseWinter) {
                WritePrivateProfileStringW(L"Background", L"Path",
                    winter.c_str(), settings.c_str());
                WritePrivateProfileStringW(L"Background", L"WinterDefaultApplied",
                    L"1", settings.c_str());
                return winter;
            }
            if (selectedExists) {
                WritePrivateProfileStringW(L"Background", L"WinterDefaultApplied",
                    L"1", settings.c_str());
                return selected;
            }
        }
        if (selectedExists) return selected;
    }
    return PanoramaAssetPath();
}

std::wstring BackgroundProfileSection(const std::filesystem::path& path) {
    // Stable short INI section derived from the background filename.
    const std::wstring filename = path.filename().wstring();
    unsigned long long hash = 1469598103934665603ULL;
    for (wchar_t ch : filename) {
        const unsigned int value = static_cast<unsigned int>(std::towlower(ch));
        for (unsigned int shift = 0; shift < sizeof(wchar_t) * 8U; shift += 8U) {
            hash ^= static_cast<unsigned long long>((value >> shift) & 0xFFU);
            hash *= 1099511628211ULL;
        }
    }
    std::wostringstream section;
    section << L"Background_" << std::hex << std::setw(16) << std::setfill(L'0') << hash;
    return section.str();
}

std::wstring SceneFloatSectionForKey(const wchar_t* key) {
    if (key && (std::wcscmp(key, L"BackgroundScale") == 0 ||
                std::wcscmp(key, L"BackgroundHeight") == 0 ||
                std::wcscmp(key, L"GroundOffset") == 0)) {
        const auto active = SelectedPanoramaAssetPath();
        if (!active.empty()) return BackgroundProfileSection(active);
    }
    return L"Scene";
}

bool IsSupportedBackgroundFile(const std::filesystem::path& path) {
    return PonyIsSupportedBackgroundFile(path);
}

UINT ReadDisplayFpsSetting(const std::wstring& deviceName) {
    const auto settings = SettingsFilePath();
    if (settings.empty()) return kFpsNotConfigured;
    wchar_t raw[32]{};
    if (GetPrivateProfileStringW(deviceName.c_str(), L"FPS", L"", raw,
            static_cast<DWORD>(std::size(raw)), settings.c_str()) == 0) {
        return kFpsNotConfigured;
    }
    wchar_t* end = nullptr;
    const unsigned long value = std::wcstoul(raw, &end, 10);
    if (end == raw || (end && *end != L'\0') || value > 240UL) {
        return kFpsNotConfigured;
    }
    if (value == 0UL) return 0U; // Explicitly selected Auto mode.
    return std::clamp(static_cast<UINT>(value), 15U, 240U);
}

void WriteDisplayFpsSetting(const std::wstring& deviceName, UINT fps) {
    const auto settings = SettingsFilePath();
    if (settings.empty()) return;
    const std::wstring value = std::to_wstring(fps);
    WritePrivateProfileStringW(deviceName.c_str(), L"FPS", value.c_str(), settings.c_str());
}

bool ReadShowFpsSetting() {
    const auto settings = SettingsFilePath();
    // FPS overlay is opt-in. An explicit saved user choice still wins.
    return !settings.empty() &&
        GetPrivateProfileIntW(L"Display", L"ShowFPS", 0, settings.c_str()) != 0;
}

COLORREF ReadFpsColorSetting() {
    const auto settings = SettingsFilePath();
    const DWORD value = settings.empty()
        ? RGB(255, 224, 72)
        : GetPrivateProfileIntW(L"Display", L"FpsColor", RGB(255, 224, 72),
            settings.c_str());
    return static_cast<COLORREF>(value);
}

float ReadSceneFloatSetting(const wchar_t* key, float fallback,
                            float minimum, float maximum) {
    const auto settings = SettingsFilePath();
    if (settings.empty()) return fallback;
    const std::wstring section = SceneFloatSectionForKey(key);
    wchar_t raw[64]{};
    DWORD length = GetPrivateProfileStringW(section.c_str(), key, L"", raw,
        static_cast<DWORD>(std::size(raw)), settings.c_str());
    // Existing v0.1.18 settings migrate as fallback until this background
    // receives its own calibration values.
    if (length == 0 && section != L"Scene") {
        length = GetPrivateProfileStringW(L"Scene", key, L"", raw,
            static_cast<DWORD>(std::size(raw)), settings.c_str());
    }
    if (length == 0) return fallback;
    wchar_t* end = nullptr;
    const float parsed = std::wcstof(raw, &end);
    if (end == raw || !std::isfinite(parsed)) return fallback;
    return std::clamp(parsed, minimum, maximum);
}

void WriteSceneFloatSetting(const wchar_t* key, float value) {
    const auto settings = SettingsFilePath();
    if (settings.empty()) return;
    std::wostringstream out;
    out << std::fixed << std::setprecision(3) << value;
    const std::wstring section = SceneFloatSectionForKey(key);
    WritePrivateProfileStringW(section.c_str(), key, out.str().c_str(), settings.c_str());
}

void WriteShowFpsSetting(bool enabled) {
    const auto settings = SettingsFilePath();
    if (!settings.empty()) {
        WritePrivateProfileStringW(L"Display", L"ShowFPS",
            enabled ? L"1" : L"0", settings.c_str());
    }
}

int ReadSceneIntSetting(const wchar_t* key, int fallback, int minimum, int maximum) {
    const auto settings = SettingsFilePath();
    if (settings.empty()) return fallback;
    return std::clamp(static_cast<int>(GetPrivateProfileIntW(
        L"Scene", key, fallback, settings.c_str())), minimum, maximum);
}

void WriteSceneIntSetting(const wchar_t* key, int value) {
    const auto settings = SettingsFilePath();
    if (!settings.empty()) WritePrivateProfileStringW(
        L"Scene", key, std::to_wstring(value).c_str(), settings.c_str());
}

bool ReadSnowEnabledSetting() {
    const auto settings = SettingsFilePath();
    return settings.empty() ||
        GetPrivateProfileIntW(L"Scene", L"SnowEnabled", 1, settings.c_str()) != 0;
}

bool ReadCalibrationLineEnabledSetting() {
    const auto settings = SettingsFilePath();
    return !settings.empty() &&
        GetPrivateProfileIntW(L"Scene", L"CalibrationLine", 0, settings.c_str()) != 0;
}

void WriteCalibrationLineEnabledSetting(bool enabled) {
    const auto settings = SettingsFilePath();
    if (!settings.empty()) WritePrivateProfileStringW(
        L"Scene", L"CalibrationLine", enabled ? L"1" : L"0", settings.c_str());
}

void WriteSnowEnabledSetting(bool enabled) {
    const auto settings = SettingsFilePath();
    if (!settings.empty()) WritePrivateProfileStringW(
        L"Scene", L"SnowEnabled", enabled ? L"1" : L"0", settings.c_str());
}

void WriteFpsColorSetting(COLORREF color) {
    const auto settings = SettingsFilePath();
    if (!settings.empty()) {
        WritePrivateProfileStringW(L"Display", L"FpsColor",
            std::to_wstring(static_cast<unsigned long>(color)).c_str(), settings.c_str());
    }
}

void LogDesktopDiagnostic(const std::wstring& message) {
    OutputDebugStringW((message + L"\r\n").c_str());
    wchar_t tempPath[MAX_PATH]{};
    const DWORD length = GetTempPathW(MAX_PATH, tempPath);
    if (!length || length >= MAX_PATH) return;

    const std::filesystem::path logPath =
        std::filesystem::path(tempPath) / L"PonyChaosDesktop.log";
    HANDLE file = CreateFileW(logPath.c_str(), FILE_APPEND_DATA,
        FILE_SHARE_READ | FILE_SHARE_WRITE, nullptr, OPEN_ALWAYS,
        FILE_ATTRIBUTE_NORMAL, nullptr);
    if (file == INVALID_HANDLE_VALUE) return;

    const std::wstring line = message + L"\r\n";
    DWORD written = 0;
    WriteFile(file, line.data(),
        static_cast<DWORD>(line.size() * sizeof(wchar_t)), &written, nullptr);
    CloseHandle(file);
}

std::wstring RectText(const RECT& rect) {
    return L"[" + std::to_wstring(rect.left) + L"," +
        std::to_wstring(rect.top) + L" - " +
        std::to_wstring(rect.right) + L"," +
        std::to_wstring(rect.bottom) + L"]";
}

struct WorkerSearch {
    HWND preferred = nullptr;
    std::vector<HWND> candidates;
};

struct FpsMeter {
    ULONGLONG sampleStart = 0;
    UINT frameCount = 0;
    UINT measuredFps = 0;

    bool OnFrame(ULONGLONG now) {
        if (sampleStart == 0) sampleStart = now;
        ++frameCount;
        const ULONGLONG elapsed = now - sampleStart;
        if (elapsed >= 1000) {
            measuredFps = static_cast<UINT>(std::lround(
                static_cast<double>(frameCount) * 1000.0 /
                static_cast<double>(std::max<ULONGLONG>(1, elapsed))));
            frameCount = 0;
            sampleStart = now;
            return true;
        }
        return false;
    }
};

void AddWorkerCandidate(WorkerSearch& search, HWND candidate) {
    if (!candidate || !IsWindow(candidate)) return;
    if (std::find(search.candidates.begin(), search.candidates.end(), candidate) ==
        search.candidates.end()) {
        search.candidates.push_back(candidate);
    }
}

BOOL CALLBACK CollectWorkerWindows(HWND window, LPARAM data) {
    auto* search = reinterpret_cast<WorkerSearch*>(data);
    if (!search) return TRUE;

    // Prefer the WorkerW immediately behind the desktop-icon host, but do not
    // trust it until its visibility and client bounds have been validated.
    if (FindWindowExW(window, nullptr, L"SHELLDLL_DefView", nullptr)) {
        HWND sibling = FindWindowExW(nullptr, window, L"WorkerW", nullptr);
        if (sibling && !search->preferred) search->preferred = sibling;
    }

    wchar_t className[64]{};
    const int length = GetClassNameW(window, className,
        static_cast<int>(std::size(className)));
    if (length > 0 && wcscmp(className, L"WorkerW") == 0) {
        AddWorkerCandidate(*search, window);
    }
    return TRUE;
}

void CollectWorkerCandidates(HWND progman, WorkerSearch& search) {
    search = {};
    EnumWindows(CollectWorkerWindows, reinterpret_cast<LPARAM>(&search));

    // Some Windows builds keep the useful WorkerW as a child of Progman.
    HWND child = nullptr;
    while ((child = FindWindowExW(progman, child, L"WorkerW", nullptr)) != nullptr) {
        AddWorkerCandidate(search, child);
    }
    if (search.preferred) {
        AddWorkerCandidate(search, search.preferred);
        auto it = std::find(search.candidates.begin(), search.candidates.end(),
                            search.preferred);
        if (it != search.candidates.end()) {
            std::rotate(search.candidates.begin(), it, it + 1);
        }
    }
}

bool IsUsableWallpaperHost(HWND host, RECT* clientScreenBounds = nullptr) {
    if (!host || !IsWindow(host) || !IsWindowVisible(host)) return false;

    RECT client{};
    if (!GetClientRect(host, &client) ||
        client.right <= client.left || client.bottom <= client.top) {
        return false;
    }

    POINT topLeft{ client.left, client.top };
    POINT bottomRight{ client.right, client.bottom };
    if (!ClientToScreen(host, &topLeft) || !ClientToScreen(host, &bottomRight)) {
        return false;
    }

    const RECT clientOnScreen{
        topLeft.x, topLeft.y, bottomRight.x, bottomRight.y
    };
    const RECT virtualScreen{
        GetSystemMetrics(SM_XVIRTUALSCREEN),
        GetSystemMetrics(SM_YVIRTUALSCREEN),
        GetSystemMetrics(SM_XVIRTUALSCREEN) + GetSystemMetrics(SM_CXVIRTUALSCREEN),
        GetSystemMetrics(SM_YVIRTUALSCREEN) + GetSystemMetrics(SM_CYVIRTUALSCREEN)
    };
    if (!PonyRectContainsRect(clientOnScreen, virtualScreen)) return false;

    if (clientScreenBounds) *clientScreenBounds = clientOnScreen;
    return true;
}

HWND FindWallpaperHost() {
    HWND progman = FindWindowW(L"Progman", nullptr);
    if (!progman) {
        LogDesktopDiagnostic(L"WorkerW: Progman was not found.");
        return nullptr;
    }

    WorkerSearch search;
    CollectWorkerCandidates(progman, search);

    // Explorer can leave hidden or tiny WorkerW windows behind. They accept
    // child windows but clip them, exposing fragments of the old wallpaper.
    // Only a visible WorkerW whose CLIENT area covers the complete virtual
    // desktop is a valid parent for our per-monitor surfaces.
    auto chooseUsable = [&search]() -> HWND {
        for (HWND candidate : search.candidates) {
            RECT clientBounds{};
            const bool usable = IsUsableWallpaperHost(candidate, &clientBounds);
            RECT windowBounds{};
            GetWindowRect(candidate, &windowBounds);
            LogDesktopDiagnostic(
                L"WorkerW candidate hwnd=" +
                std::to_wstring(reinterpret_cast<UINT_PTR>(candidate)) +
                L" visible=" + (IsWindowVisible(candidate) ? L"yes" : L"no") +
                L" window=" + RectText(windowBounds) +
                L" client-screen=" + RectText(clientBounds) +
                L" usable=" + (usable ? L"yes" : L"no"));
            if (usable) return candidate;
        }
        return nullptr;
    };

    HWND host = chooseUsable();
    if (host) {
        LogDesktopDiagnostic(L"WorkerW selected: " +
            std::to_wstring(reinterpret_cast<UINT_PTR>(host)));
        return host;
    }

    // Ask Explorer to create/recreate its wallpaper painter, but retry only
    // after proving that no currently visible full-desktop WorkerW exists.
    DWORD_PTR ignored = 0;
    SendMessageTimeoutW(progman, 0x052C, 0, 0, SMTO_NORMAL, 1000, &ignored);
    SendMessageTimeoutW(progman, 0x052C, 0x0D, 1, SMTO_NORMAL, 1000, &ignored);
    SendMessageTimeoutW(progman, 0x052C, 0x0D, 0, SMTO_NORMAL, 1000, &ignored);

    CollectWorkerCandidates(progman, search);
    host = chooseUsable();
    if (!host) {
        LogDesktopDiagnostic(
            L"WorkerW: no visible parent covers the full virtual desktop; "
            L"refusing to create clipped wallpaper windows.");
        return nullptr;
    }

    LogDesktopDiagnostic(L"WorkerW selected after Explorer refresh: " +
        std::to_wstring(reinterpret_cast<UINT_PTR>(host)));
    return host;
}

bool IsFullscreenApp(HWND ownWindow) {
    HWND foreground = GetForegroundWindow();
    if (!foreground || foreground == ownWindow || IsIconic(foreground)) return false;

    wchar_t className[128]{};
    GetClassNameW(foreground, className, static_cast<int>(std::size(className)));
    if (wcscmp(className, L"Progman") == 0 ||
        wcscmp(className, L"WorkerW") == 0 ||
        wcscmp(className, L"SHELLDLL_DefView") == 0 ||
        wcscmp(className, L"SysListView32") == 0) {
        return false;
    }

    DWORD pid = 0;
    GetWindowThreadProcessId(foreground, &pid);
    if (pid == GetCurrentProcessId()) return false;

    RECT wr{};
    if (!GetWindowRect(foreground, &wr)) return false;
    MONITORINFO mi{ sizeof(mi) };
    if (!GetMonitorInfoW(MonitorFromWindow(foreground, MONITOR_DEFAULTTONEAREST), &mi)) return false;
    constexpr LONG tolerance = 2;
    return std::abs(wr.left - mi.rcMonitor.left) <= tolerance &&
           std::abs(wr.top - mi.rcMonitor.top) <= tolerance &&
           std::abs(wr.right - mi.rcMonitor.right) <= tolerance &&
           std::abs(wr.bottom - mi.rcMonitor.bottom) <= tolerance;
}

class Renderer {
    struct Frame {
        ComPtr<IWICBitmap> source;
        ComPtr<ID2D1Bitmap> bitmap;
        UINT delayMs = 100;
    };

    struct SpriteAnimation {
        std::wstring name;
        UINT width = 0;
        UINT height = 0;
        UINT visibleLeft = 0;
        UINT visibleTop = 0;
        UINT visibleRight = 0;
        UINT visibleBottom = 0;
        UINT durationMs = 0;
        std::vector<Frame> frames;
    };

public:
    HRESULT Initialize(HWND hwnd, const std::filesystem::path& assetDirectory,
                       const std::filesystem::path& panoramaPath,
                       const std::filesystem::path& userPonyDirectory = {}) {
        HRESULT hr = D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED,
                                       factory_.GetAddressOf());
        if (FAILED(hr)) return hr;

        hr = CoCreateInstance(CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER,
                              IID_PPV_ARGS(wic_.GetAddressOf()));
        if (FAILED(hr)) return hr;

        DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory),
                            reinterpret_cast<IUnknown**>(write_.GetAddressOf()));
        if (write_) {
            write_->CreateTextFormat(L"Segoe UI", nullptr, DWRITE_FONT_WEIGHT_NORMAL,
                DWRITE_FONT_STYLE_NORMAL, DWRITE_FONT_STRETCH_NORMAL, 12.0f, L"ru-RU",
                captionFormat_.GetAddressOf());
            if (captionFormat_) {
                captionFormat_->SetTextAlignment(DWRITE_TEXT_ALIGNMENT_CENTER);
                captionFormat_->SetParagraphAlignment(DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
            }
            write_->CreateTextFormat(L"Segoe UI", nullptr, DWRITE_FONT_WEIGHT_SEMI_BOLD,
                DWRITE_FONT_STYLE_NORMAL, DWRITE_FONT_STRETCH_NORMAL, 15.0f, L"ru-RU",
                debugFormat_.GetAddressOf());
            if (debugFormat_) {
                debugFormat_->SetTextAlignment(DWRITE_TEXT_ALIGNMENT_LEADING);
                debugFormat_->SetParagraphAlignment(DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
            }
        }

        fpsVisible_ = ReadShowFpsSetting();
        snowEnabled_ = ReadSnowEnabledSetting();
        calibrationLineVisible_ = ReadCalibrationLineEnabledSetting();
        ponyCountSetting_ = ReadSceneIntSetting(L"PonyCount", 0, 0, 24);
        ponySwitchSeconds_ = static_cast<UINT>(
            ReadSceneIntSetting(L"PonySwitchSeconds", 300, 5, 3600));
        const COLORREF fpsColor = ReadFpsColorSetting();
        fpsColor_ = C(GetRValue(fpsColor), GetGValue(fpsColor), GetBValue(fpsColor));
        debugBackgroundScale_ = ReadSceneFloatSetting(L"BackgroundScale", 1.0f, 0.5f, 3.0f);
        debugBackgroundHeightScale_ = ReadSceneFloatSetting(L"BackgroundHeight", 1.0f, 0.5f, 2.0f);
        debugPonyScale_ = ReadSceneFloatSetting(L"PonyScale", 1.0f, 0.35f, 3.0f);
        debugLineOffsetTexturePixels_ = ReadSceneFloatSetting(L"GroundOffset", 0.0f,
            -static_cast<float>(std::max<UINT>(panoramaHeight_, 682U)),
            static_cast<float>(std::max<UINT>(panoramaHeight_, 682U)));

        panoramaScrollEnabled_ = PonyIsSeamlessPanoramaFile(panoramaPath);
        LogDesktopDiagnostic(L"Panorama path: " + panoramaPath.wstring());
        LoadPanorama(panoramaPath);
        const auto ponyDirectory = assetDirectory / L"pony-library";
        LogDesktopDiagnostic(L"Canonical 165-pony library path: " + ponyDirectory.wstring());
        const std::array<std::filesystem::path, 2> ponyDirectories{
            userPonyDirectory, ponyDirectory
        };
        LoadPonies(ponyDirectories);
        LogDesktopDiagnostic(L"Loaded pony GIFs: " + std::to_wstring(sprites_.size()));
        return CreateTarget(hwnd);
    }

    HRESULT EnsureTarget(HWND hwnd) {
        return target_ ? S_OK : CreateTarget(hwnd);
    }

    void Resize(UINT width, UINT height) {
        if (target_ && width && height &&
            FAILED(target_->Resize(D2D1::SizeU(width, height)))) {
            ReleaseTarget();
        }
    }

    float DebugBaselineY() const {
        return target_ ? DebugBaselineY(target_->GetSize()) : 0.0f;
    }

    float DebugBaselineScreenY() const {
        if (!target_) return 0.0f;
        FLOAT dpiX = 96.0f, dpiY = 96.0f;
        target_->GetDpi(&dpiX, &dpiY);
        return DebugBaselineY(target_->GetSize()) * dpiY / 96.0f;
    }

    void SetDebugBaselineFromScreenY(float yPixels) {
        if (!target_ || panoramaHeight_ == 0) return;
        FLOAT dpiX = 96.0f, dpiY = 96.0f;
        target_->GetDpi(&dpiX, &dpiY);
        const float y = yPixels * 96.0f / std::max(1.0f, dpiY);
        const D2D1_SIZE_F size = target_->GetSize();
        const float artHeight = PanoramaHeight(size);
        if (artHeight <= 0.0f) return;
        const float pixelsPerTexturePixel = artHeight / static_cast<float>(panoramaHeight_);
        if (pixelsPerTexturePixel <= 0.0f) return;
        const float baseY = SnowLineY(size);
        debugLineOffsetTexturePixels_ = std::clamp(
            (y - baseY) / pixelsPerTexturePixel,
            -static_cast<float>(panoramaHeight_),
            static_cast<float>(panoramaHeight_));
    }

    void NudgeDebugBaseline(float texturePixels) {
        debugLineOffsetTexturePixels_ = std::clamp(
            debugLineOffsetTexturePixels_ + texturePixels,
            -static_cast<float>(std::max<UINT>(panoramaHeight_, 682U)),
            static_cast<float>(std::max<UINT>(panoramaHeight_, 682U)));
    }

    void AdjustDebugPonyScale(float delta) {
        debugPonyScale_ = std::clamp(debugPonyScale_ + delta, 0.35f, 3.0f);
    }

    void SetDebugPonyScale(float value) {
        debugPonyScale_ = std::clamp(value, 0.35f, 3.0f);
    }

    float GetDebugPonyScale() const { return debugPonyScale_; }

    void AdjustDebugBackgroundScale(float delta) {
        debugBackgroundScale_ = std::clamp(debugBackgroundScale_ + delta, 0.5f, 3.0f);
    }

    float GetDebugBackgroundScale() const { return debugBackgroundScale_; }

    std::wstring GetDebugReport() const {
        std::wostringstream out;
        out << L"--- Pony Chaos Desktop 0.1.17 Debug ---\n";
        if (!target_) {
            out << L"Renderer: not initialized\n";
            return out.str();
        }
        const D2D1_SIZE_F size = target_->GetSize();
        FLOAT dpiX = 96.0f, dpiY = 96.0f;
        target_->GetDpi(&dpiX, &dpiY);
        const float artHeightDip = PanoramaHeight(size);
        const float artWidthDip = size.width * debugBackgroundScale_;
        const float artWidthPx = artWidthDip * dpiX / 96.0f;
        const float artHeightPx = artHeightDip * dpiY / 96.0f;
        out << std::fixed << std::setprecision(2);
        out << L"Panorama source: " << panoramaWidth_ << L"x" << panoramaHeight_ << L" px\n";
        out << L"Panorama display: " << artWidthPx << L"x" << artHeightPx << L" physical px\n";
        out << L"Scale: 1 image pixel = 1 physical screen pixel\n";
        out << L"Render target: " << size.width << L"x" << size.height << L" DIP\n";
        out << L"DPI: " << dpiX << L"x" << dpiY << L"\n";
        out << L"Baseline Y: " << DebugBaselineScreenY() << L" physical px from client top\n";
        out << L"Baseline offset: " << debugLineOffsetTexturePixels_ << L" source texture px\n";
        out << L"Baseline percent: " << (size.height > 0.0f
            ? DebugBaselineY(size) * 100.0f / size.height : 0.0f) << L"% of client height\n";
        out << L"Detected panorama ground line: "
            << panoramaGroundLineFraction_ * 100.0f << L"% of source height\n";
        out << L"Pony scale: " << (debugPonyScale_ * 100.0f) << L"%\n";
        out << L"Pony size policy: visible alpha bounds normalized to equal height; hoof baseline shared\n";
        out << L"Background scale: " << (debugBackgroundScale_ * 100.0f) << L"%\n";
        return out.str();
    }

    void ResetDebugAdjustments() {
        debugLineOffsetTexturePixels_ = 0.0f;
        debugPonyScale_ = 1.0f;
        debugBackgroundScale_ = 1.0f;
        debugBackgroundHeightScale_ = 1.0f;
    }

    void Draw(HWND hwnd, float seconds, bool paused,
              unsigned int screenNumber, unsigned int screenCount,
              unsigned int targetFps, unsigned int measuredFps,
              bool debugOverlay = false) {
        if (!target_ && FAILED(CreateTarget(hwnd))) return;

        target_->BeginDraw();
        target_->SetTransform(D2D1::Matrix3x2F::Identity());

        const D2D1_SIZE_F sceneSize = target_->GetSize();
        DrawSky(sceneSize, seconds);
        DrawPanorama(sceneSize, seconds);
        if (snowEnabled_) DrawFallingSnow(sceneSize, seconds);
        DrawPonies(sceneSize, seconds, screenNumber);
        DrawFooter(sceneSize, paused, targetFps, measuredFps);
        static_cast<void>(screenCount);
        if (debugOverlay || calibrationLineVisible_) DrawDebugOverlay(sceneSize);

        if (target_->EndDraw() == D2DERR_RECREATE_TARGET) ReleaseTarget();
    }

private:
    HRESULT CreateTarget(HWND hwnd) {
        RECT rc{};
        GetClientRect(hwnd, &rc);
        const UINT w = static_cast<UINT>(std::max<LONG>(1, rc.right - rc.left));
        const UINT h = static_cast<UINT>(std::max<LONG>(1, rc.bottom - rc.top));

        auto rt = D2D1::RenderTargetProperties(
            D2D1_RENDER_TARGET_TYPE_DEFAULT,
            D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM, D2D1_ALPHA_MODE_IGNORE));
        auto hp = D2D1::HwndRenderTargetProperties(hwnd, D2D1::SizeU(w, h));

        HRESULT hr = factory_->CreateHwndRenderTarget(rt, hp, target_.GetAddressOf());
        if (FAILED(hr)) return hr;

        hr = target_->CreateSolidColorBrush(C(255,255,255), brush_.GetAddressOf());
        if (FAILED(hr)) { ReleaseTarget(); return hr; }

        // Build every sky stop from the selected panorama's own top-edge
        // colour. Custom wallpapers therefore keep a coherent palette rather
        // than inheriting the old fixed blue sky.
        const auto shade = [](D2D1_COLOR_F color, float factor) {
            return D2D1::ColorF(
                std::clamp(color.r * factor, 0.0f, 1.0f),
                std::clamp(color.g * factor, 0.0f, 1.0f),
                std::clamp(color.b * factor, 0.0f, 1.0f),
                1.0f);
        };
        const D2D1_GRADIENT_STOP stops[] = {
            {0.0f, shade(panoramaTopColor_, 0.62f)},
            {0.38f, shade(panoramaTopColor_, 0.76f)},
            {0.76f, shade(panoramaTopColor_, 0.90f)},
            {1.0f, panoramaTopColor_}
        };
        ComPtr<ID2D1GradientStopCollection> collection;
        hr = target_->CreateGradientStopCollection(stops, 4, D2D1_GAMMA_2_2,
            D2D1_EXTEND_MODE_CLAMP, collection.GetAddressOf());
        if (SUCCEEDED(hr)) {
            hr = target_->CreateLinearGradientBrush(
                D2D1::LinearGradientBrushProperties(D2D1::Point2F(0,0),
                    D2D1::Point2F(0,1.0f)),
                collection.Get(), background_.GetAddressOf());
        }
        if (FAILED(hr)) { ReleaseTarget(); return hr; }

        if (panoramaSource_) {
            const HRESULT bitmapHr = target_->CreateBitmapFromWicBitmap(
                panoramaSource_.Get(), nullptr, panoramaBitmap_.GetAddressOf());
            if (FAILED(bitmapHr)) {
                LogDesktopDiagnostic(L"Direct2D panorama upload failed: " +
                    std::to_wstring(bitmapHr));
            }
        }
        size_t uploadedFrames = 0;
        size_t failedFrames = 0;
        for (auto& sprite : sprites_) {
            for (auto& frame : sprite.frames) {
                if (!frame.source) { ++failedFrames; continue; }
                const HRESULT bitmapHr = target_->CreateBitmapFromWicBitmap(
                    frame.source.Get(), nullptr, frame.bitmap.GetAddressOf());
                if (SUCCEEDED(bitmapHr) && frame.bitmap) ++uploadedFrames;
                else ++failedFrames;
            }
        }
        LogDesktopDiagnostic(L"Direct2D sprite upload: " +
            std::to_wstring(uploadedFrames) + L" frames, " +
            std::to_wstring(failedFrames) + L" failed.");
        return S_OK;
    }

    void ReleaseTarget() {
        for (auto& sprite : sprites_) {
            for (auto& frame : sprite.frames) frame.bitmap.Reset();
        }
        panoramaBitmap_.Reset();
        background_.Reset();
        brush_.Reset();
        target_.Reset();
    }

    void LoadPanorama(const std::filesystem::path& path) {
        panoramaSource_.Reset();
        panoramaWidth_ = 0;
        panoramaHeight_ = 0;
        panoramaGroundLineFraction_ = 0.905f;
        if (!wic_ || path.empty() || !std::filesystem::exists(path)) {
            LogDesktopDiagnostic(L"Panorama missing or WIC unavailable.");
            return;
        }

        ComPtr<IWICBitmapDecoder> decoder;
        HRESULT hr = wic_->CreateDecoderFromFilename(path.c_str(), nullptr, GENERIC_READ,
                WICDecodeMetadataCacheOnLoad, decoder.GetAddressOf());
        if (FAILED(hr)) {
            LogDesktopDiagnostic(L"Panorama decoder failed: " + std::to_wstring(hr));
            return;
        }

        ComPtr<IWICBitmapFrameDecode> frame;
        hr = decoder->GetFrame(0, frame.GetAddressOf());
        if (FAILED(hr)) {
            LogDesktopDiagnostic(L"Panorama first frame failed: " + std::to_wstring(hr));
            return;
        }
        ComPtr<IWICFormatConverter> converter;
        hr = wic_->CreateFormatConverter(converter.GetAddressOf());
        if (FAILED(hr)) return;
        hr = converter->Initialize(frame.Get(), GUID_WICPixelFormat32bppPBGRA,
                WICBitmapDitherTypeNone, nullptr, 0.0, WICBitmapPaletteTypeCustom);
        if (FAILED(hr)) {
            LogDesktopDiagnostic(L"Panorama pixel conversion failed: " + std::to_wstring(hr));
            return;
        }

        hr = converter->GetSize(&panoramaWidth_, &panoramaHeight_);
        if (FAILED(hr)) return;

        // Locate the actual sky-to-ground transition in the lower section of
        // the selected image. This keeps the ponies standing on the scene's
        // visible snow/ground edge instead of assuming every panorama uses
        // the same 90.5% line.
        if (panoramaWidth_ > 0 && panoramaHeight_ > 0) {
            const UINT stride = panoramaWidth_ * 4U;
            const UINT firstRow = std::min<UINT>(
                panoramaHeight_ - 1U, panoramaHeight_ * 65U / 100U);
            const UINT lastRow = std::min<UINT>(
                panoramaHeight_ - 1U, panoramaHeight_ * 90U / 100U);
            const UINT sampleStep = std::max<UINT>(1U, panoramaHeight_ / 256U);
            std::vector<BYTE> sampledRow(static_cast<size_t>(stride));
            std::vector<float> rowLuminance;
            std::vector<float> rowFractions;
            for (UINT y = firstRow; y <= lastRow; y += sampleStep) {
                WICRect rowRect{0, static_cast<INT>(y),
                    static_cast<INT>(panoramaWidth_), 1};
                if (FAILED(converter->CopyPixels(&rowRect, stride, stride,
                        sampledRow.data()))) continue;

                double luminanceSum = 0.0;
                unsigned long long opaquePixels = 0;
                for (UINT x = 0; x < panoramaWidth_; ++x) {
                    const size_t p = static_cast<size_t>(x) * 4U;
                    const BYTE alpha = sampledRow[p + 3U];
                    if (alpha < 16U) continue;
                    const float b = std::min(255.0f,
                        static_cast<float>(sampledRow[p + 0U]) * 255.0f / alpha);
                    const float g = std::min(255.0f,
                        static_cast<float>(sampledRow[p + 1U]) * 255.0f / alpha);
                    const float r = std::min(255.0f,
                        static_cast<float>(sampledRow[p + 2U]) * 255.0f / alpha);
                    luminanceSum += 0.2126 * r + 0.7152 * g + 0.0722 * b;
                    ++opaquePixels;
                }
                if (opaquePixels < std::max<unsigned long long>(1ULL,
                        static_cast<unsigned long long>(panoramaWidth_) / 5ULL)) {
                    continue;
                }
                rowLuminance.push_back(static_cast<float>(
                    luminanceSum / static_cast<double>(opaquePixels)));
                rowFractions.push_back(static_cast<float>(y) /
                    static_cast<float>(panoramaHeight_));
            }
            panoramaGroundLineFraction_ = PonyDetectGroundLineFraction(
                rowLuminance, rowFractions, 0.905f, 0.5f);
            LogDesktopDiagnostic(L"Detected panorama ground line: " +
                std::to_wstring(panoramaGroundLineFraction_ * 100.0f) + L"%.");
        }

        // Sample a shallow band across the full-resolution image. Averaging
        // several rows is more stable for custom artwork than sampling one
        // potentially noisy or transparent pixel row.
        if (panoramaWidth_ > 0 && panoramaHeight_ > 0) {
            const UINT stride = panoramaWidth_ * 4U;
            const UINT sampleRows = std::min<UINT>(
                panoramaHeight_, std::clamp<UINT>(panoramaHeight_ / 32U, 4U, 16U));
            std::vector<BYTE> topBand(static_cast<size_t>(stride) * sampleRows);
            WICRect topRect{0, 0, static_cast<INT>(panoramaWidth_),
                static_cast<INT>(sampleRows)};
            if (SUCCEEDED(converter->CopyPixels(&topRect, stride,
                    stride * sampleRows, topBand.data()))) {
                unsigned long long sumB = 0, sumG = 0, sumR = 0;
                unsigned long long sampleCount = 0;
                for (UINT y = 0; y < sampleRows; ++y) {
                    for (UINT x = 0; x < panoramaWidth_; ++x) {
                        const size_t p = static_cast<size_t>(y) * stride +
                            static_cast<size_t>(x) * 4U;
                        const BYTE alpha = topBand[p + 3U];
                        if (alpha == 0) continue;
                        // WIC returns premultiplied BGRA, so un-premultiply
                        // before calculating the actual source colour.
                        sumB += std::min<unsigned int>(255U,
                            static_cast<unsigned int>(topBand[p + 0U]) * 255U / alpha);
                        sumG += std::min<unsigned int>(255U,
                            static_cast<unsigned int>(topBand[p + 1U]) * 255U / alpha);
                        sumR += std::min<unsigned int>(255U,
                            static_cast<unsigned int>(topBand[p + 2U]) * 255U / alpha);
                        ++sampleCount;
                    }
                }
                if (sampleCount > 0) {
                    panoramaTopColor_ = C(
                        static_cast<BYTE>(sumR / sampleCount),
                        static_cast<BYTE>(sumG / sampleCount),
                        static_cast<BYTE>(sumB / sampleCount));
                }
            }
        }

        hr = wic_->CreateBitmapFromSource(converter.Get(), WICBitmapCacheOnLoad,
                                     panoramaSource_.GetAddressOf());
        if (FAILED(hr)) {
            panoramaWidth_ = panoramaHeight_ = 0;
            LogDesktopDiagnostic(L"Panorama bitmap creation failed: " + std::to_wstring(hr));
            return;
        }
        LogDesktopDiagnostic(L"Panorama decoded: " + std::to_wstring(panoramaWidth_) +
            L"x" + std::to_wstring(panoramaHeight_));
    }

    void LoadPonies(const std::array<std::filesystem::path, 2>& directories) {
        sprites_.clear();
        if (!wic_) {
            LogDesktopDiagnostic(L"WIC unavailable; pony GIFs cannot be loaded.");
            return;
        }

        constexpr size_t kMaxPonyAnimations = 32;
        constexpr size_t kMaxUserPonyAnimations = 24;
        std::vector<std::filesystem::path> userFiles;
        std::vector<std::filesystem::path> libraryFiles;
        size_t missingDirectories = 0;

        for (size_t directoryIndex = 0; directoryIndex < directories.size(); ++directoryIndex) {
            const auto& directory = directories[directoryIndex];
            if (directory.empty()) continue;
            std::error_code ec;
            if (!std::filesystem::exists(directory, ec)) {
                ++missingDirectories;
                continue;
            }
            std::vector<std::filesystem::path> directoryFiles;
            for (std::filesystem::directory_iterator it(directory, ec), end;
                 !ec && it != end; it.increment(ec)) {
                if (!it->is_regular_file(ec)) continue;
                std::wstring extension = it->path().extension().wstring();
                std::transform(extension.begin(), extension.end(), extension.begin(),
                    [](wchar_t ch) { return static_cast<wchar_t>(std::towlower(ch)); });
                if (extension != L".gif") continue;
                directoryFiles.push_back(it->path());
            }
            std::sort(directoryFiles.begin(), directoryFiles.end());

            auto& destination = directoryIndex == 0 ? userFiles : libraryFiles;
            destination.insert(destination.end(), directoryFiles.begin(), directoryFiles.end());
        }

        // Keep user imports first, then choose a fresh random sample from the
        // one canonical 165-file Android-derived library. This avoids shipping
        // a second set of seven duplicate defaults and spreads usage across
        // the complete source collection without decoding all 165 GIFs at once.
        if (userFiles.size() > kMaxUserPonyAnimations) {
            userFiles.resize(kMaxUserPonyAnimations);
        }
        std::set<std::wstring> seenNames;
        for (const auto& file : userFiles) seenNames.insert(file.filename().wstring());
        libraryFiles.erase(std::remove_if(libraryFiles.begin(), libraryFiles.end(),
            [&seenNames](const std::filesystem::path& file) {
                return seenNames.find(file.filename().wstring()) != seenNames.end();
            }), libraryFiles.end());

        std::mt19937 rng(static_cast<unsigned int>(GetTickCount() ^ GetCurrentProcessId()));
        std::shuffle(libraryFiles.begin(), libraryFiles.end(), rng);

        std::vector<std::filesystem::path> files = std::move(userFiles);
        const size_t remaining = kMaxPonyAnimations > files.size()
            ? kMaxPonyAnimations - files.size() : 0U;
        if (libraryFiles.size() > remaining) libraryFiles.resize(remaining);
        files.insert(files.end(), libraryFiles.begin(), libraryFiles.end());

        size_t failedFiles = 0;
        for (const auto& file : files) {
            SpriteAnimation sprite;
            if (LoadGif(file, sprite)) {
                sprites_.push_back(std::move(sprite));
            } else {
                ++failedFiles;
                LogDesktopDiagnostic(L"Could not decode pony GIF: " + file.filename().wstring());
            }
        }
        LogDesktopDiagnostic(L"Pony GIF scan: " + std::to_wstring(files.size()) +
            L" selected from user files + the 165-file library, " +
            std::to_wstring(sprites_.size()) + L" loaded, " +
            std::to_wstring(failedFiles) + L" failed; missing directories=" +
            std::to_wstring(missingDirectories) + L".");
    }

    bool LoadGif(const std::filesystem::path& path, SpriteAnimation& sprite) {
        ComPtr<IWICBitmapDecoder> decoder;
        if (FAILED(wic_->CreateDecoderFromFilename(path.c_str(), nullptr, GENERIC_READ,
                WICDecodeMetadataCacheOnLoad, decoder.GetAddressOf()))) return false;

        UINT count = 0;
        if (FAILED(decoder->GetFrameCount(&count)) || count == 0) return false;

        sprite.name = path.filename().wstring();
        sprite.width = 0;
        sprite.height = 0;
        sprite.visibleLeft = std::numeric_limits<UINT>::max();
        sprite.visibleTop = std::numeric_limits<UINT>::max();
        sprite.visibleRight = 0;
        sprite.visibleBottom = 0;
        sprite.frames.clear();
        sprite.durationMs = 0;
        for (UINT i = 0; i < std::min<UINT>(count, 240); ++i) {
            ComPtr<IWICBitmapFrameDecode> frame;
            if (FAILED(decoder->GetFrame(i, frame.GetAddressOf()))) continue;

            UINT frameWidth = 0;
            UINT frameHeight = 0;
            if (FAILED(frame->GetSize(&frameWidth, &frameHeight))) continue;
            if (sprite.width == 0) {
                sprite.width = frameWidth;
                sprite.height = frameHeight;
            }

            ComPtr<IWICFormatConverter> converter;
            if (FAILED(wic_->CreateFormatConverter(converter.GetAddressOf()))) continue;
            if (FAILED(converter->Initialize(frame.Get(), GUID_WICPixelFormat32bppPBGRA,
                    WICBitmapDitherTypeNone, nullptr, 0.0, WICBitmapPaletteTypeCustom))) continue;

            // Inspect alpha on every animation frame and take a union of
            // visible pixels. This removes file-specific transparent padding
            // so all pony bodies can share the same visible height and hoof line.
            const size_t pixelCount = static_cast<size_t>(frameWidth) * frameHeight;
            if (frameWidth == 0 || frameHeight == 0 ||
                pixelCount > (std::numeric_limits<UINT>::max() / 4U)) continue;
            const UINT stride = frameWidth * 4U;
            std::vector<BYTE> pixels(pixelCount * 4U);
            if (FAILED(converter->CopyPixels(nullptr, stride,
                    static_cast<UINT>(pixels.size()), pixels.data()))) continue;

            UINT minX = frameWidth, minY = frameHeight, maxX = 0, maxY = 0;
            bool hasVisiblePixel = false;
            for (UINT y = 0; y < frameHeight; ++y) {
                for (UINT x = 0; x < frameWidth; ++x) {
                    const size_t alphaIndex =
                        (static_cast<size_t>(y) * frameWidth + x) * 4U + 3U;
                    if (pixels[alphaIndex] <= 16) continue;
                    hasVisiblePixel = true;
                    minX = std::min(minX, x);
                    minY = std::min(minY, y);
                    maxX = std::max(maxX, x + 1U);
                    maxY = std::max(maxY, y + 1U);
                }
            }
            if (hasVisiblePixel) {
                sprite.visibleLeft = std::min(sprite.visibleLeft, minX);
                sprite.visibleTop = std::min(sprite.visibleTop, minY);
                sprite.visibleRight = std::max(sprite.visibleRight, maxX);
                sprite.visibleBottom = std::max(sprite.visibleBottom, maxY);
            }

            Frame item;
            if (FAILED(wic_->CreateBitmapFromSource(converter.Get(), WICBitmapCacheOnLoad,
                    item.source.GetAddressOf()))) continue;

            ComPtr<IWICMetadataQueryReader> metadata;
            if (SUCCEEDED(frame->GetMetadataQueryReader(metadata.GetAddressOf()))) {
                PROPVARIANT value;
                PropVariantInit(&value);
                if (SUCCEEDED(metadata->GetMetadataByName(L"/grctlext/Delay", &value))) {
                    UINT centiseconds = 10;
                    if (value.vt == VT_UI2) centiseconds = value.uiVal;
                    else if (value.vt == VT_UI4) centiseconds = value.ulVal;
                    item.delayMs = std::clamp(centiseconds * 10U, 40U, 1000U);
                }
                PropVariantClear(&value);
            }
            sprite.durationMs += item.delayMs;
            sprite.frames.push_back(std::move(item));
        }
        if (sprite.visibleLeft == std::numeric_limits<UINT>::max() ||
            sprite.visibleRight <= sprite.visibleLeft ||
            sprite.visibleBottom <= sprite.visibleTop) {
            // Some GIF encoders omit transparency and mark the full canvas opaque.
            sprite.visibleLeft = 0;
            sprite.visibleTop = 0;
            sprite.visibleRight = sprite.width;
            sprite.visibleBottom = sprite.height;
        }
        LogDesktopDiagnostic(L"Sprite visible bounds " + sprite.name + L": " +
            std::to_wstring(sprite.visibleRight - sprite.visibleLeft) + L"x" +
            std::to_wstring(sprite.visibleBottom - sprite.visibleTop));
        return !sprite.frames.empty() && sprite.width > 0 && sprite.height > 0;
    }

    void Fill(const D2D1_RECT_F& r, D2D1_COLOR_F color) {
        brush_->SetColor(color);
        target_->FillRectangle(r, brush_.Get());
    }

    void Ellipse(float x, float y, float rx, float ry, D2D1_COLOR_F color) {
        brush_->SetColor(color);
        target_->FillEllipse(D2D1::Ellipse(D2D1::Point2F(x,y), rx, ry), brush_.Get());
    }

    void DrawSky(D2D1_SIZE_F s, float) {
        // Stretch the sky gradient only over the exposed area above the panorama.
        // Its final colour equals the average of the source image's top row, so
        // the sky continues upward without a visible horizontal cut.
        const float exposedSkyHeight = std::max(1.0f, s.height - PanoramaHeight(s));
        background_->SetTransform(D2D1::Matrix3x2F::Scale(1.0f, exposedSkyHeight));
        target_->FillRectangle(D2D1::RectF(0.0f, 0.0f, s.width, s.height),
                               background_.Get());
        background_->SetTransform(D2D1::Matrix3x2F::Identity());
    }

    float PanoramaHeight(D2D1_SIZE_F scene) const {
        if (panoramaWidth_ == 0 || panoramaHeight_ == 0 || scene.width <= 0.0f) {
            return 0.0f;
        }
        // 100% fits monitor width. Overall scale changes both axes;
        // BackgroundHeight independently stretches only the vertical axis.
        return static_cast<float>(panoramaHeight_) *
            scene.width / static_cast<float>(panoramaWidth_) *
            debugBackgroundScale_ * debugBackgroundHeightScale_;
    }

    float SnowLineY(D2D1_SIZE_F s) const {
        const float artHeight = PanoramaHeight(s);
        if (artHeight <= 0.0f) return s.height * 0.92f;
        // The baseline starts near the upper edge of the snow-covered ground.
        return s.height - artHeight * (1.0f - panoramaGroundLineFraction_);
    }

    float DebugBaselineY(D2D1_SIZE_F s) const {
        const float artHeight = PanoramaHeight(s);
        if (artHeight <= 0.0f || panoramaHeight_ == 0) return SnowLineY(s);
        return SnowLineY(s) + debugLineOffsetTexturePixels_ *
            artHeight / static_cast<float>(panoramaHeight_);
    }

    void DrawPanorama(D2D1_SIZE_F s, float seconds) {
        if (!panoramaBitmap_ || panoramaWidth_ == 0 || panoramaHeight_ == 0) return;
        const float artHeight = PanoramaHeight(s);
        const float artWidth = s.width * debugBackgroundScale_;
        if (artHeight <= 0.0f || artWidth <= 0.0f) return;
        const float top = s.height - artHeight;
        const D2D1_RECT_F source = D2D1::RectF(
            0.0f, 0.0f, static_cast<float>(panoramaWidth_),
            static_cast<float>(panoramaHeight_));

        // Scroll only the two supplied seamless panoramas. Custom photos stay static.
        if (!panoramaScrollEnabled_) {
            const float left = (s.width - artWidth) * 0.5f;
            const D2D1_RECT_F destination = D2D1::RectF(
                left, top, left + artWidth, s.height);
            target_->DrawBitmap(panoramaBitmap_.Get(), &destination, 1.0f,
                D2D1_BITMAP_INTERPOLATION_MODE_LINEAR, &source);
            return;
        }

        const float loopWidth = artWidth * 2.0f;
        const float offset = PonyPositiveLoopOffset(seconds, 38.0f, loopWidth);
        const int firstTile = static_cast<int>(std::floor(-offset / artWidth)) - 1;
        const int lastTile = static_cast<int>(
            std::ceil((s.width - offset) / artWidth)) + 1;
        for (int tileIndex = firstTile; tileIndex <= lastTile; ++tileIndex) {
            const float left = std::round(tileIndex * artWidth + offset);
            const float right = std::round((tileIndex + 1) * artWidth + offset);
            const D2D1_RECT_F destination = D2D1::RectF(
                left - 1.0f, top, right + 1.0f, s.height);
            target_->DrawBitmap(panoramaBitmap_.Get(), &destination, 1.0f,
                D2D1_BITMAP_INTERPOLATION_MODE_NEAREST_NEIGHBOR, &source);
        }
    }

    void DrawFallingSnow(D2D1_SIZE_F s, float seconds) {
        if (s.width <= 0.0f || s.height <= 0.0f) return;

        // Deterministic flakes avoid per-frame allocations and random-number work.
        constexpr unsigned int flakes = 56;
        const float time = std::max(0.0f, seconds);
        for (unsigned int i = 0; i < flakes; ++i) {
            const float seed = static_cast<float>(i);
            const float baseX = std::fmod(seed * 127.13f + seed * seed * 17.7f,
                                         s.width);
            const float speed = 16.0f + static_cast<float>((i * 13U) % 23U);
            const float fall = std::fmod(seed * 83.7f + time * speed,
                                         s.height + 16.0f);
            const float drift = std::fmod(time * (4.0f + (i % 5U) * 1.8f),
                                          s.width);
            const float x = std::fmod(baseX + drift + s.width, s.width);
            const float y = fall - 8.0f;
            const float size = (i % 9U == 0U) ? 3.0f : 2.0f;
            const BYTE alpha = static_cast<BYTE>(125U + (i * 17U) % 105U);
            Fill(D2D1::RectF(x, y, x + size, y + size),
                 C(239, 246, 255, alpha));
        }
    }

    void DrawFallbackPonies(D2D1_SIZE_F s, float seconds,
                            float ground, float ponyScale) {
        const float unit = std::clamp(
            std::min(s.width, s.height) * 0.004f, 2.5f, 5.0f) * ponyScale;
        const int count = std::clamp(static_cast<int>(s.width / 520.0f), 2, 5);
        for (int i = 0; i < count; ++i) {
            const float stride = std::fmod(seconds * 22.0f + i * 0.37f, 1.0f);
            const float x = s.width * (static_cast<float>(i) + 0.5f) /
                static_cast<float>(count) - unit * 7.0f;
            const float y = ground - unit * 12.0f;
            const float legA = stride < 0.5f ? 0.0f : unit * 2.0f;
            const float legB = stride < 0.5f ? unit * 2.0f : 0.0f;
            Fill(D2D1::RectF(x + unit*3, y + unit*4, x + unit*11, y + unit*9),
                 C(91, 220, 223));
            Fill(D2D1::RectF(x + unit*8, y + unit, x + unit*13, y + unit*6),
                 C(91, 220, 223));
            Fill(D2D1::RectF(x + unit*9, y, x + unit*10, y + unit*2), C(91,220,223));
            Fill(D2D1::RectF(x + unit*12, y - unit, x + unit*13, y + unit*2), C(91,220,223));
            Fill(D2D1::RectF(x + unit*2, y + unit*4, x + unit*4, y + unit*8), C(44,150,180));
            Fill(D2D1::RectF(x + unit*1, y + unit*3, x + unit*3, y + unit*7), C(44,150,180));
            Fill(D2D1::RectF(x + unit*10, y + unit*2, x + unit*12, y + unit*4), C(43,70,115));
            Fill(D2D1::RectF(x + unit*10, y + unit*2, x + unit*11, y + unit*3), C(248,250,255));
            Fill(D2D1::RectF(x + unit*4, y + unit*9, x + unit*6, y + unit*12 - legA), C(47,126,160));
            Fill(D2D1::RectF(x + unit*8, y + unit*9, x + unit*10, y + unit*12 - legB), C(47,126,160));
            Fill(D2D1::RectF(x + unit*3, y + unit*11 - legA, x + unit*6, y + unit*12), C(29,48,88));
            Fill(D2D1::RectF(x + unit*8, y + unit*11 - legB, x + unit*11, y + unit*12), C(29,48,88));
        }
    }

    void DrawPonies(D2D1_SIZE_F s, float seconds, unsigned int screenNumber) {
        const float groundY = DebugBaselineY(s);
        const bool hasDrawableFrames = std::any_of(sprites_.begin(), sprites_.end(),
            [](const SpriteAnimation& sprite) {
                return std::any_of(sprite.frames.begin(), sprite.frames.end(),
                    [](const Frame& frame) { return frame.bitmap != nullptr; });
            });
        if (!hasDrawableFrames) {
            DrawFallbackPonies(s, seconds, groundY, debugPonyScale_);
            return;
        }
        FLOAT dpiX = 96.0f, dpiY = 96.0f;
        target_->GetDpi(&dpiX, &dpiY);
        // All GIFs are normalized to the same visible height. Their source
        // aspect ratios are kept, but the per-file native dimensions no longer
        // make one pony taller or shorter than the others.
        const float desiredHeight = 82.0f * 96.0f / std::max(1.0f, dpiY);
        const float scaledDesiredHeight = desiredHeight * debugPonyScale_;
        const float slotWidth = std::clamp(scaledDesiredHeight * 2.0f, 100.0f, 420.0f);
        const float margin = std::clamp(std::min(s.width, s.height) * 0.015f, 6.0f, 14.0f);
        const float availableWidth = std::max(1.0f, s.width - margin * 2.0f);
        const int configuredCount = ponyCountSetting_;
        const unsigned int requestedCount = configuredCount == 0
            ? std::clamp(static_cast<unsigned int>(std::floor(availableWidth / slotWidth)), 1U, 24U)
            : std::clamp(static_cast<unsigned int>(configuredCount), 1U, 24U);
        // Never create more visible slots than there are unique loaded sprites.
        const unsigned int count = std::min<unsigned int>(
            requestedCount, static_cast<unsigned int>(sprites_.size()));
        const float cellWidth = availableWidth / static_cast<float>(count);
        const unsigned int switchPeriod = std::max(1U, ponySwitchSeconds_);
        const LONG baseline = static_cast<LONG>(std::lround(groundY));

        std::vector<size_t> candidates;
        candidates.reserve(count);
        const unsigned int epoch = PonyTimerEpoch(seconds, switchPeriod);
        for (unsigned int i = 0; i < count; ++i) {
            // All slots use the same epoch and therefore replace the entire
            // visible lineup together on the timer boundary.
            unsigned int seed = epoch * 747796405U +
                (i + 1U) * 2891336453U + screenNumber * 277803737U;
            seed = (seed ^ (seed >> 16U)) * 2246822519U;
            seed ^= seed >> 13U;
            candidates.push_back(static_cast<size_t>(seed));
        }
        const auto spriteIndices = PonyUniqueSpriteIndices(candidates, sprites_.size());

        for (unsigned int i = 0; i < count; ++i) {
            const auto& sprite = sprites_[spriteIndices[i]];
            if (sprite.frames.empty() || sprite.durationMs == 0) continue;

            const UINT visibleWidth = std::max<UINT>(1U, sprite.visibleRight - sprite.visibleLeft);
            const UINT visibleHeight = std::max<UINT>(1U, sprite.visibleBottom - sprite.visibleTop);
            const float scale = scaledDesiredHeight / static_cast<float>(visibleHeight);
            const float drawWidth = static_cast<float>(visibleWidth) * scale;
            const float centerX = margin + cellWidth * (static_cast<float>(i) + 0.5f);
            const D2D1_RECT_F destination = D2D1::RectF(
                centerX - drawWidth * 0.5f,
                static_cast<float>(baseline) - scaledDesiredHeight,
                centerX + drawWidth * 0.5f,
                static_cast<float>(baseline));
            const D2D1_RECT_F visibleSource = D2D1::RectF(
                static_cast<float>(sprite.visibleLeft),
                static_cast<float>(sprite.visibleTop),
                static_cast<float>(sprite.visibleRight),
                static_cast<float>(sprite.visibleBottom));

            const UINT phaseOffset = static_cast<UINT>(
                (i * 137U + screenNumber * 211U) % sprite.durationMs);
            const UINT time = static_cast<UINT>(
                std::fmod(std::max(0.0, static_cast<double>(seconds) * 1000.0),
                          static_cast<double>(sprite.durationMs)));
            const UINT position = (time + phaseOffset) % sprite.durationMs;
            UINT cursor = 0;
            for (const auto& frame : sprite.frames) {
                cursor += frame.delayMs;
                if (position < cursor && frame.bitmap) {
                    target_->DrawBitmap(frame.bitmap.Get(), &destination, 1.0f,
                        D2D1_BITMAP_INTERPOLATION_MODE_NEAREST_NEIGHBOR, &visibleSource);
                    break;
                }
            }
        }
    }

    void DrawDebugOverlay(D2D1_SIZE_F s) {
        if (s.width <= 0.0f || s.height <= 0.0f) return;
        const float y = std::clamp(DebugBaselineY(s), 0.0f, s.height);

        // Thin high-contrast guide: 1.5 DIP total, so it marks the baseline
        // without hiding the snow edge or pony feet.
        Fill(D2D1::RectF(0.0f, std::max(0.0f, y - 0.75f), s.width,
                         std::min(s.height, y + 0.75f)), C(255, 225, 35, 55));
        Fill(D2D1::RectF(0.0f, std::max(0.0f, y - 0.25f), s.width,
                         std::min(s.height, y + 0.25f)), C(255, 255, 255, 255));
    }

    void DrawFooter(D2D1_SIZE_F s, bool paused, unsigned int targetFps,
                    unsigned int measuredFps) {
        if (!captionFormat_) return;
        const auto footer = D2D1::RectF(0, s.height * .91f,
            s.width, s.height * .91f + 32.0f);
        if (paused) {
            const std::wstring caption = L"АНИМАЦИЯ ПРИОСТАНОВЛЕНА";
            brush_->SetColor(C(206, 221, 245, 180));
            target_->DrawText(caption.c_str(), static_cast<UINT32>(caption.size()),
                captionFormat_.Get(), footer, brush_.Get());
        } else if (fpsVisible_) {
            const std::wstring caption = L"FPS " +
                (measuredFps > 0 ? std::to_wstring(measuredFps) : L"—") +
                L"/" + std::to_wstring(targetFps);
            const float pillWidth = std::min(220.0f, s.width - 24.0f);
            const auto pill = D2D1::RoundedRect(
                D2D1::RectF((s.width - pillWidth) * 0.5f,
                    s.height * .91f - 3.0f,
                    (s.width + pillWidth) * 0.5f,
                    s.height * .91f + 30.0f), 8.0f, 8.0f);
            brush_->SetColor(C(7, 15, 35, 205));
            target_->FillRoundedRectangle(pill, brush_.Get());
            brush_->SetColor(fpsColor_);
            target_->DrawText(caption.c_str(), static_cast<UINT32>(caption.size()),
                captionFormat_.Get(), footer, brush_.Get());
        }
    }

    ComPtr<ID2D1Factory> factory_;
    ComPtr<ID2D1HwndRenderTarget> target_;
    ComPtr<ID2D1SolidColorBrush> brush_;
    ComPtr<ID2D1LinearGradientBrush> background_;
    ComPtr<IWICImagingFactory> wic_;
    ComPtr<IWICBitmap> panoramaSource_;
    ComPtr<ID2D1Bitmap> panoramaBitmap_;
    UINT panoramaWidth_ = 0;
    UINT panoramaHeight_ = 0;
    ComPtr<IDWriteFactory> write_;
    ComPtr<IDWriteTextFormat> captionFormat_;
    ComPtr<IDWriteTextFormat> debugFormat_;
    std::vector<SpriteAnimation> sprites_;
    float debugLineOffsetTexturePixels_ = 0.0f;
    float debugPonyScale_ = 1.0f;
    float debugBackgroundScale_ = 1.0f;
    float debugBackgroundHeightScale_ = 1.0f;
    bool fpsVisible_ = true;
    bool snowEnabled_ = true;
    bool calibrationLineVisible_ = false;
    int ponyCountSetting_ = 0;
    UINT ponySwitchSeconds_ = 300;
    D2D1_COLOR_F fpsColor_ = C(255, 224, 72);
    D2D1_COLOR_F panoramaTopColor_ = C(10, 23, 101);
    float panoramaGroundLineFraction_ = 0.905f;
    bool panoramaScrollEnabled_ = false;
};

class App {
    struct MonitorDescriptor {
        HMONITOR handle = nullptr;
        RECT screenRect{};
        std::wstring deviceName;
        UINT refreshHz = 60;
        UINT configuredFps = 0; // 0 = adaptive automatic mode
        UINT targetFps = 30;
        UINT timerIntervalMs = 33;
    };

    struct Surface {
        HWND hwnd = nullptr;
        HMONITOR monitor = nullptr;
        RECT screenRect{};
        std::wstring deviceName;
        std::unique_ptr<Renderer> renderer;
        HANDLE frameTimer = nullptr;
        UINT_PTR fallbackTimer = 0;
        ULONGLONG startTime = 0;
        UINT fps = 30; // current per-monitor frame cap
        UINT autoCeilingFps = 30;
        UINT timerIntervalMs = 33;
        std::atomic_bool frameMessagePending{ false };
        bool autoFps = true;
        UINT slowSamples = 0;
        UINT stableSamples = 0;
        FpsMeter fpsMeter;
    };

    struct MonitorCollection {
        std::vector<MonitorDescriptor>* monitors = nullptr;
    };

public:
    explicit App(bool preview, bool debug) : preview_(preview), debug_(debug) {}

    int Run(HINSTANCE instance) {
        instance_ = instance;
        WNDCLASSEXW wc{};
        wc.cbSize = sizeof(wc);
        wc.style = CS_HREDRAW | CS_VREDRAW;
        wc.lpfnWndProc = WndProc;
        wc.hInstance = instance_;
        wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
        wc.hIcon = LoadIconW(nullptr, IDI_APPLICATION);
        wc.lpszClassName = kClassName;
        if (!RegisterClassExW(&wc) && GetLastError() != ERROR_CLASS_ALREADY_EXISTS) return 1;

        WNDCLASSEXW settingsPageClass{};
        settingsPageClass.cbSize = sizeof(settingsPageClass);
        settingsPageClass.lpfnWndProc = SettingsPageProc;
        settingsPageClass.hInstance = instance_;
        settingsPageClass.hCursor = LoadCursorW(nullptr, IDC_ARROW);
        settingsPageClass.hbrBackground = GetSysColorBrush(COLOR_BTNFACE);
        settingsPageClass.lpszClassName = kSettingsPageClassName;
        if (!RegisterClassExW(&settingsPageClass) &&
            GetLastError() != ERROR_CLASS_ALREADY_EXISTS) return 1;

        const DWORD style = preview_ ? WS_OVERLAPPEDWINDOW : WS_POPUP;
        const int x = preview_ ? CW_USEDEFAULT : -32000;
        const int y = preview_ ? CW_USEDEFAULT : -32000;
        const int width = preview_ ? 1100 : 1;
        const int height = preview_ ? 720 : 1;
        const DWORD extendedStyle = debug_
            ? WS_EX_APPWINDOW
            : (WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE);

        hwnd_ = CreateWindowExW(extendedStyle, kClassName, kAppName,
            style, x, y, width, height, nullptr, nullptr, instance_, this);
        if (!hwnd_) return 2;

        if (preview_) {
            ShowWindow(hwnd_, debug_ ? SW_SHOWMAXIMIZED : SW_SHOW);
            UpdateWindow(hwnd_);
        } else {
            AttachToDesktop();
            AddTrayIcon();
        }

        MSG msg{};
        while (GetMessageW(&msg, nullptr, 0, 0) > 0) {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
        RemoveTrayIcon();
        return static_cast<int>(msg.wParam);
    }

private:
    static LRESULT CALLBACK SettingsPageProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
        const HWND parent = GetParent(hwnd);
        switch (msg) {
        case WM_COMMAND:
        case WM_NOTIFY:
        case WM_HSCROLL:
        case WM_VSCROLL:
        case WM_DRAWITEM:
        case WM_MEASUREITEM:
        case WM_DELETEITEM:
        case WM_COMPAREITEM:
        case WM_CTLCOLORMSGBOX:
        case WM_CTLCOLOREDIT:
        case WM_CTLCOLORLISTBOX:
        case WM_CTLCOLORBTN:
        case WM_CTLCOLORDLG:
        case WM_CTLCOLORSCROLLBAR:
        case WM_CTLCOLORSTATIC:
            return parent ? SendMessageW(parent, msg, wp, lp) : 0;
        default:
            return DefWindowProcW(hwnd, msg, wp, lp);
        }
    }

    static LRESULT CALLBACK WndProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
        App* self = reinterpret_cast<App*>(GetWindowLongPtrW(hwnd, GWLP_USERDATA));
        if (msg == WM_NCCREATE) {
            const auto* cs = reinterpret_cast<const CREATESTRUCTW*>(lp);
            self = static_cast<App*>(cs->lpCreateParams);
            SetWindowLongPtrW(hwnd, GWLP_USERDATA, reinterpret_cast<LONG_PTR>(self));
            if (self && !self->hwnd_) self->hwnd_ = hwnd;
        }
        return self ? self->Handle(hwnd, msg, wp, lp) : DefWindowProcW(hwnd, msg, wp, lp);
    }

    HWND AddDebugControl(LPCWSTR className, LPCWSTR caption, DWORD style,
                         int id, int x, int y, int width, int height) {
        HWND control = CreateWindowExW(0, className, caption,
            WS_CHILD | WS_VISIBLE | style, x, y, width, height,
            hwnd_, reinterpret_cast<HMENU>(static_cast<INT_PTR>(id)),
            instance_, nullptr);
        if (control) {
            SendMessageW(control, WM_SETFONT,
                reinterpret_cast<WPARAM>(GetStockObject(DEFAULT_GUI_FONT)), TRUE);
        }
        return control;
    }

    void CreateDebugControls() {
        if (!debug_ || debugControlsCreated_) return;
        AddDebugControl(L"STATIC", L"Линия Y (экранные px):", SS_LEFT,
            0, 12, 12, 150, 26);
        debugYEdit_ = AddDebugControl(L"EDIT", L"0",
            WS_BORDER | ES_AUTOHSCROLL | ES_READONLY,
            kDebugEditY, 165, 9, 88, 27);
        AddDebugControl(L"BUTTON", L"▲ 1 px", BS_PUSHBUTTON,
            kDebugUp, 265, 9, 72, 28);
        AddDebugControl(L"BUTTON", L"▼ 1 px", BS_PUSHBUTTON,
            kDebugDown, 342, 9, 72, 28);
        AddDebugControl(L"BUTTON", L"▲ 10 px", BS_PUSHBUTTON,
            kDebugUp10, 419, 9, 82, 28);
        AddDebugControl(L"BUTTON", L"▼ 10 px", BS_PUSHBUTTON,
            kDebugDown10, 506, 9, 82, 28);

        AddDebugControl(L"STATIC", L"Размер пони (%):", SS_LEFT,
            0, 12, 48, 150, 26);
        debugScaleEdit_ = AddDebugControl(L"EDIT", L"100",
            WS_BORDER | ES_AUTOHSCROLL | ES_READONLY,
            kDebugEditScale, 165, 45, 88, 27);
        AddDebugControl(L"BUTTON", L"−1%", BS_PUSHBUTTON,
            kDebugScaleDown1, 265, 45, 72, 28);
        AddDebugControl(L"BUTTON", L"+1%", BS_PUSHBUTTON,
            kDebugScaleUp1, 342, 45, 72, 28);
        AddDebugControl(L"BUTTON", L"−5%", BS_PUSHBUTTON,
            kDebugScaleDown5, 419, 45, 82, 28);
        AddDebugControl(L"BUTTON", L"+5%", BS_PUSHBUTTON,
            kDebugScaleUp5, 506, 45, 82, 28);
        AddDebugControl(L"BUTTON", L"Сброс", BS_PUSHBUTTON,
            kDebugReset, 593, 45, 72, 28);
        AddDebugControl(L"BUTTON", L"Закрыть", BS_PUSHBUTTON,
            kDebugClose, 670, 45, 82, 28);
        debugCopyButton_ = AddDebugControl(L"BUTTON", L"Копировать отчёт",
            BS_PUSHBUTTON, kDebugCopy, 760, 45, 145, 28);

        AddDebugControl(L"STATIC", L"Размер фона (%):", SS_LEFT,
            0, 12, 84, 150, 26);
        debugBackgroundEdit_ = AddDebugControl(L"EDIT", L"100",
            WS_BORDER | ES_AUTOHSCROLL | ES_READONLY,
            kDebugEditBackground, 165, 81, 88, 27);
        AddDebugControl(L"BUTTON", L"−1%", BS_PUSHBUTTON,
            kDebugBgDown1, 265, 81, 72, 28);
        AddDebugControl(L"BUTTON", L"+1%", BS_PUSHBUTTON,
            kDebugBgUp1, 342, 81, 72, 28);
        AddDebugControl(L"BUTTON", L"−5%", BS_PUSHBUTTON,
            kDebugBgDown5, 419, 81, 82, 28);
        AddDebugControl(L"BUTTON", L"+5%", BS_PUSHBUTTON,
            kDebugBgUp5, 506, 81, 82, 28);
        AddDebugControl(L"BUTTON", L"Сброс фона", BS_PUSHBUTTON,
            kDebugBgReset, 593, 81, 105, 28);
        debugControlsCreated_ = true;
        UpdateDebugFields();
    }

    void UpdateDebugFields() {
        if (!debug_ || !debugYEdit_ || !debugScaleEdit_ || !debugBackgroundEdit_) return;
        if (debugCopyButton_) SetWindowTextW(debugCopyButton_, L"Копировать отчёт");
        const int y = static_cast<int>(std::lround(previewRenderer_.DebugBaselineScreenY()));
        const int scale = static_cast<int>(std::lround(previewRenderer_.GetDebugPonyScale() * 100.0f));
        const int backgroundScale = static_cast<int>(std::lround(previewRenderer_.GetDebugBackgroundScale() * 100.0f));
        wchar_t yText[32]{};
        wchar_t scaleText[32]{};
        wchar_t backgroundText[32]{};
        swprintf_s(yText, _countof(yText), L"%d", y);
        swprintf_s(scaleText, _countof(scaleText), L"%d", scale);
        swprintf_s(backgroundText, _countof(backgroundText), L"%d", backgroundScale);
        SetWindowTextW(debugYEdit_, yText);
        SetWindowTextW(debugScaleEdit_, scaleText);
        SetWindowTextW(debugBackgroundEdit_, backgroundText);
    }

    std::wstring BuildDebugReport() const {
        std::wostringstream out;
        out << previewRenderer_.GetDebugReport();
        RECT client{};
        if (hwnd_ && GetClientRect(hwnd_, &client)) {
            out << L"Window client: " << (client.right - client.left)
                << L"x" << (client.bottom - client.top) << L" Win32 px\n";
        }
        if (hwnd_) {
            const UINT dpi = GetDpiForWindow(hwnd_);
            out << L"Window DPI: " << dpi << L"\n";
            const HMONITOR monitor = MonitorFromWindow(hwnd_, MONITOR_DEFAULTTONEAREST);
            MONITORINFOEXW info{};
            info.cbSize = sizeof(info);
            if (monitor && GetMonitorInfoW(monitor, &info)) {
                out << L"Monitor: " << info.szDevice << L"\n";
                out << L"Monitor rect: "
                    << info.rcMonitor.left << L"," << info.rcMonitor.top << L" - "
                    << info.rcMonitor.right << L"," << info.rcMonitor.bottom << L"\n";
                out << L"Monitor size: "
                    << (info.rcMonitor.right - info.rcMonitor.left) << L"x"
                    << (info.rcMonitor.bottom - info.rcMonitor.top) << L" physical px\n";
                out << L"Work area: "
                    << info.rcWork.left << L"," << info.rcWork.top << L" - "
                    << info.rcWork.right << L"," << info.rcWork.bottom << L"\n";
            }
        }
        return out.str();
    }

    void ApplyDebugCommand(int id) {
        switch (id) {
        case kDebugUp:
            previewRenderer_.NudgeDebugBaseline(-1.0f);
            break;
        case kDebugDown:
            previewRenderer_.NudgeDebugBaseline(1.0f);
            break;
        case kDebugUp10:
            previewRenderer_.NudgeDebugBaseline(-10.0f);
            break;
        case kDebugDown10:
            previewRenderer_.NudgeDebugBaseline(10.0f);
            break;
        case kDebugScaleDown1:
            previewRenderer_.AdjustDebugPonyScale(-0.01f);
            break;
        case kDebugScaleUp1:
            previewRenderer_.AdjustDebugPonyScale(0.01f);
            break;
        case kDebugScaleDown5:
            previewRenderer_.AdjustDebugPonyScale(-0.05f);
            break;
        case kDebugScaleUp5:
            previewRenderer_.AdjustDebugPonyScale(0.05f);
            break;
        case kDebugBgDown1:
            previewRenderer_.AdjustDebugBackgroundScale(-0.01f);
            break;
        case kDebugBgUp1:
            previewRenderer_.AdjustDebugBackgroundScale(0.01f);
            break;
        case kDebugBgDown5:
            previewRenderer_.AdjustDebugBackgroundScale(-0.05f);
            break;
        case kDebugBgUp5:
            previewRenderer_.AdjustDebugBackgroundScale(0.05f);
            break;
        case kDebugBgReset:
            previewRenderer_.AdjustDebugBackgroundScale(1.0f - previewRenderer_.GetDebugBackgroundScale());
            break;
        case kDebugReset:
            previewRenderer_.ResetDebugAdjustments();
            break;
        case kDebugClose:
            DestroyWindow(hwnd_);
            return;
        case kDebugCopy: {
            const bool copied = CopyUnicodeText(hwnd_, BuildDebugReport());
            if (debugCopyButton_) {
                SetWindowTextW(debugCopyButton_,
                    copied ? L"Отчёт скопирован" : L"Не удалось скопировать");
            }
            return;
        }
        default:
            return;
        }
        UpdateDebugFields();
        InvalidateRect(hwnd_, nullptr, FALSE);
    }

    Surface* FindSurface(HWND hwnd) {
        for (auto& surface : surfaces_) {
            if (surface && surface->hwnd == hwnd) return surface.get();
        }
        return nullptr;
    }

    size_t SurfaceIndex(HWND hwnd) const {
        for (size_t i = 0; i < surfaces_.size(); ++i) {
            if (surfaces_[i] && surfaces_[i]->hwnd == hwnd) return i;
        }
        return 0;
    }

    static BOOL CALLBACK CollectMonitor(HMONITOR monitor, HDC, LPRECT, LPARAM data) {
        auto* collection = reinterpret_cast<MonitorCollection*>(data);
        MONITORINFOEXW info{};
        info.cbSize = sizeof(info);
        if (!GetMonitorInfoW(monitor, &info)) return TRUE;

        MonitorDescriptor item;
        item.handle = monitor;
        item.screenRect = info.rcMonitor;
        item.deviceName = info.szDevice;
        item.configuredFps = ReadDisplayFpsSetting(item.deviceName);

        DEVMODEW mode{};
        mode.dmSize = sizeof(mode);
        if (EnumDisplaySettingsW(info.szDevice, ENUM_CURRENT_SETTINGS, &mode) &&
            (mode.dmFields & DM_DISPLAYFREQUENCY) &&
            mode.dmDisplayFrequency >= 30 && mode.dmDisplayFrequency <= 360) {
            item.refreshHz = mode.dmDisplayFrequency;
        }

        // Auto starts conservatively at one third of the monitor refresh rate.
        // If the render thread cannot keep up, it lowers this monitor's cap
        // independently; manual values remain untouched.
        const UINT activeRefreshCap = std::clamp(item.refreshHz, 15U, 240U);
        // No setting means follow the monitor's active refresh rate.
        // Auto is used only when the user explicitly selects FPS = 0.
        item.targetFps = (item.configuredFps == kFpsNotConfigured ||
                          item.configuredFps == 0)
            ? activeRefreshCap : item.configuredFps;
        item.timerIntervalMs = std::max(1U, (1000U + item.targetFps - 1U) / item.targetFps);
        collection->monitors->push_back(item);
        return TRUE;
    }

    LRESULT Handle(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
        if (hwnd == hwnd_) return HandleManager(msg, wp, lp);
        if (hwnd == settingsHwnd_ || settingsCreating_) return HandleSettings(hwnd, msg, wp, lp);
        return HandleSurface(hwnd, msg, wp, lp);
    }

    LRESULT HandleManager(UINT msg, WPARAM wp, LPARAM lp) {
        switch (msg) {
        case WM_CREATE: {
            const HRESULT comHr = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
            comInitialized_ = SUCCEEDED(comHr);
            if (preview_) {
                previewRenderer_.Initialize(hwnd_, AssetDirectoryPath(),
                    SelectedPanoramaAssetPath(), UserPonyDirectoryPath());
                if (debug_) CreateDebugControls();
                SetTimer(hwnd_, kTimer, 33, nullptr);
            } else {
                SetTimer(hwnd_, kManagerTimer, 250, nullptr);
            }
            return 0;
        }
        case WM_TIMER:
            if (preview_) {
                InvalidateRect(hwnd_, nullptr, FALSE);
            } else {
                UpdatePause();
            }
            return 0;
        case WM_PAINT: {
            PAINTSTRUCT ps{};
            BeginPaint(hwnd_, &ps);
            if (preview_) {
                previewRenderer_.EnsureTarget(hwnd_);
                const float elapsed = static_cast<float>(GetTickCount64() - startTime_) / 1000.0f;
                previewFpsMeter_.OnFrame(GetTickCount64());
                previewRenderer_.Draw(hwnd_, elapsed, false, 1, 1,
                    30, previewFpsMeter_.measuredFps, debug_);
            }
            EndPaint(hwnd_, &ps);
            return 0;
        }
        case WM_ERASEBKGND:
            return 1;
        case WM_SIZE:
            if (preview_) {
                previewRenderer_.Resize(LOWORD(lp), HIWORD(lp));
            }
            return 0;
        case WM_COMMAND:
            if (debug_) {
                const int id = LOWORD(wp);
                if ((id >= kDebugUp && id <= kDebugClose) ||
                    id == kDebugCopy || (id >= kDebugBgDown1 && id <= kDebugBgReset)) {
                    ApplyDebugCommand(id);
                    return 0;
                }
            }
            break;
        case WM_LBUTTONDOWN:
            if (debug_) {
                const float y = static_cast<float>(GET_Y_LPARAM(lp));
                if (std::abs(y - previewRenderer_.DebugBaselineScreenY()) <= 32.0f) {
                    draggingDebugLine_ = true;
                    SetFocus(hwnd_);
                    SetCapture(hwnd_);
                    previewRenderer_.SetDebugBaselineFromScreenY(y);
                    UpdateDebugFields();
                    InvalidateRect(hwnd_, nullptr, FALSE);
                }
                return 0;
            }
            break;
        case WM_MOUSEMOVE:
            if (debug_ && draggingDebugLine_) {
                previewRenderer_.SetDebugBaselineFromScreenY(
                    static_cast<float>(GET_Y_LPARAM(lp)));
                UpdateDebugFields();
                InvalidateRect(hwnd_, nullptr, FALSE);
                return 0;
            }
            break;
        case WM_LBUTTONUP:
            if (debug_ && draggingDebugLine_) {
                draggingDebugLine_ = false;
                ReleaseCapture();
                UpdateDebugFields();
                InvalidateRect(hwnd_, nullptr, FALSE);
                return 0;
            }
            break;
        case WM_CAPTURECHANGED:
            draggingDebugLine_ = false;
            return 0;
        case WM_DISPLAYCHANGE:
            if (!preview_) AttachToDesktop();
            return 0;
        case WM_POWERBROADCAST:
            if (!preview_) {
                if (wp == PBT_APMSUSPEND) systemPaused_ = true;
                if (wp == PBT_APMRESUMEAUTOMATIC || wp == PBT_APMRESUMESUSPEND) systemPaused_ = false;
                UpdatePause();
            }
            return TRUE;
        case WM_CLOSE:
            DestroyWindow(hwnd_);
            return 0;
        case WM_DESTROY:
            KillTimer(hwnd_, kTimer);
            KillTimer(hwnd_, kManagerTimer);
            DestroySurfaces();
            RemoveTrayIcon();
            if (comInitialized_) CoUninitialize();
            PostQuitMessage(0);
            return 0;
        default:
            if (msg == kTrayMessage) {
                TrayMenu(lp);
                return 0;
            }
            break;
        }
        return DefWindowProcW(hwnd_, msg, wp, lp);
    }

    static VOID CALLBACK SurfaceFrameTimer(PVOID context, BOOLEAN) {
        auto* surface = static_cast<Surface*>(context);
        if (!surface || !surface->hwnd) return;
        if (!surface->frameMessagePending.exchange(true, std::memory_order_acq_rel)) {
            if (!PostMessageW(surface->hwnd, kFrameMessage, 0, 0)) {
                surface->frameMessagePending.store(false, std::memory_order_release);
            }
        }
    }

    void ConfigureSurfaceTimer(Surface& surface) {
        if (!surface.hwnd) return;
        const UINT interval = paused_ ? 1000U : surface.timerIntervalMs;
        if (surface.frameTimer) {
            if (!ChangeTimerQueueTimer(nullptr, surface.frameTimer, interval, interval)) {
                LogDesktopDiagnostic(L"Could not update timer-queue period for " +
                    surface.deviceName);
            }
            return;
        }
        if (!surface.fallbackTimer) {
            if (!CreateTimerQueueTimer(&surface.frameTimer, nullptr,
                    SurfaceFrameTimer, &surface, interval, interval, WT_EXECUTEDEFAULT)) {
                // A classic WM_TIMER remains available as a compatibility fallback.
                surface.fallbackTimer = SetTimer(surface.hwnd, kTimer, interval, nullptr);
                LogDesktopDiagnostic(L"Timer queue unavailable; using WM_TIMER fallback.");
            }
        }
    }

    void StopSurfaceTimer(Surface& surface) {
        if (surface.frameTimer) {
            DeleteTimerQueueTimer(nullptr, surface.frameTimer, INVALID_HANDLE_VALUE);
            surface.frameTimer = nullptr;
        }
        if (surface.fallbackTimer && surface.hwnd) {
            KillTimer(surface.hwnd, surface.fallbackTimer);
            surface.fallbackTimer = 0;
        }
    }

    void AdaptAutomaticFps(Surface& surface) {
        if (!surface.autoFps || surface.fpsMeter.measuredFps == 0) return;
        const UINT measured = surface.fpsMeter.measuredFps;
        if (measured + 2U < surface.fps) {
            ++surface.slowSamples;
            surface.stableSamples = 0;
            if (surface.slowSamples >= 2U) {
                const UINT lowered = std::max(15U,
                    std::min(surface.fps > 2U ? surface.fps - 2U : 15U, measured + 1U));
                surface.slowSamples = 0;
                if (lowered < surface.fps) {
                    surface.fps = lowered;
                    surface.timerIntervalMs = std::max(1U,
                        (1000U + surface.fps - 1U) / surface.fps);
                    ConfigureSurfaceTimer(surface);
                    LogDesktopDiagnostic(L"Adaptive FPS lowered " + surface.deviceName +
                        L" to " + std::to_wstring(surface.fps));
                }
            }
        } else {
            surface.slowSamples = 0;
            if (measured + 1U >= surface.fps &&
                surface.fps < surface.autoCeilingFps) {
                ++surface.stableSamples;
                if (surface.stableSamples >= 10U) {
                    ++surface.fps;
                    surface.stableSamples = 0;
                    surface.timerIntervalMs = std::max(1U,
                        (1000U + surface.fps - 1U) / surface.fps);
                    ConfigureSurfaceTimer(surface);
                    LogDesktopDiagnostic(L"Adaptive FPS raised " + surface.deviceName +
                        L" to " + std::to_wstring(surface.fps));
                }
            } else {
                surface.stableSamples = 0;
            }
        }
    }

    LRESULT HandleSurface(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
        Surface* surface = FindSurface(hwnd);
        switch (msg) {
        case kFrameMessage:
            if (surface && !paused_) InvalidateRect(hwnd, nullptr, FALSE);
            return 0;
        case WM_TIMER:
            if (surface && surface->fallbackTimer && wp == surface->fallbackTimer &&
                !paused_) InvalidateRect(hwnd, nullptr, FALSE);
            return 0;
        case WM_PAINT: {
            PAINTSTRUCT ps{};
            BeginPaint(hwnd, &ps);
            if (surface && surface->renderer) {
                surface->renderer->EnsureTarget(hwnd);
                const ULONGLONG now = GetTickCount64();
                if (surface->fpsMeter.OnFrame(now)) AdaptAutomaticFps(*surface);
                const float elapsed =
                    static_cast<float>(now - surface->startTime) / 1000.0f;
                surface->renderer->Draw(hwnd, elapsed, paused_,
                    static_cast<unsigned int>(SurfaceIndex(hwnd) + 1),
                    static_cast<unsigned int>(surfaces_.size()),
                    surface->fps, surface->fpsMeter.measuredFps,
                    ReadCalibrationLineEnabledSetting());
            }
            EndPaint(hwnd, &ps);
            if (surface) surface->frameMessagePending.store(false, std::memory_order_release);
            return 0;
        }
        case WM_ERASEBKGND:
            return 1;
        case WM_SIZE:
            if (surface && surface->renderer) {
                surface->renderer->Resize(LOWORD(lp), HIWORD(lp));
            }
            return 0;
        case WM_MOUSEACTIVATE:
            return MA_NOACTIVATE;
        case WM_NCHITTEST:
            return HTTRANSPARENT;
        case WM_CLOSE:
            DestroyWindow(hwnd);
            return 0;
        case WM_DESTROY:
            if (surface) StopSurfaceTimer(*surface);
            KillTimer(hwnd, kTimer);
            return 0;
        default:
            break;
        }
        return DefWindowProcW(hwnd, msg, wp, lp);
    }

    void DestroySurfaces() {
        for (auto& surface : surfaces_) {
            if (!surface) continue;
            StopSurfaceTimer(*surface);
            if (surface->hwnd && IsWindow(surface->hwnd)) DestroyWindow(surface->hwnd);
            surface->hwnd = nullptr;
        }
        surfaces_.clear();
    }

    void AttachToDesktop() {
        if (preview_) return;
        HWND host = FindWallpaperHost();
        if (!host) return;

        DestroySurfaces();

        std::vector<MonitorDescriptor> monitors;
        MonitorCollection collection{ &monitors };
        EnumDisplayMonitors(nullptr, nullptr, CollectMonitor,
                            reinterpret_cast<LPARAM>(&collection));
        std::sort(monitors.begin(), monitors.end(),
            [](const MonitorDescriptor& a, const MonitorDescriptor& b) {
                if (a.screenRect.top != b.screenRect.top) {
                    return a.screenRect.top < b.screenRect.top;
                }
                return a.screenRect.left < b.screenRect.left;
            });
        displayMonitors_ = monitors;
        if (monitors.empty()) return;

        // A valid parent must expose the complete virtual desktop through
        // its CLIENT area; checking only GetWindowRect misses clipped WorkerW
        // leftovers that still accept child windows.
        RECT hostClientOnScreen{};
        if (!IsUsableWallpaperHost(host, &hostClientOnScreen)) {
            LogDesktopDiagnostic(L"WorkerW rejected immediately before attach.");
            return;
        }

        RECT hostClient{};
        if (!GetClientRect(host, &hostClient)) return;
        POINT parentOriginOnScreen{ 0, 0 };
        if (!ClientToScreen(host, &parentOriginOnScreen)) return;
        const RECT hostClientLocal{ 0, 0, hostClient.right, hostClient.bottom };

        LogDesktopDiagnostic(L"WorkerW attach parent screen-client=" +
            RectText(hostClientOnScreen) + L" local-client=" +
            RectText(hostClientLocal));

        for (size_t i = 0; i < monitors.size(); ++i) {
            const auto& monitor = monitors[i];
            const RECT childRect = PonyScreenRectToParentClient(
                monitor.screenRect, parentOriginOnScreen);
            if (!PonyRectIsValid(childRect) ||
                !PonyRectContainsRect(hostClientLocal, childRect)) {
                LogDesktopDiagnostic(L"Monitor rejected: monitor=" +
                    RectText(monitor.screenRect) + L" child-client=" +
                    RectText(childRect) + L" parent-local=" +
                    RectText(hostClientLocal));
                continue;
            }

            auto surface = std::make_unique<Surface>();
            surface->monitor = monitor.handle;
            surface->screenRect = monitor.screenRect;
            surface->deviceName = monitor.deviceName;
            surface->fps = monitor.targetFps;
            surface->autoCeilingFps = std::clamp(monitor.refreshHz, 15U, 240U);
            surface->autoFps = monitor.configuredFps == 0;
            surface->timerIntervalMs = monitor.timerIntervalMs;
            surfaces_.push_back(std::move(surface));
            Surface* current = surfaces_.back().get();

            const int width = childRect.right - childRect.left;
            const int height = childRect.bottom - childRect.top;
            HWND child = CreateWindowExW(WS_EX_NOACTIVATE, kClassName, kAppName,
                WS_CHILD | WS_CLIPSIBLINGS | WS_CLIPCHILDREN,
                childRect.left, childRect.top, width, height,
                host, nullptr, instance_, this);
            if (!child) {
                surfaces_.pop_back();
                continue;
            }

            current->hwnd = child;
            current->renderer = std::make_unique<Renderer>();
            const HRESULT initHr = current->renderer->Initialize(
                child, AssetDirectoryPath(), SelectedPanoramaAssetPath(),
                UserPonyDirectoryPath());
            if (FAILED(initHr)) {
                DestroyWindow(child);
                surfaces_.pop_back();
                continue;
            }

            if (!SetWindowPos(child, HWND_BOTTOM, childRect.left, childRect.top,
                    width, height, SWP_NOACTIVATE | SWP_SHOWWINDOW)) {
                LogDesktopDiagnostic(L"SetWindowPos failed for monitor " +
                    std::to_wstring(i + 1));
                DestroyWindow(child);
                surfaces_.pop_back();
                continue;
            }

            RECT actualScreen{};
            RECT actualClient{};
            const bool geometryOk =
                GetWindowRect(child, &actualScreen) &&
                GetClientRect(child, &actualClient) &&
                actualScreen.left == monitor.screenRect.left &&
                actualScreen.top == monitor.screenRect.top &&
                actualScreen.right == monitor.screenRect.right &&
                actualScreen.bottom == monitor.screenRect.bottom &&
                actualClient.right - actualClient.left == width &&
                actualClient.bottom - actualClient.top == height &&
                IsWindowVisible(child);

            if (!geometryOk) {
                LogDesktopDiagnostic(L"Monitor surface geometry mismatch: expected=" +
                    RectText(monitor.screenRect) + L" actual=" +
                    RectText(actualScreen) + L" client=" +
                    RectText(actualClient));
                DestroyWindow(child);
                surfaces_.pop_back();
                continue;
            }

            LogDesktopDiagnostic(L"Monitor surface accepted: " +
                RectText(actualScreen) + L" fps=" + std::to_wstring(current->fps));
            current->startTime = startTime_;
            ConfigureSurfaceTimer(*current);
        }

        UpdatePause();
    }

    void UpdatePause() {
        const bool full = !preview_ && IsFullscreenApp(hwnd_);
        const bool shouldPause = userPaused_ || systemPaused_ || full;
        const bool changed = paused_ != shouldPause;
        paused_ = shouldPause;

        for (auto& surface : surfaces_) {
            if (!surface || !surface->hwnd) continue;
            if (changed || (!surface->frameTimer && !surface->fallbackTimer)) {
                ConfigureSurfaceTimer(*surface);
            }
            if (changed) InvalidateRect(surface->hwnd, nullptr, FALSE);
        }
    }

    bool StartupEnabled() const {
        HKEY key = nullptr;
        if (RegOpenKeyExW(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                          0, KEY_QUERY_VALUE, &key) != ERROR_SUCCESS) return false;
        const LONG result = RegQueryValueExW(key, kRunValue, nullptr, nullptr, nullptr, nullptr);
        RegCloseKey(key);
        return result == ERROR_SUCCESS;
    }

    void SetStartup(bool enabled) {
        HKEY key = nullptr;
        if (RegOpenKeyExW(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                          0, KEY_SET_VALUE, &key) != ERROR_SUCCESS) return;
        if (enabled) {
            const std::wstring command = L"\"" + ExePath() + L"\"";
            RegSetValueExW(key, kRunValue, 0, REG_SZ,
                reinterpret_cast<const BYTE*>(command.c_str()),
                static_cast<DWORD>((command.size() + 1) * sizeof(wchar_t)));
        } else {
            RegDeleteValueW(key, kRunValue);
        }
        RegCloseKey(key);
    }

    void AddTrayIcon() {
        tray_ = {};
        tray_.cbSize = sizeof(tray_);
        tray_.hWnd = hwnd_;
        tray_.uID = 1;
        tray_.uFlags = NIF_MESSAGE | NIF_ICON | NIF_TIP;
        tray_.uCallbackMessage = kTrayMessage;
        tray_.hIcon = LoadIconW(nullptr, IDI_APPLICATION);
        wcscpy_s(tray_.szTip, kAppName);
        trayAdded_ = Shell_NotifyIconW(NIM_ADD, &tray_) == TRUE;
    }

    void RemoveTrayIcon() {
        if (trayAdded_) {
            Shell_NotifyIconW(NIM_DELETE, &tray_);
            trayAdded_ = false;
        }
    }

    void ShowSettingsPage(int page) {
        settingsCurrentPage_ = PonyNormalizeSettingsPage(page);
        // Each tab is a real parent window. Hiding the inactive parent hides
        // every descendant control atomically, so sibling pages cannot stack.
        for (size_t pageIndex = 0; pageIndex < settingsPageWindows_.size(); ++pageIndex) {
            const HWND pageWindow = settingsPageWindows_[pageIndex];
            if (pageWindow && IsWindow(pageWindow)) {
                ShowWindow(pageWindow,
                    PonySettingsPageIsVisible(static_cast<int>(pageIndex), settingsCurrentPage_)
                        ? SW_SHOW : SW_HIDE);
            }
        }
        for (size_t group = 0; group < settingsPageButtons_.size(); ++group) {
            if (settingsPageButtons_[group]) {
                EnableWindow(settingsPageButtons_[group],
                    static_cast<int>(group) != settingsCurrentPage_);
            }
        }
        RedrawWindow(settingsHwnd_, nullptr, nullptr,
            RDW_INVALIDATE | RDW_ERASE | RDW_ALLCHILDREN | RDW_UPDATENOW);
    }

    HWND CreateSettingsControl(LPCWSTR className, LPCWSTR caption, DWORD style,
                               int id, int x, int y, int width, int height) {
        HWND parent = settingsHwnd_;
        int controlY = y;
        if (settingsBuildPage_ >= 0 &&
            settingsBuildPage_ < static_cast<int>(settingsPageWindows_.size())) {
            parent = settingsPageWindows_[static_cast<size_t>(settingsBuildPage_)];
            controlY -= kSettingsPageContentTop;
            if (!parent || !IsWindow(parent)) return nullptr;
        }

        HWND control = CreateWindowExW(0, className, caption,
            WS_CHILD | WS_VISIBLE | WS_CLIPSIBLINGS | style, x, controlY, width, height,
            parent, reinterpret_cast<HMENU>(static_cast<INT_PTR>(id)),
            instance_, nullptr);
        if (control) {
            SendMessageW(control, WM_SETFONT,
                reinterpret_cast<WPARAM>(GetStockObject(DEFAULT_GUI_FONT)), TRUE);
        }
        return control;
    }

    void CreateSettingsControls() {
        fpsComboBoxes_.clear();
        for (HWND pageWindow : settingsPageWindows_) {
            if (pageWindow && IsWindow(pageWindow)) DestroyWindow(pageWindow);
        }
        settingsPageWindows_.fill(nullptr);
        settingsPageButtons_.fill(nullptr);
        settingsCurrentPage_ = 0;
        settingsBuildPage_ = -1;

        // Content starts below the tab strip. Each page is a separate child
        // window with its own child-control tree and clipping boundary.
        for (HWND& pageWindow : settingsPageWindows_) {
            pageWindow = CreateWindowExW(WS_EX_CONTROLPARENT,
                kSettingsPageClassName, L"",
                WS_CHILD | WS_CLIPCHILDREN | WS_CLIPSIBLINGS,
                0, kSettingsPageContentTop, 744, 497,
                settingsHwnd_, nullptr, instance_, nullptr);
        }
        constexpr int left = 18;

        settingsPageButtons_[0] = CreateSettingsControl(L"BUTTON", L"Мониторы",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsPageDisplay, 18, 16, 160, 34);
        settingsPageButtons_[1] = CreateSettingsControl(L"BUTTON", L"Пони",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsPagePonies, 190, 16, 160, 34);
        settingsPageButtons_[2] = CreateSettingsControl(L"BUTTON", L"Фоны",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsPageBackgrounds, 362, 16, 160, 34);
        settingsPageButtons_[3] = CreateSettingsControl(L"BUTTON", L"Папки",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsPageFolders, 534, 16, 160, 34);
        CreateSettingsControl(L"BUTTON", L"Закрыть", BS_PUSHBUTTON | WS_TABSTOP,
            kSettingsClose, 640, 478, 88, 30);

        // PAGE 1 — monitor-specific FPS controls.
        settingsBuildPage_ = 0;
        int y = 66;
        const std::array<UINT, 14> fpsChoices{
            0U, 15U, 20U, 24U, 30U, 40U, 48U, 60U,
            75U, 90U, 120U, 144U, 165U, 240U
        };
        CreateSettingsControl(L"STATIC", L"Частота кадров для каждого монитора",
            SS_LEFT, 0, left, y, 620, 22);
        y += 30;
        if (displayMonitors_.empty()) {
            CreateSettingsControl(L"STATIC", L"Мониторы не обнаружены.",
                SS_LEFT, 0, left, y, 450, 24);
            y += 36;
        }
        for (size_t i = 0; i < displayMonitors_.size(); ++i) {
            const auto& monitor = displayMonitors_[i];
            const int width = monitor.screenRect.right - monitor.screenRect.left;
            const int height = monitor.screenRect.bottom - monitor.screenRect.top;
            const std::wstring title = L"Монитор " + std::to_wstring(i + 1) +
                L" — " + std::to_wstring(width) + L"x" + std::to_wstring(height) +
                L", " + std::to_wstring(monitor.refreshHz) + L" Гц";
            CreateSettingsControl(L"STATIC", title.c_str(), SS_LEFT,
                0, left, y, 620, 22);
            HWND combo = CreateSettingsControl(L"COMBOBOX", L"",
                CBS_DROPDOWN | WS_VSCROLL | WS_TABSTOP | ES_AUTOHSCROLL,
                3100 + static_cast<int>(i), left, y + 24, 245, 220);
            const UINT selectedFps = monitor.configuredFps == kFpsNotConfigured
                ? std::clamp(monitor.refreshHz, 15U, 240U)
                : monitor.configuredFps;
            int selectedIndex = 0;
            for (const UINT fps : fpsChoices) {
                const std::wstring label = fps == 0
                    ? L"Авто — адаптация при просадках"
                    : std::to_wstring(fps) + L" FPS";
                const LRESULT index = SendMessageW(combo, CB_ADDSTRING, 0,
                    reinterpret_cast<LPARAM>(label.c_str()));
                SendMessageW(combo, CB_SETITEMDATA, static_cast<WPARAM>(index),
                    static_cast<LPARAM>(fps));
                if (fps == selectedFps) selectedIndex = static_cast<int>(index);
            }
            if (selectedFps != 0 &&
                std::find(fpsChoices.begin(), fpsChoices.end(), selectedFps) == fpsChoices.end()) {
                const std::wstring label = std::to_wstring(selectedFps) + L" FPS";
                const LRESULT index = SendMessageW(combo, CB_ADDSTRING, 0,
                    reinterpret_cast<LPARAM>(label.c_str()));
                SendMessageW(combo, CB_SETITEMDATA, static_cast<WPARAM>(index),
                    static_cast<LPARAM>(selectedFps));
                selectedIndex = static_cast<int>(index);
            }
            SendMessageW(combo, CB_SETCURSEL, static_cast<WPARAM>(selectedIndex), 0);
            fpsComboBoxes_.push_back(combo);
            y += 58;
        }
        showFpsCheckbox_ = CreateSettingsControl(L"BUTTON", L"Показывать FPS на обоях",
            BS_AUTOCHECKBOX | WS_TABSTOP, kSettingsShowFps,
            left, y + 2, 220, 26);
        SendMessageW(showFpsCheckbox_, BM_SETCHECK,
            ReadShowFpsSetting() ? BST_CHECKED : BST_UNCHECKED, 0);
        fpsColorButton_ = CreateSettingsControl(L"BUTTON", L"Цвет счётчика…",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsFpsColor,
            left + 240, y, 150, 30);
        y += 42;
        CreateSettingsControl(L"BUTTON", L"Сохранить FPS мониторов",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsApply,
            left, y, 190, 32);

        // PAGE 2 — pony count, synchronized timer, snow and ground calibration.
        settingsBuildPage_ = 1;
        y = 66;
        CreateSettingsControl(L"STATIC", L"Пони и снег",
            SS_LEFT, 0, left, y, 620, 22);
        y += 32;
        snowCheckbox_ = CreateSettingsControl(L"BUTTON", L"Включить снег",
            BS_AUTOCHECKBOX | WS_TABSTOP, kSettingsSnow,
            left, y, 180, 26);
        SendMessageW(snowCheckbox_, BM_SETCHECK,
            ReadSnowEnabledSetting() ? BST_CHECKED : BST_UNCHECKED, 0);
        y += 42;
        CreateSettingsControl(L"STATIC", L"Количество пони на каждом мониторе:",
            SS_LEFT, 0, left, y + 4, 250, 24);
        ponyCountCombo_ = CreateSettingsControl(L"COMBOBOX", L"",
            CBS_DROPDOWNLIST | WS_VSCROLL | WS_TABSTOP,
            kSettingsPonyCount, left + 270, y, 245, 240);
        for (int count = 0; count <= 24; ++count) {
            const std::wstring label = count == 0
                ? L"Автоматически по ширине экрана"
                : std::to_wstring(count) + L" пони";
            const LRESULT index = SendMessageW(ponyCountCombo_, CB_ADDSTRING, 0,
                reinterpret_cast<LPARAM>(label.c_str()));
            SendMessageW(ponyCountCombo_, CB_SETITEMDATA,
                static_cast<WPARAM>(index), static_cast<LPARAM>(count));
        }
        const int configuredPonyCount = ReadSceneIntSetting(L"PonyCount", 0, 0, 24);
        SendMessageW(ponyCountCombo_, CB_SETCURSEL,
            static_cast<WPARAM>(configuredPonyCount), 0);
        y += 42;
        CreateSettingsControl(L"STATIC", L"Менять всех пони одновременно каждые:",
            SS_LEFT, 0, left, y + 4, 250, 24);
        ponyTimerCombo_ = CreateSettingsControl(L"COMBOBOX", L"",
            CBS_DROPDOWNLIST | WS_VSCROLL | WS_TABSTOP,
            kSettingsPonyTimer, left + 270, y, 190, 220);
        const std::array<int, 9> timerChoices{5, 15, 30, 45, 60, 90, 120, 300, 600};
        int selectedTimerIndex = 0;
        const int configuredTimer = ReadSceneIntSetting(L"PonySwitchSeconds", 300, 5, 3600);
        for (size_t i = 0; i < timerChoices.size(); ++i) {
            const int seconds = timerChoices[i];
            const std::wstring label = seconds < 60
                ? std::to_wstring(seconds) + L" сек."
                : std::to_wstring(seconds / 60) + L" мин.";
            const LRESULT index = SendMessageW(ponyTimerCombo_, CB_ADDSTRING, 0,
                reinterpret_cast<LPARAM>(label.c_str()));
            SendMessageW(ponyTimerCombo_, CB_SETITEMDATA,
                static_cast<WPARAM>(index), static_cast<LPARAM>(seconds));
            if (seconds == configuredTimer) selectedTimerIndex = static_cast<int>(index);
        }
        if (std::find(timerChoices.begin(), timerChoices.end(), configuredTimer) ==
            timerChoices.end()) {
            const std::wstring label = std::to_wstring(configuredTimer) + L" сек.";
            const LRESULT index = SendMessageW(ponyTimerCombo_, CB_ADDSTRING, 0,
                reinterpret_cast<LPARAM>(label.c_str()));
            SendMessageW(ponyTimerCombo_, CB_SETITEMDATA,
                static_cast<WPARAM>(index), static_cast<LPARAM>(configuredTimer));
            selectedTimerIndex = static_cast<int>(index);
        }
        SendMessageW(ponyTimerCombo_, CB_SETCURSEL,
            static_cast<WPARAM>(selectedTimerIndex), 0);
        y += 36;
        CreateSettingsControl(L"STATIC",
            L"Все выбранные персонажи обновляются вместе на границе одного общего таймера.",
            SS_LEFT, 0, left, y, 660, 24);
        y += 38;
        CreateSettingsControl(L"STATIC", L"Размер пони:",
            SS_LEFT, 0, left, y + 4, 160, 24);
        scenePonyValue_ = CreateSettingsControl(L"STATIC", L"100%",
            SS_LEFT, 0, left + 165, y + 4, 60, 24);
        CreateSettingsControl(L"BUTTON", L"−5%", BS_PUSHBUTTON,
            kSettingsPonyDown, left + 240, y, 70, 30);
        CreateSettingsControl(L"BUTTON", L"+5%", BS_PUSHBUTTON,
            kSettingsPonyUp, left + 316, y, 70, 30);
        y += 42;
        calibrationLineCheckbox_ = CreateSettingsControl(
            L"BUTTON", L"Показывать линию калибровки",
            BS_AUTOCHECKBOX | WS_TABSTOP, kSettingsCalibrationLine,
            left, y, 280, 26);
        SendMessageW(calibrationLineCheckbox_, BM_SETCHECK,
            ReadCalibrationLineEnabledSetting() ? BST_CHECKED : BST_UNCHECKED, 0);
        y += 38;
        CreateSettingsControl(L"STATIC", L"Положение линии земли:",
            SS_LEFT, 0, left, y + 4, 180, 24);
        sceneLineValue_ = CreateSettingsControl(L"STATIC", L"0 px",
            SS_LEFT, 0, left + 185, y + 4, 70, 24);
        CreateSettingsControl(L"BUTTON", L"Выше 1 px", BS_PUSHBUTTON,
            kSettingsLineUp, left + 270, y, 95, 30);
        CreateSettingsControl(L"BUTTON", L"Ниже 1 px", BS_PUSHBUTTON,
            kSettingsLineDown, left + 372, y, 95, 30);
        CreateSettingsControl(L"BUTTON", L"Сбросить вид", BS_PUSHBUTTON,
            kSettingsSceneReset, left + 474, y, 115, 30);

        // PAGE 3 — background library, folder scanning and separate Y scaling.
        settingsBuildPage_ = 2;
        y = 66;
        CreateSettingsControl(L"STATIC", L"Выбери встроенный фон или изображение из папки Backgrounds:",
            SS_LEFT, 0, left, y, 660, 24);
        y += 30;
        backgroundCombo_ = CreateSettingsControl(L"COMBOBOX", L"",
            CBS_DROPDOWNLIST | WS_VSCROLL | WS_TABSTOP,
            kSettingsBackgroundCombo, left, y, 420, 260);
        CreateSettingsControl(L"BUTTON", L"Обновить список",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsBackgroundRefresh,
            left + 432, y, 135, 30);
        y += 44;
        RefreshBackgroundCombo();
        CreateSettingsControl(L"BUTTON", L"Выбрать файл…",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsBackground,
            left, y, 135, 32);
        CreateSettingsControl(L"BUTTON", L"Открыть папку фонов",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsOpenBackgrounds,
            left + 148, y, 170, 32);
        y += 48;
        CreateSettingsControl(L"STATIC", L"Общий масштаб фона:",
            SS_LEFT, 0, left, y + 4, 170, 24);
        sceneBackgroundValue_ = CreateSettingsControl(L"STATIC", L"100%",
            SS_LEFT, 0, left + 175, y + 4, 60, 24);
        CreateSettingsControl(L"BUTTON", L"−5%", BS_PUSHBUTTON,
            kSettingsBgDown, left + 245, y, 70, 30);
        CreateSettingsControl(L"BUTTON", L"+5%", BS_PUSHBUTTON,
            kSettingsBgUp, left + 321, y, 70, 30);
        y += 42;
        CreateSettingsControl(L"STATIC", L"Вертикальная высота фона:",
            SS_LEFT, 0, left, y + 4, 210, 24);
        sceneBackgroundHeightValue_ = CreateSettingsControl(L"STATIC", L"100%",
            SS_LEFT, 0, left + 215, y + 4, 60, 24);
        CreateSettingsControl(L"BUTTON", L"−5%", BS_PUSHBUTTON,
            kSettingsBackgroundHeightDown, left + 285, y, 70, 30);
        CreateSettingsControl(L"BUTTON", L"+5%", BS_PUSHBUTTON,
            kSettingsBackgroundHeightUp, left + 361, y, 70, 30);
        y += 42;
        CreateSettingsControl(L"STATIC",
            L"Линия земли автоматически следует за изменённой высотой изображения.",
            SS_LEFT, 0, left, y, 660, 24);
        y += 34;
        copyBackgroundProfileButton_ = CreateSettingsControl(L"BUTTON",
            L"Скопировать настройки этого фона",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsCopyBackgroundProfile,
            left, y, 260, 32);

        // PAGE 4 — user folders live in the directory containing the EXE.
        settingsBuildPage_ = 3;
        y = 66;
        CreateSettingsControl(L"STATIC",
            L"Пользовательские файлы находятся рядом с PonyChaosDesktop.exe:",
            SS_LEFT, 0, left, y, 660, 24);
        y += 34;
        CreateSettingsControl(L"STATIC", L"Ponies\\   — собственные GIF-анимации",
            SS_LEFT, 0, left + 8, y, 620, 24);
        y += 28;
        CreateSettingsControl(L"STATIC", L"Backgrounds\\   — пользовательские фоны",
            SS_LEFT, 0, left + 8, y, 620, 24);
        y += 28;
        CreateSettingsControl(L"STATIC", L"settings.ini   — настройки приложения",
            SS_LEFT, 0, left + 8, y, 620, 24);
        y += 44;
        CreateSettingsControl(L"BUTTON", L"Добавить GIF-пони…",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsAddPonies,
            left, y, 170, 32);
        CreateSettingsControl(L"BUTTON", L"Открыть библиотеку (165)",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsOpenLibrary,
            left + 182, y, 190, 32);
        y += 46;
        CreateSettingsControl(L"BUTTON", L"Папка пользовательских пони",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsOpenPonies,
            left, y, 210, 32);
        CreateSettingsControl(L"BUTTON", L"Открыть корневую папку",
            BS_PUSHBUTTON | WS_TABSTOP, kSettingsOpenData,
            left + 222, y, 200, 32);

        settingsBuildPage_ = -1;
        UpdateSceneSettingsLabels();
        ShowSettingsPage(0);
        SetWindowPos(settingsHwnd_, nullptr, 0, 0, 760, 590,
            SWP_NOMOVE | SWP_NOZORDER);
    }

    void OpenSettings() {
        if (settingsHwnd_ && IsWindow(settingsHwnd_)) {
            ShowWindow(settingsHwnd_, SW_SHOWNORMAL);
            SetForegroundWindow(settingsHwnd_);
            return;
        }
        settingsCreating_ = true;
        settingsHwnd_ = CreateWindowExW(WS_EX_APPWINDOW, kClassName,
            L"Pony Chaos Desktop — Настройки",
            WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_CLIPCHILDREN,
            CW_USEDEFAULT, CW_USEDEFAULT, 760, 590,
            hwnd_, nullptr, instance_, this);
        settingsCreating_ = false;
        if (settingsHwnd_) {
            ShowWindow(settingsHwnd_, SW_SHOWNORMAL);
            UpdateWindow(settingsHwnd_);
        }
    }

    void ApplyMonitorSettings() {
        std::vector<std::pair<std::wstring, UINT>> pending;
        for (size_t i = 0; i < displayMonitors_.size() && i < fpsComboBoxes_.size(); ++i) {
            const HWND combo = fpsComboBoxes_[i];
            const LRESULT selected = SendMessageW(combo, CB_GETCURSEL, 0, 0);
            UINT fps = 0;
            if (selected != CB_ERR) {
                fps = static_cast<UINT>(SendMessageW(combo, CB_GETITEMDATA,
                    static_cast<WPARAM>(selected), 0));
            } else {
                wchar_t text[64]{};
                GetWindowTextW(combo, text, static_cast<int>(std::size(text)));
                wchar_t* end = nullptr;
                const unsigned long entered = std::wcstoul(text, &end, 10);
                if (end == text || (end && *end != L'\0') ||
                    entered < 15UL || entered > 240UL) {
                    MessageBoxW(settingsHwnd_,
                        L"Для ручного лимита введи число от 15 до 240 FPS или выбери «Авто».",
                        kAppName, MB_OK | MB_ICONWARNING);
                    return;
                }
                fps = static_cast<UINT>(entered);
            }
            pending.emplace_back(displayMonitors_[i].deviceName, fps);
        }
        for (const auto& entry : pending) {
            WriteDisplayFpsSetting(entry.first, entry.second);
        }
        AttachToDesktop();
        MessageBoxW(settingsHwnd_,
            L"Ограничения FPS сохранены отдельно для каждого монитора.",
            kAppName, MB_OK | MB_ICONINFORMATION);
    }

    void ChooseCustomBackground() {
        const auto folder = UserBackgroundDirectoryPath();
        if (folder.empty()) {
            MessageBoxW(settingsHwnd_, L"Не удалось открыть папку пользовательских фонов.",
                kAppName, MB_OK | MB_ICONERROR);
            return;
        }
        std::vector<wchar_t> filename(32768, L'\0');
        const wchar_t filter[] =
            L"Изображения (*.png;*.jpg;*.jpeg;*.jfif;*.bmp;*.webp;*.gif)\0"
            L"*.png;*.jpg;*.jpeg;*.jfif;*.bmp;*.webp;*.gif\0"
            L"Все файлы (*.*)\0*.*\0\0";
        OPENFILENAMEW dialog{};
        dialog.lStructSize = sizeof(dialog);
        dialog.hwndOwner = settingsHwnd_;
        dialog.lpstrFilter = filter;
        dialog.lpstrFile = filename.data();
        dialog.nMaxFile = static_cast<DWORD>(filename.size());
        dialog.lpstrInitialDir = folder.c_str();
        dialog.lpstrTitle = L"Выбери фоновое изображение";
        dialog.Flags = OFN_FILEMUSTEXIST | OFN_PATHMUSTEXIST | OFN_NOCHANGEDIR;
        if (!GetOpenFileNameW(&dialog)) return;

        const std::filesystem::path source(filename.data());
        const auto destination = folder / source.filename();
        std::error_code ec;
        if (source.lexically_normal() != destination.lexically_normal()) {
            std::filesystem::copy_file(source, destination,
                std::filesystem::copy_options::overwrite_existing, ec);
        }
        if (ec) {
            MessageBoxW(settingsHwnd_, L"Не удалось скопировать выбранное изображение.",
                kAppName, MB_OK | MB_ICONERROR);
            return;
        }
        const auto settings = SettingsFilePath();
        if (settings.empty()) return;
        WritePrivateProfileStringW(L"Background", L"Path",
            destination.c_str(), settings.c_str());
        RefreshBackgroundCombo();
        AttachToDesktop();
        MessageBoxW(settingsHwnd_,
            L"Фон скопирован в папку Backgrounds рядом с программой и применён.",
            kAppName, MB_OK | MB_ICONINFORMATION);
    }

    void ImportPonyGifs() {
        std::vector<wchar_t> buffer(65536, L'\0');
        const wchar_t filter[] = L"GIF-анимации (*.gif)\0*.gif\0Все файлы (*.*)\0*.*\0\0";
        OPENFILENAMEW dialog{};
        dialog.lStructSize = sizeof(dialog);
        dialog.hwndOwner = settingsHwnd_;
        dialog.lpstrFilter = filter;
        dialog.lpstrFile = buffer.data();
        dialog.nMaxFile = static_cast<DWORD>(buffer.size());
        dialog.lpstrTitle = L"Добавить одну или несколько GIF-анимаций пони";
        const auto libraryDirectory = PonyLibraryDirectoryPath();
        const auto userDirectory = UserPonyDirectoryPath();
        const auto initialDirectory = std::filesystem::exists(libraryDirectory)
            ? libraryDirectory : userDirectory;
        dialog.lpstrInitialDir = initialDirectory.c_str();
        dialog.Flags = OFN_FILEMUSTEXIST | OFN_PATHMUSTEXIST |
            OFN_ALLOWMULTISELECT | OFN_EXPLORER | OFN_NOCHANGEDIR;
        if (!GetOpenFileNameW(&dialog)) return;

        std::vector<std::filesystem::path> sources;
        const std::wstring first(buffer.data());
        const wchar_t* cursor = buffer.data() + first.size() + 1;
        if (*cursor == L'\0') {
            sources.emplace_back(first);
        } else {
            const std::filesystem::path folder(first);
            while (*cursor != L'\0') {
                const std::wstring filename(cursor);
                sources.push_back(folder / filename);
                cursor += filename.size() + 1;
            }
        }

        if (sources.size() > 24U) {
            MessageBoxW(settingsHwnd_,
                L"За один раз выбери не более 24 GIF. Встроенная библиотека содержит все 165 пони; можно импортировать нужные наборы постепенно.",
                kAppName, MB_OK | MB_ICONINFORMATION);
            return;
        }

        const auto folder = UserPonyDirectoryPath();
        if (folder.empty()) {
            MessageBoxW(settingsHwnd_, L"Не удалось создать папку пользовательских пони.",
                kAppName, MB_OK | MB_ICONERROR);
            return;
        }
        size_t copied = 0;
        for (const auto& source : sources) {
            if (source.extension() != L".gif" && source.extension() != L".GIF") continue;
            std::error_code ec;
            const auto destination = folder / source.filename();
            std::filesystem::copy_file(source, destination,
                std::filesystem::copy_options::overwrite_existing, ec);
            if (!ec) ++copied;
        }
        if (copied > 0) AttachToDesktop();
        const std::wstring message = L"Добавлено GIF-файлов: " + std::to_wstring(copied) +
            L". Файлы сохранены в " + UserPonyDirectoryPath().wstring() + L".";
        MessageBoxW(settingsHwnd_, message.c_str(), kAppName, MB_OK | MB_ICONINFORMATION);
    }

    void OpenUserDataFolder() {
        const auto folder = UserDataDirectoryPath();
        if (folder.empty()) return;
        ShellExecuteW(settingsHwnd_, L"open", folder.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
    }

    void OpenFolder(const std::filesystem::path& folder) {
        if (folder.empty()) return;
        std::error_code ec;
        std::filesystem::create_directories(folder, ec);
        ShellExecuteW(settingsHwnd_, L"open", folder.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
    }

    void OpenUserPonyFolder() { OpenFolder(UserPonyDirectoryPath()); }
    void OpenUserBackgroundFolder() { OpenFolder(UserBackgroundDirectoryPath()); }
    void OpenPonyLibraryFolder() {
        const auto folder = PonyLibraryDirectoryPath();
        if (!std::filesystem::exists(folder)) {
            MessageBoxW(settingsHwnd_, L"Встроенная библиотека пони не найдена в папке программы.",
                kAppName, MB_OK | MB_ICONWARNING);
            return;
        }
        ShellExecuteW(settingsHwnd_, L"open", folder.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
    }

    std::vector<std::filesystem::path> EnumerateBackgrounds() {
        std::vector<std::filesystem::path> result;
        const std::array<std::filesystem::path, 2> directories{
            BackgroundAssetDirectoryPath(), UserBackgroundDirectoryPath()
        };
        for (const auto& directory : directories) {
            std::error_code ec;
            if (!std::filesystem::is_directory(directory, ec)) continue;
            for (std::filesystem::directory_iterator it(directory, ec), end;
                 !ec && it != end; it.increment(ec)) {
                if (!it->is_regular_file(ec) || !IsSupportedBackgroundFile(it->path())) continue;
                const auto candidate = it->path().lexically_normal();
                if (std::find(result.begin(), result.end(), candidate) == result.end()) {
                    result.push_back(candidate);
                }
            }
        }
        std::sort(result.begin(), result.end(),
            [](const auto& a, const auto& b) {
                return a.filename().wstring() < b.filename().wstring();
            });
        return result;
    }

    void RefreshBackgroundCombo() {
        if (!backgroundCombo_ || !IsWindow(backgroundCombo_)) return;
        const auto selectedPath = SelectedPanoramaAssetPath().lexically_normal();
        backgroundChoices_ = EnumerateBackgrounds();
        SendMessageW(backgroundCombo_, CB_RESETCONTENT, 0, 0);
        int selectedIndex = -1;
        for (size_t i = 0; i < backgroundChoices_.size(); ++i) {
            const auto& path = backgroundChoices_[i];
            const std::wstring filename = path.filename().wstring();
            std::wstring label = filename;
            if (filename == L"winter_pixel_art_seamless_no_sky_stars.jpg" ||
                filename == L"winter_pixel_art_seamless_no_sky_stars.png") {
                label = L"Зимний пиксельный пейзаж";
            } else if (filename == L"winter_forest_panorama.jfif") {
                label = L"Зимний лес — панорама";
            } else if (filename == L"panorama.png") {
                label = L"Старая мобильная панорама";
            }
            const LRESULT index = SendMessageW(backgroundCombo_, CB_ADDSTRING, 0,
                reinterpret_cast<LPARAM>(label.c_str()));
            if (index != CB_ERR && index != CB_ERRSPACE) {
                SendMessageW(backgroundCombo_, CB_SETITEMDATA,
                    static_cast<WPARAM>(index), static_cast<LPARAM>(i));
            }
            auto lhs = path.lexically_normal().wstring();
            auto rhs = selectedPath.wstring();
            std::transform(lhs.begin(), lhs.end(), lhs.begin(),
                [](wchar_t ch) { return static_cast<wchar_t>(std::towlower(ch)); });
            std::transform(rhs.begin(), rhs.end(), rhs.begin(),
                [](wchar_t ch) { return static_cast<wchar_t>(std::towlower(ch)); });
            if (lhs == rhs) selectedIndex = static_cast<int>(index);
        }
        if (selectedIndex < 0 && !backgroundChoices_.empty()) selectedIndex = 0;
        if (selectedIndex >= 0) {
            SendMessageW(backgroundCombo_, CB_SETCURSEL,
                static_cast<WPARAM>(selectedIndex), 0);
        }
    }

    void ApplySelectedBackground() {
        if (!backgroundCombo_) return;
        const LRESULT selected = SendMessageW(backgroundCombo_, CB_GETCURSEL, 0, 0);
        if (selected == CB_ERR || selected < 0 ||
            static_cast<size_t>(selected) >= backgroundChoices_.size()) return;
        const auto settings = SettingsFilePath();
        if (settings.empty()) return;
        const auto& selectedPath = backgroundChoices_[static_cast<size_t>(selected)];
        WritePrivateProfileStringW(L"Background", L"Path",
            selectedPath.c_str(), settings.c_str());
        WritePrivateProfileStringW(L"Background", L"WinterDefaultApplied",
            L"1", settings.c_str());
        UpdateSceneSettingsLabels();
        if (copyBackgroundProfileButton_) {
            SetWindowTextW(copyBackgroundProfileButton_, L"Скопировать настройки этого фона");
        }
        AttachToDesktop();
    }

    void CopyBackgroundProfile() {
        const auto background = SelectedPanoramaAssetPath();
        const std::wstring section = BackgroundProfileSection(background);
        std::wostringstream out;
        out << L"; Pony Chaos Desktop 0.1.20 background calibration\n";
        out << L"; Background file: " << background.filename().wstring() << L"\n";
        out << L"[" << section << L"]\n";
        out << std::fixed << std::setprecision(3);
        out << L"BackgroundScale="
            << ReadSceneFloatSetting(L"BackgroundScale", 1.0f, 0.5f, 3.0f) << L"\n";
        out << L"BackgroundHeight="
            << ReadSceneFloatSetting(L"BackgroundHeight", 1.0f, 0.5f, 2.0f) << L"\n";
        out << L"GroundOffset="
            << ReadSceneFloatSetting(L"GroundOffset", 0.0f, -682.0f, 682.0f) << L"\n";
        out << L"\n[Scene]\n";
        out << L"PonyScale="
            << ReadSceneFloatSetting(L"PonyScale", 1.0f, 0.35f, 3.0f) << L"\n";
        out << L"PonyCount=" << ReadSceneIntSetting(L"PonyCount", 0, 0, 24) << L"\n";
        out << L"PonySwitchSeconds="
            << ReadSceneIntSetting(L"PonySwitchSeconds", 300, 5, 3600) << L"\n";
        out << L"SnowEnabled=" << (ReadSnowEnabledSetting() ? 1 : 0) << L"\n";
        out << L"CalibrationLine="
            << (ReadCalibrationLineEnabledSetting() ? 1 : 0) << L"\n";

        const bool copied = CopyUnicodeText(settingsHwnd_, out.str());
        if (copyBackgroundProfileButton_) {
            SetWindowTextW(copyBackgroundProfileButton_,
                copied ? L"Профиль скопирован" : L"Не удалось скопировать");
        }
    }

    void UpdateSceneSettingsLabels() {
        if (sceneBackgroundValue_) {
            const int value = static_cast<int>(std::lround(
                ReadSceneFloatSetting(L"BackgroundScale", 1.0f, 0.5f, 3.0f) * 100.0f));
            SetWindowTextW(sceneBackgroundValue_, (std::to_wstring(value) + L"%").c_str());
        }
        if (scenePonyValue_) {
            const int value = static_cast<int>(std::lround(
                ReadSceneFloatSetting(L"PonyScale", 1.0f, 0.35f, 3.0f) * 100.0f));
            SetWindowTextW(scenePonyValue_, (std::to_wstring(value) + L"%").c_str());
        }
        if (sceneBackgroundHeightValue_) {
            const int value = static_cast<int>(std::lround(
                ReadSceneFloatSetting(L"BackgroundHeight", 1.0f, 0.5f, 2.0f) * 100.0f));
            SetWindowTextW(sceneBackgroundHeightValue_,
                (std::to_wstring(value) + L"%").c_str());
        }
        if (sceneLineValue_) {
            const int value = static_cast<int>(std::lround(
                ReadSceneFloatSetting(L"GroundOffset", 0.0f, -682.0f, 682.0f)));
            SetWindowTextW(sceneLineValue_,
                (std::to_wstring(value) + L" px").c_str());
        }
    }

    void AdjustSceneSetting(const wchar_t* key, float delta,
                            float fallback, float minimum, float maximum) {
        const float current = ReadSceneFloatSetting(key, fallback, minimum, maximum);
        WriteSceneFloatSetting(key, std::clamp(current + delta, minimum, maximum));
        UpdateSceneSettingsLabels();
        AttachToDesktop();
    }

    void ResetSceneSettings() {
        WriteSceneFloatSetting(L"BackgroundScale", 1.0f);
        WriteSceneFloatSetting(L"BackgroundHeight", 1.0f);
        WriteSceneFloatSetting(L"PonyScale", 1.0f);
        WriteSceneFloatSetting(L"GroundOffset", 0.0f);
        UpdateSceneSettingsLabels();
        AttachToDesktop();
    }

    void ChooseFpsColor() {
        static COLORREF customColors[16]{};
        CHOOSECOLORW dialog{};
        dialog.lStructSize = sizeof(dialog);
        dialog.hwndOwner = settingsHwnd_;
        dialog.rgbResult = ReadFpsColorSetting();
        dialog.lpCustColors = customColors;
        dialog.Flags = CC_FULLOPEN | CC_RGBINIT;
        if (!ChooseColorW(&dialog)) return;
        WriteFpsColorSetting(dialog.rgbResult);
        AttachToDesktop();
        if (fpsColorButton_) SetWindowTextW(fpsColorButton_, L"Цвет счётчика изменён");
    }

    void SaveShowFpsPreference() {
        const bool enabled = showFpsCheckbox_ &&
            SendMessageW(showFpsCheckbox_, BM_GETCHECK, 0, 0) == BST_CHECKED;
        WriteShowFpsSetting(enabled);
        AttachToDesktop();
    }

    void SaveSnowPreference() {
        const bool enabled = snowCheckbox_ &&
            SendMessageW(snowCheckbox_, BM_GETCHECK, 0, 0) == BST_CHECKED;
        WriteSnowEnabledSetting(enabled);
        AttachToDesktop();
    }

    void SaveCalibrationLinePreference() {
        const bool enabled = calibrationLineCheckbox_ &&
            SendMessageW(calibrationLineCheckbox_, BM_GETCHECK, 0, 0) == BST_CHECKED;
        WriteCalibrationLineEnabledSetting(enabled);
        AttachToDesktop();
    }

    void SavePonyCountPreference() {
        if (!ponyCountCombo_) return;
        const LRESULT selected = SendMessageW(ponyCountCombo_, CB_GETCURSEL, 0, 0);
        if (selected == CB_ERR) return;
        const int count = static_cast<int>(SendMessageW(
            ponyCountCombo_, CB_GETITEMDATA, static_cast<WPARAM>(selected), 0));
        WriteSceneIntSetting(L"PonyCount", std::clamp(count, 0, 24));
        AttachToDesktop();
    }

    void SavePonyTimerPreference() {
        if (!ponyTimerCombo_) return;
        const LRESULT selected = SendMessageW(ponyTimerCombo_, CB_GETCURSEL, 0, 0);
        if (selected == CB_ERR) return;
        const int seconds = static_cast<int>(SendMessageW(
            ponyTimerCombo_, CB_GETITEMDATA, static_cast<WPARAM>(selected), 0));
        WriteSceneIntSetting(L"PonySwitchSeconds", std::clamp(seconds, 5, 3600));
        AttachToDesktop();
    }

    LRESULT HandleSettings(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
        if (settingsCreating_ && !settingsHwnd_) settingsHwnd_ = hwnd;
        switch (msg) {
        case WM_CREATE:
            CreateSettingsControls();
            return 0;
        case WM_COMMAND:
            switch (LOWORD(wp)) {
            case kSettingsPageDisplay:
                ShowSettingsPage(0);
                return 0;
            case kSettingsPagePonies:
                ShowSettingsPage(1);
                return 0;
            case kSettingsPageBackgrounds:
                ShowSettingsPage(2);
                return 0;
            case kSettingsPageFolders:
                ShowSettingsPage(3);
                return 0;
            case kSettingsBackgroundCombo:
                if (HIWORD(wp) == CBN_DROPDOWN) RefreshBackgroundCombo();
                else if (HIWORD(wp) == CBN_SELCHANGE) ApplySelectedBackground();
                return 0;
            case kSettingsBackgroundRefresh:
                RefreshBackgroundCombo();
                return 0;
            case kSettingsCopyBackgroundProfile:
                CopyBackgroundProfile();
                return 0;
            case kSettingsApply:
                ApplyMonitorSettings();
                return 0;
            case kSettingsShowFps:
                SaveShowFpsPreference();
                return 0;
            case kSettingsSnow:
                SaveSnowPreference();
                return 0;
            case kSettingsCalibrationLine:
                SaveCalibrationLinePreference();
                return 0;
            case kSettingsPonyCount:
                if (HIWORD(wp) == CBN_SELCHANGE) SavePonyCountPreference();
                return 0;
            case kSettingsPonyTimer:
                if (HIWORD(wp) == CBN_SELCHANGE) SavePonyTimerPreference();
                return 0;
            case kSettingsBackground:
                ChooseCustomBackground();
                return 0;
            case kSettingsAddPonies:
                ImportPonyGifs();
                return 0;
            case kSettingsOpenData:
                OpenUserDataFolder();
                return 0;
            case kSettingsOpenPonies:
                OpenUserPonyFolder();
                return 0;
            case kSettingsOpenBackgrounds:
                OpenUserBackgroundFolder();
                return 0;
            case kSettingsOpenLibrary:
                OpenPonyLibraryFolder();
                return 0;
            case kSettingsFpsColor:
                ChooseFpsColor();
                return 0;
            case kSettingsBgDown:
                AdjustSceneSetting(L"BackgroundScale", -0.05f, 1.0f, 0.5f, 3.0f);
                return 0;
            case kSettingsBgUp:
                AdjustSceneSetting(L"BackgroundScale", 0.05f, 1.0f, 0.5f, 3.0f);
                return 0;
            case kSettingsBackgroundHeightDown:
                AdjustSceneSetting(L"BackgroundHeight", -0.05f, 1.0f, 0.5f, 2.0f);
                return 0;
            case kSettingsBackgroundHeightUp:
                AdjustSceneSetting(L"BackgroundHeight", 0.05f, 1.0f, 0.5f, 2.0f);
                return 0;
            case kSettingsPonyDown:
                AdjustSceneSetting(L"PonyScale", -0.05f, 1.0f, 0.35f, 3.0f);
                return 0;
            case kSettingsPonyUp:
                AdjustSceneSetting(L"PonyScale", 0.05f, 1.0f, 0.35f, 3.0f);
                return 0;
            case kSettingsLineUp:
                AdjustSceneSetting(L"GroundOffset", -1.0f, 0.0f, -682.0f, 682.0f);
                return 0;
            case kSettingsLineDown:
                AdjustSceneSetting(L"GroundOffset", 1.0f, 0.0f, -682.0f, 682.0f);
                return 0;
            case kSettingsSceneReset:
                ResetSceneSettings();
                return 0;
            case kSettingsClose:
                DestroyWindow(settingsHwnd_);
                return 0;
            default:
                break;
            }
            break;
        case WM_CLOSE:
            DestroyWindow(settingsHwnd_);
            return 0;
        case WM_DESTROY:
            if (settingsHwnd_ == hwnd) settingsHwnd_ = nullptr;
            fpsComboBoxes_.clear();
            showFpsCheckbox_ = nullptr;
            fpsColorButton_ = nullptr;
            sceneBackgroundValue_ = nullptr;
            sceneBackgroundHeightValue_ = nullptr;
            scenePonyValue_ = nullptr;
            sceneLineValue_ = nullptr;
            backgroundCombo_ = nullptr;
            copyBackgroundProfileButton_ = nullptr;
            backgroundChoices_.clear();
            settingsPageWindows_.fill(nullptr);
            settingsPageButtons_.fill(nullptr);
            settingsBuildPage_ = -1;
            snowCheckbox_ = nullptr;
            ponyCountCombo_ = nullptr;
            ponyTimerCombo_ = nullptr;
            calibrationLineCheckbox_ = nullptr;
            return 0;
        default:
            break;
        }
        return DefWindowProcW(settingsHwnd_, msg, wp, lp);
    }

    void TrayMenu(LPARAM event) {
        if (event != WM_RBUTTONUP && event != WM_CONTEXTMENU && event != WM_LBUTTONUP) return;
        POINT p{};
        GetCursorPos(&p);
        HMENU menu = CreatePopupMenu();
        if (!menu) return;
        AppendMenuW(menu, MF_STRING, kPauseCommand,
            userPaused_ ? L"Продолжить анимацию" : L"Приостановить анимацию");
        AppendMenuW(menu, MF_STRING | (StartupEnabled() ? MF_CHECKED : MF_UNCHECKED),
            kStartupCommand, L"Запускать вместе с Windows");
        AppendMenuW(menu, MF_STRING, kSettingsCommand, L"Настройки");
        AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
        AppendMenuW(menu, MF_STRING, kExitCommand, L"Выход");
        SetForegroundWindow(hwnd_);
        const UINT selected = TrackPopupMenu(menu,
            TPM_RETURNCMD | TPM_RIGHTBUTTON | TPM_NONOTIFY, p.x, p.y, 0, hwnd_, nullptr);
        DestroyMenu(menu);

        if (selected == kPauseCommand) {
            userPaused_ = !userPaused_;
            UpdatePause();
        } else if (selected == kStartupCommand) {
            SetStartup(!StartupEnabled());
        } else if (selected == kSettingsCommand) {
            OpenSettings();
        } else if (selected == kExitCommand) {
            DestroyWindow(hwnd_);
        }
    }

    HINSTANCE instance_ = nullptr;
    HWND hwnd_ = nullptr;
    HWND settingsHwnd_ = nullptr;
    bool settingsCreating_ = false;
    std::vector<MonitorDescriptor> displayMonitors_;
    std::vector<HWND> fpsComboBoxes_;
    bool preview_ = false;
    bool debug_ = false;
    bool draggingDebugLine_ = false;
    bool debugControlsCreated_ = false;
    HWND debugYEdit_ = nullptr;
    HWND debugScaleEdit_ = nullptr;
    HWND debugBackgroundEdit_ = nullptr;
    HWND debugCopyButton_ = nullptr;
    HWND showFpsCheckbox_ = nullptr;
    HWND fpsColorButton_ = nullptr;
    HWND sceneBackgroundValue_ = nullptr;
    HWND sceneBackgroundHeightValue_ = nullptr;
    HWND scenePonyValue_ = nullptr;
    HWND sceneLineValue_ = nullptr;
    HWND backgroundCombo_ = nullptr;
    HWND copyBackgroundProfileButton_ = nullptr;
    std::vector<std::filesystem::path> backgroundChoices_;
    std::array<HWND, 4> settingsPageButtons_{};
    std::array<HWND, 4> settingsPageWindows_{};
    int settingsBuildPage_ = -1;
    int settingsCurrentPage_ = 0;
    HWND snowCheckbox_ = nullptr;
    HWND ponyCountCombo_ = nullptr;
    HWND ponyTimerCombo_ = nullptr;
    HWND calibrationLineCheckbox_ = nullptr;
    bool userPaused_ = false;
    bool systemPaused_ = false;
    bool paused_ = false;
    bool trayAdded_ = false;
    bool comInitialized_ = false;
    ULONGLONG startTime_ = GetTickCount64();
    NOTIFYICONDATAW tray_{};
    Renderer previewRenderer_;
    FpsMeter previewFpsMeter_;
    std::vector<std::unique_ptr<Surface>> surfaces_;
};
}

int WINAPI wWinMain(HINSTANCE instance,HINSTANCE,PWSTR commandLine,int) {
    SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    const bool debug=commandLine &&
        (wcsstr(commandLine,L"--debug") || wcsstr(commandLine,L"/debug"));
    const bool preview=debug || (commandLine &&
        (wcsstr(commandLine,L"--preview") || wcsstr(commandLine,L"/preview")));
    App app(preview, debug);
    return app.Run(instance);
}
