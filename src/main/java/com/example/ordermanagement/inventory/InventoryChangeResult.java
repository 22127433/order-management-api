package com.example.ordermanagement.inventory;

import com.example.ordermanagement.product.ProductResponse;

public record InventoryChangeResult(ProductResponse response, boolean replayed) { }
