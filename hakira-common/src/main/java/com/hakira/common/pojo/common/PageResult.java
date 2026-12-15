package com.hakira.common.pojo.common;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 统一分页返回体（与 Result 搭配使用）
 *
 * @author hakiraKafka
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PageResult<T> {

    @Schema(description = "当前页数据列表")
    private List<T> items;

    @Schema(description = "满足条件的总条数", example = "6972")
    private long total;

    @Schema(description = "当前页码（从 1 开始）", example = "1")
    private int page;

    @Schema(description = "每页条数", example = "20")
    private int size;

    public static <T> PageResult<T> of(List<T> items, long total, int page, int size) {
        return new PageResult<>(items, total, page, size);
    }
}