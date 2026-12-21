package nl.metafactory.agentruntime.definitionfiles;

import org.springframework.http.HttpStatus;

/** A request on a definition file that cannot be carried out; code and message are part of the API. */
public class DefinitionFileException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    DefinitionFileException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
