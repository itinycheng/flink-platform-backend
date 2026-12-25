package com.flink.platform.web.controller;

import com.flink.platform.common.constants.Constant;
import com.flink.platform.dao.entity.User;
import com.flink.platform.dao.entity.Workspace;
import com.flink.platform.dao.service.WorkspaceService;
import com.flink.platform.web.ai.AiCapabilitiesResponse;
import com.flink.platform.web.ai.AiCapabilityCatalog;
import com.flink.platform.web.ai.AiCapabilityDefinition;
import com.flink.platform.web.ai.AiContextResponse;
import com.flink.platform.web.annotation.WorkspaceOptional;
import com.flink.platform.web.common.RequestContext;
import com.flink.platform.web.dto.ResultInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.flink.platform.web.dto.ResultInfo.success;

/** Read-only AI discovery endpoints. */
@RestController
@RequestMapping("/ai")
@Tag(name = "AI discovery", description = "Authenticated project context and capability metadata")
@SecurityRequirement(name = "X-Token")
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class AiController {

    private static final String OPENAPI_PATH = "/openapi";

    private static final Resource OPENAPI_DOCUMENT = new ClassPathResource("ai/ai-openapi.json");

    private final AiCapabilityCatalog capabilityCatalog;

    private final WorkspaceService workspaceService;

    @WorkspaceOptional
    @GetMapping("/context")
    @Operation(summary = "Read safe project context for an AI client")
    public ResultInfo<AiContextResponse> context(@RequestAttribute(value = Constant.SESSION_USER) User loginUser) {
        var accessibleWorkspaces = workspaceService.listSelectable(loginUser).stream()
                .map(AiController::toSummary)
                .toList();
        var workspaceId = RequestContext.getWorkspaceId();
        var currentWorkspace = accessibleWorkspaces.stream()
                .filter(workspace -> workspace.id().equals(workspaceId))
                .findFirst()
                .orElse(null);
        var effectiveWorkspaceId = currentWorkspace != null ? currentWorkspace.id() : null;
        var capabilities = capabilityCatalog.availableFor(loginUser, effectiveWorkspaceId).stream()
                .map(AiCapabilityDefinition::getName)
                .toList();
        var response = new AiContextResponse(
                capabilityCatalog.schemaVersion(),
                "flink-platform",
                loginUser.getId(),
                effectiveWorkspaceId,
                currentWorkspace,
                accessibleWorkspaces,
                capabilities,
                "/ai" + OPENAPI_PATH);
        return success(response);
    }

    @WorkspaceOptional
    @GetMapping(value = OPENAPI_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Download the filtered OpenAPI contract")
    public ResponseEntity<Resource> openApi() {
        if (!OPENAPI_DOCUMENT.isReadable()) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(OPENAPI_DOCUMENT);
    }

    @WorkspaceOptional
    @GetMapping("/capabilities")
    @Operation(summary = "List AI capabilities available to the authenticated actor")
    public ResultInfo<AiCapabilitiesResponse> capabilities(
            @RequestAttribute(value = Constant.SESSION_USER) User loginUser) {
        var workspaceId = resolveWorkspaceId(loginUser);
        return success(new AiCapabilitiesResponse(
                capabilityCatalog.schemaVersion(), capabilityCatalog.availableFor(loginUser, workspaceId)));
    }

    private Long resolveWorkspaceId(User loginUser) {
        var workspaceId = RequestContext.getWorkspaceId();
        if (workspaceId == null) {
            return null;
        }

        return workspaceService.listSelectable(loginUser).stream()
                        .map(Workspace::getId)
                        .anyMatch(workspaceId::equals)
                ? workspaceId
                : null;
    }

    private static AiContextResponse.WorkspaceSummary toSummary(Workspace workspace) {
        return new AiContextResponse.WorkspaceSummary(workspace.getId(), workspace.getName(), workspace.getType());
    }
}
