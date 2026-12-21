package nl.metafactory.agentruntime.controlplane.secret;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * @param key       base64 of 32 bytes; blank: secrets cannot be stored, only referred to
 * @param envNames  environment variables a secret may refer to; a trailing {@code *} matches any ending. Others are
 *                  refused, so nobody can send e.g. the database password to an address of their choice.
 * @param directory mounted secret files
 */
@ConfigurationProperties("openjcockpit.secrets")
public record SecretProperties(String key, List<String> envNames, String directory) {

    public SecretProperties {
        envNames = envNames == null ? List.of() : List.copyOf(envNames);
    }

    boolean allowsEnv(String name) {
        return envNames.stream().anyMatch(allowed -> allowed.endsWith("*")
                ? name.startsWith(allowed.substring(0, allowed.length() - 1)) : allowed.equals(name));
    }
}
