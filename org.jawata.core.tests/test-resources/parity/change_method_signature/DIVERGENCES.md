# Recorded divergences — change_method_signature

## 28h z150, 2026-11-27: indentation, class (2) formatting drift

`row-introduce_parameter_object` was re-recorded. In a project that declares no formatter the engine now indents with spaces; the recorded
output had tabs. Compared ignoring white space the two are identical.

## 28h z150, 2026-12-07: the parameter object is a record, a change of the product and no drift

`row-introduce_parameter_object` was re-recorded. The row now goes on after JDT's Introduce Parameter Object to JDT's conversion to a
record, so two places of the recorded output differ and nothing else: `DeliveryAddress.java` is
`public record DeliveryAddress(String city, String street, int postcode)` where it was a class with three private fields, one
constructor and three getters, and the method in `ParameterObjectTargets.java` reads `parameterObject.city()`, `.street()` and
`.postcode()` where it called the getters. The caller in `ParameterObjectDesk.java` is unchanged: it builds the object the same way.
