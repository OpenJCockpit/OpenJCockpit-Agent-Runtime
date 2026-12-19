package nl.metafactory.agentruntime.controlplane.spec;

import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.common.agentdefinition.Identifiers;
import nl.metafactory.common.agentdefinition.InvalidDefinitionException;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The settings of one resource. */
public interface ResourceSpec {

    record Reference(ResourceKind kind, String id) {
    }

    /** Throws {@link InvalidDefinitionException} with a message for the user. */
    void validate();

    /** Every other resource this one needs. */
    default List<Reference> references() {
        return List.of();
    }

    static void require(boolean condition, String message) {
        if (!condition) {
            throw new InvalidDefinitionException(message);
        }
    }

    static <T> T required(T value, String field) {
        require(value != null && !(value instanceof String text && text.isBlank()), field + " is required");
        return value;
    }

    static void positive(Number value, String field) {
        require(value == null || value.doubleValue() > 0, field + " must be greater than 0");
    }

    static void maxLength(String value, int max, String field) {
        require(value == null || value.length() <= max, field + " can be at most " + max + " characters");
    }

    static void slug(String value, String field) {
        require(value == null || Identifiers.isSlug(value), field + " is not a valid name");
    }

    static void httpUrl(String value, String field) {
        URI uri;
        try {
            uri = URI.create(required(value, field));
        } catch (IllegalArgumentException e) {
            throw new InvalidDefinitionException(field + " is not a valid address");
        }
        require(("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) && uri.getHost() != null,
                field + " must be an http or https address");
        require(uri.getUserInfo() == null, field + " must not contain a user name or password; use credentialRef");
    }

    /** Headers are stored readable, so credentials do not belong there. */
    static void headers(Map<String, String> headers) {
        for (String name : headers.keySet()) {
            String lower = name.toLowerCase(Locale.ROOT);
            require(name.matches("[A-Za-z0-9-]+"), "header " + name + " is not a valid header name");
            require(Set.of("authorization", "cookie", "proxy-authorization").stream().noneMatch(lower::equals)
                            && !lower.contains("api-key") && !lower.contains("token") && !lower.contains("secret"),
                    "header " + name + " looks like a credential; use credentialRef");
        }
    }

    static <T> List<T> list(Collection<T> values) {
        return values == null ? List.of() : List.copyOf(values);
    }

    static <T> Set<T> set(Collection<T> values) {
        return values == null ? Set.of() : Set.copyOf(values);
    }

    static Map<String, String> map(Map<String, String> values) {
        return values == null ? Map.of() : Map.copyOf(values);
    }

    static List<Reference> reference(ResourceKind kind, String id) {
        return id == null || id.isBlank() ? List.of() : List.of(new Reference(kind, id));
    }
}
