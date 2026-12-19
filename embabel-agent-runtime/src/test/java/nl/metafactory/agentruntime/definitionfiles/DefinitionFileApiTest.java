package nl.metafactory.agentruntime.definitionfiles;

import com.embabel.agent.api.common.Ai;
import com.embabel.common.ai.model.ModelProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The management API and the public frontend files, with the production security rules. */
@SpringBootTest(properties = {"openjcockpit.agent-definitions.enabled=true", "openjcockpit.runtime.id=rt-1",
        "openjcockpit.runtime.name=Runtime one"})
@ActiveProfiles("standalone")
@AutoConfigureMockMvc
class DefinitionFileApiTest {

    static final String AGENTS = "/api/management/definitions/agents";

    static Path base;

    @DynamicPropertySource
    static void locations(DynamicPropertyRegistry registry) throws Exception {
        base = Files.createTempDirectory("definition-file-api");
        Files.createDirectories(base.resolve("definitions"));
        Files.createDirectories(base.resolve("ui/assets"));
        Files.writeString(base.resolve("ui/index.html"), "<!doctype html>");
        Files.writeString(base.resolve("ui/mf-manifest.json"), "{}");
        Files.writeString(base.resolve("ui/assets/app-1a2b.js"), "export {};");
        registry.add("openjcockpit.agent-definitions.local-root", () -> base.resolve("definitions").toString());
        registry.add("openjcockpit.management-ui.location", () -> base.resolve("ui").toUri().toString().replaceAll("/$", ""));
    }

    @MockitoBean ModelProvider modelProvider;
    @MockitoBean Ai ai;
    @Autowired MockMvc mockMvc;

    @BeforeEach
    void clean() throws Exception {
        Files.deleteIfExists(base.resolve("definitions/agents/triage.md"));
    }

    static RequestPostProcessor role(String role) {
        var converter = new nl.metafactory.common.security.KeycloakRealmRoleConverter();
        return jwt().jwt(token -> token.subject("someone").claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(token -> converter.convert(token).getAuthorities());
    }

    static final RequestPostProcessor ADMIN = role("openjcockpit-admin");
    static final RequestPostProcessor VIEWER = role("openjcockpit-viewer");

    static String json(Map<String, String> body) {
        return JsonMapper.builder().build().writeValueAsString(body);
    }

    private String create() throws Exception {
        String answer = mockMvc.perform(post(AGENTS).with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("id", "triage", "content", DefinitionFileStoreTest.AGENT))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonMapper.builder().build().readTree(answer).path("revision").asString();
    }

    @Test
    void anAdminManagesFilesOnDisk() throws Exception {
        String revision = create();
        mockMvc.perform(get(AGENTS).with(VIEWER)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("triage")).andExpect(jsonPath("$[0].content").isEmpty());
        String changed = DefinitionFileStoreTest.AGENT + "Ever.\n";
        mockMvc.perform(put(AGENTS + "/triage").with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("content", changed, "revision", revision))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").value(changed));
        mockMvc.perform(delete(AGENTS + "/triage").param("revision", revision).with(ADMIN))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DEFINITION_CHANGED"));
        String current = JsonMapper.builder().build().readTree(mockMvc.perform(get(AGENTS + "/triage").with(VIEWER))
                .andReturn().getResponse().getContentAsString()).path("revision").asString();
        mockMvc.perform(delete(AGENTS + "/triage").param("revision", current).with(ADMIN))
                .andExpect(status().isNoContent());
        mockMvc.perform(get(AGENTS + "/triage").with(VIEWER)).andExpect(status().isNotFound());
    }

    @Test
    void onlyAnAdminChangesAndOnlyAKnownRoleReads() throws Exception {
        for (var user : List.of(VIEWER, role("openjcockpit-operator"), role("openjcockpit-approver"))) {
            mockMvc.perform(post(AGENTS).with(user).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(put(AGENTS + "/a").with(user)).andExpect(status().isForbidden());
            mockMvc.perform(delete(AGENTS + "/a").with(user)).andExpect(status().isForbidden());
            mockMvc.perform(get("/api/management/info").with(user)).andExpect(status().isOk());
        }
        mockMvc.perform(get("/api/management/info").with(role("offline_access"))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/management/info")).andExpect(status().isUnauthorized());
    }

    @Test
    void describesTheRuntime() throws Exception {
        create();
        mockMvc.perform(get("/api/management/info").with(VIEWER))
                .andExpect(jsonPath("$.id").value("rt-1")).andExpect(jsonPath("$.name").value("Runtime one"))
                .andExpect(jsonPath("$.writable").value(true))
                .andExpect(jsonPath("$.kinds[?(@.kind=='agents')].count").value(1))
                .andExpect(jsonPath("$.kinds[?(@.kind=='policies')].count").value(0));
    }

    @Test
    void unknownKindsAndSymlinkedFoldersAreRefused() throws Exception {
        mockMvc.perform(get("/api/management/definitions/secrets").with(VIEWER))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("KIND_NOT_FOUND"));
        Path link = Files.createSymbolicLink(base.resolve("definitions/skills"), base.resolve("ui"));
        try {
            mockMvc.perform(get("/api/management/definitions/skills").with(VIEWER))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("DEFINITION_INVALID"));
        } finally {
            Files.delete(link);
        }
    }

    @Test
    void theFrontendAndItsFederationManifestArePublic() throws Exception {
        mockMvc.perform(get("/management-ui")).andExpect(redirectedUrl("/management-ui/"));
        mockMvc.perform(get("/management-ui/")).andExpect(forwardedUrl("/management-ui/index.html"));
        mockMvc.perform(get("/management-ui/mf-manifest.json").header("Origin", "https://dashboard.example"))
                .andExpect(status().isOk()).andExpect(content().string("{}"))
                .andExpect(header().string("Access-Control-Allow-Origin", "*"))
                .andExpect(header().string("Cache-Control", "no-store"));
        mockMvc.perform(get("/management-ui/assets/app-1a2b.js")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/javascript"))
                .andExpect(header().string("Cache-Control", containsString("immutable")));
        mockMvc.perform(post("/management-ui/mf-manifest.json")).andExpect(status().isUnauthorized());
    }
}
