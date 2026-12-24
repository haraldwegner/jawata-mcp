package org.jawata.mcp.java;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IField;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.search.IJavaSearchConstants;
import org.eclipse.jdt.core.search.SearchMatch;
import org.jawata.core.IJdtService;
import org.jawata.spi.lang.ReferenceScope;
import org.jawata.spi.lang.SymbolAddress;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolRef;
import org.jawata.spi.lang.SymbolRefs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Java's read-only symbol navigation over the model loaded at the moment of the ask. */
public final class JavaSymbolNavigation implements SymbolNavigation {

    private static final Logger log = LoggerFactory.getLogger(JavaSymbolNavigation.class);

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER = new com.fasterxml.jackson.databind.ObjectMapper();

    private final Supplier<IJdtService> model;
    private final JavaReferencesDoor door;

    public JavaSymbolNavigation(Supplier<IJdtService> model) {
        this.model = model;
        this.door = new JavaReferencesDoor(model);
    }

    @Override
    public String language() {
        return "java";
    }

    @Override
    public List<SymbolHit> search(SymbolQuery query) {
        IJdtService service = model.get();
        if (service == null) {
            return List.of();
        }
        try {
            Integer searchFor = getSearchType(query.kind());
            List<SearchMatch> matches = matching(service, query.pattern(), searchFor, query.window());
            if (matches.isEmpty() && query.pattern().indexOf('*') < 0 && query.pattern().indexOf('?') < 0) {
                matches = matching(service, "*" + query.pattern() + "*", searchFor, query.window());
            }
            List<SymbolHit> hits = new ArrayList<>();
            for (SearchMatch match : matches) {
                Map<String, Object> symbolInfo = createSymbolInfo(match, service);
                if (symbolInfo != null && (query.kind() == null || matchesKind(symbolInfo, query.kind()))) {
                    hits.add(hitOf(symbolInfo));
                }
            }
            return hits;
        } catch (CoreException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    /** The typed hit of one symbol's map: each component is read from its key, null where the key is absent. */
    private static SymbolHit hitOf(Map<String, Object> info) {
        return new SymbolHit((String) info.get("name"), (String) info.get("kind"), (String) info.get("filePath"),
            (Boolean) info.get("binary"), intOf(info.get("line")), intOf(info.get("column")),
            (String) info.get("qualifiedName"), (String) info.get("package"), (String) info.get("signature"),
            (String) info.get("type"), (String) info.get("containingType"), (String) info.get("containingTypeQualified"));
    }

    private static Integer intOf(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    @Override
    public Optional<SymbolHit> definition(String address, String projectKey) {
        IJdtService service = model.get();
        if (service == null) {
            return Optional.empty();
        }
        if (projectKey != null && !projectKey.isBlank() && service.project(projectKey).isPresent()) {
            service = (IJdtService) service.scoped(projectKey);
        }
        try {
            if (org.jawata.mcp.tools.fqn.FqnResolver.resolveWorkspace(address, service).isPresent()) {
                return Optional.of(new SymbolHit(address, null, null, null, null, null, null, null, null, null, null, null));
            }
            return Optional.empty();
        } catch (Exception e) {
            log.debug("teach-line check: '{}' does not resolve: {}", address, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Set<ReferenceKind> referenceKinds() {
        return Set.of(ReferenceKind.REFERENCES, ReferenceKind.IMPLEMENTATIONS, ReferenceKind.METHOD_REFERENCES);
    }

    @Override
    public SymbolRefs references(ReferenceKind kind, SymbolAddress at, ReferenceScope scope) {
        if (model.get() == null) {
            throw org.jawata.mcp.tools.NavigationAnswers.refusalOf(org.jawata.mcp.models.ToolResponse.projectNotLoaded());
        }
        com.fasterxml.jackson.databind.node.ObjectNode node = MAPPER.createObjectNode();
        node.put("kind", kind.name().toLowerCase(java.util.Locale.ROOT));
        if (at instanceof SymbolAddress.Named named) {
            node.put("symbol", named.name());
        } else if (at instanceof SymbolAddress.At place) {
            if (place.filePath() != null) {
                node.put("filePath", place.filePath());
            }
            node.put("line", place.line());
            node.put("column", place.column());
        }
        if (scope != null) {
            if (scope.scope() != null) {
                node.put("scope", scope.scope());
            }
            if (scope.projectKey() != null) {
                node.put("projectKey", scope.projectKey());
            }
            if (scope.maxResults() != null) {
                node.put("maxResults", scope.maxResults());
            }
        }
        org.jawata.mcp.models.ToolResponse response = door.execute(node);
        if (!response.isSuccess()) {
            throw org.jawata.mcp.tools.NavigationAnswers.refusalOf(response);
        }
        return typed(kind, response);
    }

    @SuppressWarnings("unchecked")
    private static SymbolRefs typed(ReferenceKind kind, org.jawata.mcp.models.ToolResponse response) {
        Map<String, Object> data = (Map<String, Object>) response.getData();
        org.jawata.mcp.models.ResponseMeta meta = response.getMeta();
        return switch (kind) {
            case REFERENCES -> answer(rowsOf(data, "references", JavaSymbolNavigation::referenceRow), referencesSubject(data), meta);
            case IMPLEMENTATIONS -> answer(rowsOf(data, "implementations", JavaSymbolNavigation::implementationRow),
                implementationsSubject(data), meta);
            case METHOD_REFERENCES -> answer(rowsOf(data, "methodReferences", JavaSymbolNavigation::methodReferenceRow),
                methodReferencesSubject(data), meta);
            default -> throw new IllegalArgumentException("Unknown reference kind " + kind);
        };
    }

    private static SymbolRefs answer(List<SymbolRef> rows, SymbolRefs.Subject subject, org.jawata.mcp.models.ResponseMeta meta) {
        Integer total = meta == null ? null : meta.getTotalCount();
        boolean truncated = meta != null && Boolean.TRUE.equals(meta.getTruncated());
        return new SymbolRefs(rows, total == null ? rows.size() : total, truncated, subject);
    }

    @SuppressWarnings("unchecked")
    private static List<SymbolRef> rowsOf(Map<String, Object> data, String key,
            java.util.function.Function<Map<String, Object>, SymbolRef> toRef) {
        List<SymbolRef> rows = new ArrayList<>();
        if (data != null && data.get(key) instanceof List<?> items) {
            for (Object item : items) {
                rows.add(toRef.apply((Map<String, Object>) item));
            }
        }
        return rows;
    }

    private static SymbolRef referenceRow(Map<String, Object> row) {
        return new SymbolRef(text(row.get("filePath")), integer(row.get("line")), integer(row.get("column")),
            integer(row.get("endLine")), integer(row.get("endColumn")), text(row.get("context")),
            text(row.get("referenceKind")), flag(row.get("resolved")), text(row.get("unresolvedReason")),
            null, null, null, null, null, null, null);
    }

    private static SymbolRef implementationRow(Map<String, Object> row) {
        return new SymbolRef(text(row.get("filePath")), integer(row.get("line")), integer(row.get("column")),
            null, null, null, null, null, null, null, null, null,
            text(row.get("method")), text(row.get("name")), text(row.get("qualifiedName")), text(row.get("kind")));
    }

    private static SymbolRef methodReferenceRow(Map<String, Object> row) {
        return new SymbolRef(text(row.get("filePath")), integer(row.get("line")), integer(row.get("column")),
            null, null, text(row.get("context")), null, null, text(row.get("unresolvedReason")),
            flag(row.get("unresolved")), integer(row.get("offset")), integer(row.get("length")), null, null, null, null);
    }

    private static SymbolRefs.Subject referencesSubject(Map<String, Object> data) {
        return new SymbolRefs.Subject(text(data.get("symbol")), text(data.get("symbolKind")), text(data.get("containingType")),
            integer(data.get("overloadsSearched")), null, null, null, strings(data.get("skippedFiles")));
    }

    private static SymbolRefs.Subject implementationsSubject(Map<String, Object> data) {
        return new SymbolRefs.Subject(text(data.get("symbol")), null, null, null, flag(data.get("isInterface")),
            text(data.get("method")), null, null);
    }

    private static SymbolRefs.Subject methodReferencesSubject(Map<String, Object> data) {
        return new SymbolRefs.Subject(null, null, null, null, null, text(data.get("methodName")),
            text(data.get("declaringType")), null);
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static Integer integer(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static Boolean flag(Object value) {
        return value instanceof Boolean bool ? bool : null;
    }

    private static List<String> strings(Object value) {
        return value instanceof List<?> items ? items.stream().map(String::valueOf).toList() : null;
    }

    /**
     * The matches of one kind, the project's own source first. With no kind (28h z152): types as for any kind, then the methods and fields
     * of the project's source, private ones included; library members are searched only when a member kind is named.
     */
    private static List<SearchMatch> matching(IJdtService service, String pattern, Integer searchFor, int window) throws CoreException {
        Integer kind = searchFor != null ? searchFor : Integer.valueOf(IJavaSearchConstants.TYPE);
        List<SearchMatch> matches = new ArrayList<>(service.getSearchService().searchSymbolsInSource(pattern, kind, window));
        if (matches.size() < window) {
            matches.addAll(service.getSearchService().searchSymbols(pattern, kind, window));
        }
        if (searchFor == null) {
            matches.addAll(service.getSearchService().searchSymbolsInSource(pattern, IJavaSearchConstants.METHOD, window));
            matches.addAll(service.getSearchService().searchSymbolsInSource(pattern, IJavaSearchConstants.FIELD, window));
        }
        return matches;
    }

    private Integer getSearchType(String kind) {
        if (kind == null) return null; // Search all types

        return switch (kind.toLowerCase()) {
            case "class" -> IJavaSearchConstants.CLASS;
            case "interface" -> IJavaSearchConstants.INTERFACE;
            case "enum" -> IJavaSearchConstants.ENUM;
            case "method" -> IJavaSearchConstants.METHOD;
            case "field" -> IJavaSearchConstants.FIELD;
            default -> IJavaSearchConstants.TYPE;
        };
    }

    private boolean matchesKind(Map<String, Object> symbolInfo, String kind) {
        String symbolKind = (String) symbolInfo.get("kind");
        if (symbolKind == null) return true;
        return symbolKind.equalsIgnoreCase(kind);
    }

    private Map<String, Object> createSymbolInfo(SearchMatch match, IJdtService service) {
        Object element = match.getElement();
        if (!(element instanceof IJavaElement javaElement)) {
            return null;
        }

        Map<String, Object> info = new java.util.LinkedHashMap<>();

        try {
            info.put("name", javaElement.getElementName());
            info.put("kind", getElementKind(javaElement));

            // Location info
            if (match.getResource() != null) {
                IPath location = match.getResource().getLocation();
                if (location != null) {
                    info.put("filePath", service.getPathUtils().formatPath(location.toOSString()));
                }
            }

            // v2.8.1 (dogfood 2026-07-11): binary-classpath hits used to report
            // an opaque workspace-handle path. Flag them and point at the
            // readable archive (JAR / JMOD / jrt-fs) instead.
            IJavaElement rootEl = javaElement.getAncestor(IJavaElement.PACKAGE_FRAGMENT_ROOT);
            if (rootEl instanceof org.eclipse.jdt.core.IPackageFragmentRoot root && root.isArchive()) {
                info.put("binary", true);
                IPath archive = root.getPath();
                if (archive != null) {
                    info.put("filePath", archive.toOSString());
                }
            }

            // Add line/column from match offset
            if (javaElement.getOpenable() != null &&
                javaElement.getOpenable() instanceof org.eclipse.jdt.core.ICompilationUnit cu) {
                int line = service.getLineNumber(cu, match.getOffset());
                int column = service.getColumnNumber(cu, match.getOffset());
                info.put("line", line);
                info.put("column", column);
            }

            // Type-specific info
            if (javaElement instanceof IType type) {
                info.put("qualifiedName", type.getFullyQualifiedName());
                if (type.getPackageFragment() != null) {
                    info.put("package", type.getPackageFragment().getElementName());
                }
            } else if (javaElement instanceof IMethod method) {
                info.put("signature", getMethodSignature(method));
                if (method.getDeclaringType() != null) {
                    // containingType is the SIMPLE name (for reading); containingTypeQualified
                    // is the one you can actually address the member by. Teaching from the
                    // former handed out keys that opened nothing — Sprint-24 audit.
                    info.put("containingType", method.getDeclaringType().getElementName());
                    info.put("containingTypeQualified",
                        method.getDeclaringType().getFullyQualifiedName());
                }
            } else if (javaElement instanceof IField field) {
                info.put("type", field.getTypeSignature());
                if (field.getDeclaringType() != null) {
                    info.put("containingType", field.getDeclaringType().getElementName());
                    info.put("containingTypeQualified",
                        field.getDeclaringType().getFullyQualifiedName());
                }
            }

        } catch (JavaModelException e) {
            log.debug("Error getting symbol info: {}", e.getMessage());
        }

        return info;
    }

    private String getElementKind(IJavaElement element) {
        return switch (element.getElementType()) {
            case IJavaElement.TYPE -> {
                if (element instanceof IType type) {
                    try {
                        if (type.isInterface()) yield "Interface";
                        if (type.isEnum()) yield "Enum";
                        if (type.isAnnotation()) yield "Annotation";
                    } catch (JavaModelException e) {
                        // Fall through
                    }
                }
                yield "Class";
            }
            case IJavaElement.METHOD -> "Method";
            case IJavaElement.FIELD -> "Field";
            case IJavaElement.LOCAL_VARIABLE -> "Variable";
            default -> "Unknown";
        };
    }

    private String getMethodSignature(IMethod method) throws JavaModelException {
        StringBuilder sig = new StringBuilder();
        sig.append(method.getElementName()).append("(");

        String[] paramTypes = method.getParameterTypes();
        String[] paramNames = method.getParameterNames();

        for (int i = 0; i < paramTypes.length; i++) {
            if (i > 0) sig.append(", ");
            sig.append(org.eclipse.jdt.core.Signature.toString(paramTypes[i]));
            if (i < paramNames.length) {
                sig.append(" ").append(paramNames[i]);
            }
        }

        sig.append(")");
        return sig.toString();
    }
}
