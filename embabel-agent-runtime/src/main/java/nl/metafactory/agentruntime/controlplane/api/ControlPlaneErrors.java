package nl.metafactory.agentruntime.controlplane.api;

import nl.metafactory.agentruntime.controlplane.resource.ControlPlaneException;
import nl.metafactory.agentruntime.definitionfiles.DefinitionFileController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Refused management requests, in the form the frontend expects. */
@RestControllerAdvice(assignableTypes = {ResourceController.class, ControlPlaneController.class,
        DefinitionFileController.class})
public class ControlPlaneErrors {

    @ExceptionHandler
    ResponseEntity<DefinitionFileController.ErrorBody> refused(ControlPlaneException e) {
        return ResponseEntity.status(e.status()).body(new DefinitionFileController.ErrorBody(e.code(), e.getMessage()));
    }
}
