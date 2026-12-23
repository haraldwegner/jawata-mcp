#include "geometry/shape.hpp"

namespace geometry {

Circle::Circle(double radius) : radius_(radius) {}

double Circle::area() const {
    return circle_area(radius_);
}

double circle_area(double radius) {
    return scale(3.141592653589793 * radius * radius);
}

}  // namespace geometry
