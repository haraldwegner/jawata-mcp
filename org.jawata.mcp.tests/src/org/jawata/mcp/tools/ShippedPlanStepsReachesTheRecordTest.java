package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.ShippedTools;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.engine.JawataEngine;
import org.jawata.mcp.engine.ProviderPorts;
import org.jawata.mcp.fixtures.InertShippedTools;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.PlanId;
import org.jawata.spi.lang.LoadedWorkspace;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 1.3 part A: the plan_steps tool that {@link ShippedTools} builds for an engine enters its plans into the engine's own project record. */
class ShippedPlanStepsReachesTheRecordTest {

    @TempDir
    Path scratch;

    @Test
    @DisplayName("plan_steps as the shipped tools build it, given a stage of the engine's record, hangs the plan under that stage of that record")
    @SuppressWarnings("unchecked")
    void thePlanIsAttachedUnderTheStageOfTheEnginesRecord() throws Exception {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of());
        JawataEngine.projectRecordFor(host).addSprint("28i").addStage("1.3", "", "the record", "from the plan", "", false, "");
        ShippedTools.Wiring wiring = InertShippedTools.wiring(new ToolRegistry(), JawataEngine.projectRecordFor(host));
        JavaProvider javaProvider = InertShippedTools.javaProvider();
        ShippedTools.Built built = ShippedTools.neutral(wiring, org.jawata.mcp.fixtures.PortsForTests.of(javaProvider.memoryAnchors(), javaProvider::testRuntime,
            List::of, () -> LoadedWorkspace.NONE, () -> null, () -> null, () -> null, files -> null, () -> javaProvider.navigation(null).stream().toList(),
            () -> List.of(javaProvider.language())));
        Tool planSteps = built.tools().stream().filter(tool -> "plan_steps".equals(tool.getName())).findFirst().orElseThrow();

        ToolResponse response = planSteps.execute(new ObjectMapper().readTree("""
            {"action":"enter","name":"plan","stage":"1.3","steps":[{"title":"A","check":{"tool":"compile_workspace"}}]}"""));

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
        ProjectRecord record = JawataEngine.projectRecordFor(host);
        PlanId entered = new PlanId((String) ((Map<String, Object>) response.getData()).get("planId"));
        assertEquals(List.of(entered), record.plansUnder("28i", "1.3"));
    }
}
