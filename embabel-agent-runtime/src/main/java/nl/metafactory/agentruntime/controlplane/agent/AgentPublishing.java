package nl.metafactory.agentruntime.controlplane.agent;

import nl.metafactory.agentruntime.controlplane.agent.AgentVersions.Status;
import nl.metafactory.agentruntime.controlplane.agent.AgentVersions.Version;
import nl.metafactory.agentruntime.controlplane.history.AuditLog;
import nl.metafactory.agentruntime.controlplane.resource.ControlPlaneException;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.definition.model.AgentResolutionException;
import nl.metafactory.agentruntime.definition.runtime.AgentRunService;
import nl.metafactory.agentruntime.definition.runtime.PreparedAgent;
import nl.metafactory.agentruntime.definition.runtime.RunCancellation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/** Validating, versioning, publishing and trying out agents. */
public class AgentPublishing implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AgentPublishing.class);
    private static final String KIND = ResourceKind.AGENT_BINDING.directory();

    /** @param version null when the configuration has errors */
    public record Publication(Version version, List<Problem> problems) {
    }

    private final AgentSnapshots snapshots;
    private final AgentAssembler assembler;
    private final AgentVersions versions;
    private final PublishedAgents published;
    private final AgentRunService runs;
    private final AuditLog audit;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore testRuns = new Semaphore(8);

    public AgentPublishing(AgentSnapshots snapshots, AgentAssembler assembler, AgentVersions versions,
                           PublishedAgents published, AgentRunService runs, AuditLog audit) {
        this.snapshots = snapshots;
        this.assembler = assembler;
        this.versions = versions;
        this.published = published;
        this.runs = runs;
        this.audit = audit;
    }

    /** Checks the files as they are now, including whether the MCP servers offer the chosen tools. */
    public List<Problem> validate(String bindingId) {
        var capture = snapshots.capture(bindingId);
        return capture.hasErrors() ? capture.problems() : withConnections(capture.snapshot(), capture.problems());
    }

    private List<Problem> withConnections(AgentSnapshot snapshot, List<Problem> found) {
        var problems = new ArrayList<>(found);
        try {
            assembler.assemble(snapshot, snapshot.binding().metadata().tenants().getFirst(), "check", "0".repeat(64));
        } catch (AgentResolutionException e) {
            problems.add(new Problem(Problem.Severity.ERROR, "binding", e.getMessage()));
        }
        return problems;
    }

    /** A new draft version of the files as they are now. Refused when they have errors. */
    public Publication createVersion(String bindingId, String note, String principal) {
        var capture = snapshots.capture(bindingId);
        if (capture.hasErrors()) {
            return new Publication(null, capture.problems());
        }
        var version = versions.create(capture.snapshot(), note, principal);
        audit.record(principal, "version-created", KIND, bindingId, "version " + version.version());
        return new Publication(version, capture.problems());
    }

    /**
     * Moves a version to another status. Validating and activating check that it can run right now; when it cannot, the
     * status stays as it is and so does the active version.
     */
    public Publication move(String bindingId, int number, Status target, String principal) {
        var version = versions.get(bindingId, number);
        List<Problem> problems = List.of();
        if (target == Status.VALIDATED || target == Status.ACTIVE) {
            problems = withConnections(versions.snapshot(version), problems);
            if (!problems.isEmpty()) {
                return new Publication(null, problems);
            }
        }
        var moved = versions.move(bindingId, number, target);
        audit.record(principal, "version-" + target.name().toLowerCase(java.util.Locale.ROOT), KIND, bindingId,
                "version " + number);
        return new Publication(moved, problems);
    }

    /** Draft to active in one go. The version that was active stays so until the last step. */
    public Publication publish(String bindingId, String note, String principal) {
        var created = createVersion(bindingId, note, principal);
        if (created.version() == null) {
            return created;
        }
        int number = created.version().version();
        for (Status step : List.of(Status.VALIDATED, Status.PUBLISHED, Status.ACTIVE)) {
            var moved = move(bindingId, number, step, principal);
            if (moved.version() == null) {
                return moved;
            }
        }
        return new Publication(versions.get(bindingId, number), created.problems());
    }

    /**
     * Starts a run of a version, or without one of the files as they are now, and returns its id in the history.
     */
    public String test(String bindingId, Integer number, String tenant, String message, String principal) {
        PreparedAgent agent;
        try {
            agent = number == null ? draft(bindingId, tenant) : published.prepare(versions.get(bindingId, number), tenant);
        } catch (AgentResolutionException e) {
            throw new ControlPlaneException(HttpStatus.UNPROCESSABLE_CONTENT, "AGENT_NOT_RUNNABLE", e.getMessage());
        }
        if (!testRuns.tryAcquire()) {
            throw new ControlPlaneException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_TEST_RUNS",
                    "Too many test runs at the same time");
        }
        String runId = UUID.randomUUID().toString();
        audit.record(principal, "test-run", KIND, bindingId, "execution " + runId);
        executor.submit(() -> {
            try {
                runs.run(runId, tenant, bindingId, principal, null, message, null, new RunCancellation(), () -> agent);
            } catch (RuntimeException e) {
                log.info("agent.test-run.failed runId={} error={}", runId, e.getClass().getSimpleName());
            } finally {
                testRuns.release();
            }
        });
        return runId;
    }

    private PreparedAgent draft(String bindingId, String tenant) {
        var capture = snapshots.capture(bindingId);
        if (capture.hasErrors()) {
            throw new ControlPlaneException(HttpStatus.UNPROCESSABLE_CONTENT, "AGENT_NOT_RUNNABLE",
                    capture.problems().stream().filter(problem -> problem.severity() == Problem.Severity.ERROR)
                            .findFirst().orElseThrow().message());
        }
        return assembler.assemble(capture.snapshot(), tenant, "draft", "0".repeat(64));
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
