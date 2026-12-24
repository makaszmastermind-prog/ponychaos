#define UNICODE
#define _UNICODE
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX

#include <windows.h>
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

std::wstring PonyAssetPath() {
    return (std::filesystem::path(ExePath()).parent_path() / L"assets" / L"pony31.gif").wstring();
}

HWND FindWallpaperHost() {
    HWND progman = FindWindowW(L"Progman", nullptr);
    if (!progman) return nullptr;

    DWORD_PTR ignored = 0;
    SendMessageTimeoutW(progman, 0x052C, 0, 0, SMTO_NORMAL, 1000, &ignored);

    struct Search { HWND worker = nullptr; } search;
    EnumWindows([](HWND window, LPARAM data) -> BOOL {
        auto* result = reinterpret_cast<Search*>(data);
        if (FindWindowExW(window, nullptr, L"SHELLDLL_DefView", nullptr)) {
            result->worker = FindWindowExW(nullptr, window, L"WorkerW", nullptr);
            return FALSE;
        }
        return TRUE;
    }, reinterpret_cast<LPARAM>(&search));

    if (search.worker && IsWindow(search.worker)) return search.worker;
    HWND fallback = FindWindowExW(nullptr, progman, L"WorkerW", nullptr);
    return fallback ? fallback : progman;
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

public:
    HRESULT Initialize(HWND hwnd, const std::wstring& gifPath) {
        HRESULT hr = D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, factory_.GetAddressOf());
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

        LoadGif(gifPath);
        return CreateTarget(hwnd);
    }

    HRESULT EnsureTarget(HWND hwnd) {
        return target_ ? S_OK : CreateTarget(hwnd);
    }

    void Resize(UINT width, UINT height) {
        if (target_ && width && height && FAILED(target_->Resize(D2D1::SizeU(width, height)))) {
            ReleaseTarget();
        }
    }

    void Draw(HWND hwnd, float seconds, bool paused) {
        if (!target_ && FAILED(CreateTarget(hwnd))) return;

        target_->BeginDraw();
        target_->SetTransform(D2D1::Matrix3x2F::Identity());
        const D2D1_SIZE_F targetSize = target_->GetSize();
        const auto viewports = FindMonitorViewports(hwnd, targetSize);

        // Render one complete scene inside each physical display rectangle.
        // This keeps vertically stacked and side-by-side monitors independent.
        for (size_t i = 0; i < viewports.size(); ++i) {
            const auto& viewport = viewports[i];
            target_->SetTransform(D2D1::Matrix3x2F::Identity());
            target_->PushAxisAlignedClip(viewport.clip, D2D1_ANTIALIAS_MODE_ALIASED);
            target_->SetTransform(D2D1::Matrix3x2F::Translation(viewport.left, viewport.top));

            const D2D1_SIZE_F sceneSize{ viewport.width, viewport.height };
            const float sceneTime = seconds + static_cast<float>(i) * 2.7f;
            DrawSky(sceneSize, sceneTime);
            DrawClouds(sceneSize, sceneTime);
            DrawCity(sceneSize);
            DrawPony(sceneSize, sceneTime);
            DrawFooter(sceneSize, paused, static_cast<unsigned int>(i + 1),
                       static_cast<unsigned int>(viewports.size()));

            target_->SetTransform(D2D1::Matrix3x2F::Identity());
            target_->PopAxisAlignedClip();
        }

        if (target_->EndDraw() == D2DERR_RECREATE_TARGET) ReleaseTarget();
    }

