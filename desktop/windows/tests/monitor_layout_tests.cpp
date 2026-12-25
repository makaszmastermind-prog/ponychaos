#include "monitor_layout.h"
#include "pony_selection.h"
#include "scene_motion.h"
#include "ground_line.h"
#include "scene_timing.h"
#include "background_files.h"
#include "settings_pages.h"

#include <filesystem>
#include <cstdlib>
#include <iostream>
#include <limits>

namespace {
void Require(bool condition, const char* message) {
    if (!condition) {
        std::cerr << "FAILED: " << message << "\n";
        std::exit(1);
    }
}
}

int main() {
    Require(PonyIsSupportedBackgroundFile(std::filesystem::path(L"winter.jfif")),
            "JFIF backgrounds must appear in the background picker");
    Require(PonyIsSupportedBackgroundFile(std::filesystem::path(L"WINTER.JFIF")),
            "JFIF extension detection must be case insensitive");
    Require(PonyIsSupportedBackgroundFile(std::filesystem::path(L"photo.jpeg")),
            "JPEG backgrounds must remain supported");
    Require(PonyIsSupportedBackgroundFile(std::filesystem::path(L"scene.PNG")),
            "PNG backgrounds must remain supported");
    Require(!PonyIsSupportedBackgroundFile(std::filesystem::path(L"notes.txt")),
            "non-image files must not appear in the background picker");
    Require(!PonyIsSupportedBackgroundFile(std::filesystem::path(L"no-extension")),
            "files without an image extension must not appear in the background picker");
    Require(PonyIsSeamlessPanoramaFile(std::filesystem::path(L"winter_forest_panorama.jfif")),
            "the third supplied winter panorama must scroll seamlessly");
    Require(PonyIsSeamlessPanoramaFile(std::filesystem::path(L"WINTER_FOREST_PANORAMA.JFIF")),
            "seamless panorama filename matching must be case insensitive");
    Require(PonyIsSeamlessPanoramaFile(std::filesystem::path(L"panorama.png")),
            "the built-in mobile panorama must keep scrolling");
    Require(!PonyIsSeamlessPanoramaFile(std::filesystem::path(L"ordinary_photo.jfif")),
            "ordinary custom photos must remain static");

    for (int activePage = 0; activePage < PonySettingsPageCount; ++activePage) {
        int visiblePages = 0;
        for (int controlPage = 0; controlPage < PonySettingsPageCount; ++controlPage) {
            if (PonySettingsPageIsVisible(controlPage, activePage)) ++visiblePages;
        }
        Require(visiblePages == 1,
                "the page selector must expose exactly one parent container after each tab switch");
    }
    Require(PonyNormalizeSettingsPage(-1) == 0 &&
            PonyNormalizeSettingsPage(PonySettingsPageCount) == PonySettingsPageCount - 1,
            "settings page selection must remain inside the available tabs");

    // Laptop panel below the HDMI TV: 1920x1200 + 1920x1080 = 1920x2280.
    const RECT tv{ 0, 0, 1920, 1080 };
    const RECT laptop{ 0, 1080, 1920, 2280 };
    const POINT parentOrigin{ 0, 0 };
    const RECT tvChild = PonyScreenRectToParentClient(tv, parentOrigin);
    const RECT laptopChild = PonyScreenRectToParentClient(laptop, parentOrigin);

    Require(PonyRectIsValid(tvChild), "TV child rectangle must be valid");
    Require(PonyRectIsValid(laptopChild), "laptop child rectangle must be valid");
    Require(tvChild.left == 0 && tvChild.top == 0 &&
            tvChild.right == 1920 && tvChild.bottom == 1080,
            "TV must get its own 1920x1080 rectangle");
    Require(laptopChild.left == 0 && laptopChild.top == 1080 &&
            laptopChild.right == 1920 && laptopChild.bottom == 2280,
            "laptop must get its own 1920x1200 rectangle");
    Require(!PonyRectanglesOverlap(tvChild, laptopChild),
            "vertically stacked monitor wallpapers must not overlap");

    // Same geometry when the host window origin is offset from screen origin.
    const POINT offsetParentOrigin{ -1280, -240 };
    const RECT offsetTv = PonyScreenRectToParentClient(tv, offsetParentOrigin);
    const RECT offsetLaptop = PonyScreenRectToParentClient(laptop, offsetParentOrigin);
    Require(offsetTv.left == 1280 && offsetTv.top == 240,
            "parent offset must be applied to the upper display");
    Require(offsetLaptop.left == 1280 && offsetLaptop.top == 1320,
            "parent offset must be applied to the lower display");
    Require(!PonyRectanglesOverlap(offsetTv, offsetLaptop),
            "offset monitor rectangles must stay independent");

    // Side-by-side layout with the secondary display to the left.
    const RECT leftMonitor{ -1920, 0, 0, 1080 };
    const RECT rightMonitor{ 0, 0, 2560, 1440 };
    const POINT virtualParentOrigin{ -1920, 0 };
    const RECT leftChild = PonyScreenRectToParentClient(leftMonitor, virtualParentOrigin);
    const RECT rightChild = PonyScreenRectToParentClient(rightMonitor, virtualParentOrigin);
    Require(leftChild.left == 0 && leftChild.right == 1920,
            "left display must map to its own local horizontal position");
    Require(rightChild.left == 1920 && rightChild.right == 4480,
            "right display must map after the left display");
    Require(!PonyRectanglesOverlap(leftChild, rightChild),
            "side-by-side monitor rectangles must not overlap");

    std::cout << "Monitor layout tests passed: vertical stack, parent offset, side-by-side.\n";
    // Android-style scene motion: panorama travels right, foreground snow
    // moves faster than distant snow, and bitmap enlargement remains integral.
    const float offsetOneSecond = PonyPositiveLoopOffset(1.0f, 64.0f, 4000.0f);
    const float offsetTwoSeconds = PonyPositiveLoopOffset(2.0f, 64.0f, 4000.0f);
    Require(offsetOneSecond == 64.0f && offsetTwoSeconds == 128.0f,
            "panorama offset must increase to the right");
    const float winterPanoramaOffset =
        PonyPositiveLoopOffset(1.0f, 38.0f, 4096.0f);
    Require(winterPanoramaOffset == 38.0f,
            "the supplied winter and mobile panoramas must move at the configured speed");
    const float wrappedOffset = PonyPositiveLoopOffset(63.0f, 64.0f, 4000.0f);
    Require(wrappedOffset >= 0.0f && wrappedOffset < 4000.0f,
            "panorama offset must wrap inside the mirrored pair");
    Require(PonySnowTravel(1.0f, 64.0f, 0.47f) >
            PonySnowTravel(1.0f, 64.0f, 0.13f),
            "foreground snow must move faster than distant snow");
    Require(PonyIntegerScale(54, 90) == 2 && PonyIntegerScale(38, 90) == 2,
            "pony sprites must use integer scaling");
    // A valid WorkerW parent must cover the entire virtual desktop in its
    // client area, otherwise child wallpaper windows are clipped by Explorer.
    const RECT virtualDesktop{ 0, 0, 1920, 2280 };
    const RECT fullWorkerClient{ 0, 0, 1920, 2280 };
    const RECT partialWorkerClient{ 0, 540, 1920, 2280 };
    const RECT tinyWorkerClient{ 0, 0, 136, 39 };
    Require(PonyRectContainsRect(fullWorkerClient, virtualDesktop),
            "full-size WorkerW client area must cover the virtual desktop");
    Require(!PonyRectContainsRect(partialWorkerClient, virtualDesktop),
            "partially sized WorkerW must be rejected");
    Require(!PonyRectContainsRect(tinyWorkerClient, virtualDesktop),
            "tiny hidden WorkerW leftovers must be rejected");
    Require(PonySameRect(tvChild, tv),
            "upper monitor surface must match its physical monitor bounds");
    Require(PonySameRect(laptopChild, laptop),
            "lower monitor surface must match its physical monitor bounds");

    // Random candidate collisions must never show the same pony twice on one
    // display while enough distinct animations are loaded.
    const std::vector<std::size_t> repeatedCandidates{ 7, 7, 7, 2, 7, 2 };
    const auto uniqueSelection = PonyUniqueSpriteIndices(repeatedCandidates, 4);
    Require(uniqueSelection.size() == 4,
            "unique pony selector must return as many sprites as available");
    for (std::size_t i = 0; i < uniqueSelection.size(); ++i) {
        Require(uniqueSelection[i] < 4,
                "unique pony selector must keep every index in range");
        for (std::size_t j = i + 1; j < uniqueSelection.size(); ++j) {
            Require(uniqueSelection[i] != uniqueSelection[j],
                    "visible pony selection must not contain duplicates");
        }
    }
    Require(PonyUniqueSpriteIndices(repeatedCandidates, 0).empty(),
            "empty pony library must return an empty selection");

    // A clear transition in the lower image area should define the ground
    // line, while a nearly uniform/gradient-only image keeps the safe fallback.
    const std::vector<float> groundSamples{ 120.0f, 121.0f, 122.0f, 145.0f, 145.5f };
    const std::vector<float> groundFractions{ 0.65f, 0.70f, 0.75f, 0.80f, 0.85f };
    Require(std::fabs(PonyDetectGroundLineFraction(
                groundSamples, groundFractions, 0.905f, 0.5f) - 0.80f) < 0.0001f,
            "panorama ground detection must follow the strongest visible transition");
    const std::vector<float> smoothSky{ 120.0f, 120.4f, 120.7f, 121.0f };
    const std::vector<float> smoothRows{ 0.65f, 0.70f, 0.75f, 0.80f };
    Require(std::fabs(PonyDetectGroundLineFraction(
                smoothSky, smoothRows, 0.905f, 0.5f) - 0.905f) < 0.0001f,
            "panorama without a clear horizon must keep the fallback baseline");
    Require(std::fabs(PonyDetectGroundLineFraction(
                groundSamples, std::vector<float>{ 0.5f }, 0.905f, 0.5f) - 0.905f) < 0.0001f,
            "invalid ground samples must keep the fallback baseline");

    Require(PonyTimerEpoch(0.0, 300U) == 0U,
            "shared pony timer must begin in epoch zero");
    Require(PonyTimerEpoch(299.999, 300U) == 0U,
            "pony lineup must stay unchanged until the five-minute boundary");
    Require(PonyTimerEpoch(300.0, 300U) == 1U,
            "the whole pony lineup must advance at exactly five minutes");
    Require(PonyTimerEpoch(599.999, 300U) == 1U,
            "pony lineup must remain in the same epoch before ten minutes");
    Require(PonyTimerEpoch(600.0, 300U) == 2U,
            "the whole pony lineup must advance together at ten minutes");
    Require(PonyTimerEpoch(-1.0, 300U) == 0U,
            "negative elapsed time must not advance the pony timer");
    Require(PonyTimerEpoch(300.0, 0U) == 0U,
            "a zero timer interval must be treated as epoch zero");
    Require(PonyTimerEpoch(std::numeric_limits<double>::quiet_NaN(), 300U) == 0U,
            "non-finite elapsed time must not advance the pony timer");

    return 0;
}
