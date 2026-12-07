package org.jawata.mcp.tools.refactoring;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ExtractTool;
import org.jawata.mcp.tools.UndoRefactoringTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h z150: {@code extract kind=class} on FINAL fields ends in a record.
 *
 * <p>Measured on 2026-12-07 before anything was built: JDT's Extract Class writes a mutable bean for final fields (fields no longer
 * final, an empty constructor, a setter for each, the old class holding {@code new Address()} and calling the setters in its
 * constructor), and the conversion to a record refuses that bean ("setter method found for field"). So values that could never change
 * came out of the extraction changeable. These tests hold the cure: the old class builds the extracted object once, from the values its
 * constructor had, and the extracted class is a record.</p>
 *
 * <p>The classes that must NOT end in a record are here on purpose and outnumber the ones that do: a rule tried only on the shape it
 * was written for cannot fail the way other code makes it fail.</p>
 */
class ExtractClassThenRecordTest {

    private static final String SHIPMENT = """
        package com.example.z150x;

        public class Shipment {
            private final String street;
            private final String city;
            private final int weight;

            public Shipment(String street, String city, int weight) {
                this.street = street;
                this.city = city;
                this.weight = weight;
            }

            public String label() {
                return street + ", " + city + " (" + weight + ")";
            }
        }
        """;

    /** The moved fields are assigned in another order than declared, a field that stays is assigned between them, and one constructor hands on to the other. */
    private static final String PARCEL = """
        package com.example.z150x;

        public class Parcel {
            private final String sender;
            private final int grams;
            private final String receiver;

            public Parcel(String sender, String receiver, int grams) {
                this.receiver = receiver;
                this.grams = grams;
                this.sender = sender;
            }

            public Parcel(String sender) {
                this(sender, "nobody", 0);
            }

            public String route() {
                return sender + " to " + receiver + ", " + grams + " g";
            }
        }
        """;

    /** The values are checked on the way in, in the order the fields are declared. */
    private static final String CUSTOMER = """
        package com.example.z150x;

        import java.util.Objects;

        public class Customer {
            private final String name;
            private final String email;
            private int visits;

            public Customer(String name, String email) {
                this.name = Objects.requireNonNull(name);
                this.email = email.trim();
            }

            public String card() {
                visits++;
                return name + " <" + email + ">";
            }
        }
        """;

    /** NOT A RECORD: the second value reads the first off the object being built. */
    private static final String INVOICE = """
        package com.example.z150x;

        public class Invoice {
            private final int net;
            private final int gross;
            private final String number;

            public Invoice(String number, int net, int tax) {
                this.number = number;
                this.net = net;
                this.gross = this.net + tax;
            }

            public String line() {
                return number + ": " + net + " / " + gross;
            }
        }
        """;

    /** NOT A RECORD: a call stands between the two assignments, and what it reads cannot be seen from here. */
    private static final String ORDER = """
        package com.example.z150x;

        public class Order {
            private final String id;
            private final int total;
            private int audits;

            public Order(String id, int total) {
                this.id = id;
                audit();
                this.total = total;
            }

            private void audit() {
                audits++;
            }

            public String line() {
                return id + ": " + total + " (" + audits + ")";
            }
        }
        """;

    /** NOT A RECORD: one moved field has its value where it is declared, and a record's component is given when the record is built. */
    private static final String CRATE = """
        package com.example.z150x;

        public class Crate {
            private final String unit = "kg";
            private final int amount;
            private final String owner;

            public Crate(String owner, int amount) {
                this.owner = owner;
                this.amount = amount;
            }

            public String line() {
                return owner + ": " + amount + " " + unit;
            }
        }
        """;

    /** NOT A RECORD: the values are computed, and assigned in another order than the fields are declared. */
    private static final String MEMBER = """
        package com.example.z150x;

        public class Member {
            private final String name;
            private final String email;
            private final int since;

            public Member(String name, String email, int since) {
                this.email = email.trim();
                this.name = name.trim();
                this.since = since;
            }

            public String line() {
                return name + " <" + email + "> " + since;
            }
        }
        """;

    /** NOT A RECORD: the fields are not final, so the class Extract Class always wrote is the right answer. */
    private static final String BASKET = """
        package com.example.z150x;

        public class Basket {
            private String owner;
            private String note;
            private int items;

            public void label(String owner, String note) {
                this.owner = owner;
                this.note = note;
                items++;
            }

            public String line() {
                return owner + ": " + note + " (" + items + ")";
            }
        }
        """;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;
    private ExtractTool tool;
    private UndoRefactoringTool undoTool;
    private final ObjectMapper mapper = new ObjectMapper();
    private Path pkg;

