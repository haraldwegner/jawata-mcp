package org.jawata.core.search;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.ITypeHierarchy;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.search.IJavaSearchConstants;
import org.eclipse.jdt.core.search.IJavaSearchScope;
import org.eclipse.jdt.core.search.SearchEngine;
import org.eclipse.jdt.core.search.SearchMatch;
import org.eclipse.jdt.core.search.SearchParticipant;
import org.eclipse.jdt.core.search.SearchPattern;
import org.eclipse.jdt.core.search.SearchRequestor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Wraps JDT SearchEngine for AI-optimized queries.
 * Provides fast, indexed search operations without file walking.
 *
 * <p>Key advantages over ASTParser approach:
 * <ul>
 *   <li>10x faster (uses pre-built index)</li>
 *   <li>Fine-grained search: read vs write access, cast references</li>
 *   <li>Inheritance-aware queries</li>
 *   <li>Cross-project search</li>
 * </ul>
 */
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

    /** The most searches the guard runs to find the file the engine fails on, once a reference search has thrown. */
    private static final int BISECTION_SEARCHES = 400;

    private final IJavaProject project;
    private final SearchEngine engine;
    private final IJavaSearchScope scope;
    private final IJavaSearchScope sourceScope;

    public SearchService(IJavaProject project) {
        this(project, new SearchEngine());
    }

    /** A service over one project that runs its searches on the given engine (the seam a test replaces to make one file fail). */
    public SearchService(IJavaProject project, SearchEngine engine) {
        this.project = project;
        this.engine = engine;
        this.scope = SearchEngine.createJavaSearchScope(new IJavaElement[]{ project });
        this.sourceScope = SearchEngine.createJavaSearchScope(
            new IJavaElement[]{ project }, IJavaSearchScope.SOURCES);
        log.info("SearchService initialized for project: {}", project.getElementName());
    }

    /**
     * Workspace-scope constructor (Sprint 10): builds a SearchService whose
     * search scope spans multiple projects. Used by JdtServiceImpl to expose a
     * cross-project search capability when more than one project is loaded
     * into the workspace.
     *
     * <p>The first project in the array is treated as the "representative"
     * (returned by {@link #getProject()} for back-compat), but search calls
     * see all projects in scope.
     *
     * @param projects projects to include in search scope; must be non-empty
     */
    public SearchService(IJavaProject[] projects) {
        if (projects == null || projects.length == 0) {
            throw new IllegalArgumentException(
                "Workspace SearchService requires at least one project");
        }
        this.project = projects[0];
        this.engine = new SearchEngine();
        this.scope = SearchEngine.createJavaSearchScope((IJavaElement[]) projects);
        this.sourceScope = SearchEngine.createJavaSearchScope(
            (IJavaElement[]) projects, IJavaSearchScope.SOURCES);
        log.info("SearchService initialized with workspace scope of {} project(s)",
            projects.length);
    }

    /**
     * Search for symbols matching a pattern.
     *
     * @param pattern Glob pattern (e.g., "Order*", "*Service")
     * @param searchFor Type of element: TYPE, METHOD, FIELD, or null for all
     * @param maxResults Maximum results to return
     * @return List of matching elements
     */
    public List<SearchMatch> searchSymbols(String pattern, Integer searchFor, int maxResults) throws CoreException {
        return searchSymbolsIn(scope, pattern, searchFor, maxResults);
    }

    /**
     * v2.8.1 (dogfood 2026-07-11): same symbol search restricted to SOURCE
     * package-fragment roots. The full-scope search on a real workspace
     * returns thousands of JRE/classpath binary types that can crowd every
     * project-source hit out of a bounded result window — callers that want
     * "the project's own code first" query this scope first and top up from
     * the full scope.
     */
    public List<SearchMatch> searchSymbolsInSource(String pattern, Integer searchFor, int maxResults) throws CoreException {
        return searchSymbolsIn(sourceScope, pattern, searchFor, maxResults);
    }

    private List<SearchMatch> searchSymbolsIn(IJavaSearchScope searchScope, String pattern,
                                              Integer searchFor, int maxResults) throws CoreException {
        int searchForType = searchFor != null ? searchFor : IJavaSearchConstants.TYPE;

        SearchPattern jdtPattern = SearchPattern.createPattern(
            pattern,
            searchForType,
            IJavaSearchConstants.DECLARATIONS,
            SearchPattern.R_PATTERN_MATCH | SearchPattern.R_CASE_SENSITIVE
        );

        if (jdtPattern == null) {
            log.warn("Invalid search pattern: {}", pattern);
            return List.of();
        }

        CollectingSearchRequestor requestor = new CollectingSearchRequestor(maxResults);

        engine.search(
            jdtPattern,
            new SearchParticipant[] { SearchEngine.getDefaultSearchParticipant() },
            searchScope,
            requestor,
            new NullProgressMonitor()
        );

        log.debug("Symbol search '{}' found {} results", pattern, requestor.getMatches().size());
        return requestor.getMatches();
    }

    /**
     * Find all references to a Java element.
     *
     * @param element The element to find references to
     * @param limitTo Limit type: REFERENCES, READ_ACCESSES, WRITE_ACCESSES, or combination
     * @param maxResults Maximum results
     * @return List of reference locations
     */
    public List<SearchMatch> findReferences(IJavaElement element, int limitTo, int maxResults) throws CoreException {
        return searchReferences(element, limitTo, maxResults).matches();
    }

    /**
     * The same search, keeping the number it would otherwise throw away.
     *
     * <p>The requestor sees every match and drops the ones past the cap, so
     * the true total is free — and without it a consumer can only report the
     * page size, which is what {@code find_references} did in both its total
     * fields. See {@link ReferenceSearch} for why the list-returning form
     * above still exists.</p>
     */
    public ReferenceSearch searchReferences(IJavaElement element, int limitTo, int maxResults)
            throws CoreException {
        return referencesIn(scope, element, limitTo, maxResults);
    }

    private ReferenceSearch referencesIn(IJavaSearchScope in, IJavaElement element, int limitTo, int maxResults) throws CoreException {
        SearchPattern pattern = SearchPattern.createPattern(
            element,
            limitTo
        );

        if (pattern == null) {
            log.warn("Cannot create pattern for element: {}", element);
            return new ReferenceSearch(List.of(), 0);
        }

        CollectingSearchRequestor requestor = new CollectingSearchRequestor(maxResults);

        try {
            engine.search(
                pattern,
                new SearchParticipant[] { SearchEngine.getDefaultSearchParticipant() },
                in,
                requestor,
                new NullProgressMonitor()
            );
        } catch (RuntimeException failure) {
            // z145: JDT's engine can throw on ONE file (an intersection type in a call's inferred type); find that file and keep the rest.
            // 28hb-140: the roots and projects the listing had to leave out because they left the classpath while it read them
            List<String> leftOut = new ArrayList<>();
            List<ICompilationUnit> units = sourceUnitsIn(in, leftOut);
            if (units.isEmpty()) {
                throw failure;
            }
            log.warn("Reference search for {} failed in the engine ({}); searching the source files in halves to find the failing one",
                element.getElementName(), failure.toString());
            ReferenceSearch found = bisect(pattern, units, maxResults, new int[] { BISECTION_SEARCHES });
            return leftOut.isEmpty() ? found : merged(found, new ReferenceSearch(List.of(), 0, leftOut), maxResults);
        }

        log.debug("Reference search for {} found {} results ({} kept)",
            element.getElementName(), requestor.getTotalSeen(), requestor.getMatches().size());
        return new ReferenceSearch(requestor.getMatches(), requestor.getTotalSeen());
    }

    /** Searches the units in two halves, each half on its own, and adds up what the halves answer, so a failing half is narrowed down to the file. */
    private ReferenceSearch bisect(SearchPattern pattern, List<ICompilationUnit> units, int maxResults, int[] searchesLeft)
            throws CoreException {
        ReferenceSearch answer = new ReferenceSearch(List.of(), 0);
        int middle = units.size() / 2;
        for (List<ICompilationUnit> half : List.of(units.subList(0, middle), units.subList(middle, units.size()))) {
            if (!half.isEmpty()) {
                answer = merged(answer, searchHalf(pattern, half, maxResults, searchesLeft), maxResults);
            }
        }
        return answer;
    }

    /** One search over some units: a half that answers is kept, a single unit that fails is named, a larger half that fails is halved again. */
    private ReferenceSearch searchHalf(SearchPattern pattern, List<ICompilationUnit> half, int maxResults, int[] searchesLeft)
            throws CoreException {
        if (searchesLeft[0] == 0) {
            return new ReferenceSearch(List.of(), 0, unsearchedGroups(half));
        }
        searchesLeft[0]--;
        CollectingSearchRequestor requestor = new CollectingSearchRequestor(maxResults);
        try {
            engine.search(
                pattern,
                new SearchParticipant[] { SearchEngine.getDefaultSearchParticipant() },
                SearchEngine.createJavaSearchScope(half.toArray(new IJavaElement[0])),
                requestor,
                new NullProgressMonitor()
            );
            return new ReferenceSearch(requestor.getMatches(), requestor.getTotalSeen());
        } catch (RuntimeException failure) {
            if (half.size() > 1) {
                return bisect(pattern, half, maxResults, searchesLeft);
            }
            String path = half.get(0).getPath().toString();
            log.warn("The engine failed on {}; its uses are left out of the answer: {}", path, failure.toString());
            return new ReferenceSearch(List.of(), 0, List.of(path));
        }
    }

    /**
     * The source compilation units of the projects the scope names that the scope encloses; jar classes are not among them.
     *
     * @param leftOut receives the path of each root or project the listing left out because the classpath kept changing while it
     *                read them; the answer names them among the files it did not search
     */
    private List<ICompilationUnit> sourceUnitsIn(IJavaSearchScope in, List<String> leftOut) throws CoreException {
        // 28hb-140: a root that left the project's classpath while the roots were read (a classpath change right after a load) fails the listing
        // with "<project root> is not on its project's build path"; the listing starts again from the roots the project holds now, a few times.
        // When all five attempts lost that race the classpath keeps changing, and the last listing leaves out each root that left it.
        return ClasspathRaceRetry.runWithLastResort(() -> sourceUnitsListed(in, false, leftOut), () -> sourceUnitsListed(in, true, leftOut));
    }

    /**
     * The source units of the scope's projects that the scope encloses. With leaveOutRootsThatLeft a root that is no longer on its
     * project's classpath when it is read is left out, and so is a project whose roots cannot be read because one of them left
     * the classpath while the project was opened; each is named in leftOut. Without it, such a root fails the listing.
     *
     * @param leftOut receives the path of each root or project left out
     */
    private List<ICompilationUnit> sourceUnitsListed(IJavaSearchScope in, boolean leaveOutRootsThatLeft, List<String> leftOut) throws JavaModelException {
        List<ICompilationUnit> units = new ArrayList<>();
        for (IPath path : in.enclosingProjectsAndJars()) {
            IJavaProject named = project.getJavaModel().getJavaProject(path.lastSegment());
            if (path.segmentCount() != 1 || !named.exists()) {
                continue;
            }
            IPackageFragmentRoot[] roots;
            try {
                roots = named.getPackageFragmentRoots();
            } catch (JavaModelException e) {
                if (!leaveOutRootsThatLeft || !ClasspathRaceRetry.rootLeftTheClasspath(e)) {
                    throw e;
                }
                log.warn("The classpath of {} kept changing while its roots were read; the project is left out of the listing", named.getElementName());
                leftOut.add(named.getPath().toString());
                continue;
            }
            for (IPackageFragmentRoot root : roots) {
                List<ICompilationUnit> ofThisRoot = new ArrayList<>();
                try {
                    if (root.getKind() != IPackageFragmentRoot.K_SOURCE) {
                        continue;
                    }
                    for (IJavaElement child : root.getChildren()) {
                        for (ICompilationUnit unit : ((IPackageFragment) child).getCompilationUnits()) {
                            if (in.encloses(unit.getPath().toString())) {
                                ofThisRoot.add(unit);
                            }
                        }
                    }
                } catch (JavaModelException e) {
                    if (!leaveOutRootsThatLeft || !ClasspathRaceRetry.rootLeftTheClasspath(e)) {
                        throw e;
                    }
                    log.warn("The classpath of {} kept changing while its source units were listed; {} is left out, it is no longer on the classpath",
                        named.getElementName(), root.getElementName());
                    leftOut.add(root.getPath().toString());
                    continue;
                }
                units.addAll(ofThisRoot);
            }
        }
        return units;
    }

    /** The two answers as one: the matches kept up to the cap, the totals added, the skipped files joined. */
    private static ReferenceSearch merged(ReferenceSearch first, ReferenceSearch second, int maxResults) {
        List<SearchMatch> kept = new ArrayList<>(first.matches());
        second.matches().stream().limit(Math.max(0, maxResults - kept.size())).forEach(kept::add);
        List<String> skipped = new ArrayList<>(first.skippedFiles());
        skipped.addAll(second.skippedFiles());
        return new ReferenceSearch(kept, first.totalMatched() + second.totalMatched(), skipped);
    }

    /** One entry per package the units sit in, saying that they were not searched because the bound was reached. */
    private static List<String> unsearchedGroups(List<ICompilationUnit> units) {
        return units.stream().map(unit -> unit.getParent().getElementName()).distinct()
            .map(name -> (name.isEmpty() ? "(default package)" : name) + " (not searched: bound of " + BISECTION_SEARCHES + " searches reached)")
            .toList();
    }

    /**
     * The references to an element in the loaded projects' own sources; a use inside a jar or the JDK is not looked for, so the answer holds only
     * code that can be changed, and the search does not walk every library.
     */
    public List<SearchMatch> findSourceReferences(IJavaElement element, int maxResults) throws CoreException {
        return referencesIn(sourceScope, element, IJavaSearchConstants.REFERENCES, maxResults).matches();
    }

    /**
     * Find all references (reads and writes) to an element.
     */
    public List<SearchMatch> findAllReferences(IJavaElement element, int maxResults) throws CoreException {
        return findReferences(element, IJavaSearchConstants.REFERENCES, maxResults);
    }

    /**
     * Find only read accesses to a field.
     * AI-centric: helps identify unused or write-only fields.
     */
    public List<SearchMatch> findReadAccesses(IJavaElement element, int maxResults) throws CoreException {
        return findReferences(element, IJavaSearchConstants.READ_ACCESSES, maxResults);
    }

    /**
     * Find only write accesses to a field.
     * AI-centric: helps identify read-only fields.
     */
    public List<SearchMatch> findWriteAccesses(IJavaElement element, int maxResults) throws CoreException {
        return findReferences(element, IJavaSearchConstants.WRITE_ACCESSES, maxResults);
    }

    /**
     * Find implementations of an interface or overrides of a method.
     */
    public List<SearchMatch> findImplementations(IJavaElement element, int maxResults) throws CoreException {
        SearchPattern pattern = SearchPattern.createPattern(
            element,
            IJavaSearchConstants.IMPLEMENTORS
        );

        if (pattern == null) {
            log.warn("Cannot create implementors pattern for: {}", element);
            return List.of();
        }

        CollectingSearchRequestor requestor = new CollectingSearchRequestor(maxResults);

        engine.search(
            pattern,
            new SearchParticipant[] { SearchEngine.getDefaultSearchParticipant() },
            scope,
            requestor,
            new NullProgressMonitor()
        );

        return requestor.getMatches();
    }

    /**
     * Get type hierarchy for a type.
     * Fast because it uses the index.
     */
    public ITypeHierarchy getTypeHierarchy(IType type) throws CoreException {
        return type.newTypeHierarchy(new NullProgressMonitor());
    }

    /**
     * Find all subtypes (implementations/extensions) of a type.
     */
    public IType[] getAllSubtypes(IType type) throws CoreException {
        ITypeHierarchy hierarchy = getTypeHierarchy(type);
        return hierarchy.getAllSubtypes(type);
    }

    /**
     * Find all supertypes of a type — superclasses AND interfaces.
     *
     * <p>This answered {@code getAllSuperclasses} until 2026-09-05, so it returned the classes
     * only and never an interface. A caller that asks a type for its SUPERTYPES and uses the
     * answer to decide whether a member is part of an inherited contract got the wrong answer
     * for every interface method — silently, because an empty tail of the list reads exactly
     * like "nothing inherited".</p>
     */
    public IType[] getAllSupertypes(IType type) throws CoreException {
        ITypeHierarchy hierarchy = getTypeHierarchy(type);
        return hierarchy.getAllSupertypes(type);
    }

    /**
     * Search for methods that override a given method.
     */
    public List<SearchMatch> findOverridingMethods(IMethod method, int maxResults) throws CoreException {
        SearchPattern pattern = SearchPattern.createPattern(
            method,
            IJavaSearchConstants.DECLARATIONS | IJavaSearchConstants.IGNORE_DECLARING_TYPE
        );

        if (pattern == null) {
            return List.of();
        }

        CollectingSearchRequestor requestor = new CollectingSearchRequestor(maxResults);

        // Search in subtypes only
        IType declaringType = method.getDeclaringType();
        IType[] subtypes = getAllSubtypes(declaringType);

        if (subtypes.length == 0) {
            return List.of();
        }

        IJavaSearchScope subtypeScope = SearchEngine.createJavaSearchScope(subtypes);

        engine.search(
            pattern,
            new SearchParticipant[] { SearchEngine.getDefaultSearchParticipant() },
            subtypeScope,
            requestor,
            new NullProgressMonitor()
        );

        return requestor.getMatches();
    }

    // ========== Fine-Grained Reference Search ==========
    // These use IJavaSearchConstants fine-grain reference types that only JDT can do.

    /**
     * Find all usages of an annotation type.
     * Example: Find all @Autowired, @Test, @Entity usages.
     * JDT-unique: LSP cannot distinguish annotation references from other type references.
     */
    public List<SearchMatch> findAnnotationUsages(IType annotationType, int maxResults) throws CoreException {
        return findFineGrainReferences(annotationType, IJavaSearchConstants.ANNOTATION_TYPE_REFERENCE, maxResults);
    }

    /**
     * Find all instantiations of a type (new Foo() calls).
     * JDT-unique: LSP cannot distinguish instantiation from other type references.
     */
    public List<SearchMatch> findTypeInstantiations(IType type, int maxResults) throws CoreException {
        return findFineGrainReferences(type, IJavaSearchConstants.CLASS_INSTANCE_CREATION_TYPE_REFERENCE, maxResults);
    }

    /**
     * Find all casts to a type ((Foo) x expressions).
     * JDT-unique: Helps identify unsafe downcasts and refactoring opportunities.
     */
    public List<SearchMatch> findCasts(IType type, int maxResults) throws CoreException {
        return findFineGrainReferences(type, IJavaSearchConstants.CAST_TYPE_REFERENCE, maxResults);
    }

    /**
     * Find all instanceof checks for a type (x instanceof Foo).
     * JDT-unique: Helps identify type checking patterns and polymorphism issues.
     */
    public List<SearchMatch> findInstanceofChecks(IType type, int maxResults) throws CoreException {
        return findFineGrainReferences(type, IJavaSearchConstants.INSTANCEOF_TYPE_REFERENCE, maxResults);
    }

    /**
     * Find all throws declarations of an exception type (throws Foo).
     * JDT-unique: Helps understand exception flow in method signatures.
     */
    public List<SearchMatch> findThrowsDeclarations(IType exceptionType, int maxResults) throws CoreException {
        return findFineGrainReferences(exceptionType, IJavaSearchConstants.THROWS_CLAUSE_TYPE_REFERENCE, maxResults);
    }

    /**
     * Find all catch blocks for an exception type (catch(Foo e)).
     * JDT-unique: Helps understand exception handling patterns.
     */
    public List<SearchMatch> findCatchBlocks(IType exceptionType, int maxResults) throws CoreException {
        return findFineGrainReferences(exceptionType, IJavaSearchConstants.CATCH_TYPE_REFERENCE, maxResults);
    }

    /**
     * Find all method reference expressions (Foo::bar lambdas).
     * JDT-unique: Helps understand functional programming patterns.
     */
    public List<SearchMatch> findMethodReferences(IMethod method, int maxResults) throws CoreException {
        return findReferences(method, IJavaSearchConstants.METHOD_REFERENCE_EXPRESSION, maxResults);
    }

    /**
     * Find all type argument usages (List<Foo>, Map<K, Foo>).
     * JDT-unique: Helps understand generic usage patterns.
     */
    public List<SearchMatch> findTypeArguments(IType type, int maxResults) throws CoreException {
        return findFineGrainReferences(type, IJavaSearchConstants.TYPE_ARGUMENT_TYPE_REFERENCE, maxResults);
    }

    /**
     * Helper method for fine-grain type reference searches.
     * Uses string-based pattern for better match info in fine-grain searches.
     */
    private List<SearchMatch> findFineGrainReferences(IType type, int referenceType, int maxResults) throws CoreException {
        // Use fully qualified name for string-based pattern
        String typeName = type.getFullyQualifiedName();

        // Create pattern using string approach with TYPE + fine-grain flag
        SearchPattern pattern = SearchPattern.createPattern(
            typeName,
            IJavaSearchConstants.TYPE,
            referenceType,
            SearchPattern.R_EXACT_MATCH | SearchPattern.R_CASE_SENSITIVE
        );

        if (pattern == null) {
            log.warn("Cannot create fine-grain pattern for type: {} with reference type: {}", typeName, referenceType);
            return List.of();
        }

        CollectingSearchRequestor requestor = new CollectingSearchRequestor(maxResults);

        engine.search(
            pattern,
            new SearchParticipant[] { SearchEngine.getDefaultSearchParticipant() },
            scope,
            requestor,
            new NullProgressMonitor()
        );

        log.debug("Fine-grain search for {} (type={}) found {} results",
            typeName, referenceType, requestor.getMatches().size());
        return requestor.getMatches();
    }

    /**
     * Get the search scope.
     */
    public IJavaSearchScope getScope() {
        return scope;
    }

    /**
     * Get the project.
     */
    public IJavaProject getProject() {
        return project;
    }

    /**
     * SearchRequestor that collects matches into a list.
     */
    private static class CollectingSearchRequestor extends SearchRequestor {
        private final List<SearchMatch> matches = new ArrayList<>();
        private final int maxResults;
        /**
         * Every match the search produced, including the ones dropped to
         * honour the cap. Counting them costs an increment and is the only
         * way any consumer can tell a page from a total.
         */
        private int totalSeen;

        CollectingSearchRequestor(int maxResults) {
            this.maxResults = maxResults;
        }

        @Override
        public void acceptSearchMatch(SearchMatch match) {
            totalSeen++;
            if (matches.size() < maxResults) {
                matches.add(match);
            }
        }

        List<SearchMatch> getMatches() {
            return matches;
        }

        int getTotalSeen() {
            return totalSeen;
        }
    }
}
