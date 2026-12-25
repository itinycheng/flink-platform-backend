package com.flink.platform.web.ai;

import com.flink.platform.common.enums.WorkspaceType;

import java.util.List;

/** Safe runtime context exposed to an authorized AI client. */
public record AiContextResponse(
        String schemaVersion,
        String platform,
        Long userId,
        Long workspaceId,
        WorkspaceSummary currentWorkspace,
        List<WorkspaceSummary> accessibleWorkspaces,
        List<String> availableCapabilities,
        String openApiPath) {

    /** Safe workspace projection for AI context. */
    public record WorkspaceSummary(Long id, String name, WorkspaceType type) {}
}
