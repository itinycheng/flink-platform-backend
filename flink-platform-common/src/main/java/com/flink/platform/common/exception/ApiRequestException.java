package com.flink.platform.common.exception;

import com.flink.platform.common.enums.ResponseStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/** exception. */
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
public class ApiRequestException extends RuntimeException {

    private ResponseStatus status;

    private String message;

    public ApiRequestException(ResponseStatus responseStatus) {
        this.status = responseStatus;
    }

    public ApiRequestException(ResponseStatus responseStatus, String message) {
        this.status = responseStatus;
        this.message = message;
    }
}
