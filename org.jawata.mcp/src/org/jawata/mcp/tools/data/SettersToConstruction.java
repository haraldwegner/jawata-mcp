package org.jawata.mcp.tools.data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IFile;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.ISourceRange;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.AnonymousClassDeclaration;
import org.eclipse.jdt.core.dom.Assignment;
import org.eclipse.jdt.core.dom.Block;
import org.eclipse.jdt.core.dom.BooleanLiteral;
import org.eclipse.jdt.core.dom.CharacterLiteral;
import org.eclipse.jdt.core.dom.ClassInstanceCreation;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.ConstructorInvocation;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.ExpressionStatement;
import org.eclipse.jdt.core.dom.FieldAccess;
import org.eclipse.jdt.core.dom.FieldDeclaration;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.LambdaExpression;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.MethodReference;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.NodeFinder;
import org.eclipse.jdt.core.dom.NullLiteral;
import org.eclipse.jdt.core.dom.NumberLiteral;
import org.eclipse.jdt.core.dom.ParenthesizedExpression;
import org.eclipse.jdt.core.dom.PostfixExpression;
import org.eclipse.jdt.core.dom.PrefixExpression;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.Statement;
import org.eclipse.jdt.core.dom.StringLiteral;
import org.eclipse.jdt.core.dom.SuperFieldAccess;
import org.eclipse.jdt.core.dom.SuperMethodInvocation;
import org.eclipse.jdt.core.dom.TextBlock;
import org.eclipse.jdt.core.dom.ThisExpression;
import org.eclipse.jdt.core.dom.TypeDeclaration;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jdt.core.search.SearchMatch;
import org.eclipse.jface.text.Document;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.text.edits.TextEdit;
import org.jawata.core.IJdtService;
import org.jawata.mcp.change.ChangeEngine;
import org.jawata.mcp.tools.shared.FormatterOptions;

/**
 * An object a class builds EMPTY where it declares the field, and fills through setters in its constructors, is built ONCE in each
 * constructor from the values the setters were given; the built class takes them in a constructor, loses its setters and its empty
 * constructor, and its fields become final.
 *
 * <p>28h z150. This is the step between {@code extract kind=class} and {@code data kind=class_to_record}. JDT's Extract Class writes
 * exactly the first shape for FINAL fields (measured 2026-12-07: {@code private Address address = new Address();} and
 * {@code this.address.setStreet(street);} in the constructor), which makes values changeable that never were, and JDT's conversion to a
 * record refuses a class with a setter. After this step the built class is a value and the conversion takes it.</p>
 *
 * <h2>When it declines, and why each case</h2>
 *
 * <p>Building the object once moves the moment its values are computed and the moment the holder's field is set. That is only the same
 * program where nothing can tell the difference, so everything else declines with the case named, and the caller keeps the class with
 * its setters:</p>
 * <ul>
 *   <li>a setter call that is no direct statement of one of the holder's constructors (a branch, a loop, an initializer block, another
 *       method, another file): the value is then not settled once at construction;</li>
 *   <li>a constructor that gives a field twice or not at all;</li>
 *   <li>a value that reads the object being built ({@code this}, an own field, an own method, a lambda): the object holds no built
 *       part until every value is there;</li>
 *   <li>PLAIN values (a literal, a parameter or local never assigned again) may stand in any order and with plain field assignments
 *       between them, because such statements can be exchanged freely; anything else between them declines;</li>
 *   <li>COMPUTED values must be assigned one after the other in the order the fields are declared, because that is the order the one
 *       construction computes them in;</li>
 *   <li>a value given where a field is declared, whether the built class's own field carries it or the holder passes it where it
 *       declares the object: it is given before any constructor runs, so it is no part of what a constructor settles.</li>
 * </ul>
 *
 * <p>NOT COVERED, and said here because the compile gate cannot see it: a method that the constructor's caller reaches through a
 * leaked {@code this} before the constructor has run read the field's default before, and meets no built object now. A final field
 * read before its constructor assigned it is that same defect in the code as it was.</p>
 */
public final class SettersToConstruction {

    /** References are enumerated, never sampled: a setter with this many is declined. */
    private static final int MAX_REFERENCES = 1000;

    /** The change, or the reason none was made. Exactly one of the two is non-null. */
    public record Prepared(Change change, String declined) {

