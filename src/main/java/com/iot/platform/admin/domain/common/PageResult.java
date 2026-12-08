package com.iot.platform.admin.domain.common;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 通用强类型分页响应模型
 */
public record PageResult<T>(
        List<T> items,
        long total,
        int page,
        @JsonProperty("page_size") int pageSize
) {
}
