package com.flink.platform.common.util;

import lombok.extern.slf4j.Slf4j;
import lombok.val;

/**
 * number util.
 */
@Slf4j
public class NumberUtil {

    public static Long toLongOrNull(Object obj) {
        if (obj == null) {
            return null;
        }

        if (obj instanceof Number) {
            return ((Number) obj).longValue();
        }

        try {
            val str = obj.toString().trim();
            return Long.parseLong(str);
        } catch (Exception e) {
            log.error("Parse str to long failed.", e);
            return null;
        }
    }
}
