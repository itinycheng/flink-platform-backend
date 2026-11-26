package com.flink.platform.web.dto;

import com.flink.platform.common.enums.ResponseStatus;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.apache.commons.lang3.StringUtils;

/** Response skeleton. */
@Data
@NoArgsConstructor
public class ResultInfo<T> {

    private int code;

    private String desc;

    private T data;

    public static <T> ResultInfo<T> success(T result) {
        var status = ResponseStatus.SUCCESS;
        var resultInfo = new ResultInfo<T>();
        resultInfo.setCode(status.getCode());
        resultInfo.setDesc(status.getDesc());
        resultInfo.setData(result);
        return resultInfo;
    }

    /** 其他异常处理方法返回的结果. */
    public static <T> ResultInfo<T> failure(ResponseStatus responseStatus) {
        var result = new ResultInfo<T>();
        result.setDesc(responseStatus.getDesc());
        result.setCode(responseStatus.getCode());
        return result;
    }

    public static <T> ResultInfo<T> failure(ResponseStatus responseStatus, String errorMsg) {
        var result = new ResultInfo<T>();
        result.setCode(responseStatus.getCode());
        result.setDesc(StringUtils.isNotBlank(errorMsg) ? errorMsg : responseStatus.getDesc());
        return result;
    }
}
