package nl.metafactory.agentruntime.definition.runtime;

import com.embabel.agent.api.annotation.AchievesGoal;
import com.embabel.agent.api.annotation.Action;
import com.embabel.agent.api.annotation.Agent;
import com.embabel.agent.api.common.Ai;
import com.embabel.agent.api.tool.Tool;
import com.embabel.agent.api.validation.guardrails.GuardRail;
import nl.metafactory.agentruntime.controlplane.history.RunRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashSet;

@Agent(description = "Runs a configuration-driven agent definition resolved for a tenant")
@Component
public class ConfiguredDefinitionAgent {

    private static final Logger log = LoggerFactory.getLogger(ConfiguredDefinitionAgent.class);

    public record Request(PreparedAgent agent, RunContext run, String message) {
    }

    public record Response(String agentId, String version, String contentHash, String traceId, String text) {
    }

    private final Ai ai;
    private final ToolCallAuthorizer toolCallAuthorizer;
    private final RunRecorder recorder;

    @Autowired
    public ConfiguredDefinitionAgent(Ai ai, ToolCallAuthorizer toolCallAuthorizer, ObjectProvider<RunRecorder> recorder) {
        this(ai, toolCallAuthorizer, recorder.getIfAvailable(() -> RunRecorder.NONE));
    }

    public ConfiguredDefinitionAgent(Ai ai, ToolCallAuthorizer toolCallAuthorizer) {
        this(ai, toolCallAuthorizer, RunRecorder.NONE);
    }

    public ConfiguredDefinitionAgent(Ai ai, ToolCallAuthorizer toolCallAuthorizer, RunRecorder recorder) {
        this.recorder = recorder;
        this.ai = ai;
        this.toolCallAuthorizer = toolCallAuthorizer;
    }

    @Action(description = "Answer a message using the resolved agent definition")
    @AchievesGoal(description = "The message has been answered by the configured agent")
    public Response respond(Request request) {
        var definition = request.agent().definition();
        var run = request.run();
        if (!run.agentId().equals(definition.agentId()) || !run.contentHash().equals(definition.contentHash())
                || !run.tenantId().equals(definition.tenantId())) {
            throw new IllegalStateException("run context does not match the resolved snapshot");
        }
        var managed = request.agent().managed() == null ? null
                : request.agent().managed().start(run, recorder, toolCallAuthorizer);
        var gate = managed == null ? toolCallAuthorizer : managed.gate();
        var allowed = new HashSet<>(definition.toolIds());
        var tools = request.agent().tools().stream()
                .<Tool>map(t -> new SnapshotBoundTool(t, allowed, gate, run, recorder))
                .toList();

        log.info("agent.run.started {} source={} skills={} tools={} guardrails={}", run.logFields(),
                definition.source(), definition.skillIds(), definition.toolIds(), definition.guardrailIds());
        try (var skills = MaterializedSkills.of(definition.agentId(), request.agent().skills())) {
            var model = managed == null ? ai.withLlmByRole(definition.modelAlias()) : ai.withLlm(managed.llm());
            var text = model
                    .withPromptContributor(new AgentPromptContributor(definition))
                    .withReferences(skills.references())
                    .withTools(tools)
                    .withGuardRails(request.agent().guardRails().toArray(GuardRail[]::new))
                    .withToolNotFoundPolicy(new StrictToolNotFoundPolicy())
                    .generateText(request.message());
            log.info("agent.run.completed {}", run.logFields());
            return new Response(definition.agentId(), definition.version(), definition.contentHash(), run.traceId(), text);
        } catch (RuntimeException e) {
            log.warn("agent.run.failed {} error={}", run.logFields(), e.getClass().getSimpleName());
            throw e;
        }
    }
}
