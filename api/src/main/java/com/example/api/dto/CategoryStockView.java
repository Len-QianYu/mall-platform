package com.example.api.dto;

// 当前分类全部商品的库存合计，包括上架和下架商品。
public record CategoryStockView(String category, long stockQuantity) { }
