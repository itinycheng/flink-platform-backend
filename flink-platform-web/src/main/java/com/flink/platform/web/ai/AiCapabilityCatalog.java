package com.flink.platform.web.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flink.platform.common.enums.Permission;
import com.flink.platform.dao.entity.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

import static com.flink.platform.common.enums.Permission.valueOf;

/** Loads the single capability catalog shared by the AI endpoints and documentation generator. */
@Service
public class AiCapabilityCatalog {

    private static final String CATALOG_PATH = "ai/capabilities.json";

    private final ObjectMapper objectMapper;

    private final Catalog catalog;

    @Autowired
    public AiCapabilityCatalog(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.catalog = loadCatalog();
    }

    public String schemaVersion() {
        return catalog.schemaVersion();
    }

    public List<AiCapabilityDefinition> availableFor(User user, Long workspaceId) {
        return catalog.capabilities().stream()
                .filter(AiCapabilityDefinition::isEnabled)
                .filter(capability -> isAvailable(capability, user, workspaceId))
                .toList();
    }

    private boolean isAvailable(AiCapabilityDefinition capability, User user, Long workspaceId) {
        if (capability.getPermission() == null || capability.getPermission().isBlank()) {
            return true;
        }

        Permission permission = valueOf(capability.getPermission());
        if (user.getRoles() == null) {
            return false;
        }
        if (user.getRoles().hasGlobalPermission(permission)) {
            return true;
        }
        if (workspaceId != null) {
            return user.getRoles().hasWorkspacePermission(workspaceId, permission);
        }
        return capability.isWorkspaceRequired()
                && user.getRoles().getWorkspaces().keySet().stream()
                        .anyMatch(id -> user.getRoles().hasWorkspacePermission(id, permission));
    }

    private Catalog loadCatalog() {
        try (var input = new ClassPathResource(CATALOG_PATH).getInputStream()) {
            return objectMapper.readValue(input, new TypeReference<>() {});
        } catch (IOException e) {
            throw new IllegalStateException("Unable to load AI capability catalog: " + CATALOG_PATH, e);
        }
    }

    private record Catalog(String schemaVersion, List<AiCapabilityDefinition> capabilities) {

        private Catalog {
            Objects.requireNonNull(schemaVersion, "schemaVersion");
            Objects.requireNonNull(capabilities, "capabilities");
        }
    }
}
