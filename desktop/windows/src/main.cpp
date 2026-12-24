#define UNICODE
#define _UNICODE
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX

#include <windows.h>
#include "monitor_layout.h"
#include "scene_motion.h"
#include <shellapi.h>
#include <shlwapi.h>
#include <d2d1.h>
#include <d2d1helper.h>
#include <dwrite.h>
#include <wincodec.h>
#include <wrl/client.h>
#include <propvarutil.h>

#include <algorithm>
#include <array>
#include <cmath>
#include <filesystem>
#include <memory>
#include <string>
#include <vector>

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
constexpr wchar_t kAppName[] = L"Pony Chaos Desktop";
constexpr wchar_t kRunValue[] = L"PonyChaosDesktop";
constexpr UINT_PTR kTimer = 1;
constexpr UINT_PTR kManagerTimer = 2;
constexpr UINT kTrayMessage = WM_APP + 17;
constexpr UINT kPauseCommand = 1001;
constexpr UINT kStartupCommand = 1002;
constexpr UINT kExitCommand = 1003;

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

std::filesystem::path AssetDirectoryPath() {
    return std::filesystem::path(ExePath()).parent_path() / L"assets";
}

std::filesystem::path PanoramaAssetPath() {
    return AssetDirectoryPath() / L"panorama.png";
}

void LogDesktopDiagnostic(const std::wstring& message) {
    OutputDebugStringW((message + L"\\r\\n").c_str());
    wchar_t tempPath[MAX_PATH]{};
    const DWORD length = GetTempPathW(MAX_PATH, tempPath);
    if (!length || length >= MAX_PATH) return;

    const std::filesystem::path logPath =
        std::filesystem::path(tempPath) / L"PonyChaosDesktop.log";
    HANDLE file = CreateFileW(logPath.c_str(), FILE_APPEND_DATA,
        FILE_SHARE_READ | FILE_SHARE_WRITE, nullptr, OPEN_ALWAYS,
        FILE_ATTRIBUTE_NORMAL, nullptr);
    if (file == INVALID_HANDLE_VALUE) return;

    const std::wstring line = message + L"\\r\\n";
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
        UINT durationMs = 0;
        std::vector<Frame> frames;
    };

