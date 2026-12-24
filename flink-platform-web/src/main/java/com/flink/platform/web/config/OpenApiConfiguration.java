package com.flink.platform.web.config;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springframework.context.annotation.Configuration;

/** OpenAPI metadata for the authenticated HTTP API. */
@Configuration
@SecurityScheme(
        name = "X-Token",
        type = SecuritySchemeType.APIKEY,
        in = SecuritySchemeIn.HEADER,
        paramName = "X-Token",
        description = "Authenticated platform session token.")
public class OpenApiConfiguration {}
