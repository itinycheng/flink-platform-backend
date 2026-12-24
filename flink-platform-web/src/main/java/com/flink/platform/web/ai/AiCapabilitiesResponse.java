package com.flink.platform.web.ai;

import java.util.List;

/** Capability catalog response for an authorized AI client. */
public record AiCapabilitiesResponse(String schemaVersion, List<AiCapabilityDefinition> capabilities) {}
