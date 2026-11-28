package com.example.ordermanagement.order;

import com.example.ordermanagement.common.BadRequestException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

public record OrderStatusHistoryQuery(int page, int size) {
    public OrderStatusHistoryQuery {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new BadRequestException("page must be nonnegative, size must be 1 to 100, and offset must fit an int");
        }
    }

    public PageRequest pageable() {
        return PageRequest.of(page, size, Sort.by("id"));
    }
}
