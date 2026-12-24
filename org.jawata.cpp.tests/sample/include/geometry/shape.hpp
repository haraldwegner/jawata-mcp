#ifndef GEOMETRY_SHAPE_HPP
#define GEOMETRY_SHAPE_HPP

#include "geometry/util.hpp"

namespace geometry {

class Shape {
public:
    virtual ~Shape() = default;
    virtual double area() const = 0; virtual double extent() const { return 0.0; }
};

class Square : public Shape {
public:
    explicit Square(double side);
    double area() const override;

private:
    double side_;
};

class Circle : public Shape {
public:
    explicit Circle(double radius);
    double area() const override;

private:
    double radius_;
};

double square_area(double side);
double circle_area(double radius);
double standalone_value();
double report_total(const Shape& first, const Shape& second);

}  // namespace geometry

#endif  // GEOMETRY_SHAPE_HPP
