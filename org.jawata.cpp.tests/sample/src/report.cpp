#include "geometry/shape.hpp"

namespace geometry {

double report_total(const Shape& first, const Shape& second) {
    const double a = first.area();
    const double b = second.area();
    return a + b;
}

}  // namespace geometry
