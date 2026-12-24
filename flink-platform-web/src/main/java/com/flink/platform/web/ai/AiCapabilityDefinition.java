package com.flink.platform.web.ai;

import lombok.Data;
import lombok.NoArgsConstructor;

/** Machine-readable definition of one AI-visible capability. */
@Data
@NoArgsConstructor
public class AiCapabilityDefinition {

    private String name;

    private String description;

    private String method;

    private String path;

    private String permission;

    private boolean workspaceRequired;

    private String accessMode;

    private String risk;

    private boolean enabled;

    private String disabledReason;
}
