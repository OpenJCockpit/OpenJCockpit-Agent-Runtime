package nl.metafactory.common.oauth;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.twice;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ClientCredentialsTokensTest {

    @Test
    void fetchesOnceAndReusesTheTokenUntilShortlyBeforeExpiry() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(once(), requestTo("http://kc/token")).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"abc\",\"expires_in\":300}", MediaType.APPLICATION_JSON));
        var tokens = new ClientCredentialsTokens(new ClientCredentialsTokens.Config("http://kc/token", "svc", "s3cret"),
                Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC), builder.build());

        assertThat(tokens.authorization()).contains("Bearer abc");
        assertThat(tokens.authorization()).contains("Bearer abc");
        server.verify();
    }

    @Test
    void aResponseWithoutAnAccessTokenFailsInsteadOfSendingAnEmptyBearer() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://kc/token"))
                .andRespond(withSuccess("{\"token_type\":\"Bearer\"}", MediaType.APPLICATION_JSON));
        var tokens = new ClientCredentialsTokens(new ClientCredentialsTokens.Config("http://kc/token", "svc", "s3cret"),
                Clock.systemUTC(), builder.build());

        assertThatThrownBy(tokens::authorization).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no access_token");
    }

    @Test
    void unconfiguredIdentityYieldsNoTokenAndHidesTheSecret() {
        var tokens = new ClientCredentialsTokens(new ClientCredentialsTokens.Config("http://kc/token", "svc", " "));

        assertThat(tokens.configured()).isFalse();
        assertThat(tokens.authorization()).isEmpty();
        assertThat(new ClientCredentialsTokens.Config("u", "c", "s3cret").toString()).doesNotContain("s3cret");
    }

    @Test
    void aTokenIsRefreshedShortlyBeforeItExpires() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(twice(), requestTo("http://kc/token"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("grant_type=client_credentials")))
                .andRespond(withSuccess("{\"access_token\":\"abc\",\"expires_in\":300}", MediaType.APPLICATION_JSON));
        var now = new java.util.concurrent.atomic.AtomicReference<>(Instant.parse("2026-10-15T10:00:00Z"));
        var clock = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        var tokens = new ClientCredentialsTokens(new ClientCredentialsTokens.Config("http://kc/token", "svc", "s3cret"),
                clock, builder.build());

        tokens.authorization();
        now.set(now.get().plusSeconds(260));
        tokens.authorization();
        now.set(now.get().plusSeconds(15)); // 275s: inside the 30s margin before expiry
        tokens.authorization();

        server.verify();
    }

    @Test
    void aFailingTokenEndpointThrowsInsteadOfYieldingAToken() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://kc/token")).andRespond(withServerError());
        var tokens = new ClientCredentialsTokens(new ClientCredentialsTokens.Config("http://kc/token", "svc", "s3cret"),
                Clock.systemUTC(), builder.build());

        assertThatThrownBy(tokens::authorization).isInstanceOf(RuntimeException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("s3cret"));
    }
}
