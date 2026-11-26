package com.discount.ai.dao.util;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.discount.ai.common.result.PageResult;

import java.util.Collections;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * MyBatis-Plus 分页结果 → 通用 {@link PageResult} 的转换。
 *
 * <p>放在 DAO 层的原因：通用层刻意不依赖 ORM，转换只允许出现在这一层。
 */
public final class PageUtils {

    private PageUtils() {
    }

    public static <T> PageResult<T> toResult(IPage<T> page) {
        if (page == null) {
            return PageResult.empty(1, 10);
        }
        return PageResult.of(page.getTotal(), page.getCurrent(), page.getSize(), page.getRecords());
    }

    public static <E, V> PageResult<V> toResult(IPage<E> page, Function<E, V> mapper) {
        if (page == null) {
            return PageResult.empty(1, 10);
        }
        return PageResult.of(page.getTotal(), page.getCurrent(), page.getSize(),
                page.getRecords() == null ? Collections.emptyList()
                        : page.getRecords().stream().map(mapper).collect(Collectors.toList()));
    }
}
