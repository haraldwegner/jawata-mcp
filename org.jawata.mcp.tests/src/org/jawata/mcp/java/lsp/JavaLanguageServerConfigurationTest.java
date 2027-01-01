package org.jawata.mcp.java.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.jawata.mcp.engine.EditorSettings;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.runtime.EditorRuntimes;
import org.jawata.mcp.tools.shared.FormatterProfile;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28l, S10c fix round 2, instruction 1: a {@code workspace/didChangeConfiguration} notification an editor sends reaches the engine's
 * settings, its formatter profile, the JDT annotation-processing option and the editor's runtimes. A notification without settings is
 * handled silently.
 */
class JavaLanguageServerConfigurationTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    @RegisterExtension
    org.jawata.mcp.fixtures.AnnotationProcessingStateGuard guard = new org.jawata.mcp.fixtures.AnnotationProcessingStateGuard();

    @TempDir
    Path temp;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String OPTION = "org.eclipse.jdt.core.compiler.processAnnotations";
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "lsp-configuration-test-scheduler");
        t.setDaemon(true);
        return t;
    });

    private final List<JsonRpcMessage> sent = new CopyOnWriteArrayList<>();
    private JavaLanguageServer server;
    private String optionBefore;

    @BeforeEach
    void startServer() throws Exception {
        JdtServiceImpl service = helper.loadProject("simple-maven");
        ToolCalls calls = new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return ToolResponse.success(Map.of("ok", true));
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
        server = new JavaLanguageServer(() -> service, calls, CallerIdentity.editor("configuration-test"), sent::add, SCHEDULER, 0);
        optionBefore = JavaCore.getOption(OPTION);
    }

    @AfterEach
    void restoreEverything() {
        EditorRuntimes.apply(null);
        Hashtable<String, String> options = JavaCore.getOptions();
        options.put(OPTION, optionBefore);
        JavaCore.setOptions(options);
    }

    /** Sends a configuration notification whose settings object is the given JSON. */
    private void configure(String settingsJson) throws Exception {
        configure(JSON.readTree(settingsJson));
    }

    /** Sends a configuration notification whose settings object is the given tree. */
    private void configure(JsonNode settings) throws Exception {
        var params = JSON.createObjectNode();
        params.set("settings", settings);
        server.receive(JsonRpcMessage.notification("workspace/didChangeConfiguration", params));
    }

    /** Sends a configuration notification declaring one runtime named JavaSE-21, not the default, at the given home. */
    private void configureRuntime(Path home) throws Exception {
        var entry = JSON.createObjectNode().put("name", "JavaSE-21").put("path", home.toString()).put("default", false);
        var runtimes = JSON.createArrayNode();
        runtimes.add(entry);
        var java = JSON.createObjectNode();
        java.set("runtimes", runtimes);
        var settings = JSON.createObjectNode();
        settings.set("jawataJava", java);
        configure(settings);
    }

    /** A project whose compiler compliance option reads the given value. */
    private static IJavaProject projectWithCompliance(String compliance) {
        return (IJavaProject) Proxy.newProxyInstance(JavaLanguageServerConfigurationTest.class.getClassLoader(),
            new Class<?>[] {IJavaProject.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getOption" -> JavaCore.COMPILER_COMPLIANCE.equals(args[0]) ? compliance : null;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "proxy";
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    /** A notification naming the profile path makes the formatter-profile setting read it. */
    @Test
    @DisplayName("a configuration notification naming the profile makes the formatter-profile setting read that path")
    void profileNotificationReachesTheSetting() throws Exception {
        configure("{\"jawata\":{\"formatter\":{\"profile\":\"/p/x.xml\"}}}");

        assertEquals(Optional.of("/p/x.xml"), SettingKeys.FORMATTER_PROFILE.value());
    }

    /** A notification naming a real profile file makes the formatter read that file's settings at the next call. */
    @Test
    @DisplayName("a notification naming a real profile file makes the formatter answer that file's settings at the next call")
    void profileFileIsReadAtTheNextCall() throws Exception {
        Path profile = temp.resolve("profile.xml");
        Files.writeString(profile, "<profiles version=\"1\"><profile name=\"p\">"
            + "<setting id=\"org.eclipse.jdt.core.formatter.tabulation.char\" value=\"space\"/></profile></profiles>");

        var settings = JSON.createObjectNode().put("jawata.formatter.profile", profile.toString());
        configure(settings);

        assertEquals(Map.of("org.eclipse.jdt.core.formatter.tabulation.char", "space"), FormatterProfile.configured());
    }

    /** Annotation processing true, then false, sets the JDT option to enabled, then disabled. */
    @Test
    @DisplayName("a notification with annotation processing true makes the JDT option enabled, and false makes it disabled")
    void annotationProcessingReachesTheJdtOption() throws Exception {
        configure("{\"jawata\":{\"annotation\":{\"processing\":true}}}");
        assertEquals("enabled", JavaCore.getOption(OPTION));

        configure("{\"jawata\":{\"annotation\":{\"processing\":false}}}");
        assertEquals("disabled", JavaCore.getOption(OPTION));
    }

    /** A notification with no settings member is handled without a reply and without an error. */
    @Test
    @DisplayName("a notification with no settings member is handled without a reply and without an error")
    void notificationWithoutSettingsIsSilent() throws Exception {
        server.receive(JsonRpcMessage.notification("workspace/didChangeConfiguration", JSON.createObjectNode()));

        assertTrue(sent.isEmpty(), "no reply and no error: " + sent);
    }

    /** A runtime declared in the notification is the editor's runtime for a project of the same compliance. */
    @Test
    @DisplayName("a notification with one valid runtime makes the editor's runtimes answer that runtime for a matching project")
    void runtimeNotificationReachesTheRuntimes() throws Exception {
        Path home = temp.resolve("jdk21");
        Files.createDirectories(home.resolve("bin"));
        Files.createFile(home.resolve("bin").resolve("java"));

        configureRuntime(home);

        assertEquals(home, EditorRuntimes.over(null).jreFor(projectWithCompliance("21")));
    }

    /** A runtime folder whose name holds a backslash and a double quote reaches the runtimes as the same path. */
    @Test
    @DisplayName("a runtime notification whose folder name holds a backslash and a double quote reaches the runtimes as the same path")
    void runtimeWithBackslashAndQuoteReachesTheRuntimes() throws Exception {
        // Windows allows no double quote in a file name; there every path already carries the backslashes a JSON
        // string must escape, so the folder is plain and the separators give the case.
        Path home = temp.resolve(System.getProperty("os.name").toLowerCase().contains("win") ? "jdk21" : "jdk\\\"21");
        Files.createDirectories(home.resolve("bin"));
        Files.createFile(home.resolve("bin").resolve("java"));

        configureRuntime(home);

        assertEquals(home, EditorRuntimes.over(null).jreFor(projectWithCompliance("21")));
    }
}