private:
    struct MonitorViewport {
        float left = 0.0f;
        float top = 0.0f;
        float width = 0.0f;
        float height = 0.0f;
        D2D1_RECT_F clip{};
    };

    struct MonitorEnumContext {
        HWND hwnd = nullptr;
        std::vector<MonitorViewport>* viewports = nullptr;
    };

    static BOOL CALLBACK CollectMonitorViewport(HMONITOR monitor, HDC, LPRECT, LPARAM data) {
        auto* context = reinterpret_cast<MonitorEnumContext*>(data);
        MONITORINFO info{};
        info.cbSize = sizeof(info);
        if (!GetMonitorInfoW(monitor, &info)) return TRUE;

        // Convert monitor corners from physical screen coordinates into this
        // wallpaper window's client coordinates. MapWindowPoints also handles
        // monitors positioned above/left of the primary display.
        POINT monitorCorners[2]{
            { info.rcMonitor.left, info.rcMonitor.top },
            { info.rcMonitor.right, info.rcMonitor.bottom }
        };
        SetLastError(ERROR_SUCCESS);
        const int mapped = MapWindowPoints(nullptr, context->hwnd, monitorCorners, 2);
        if (mapped == 0 && GetLastError() != ERROR_SUCCESS) return TRUE;

        const POINT topLeft = monitorCorners[0];
        const POINT bottomRight = monitorCorners[1];

        RECT client{};
        if (!GetClientRect(context->hwnd, &client)) return TRUE;
        RECT clipped{
            std::max<LONG>(0, topLeft.x),
            std::max<LONG>(0, topLeft.y),
            std::min<LONG>(client.right, bottomRight.x),
            std::min<LONG>(client.bottom, bottomRight.y)
        };
        if (clipped.right <= clipped.left || clipped.bottom <= clipped.top) return TRUE;

        MonitorViewport viewport;
        viewport.left = static_cast<float>(clipped.left);
        viewport.top = static_cast<float>(clipped.top);
        viewport.width = static_cast<float>(clipped.right - clipped.left);
        viewport.height = static_cast<float>(clipped.bottom - clipped.top);
        viewport.clip = D2D1::RectF(
            viewport.left,
            viewport.top,
            viewport.left + viewport.width,
            viewport.top + viewport.height);
        context->viewports->push_back(viewport);
        return TRUE;
    }

    std::vector<MonitorViewport> FindMonitorViewports(HWND hwnd, D2D1_SIZE_F targetSize) {
        std::vector<MonitorViewport> result;
        MonitorEnumContext context{ hwnd, &result };
        EnumDisplayMonitors(nullptr, nullptr, CollectMonitorViewport,
                            reinterpret_cast<LPARAM>(&context));

        if (result.empty()) {
            MonitorViewport fallback;
            fallback.width = targetSize.width;
            fallback.height = targetSize.height;
            fallback.clip = D2D1::RectF(0.0f, 0.0f, targetSize.width, targetSize.height);
            result.push_back(fallback);
        }

        std::sort(result.begin(), result.end(), [](const MonitorViewport& a, const MonitorViewport& b) {
            if (std::abs(a.top - b.top) > 1.0f) return a.top < b.top;
            return a.left < b.left;
        });
        return result;
    }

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

        for (auto& frame : frames_) {
            if (frame.source) {
                target_->CreateBitmapFromWicBitmap(frame.source.Get(), nullptr,
                                                    frame.bitmap.GetAddressOf());
            }
        }
        return S_OK;
    }

    void ReleaseTarget() {
        for (auto& frame : frames_) frame.bitmap.Reset();
        background_.Reset();
        brush_.Reset();
        target_.Reset();
    }

    void LoadGif(const std::wstring& path) {
        frames_.clear();
        if (!wic_ || path.empty() || !std::filesystem::exists(path)) return;

        ComPtr<IWICBitmapDecoder> decoder;
        if (FAILED(wic_->CreateDecoderFromFilename(path.c_str(), nullptr, GENERIC_READ,
                WICDecodeMetadataCacheOnLoad, decoder.GetAddressOf()))) return;

        UINT count = 0;
        if (FAILED(decoder->GetFrameCount(&count))) return;
        for (UINT i = 0; i < std::min<UINT>(count, 240); ++i) {
            ComPtr<IWICBitmapFrameDecode> frame;
            if (FAILED(decoder->GetFrame(i, frame.GetAddressOf()))) continue;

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
            frames_.push_back(std::move(item));
        }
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

    void DrawCity(D2D1_SIZE_F s) {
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

    void DrawPony(D2D1_SIZE_F s, float t) {
        const float w=std::clamp(s.width*.17f,100.0f,210.0f);
        const float h=w*.86f;
        const float x=s.width*.5f+std::sin(t*.22f)*s.width*.09f;
        const float y=s.height*.78f+std::sin(t*2.2f)*5.0f;
        const D2D1_RECT_F dest=D2D1::RectF(x-w*.5f,y-h*.5f,x+w*.5f,y+h*.5f);

        if (!frames_.empty()) {
            UINT total=0;
            for (const auto& frame:frames_) total+=frame.delayMs;
            if (total>0) {
                const UINT position=static_cast<UINT>(std::fmod(t*1000.0,static_cast<double>(total)));
                UINT cursor=0;
                for (const auto& frame:frames_) {
                    cursor+=frame.delayMs;
                    if (position<cursor && frame.bitmap) {
                        target_->DrawBitmap(frame.bitmap.Get(),&dest,1.0f,D2D1_BITMAP_INTERPOLATION_MODE_LINEAR);
                        return;
                    }
                }
            }
        }

        // A lightweight vector fallback is drawn when the GIF asset is unavailable.
        const float u=w/100.0f;
        Ellipse(x-3*u,y+6*u,27*u,18*u,C(238,203,151));
        Ellipse(x+22*u,y-9*u,16*u,16*u,C(238,203,151));
        Ellipse(x+33*u,y-13*u,10*u,8*u,C(238,203,151));
        Fill(D2D1::RectF(x+11*u,y+15*u,x+17*u,y+42*u),C(238,203,151));
        Fill(D2D1::RectF(x-22*u,y+15*u,x-16*u,y+42*u),C(238,203,151));
        Fill(D2D1::RectF(x-8*u,y+17*u,x-2*u,y+42*u),C(238,203,151));
        Fill(D2D1::RectF(x+1*u,y+16*u,x+7*u,y+42*u),C(238,203,151));
        Ellipse(x-24*u,y-4*u,10*u,17*u,C(177,108,168));
        Ellipse(x+12*u,y-24*u,14*u,7*u,C(177,108,168));
        Ellipse(x+15*u,y-30*u,5*u,12*u,C(238,203,151));
        Ellipse(x+25*u,y-29*u,5*u,11*u,C(238,203,151));
        Ellipse(x+28*u,y-15*u,2*u,2*u,C(30,38,56));
    }

    void DrawFooter(D2D1_SIZE_F s, bool paused, unsigned int screenNumber, unsigned int screenCount) {
        if (titleFormat_) {
            const auto title=D2D1::RectF(0,s.height*.055f,s.width,s.height*.055f+42);
            brush_->SetColor(C(238,244,255,230));
            target_->DrawText(L"PONY CHAOS",10,titleFormat_.Get(),title,brush_.Get());
        }
        if (captionFormat_) {
            const std::wstring caption = paused
                ? L"АНИМАЦИЯ ПРИОСТАНОВЛЕНА"
                : L"ЭКРАН " + std::to_wstring(screenNumber) + L"/" +
                  std::to_wstring(screenCount) + L"  •  LIVE DESKTOP SCENE  •  30 FPS";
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
    ComPtr<IDWriteFactory> write_;
    ComPtr<IDWriteTextFormat> titleFormat_;
    ComPtr<IDWriteTextFormat> captionFormat_;
    std::vector<Frame> frames_;
};

class App {
public:
    explicit App(bool preview) : preview_(preview) {}

    int Run(HINSTANCE instance) {
        instance_=instance;
        WNDCLASSEXW wc{};
        wc.cbSize=sizeof(wc);
        wc.style=CS_HREDRAW|CS_VREDRAW;
        wc.lpfnWndProc=WndProc;
        wc.hInstance=instance_;
        wc.hCursor=LoadCursorW(nullptr,IDC_ARROW);
        wc.hIcon=LoadIconW(nullptr,IDI_APPLICATION);
        wc.lpszClassName=kClassName;
        if (!RegisterClassExW(&wc) && GetLastError()!=ERROR_CLASS_ALREADY_EXISTS) return 1;

        hwnd_=CreateWindowExW(WS_EX_TOOLWINDOW|WS_EX_NOACTIVATE,kClassName,kAppName,
            preview_?WS_OVERLAPPEDWINDOW:WS_POPUP,CW_USEDEFAULT,CW_USEDEFAULT,
            preview_?1100:1,preview_?720:1,nullptr,nullptr,instance_,this);
        if (!hwnd_) return 2;

        if (preview_) {
            ShowWindow(hwnd_,SW_SHOW);
            UpdateWindow(hwnd_);
        } else {
            AttachToDesktop();
            ShowWindow(hwnd_,SW_SHOWNOACTIVATE);
            AddTrayIcon();
        }

        MSG msg{};
        while (GetMessageW(&msg,nullptr,0,0)>0) {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
        RemoveTrayIcon();
        return static_cast<int>(msg.wParam);
    }

private:
    static LRESULT CALLBACK WndProc(HWND hwnd,UINT msg,WPARAM wp,LPARAM lp) {
        App* self=reinterpret_cast<App*>(GetWindowLongPtrW(hwnd,GWLP_USERDATA));
        if (msg==WM_NCCREATE) {
            const auto* cs=reinterpret_cast<const CREATESTRUCTW*>(lp);
            self=static_cast<App*>(cs->lpCreateParams);
            SetWindowLongPtrW(hwnd,GWLP_USERDATA,reinterpret_cast<LONG_PTR>(self));
            self->hwnd_=hwnd;
        }
        return self?self->Handle(msg,wp,lp):DefWindowProcW(hwnd,msg,wp,lp);
    }

    LRESULT Handle(UINT msg,WPARAM wp,LPARAM lp) {
        switch (msg) {
        case WM_CREATE:
            CoInitializeEx(nullptr,COINIT_APARTMENTTHREADED);
            renderer_.Initialize(hwnd_,PonyAssetPath());
            SetTimer(hwnd_,kTimer,33,nullptr);
            return 0;
        case WM_TIMER:
            UpdatePause();
            if (!paused_) InvalidateRect(hwnd_,nullptr,FALSE);
            return 0;
        case WM_PAINT: {
            PAINTSTRUCT ps{};
            BeginPaint(hwnd_,&ps);
            renderer_.EnsureTarget(hwnd_);
            const float elapsed=static_cast<float>(GetTickCount64()-startTime_)/1000.0f;
            renderer_.Draw(hwnd_,elapsed,paused_);
            EndPaint(hwnd_,&ps);
            return 0;
        }
        case WM_ERASEBKGND:
            return 1;
        case WM_SIZE:
            renderer_.Resize(LOWORD(lp),HIWORD(lp));
            return 0;
        case WM_DISPLAYCHANGE:
            if (!preview_) AttachToDesktop();
            return 0;
        case WM_POWERBROADCAST:
            if (wp==PBT_APMSUSPEND) systemPaused_=true;
            if (wp==PBT_APMRESUMEAUTOMATIC || wp==PBT_APMRESUMESUSPEND) systemPaused_=false;
            UpdatePause();
            return TRUE;
        case WM_MOUSEACTIVATE:
            return MA_NOACTIVATE;
        case WM_NCHITTEST:
            if (!preview_) return HTTRANSPARENT;
            break;
        case WM_CLOSE:
            DestroyWindow(hwnd_);
            return 0;
        case WM_DESTROY:
            KillTimer(hwnd_,kTimer);
            RemoveTrayIcon();
            PostQuitMessage(0);
            CoUninitialize();
            return 0;
        default:
            if (msg==kTrayMessage) { TrayMenu(lp); return 0; }
            break;
        }
        return DefWindowProcW(hwnd_,msg,wp,lp);
    }

    void AttachToDesktop() {
        HWND host=FindWallpaperHost();
        if (!host) return;
        SetParent(hwnd_,host);
        LONG_PTR style=GetWindowLongPtrW(hwnd_,GWL_STYLE);
        style&=~static_cast<LONG_PTR>(WS_POPUP|WS_CAPTION|WS_THICKFRAME);
        style|=WS_CHILD|WS_VISIBLE;
        SetWindowLongPtrW(hwnd_,GWL_STYLE,style);

        // Size the child to the full virtual desktop, not merely to the
        // selected WorkerW's client rectangle (which can describe only one
        // display on some Explorer layouts).
        const int virtualLeft = GetSystemMetrics(SM_XVIRTUALSCREEN);
        const int virtualTop = GetSystemMetrics(SM_YVIRTUALSCREEN);
        int virtualWidth = GetSystemMetrics(SM_CXVIRTUALSCREEN);
        int virtualHeight = GetSystemMetrics(SM_CYVIRTUALSCREEN);

        POINT desktopCorners[2]{
            { virtualLeft, virtualTop },
            { virtualLeft + virtualWidth, virtualTop + virtualHeight }
        };
        SetLastError(ERROR_SUCCESS);
        const int mapped = MapWindowPoints(nullptr, host, desktopCorners, 2);
        if (mapped == 0 && GetLastError() != ERROR_SUCCESS) {
            RECT hostClient{};
            GetClientRect(host, &hostClient);
            desktopCorners[0] = POINT{ 0, 0 };
            desktopCorners[1] = POINT{ hostClient.right, hostClient.bottom };
        }

        const int x = desktopCorners[0].x;
        const int y = desktopCorners[0].y;
        const int w = std::max<LONG>(1, desktopCorners[1].x - desktopCorners[0].x);
        const int h = std::max<LONG>(1, desktopCorners[1].y - desktopCorners[0].y);
        SetWindowPos(hwnd_, HWND_BOTTOM, x, y, w, h, SWP_NOACTIVATE | SWP_SHOWWINDOW);
        renderer_.Resize(static_cast<UINT>(w), static_cast<UINT>(h));
    }

    void UpdatePause() {
        const bool full=!preview_ && IsFullscreenApp(hwnd_);
        const bool shouldPause=userPaused_||systemPaused_||full;
        if (paused_!=shouldPause) {
            paused_=shouldPause;
            InvalidateRect(hwnd_,nullptr,FALSE);
        }
        SetTimer(hwnd_,kTimer,paused_?1000U:33U,nullptr);
    }

    bool StartupEnabled() const {
        HKEY key=nullptr;
        if (RegOpenKeyExW(HKEY_CURRENT_USER,L"Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                          0,KEY_QUERY_VALUE,&key)!=ERROR_SUCCESS) return false;
        const LONG result=RegQueryValueExW(key,kRunValue,nullptr,nullptr,nullptr,nullptr);
        RegCloseKey(key);
        return result==ERROR_SUCCESS;
    }

    void SetStartup(bool enabled) {
        HKEY key=nullptr;
        if (RegOpenKeyExW(HKEY_CURRENT_USER,L"Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                          0,KEY_SET_VALUE,&key)!=ERROR_SUCCESS) return;
        if (enabled) {
            const std::wstring command=L"\""+ExePath()+L"\"";
            RegSetValueExW(key,kRunValue,0,REG_SZ,
                reinterpret_cast<const BYTE*>(command.c_str()),
                static_cast<DWORD>((command.size()+1)*sizeof(wchar_t)));
        } else {
            RegDeleteValueW(key,kRunValue);
        }
        RegCloseKey(key);
    }

    void AddTrayIcon() {
        tray_={};
        tray_.cbSize=sizeof(tray_);
        tray_.hWnd=hwnd_;
        tray_.uID=1;
        tray_.uFlags=NIF_MESSAGE|NIF_ICON|NIF_TIP;
        tray_.uCallbackMessage=kTrayMessage;
        tray_.hIcon=LoadIconW(nullptr,IDI_APPLICATION);
        wcscpy_s(tray_.szTip,kAppName);
        trayAdded_=Shell_NotifyIconW(NIM_ADD,&tray_)==TRUE;
    }

    void RemoveTrayIcon() {
        if (trayAdded_) {
            Shell_NotifyIconW(NIM_DELETE,&tray_);
            trayAdded_=false;
        }
    }

    void TrayMenu(LPARAM event) {
        if (event!=WM_RBUTTONUP && event!=WM_CONTEXTMENU && event!=WM_LBUTTONUP) return;
        POINT p{};
        GetCursorPos(&p);
        HMENU menu=CreatePopupMenu();
        if (!menu) return;
        AppendMenuW(menu,MF_STRING,kPauseCommand,userPaused_?L"Продолжить анимацию":L"Приостановить анимацию");
        AppendMenuW(menu,MF_STRING|(StartupEnabled()?MF_CHECKED:MF_UNCHECKED),
                    kStartupCommand,L"Запускать вместе с Windows");
        AppendMenuW(menu,MF_SEPARATOR,0,nullptr);
        AppendMenuW(menu,MF_STRING,kExitCommand,L"Выход");
        SetForegroundWindow(hwnd_);
        const UINT selected=TrackPopupMenu(menu,TPM_RETURNCMD|TPM_RIGHTBUTTON|TPM_NONOTIFY,
                                           p.x,p.y,0,hwnd_,nullptr);
        DestroyMenu(menu);
        if (selected==kPauseCommand) { userPaused_=!userPaused_; UpdatePause(); }
        else if (selected==kStartupCommand) SetStartup(!StartupEnabled());
        else if (selected==kExitCommand) DestroyWindow(hwnd_);
    }

    HINSTANCE instance_=nullptr;
    HWND hwnd_=nullptr;
    bool preview_=false;
    bool userPaused_=false;
    bool systemPaused_=false;
    bool paused_=false;
    bool trayAdded_=false;
    ULONGLONG startTime_=GetTickCount64();
    NOTIFYICONDATAW tray_{};
    Renderer renderer_;
};
}

int WINAPI wWinMain(HINSTANCE instance,HINSTANCE,PWSTR commandLine,int) {
    SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    const bool preview=commandLine &&
        (wcsstr(commandLine,L"--preview") || wcsstr(commandLine,L"/preview"));
    App app(preview);
    return app.Run(instance);
}
