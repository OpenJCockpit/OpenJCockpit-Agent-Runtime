package nl.metafactory.agentruntime.definitionfiles;

import java.util.List;

/**
 * One definition file. {@code revision} is the hash of its content, to be sent back with a change. {@code problem} says
 * why the content is invalid; {@code name} and {@code description} are null then. {@code files} are the other files in a
 * skill's folder.
 */
public record DefinitionFile(String kind, String id, String name, String description, String content, String revision,
                             String problem, List<String> files) {

    DefinitionFile withoutContent() {
        return new DefinitionFile(kind, id, name, description, null, revision, problem, files);
    }
}