        static Prepared declined(String why) {
            return new Prepared(null, why);
        }
    }

    /** One field of the built class, with the setter that gives it its value. */
    private record Component(String name, FieldDeclaration declaration, MethodDeclaration setter) {
    }

    private final IJdtService service;
    private final ICompilationUnit holderUnit;
    private final ICompilationUnit builtUnit;
    private final String holderSource;
    private final String builtSource;
    private final CompilationUnit holderAst;
    private final CompilationUnit builtAst;
    private final TypeDeclaration holderType;
    private final TypeDeclaration builtType;
    private final String referenceField;
    private final List<Component> components = new ArrayList<>();
    /** Per constructor of the holder: field name to the statement that gives it, in the order the statements stand. */
    private final Map<MethodDeclaration, Map<String, ExpressionStatement>> assignedIn = new LinkedHashMap<>();

    private SettersToConstruction(IJdtService service, ICompilationUnit holderUnit, ICompilationUnit builtUnit, CompilationUnit holderAst,
                                  CompilationUnit builtAst, TypeDeclaration holderType, TypeDeclaration builtType, String referenceField)
            throws Exception {
        this.service = service;
        this.holderUnit = holderUnit;
        this.builtUnit = builtUnit;
        this.holderSource = holderUnit.getSource();
        this.builtSource = builtUnit.getSource();
        this.holderAst = holderAst;
        this.builtAst = builtAst;
        this.holderType = holderType;
        this.builtType = builtType;
        this.referenceField = referenceField;
    }

    /**
     * Reads both classes as they stand now and builds the change, without performing it.
     *
     * @param holder         the class that holds the object in {@code referenceField} and fills it in its constructors
     * @param built          the class of that object, in its own file or nested in the holder's
     * @param referenceField the holder's field
     */
    public static Prepared prepare(IJdtService service, IType holder, IType built, String referenceField) throws Exception {
        ICompilationUnit holderUnit = holder.getCompilationUnit();
        ICompilationUnit builtUnit = built.getCompilationUnit();
        if (holderUnit == null || builtUnit == null) {
            return Prepared.declined("one of " + holder.getElementName() + " and " + built.getElementName() + " has no source in this workspace");
        }
        CompilationUnit holderAst = RemoveSettingMethodTool.parse(holderUnit);
        CompilationUnit builtAst = holderUnit.equals(builtUnit) ? holderAst : RemoveSettingMethodTool.parse(builtUnit);
        TypeDeclaration holderType = classDeclaration(holderAst, holder);
        TypeDeclaration builtType = classDeclaration(builtAst, built);
        if (holderType == null || builtType == null) {
            return Prepared.declined("one of " + holder.getElementName() + " and " + built.getElementName() + " is no class declared in its source file");
        }
        SettersToConstruction step = new SettersToConstruction(service, holderUnit, builtUnit, holderAst, builtAst, holderType, builtType, referenceField);
        String why = step.whyNot();
        return why != null ? Prepared.declined(why) : new Prepared(step.change(), null);
    }

    /** The first case that declines, in words for the caller, or null when the object can be built once. */
    private String whyNot() throws Exception {
        String why = whyNotTheReference();
        if (why == null) {
            why = readTheBuiltClass();
        }
        if (why == null) {
            why = readTheSetterCalls();
        }
        if (why != null) {
            return why;
        }
        List<MethodDeclaration> constructors = constructorsOf(holderType);
        if (constructors.isEmpty()) {
            return holderName() + " declares no constructor, so nothing gives the moved fields their values";
        }
        for (MethodDeclaration constructor : constructors) {
            Map<String, ExpressionStatement> assigned = assignedIn.get(constructor);
            if (assigned == null) {
                if (!handsOn(constructor)) {
                    return "a constructor of " + holderName() + " gives none of " + names() + " a value";
                }
                continue;
            }
            if (assigned.size() != components.size()) {
                List<String> missing = new ArrayList<>(names());
                missing.removeAll(assigned.keySet());
                return "a constructor of " + holderName() + " gives " + missing + " no value";
            }
            why = whyNotOnceIn(constructor, assigned);
            if (why != null) {
                return why;
            }
        }
        return null;
    }