    @BeforeEach
    void loadTheFixtureWithTheClasses() throws Exception {
        Path injected = helper.copyFixture("simple-maven").resolve("src/main/java/com/example/z150x");
        Files.createDirectories(injected);
        Map<String, String> classes = Map.of("Shipment", SHIPMENT, "Parcel", PARCEL, "Customer", CUSTOMER, "Invoice", INVOICE,
            "Order", ORDER, "Crate", CRATE, "Member", MEMBER, "Basket", BASKET);
        for (Map.Entry<String, String> each : classes.entrySet()) {
            Files.writeString(injected.resolve(each.getKey() + ".java"), each.getValue(), StandardCharsets.UTF_8);
        }
        // loadProjectCopy copies over the same destination and keeps the files written above.
        service = helper.loadProjectCopy("simple-maven");
        RefactoringChangeCache cache = new RefactoringChangeCache();
        tool = new ExtractTool(() -> service, cache);
        undoTool = new UndoRefactoringTool(() -> service, cache, org.jawata.mcp.fixtures.JavaLifecycle.changes(service));
        pkg = service.getProjectRoot().resolve("src/main/java/com/example/z150x");
    }

    private ObjectNode asked(String from, String newTypeName, String... fields) {
        ObjectNode args = mapper.createObjectNode();
        args.put("kind", "class");
        args.put("typeName", "com.example.z150x." + from);
        args.put("newTypeName", newTypeName);
        ArrayNode moved = args.putArray("fields");
        Arrays.stream(fields).forEach(moved::add);
        return args;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(ToolResponse response) {
        return (Map<String, Object>) response.getData();
    }

    private static String detail(ToolResponse response) {
        return response.getError() == null ? String.valueOf(response.getData())
            : response.getError().getReason() + " / " + response.getError().getCode() + " / " + response.getError().getMessage();
    }

    /** The file's text with every run of white space as one blank, so a line break the formatter chose is not what a test fails on. */
    private String flat(String file) throws Exception {
        return Files.readString(pkg.resolve(file), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
    }

    private long compileErrors(String file) throws Exception {
        ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
        parser.setSource(service.getCompilationUnit(pkg.resolve(file)));
        parser.setResolveBindings(true);
        CompilationUnit ast = (CompilationUnit) parser.createAST(null);
        return Arrays.stream(ast.getProblems()).filter(IProblem::isError).count();
    }

    @Test
    @DisplayName("final fields end in a record, and the old class builds it once from the values its constructor had")
    void finalFieldsEndInARecordBuiltOnceInTheConstructor() throws Exception {
        ToolResponse response = tool.execute(asked("Shipment", "Address", "street", "city"));

        assertTrue(response.isSuccess(), () -> "the extraction was refused: " + detail(response));
        String address = flat("Address.java");
        String shipment = flat("Shipment.java");
        assertAll(
            () -> assertEquals("record", data(response).get("extractedAs"), "the answer does not say a record was written: " + detail(response)),
            () -> assertTrue(address.contains("record Address(String street, String city)"), "the extracted class is not a record of the two moved fields: " + address),
            () -> assertFalse(address.contains("setStreet") || address.contains("getStreet"), "the record still declares a bean's accessors: " + address),
            () -> assertTrue(shipment.contains("private final Address address;"),
                "the old class does not hold the record as a final field without a value of its own: " + shipment),
            () -> assertTrue(shipment.contains("this.address = new Address(street, city); this.weight = weight;"),
                "the constructor does not build the record once, where it assigned the first moved field: " + shipment),
            () -> assertFalse(shipment.contains("setStreet(") || shipment.contains("setCity("), "a setter call is left in the old class: " + shipment),
            () -> assertTrue(shipment.contains("address.street() + \", \" + address.city()"), "the reads do not go through the record's accessors: " + shipment),
            () -> assertEquals(0, compileErrors("Shipment.java"), "the old class does not compile: " + shipment),
            () -> assertEquals(0, compileErrors("Address.java"), "the record does not compile: " + address),
            () -> assertEquals(Boolean.TRUE, data(response).get("compileVerified"), "the answer does not say the result compiles: " + detail(response)),
            () -> assertTrue(String.valueOf(data(response).get("diff")).contains("+public record Address(String street, String city)"),
                "the answer's diff does not show the record as a new file; a diff from the class the first step wrote shows a file the caller never had: "
                    + data(response).get("diff")),
            () -> assertTrue(String.valueOf(data(response).get("diff")).contains("-    private final String street;"),
                "the answer's diff does not start from the old class as it was: " + data(response).get("diff")),
            () -> assertFalse(data(response).containsKey("whyNotARecord"), "a record was written and the answer still gives a reason against one: " + detail(response)));
    }

    @Test
    @DisplayName("ONE undo takes the record and the extraction back: the old class as it was, the new file gone")
    void oneUndoTakesTheRecordAndTheExtractionBack() throws Exception {
        String before = Files.readString(pkg.resolve("Shipment.java"), StandardCharsets.UTF_8);

        ToolResponse response = tool.execute(asked("Shipment", "Address", "street", "city"));
        assertTrue(response.isSuccess(), () -> "the extraction was refused: " + detail(response));
        assertEquals("record", data(response).get("extractedAs"), "PROOF OF LIFE: this test is about undoing the record, and none was written: " + detail(response));
        String undoId = (String) data(response).get("undoChangeId");
        assertNotNull(undoId, "an applied change owes the handle that undoes it: " + detail(response));

        ToolResponse undone = undoTool.execute(mapper.createObjectNode().put("undoChangeId", undoId));

        assertAll(
            () -> assertTrue(undone.isSuccess(), () -> "the undo was refused: " + detail(undone)),
            () -> assertEquals(before, Files.readString(pkg.resolve("Shipment.java"), StandardCharsets.UTF_8), "the old class is not back as it was, byte for byte"),
            () -> assertFalse(Files.exists(pkg.resolve("Address.java")), "the record's file is still there after the undo"));
    }

    @Test
    @DisplayName("moved fields assigned in another order, with a plain assignment between them and a constructor that hands on: still one record, built once")
    void plainValuesInAnotherOrderWithAPlainAssignmentBetween() throws Exception {
        ToolResponse response = tool.execute(asked("Parcel", "Route", "sender", "receiver"));

        assertTrue(response.isSuccess(), () -> "the extraction was refused: " + detail(response));
        String route = flat("Route.java");
        String parcel = flat("Parcel.java");
        assertAll(
            () -> assertEquals("record", data(response).get("extractedAs"), detail(response)),
            () -> assertTrue(route.contains("record Route(String sender, String receiver)"), "the components are not in the order the fields were declared: " + route),
            () -> assertTrue(parcel.contains("this.route = new Route(sender, receiver); this.grams = grams; }"),
                "the record is not built once, each value at its own component, with the other assignment kept: " + parcel),
            () -> assertTrue(parcel.contains("this(sender, \"nobody\", 0);"), "the constructor that hands on was changed: " + parcel),
            () -> assertEquals(0, compileErrors("Parcel.java"), "the old class does not compile: " + parcel));
    }

    @Test
    @DisplayName("values checked on the way in, assigned in the order declared: the checks move into the one construction, in that order")
    void computedValuesInTheOrderDeclared() throws Exception {
        ToolResponse response = tool.execute(asked("Customer", "Contact", "name", "email"));

        assertTrue(response.isSuccess(), () -> "the extraction was refused: " + detail(response));
        String customer = flat("Customer.java");
        assertAll(
            () -> assertEquals("record", data(response).get("extractedAs"), detail(response)),
            () -> assertTrue(flat("Contact.java").contains("record Contact(String name, String email)"), "no record of the two moved fields"),
            () -> assertTrue(customer.contains("this.contact = new Contact(Objects.requireNonNull(name), email.trim());"),
                "the two checks are not the two arguments of the one construction, in their order: " + customer),
            () -> assertEquals(0, compileErrors("Customer.java"), "the old class does not compile: " + customer));
    }

    @Test
    @DisplayName("on a class these tests did not write (the Sprint 15 fixture PointData, a second class in another class's file): a record, built once")
    void aFixtureClassNotWrittenForThisEndsInARecord() throws Exception {
        Path fixtureFile = service.getProjectRoot().resolve("src/main/java/com/example/RecordSealedTargets.java");
        ObjectNode args = mapper.createObjectNode();
        args.put("kind", "class");
        args.put("typeName", "com.example.PointData");
        args.put("newTypeName", "Coordinates");
        args.putArray("fields").add("x").add("y");

        ToolResponse response = tool.execute(args);

        assertTrue(response.isSuccess(), () -> "the extraction was refused: " + detail(response));
        String holder = Files.readString(fixtureFile, StandardCharsets.UTF_8).replaceAll("\\s+", " ");
        String record = Files.readString(fixtureFile.resolveSibling("Coordinates.java"), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
        assertAll(
            () -> assertEquals("record", data(response).get("extractedAs"), "no record, and the answer's reason is: " + data(response).get("whyNotARecord")),
            () -> assertTrue(record.contains("record Coordinates(int x, int y)"), "the new file is not the record of the two fields: " + record),
            () -> assertTrue(holder.contains("this.coordinates = new Coordinates(x, y);"), "PointData does not build the record once: " + holder),
            () -> assertTrue(holder.contains("return coordinates.x();") && holder.contains("return coordinates.y();"),
                "PointData's getters do not read the record: " + holder),
            () -> assertEquals(Boolean.TRUE, data(response).get("compileVerified"), detail(response)));
    }

    /** What every class that must not end in a record owes: it is extracted as the class it always was, it compiles, and the answer says why. */
    private void extractedAsAClassBecause(String from, String newTypeName, String aSetter, String reasonNames, String... fields) throws Exception {
        ToolResponse response = tool.execute(asked(from, newTypeName, fields));

        assertTrue(response.isSuccess(), () -> "the extraction was refused, and it worked before this change: " + detail(response));
        String extracted = flat(newTypeName + ".java");
        String reason = String.valueOf(data(response).get("whyNotARecord"));
        assertAll(
            () -> assertEquals("class", data(response).get("extractedAs"), "a record was claimed: " + detail(response)),
            () -> assertTrue(extracted.contains("class " + newTypeName) && extracted.contains(aSetter), "the extracted class is not the bean with its setters: " + extracted),
            () -> assertTrue(reason.contains(reasonNames), "the answer does not say why no record was written (wanted '" + reasonNames + "'): " + reason),
            () -> assertEquals(0, compileErrors(from + ".java"), "the old class does not compile: " + flat(from + ".java")),
            () -> assertEquals(0, compileErrors(newTypeName + ".java"), "the extracted class does not compile: " + extracted));
    }

    @Test
    @DisplayName("NOT a record: a value that reads the object being built")
    void aValueThatReadsTheObjectBeingBuiltKeepsTheClass() throws Exception {
        extractedAsAClassBecause("Invoice", "Amounts", "setGross", "reads the object being built", "net", "gross");
    }

    @Test
    @DisplayName("NOT a record: a call between the assignments of the moved fields")
    void aCallBetweenTheAssignmentsKeepsTheClass() throws Exception {
        extractedAsAClassBecause("Order", "Totals", "setTotal", "audit()", "id", "total");
    }

    @Test
    @DisplayName("NOT a record: a moved field that has its value where it is declared")
    void aFieldWithAValueWhereItIsDeclaredKeepsTheClass() throws Exception {
        // Measured: JDT gives Load a constructor for that value and Crate passes it where it declares its Load, so no constructor of
        // Crate settles it. The words wanted are the ones only that case prints, with the construction quoted.
        extractedAsAClassBecause("Crate", "Load", "setAmount", "had its value at its declaration", "unit", "amount");
    }

    @Test
    @DisplayName("NOT a record: computed values assigned in another order than the fields are declared")
    void computedValuesInAnotherOrderKeepTheClass() throws Exception {
        extractedAsAClassBecause("Member", "Identity", "setEmail", "another order", "name", "email");
    }

    @Test
    @DisplayName("NOT a record: fields that are not final give the class Extract Class always gave, and the answer names them")
    void fieldsThatAreNotFinalKeepTheClass() throws Exception {
        extractedAsAClassBecause("Basket", "Tag", "setNote", "not final", "owner", "note");
    }

    @Test
    @DisplayName("a staged extraction is the one change of the class, changes no file, and says the record needs it applied")
    void aStagedExtractionSaysTheRecordNeedsItApplied() throws Exception {
        String before = Files.readString(pkg.resolve("Shipment.java"), StandardCharsets.UTF_8);

        ToolResponse response = tool.execute(asked("Shipment", "Address", "street", "city").put("auto_apply", false));

        assertTrue(response.isSuccess(), () -> "the staging was refused: " + detail(response));
        assertAll(
            () -> assertEquals(Boolean.FALSE, data(response).get("applied"), detail(response)),
            () -> assertNotNull(data(response).get("changeId"), "a staged change owes its id: " + detail(response)),
            () -> assertEquals("class", data(response).get("extractedAs"), detail(response)),
            () -> assertTrue(String.valueOf(data(response).get("whyNotARecord")).contains("auto_apply"),
                "the answer does not say that the record is written only when the change is applied at once: " + detail(response)),
            () -> assertEquals(before, Files.readString(pkg.resolve("Shipment.java"), StandardCharsets.UTF_8), "a staged change wrote the file"),
            () -> assertFalse(Files.exists(pkg.resolve("Address.java")), "a staged change created the new file"));
    }
}
