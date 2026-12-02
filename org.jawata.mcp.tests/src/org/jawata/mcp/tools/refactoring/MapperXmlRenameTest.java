package org.jawata.mcp.tools.refactoring;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.eclipse.core.filebuffers.FileBuffers;
import org.eclipse.core.filebuffers.ITextFileBufferManager;
import org.eclipse.core.filebuffers.LocationKind;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jface.text.IDocument;
import org.jawata.mcp.change.ChangeContext;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.fixtures.JavaLifecycle;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaChange;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ApplyRefactoringTool;
import org.jawata.mcp.tools.RenameSymbolTool;
import org.jawata.mcp.tools.UndoRefactoringTool;
import org.jawata.resident.workspace.BufferGuardedWrites;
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
    private JdtServiceImpl loaded;
    private ApplyRefactoringTool apply;
    private Path dao;
    private Path productXml;
    private Path otherXml;

    @BeforeEach
    void setUp() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("mybatis-mapper");
        loaded = service;
        RefactoringChangeCache cache = new RefactoringChangeCache();
        tool = new RenameSymbolTool(() -> service, cache, () -> null);
        apply = new ApplyRefactoringTool(() -> service, cache, JavaLifecycle.changes(service));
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
        return rename(dao, method, occurrence, newName);
    }

    private ObjectNode rename(Path file, String method, int occurrence, String newName) throws Exception {
        String text = Files.readString(file);
        int offset = -1;
        for (int i = 0; i <= occurrence; i++) {
            offset = text.indexOf(" " + method + "(", offset + 1);
        }
        offset += 1;
        String before = text.substring(0, offset);
        int line = (int) before.chars().filter(c -> c == '\n').count();
        int column = offset - (before.lastIndexOf('\n') + 1);
        ObjectNode args = mapper.createObjectNode();
        args.put("filePath", file.toString());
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
        assertEquals(Boolean.TRUE, data.get("mapperXmlVerified"));
        assertNull(data.get("warnings"));
        assertEquals(3, data.get("filesAffected"));
        assertEquals(3, data.get("totalEdits"));
        assertTrue(((List<?>) data.get("filesModified")).stream().anyMatch(f -> f.toString().endsWith("ProductDao.xml")),
            String.valueOf(data.get("filesModified")));

        ToolResponse undone = undo.execute(mapper.createObjectNode().put("undoChangeId", (String) data.get("undoChangeId")));
        assertTrue(undone.isSuccess(), () -> String.valueOf(undone.getError()));
        assertEquals(productBefore, Files.readString(productXml));
    }

    @Test
    void projectWithoutMyBatisSkipsTheXmlAndLeavesMapperXmlVerifiedOut() throws Exception {
        JdtServiceImpl plain = helper.loadProjectCopy("mapper-xml-without-mybatis");
        RenameSymbolTool plainTool = new RenameSymbolTool(() -> plain, new RefactoringChangeCache(), () -> null);
        Path root = helper.getTempDirectory().resolve("mapper-xml-without-mybatis");
        Path plainDao = root.resolve("src/main/java/com/example/dao/PlainDao.java");
        Path plainXml = root.resolve("src/main/resources/dao/PlainDao.xml");
        byte[] xmlBefore = Files.readAllBytes(plainXml);

        ToolResponse response = plainTool.execute(rename(plainDao, "countAll", 0, "countEverything"));

        assertTrue(response.isSuccess(), () -> String.valueOf(response.getError()));
        assertTrue(Files.readString(plainDao).contains("countEverything()"));
        assertArrayEquals(xmlBefore, Files.readAllBytes(plainXml));
        Map<String, Object> data = data(response);
        assertFalse(data.containsKey("mapperXmlVerified"), String.valueOf(data));
        assertFalse(data.containsKey("mapperXmlUpdated"), String.valueOf(data));
        assertEquals(1, data.get("filesAffected"));
    }

    @Test
    void unwritableMapperXmlLeavesEveryFileAsItWasAndReportsTheFailure() throws Exception {
        Path service = dao.resolveSibling("ProductService.java");
        byte[] daoBefore = Files.readAllBytes(dao);
        byte[] serviceBefore = Files.readAllBytes(service);
        byte[] productBefore = Files.readAllBytes(productXml);
        assertTrue(productXml.toFile().setWritable(false));
        try {
            ToolResponse response = tool.execute(rename("getUpdateInfo", 0, "getProductUpdateInfo"));

            assertFalse(response.isSuccess(), () -> String.valueOf(data(response)));
            assertTrue(String.valueOf(response.getError()).contains("ProductDao.xml"), () -> String.valueOf(response.getError()));
            assertArrayEquals(daoBefore, Files.readAllBytes(dao));
            assertArrayEquals(serviceBefore, Files.readAllBytes(service));
            assertArrayEquals(productBefore, Files.readAllBytes(productXml));
        } finally {
            productXml.toFile().setWritable(true);
        }
    }

    private IFile mapperInSourceFolder(Path mapperXml) throws Exception {
        Files.move(productXml, mapperXml);
        IFile xml = ResourcesPlugin.getWorkspace().getRoot().findFilesForLocationURI(mapperXml.toUri())[0];
        xml.refreshLocal(IResource.DEPTH_ZERO, new NullProgressMonitor());
        return xml;
    }

    @Test
    void mapperXmlInASourceFolderIsRenamedThroughTheWorkspaceAndUndone() throws Exception {
        Path mapperXml = dao.resolveSibling("ProductDao.xml");
        mapperInSourceFolder(mapperXml);
        byte[] xmlBefore = Files.readAllBytes(mapperXml);

        ToolResponse response = tool.execute(rename("getUpdateInfo", 0, "getProductUpdateInfo"));

        assertTrue(response.isSuccess(), () -> String.valueOf(response.getError()));
        assertTrue(Files.readString(mapperXml).contains("<select id=\"getProductUpdateInfo\""));
        Map<String, Object> data = data(response);
        assertEquals(1, ((List<?>) data.get("mapperXmlUpdated")).size());
        assertEquals(3, data.get("filesAffected"));
        assertEquals(3, data.get("totalEdits"));

        ToolResponse undone = undo.execute(mapper.createObjectNode().put("undoChangeId", (String) data.get("undoChangeId")));
        assertTrue(undone.isSuccess(), () -> String.valueOf(undone.getError()));
        assertArrayEquals(xmlBefore, Files.readAllBytes(mapperXml));
    }

    @Test
    void unsavedEditorTextInTheMapperXmlIsRefusedAndNothingIsWritten() throws Exception {
        Path service = dao.resolveSibling("ProductService.java");
        Path mapperXml = dao.resolveSibling("ProductDao.xml");
        IFile xml = mapperInSourceFolder(mapperXml);
        byte[] daoBefore = Files.readAllBytes(dao);
        byte[] serviceBefore = Files.readAllBytes(service);
        byte[] xmlBefore = Files.readAllBytes(mapperXml);
        ITextFileBufferManager buffers = FileBuffers.getTextFileBufferManager();
        ChangeContext host = JavaChange.contextFor(loaded);
        buffers.connect(xml.getFullPath(), LocationKind.IFILE, new NullProgressMonitor());
        JavaChange.hostedBy(host.reconciler(), new BufferGuardedWrites(() -> loaded, host.writes()));
        try {
            IDocument document = buffers.getTextFileBuffer(xml.getFullPath(), LocationKind.IFILE).getDocument();
            String unsaved = document.get() + "<!-- typed, not saved -->\n";
            document.set(unsaved);

            ToolResponse response = tool.execute(rename("getUpdateInfo", 0, "getProductUpdateInfo"));

            assertFalse(response.isSuccess(), () -> String.valueOf(data(response)));
            assertTrue(String.valueOf(response.getError()).contains(BufferGuardedWrites.UNSAVED_IN_EDITOR),
                () -> String.valueOf(response.getError()));
            assertArrayEquals(daoBefore, Files.readAllBytes(dao));
            assertArrayEquals(serviceBefore, Files.readAllBytes(service));
            assertArrayEquals(xmlBefore, Files.readAllBytes(mapperXml));
            assertEquals(unsaved, document.get());
        } finally {
            JavaChange.hostedBy(host.reconciler(), host.writes());
            buffers.disconnect(xml.getFullPath(), LocationKind.IFILE, new NullProgressMonitor());
        }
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
    void overloadedMethodIsRefusedNamingTheStatementAndEditsNothing() throws Exception {
        String productBefore = Files.readString(productXml);
        String daoBefore = Files.readString(dao);

        ToolResponse response = tool.execute(rename("search", 0, "lookup"));

        assertFalse(response.isSuccess());
        String message = response.getError().getCode() + " " + response.getError().getMessage();
        assertTrue(message.contains("RENAME_REFUSED"), message);
        assertTrue(message.contains("com.example.dao.ProductDao.search"), message);
        assertTrue(message.contains("ProductDao.xml"), message);
        assertEquals(productBefore, Files.readString(productXml));
        assertEquals(daoBefore, Files.readString(dao));
    }

    @Test
    void overloadedMethodIsRefusedWhenOnlyPreviewed() throws Exception {
        String productBefore = Files.readString(productXml);
        String daoBefore = Files.readString(dao);
        ObjectNode args = rename("search", 0, "lookup");
        args.put("auto_apply", false);

        ToolResponse response = tool.execute(args);

        assertFalse(response.isSuccess());
        assertTrue(response.getError().getMessage().contains("com.example.dao.ProductDao.search"));
        assertEquals(productBefore, Files.readString(productXml));
        assertEquals(daoBefore, Files.readString(dao));
    }

    @Test
    void applyingAStagedRenameRepeatsMapperXmlVerified() throws Exception {
        ObjectNode args = rename("countAll", 0, "countEverything");
        args.put("auto_apply", false);
        ToolResponse staged = tool.execute(args);
        assertTrue(staged.isSuccess(), () -> String.valueOf(staged.getError()));
        assertEquals(Boolean.TRUE, data(staged).get("mapperXmlVerified"));

        ToolResponse applied = apply.execute(mapper.createObjectNode().put("changeId", (String) data(staged).get("changeId")));

        assertTrue(applied.isSuccess(), () -> String.valueOf(applied.getError()));
        assertEquals(Boolean.TRUE, data(applied).get("mapperXmlVerified"));
        assertTrue(Files.readString(productXml).contains("<select id=\"countEverything\""));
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

    private Path writeExtraMapper(String namespace, String statements) throws Exception {
        Path extra = productXml.resolveSibling("ProductDaoExtra.xml");
        Files.writeString(extra, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<mapper namespace=\"" + namespace + "\">\n"
            + statements + "</mapper>\n");
        return extra;
    }

    @Test
    void everyMapperSharingTheNamespaceIsRenamedAndOtherNamespacesAreNot() throws Exception {
        Path extra = writeExtraMapper("com.example.dao.ProductDao",
            "    <select id=\"getUpdateInfo\" resultType=\"string\">select 1</select>\n");
        String otherBefore = Files.readString(otherXml);

        ToolResponse response = tool.execute(rename("getUpdateInfo", 0, "getProductUpdateInfo"));

        assertTrue(response.isSuccess(), () -> String.valueOf(response.getError()));
        assertTrue(Files.readString(productXml).contains("<select id=\"getProductUpdateInfo\""));
        assertTrue(Files.readString(extra).contains("<select id=\"getProductUpdateInfo\""));
        assertFalse(Files.readString(extra).contains("id=\"getUpdateInfo\""));
        assertEquals(otherBefore, Files.readString(otherXml));
        Map<String, Object> data = data(response);
        assertEquals(2, ((List<?>) data.get("mapperXmlUpdated")).size());
        assertEquals(4, data.get("filesAffected"));
        assertEquals(Boolean.TRUE, data.get("mapperXmlVerified"));
    }

    @Test
    void statementDeclaredOnlyInTheSecondMapperIsRenamed() throws Exception {
        Files.writeString(productXml, Files.readString(productXml).replaceAll("(?s)\\s*<select id=\"countAll\".*?</select>", ""));
        String productBefore = Files.readString(productXml);
        Path extra = writeExtraMapper("com.example.dao.ProductDao",
            "    <select id=\"countAll\" resultType=\"int\">select 1</select>\n");

        ToolResponse response = tool.execute(rename("countAll", 0, "countEverything"));

        assertTrue(response.isSuccess(), () -> String.valueOf(response.getError()));
        assertEquals(productBefore, Files.readString(productXml));
        assertTrue(Files.readString(extra).contains("<select id=\"countEverything\""));
        assertEquals(1, ((List<?>) data(response).get("mapperXmlUpdated")).size());
    }

    @Test
    void undoRestoresTheJavaAndEveryMapperByteForByte() throws Exception {
        Path extra = writeExtraMapper("com.example.dao.ProductDao",
            "    <select id=\"getUpdateInfo\" resultType=\"string\">select 1</select>\n");
        Path service = dao.resolveSibling("ProductService.java");
        byte[] daoBefore = Files.readAllBytes(dao);
        byte[] serviceBefore = Files.readAllBytes(service);
        byte[] productBefore = Files.readAllBytes(productXml);
        byte[] extraBefore = Files.readAllBytes(extra);
        byte[] otherBefore = Files.readAllBytes(otherXml);

        ToolResponse response = tool.execute(rename("getUpdateInfo", 0, "getProductUpdateInfo"));
        assertTrue(response.isSuccess(), () -> String.valueOf(response.getError()));
        assertFalse(java.util.Arrays.equals(daoBefore, Files.readAllBytes(dao)));
        assertFalse(java.util.Arrays.equals(extraBefore, Files.readAllBytes(extra)));

        ToolResponse undone = undo.execute(mapper.createObjectNode().put("undoChangeId", (String) data(response).get("undoChangeId")));

        assertTrue(undone.isSuccess(), () -> String.valueOf(undone.getError()));
        assertArrayEquals(daoBefore, Files.readAllBytes(dao));
        assertArrayEquals(serviceBefore, Files.readAllBytes(service));
        assertArrayEquals(productBefore, Files.readAllBytes(productXml));
        assertArrayEquals(extraBefore, Files.readAllBytes(extra));
        assertArrayEquals(otherBefore, Files.readAllBytes(otherXml));
    }
}