    /** The built class's fields with their setters; declines a field with a value of its own, a field without a setter, a constructor with parameters. */
    private String readTheBuiltClass() {
        for (FieldDeclaration declaration : builtType.getFields()) {
            if (Modifier.isStatic(declaration.getModifiers())) {
                continue;
            }
            if (declaration.fragments().size() != 1) {
                return builtName() + " declares several fields in one declaration";
            }
            VariableDeclarationFragment fragment = (VariableDeclarationFragment) declaration.fragments().get(0);
            String name = fragment.getName().getIdentifier();
            if (fragment.getInitializer() != null) {
                return "'" + name + "' has its value where it is declared (" + text(builtSource, fragment.getInitializer())
                    + "), and a record's component is given when the record is built";
            }
            MethodDeclaration setter = null;
            for (MethodDeclaration method : builtType.getMethods()) {
                IVariableBinding assigns = RemoveSettingMethodTool.assignedField(method);
                if (assigns != null && assigns.getName().equals(name)) {
                    setter = method;
                }
            }
            if (setter == null || setter.resolveBinding() == null) {
                return "'" + name + "' of " + builtName() + " has no setter, so nothing shows where its value comes from";
            }
            components.add(new Component(name, declaration, setter));
        }
        if (components.isEmpty()) {
            return builtName() + " has no field";
        }
        for (MethodDeclaration method : builtType.getMethods()) {
            if (method.isConstructor() && !method.parameters().isEmpty()) {
                return builtName() + " has a constructor with parameters already";
            }
        }
        return null;
    }

    /**
     * Every call of one of the setters: each must be a direct statement of a constructor of the holder, on the holder's own field.
     *
     * <p>The holder's file is read from its syntax tree, so nothing in it is missed. Other files are asked of the search, and one call
     * there declines: the value is then set by somebody who is not building the holder.</p>
     */
    private String readTheSetterCalls() throws Exception {
        Map<String, String> fieldOfSetter = new LinkedHashMap<>();
        for (Component component : components) {
            fieldOfSetter.put(component.setter().resolveBinding().getKey(), component.name());
            IJavaElement setter = component.setter().resolveBinding().getJavaElement();
            if (setter == null) {
                return "the setter of '" + component.name() + "' could not be found in the workspace";
            }
            List<SearchMatch> references = service.getSearchService().findAllReferences(setter, MAX_REFERENCES);
            if (references.size() >= MAX_REFERENCES) {
                return "the setter of '" + component.name() + "' has at least " + MAX_REFERENCES + " callers, which is where the search stops counting";
            }
            for (SearchMatch reference : references) {
                if (reference.getResource() != null && !reference.getResource().equals(holderUnit.getResource())
                        && !reference.getResource().equals(builtUnit.getResource())) {
                    return "'" + component.name() + "' is also set from " + reference.getResource().getName() + ", which is not " + holderName();
                }
            }
        }
        List<MethodInvocation> calls = new ArrayList<>();
        holderAst.accept(new ASTVisitor() {
            @Override
            public boolean visit(MethodInvocation call) {
                IMethodBinding called = call.resolveMethodBinding();
                if (called != null && fieldOfSetter.containsKey(called.getMethodDeclaration().getKey())) {
                    calls.add(call);
                }
                return true;
            }
        });
        for (MethodInvocation call : calls) {
            String field = fieldOfSetter.get(call.resolveMethodBinding().getMethodDeclaration().getKey());
            if (!(call.getParent() instanceof ExpressionStatement statement) || !(statement.getParent() instanceof Block body)
                    || !(body.getParent() instanceof MethodDeclaration constructor) || !constructor.isConstructor()
                    || constructor.getParent() != holderType || !isTheReference(call.getExpression())) {
                return "'" + field + "' is given a value outside the direct statements of a constructor of " + holderName() + " ("
                    + text(holderSource, call) + "), so it is not settled once when the object is built";
            }
            if (assignedIn.computeIfAbsent(constructor, each -> new LinkedHashMap<>()).put(field, statement) != null) {
                return "a constructor of " + holderName() + " gives '" + field + "' a value twice";
            }
        }
        return null;
    }

