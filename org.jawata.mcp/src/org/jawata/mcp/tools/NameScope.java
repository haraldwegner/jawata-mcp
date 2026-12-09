package org.jawata.mcp.tools;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.core.Flags;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.ImportDeclaration;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.SimpleType;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
import org.eclipse.text.edits.TextEdit;

/**
 * What a simple name means in one Java file, answered from the compiler's bindings (28hb-169, architect F3).
 *
 * <p>organize_imports used to keep its own model of Java's name scoping beside the compiler's: string
 * helpers for "does the superclass supply this nested type", line cutting for "this import cannot compile",
 * a fail-open visibility filter. This object answers the two questions that model stood for, once:</p>
 * <ul>
 *   <li>{@link #suppliesByInheritance}: is the name already in scope because a type of the file declares or
 *       inherits a member type of that name? Then the name needs no import.</li>
 *   <li>{@link #mayImport}: may this file name that type in an import? The type and every type enclosing it
 *       must be accessible from the file's package.</li>
 * </ul>
 *
 * <p>The first question is asked of the text the organize edit would produce, parsed with bindings, because
 * the file as written may not yet import its superclass.</p>
 */
public final class NameScope {

    private final ICompilationUnit cu;
    private final String source;
    private CompilationUnit organized;

    private NameScope(ICompilationUnit cu, String source) {
        this.cu = cu;
        this.source = source;
    }

    /** The scope of the file as it stands now. */
    public static NameScope of(ICompilationUnit cu) throws JavaModelException {
        return new NameScope(cu, cu.getSource());
    }

    /** The scope of the file as it stands after {@code edit}; a null edit leaves it as it stands. */
    public static NameScope afterEdit(ICompilationUnit cu, TextEdit edit)
            throws JavaModelException, BadLocationException {
        Document preview = new Document(cu.getSource());
        if (edit != null) {
            edit.copy().apply(preview);
        }
        return new NameScope(cu, preview.get());
    }

    /**
     * Whether {@code importedName} (fully qualified) is an import this file must not receive: the simple name
     * is already supplied by an inherited member type, or the type is not one the file may name.
     */
    public boolean refuses(String importedName) throws JavaModelException {
        if (suppliesByInheritance(importedName.substring(importedName.lastIndexOf('.') + 1))) {
            return true;
        }
        IType type = cu.getJavaProject().findType(importedName);
        return type != null && !mayImport(type);
    }

    /**
     * Whether every use of {@code simpleName} as a type in this file sits inside a type body that declares or
     * inherits an accessible member type of that name. False when the name is not used.
     */
    public boolean suppliesByInheritance(String simpleName) {
        List<SimpleName> uses = new ArrayList<>();
        unit().accept(new ASTVisitor() {
            @Override
            public boolean visit(ImportDeclaration node) {
                return false;
            }

            @Override
            public boolean visit(SimpleName node) {
                if (node.getIdentifier().equals(simpleName) && !node.isDeclaration()
                        && (node.getParent() instanceof SimpleType || node.resolveBinding() instanceof ITypeBinding)) {
                    uses.add(node);
                }
                return false;
            }
        });
        return !uses.isEmpty() && uses.stream().allMatch(use -> suppliedAt(use, simpleName));
    }

    /**
     * Whether this file may name {@code type} in an import: the type and each type enclosing it is public
     * (or the member of an interface), or not private and in the file's own package.
     */
    public boolean mayImport(IType type) throws JavaModelException {
        String here = cu.getParent().getElementName();
        for (IType level = type; level != null; level = level.getDeclaringType()) {
            if (!nameableFrom(level, here)) {
                return false;
            }
        }
        return true;
    }

    private static boolean nameableFrom(IType level, String here) throws JavaModelException {
        int flags = level.getFlags();
        IType outer = level.getDeclaringType();
        if (Flags.isPublic(flags) || (outer != null && outer.isInterface())) {
            return true;
        }
        return !Flags.isPrivate(flags) && level.getPackageFragment().getElementName().equals(here);
    }

    private CompilationUnit unit() {
        if (organized == null) {
            ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
            parser.setKind(ASTParser.K_COMPILATION_UNIT);
            parser.setProject(cu.getJavaProject());
            parser.setUnitName(cu.getElementName());
            parser.setSource(source.toCharArray());
            parser.setResolveBindings(true);
            parser.setBindingsRecovery(true);
            organized = (CompilationUnit) parser.createAST(null);
        }
        return organized;
    }

    /** Whether a type body around {@code use} (the use itself inside its body declarations) supplies the name. */
    private boolean suppliedAt(SimpleName use, String simpleName) {
        ASTNode child = use;
        for (ASTNode parent = use.getParent(); parent != null; child = parent, parent = parent.getParent()) {
            if (parent instanceof AbstractTypeDeclaration declaration
                    && child.getLocationInParent() == declaration.getBodyDeclarationsProperty()
                    && memberTypeOf(declaration.resolveBinding(), simpleName, true)) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code type} declares (when {@code own}) or inherits through its supertypes a member type of that name. */
    private boolean memberTypeOf(ITypeBinding type, String simpleName, boolean own) {
        if (type == null) {
            return false;
        }
        ITypeBinding declared = type.getTypeDeclaration();
        for (ITypeBinding member : declared.getDeclaredTypes()) {
            if (member.getName().equals(simpleName) && (own || inheritable(member, declared))) {
                return true;
            }
        }
        if (memberTypeOf(declared.getSuperclass(), simpleName, false)) {
            return true;
        }
        for (ITypeBinding implemented : declared.getInterfaces()) {
            if (memberTypeOf(implemented, simpleName, false)) {
                return true;
            }
        }
        return false;
    }

    /** A member type reaches a subtype when it is not private, and not package-private from another package. */
    private boolean inheritable(ITypeBinding member, ITypeBinding owner) {
        int flags = member.getModifiers();
        if (Modifier.isPublic(flags) || Modifier.isProtected(flags) || owner.isInterface()) {
            return true;
        }
        return !Modifier.isPrivate(flags) && owner.getPackage() != null
            && owner.getPackage().getName().equals(cu.getParent().getElementName());
    }
}
