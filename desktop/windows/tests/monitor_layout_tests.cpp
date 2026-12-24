#include "monitor_layout.h"

#include <cstdlib>
#include <iostream>

namespace {
void Require(bool condition, const char* message) {
    if (!condition) {
        std::cerr << "FAILED: " << message << "\n";
        std::exit(1);
    }
}
}

int main() {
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
    return 0;
}