    /** Why this constructor's setter statements cannot become one construction, or null when they can. See the class text for the rule. */
    private String whyNotOnceIn(MethodDeclaration constructor, Map<String, ExpressionStatement> assigned) {
        List<?> statements = constructor.getBody().statements();
        List<String> order = new ArrayList<>(assigned.keySet());
        int first = statements.indexOf(assigned.get(order.get(0)));
        int last = statements.indexOf(assigned.get(order.get(order.size() - 1)));
        boolean plain = true;
        for (Map.Entry<String, ExpressionStatement> each : assigned.entrySet()) {
            Expression value = valueOf(each.getValue());
            if (readsTheObjectBeingBuilt(value)) {
                return "the value given to '" + each.getKey() + "' reads the object being built (" + text(holderSource, value)
                    + "), and that object holds no " + builtName() + " until every value is there";
            }
            plain &= isPlain(value, constructor);
        }
        if (plain) {
            for (int i = first + 1; i < last; i++) {
                Statement between = (Statement) statements.get(i);
                if (!assigned.containsValue(between) && !isAPlainFieldAssignment(between, constructor)) {
                    return "between the assignments of " + names() + " stands '" + text(holderSource, between)
                        + "', and what that statement sees of the half-built object cannot be told from the constructor";
                }
            }
            return null;
        }
        if (last - first + 1 != assigned.size()) {
            return names() + " get computed values and another statement stands between their assignments, so building " + builtName()
                + " once would compute a value earlier or later than now";
        }
        if (!order.equals(names())) {
            return names() + " get computed values and are assigned in another order (" + order + ") than they are declared, so building "
                + builtName() + " once would compute the values in another order";
        }
        return null;
    }

    /** The two files' edits as one change. Only called once {@link #whyNot()} answered null. */
    private Change change() throws Exception {
        boolean oneFile = holderAst == builtAst;
        ASTRewrite inHolder = ASTRewrite.create(holderAst.getAST());
        ASTRewrite inBuilt = oneFile ? inHolder : ASTRewrite.create(builtAst.getAST());

        VariableDeclarationFragment reference = reference();
        FieldDeclaration referenceDeclaration = (FieldDeclaration) reference.getParent();
        String builtTypeText = text(holderSource, ((ClassInstanceCreation) reference.getInitializer()).getType());
        inHolder.set(reference, VariableDeclarationFragment.INITIALIZER_PROPERTY, null, null);
        if (!Modifier.isFinal(referenceDeclaration.getModifiers())) {
            inHolder.getListRewrite(referenceDeclaration, FieldDeclaration.MODIFIERS2_PROPERTY)
                .insertLast(holderAst.getAST().newModifier(Modifier.ModifierKeyword.FINAL_KEYWORD), null);
        }
        for (Map<String, ExpressionStatement> assigned : assignedIn.values()) {
            List<String> values = new ArrayList<>();
            for (Component component : components) {
                values.add(text(holderSource, valueOf(assigned.get(component.name()))));
            }
            boolean theFirst = true;
            for (ExpressionStatement statement : assigned.values()) {
                if (theFirst) {
                    inHolder.replace(statement, inHolder.createStringPlaceholder("this." + referenceField + " = new " + builtTypeText + "("
                        + String.join(", ", values) + ");", ASTNode.EXPRESSION_STATEMENT), null);
                    theFirst = false;
                } else {
                    inHolder.remove(statement, null);
                }
            }
        }

        List<String> parameters = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        for (Component component : components) {
            if (!Modifier.isFinal(component.declaration().getModifiers())) {
                inBuilt.getListRewrite(component.declaration(), FieldDeclaration.MODIFIERS2_PROPERTY)
                    .insertLast(builtAst.getAST().newModifier(Modifier.ModifierKeyword.FINAL_KEYWORD), null);
            }
            inBuilt.remove(component.setter(), null);
            parameters.add(text(builtSource, component.declaration().getType()) + " " + component.name());
            body.append("    this.").append(component.name()).append(" = ").append(component.name()).append(";\n");
        }
        for (MethodDeclaration constructor : constructorsOf(builtType)) {
            inBuilt.remove(constructor, null);
        }
        int modifiers = builtType.getModifiers();
        String visibility = Modifier.isPublic(modifiers) ? "public " : Modifier.isProtected(modifiers) ? "protected "
            : Modifier.isPrivate(modifiers) ? "private " : "";
        inBuilt.getListRewrite(builtType, TypeDeclaration.BODY_DECLARATIONS_PROPERTY).insertAfter(
            inBuilt.createStringPlaceholder(visibility + builtName() + "(" + String.join(", ", parameters) + ") {\n" + body + "}",
                ASTNode.METHOD_DECLARATION),
            components.get(components.size() - 1).declaration(), null);

        Map<IFile, List<TextEdit>> byFile = new LinkedHashMap<>();
        byFile.put((IFile) holderUnit.getResource(),
            List.of(inHolder.rewriteAST(new Document(holderSource), FormatterOptions.forGeneratedCode(holderAst))));
        if (!oneFile) {
            byFile.put((IFile) builtUnit.getResource(),
                List.of(inBuilt.rewriteAST(new Document(builtSource), FormatterOptions.forGeneratedCode(builtAst))));
        }
        return ChangeEngine.fromFileEdits("build " + builtName() + " once in the constructors of " + holderName(), byFile);
    }

