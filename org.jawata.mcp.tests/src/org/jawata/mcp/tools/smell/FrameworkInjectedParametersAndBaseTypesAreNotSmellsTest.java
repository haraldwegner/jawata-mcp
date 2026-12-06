package org.jawata.mcp.tools.smell;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.FindQualityIssueTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrameworkInjectedParametersAndBaseTypesAreNotSmellsTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private FindQualityIssueTool tool;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() throws Exception {
        JdtServiceImpl service = helper.loadProject("framework-smells");
        tool = new FindQualityIssueTool(() -> service);
    }

    @SuppressWarnings("unchecked")
    private Set<String> symbols(String kind) {
        ObjectNode args = mapper.createObjectNode();
        args.put("kind", kind);
        ToolResponse r = tool.execute(args);
        assertTrue(r.isSuccess(), kind + " must dispatch");
        Map<String, Object> data = (Map<String, Object>) r.getData();
        List<Map<String, Object>> findings = (List<Map<String, Object>>) data.get("findings");
        return findings.stream().map(f -> String.valueOf(f.get("symbol"))).collect(Collectors.toSet());
    }

    @Test
    @DisplayName("long_parameter_list does not count injected parameters")
    void longParameterListSkipsInjected() {
        Set<String> hits = symbols("long_parameter_list");
        assertTrue(hits.contains("com.example.shop.PlainShop#submit"), hits.toString());
        assertFalse(hits.contains("com.example.shop.ShopController#submit"), hits.toString());
    }

    @Test
    @DisplayName("data_clumps ignores injected parameters in the clump")
    void dataClumpsSkipsInjected() {
        Set<String> hits = symbols("data_clumps");
        assertTrue(hits.contains("com.example.shop.PlainShop#first"), hits.toString());
        assertTrue(hits.contains("com.example.shop.PlainShop#second"), hits.toString());
        assertFalse(hits.contains("com.example.shop.ShopController#submit"), hits.toString());
        assertFalse(hits.contains("com.example.shop.ShopController#preview"), hits.toString());
        assertFalse(hits.contains("com.example.shop.ShopController#review"), hits.toString());
    }

    @Test
    @DisplayName("feature_envy never envies a framework type")
    void featureEnvySkipsFrameworkTypes() {
        Set<String> hits = symbols("feature_envy");
        assertTrue(hits.contains("com.example.shop.PlainShop#render"), hits.toString());
        assertFalse(hits.contains("com.example.shop.ShopController#fill"), hits.toString());
    }

    @Test
    @DisplayName("composition_over_inheritance skips a persistence base class")
    void compositionSkipsPersistenceBase() {
        Set<String> hits = symbols("composition_over_inheritance");
        assertTrue(hits.contains("com.example.shop.PlainChild"), hits.toString());
        assertFalse(hits.contains("com.example.shop.Customer"), hits.toString());
    }

    @Test
    @DisplayName("encapsulation skips persistence model classes")
    void encapsulationSkipsPersistenceModel() {
        Set<String> hits = symbols("encapsulation");
        assertTrue(hits.contains("com.example.shop.PlainChild#name"), hits.toString());
        assertFalse(hits.contains("com.example.shop.Customer#name"), hits.toString());
        assertFalse(hits.contains("com.example.shop.BaseModel#id"), hits.toString());
    }

    @Test
    @DisplayName("lazy_class skips container-managed classes")
    void lazyClassSkipsContainerManaged() {
        Set<String> hits = symbols("lazy_class");
        assertTrue(hits.contains("com.example.shop.PlainLazy"), hits.toString());
        assertFalse(hits.contains("com.example.shop.ShopPages"), hits.toString());
    }
}
