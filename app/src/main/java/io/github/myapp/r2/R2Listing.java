package io.github.myapp.r2;

import java.util.Collections;
import java.util.List;

/**
 * 一次目录列举的结果：子项列表 + 是否还有更多（分页标记）。
 */
public final class R2Listing {

    private final List<R2Item> items;
    private final String nextContinuationToken;

    public R2Listing(List<R2Item> items, String nextContinuationToken) {
        this.items = Collections.unmodifiableList(items);
        this.nextContinuationToken = nextContinuationToken;
    }

    /** 当前目录下的直接子项，文件夹排在前面。 */
    public List<R2Item> getItems() {
        return items;
    }

    /** 下一页的 continuation token，为空表示已到末尾。 */
    public String getNextContinuationToken() {
        return nextContinuationToken;
    }

    public boolean hasMore() {
        return nextContinuationToken != null && !nextContinuationToken.isEmpty();
    }
}