    /**
     * Why the holder's field is not what this step starts from, or null when it is: one field, holding a new, empty object.
     *
     * <p>Built WITH a value there is its own case, and the one JDT's Extract Class writes for a moved field that had its value where
     * it was declared (measured 2026-12-07: the new class gets a constructor for that value and the holder passes it at the
     * declaration). Such a value is given before any constructor runs, so it is no part of what a constructor settles.</p>
     */
    private String whyNotTheReference() {
        VariableDeclarationFragment field = reference();
        if (field == null || ((FieldDeclaration) field.getParent()).fragments().size() != 1
                || !(field.getInitializer() instanceof ClassInstanceCreation creation) || creation.getAnonymousClassDeclaration() != null
                || creation.getExpression() != null) {
            return holderName() + "." + referenceField + " is not a single field holding a new " + builtName();
        }
        if (!creation.arguments().isEmpty()) {
            return "a moved field had its value at its declaration, so " + holderName() + " builds its " + builtName() + " there with that"
                + " value (" + text(holderSource, creation) + ") and not in a constructor, from the constructor's values";
        }
        return null;
    }

    /** The holder's field of the given name, whatever it holds; null when there is none. */
    private VariableDeclarationFragment reference() {
        for (FieldDeclaration declaration : holderType.getFields()) {
            for (Object each : declaration.fragments()) {
                VariableDeclarationFragment fragment = (VariableDeclarationFragment) each;
                if (fragment.getName().getIdentifier().equals(referenceField)) {
                    return fragment;
                }
            }
        }
        return null;
    }

    /** Is this receiver the holder's own reference field, written {@code address} or {@code this.address}? */
    private boolean isTheReference(Expression receiver) {
        IBinding named = switch (receiver) {
            case SimpleName name -> name.resolveBinding();
            case FieldAccess access when access.getExpression() instanceof ThisExpression own && own.getQualifier() == null -> access.resolveFieldBinding();
            case null, default -> null;
        };
        ITypeBinding holder = holderType.resolveBinding();
        return named instanceof IVariableBinding variable && variable.isField() && variable.getName().equals(referenceField)
            && holder != null && variable.getDeclaringClass() != null && holder.isEqualTo(variable.getDeclaringClass().getErasure());
    }

    /**
     * Could this value see the object under construction? Anything that names it or may run its code: {@code this}, {@code super},
     * an instance field, a call without a receiver that is not static, a lambda, a method reference, a class body, an inner class.
     * A call whose target the compiler did not resolve counts as well: what is not known is not assumed harmless.
     */
    private static boolean readsTheObjectBeingBuilt(Expression value) {
        boolean[] reads = new boolean[1];
        value.accept(new ASTVisitor() {
            @Override
            public void preVisit(ASTNode node) {
                reads[0] |= node instanceof ThisExpression || node instanceof SuperFieldAccess || node instanceof SuperMethodInvocation
                    || node instanceof LambdaExpression || node instanceof MethodReference || node instanceof AnonymousClassDeclaration;
            }

            @Override
            public boolean visit(SimpleName name) {
                reads[0] |= name.resolveBinding() instanceof IVariableBinding variable && variable.isField()
                    && !Modifier.isStatic(variable.getModifiers());
                return true;
            }

            @Override
            public boolean visit(MethodInvocation call) {
                IMethodBinding called = call.resolveMethodBinding();
                reads[0] |= called == null || (call.getExpression() == null && !Modifier.isStatic(called.getModifiers()));
                return true;
            }

            @Override
            public boolean visit(ClassInstanceCreation creation) {
                ITypeBinding created = creation.resolveTypeBinding();
                reads[0] |= created == null || (created.isNested() && !Modifier.isStatic(created.getModifiers()));
                return true;
            }
        });
        return reads[0];
    }