public:
    HRESULT Initialize(HWND hwnd, const std::filesystem::path& assetDirectory,
                       const std::filesystem::path& panoramaPath) {
        HRESULT hr = D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED,
                                       factory_.GetAddressOf());
        if (FAILED(hr)) return hr;

        hr = CoCreateInstance(CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER,
                              IID_PPV_ARGS(wic_.GetAddressOf()));
        if (FAILED(hr)) return hr;

        DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory),
                            reinterpret_cast<IUnknown**>(write_.GetAddressOf()));
        if (write_) {
            write_->CreateTextFormat(L"Segoe UI", nullptr, DWRITE_FONT_WEIGHT_SEMI_BOLD,
                DWRITE_FONT_STYLE_NORMAL, DWRITE_FONT_STRETCH_NORMAL, 20.0f, L"ru-RU",
                titleFormat_.GetAddressOf());
            write_->CreateTextFormat(L"Segoe UI", nullptr, DWRITE_FONT_WEIGHT_NORMAL,
                DWRITE_FONT_STYLE_NORMAL, DWRITE_FONT_STRETCH_NORMAL, 12.0f, L"ru-RU",
                captionFormat_.GetAddressOf());
            if (titleFormat_) {
                titleFormat_->SetTextAlignment(DWRITE_TEXT_ALIGNMENT_CENTER);
                titleFormat_->SetParagraphAlignment(DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
            }
            if (captionFormat_) {
                captionFormat_->SetTextAlignment(DWRITE_TEXT_ALIGNMENT_CENTER);
                captionFormat_->SetParagraphAlignment(DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
            }
        }

        LoadPanorama(panoramaPath);
        LoadPonies(assetDirectory);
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

    void Draw(HWND hwnd, float seconds, bool paused,
              unsigned int screenNumber, unsigned int screenCount, unsigned int fps) {
        if (!target_ && FAILED(CreateTarget(hwnd))) return;

        target_->BeginDraw();
        target_->SetTransform(D2D1::Matrix3x2F::Identity());

        const D2D1_SIZE_F sceneSize = target_->GetSize();
        DrawSky(sceneSize, seconds);
        DrawClouds(sceneSize, seconds);
        DrawPanorama(sceneSize, seconds);
        DrawSnow(sceneSize, seconds);
        DrawPonies(sceneSize, seconds, screenNumber);
        DrawFooter(sceneSize, paused, screenNumber, screenCount, fps);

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

        const D2D1_GRADIENT_STOP stops[] = {
            {0.0f, C(17, 29, 61)},
            {0.58f, C(44, 69, 111)},
            {1.0f, C(89, 106, 148)}
        };
        ComPtr<ID2D1GradientStopCollection> collection;
        hr = target_->CreateGradientStopCollection(stops, 3, D2D1_GAMMA_2_2,
            D2D1_EXTEND_MODE_CLAMP, collection.GetAddressOf());
        if (SUCCEEDED(hr)) {
            hr = target_->CreateLinearGradientBrush(
                D2D1::LinearGradientBrushProperties(D2D1::Point2F(0,0),
                    D2D1::Point2F(0,1.0f)),
                collection.Get(), background_.GetAddressOf());
        }
        if (FAILED(hr)) { ReleaseTarget(); return hr; }

        if (panoramaSource_) {
            target_->CreateBitmapFromWicBitmap(panoramaSource_.Get(), nullptr,
                                                panoramaBitmap_.GetAddressOf());
        }
        for (auto& sprite : sprites_) {
            for (auto& frame : sprite.frames) {
                if (frame.source) {
                    target_->CreateBitmapFromWicBitmap(frame.source.Get(), nullptr,
                                                        frame.bitmap.GetAddressOf());
                }
            }
        }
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
        if (!wic_ || path.empty() || !std::filesystem::exists(path)) return;

        ComPtr<IWICBitmapDecoder> decoder;
        if (FAILED(wic_->CreateDecoderFromFilename(path.c_str(), nullptr, GENERIC_READ,
                WICDecodeMetadataCacheOnLoad, decoder.GetAddressOf()))) return;

        ComPtr<IWICBitmapFrameDecode> frame;
        if (FAILED(decoder->GetFrame(0, frame.GetAddressOf()))) return;
        ComPtr<IWICFormatConverter> converter;
        if (FAILED(wic_->CreateFormatConverter(converter.GetAddressOf()))) return;
        if (FAILED(converter->Initialize(frame.Get(), GUID_WICPixelFormat32bppPBGRA,
                WICBitmapDitherTypeNone, nullptr, 0.0, WICBitmapPaletteTypeCustom))) return;

        if (FAILED(converter->GetSize(&panoramaWidth_, &panoramaHeight_))) return;
        wic_->CreateBitmapFromSource(converter.Get(), WICBitmapCacheOnLoad,
                                     panoramaSource_.GetAddressOf());
    }

    void LoadPonies(const std::filesystem::path& directory) {
        sprites_.clear();
        if (!wic_ || !std::filesystem::exists(directory)) return;

        std::vector<std::filesystem::path> files;
        std::error_code ec;
        for (std::filesystem::directory_iterator it(directory, ec), end;
             !ec && it != end; it.increment(ec)) {
            if (!it->is_regular_file(ec)) continue;
            if (it->path().extension() == L".gif" || it->path().extension() == L".GIF") {
                files.push_back(it->path());
            }
        }
        std::sort(files.begin(), files.end());

        // Limit loaded sprite sheets to keep per-monitor memory bounded.
        for (const auto& file : files) {
            if (sprites_.size() >= 12) break;
            SpriteAnimation sprite;
            if (LoadGif(file, sprite)) sprites_.push_back(std::move(sprite));
        }
    }

    bool LoadGif(const std::filesystem::path& path, SpriteAnimation& sprite) {
        ComPtr<IWICBitmapDecoder> decoder;
        if (FAILED(wic_->CreateDecoderFromFilename(path.c_str(), nullptr, GENERIC_READ,
                WICDecodeMetadataCacheOnLoad, decoder.GetAddressOf()))) return false;

        UINT count = 0;
        if (FAILED(decoder->GetFrameCount(&count)) || count == 0) return false;

        sprite.name = path.filename().wstring();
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

    void DrawSky(D2D1_SIZE_F s, float t) {
        // Scale the normalized gradient independently for each display viewport.
        background_->SetTransform(D2D1::Matrix3x2F::Scale(1.0f, s.height));
        target_->FillRectangle(D2D1::RectF(0,0,s.width,s.height), background_.Get());
        background_->SetTransform(D2D1::Matrix3x2F::Identity());

        const float mx = s.width * 0.78f;
        const float my = s.height * 0.20f;
        Ellipse(mx,my,s.width*0.075f,s.width*0.075f,C(160,190,235,30));
        Ellipse(mx,my,s.width*0.052f,s.width*0.052f,C(220,232,248,44));
        Ellipse(mx,my,s.width*0.025f,s.width*0.025f,C(239,244,251));

        constexpr std::array<D2D1_POINT_2F,16> stars{{
            {0.06f,0.12f},{0.14f,0.31f},{0.23f,0.08f},{0.32f,0.21f},
            {0.41f,0.11f},{0.53f,0.26f},{0.61f,0.08f},{0.69f,0.38f},
            {0.91f,0.11f},{0.96f,0.34f},{0.35f,0.42f},{0.82f,0.31f},
            {0.18f,0.48f},{0.48f,0.38f},{0.74f,0.12f},{0.57f,0.47f}
        }};
        for (size_t i=0; i<stars.size(); ++i) {
            const float pulse = 0.55f + 0.45f*std::sin(t*1.35f + static_cast<float>(i)*1.71f);
            const float x=stars[i].x*s.width, y=stars[i].y*s.height;
            const float dot=(i%4==0)?3.5f:2.0f;
            const BYTE alpha=static_cast<BYTE>(90+140*pulse);
            Fill(D2D1::RectF(x,y,x+dot,y+dot),C(218,233,255,alpha));
            if (i%4==0) {
                Fill(D2D1::RectF(x+dot*.42f,y-dot,x+dot*.58f,y+dot*2),C(218,233,255,static_cast<BYTE>(alpha*.7f)));
                Fill(D2D1::RectF(x-dot,y+dot*.42f,x+dot*2,y+dot*.58f),C(218,233,255,static_cast<BYTE>(alpha*.7f)));
            }
        }
    }

    void DrawClouds(D2D1_SIZE_F s, float t) {
        const float travel=std::fmod(t*15.0f,s.width+260.0f);
        for (int i=0;i<3;++i) {
            const float direction=(i%2==0)?1.0f:-0.64f;
            const float x=std::fmod(s.width*(0.12f+0.39f*i)+travel*direction+s.width+220.0f,
                                    s.width+260.0f)-130.0f;
            const float y=s.height*(0.24f+0.095f*i);
            const float q=0.72f+0.12f*i;
            Ellipse(x,y,44*q,10*q,C(194,214,241,28));
            Ellipse(x+27*q,y-5*q,31*q,13*q,C(194,214,241,28));
            Ellipse(x+53*q,y,37*q,10*q,C(194,214,241,28));
        }
    }

    void DrawCityFallback(D2D1_SIZE_F s) {
        const float base=s.height*0.94f;
        constexpr std::array<float,13> distantHeights{{.18f,.23f,.16f,.26f,.20f,.30f,.17f,.25f,.19f,.28f,.17f,.22f,.18f}};
        const float fw=s.width/static_cast<float>(distantHeights.size());
        for (size_t i=0;i<distantHeights.size();++i) {
            const float left=static_cast<float>(i)*fw-3, top=base-s.height*distantHeights[i];
            Fill(D2D1::RectF(left,top,left+fw+7,s.height), i%2?C(49,75,117):C(43,67,107));
        }

        constexpr std::array<float,12> heights{{.16f,.24f,.18f,.31f,.21f,.27f,.17f,.34f,.20f,.28f,.18f,.25f}};
        const float bw=s.width/static_cast<float>(heights.size());
        for (size_t i=0;i<heights.size();++i) {
            const float left=static_cast<float>(i)*bw-2, right=left+bw+5;
            const float top=base-s.height*heights[i];
            Fill(D2D1::RectF(left,top,right,base), i%3?C(28,46,82):C(22,38,72));
            Fill(D2D1::RectF(left,top,right,top+3),C(77,104,147));
            if (i%3==1) Fill(D2D1::RectF(left+bw*.32f,top-8,left+bw*.68f,top),C(37,58,95));

            const float ww=std::max(3.0f,bw*.11f), wh=5.0f, gx=std::max(4.0f,bw*.15f);
            int row=0;
            for (float y=top+12; y+wh<base-5 && row<18; y+=14,++row) {
                for (int col=0;col<2;++col) {
                    const float x=left+6+col*(ww+gx);
                    if (x+ww>=right-3) continue;
                    const bool lit=((static_cast<int>(i)*5+row*3+col*7)%5)!=0;
                    Fill(D2D1::RectF(x,y,x+ww,y+wh),lit?C(244,194,118,215):C(124,167,211,60));
                    if (lit) Fill(D2D1::RectF(x+1,y+1,x+ww*.55f,y+2),C(255,239,181,120));
                }
            }
        }

        Fill(D2D1::RectF(0,base,s.width,s.height),C(15,27,55));
        Fill(D2D1::RectF(0,base,s.width,base+2),C(102,139,184,110));
        Ellipse(s.width*.22f,base+22,s.width*.34f,s.height*.075f,C(28,46,82));
        Ellipse(s.width*.78f,base+26,s.width*.38f,s.height*.08f,C(23,39,73));
    }

    void DrawPanorama(D2D1_SIZE_F s, float seconds) {
        if (!panoramaBitmap_ || panoramaWidth_ == 0 || panoramaHeight_ <= 270) {
            DrawCityFallback(s);
            return;
        }

        const float groundY = s.height * 0.74f;
        const float targetArtHeight = std::clamp(s.height * 0.285f, 180.0f, 280.0f);
        const float sourceArtHeight = static_cast<float>(panoramaHeight_ - 270U);
        const float tileWidth = static_cast<float>(panoramaWidth_) *
            (targetArtHeight / sourceArtHeight);
        if (tileWidth <= 0.0f) return;

        const float loopWidth = tileWidth * 2.0f;
        const float offset = PonyPositiveLoopOffset(seconds, 64.0f, loopWidth);
        const float top = groundY - targetArtHeight;
        const D2D1_RECT_F source = D2D1::RectF(
            0.0f, 270.0f, static_cast<float>(panoramaWidth_),
            static_cast<float>(panoramaHeight_));

        const int firstTile = static_cast<int>(std::floor(-offset / tileWidth)) - 1;
        const int lastTile = static_cast<int>(std::ceil((s.width - offset) / tileWidth)) + 1;
        for (int tileIndex = firstTile; tileIndex <= lastTile; ++tileIndex) {
            const float tileLeft = tileIndex * tileWidth + offset;
            const D2D1_RECT_F destination = D2D1::RectF(
                tileLeft, top, tileLeft + tileWidth, groundY);

            if ((tileIndex % 2) != 0) {
                target_->SetTransform(D2D1::Matrix3x2F::Scale(
                    -1.0f, 1.0f, D2D1::Point2F(tileLeft + tileWidth * 0.5f, 0.0f)));
                target_->DrawBitmap(panoramaBitmap_.Get(), &destination, 1.0f,
                    D2D1_BITMAP_INTERPOLATION_MODE_NEAREST_NEIGHBOR, &source);
                target_->SetTransform(D2D1::Matrix3x2F::Identity());
            } else {
                target_->DrawBitmap(panoramaBitmap_.Get(), &destination, 1.0f,
                    D2D1_BITMAP_INTERPOLATION_MODE_NEAREST_NEIGHBOR, &source);
            }
        }
    }

    void DrawSnow(D2D1_SIZE_F s, float seconds) {
        const float groundY = s.height * 0.74f;
        if (s.height <= groundY || s.width <= 0.0f) return;
        Fill(D2D1::RectF(0.0f, groundY, s.width, s.height), C(229,241,248));

        DrawSnowDriftLayer(s, groundY, seconds, 0.105f, 0.050f, 0.92f, 0.13f, 0.35f,
                           C(243,249,252), C(255,255,255,190), 1.4f);
        DrawSnowDriftLayer(s, groundY, seconds, 0.405f, 0.090f, 0.70f, 0.29f, 2.15f,
                           C(229,240,247), C(255,255,255,145), 1.1f);
        DrawSnowDriftLayer(s, groundY, seconds, 0.735f, 0.105f, 0.52f, 0.47f, 4.05f,
                           C(211,229,240), C(255,255,255,105), 0.9f);
    }

    void DrawSnowDriftLayer(D2D1_SIZE_F s, float groundY, float seconds,
                            float baseFraction, float amplitudeFraction,
                            float wavelengthFraction, float parallaxFactor, float phase,
                            D2D1_COLOR_F fillColor, D2D1_COLOR_F highlightColor,
                            float highlightWidth) {
        const float remainingHeight = s.height - groundY;
        const float period = std::max(s.width * wavelengthFraction, 180.0f);
        const float amplitude = remainingHeight * amplitudeFraction;
        const float baseOffset = remainingHeight * baseFraction;
        const float travel = PonySnowTravel(seconds, 64.0f, parallaxFactor);
        const float twoPi = 6.28318530718f;
        const float step = std::max(12.0f, s.width / 80.0f);

        std::vector<D2D1_POINT_2F> ridge;
        for (float x = 0.0f; x < s.width; x += step) {
            const float wave = twoPi * (x - travel) / period + phase;
            const float broad = std::sin(wave);
            const float detail = std::sin(wave * 2.17f + phase * 0.61f);
            const float y = groundY + baseOffset +
                amplitude * (broad * 0.78f + detail * 0.22f);
            ridge.push_back(D2D1::Point2F(x, y));
        }
        const float endWave = twoPi * (s.width - travel) / period + phase;
        const float endY = groundY + baseOffset + amplitude *
            (std::sin(endWave) * 0.78f +
             std::sin(endWave * 2.17f + phase * 0.61f) * 0.22f);
        ridge.push_back(D2D1::Point2F(s.width, endY));
        if (ridge.size() < 2) return;

        ComPtr<ID2D1PathGeometry> fillGeometry;
        ComPtr<ID2D1GeometrySink> fillSink;
        if (FAILED(factory_->CreatePathGeometry(fillGeometry.GetAddressOf())) ||
            FAILED(fillGeometry->Open(fillSink.GetAddressOf()))) return;
        fillSink->BeginFigure(ridge.front(), D2D1_FIGURE_BEGIN_FILLED);
        for (size_t i = 1; i < ridge.size(); ++i) fillSink->AddLine(ridge[i]);
        fillSink->AddLine(D2D1::Point2F(s.width, s.height));
        fillSink->AddLine(D2D1::Point2F(0.0f, s.height));
        fillSink->EndFigure(D2D1_FIGURE_END_CLOSED);
        if (FAILED(fillSink->Close())) return;
        brush_->SetColor(fillColor);
        target_->FillGeometry(fillGeometry.Get(), brush_.Get());

        ComPtr<ID2D1PathGeometry> lineGeometry;
        ComPtr<ID2D1GeometrySink> lineSink;
        if (FAILED(factory_->CreatePathGeometry(lineGeometry.GetAddressOf())) ||
            FAILED(lineGeometry->Open(lineSink.GetAddressOf()))) return;
        lineSink->BeginFigure(ridge.front(), D2D1_FIGURE_BEGIN_HOLLOW);
        for (size_t i = 1; i < ridge.size(); ++i) lineSink->AddLine(ridge[i]);
        lineSink->EndFigure(D2D1_FIGURE_END_OPEN);
        if (FAILED(lineSink->Close())) return;
        brush_->SetColor(highlightColor);
        target_->DrawGeometry(lineGeometry.Get(), brush_.Get(), highlightWidth);
    }

    void DrawPonies(D2D1_SIZE_F s, float seconds, unsigned int screenNumber) {
        if (sprites_.empty()) return;
        const float groundY = s.height * 0.74f;
        const float desiredHeight = std::clamp(std::min(s.width, s.height) * 0.0833f,
                                               76.0f, 90.0f);
        const float slotWidth = std::clamp(desiredHeight * 1.9f, 148.0f, 180.0f);
        const float margin = std::clamp(std::min(s.width, s.height) * 0.015f, 6.0f, 14.0f);
        const float availableWidth = std::max(1.0f, s.width - margin * 2.0f);
        const unsigned int count = std::clamp(
            static_cast<unsigned int>(std::floor(availableWidth / slotWidth)), 1U, 24U);
        const float cellWidth = availableWidth / static_cast<float>(count);
        const LONG baseline = static_cast<LONG>(std::lround(groundY));

        for (unsigned int i = 0; i < count; ++i) {
            const size_t spriteIndex = (i * 3U + screenNumber * 2U) % sprites_.size();
            const auto& sprite = sprites_[spriteIndex];
            if (sprite.frames.empty() || sprite.durationMs == 0) continue;

            const int scale = PonyIntegerScale(
                static_cast<int>(sprite.height), static_cast<int>(std::lround(desiredHeight)));
            const int drawWidth = static_cast<int>(sprite.width) * scale;
            const int drawHeight = static_cast<int>(sprite.height) * scale;
            const float centerX = margin + cellWidth * (static_cast<float>(i) + 0.5f);
            const LONG left = static_cast<LONG>(std::lround(centerX - drawWidth * 0.5f));
            const D2D1_RECT_F destination = D2D1::RectF(
                static_cast<float>(left), static_cast<float>(baseline - drawHeight),
                static_cast<float>(left + drawWidth), static_cast<float>(baseline));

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
                        D2D1_BITMAP_INTERPOLATION_MODE_NEAREST_NEIGHBOR);
                    break;
                }
            }
        }
    }

    void DrawFooter(D2D1_SIZE_F s, bool paused, unsigned int screenNumber,
                    unsigned int screenCount, unsigned int fps) {
        if (titleFormat_) {
            const auto title=D2D1::RectF(0,s.height*.055f,s.width,s.height*.055f+42);
            brush_->SetColor(C(238,244,255,230));
            target_->DrawText(L"PONY CHAOS",10,titleFormat_.Get(),title,brush_.Get());
        }
        if (captionFormat_) {
            const std::wstring caption = paused
                ? L"АНИМАЦИЯ ПРИОСТАНОВЛЕНА"
                : L"ЭКРАН " + std::to_wstring(screenNumber) + L"/" +
                  std::to_wstring(screenCount) + L"  •  " +
                  std::to_wstring(fps) + L" FPS";
            const auto footer=D2D1::RectF(0,s.height*.91f,s.width,s.height*.91f+28);
            brush_->SetColor(C(206,221,245,180));
            target_->DrawText(caption.c_str(),static_cast<UINT32>(caption.size()),
                              captionFormat_.Get(),footer,brush_.Get());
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
    ComPtr<IDWriteTextFormat> titleFormat_;
    ComPtr<IDWriteTextFormat> captionFormat_;
    std::vector<SpriteAnimation> sprites_;
};

class App {
    struct MonitorDescriptor {
        HMONITOR handle = nullptr;
        RECT screenRect{};
        UINT refreshHz = 60;
        UINT targetFps = 30;
        UINT timerIntervalMs = 33;
    };

    struct Surface {
        HWND hwnd = nullptr;
        HMONITOR monitor = nullptr;
        RECT screenRect{};
        std::unique_ptr<Renderer> renderer;
        ULONGLONG startTime = 0;
        float phaseOffset = 0.0f;
        UINT fps = 30;
        UINT timerIntervalMs = 33;
    };

    struct MonitorCollection {
        std::vector<MonitorDescriptor>* monitors = nullptr;
    };

public:
    explicit App(bool preview) : preview_(preview) {}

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

        const DWORD style = preview_ ? WS_OVERLAPPEDWINDOW : WS_POPUP;
        const int x = preview_ ? CW_USEDEFAULT : -32000;
        const int y = preview_ ? CW_USEDEFAULT : -32000;
        const int width = preview_ ? 1100 : 1;
        const int height = preview_ ? 720 : 1;

        hwnd_ = CreateWindowExW(WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE, kClassName, kAppName,
            style, x, y, width, height, nullptr, nullptr, instance_, this);
        if (!hwnd_) return 2;

        if (preview_) {
            ShowWindow(hwnd_, SW_SHOW);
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

        DEVMODEW mode{};
        mode.dmSize = sizeof(mode);
        if (EnumDisplaySettingsW(info.szDevice, ENUM_CURRENT_SETTINGS, &mode) &&
            (mode.dmFields & DM_DISPLAYFREQUENCY) &&
            mode.dmDisplayFrequency >= 30 && mode.dmDisplayFrequency <= 360) {
            item.refreshHz = mode.dmDisplayFrequency;
        }

        // Match a conservative divisor of each display's refresh rate:
        // 144 Hz -> 48 FPS, 60 Hz -> 30 FPS. Keep the animated desktop light.
        item.targetFps = std::clamp(item.refreshHz / 3U, 30U, 60U);
        item.timerIntervalMs = std::max(1U, 1000U / item.targetFps);
        collection->monitors->push_back(item);
        return TRUE;
    }

    LRESULT Handle(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
        if (hwnd == hwnd_) return HandleManager(msg, wp, lp);
        return HandleSurface(hwnd, msg, wp, lp);
    }

    LRESULT HandleManager(UINT msg, WPARAM wp, LPARAM lp) {
        switch (msg) {
        case WM_CREATE: {
            const HRESULT comHr = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
            comInitialized_ = SUCCEEDED(comHr);
            if (preview_) {
                previewRenderer_.Initialize(hwnd_, AssetDirectoryPath(), PanoramaAssetPath());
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
                previewRenderer_.Draw(hwnd_, elapsed, false, 1, 1, 30);
            }
            EndPaint(hwnd_, &ps);
            return 0;
        }
        case WM_ERASEBKGND:
            return 1;
        case WM_SIZE:
            if (preview_) previewRenderer_.Resize(LOWORD(lp), HIWORD(lp));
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

    LRESULT HandleSurface(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
        Surface* surface = FindSurface(hwnd);
        switch (msg) {
        case WM_TIMER:
            if (surface && !paused_) InvalidateRect(hwnd, nullptr, FALSE);
            return 0;
        case WM_PAINT: {
            PAINTSTRUCT ps{};
            BeginPaint(hwnd, &ps);
            if (surface && surface->renderer) {
                surface->renderer->EnsureTarget(hwnd);
                const float elapsed =
                    static_cast<float>(GetTickCount64() - surface->startTime) / 1000.0f;
                surface->renderer->Draw(hwnd, elapsed + surface->phaseOffset, paused_,
                    static_cast<unsigned int>(SurfaceIndex(hwnd) + 1),
                    static_cast<unsigned int>(surfaces_.size()), surface->fps);
            }
            EndPaint(hwnd, &ps);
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
            KillTimer(hwnd, kTimer);
            return 0;
        default:
            break;
        }
        return DefWindowProcW(hwnd, msg, wp, lp);
    }

    void DestroySurfaces() {
        for (auto& surface : surfaces_) {
            if (surface && surface->hwnd && IsWindow(surface->hwnd)) {
                DestroyWindow(surface->hwnd);
            }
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
            surface->fps = monitor.targetFps;
            surface->timerIntervalMs = monitor.timerIntervalMs;
            surface->phaseOffset = static_cast<float>(i) * 2.7f;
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
            const HRESULT initHr = current->renderer->Initialize(child, AssetDirectoryPath(), PanoramaAssetPath());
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
            current->startTime = GetTickCount64();
            SetTimer(child, kTimer, current->timerIntervalMs, nullptr);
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
            SetTimer(surface->hwnd, kTimer,
                paused_ ? 1000U : surface->timerIntervalMs, nullptr);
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
        } else if (selected == kExitCommand) {
            DestroyWindow(hwnd_);
        }
    }

    HINSTANCE instance_ = nullptr;
    HWND hwnd_ = nullptr;
    bool preview_ = false;
    bool userPaused_ = false;
    bool systemPaused_ = false;
    bool paused_ = false;
    bool trayAdded_ = false;
    bool comInitialized_ = false;
    ULONGLONG startTime_ = GetTickCount64();
    NOTIFYICONDATAW tray_{};
    Renderer previewRenderer_;
    std::vector<std::unique_ptr<Surface>> surfaces_;
};
}

int WINAPI wWinMain(HINSTANCE instance,HINSTANCE,PWSTR commandLine,int) {
    SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    const bool preview=commandLine &&
        (wcsstr(commandLine,L"--preview") || wcsstr(commandLine,L"/preview"));
    App app(preview);
    return app.Run(instance);
}
