package com.discount.ai.common.result;

import lombok.Data;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 分页响应结构：{@code {"total":123,"pages":13,"pageNum":1,"pageSize":10,"list":[...]}}
 *
 * <p>刻意不依赖任何 ORM 分页类型（如 MyBatis-Plus 的 {@code IPage}），
 * 保持通用层纯净；由 DAO/Service 层负责把 ORM 分页对象转换成本类型。
 */
@Data
public class PageResult<T> implements Serializable {

    private long total;
    private long pages;
    private long pageNum;
    private long pageSize;
    private List<T> list;

    public static <T> PageResult<T> of(long total, long pageNum, long pageSize, List<T> list) {
        PageResult<T> r = new PageResult<>();
        r.total = total;
        r.pageNum = pageNum;
        r.pageSize = pageSize;
        r.pages = (pageSize <= 0) ? 0 : (total + pageSize - 1) / pageSize;
        r.list = list == null ? Collections.emptyList() : list;
        return r;
    }

    /** 转换列表元素类型 */
    public <V> PageResult<V> map(Function<T, V> mapper) {
        return of(total, pageNum, pageSize,
                list == null ? Collections.emptyList()
                        : list.stream().map(mapper).collect(Collectors.toList()));
    }

    public static <T> PageResult<T> empty(long pageNum, long pageSize) {
        return of(0, pageNum, pageSize, Collections.emptyList());
    }
}
