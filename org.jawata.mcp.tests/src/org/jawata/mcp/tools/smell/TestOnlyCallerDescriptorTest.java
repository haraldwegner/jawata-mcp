package org.jawata.mcp.tools.smell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.FindQualityIssueTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * C2fix-1 — {@code called_only_by_tests} must treat a member that an OSGi component
 * descriptor names (the component's {@code deactivate}, a reference's {@code bind} and
 * {@code unbind}) as called by production, but only for the class the descriptor names.
 * Against the {@code test-only-caller-descriptor} fixture.
 */
class TestOnlyCallerDescriptorTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private FindQualityIssueTool tool;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        JdtServiceImpl service = helper.loadProject("test-only-caller-descriptor");
        tool = new FindQualityIssueTool(() -> service);
        mapper = new ObjectMapper();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> scanFigures() {
        ObjectNode args = mapper.createObjectNode();
        args.put("kind", "called_only_by_tests");
        ToolResponse r = org.jawata.mcp.fixtures.Sweeps.run(tool, args);
        assertTrue(r.isSuccess(), () -> "refused: " + (r.getError() != null
            ? r.getError().getCode() + " / " + r.getError().getMessage() : "?"));
        return (Map<String, Object>) r.getData();
    }

    @SuppressWarnings("unchecked")
    private Set<String> reportedSymbols() {
        List<Map<String, Object>> findings = (List<Map<String, Object>>) scanFigures().get("findings");
        return findings.stream()
            .map(f -> String.valueOf(f.get("symbol")))
            .collect(Collectors.toSet());
    }

    /** True when some finding names the member: the symbol starts with the member's name and parameter list. */
    private boolean reported(String memberPrefix) {
        return reportedSymbols().stream().anyMatch(s -> s.startsWith(memberPrefix));
    }

    @Test
    @DisplayName("(a) a component deactivate named by its descriptor, called only by tests, is not reported")
    void aDeactivateNamedByTheComponentDescriptorIsNotReported() {
        assertFalse(reported("com.example.desc.Provider#deactivate("),
            () -> "the descriptor names Provider#deactivate, so it is wired: " + reportedSymbols());
    }

    @Test
    @DisplayName("(b) a reference bind and unbind named by the descriptor, called only by tests, are not reported")
    void aBindAndUnbindNamedByTheReferenceDescriptorAreNotReported() {
        assertFalse(reported("com.example.desc.LspFace#bindProvider("),
            () -> "the reference names LspFace#bindProvider, so it is wired: " + reportedSymbols());
        assertFalse(reported("com.example.desc.LspFace#unbindProvider("),
            () -> "the reference names LspFace#unbindProvider, so it is wired: " + reportedSymbols());
    }

    @Test
    @DisplayName("(c) control: a member named by no descriptor, called only by tests, is still reported")
    void aMemberNamedByNoDescriptorIsStillReported() {
        assertTrue(reported("com.example.desc.Provider#plainHollow()"),
            () -> "nothing names plainHollow, so it stays hollow: " + reportedSymbols());
    }

    @Test
    @DisplayName("(c) control: a descriptor counts only for the class it names, so a method named by another class's descriptor is still reported")
    void aMethodNamedByAnotherClassDescriptorIsStillReported() {
        assertTrue(reported("com.example.desc.Provider#onlyNamedElsewhere()"),
            () -> "the descriptor naming onlyNamedElsewhere belongs to Other, which does not declare it: " + reportedSymbols());
    }

    @Test
    @DisplayName("(d) the scan's own figures stay true: the fixture's file count and no scanIncomplete")
    void theScanFiguresStayTrue() {
        Map<String, Object> data = scanFigures();
        assertEquals(4, ((Number) data.get("filesExamined")).intValue(),
            () -> "three main files and one test file: " + data.get("filesExamined"));
        assertFalse(data.containsKey("scanIncomplete"), () -> "the scan is complete: " + data.get("scanIncomplete"));
    }

    @Test
    @DisplayName("(e) a descriptor that cannot be parsed is said by the scan figures and hides no member")
    @SuppressWarnings("unchecked")
    void anUnparseableDescriptorIsSaidAndHidesNothing() throws Exception {
        JdtServiceImpl broken = helper.loadProjectCopy("test-only-caller-descriptor-broken");
        Path descriptor = helper.getTempDirectory().resolve("test-only-caller-descriptor-broken")
            .resolve("src/main/resources/OSGI-INF/com.example.broken.Provider.xml");
        Files.createDirectories(descriptor.getParent());
        Files.writeString(descriptor, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<scr:component xmlns:scr=\"http://www.osgi.org/xmlns/scr/v1.3.0\" name=\"com.example.broken.Provider\" deactivate=\"deactivate\">\n"
            + "  <implementation class=\"com.example.broken.Provider\"/\n");
        FindQualityIssueTool brokenTool = new FindQualityIssueTool(() -> broken);
        ObjectNode args = mapper.createObjectNode();
        args.put("kind", "called_only_by_tests");
        ToolResponse r = org.jawata.mcp.fixtures.Sweeps.run(brokenTool, args);
        assertTrue(r.isSuccess(), () -> "refused: " + (r.getError() != null
            ? r.getError().getCode() + " / " + r.getError().getMessage() : "?"));
        Map<String, Object> data = (Map<String, Object>) r.getData();
        assertEquals(Boolean.TRUE, data.get("scanIncomplete"), () -> "the unreadable descriptor makes the scan incomplete: " + data);
        assertEquals(1, ((Number) data.get("descriptorsUnreadable")).intValue(), () -> "one descriptor is unreadable: " + data);
        Set<String> found = ((List<Map<String, Object>>) data.get("findings")).stream()
            .map(f -> String.valueOf(f.get("symbol")))
            .collect(Collectors.toSet());
        assertTrue(found.stream().anyMatch(s -> s.startsWith("com.example.broken.Provider#deactivate(")),
            () -> "the member the broken descriptor would name stays reported, not vanished: " + found);
    }
}
