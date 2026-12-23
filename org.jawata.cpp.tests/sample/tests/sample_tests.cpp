#include <cmath>
#include <cstring>
#include <iostream>

namespace geometry {

double square_area(double side);
double circle_area(double radius);
double standalone_value();

}  // namespace geometry

int main(int argc, char** argv) {
    if (argc < 2) {
        std::cerr << "usage: sample_tests <square_area|circle_area|standalone_value>\n";
        return 2;
    }
    const char* name = argv[1];
    if (std::strcmp(name, "square_area") == 0) {
        return geometry::square_area(3.0) == 9.0 ? 0 : 1;
    }
    if (std::strcmp(name, "circle_area") == 0) {
        return std::fabs(geometry::circle_area(1.0) - 3.141592653589793) < 1e-9 ? 0 : 1;
    }
    if (std::strcmp(name, "standalone_value") == 0) {
        return geometry::standalone_value() == 42.0 ? 0 : 1;
    }
    std::cerr << "unknown case: " << name << "\n";
    return 2;
}
