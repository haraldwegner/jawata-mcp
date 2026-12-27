#include "geometry/shape.hpp"

namespace geometry {

Square::Square(double side) : side_(side) {}

double Square::area() const {
    return square_area(side_);
}

double square_area(double side) {
    return scale(side * side);
}

}  // namespace geometry
