package org.jawata.mcp.tools.refactoring;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.fixtures.JavaLifecycle;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.RenameSymbolTool;
import org.jawata.mcp.tools.UndoRefactoringTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MapperXmlRenameTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private final ObjectMapper mapper = new ObjectMapper();
    private RenameSymbolTool tool;
    private UndoRefactoringTool undo;
    private Path dao;
    private Path productXml;
    private Path otherXml;

    @BeforeEach
    void setUp() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("mybatis-mapper");
        RefactoringChangeCache cache = new RefactoringChangeCache();
        tool = new RenameSymbolTool(() -> service, cache, () -> null);
        undo = new UndoRefactoringTool(() -> service, cache, JavaLifecycle.changes(service));
        Path root = helper.getTempDirectory().resolve("mybatis-mapper");
        dao = root.resolve("src/main/java/com/example/dao/ProductDao.java");
        productXml = root.resolve("src/main/resources/dao/ProductDao.xml");
        otherXml = root.resolve("src/main/resources/dao/OtherDao.xml");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> data(ToolResponse r) {
        return (Map<String, Object>) r.getData();
    }

    private ObjectNode rename(String method, int occurrence, String newName) throws Exception {
        String text = Files.readString(dao);
        int offset = -1;
        for (int i = 0; i <= occurrence; i++) {
            offset = text.indexOf(" " + method + "(", offset + 1);
        }
        offset += 1;
        String before = text.substring(0, offset);
        int line = (int) before.chars().filter(c -> c == '\n').count();
        int column = offset - (before.lastIndexOf('\n') + 1);
        ObjectNode args = mapper.createObjectNode();
        args.put("filePath", dao.toString());
        args.put("line", line);
        args.put("column", column);
        args.put("newName", newName);
        return args;
    }

    @Test
    void statementIdFollowsTheMethodAndOtherNamespaceIsUntouched() throws Exception {
        String otherBefore = Files.readString(otherXml);
        String productBefore = Files.readString(productXml);

        ToolResponse response = tool.execute(rename("getUpdateInfo", 0, "getProductUpdateInfo"));

        assertTrue(response.isSuccess(), () -> String.valueOf(response.getError()));
        String product = Files.readString(productXml);
        assertTrue(product.contains("<select id=\"getProductUpdateInfo\""), product);
        assertFalse(product.contains("<select id=\"getUpdateInfo\""), product);
        assertTrue(product.contains("<resultMap id=\"getUpdateInfo\""), "resultMap ids are not method names");
        assertTrue(product.contains("<select id=\"countAll\""));
        assertEquals(otherBefore, Files.readString(otherXml));
        assertTrue(Files.readString(dao).contains("getProductUpdateInfo(long id)"));

        Map<String, Object> data = data(response);
        assertEquals(Boolean.TRUE, data.get("compileVerified"));
        List<?> updated = (List<?>) data.get("mapperXmlUpdated");
        assertEquals(1, updated.size());
        assertTrue(updated.get(0).toString().endsWith("ProductDao.xml"));
        assertNull(data.get("mapperXmlVerified"));
        assertNull(data.get("warnings"));

        ToolResponse undone = undo.execute(mapper.createObjectNode().put("undoChangeId", (String) data.get("undoChangeId")));
        assertTrue(undone.isSuccess(), () -> String.valueOf(undone.getError()));
        assertEquals(productBefore, Files.readString(productXml));
    }

    @Test
    void stagedRenameLeavesTheXmlUntilApplied() throws Exception {
        String productBefore = Files.readString(productXml);
        ObjectNode args = rename("countAll", 0, "countEverything");
        args.put("auto_apply", false);

        ToolResponse response = tool.execute(args);

        assertTrue(response.isSuccess(), () -> String.valueOf(response.getError()));
        assertEquals(productBefore, Files.readString(productXml));
        assertEquals(1, ((List<?>) data(response).get("mapperXmlUpdated")).size());
    }

    @Test
    void overloadedMethodWarnsAndLeavesTheXmlAlone() throws Exception {
        String productBefore = Files.readString(productXml);

        ToolResponse response = tool.execute(rename("search", 0, "lookup"));

        assertTrue(response.isSuccess(), () -> String.valueOf(response.getError()));
        assertEquals(productBefore, Files.readString(productXml));
        Map<String, Object> data = data(response);
        assertEquals(Boolean.FALSE, data.get("mapperXmlVerified"));
        assertNull(data.get("mapperXmlUpdated"));
        List<?> warnings = (List<?>) data.get("warnings");
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).toString().contains("overloads"), warnings.get(0).toString());
    }

    @Test
    void qualifiedStatementReferenceInAnotherMapperIsReported() throws Exception {
        Files.writeString(otherXml, Files.readString(otherXml).replace("</mapper>",
            "    <resultMap id=\"r\" type=\"string\"><collection property=\"p\" select=\"com.example.dao.ProductDao.countAll\"/></resultMap>\n</mapper>"));

        ToolResponse response = tool.execute(rename("countAll", 0, "countEverything"));

        assertTrue(response.isSuccess(), () -> String.valueOf(response.getError()));
        Map<String, Object> data = data(response);
        assertEquals(Boolean.FALSE, data.get("mapperXmlVerified"));
        assertTrue(data.get("warnings").toString().contains("OtherDao.xml"));
        assertTrue(Files.readString(productXml).contains("<select id=\"countEverything\""));
    }
}
