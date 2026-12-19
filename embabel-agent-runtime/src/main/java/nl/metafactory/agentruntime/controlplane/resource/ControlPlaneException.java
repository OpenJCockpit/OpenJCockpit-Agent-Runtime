package nl.metafactory.agentruntime.controlplane.resource;

import org.springframework.http.HttpStatus;

/** A refused management request, with a code the frontend translates. */
public class ControlPlaneException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ControlPlaneException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ControlPlaneException invalid(String message) {
        return new ControlPlaneException(HttpStatus.BAD_REQUEST, "RESOURCE_INVALID", message);
    }

    public static ControlPlaneException notFound(String what) {
        return new ControlPlaneException(HttpStatus.NOT_FOUND, "NOT_FOUND", what + " does not exist");
    }

    public static ControlPlaneException conflict(String code, String message) {
        return new ControlPlaneException(HttpStatus.CONFLICT, code, message);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