    /** A value that is the same wherever in the constructor it is read: a literal, or a parameter or local nothing assigns again. */
    private static boolean isPlain(Expression value, MethodDeclaration constructor) {
        return switch (value) {
            case ParenthesizedExpression inner -> isPlain(inner.getExpression(), constructor);
            case NumberLiteral number -> true;
            case StringLiteral string -> true;
            case TextBlock block -> true;
            case CharacterLiteral character -> true;
            case BooleanLiteral flag -> true;
            case NullLiteral nothing -> true;
            case SimpleName name -> name.resolveBinding() instanceof IVariableBinding variable && !variable.isField()
                && !isAssignedAgain(variable, constructor);
            default -> false;
        };
    }

    private static boolean isAssignedAgain(IVariableBinding variable, MethodDeclaration constructor) {
        boolean[] assigned = new boolean[1];
        constructor.getBody().accept(new ASTVisitor() {
            private boolean isIt(Expression target) {
                return target instanceof SimpleName name && name.resolveBinding() != null && name.resolveBinding().isEqualTo(variable);
            }

            @Override
            public boolean visit(Assignment assignment) {
                assigned[0] |= isIt(assignment.getLeftHandSide());
                return true;
            }

            @Override
            public boolean visit(PrefixExpression change) {
                assigned[0] |= isIt(change.getOperand()) && (change.getOperator() == PrefixExpression.Operator.INCREMENT
                    || change.getOperator() == PrefixExpression.Operator.DECREMENT);
                return true;
            }

            @Override
            public boolean visit(PostfixExpression change) {
                assigned[0] |= isIt(change.getOperand());
                return true;
            }
        });
        return assigned[0];
    }

    /** {@code this.grams = grams;}: a field of the holder given a plain value, which reads nothing and can stand anywhere. */
    private static boolean isAPlainFieldAssignment(Statement statement, MethodDeclaration constructor) {
        if (!(statement instanceof ExpressionStatement expression) || !(expression.getExpression() instanceof Assignment assignment)
                || assignment.getOperator() != Assignment.Operator.ASSIGN) {
            return false;
        }
        IBinding target = switch (assignment.getLeftHandSide()) {
            case SimpleName name -> name.resolveBinding();
            case FieldAccess access when access.getExpression() instanceof ThisExpression -> access.resolveFieldBinding();
            default -> null;
        };
        return target instanceof IVariableBinding field && field.isField() && isPlain(assignment.getRightHandSide(), constructor);
    }

    /** The one argument of a setter call statement. */
    private static Expression valueOf(ExpressionStatement setterCall) {
        return (Expression) ((MethodInvocation) setterCall.getExpression()).arguments().get(0);
    }

    /** Does this constructor hand on to another of its class with {@code this(...)}? Then it gives no field a value itself. */
    private static boolean handsOn(MethodDeclaration constructor) {
        List<?> statements = constructor.getBody().statements();
        return !statements.isEmpty() && statements.get(0) instanceof ConstructorInvocation;
    }

    private static List<MethodDeclaration> constructorsOf(TypeDeclaration type) {
        List<MethodDeclaration> found = new ArrayList<>();
        for (MethodDeclaration method : type.getMethods()) {
            if (method.isConstructor()) {
                found.add(method);
            }
        }
        return found;
    }

    /** The class declaration of this type in the tree of its file, or null when it is an interface, an enum or a record. */
    private static TypeDeclaration classDeclaration(CompilationUnit ast, IType type) throws Exception {
        ISourceRange name = type.getNameRange();
        ASTNode node = NodeFinder.perform(ast, name.getOffset(), name.getLength());
        while (node != null && !(node instanceof TypeDeclaration)) {
            node = node.getParent();
        }
        return node instanceof TypeDeclaration declaration && !declaration.isInterface() ? declaration : null;
    }

    private static String text(String source, ASTNode node) {
        return source.substring(node.getStartPosition(), node.getStartPosition() + node.getLength());
    }

    private List<String> names() {
        List<String> names = new ArrayList<>();
        for (Component component : components) {
            names.add(component.name());
        }
        return names;
    }

    private String holderName() {
        return holderType.getName().getIdentifier();
    }

    private String builtName() {
        return builtType.getName().getIdentifier();
    }
}
