package org.jawata.mcp.tools.smell;

import org.eclipse.jdt.core.dom.IAnnotationBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.SingleVariableDeclaration;
import org.jawata.mcp.tools.GetDiRegistrationsTool;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class FrameworkTypes {

    private static final List<String> PACKAGES = List.of(
        "org.springframework.aop.",
        "org.springframework.aot.",
        "org.springframework.beans.",
        "org.springframework.boot.",
        "org.springframework.cache.",
        "org.springframework.context.",
        "org.springframework.core.",
        "org.springframework.data.",
        "org.springframework.http.",
        "org.springframework.jdbc.",
        "org.springframework.messaging.",
        "org.springframework.orm.",
        "org.springframework.scheduling.",
        "org.springframework.security.",
        "org.springframework.stereotype.",
        "org.springframework.transaction.",
        "org.springframework.ui.",
        "org.springframework.validation.",
        "org.springframework.web.",
        "jakarta.servlet.",
        "javax.servlet.",
        "jakarta.persistence.",
        "javax.persistence.");

    private static final Set<String> PERSISTENCE_MODEL = Set.of(
        "jakarta.persistence.Entity",
        "jakarta.persistence.MappedSuperclass",
        "jakarta.persistence.Embeddable",
        "javax.persistence.Entity",
        "javax.persistence.MappedSuperclass",
        "javax.persistence.Embeddable");

    private static final Set<String> BOUND_PARAMETER = boundParameterAnnotations();

    private FrameworkTypes() {
    }

    static boolean isFrameworkType(String qualifiedName) {
        if (qualifiedName == null) {
            return false;
        }
        for (String prefix : PACKAGES) {
            if (qualifiedName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    static boolean isFrameworkType(ITypeBinding type) {
        if (type == null) {
            return false;
        }
        ITypeBinding erasure = type.getErasure();
        return erasure != null && isFrameworkType(erasure.getQualifiedName());
    }

    static boolean isInjected(SingleVariableDeclaration parameter) {
        IVariableBinding binding = parameter.resolveBinding();
        if (binding == null) {
            return false;
        }
        if (isFrameworkType(binding.getType())) {
            return true;
        }
        for (IAnnotationBinding annotation : binding.getAnnotations()) {
            if (annotation.getAnnotationType() != null
                && BOUND_PARAMETER.contains(annotation.getAnnotationType().getQualifiedName())) {
                return true;
            }
        }
        return false;
    }

    static boolean isContainerManaged(ITypeBinding type) {
        return hasAnyAnnotation(type, GetDiRegistrationsTool.stereotypeAnnotationNames());
    }

    static boolean isPersistenceModel(ITypeBinding type) {
        return hasAnyAnnotation(type, PERSISTENCE_MODEL);
    }

    private static boolean hasAnyAnnotation(ITypeBinding type, Set<String> names) {
        if (type == null) {
            return false;
        }
        for (IAnnotationBinding annotation : type.getAnnotations()) {
            if (annotation.getAnnotationType() != null
                && names.contains(annotation.getAnnotationType().getQualifiedName())) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> boundParameterAnnotations() {
        Set<String> names = new HashSet<>(GetDiRegistrationsTool.injectionAnnotationNames());
        for (String name : List.of("Value")) {
            names.add("org.springframework.beans.factory.annotation." + name);
        }
        for (String name : List.of("RequestParam", "PathVariable", "RequestBody", "RequestHeader",
                                   "ModelAttribute", "CookieValue", "RequestAttribute",
                                   "SessionAttribute", "RequestPart", "MatrixVariable")) {
            names.add("org.springframework.web.bind.annotation." + name);
        }
        return names;
    }
}
